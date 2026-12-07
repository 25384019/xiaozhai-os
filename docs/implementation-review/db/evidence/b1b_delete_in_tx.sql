-- ============================================================
-- B1b 「删文即不可搜 / 旧修订不可搜」的事务内实测（全部 ROLLBACK）
-- 目标文档 doc_0edf55a66a3b49528a30cf200d55b7b9
--   owner=usr_demo_alice, status=ACTIVE, 当前修订 rev_3785aab7c0e449ff86da1dbc68d4f1b7
--   旧修订 rev_65ce6d0263aa4c6f81ae0210455c11f4（应被 current_revision_id 条件过滤掉）
-- ============================================================
SET SESSION innodb_lock_wait_timeout = 3;

SELECT '=== 0. 文档与其各修订的分片数 ===' AS step;
SELECT d.doc_id, d.status, d.current_revision_id,
       r.revision_id, r.revision_no,
       (SELECT COUNT(*) FROM kb_chunk c WHERE c.revision_id=r.revision_id) AS chunks
FROM kb_document d JOIN kb_revision r ON r.doc_id=d.doc_id
WHERE d.doc_id='doc_0edf55a66a3b49528a30cf200d55b7b9'
ORDER BY r.revision_no;

SELECT '=== 1. 删除前：actual search SQL 命中（应为 2 行，来自当前修订） ===' AS step;
SELECT c.chunk_id, c.revision_id, c.char_start, c.char_end, LEFT(c.chunk_text,24) AS excerpt
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id='usr_demo_alice'
  AND d.status='ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE)
ORDER BY MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE) DESC;

SELECT '=== 2. 旧修订分片确实存在，但被 current_revision_id 条件挡住（应为 2 行） ===' AS step;
SELECT c.chunk_id, c.revision_id, LEFT(c.chunk_text,24) AS excerpt
FROM kb_chunk c
WHERE c.doc_id='doc_0edf55a66a3b49528a30cf200d55b7b9'
  AND c.revision_id <> 'rev_3785aab7c0e449ff86da1dbc68d4f1b7'
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE);

SELECT '=== 3. 事务内把该文档置 DELETED → 同一检索 SQL 必须 0 行 ===' AS step;
START TRANSACTION;
UPDATE kb_document SET status='DELETED', deleted_at=NOW(3), updated_at=NOW(3)
 WHERE doc_id='doc_0edf55a66a3b49528a30cf200d55b7b9' AND status='ACTIVE';
SELECT ROW_COUNT() AS deleted_rows;
SELECT COUNT(*) AS hits_after_delete
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id='usr_demo_alice'
  AND d.status='ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE);

SELECT '=== 4. 对照：去掉 d.status 约束后仍能命中（证明分片未被物理删除，只是被过滤） ===' AS step;
SELECT COUNT(*) AS hits_without_status_filter
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id='usr_demo_alice'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE);
ROLLBACK;

SELECT '=== 5. 回滚后文档恢复 ACTIVE ===' AS step;
SELECT doc_id, status, current_revision_id FROM kb_document
 WHERE doc_id='doc_0edf55a66a3b49528a30cf200d55b7b9';