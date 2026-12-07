-- B3b-B 并发抢租约 B：等锁 2s 超时，期望 ERROR 1205（两个节点不会同时持有租约）
SET SESSION innodb_lock_wait_timeout = 2;
START TRANSACTION;
UPDATE task_run
   SET status='RUNNING', lease_owner='node-B', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c78ddd4b7cb24572770cdba7e5'
   AND lease_version=0
   AND (status='QUEUED' OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
SELECT ROW_COUNT() AS nodeB_acquired_rows;
ROLLBACK;