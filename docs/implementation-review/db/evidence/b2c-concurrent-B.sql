-- B2c-B 并发写 B：锁等待超时 2s，期望 ERROR 1205（被串行化，不会丢失更新）
SET SESSION innodb_lock_wait_timeout = 2;
START TRANSACTION;
UPDATE kb_document SET title=title, version = 1 + 1
 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451' AND version=1 AND status='ACTIVE';
SELECT ROW_COUNT() AS session_B_rows;
ROLLBACK;