-- ============================================================
-- B1 文档删除即不可搜：直接跑 KbChunkMapper.xml 里的检索 SQL
-- 数据现状：'北极星' 只出现在 2 个 DELETED 文档的分片里
-- ============================================================
SELECT '--- 命中前：按 doc 状态统计 chunk ---' AS section;
SELECT d.status, COUNT(*) AS chunks, SUM(MATCH(c.chunk_text) AGAINST('+北极星*' IN BOOLEAN MODE) > 0) AS match_hits
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id AND d.owner_id = c.owner_id
WHERE c.owner_id = 'usr_demo_alice'
GROUP BY d.status;

SELECT '--- 实际 search SQL（含 status=ACTIVE + current_revision_id 双约束） ---' AS section;
SELECT c.chunk_id, c.doc_id, c.revision_id, c.chunk_index, c.char_start, c.char_end
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+北极星*' IN BOOLEAN MODE)
ORDER BY MATCH(c.chunk_text) AGAINST('+北极星*' IN BOOLEAN MODE) DESC
LIMIT 20;

SELECT '--- 对照：去掉 status 约束后应能命中（证明索引与数据本身有效） ---' AS section;
SELECT c.chunk_id, c.doc_id, d.status
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND MATCH(c.chunk_text) AGAINST('+北极星*' IN BOOLEAN MODE)
LIMIT 20;

SELECT '--- 对照：bob 的文档用 alice 的 owner 过滤必须 0 行（owner 隔离） ---' AS section;
SELECT COUNT(*) AS bob_doc_visible_to_alice
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+Mock* +Agent*' IN BOOLEAN MODE);