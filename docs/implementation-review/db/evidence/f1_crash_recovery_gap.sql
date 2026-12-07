-- ============================================================
-- F. 崩溃恢复缺口验证（只读 + 事务内模拟，最后 ROLLBACK）
-- 背景：acquireLease 成功后把 status 置 RUNNING、sub_status 置 NULL。
-- 若执行节点（JVM）在步骤执行中被强杀，行会停留在 RUNNING / sub_status=NULL / 租约过期。
-- TaskRunMapper.selectRunnable 与 acquireLease 都只接受：
--   status='QUEUED'
--   OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING'))
-- 这类「RUNNING + sub_status NULL + 租约过期」的行是否会被重新捡起？
-- ============================================================
SELECT '=== F0. 当前 task_run 状态分布（对照） ===' AS step;
SELECT status, sub_status, COUNT(*) AS n, SUM(lease_expires_at < NOW(3)) AS expired_leases
FROM task_run GROUP BY status, sub_status ORDER BY status, sub_status;

SELECT '=== F1. 仓库内是否存在启动恢复/兜底扫描（静态核对见报告，此处仅查库内现状） ===' AS step;
SELECT '当前 RUNNING 且 sub_status=NULL 的行数（这些是「执行中」而非「可恢复」）' AS probe,
       COUNT(*) AS n FROM task_run WHERE status='RUNNING' AND sub_status IS NULL;

START TRANSACTION;
SELECT '=== F2. 事务内模拟一次崩溃：把某任务置为 RUNNING/sub_status=NULL/租约过期 ===' AS step;
UPDATE task_run
   SET status='RUNNING', sub_status=NULL, lease_owner='node-crashed',
       lease_version=lease_version, lease_expires_at=NOW(3) - INTERVAL 1 SECOND, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';
SELECT task_run_id, status, sub_status, lease_owner, lease_expires_at
FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';

SELECT '=== F3. 用 selectRunnable 的真实条件查询，看它是否被扫到（期望 0 行 = 缺口存在） ===' AS step;
SELECT COUNT(*) AS scanned_by_selectRunnable
FROM task_run
WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
  AND (status='QUEUED'
       OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
  AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));

SELECT '=== F4. 即使强行拿它的 lease_version 去 acquireLease，也会因状态条件失败（期望 0 行） ===' AS step;
UPDATE task_run
   SET status='RUNNING', lease_owner='node-new', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=(SELECT v FROM (SELECT lease_version AS v FROM task_run
        WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5') t)
   AND (status='QUEUED'
        OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS acquire_after_crash_rows;

SELECT '=== F5. 反证：若把 sub_status 设为 RECOVERING，同一条件即可被扫到并接管 ===' AS step;
UPDATE task_run SET sub_status='RECOVERING'
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';
SELECT COUNT(*) AS scanned_after_recovering
FROM task_run
WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
  AND (status='QUEUED'
       OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
  AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
ROLLBACK;

SELECT '=== F6. 回滚后确认原值恢复（SUCCEEDED / lease_owner NULL） ===' AS step;
SELECT task_run_id, status, sub_status, lease_owner, lease_version, lease_expires_at
FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';