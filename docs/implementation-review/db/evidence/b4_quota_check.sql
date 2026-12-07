-- ============================================================
-- B4 配额 CHECK 是否真生效（事务内制造越界，立刻 ROLLBACK，不留痕）
-- 目标行：fws_alice_default / used_bytes=32440 / quota_bytes=1073741824
-- ============================================================
SELECT '--- 现状 ---' AS section;
SELECT workspace_id, owner_id, used_bytes, quota_bytes, quota_bytes - used_bytes AS headroom
FROM file_workspace ORDER BY workspace_id;

START TRANSACTION;
SELECT '--- 越界写 1：used_bytes = quota_bytes + 1（期望被 CHECK 拒绝，ERROR 3819） ---' AS section;
UPDATE file_workspace SET used_bytes = quota_bytes + 1 WHERE workspace_id = 'fws_alice_default';
ROLLBACK;

START TRANSACTION;
SELECT '--- 越界写 2：used_bytes = -1（期望被 CHECK 拒绝，ERROR 3819） ---' AS section;
UPDATE file_workspace SET used_bytes = -1 WHERE workspace_id = 'fws_alice_default';
ROLLBACK;

START TRANSACTION;
SELECT '--- 边界值：used_bytes = quota_bytes（期望允许，随后回滚） ---' AS section;
UPDATE file_workspace SET used_bytes = quota_bytes WHERE workspace_id = 'fws_alice_default';
SELECT used_bytes, quota_bytes FROM file_workspace WHERE workspace_id = 'fws_alice_default';
ROLLBACK;

SELECT '--- 回滚后确认未留痕 ---' AS section;
SELECT workspace_id, used_bytes, quota_bytes FROM file_workspace ORDER BY workspace_id;