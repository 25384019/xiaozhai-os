-- ============================================================
-- H. FileService 配额条件更新语义实测（与代码逐字符同构，事务内 ROLLBACK）
-- 代码：UPDATE file_workspace SET used_bytes = used_bytes + N
--        WHERE workspace_id=? AND used_bytes + N <= quota_bytes
-- 预期：超配额 → 0 行；配额内 → 1 行
-- ============================================================
SELECT '=== H0. 现状 ===' AS step;
SELECT workspace_id, used_bytes, quota_bytes, quota_bytes - used_bytes AS headroom
FROM file_workspace WHERE workspace_id='fws_bob_default';

SELECT '=== H1. 申请 1 字节（配额内）→ 期望 1 行 ===' AS step;
START TRANSACTION;
UPDATE file_workspace SET used_bytes = used_bytes + 1
 WHERE workspace_id='fws_bob_default' AND used_bytes + 1 <= quota_bytes;
SELECT ROW_COUNT() AS in_quota_rows;
SELECT used_bytes FROM file_workspace WHERE workspace_id='fws_bob_default';
ROLLBACK;

SELECT '=== H2. 申请 headroom+1 字节（刚超配额）→ 期望 0 行 ===' AS step;
START TRANSACTION;
UPDATE file_workspace SET used_bytes = used_bytes + (quota_bytes - used_bytes + 1)
 WHERE workspace_id='fws_bob_default' AND used_bytes + (quota_bytes - used_bytes + 1) <= quota_bytes;
SELECT ROW_COUNT() AS over_quota_rows;
SELECT used_bytes, quota_bytes FROM file_workspace WHERE workspace_id='fws_bob_default';
ROLLBACK;

SELECT '=== H3. 申请恰好 headroom 字节（边界，应允许）→ 期望 1 行 ===' AS step;
START TRANSACTION;
UPDATE file_workspace SET used_bytes = used_bytes + (quota_bytes - used_bytes)
 WHERE workspace_id='fws_bob_default' AND used_bytes + (quota_bytes - used_bytes) <= quota_bytes;
SELECT ROW_COUNT() AS boundary_rows;
SELECT used_bytes, quota_bytes FROM file_workspace WHERE workspace_id='fws_bob_default';
ROLLBACK;

SELECT '=== H4. 回滚后确认未留痕 ===' AS step;
SELECT workspace_id, used_bytes, quota_bytes FROM file_workspace ORDER BY workspace_id;