-- ============================================================
-- B1c 「旧修订不可搜」实测（全部只读）
-- 文档 doc_e555115f1527407691216752a01c72ac
--   status=ACTIVE，current_revision = rev_dda81df12e0c478bb10127253d9ad1d9（0 个分片）
--   旧修订 rev_bf1d1edabf2f44e6921a1b15c4a3d3d4 仍有 1 个分片，含独有词「引用定位4301」
-- 预期：actual search SQL 命中 0；去掉 current_revision_id 约束后可命中 1 → 证明旧修订被过滤
-- ============================================================
SELECT '=== 0. 事实：旧修订分片存在，当前修订无分片 ===' AS step;
SELECT d.doc_id, d.status, d.current_revision_id,
       r.revision_id, r.revision_no,
       (r.revision_id = d.current_revision_id) AS is_current,
       COUNT(c.chunk_id) AS chunks
FROM kb_document d
JOIN kb_revision r ON r.doc_id = d.doc_id
LEFT JOIN kb_chunk c ON c.revision_id = r.revision_id
WHERE d.doc_id = 'doc_e555115f1527407691216752a01c72ac'
GROUP BY d.doc_id, d.status, d.current_revision_id, r.revision_id, r.revision_no
ORDER BY r.revision_no;

SELECT '=== 1. 实际 search SQL（含 current_revision_id 约束）→ 期望 0 行 ===' AS step;
SELECT c.chunk_id, c.revision_id, LEFT(c.chunk_text,30) AS excerpt
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+引用定位4301*' IN BOOLEAN MODE);
SELECT COUNT(*) AS hits_with_current_revision_filter
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+引用定位4301*' IN BOOLEAN MODE);

SELECT '=== 2. 对照：去掉 current_revision_id 约束 → 期望 1 行（旧修订确实还能被索引命中） ===' AS step;
SELECT c.chunk_id, c.revision_id, LEFT(c.chunk_text,30) AS excerpt
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND MATCH(c.chunk_text) AGAINST('+引用定位4301*' IN BOOLEAN MODE);

SELECT '=== 3. LIKE 兜底分支同样受双约束保护 → 期望 0 行 ===' AS step;
SELECT COUNT(*) AS like_hits_with_filters
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND c.chunk_text LIKE '%引用定位4301%';

SELECT '=== 4. LIKE 兜底去掉 current_revision_id → 期望 1 行 ===' AS step;
SELECT COUNT(*) AS like_hits_without_rev_filter
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_alice'
  AND d.status = 'ACTIVE'
  AND c.chunk_text LIKE '%引用定位4301%';