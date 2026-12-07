-- B2c-A 并发写 A：先拿到行锁，SLEEP 3s 后再回滚
-- 目标 doc_4a41ccce88ac44e7a52f54ba29cec451 (version=1)
SET SESSION innodb_lock_wait_timeout = 5;
START TRANSACTION;
UPDATE kb_document SET title=title, version = 1 + 1
 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451' AND version=1 AND status='ACTIVE';
SELECT ROW_COUNT() AS session_A_rows;
SELECT SLEEP(3) AS session_A_hold_3s;
ROLLBACK;
SELECT 'A rolled back' AS session_A_done;