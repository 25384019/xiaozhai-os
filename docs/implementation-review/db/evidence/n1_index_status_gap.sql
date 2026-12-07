-- ============================================================
-- N. 「index_status=INDEXED 但 0 分片」的一致性缺口
-- MarkdownChunker 只把「非标题行」攒进 buffer；纯标题文档（如 "# 标题\n"）不产生任何分片，
-- 但 createRevision 无条件写 index_status='INDEXED' → 文档看起来已索引，实际永远搜不到。
-- ============================================================
SELECT '=== N1. 计数：INDEXED 但没有任何分片的 revision ===' AS step;
SELECT COUNT(*) AS indexed_but_zero_chunks
FROM kb_revision r
WHERE r.index_status='INDEXED'
  AND NOT EXISTS (SELECT 1 FROM kb_chunk c WHERE c.revision_id = r.revision_id);

SELECT '=== N2. 明细（区分「内容为空」与「纯标题」） ===' AS step;
SELECT r.doc_id, d.title, r.revision_id, r.index_status,
       CHAR_LENGTH(COALESCE(r.content_markdown,'')) AS content_len,
       r.content_markdown,
       CASE
         WHEN TRIM(COALESCE(r.content_markdown,'')) = '' THEN '内容其实为空（合理）'
         WHEN TRIM(r.content_markdown) REGEXP '^(#[[:space:]]+[^\\n]*[[:space:]]*)+$' THEN '纯标题无正文（应标 SKIPPED 却标 INDEXED）'
         ELSE '有正文却无分片（异常）'
       END AS judgement
FROM kb_revision r
JOIN kb_document d ON d.doc_id = r.doc_id
WHERE r.index_status='INDEXED'
  AND NOT EXISTS (SELECT 1 FROM kb_chunk c WHERE c.revision_id = r.revision_id)
ORDER BY content_len DESC;

SELECT '=== N3. 这些文档是否 ACTIVE（ACTIVE 才会被检索 SQL 考虑，但无分片=永远搜不到） ===' AS step;
SELECT d.status, COUNT(*) AS docs
FROM kb_document d
WHERE d.status='ACTIVE'
  AND d.current_revision_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM kb_chunk c WHERE c.revision_id = d.current_revision_id)
GROUP BY d.status;

SELECT '=== N4. 反向校验：产生分片的 revision 是否都被标 INDEXED ===' AS step;
SELECT r.index_status, COUNT(*) AS revisions, SUM(cnt) AS total_chunks
FROM kb_revision r
JOIN (SELECT revision_id, COUNT(*) AS cnt FROM kb_chunk GROUP BY revision_id) x
  ON x.revision_id = r.revision_id
GROUP BY r.index_status;

SELECT '=== N5. 判定影响面：若用户用这些文档的唯一正文词检索 ===' AS step;
SELECT '纯标题文档的标题词无法被 chunk 索引命中（只有正文进 chunk_text）' AS note;
SELECT d.doc_id, d.title,
       (SELECT COUNT(*) FROM kb_chunk c WHERE c.doc_id=d.doc_id) AS any_chunks,
       (SELECT COUNT(*) FROM kb_chunk c WHERE c.doc_id=d.doc_id AND c.revision_id=d.current_revision_id) AS current_chunks
FROM kb_document d
WHERE d.status='ACTIVE'
  AND NOT EXISTS (SELECT 1 FROM kb_chunk c WHERE c.revision_id = d.current_revision_id)
LIMIT 10;