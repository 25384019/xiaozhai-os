-- ============================================================
-- B2d  music_queue_state.version 乐观锁（事务内建临时行，最后 ROLLBACK，不留痕）
-- SQL 结构对齐 MusicService.updateQueue
-- ============================================================
SELECT '=== 0. 执行前：该表当前行数（空态） ===' AS step;
SELECT COUNT(*) AS rows_before FROM music_queue_state;

START TRANSACTION;
SELECT '=== 1. 事务内插入 version=1 的队列行 ===' AS step;
INSERT INTO music_queue_state
  (queue_id, owner_id, device_id, track_ids_json, current_index, position_sec, play_mode, volume, version)
VALUES
  ('mqs_dbaudit_probe','usr_demo_bob','dbaudit-dev','[]',0,0.000,'SEQUENCE',1.000,1);
SELECT queue_id, version, current_index FROM music_queue_state WHERE queue_id='mqs_dbaudit_probe';

SELECT '=== 2. 用 version=1 条件更新 → 期望 1 行 ===' AS step;
UPDATE music_queue_state SET current_index=1, version=version+1
 WHERE queue_id='mqs_dbaudit_probe' AND version=1;
SELECT ROW_COUNT() AS first_update_rows;

SELECT '=== 3. 再用过期 version=1 条件更新 → 期望 0 行（拒绝旧版本） ===' AS step;
UPDATE music_queue_state SET current_index=2, version=version+1
 WHERE queue_id='mqs_dbaudit_probe' AND version=1;
SELECT ROW_COUNT() AS stale_update_rows;

SELECT '=== 4. 事务内看到 version=2 / current_index=1（旧写未生效） ===' AS step;
SELECT version, current_index FROM music_queue_state WHERE queue_id='mqs_dbaudit_probe';
ROLLBACK;

SELECT '=== 5. 回滚后确认无残留 ===' AS step;
SELECT COUNT(*) AS rows_after FROM music_queue_state;
SELECT COUNT(*) AS probe_rows_left FROM music_queue_state WHERE queue_id='mqs_dbaudit_probe';