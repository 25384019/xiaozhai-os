-- ============================================================
-- G. 并发首建竞态（DB 层证据，全部 ROLLBACK，不留痕）
-- G1: music_queue_state 有唯一键 uk_music_queue_owner_device，
--     但 MusicService.putQueue 是「先 SELECT 后 INSERT」，两个并发首建会撞唯一键；
--     DuplicateKeyException 未被该服务捕获 → 落 GlobalExceptionHandler 兜底（500）。
-- G2: file_workspace 的 owner 索引是普通索引（非唯一），并发首建可能产生两条默认工作区。
-- ============================================================
SELECT '=== G1. 事实：music_queue_state 的唯一键 ===' AS step;
SELECT index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
FROM information_schema.statistics
WHERE table_schema='xiaozhaios' AND table_name='music_queue_state'
GROUP BY index_name, non_unique;

SELECT '=== G2. 事实：file_workspace 的 owner 索引非唯一 ===' AS step;
SELECT index_name, non_unique, GROUP_CONCAT(column_name ORDER BY seq_in_index) AS cols
FROM information_schema.statistics
WHERE table_schema='xiaozhaios' AND table_name='file_workspace'
GROUP BY index_name, non_unique;

SELECT '=== G3. 唯一键实测：同一 (owner_id, device_id) 插入两次，第二次必须 ERROR 1062 ===' AS step;
START TRANSACTION;
INSERT INTO music_queue_state
  (queue_id, owner_id, device_id, track_ids_json, current_index, position_sec, play_mode, volume, version)
VALUES ('mqs_dbaudit_race1','usr_demo_bob','dbaudit-race','[]',0,0.000,'SEQUENCE',1.000,1);
INSERT INTO music_queue_state
  (queue_id, owner_id, device_id, track_ids_json, current_index, position_sec, play_mode, volume, version)
VALUES ('mqs_dbaudit_race2','usr_demo_bob','dbaudit-race','[]',0,0.000,'SEQUENCE',1.000,1);
SELECT queue_id, owner_id, device_id, version FROM music_queue_state
 WHERE device_id='dbaudit-race';
ROLLBACK;

SELECT '=== G4. 回滚后确认无残留 ===' AS step;
SELECT COUNT(*) AS race_rows FROM music_queue_state WHERE device_id LIKE 'dbaudit%';