-- ============================================================
-- A 补充：结构层面的硬事实（只读）
-- ============================================================

SELECT '=== A1. 表数量 / 引擎 / 字符集（应为 39 张 / InnoDB / utf8mb4_0900_ai_ci） ===' AS section;
SELECT COUNT(*) AS table_count FROM information_schema.tables WHERE table_schema='xiaozhaios';
SELECT engine, table_collation, COUNT(*) AS n
FROM information_schema.tables WHERE table_schema='xiaozhaios'
GROUP BY engine, table_collation;

SELECT '=== A2. 全库外键约束（schema.sql 用 SET FOREIGN_KEY_CHECKS=0 且不建 FK，这里应 0 条） ===' AS section;
SELECT COUNT(*) AS fk_count FROM information_schema.table_constraints
 WHERE constraint_schema='xiaozhaios' AND constraint_type='FOREIGN KEY';

SELECT '=== A3. CHECK 约束清单（应 3 条） ===' AS section;
SELECT tc.table_name, tc.constraint_name, cc.check_clause
FROM information_schema.table_constraints tc
JOIN information_schema.check_constraints cc
  ON cc.constraint_schema=tc.constraint_schema AND cc.constraint_name=tc.constraint_name
WHERE tc.constraint_schema='xiaozhaios' AND tc.constraint_type='CHECK'
ORDER BY tc.table_name;

SELECT '=== A4. 私有表 owner_id 的空值性（有 owner_id 的表都必须 NOT NULL） ===' AS section;
SELECT c.table_name, c.is_nullable
FROM information_schema.columns c
WHERE c.table_schema='xiaozhaios' AND c.column_name='owner_id'
ORDER BY c.is_nullable DESC, c.table_name;

SELECT '=== A5. FULLTEXT 索引明细 ===' AS section;
SELECT table_name, index_name, index_type, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
FROM information_schema.statistics
WHERE table_schema='xiaozhaios' AND index_type='FULLTEXT'
GROUP BY table_name, index_name, index_type;

SELECT '=== A6. 全文索引解析器（SHOW CREATE TABLE 里的 WITH PARSER ngram） ===' AS section;
SHOW CREATE TABLE kb_chunk;

SELECT '=== A7. ngram 分词器配置 ===' AS section;
SHOW VARIABLES LIKE 'ngram_token_size';

SELECT '=== A8. 全文检索可用性实测（ngram_token_size=2 → 双字词可命中，单字不可） ===' AS section;
SELECT '双字「北极」命中的 chunk 数' AS probe, COUNT(*) AS n
  FROM kb_chunk WHERE MATCH(chunk_text) AGAINST('北极' IN BOOLEAN MODE)
UNION ALL
SELECT '三字「北极星」命中的 chunk 数', COUNT(*)
  FROM kb_chunk WHERE MATCH(chunk_text) AGAINST('北极星' IN BOOLEAN MODE)
UNION ALL
SELECT '英文「SSE」命中的 chunk 数', COUNT(*)
  FROM kb_chunk WHERE MATCH(chunk_text) AGAINST('SSE' IN BOOLEAN MODE);

SELECT '=== A9. 检索 SQL 的执行计划（确认走 ft_kb_chunk_text） ===' AS section;
EXPLAIN
SELECT c.chunk_id
FROM kb_chunk c
INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id = 'usr_demo_bob'
  AND d.status = 'ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+笔记*' IN BOOLEAN MODE)
ORDER BY MATCH(c.chunk_text) AGAINST('+笔记*' IN BOOLEAN MODE) DESC
LIMIT 10;

SELECT '=== A10. 每张表的列数 / 索引数（供报告逐表核对） ===' AS section;
SELECT t.table_name,
       (SELECT COUNT(*) FROM information_schema.columns c
         WHERE c.table_schema=t.table_schema AND c.table_name=t.table_name) AS col_cnt,
       (SELECT COUNT(DISTINCT s.index_name) FROM information_schema.statistics s
         WHERE s.table_schema=t.table_schema AND s.table_name=t.table_name) AS idx_cnt,
       (SELECT COUNT(*) FROM information_schema.statistics s
         WHERE s.table_schema=t.table_schema AND s.table_name=t.table_name AND s.index_type='FULLTEXT') AS ft_cnt,
       (SELECT COUNT(*) FROM information_schema.columns c
         WHERE c.table_schema=t.table_schema AND c.table_name=t.table_name AND c.column_name='owner_id') AS owner_id_cnt
FROM information_schema.tables t
WHERE t.table_schema='xiaozhaios'
ORDER BY t.table_name;