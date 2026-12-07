-- ============================================================
-- B2a  kb_document.version 乐观锁：陈旧版本必须 0 行；正确版本 1 行（全部回滚）
-- 目标：doc_4a41ccce88ac44e7a52f54ba29cec451 (usr_demo_alice, ACTIVE, version=1)
-- SQL 结构与 KbService.updateDocument 的 LambdaUpdateWrapper 完全一致
-- ============================================================
SET SESSION innodb_lock_wait_timeout = 3;

SELECT '=== 0. 执行前（只读） ===' AS step;
SELECT doc_id, owner_id, title, version, status, current_revision_id
FROM kb_document WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451';

SELECT '=== 1. 陈旧版本 version-1=0 条件更新 → 期望 affected_rows=0 ===' AS step;
START TRANSACTION;
UPDATE kb_document
   SET title = title, version = 0 + 1, updated_at = NOW(3)
 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451'
   AND version=0
   AND status='ACTIVE';
SELECT ROW_COUNT() AS affected_rows_stale;
ROLLBACK;

SELECT '=== 2. 正确版本 version=1 条件更新 → 期望 affected_rows=1（随后回滚） ===' AS step;
START TRANSACTION;
UPDATE kb_document
   SET title = title, version = 1 + 1, updated_at = NOW(3)
 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451'
   AND version=1
   AND status='ACTIVE';
SELECT ROW_COUNT() AS affected_rows_correct;
SELECT version AS version_inside_tx FROM kb_document WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451';
ROLLBACK;

SELECT '=== 3. 回滚后确认 version 仍为 1（未留痕） ===' AS step;
SELECT doc_id, version, status FROM kb_document WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451';

SELECT '=== 4. 语义等价性：同一 version 连续两次条件更新，第 2 次必为空 ===' AS step;
SELECT '（单连接内模拟两个请求先后到达，第 1 个成功把 version 改成 2，第 2 个仍然拿旧 version=1）' AS note;
START TRANSACTION;
UPDATE kb_document SET title=title, version = version + 1 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451' AND version=1 AND status='ACTIVE';
SELECT ROW_COUNT() AS req1_rows;
UPDATE kb_document SET title=title, version = version + 1 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451' AND version=1 AND status='ACTIVE';
SELECT ROW_COUNT() AS req2_rows;
ROLLBACK;