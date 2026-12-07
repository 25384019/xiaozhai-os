-- B3b-A 并发抢租约 A：先拿 task_run 行锁，SLEEP 3s 后回滚
-- 目标 tsk_cf6bb9c78ddd4b7cb24572770cdba7e5
SET SESSION innodb_lock_wait_timeout = 5;
START TRANSACTION;
UPDATE task_run SET status='QUEUED', sub_status=NULL, lease_owner=NULL, lease_version=0, lease_expires_at=NULL
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5';
UPDATE task_run
   SET status='RUNNING', lease_owner='node-A', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=0
   AND (status='QUEUED' OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeA_acquired_rows;
SELECT SLEEP(3) AS nodeA_hold_3s;
ROLLBACK;
SELECT 'A rolled back' AS nodeA_done;