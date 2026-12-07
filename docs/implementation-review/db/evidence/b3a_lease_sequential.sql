-- ============================================================
-- B3a  task_run 租约互斥：单连接顺序两次抢占
-- 用 TaskRunMapper.acquireLease 注解 SQL 原文结构
-- 目标 tsk_cf6bb9c78ddd4b7cb24572770cdba7e5（已 SUCCEEDED，事务内临时改写，最后 ROLLBACK）
-- ============================================================
SET SESSION innodb_lock_wait_timeout = 3;

SELECT '=== 0. 执行前（只读） ===' AS step;
SELECT task_run_id, status, sub_status, lease_owner, lease_version, lease_expires_at
FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';

START TRANSACTION;
SELECT '=== 1. 事务内置为可抢占：QUEUED / lease_version=0 / 无租约 ===' AS step;
UPDATE task_run SET status='QUEUED', sub_status=NULL, lease_owner=NULL, lease_version=0, lease_expires_at=NULL
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';

SELECT '=== 2. 节点 A 抢占（lease_version=0）→ 期望 1 行 ===' AS step;
UPDATE task_run
   SET status='RUNNING', lease_owner='node-A', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=0
   AND (status='QUEUED'
        OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeA_rows;

SELECT '=== 3. 节点 B 用同一 lease_version=0 抢占 → 期望 0 行（被 A 抢先） ===' AS step;
UPDATE task_run
   SET status='RUNNING', lease_owner='node-B', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=0
   AND (status='QUEUED'
        OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeB_rows;

SELECT '=== 4. 事务内看到 lease_owner=node-A / lease_version=1 ===' AS step;
SELECT lease_owner, lease_version, status, lease_expires_at
FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';

SELECT '=== 5. 租约未过期时，另一个节点用正确 version=1 也不能抢 → 期望 0 行 ===' AS step;
UPDATE task_run
   SET status='RUNNING', lease_owner='node-C', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=1
   AND (status='QUEUED'
        OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeC_rows_before_expiry;

SELECT '=== 6. 模拟租约过期后再抢（lease_expires_at 置过去）→ 期望 1 行（故障接管） ===' AS step;
UPDATE task_run SET lease_expires_at = NOW(3) - INTERVAL 1 SECOND
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';
UPDATE task_run
   SET status='RUNNING', lease_owner='node-C', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=1
   AND (status='QUEUED'
        OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeC_rows_after_expiry;
SELECT lease_owner, lease_version FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';
ROLLBACK;

SELECT '=== 7. 回滚后确认原值恢复 ===' AS step;
SELECT task_run_id, status, sub_status, lease_owner, lease_version, lease_expires_at
FROM task_run WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';