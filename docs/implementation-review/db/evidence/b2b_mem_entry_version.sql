-- ============================================================
-- B2b  mem_entry.version 乐观锁 + owner 隔离（全部回滚）
-- 目标：mem_a113a465d1b34e9c834f2e7d8cff706a (usr_demo_alice, CONFIRMED, version=1)
-- SQL 结构对齐 MemoryService.patch / revoke
-- ============================================================
SET SESSION innodb_lock_wait_timeout = 3;

SELECT '=== 0. 执行前（只读） ===' AS step;
SELECT memory_id, owner_id, topic_key, status, version, allow_external_send
FROM mem_entry WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a';

SELECT '=== 1. PATCH 用陈旧 version=0 → 期望 0 行 ===' AS step;
START TRANSACTION;
UPDATE mem_entry SET allow_external_send=0, version=version+1, updated_at=NOW(3)
 WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a'
   AND owner_id='usr_demo_alice' AND version=0;
SELECT ROW_COUNT() AS patch_stale_rows;
ROLLBACK;

SELECT '=== 2. DELETE(撤销) 用陈旧 version=0 → 期望 0 行 ===' AS step;
START TRANSACTION;
UPDATE mem_entry SET status='REVOKED', allow_external_send=0, version=version+1, updated_at=NOW(3)
 WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a'
   AND owner_id='usr_demo_alice' AND version=0;
SELECT ROW_COUNT() AS revoke_stale_rows;
ROLLBACK;

SELECT '=== 3. 跨用户：正确 version 但 owner=bob → 期望 0 行（隔离） ===' AS step;
START TRANSACTION;
UPDATE mem_entry SET status='REVOKED', version=version+1
 WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a'
   AND owner_id='usr_demo_bob' AND version=1;
SELECT ROW_COUNT() AS cross_owner_rows;
ROLLBACK;

SELECT '=== 4. 正确 version=1 + 正确 owner → 期望 1 行（对照，随后回滚） ===' AS step;
START TRANSACTION;
UPDATE mem_entry SET status='CONFIRMED', allow_external_send=0, version=version+1, updated_at=NOW(3)
 WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a'
   AND owner_id='usr_demo_alice' AND version=1;
SELECT ROW_COUNT() AS correct_rows;
SELECT version AS inside_tx FROM mem_entry WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a';
ROLLBACK;

SELECT '=== 5. 回滚后确认未留痕 ===' AS step;
SELECT memory_id, status, version, allow_external_send
FROM mem_entry WHERE memory_id='mem_a113a465d1b34e9c834f2e7d8cff706a';