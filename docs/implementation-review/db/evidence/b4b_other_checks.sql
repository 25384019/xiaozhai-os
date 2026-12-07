-- ============================================================
-- B0. 其余两个 CHECK 约束的实测（事务内违约 + ROLLBACK，不留痕）
-- ============================================================
SELECT '=== 1. kb_chunk CHECK: char_start >= 0 AND char_start < char_end ===' AS step;
SELECT CONSTRAINT_NAME, CHECK_CLAUSE FROM information_schema.check_constraints
 WHERE CONSTRAINT_SCHEMA='xiaozhaios' AND CONSTRAINT_NAME='chk_kb_chunk_offsets';

START TRANSACTION;
SELECT '--- 违约 1：char_start = char_end（应报 ERROR 3819） ---' AS sub;
UPDATE kb_chunk SET char_start = char_end
 WHERE chunk_id='chk_303dfe78d8314b9ebf7323acc747c845';
ROLLBACK;

START TRANSACTION;
SELECT '--- 违约 2：char_start = -1（应报 ERROR 3819） ---' AS sub;
UPDATE kb_chunk SET char_start = -1
 WHERE chunk_id='chk_303dfe78d8314b9ebf7323acc747c845';
ROLLBACK;

SELECT '--- 回滚后原值 ---' AS sub;
SELECT chunk_id, char_start, char_end FROM kb_chunk
 WHERE chunk_id='chk_303dfe78d8314b9ebf7323acc747c845';

SELECT '=== 2. music_queue_state CHECK: 0 <= volume <= 1 ===' AS step;
SELECT CONSTRAINT_NAME, CHECK_CLAUSE FROM information_schema.check_constraints
 WHERE CONSTRAINT_SCHEMA='xiaozhaios' AND CONSTRAINT_NAME='chk_music_queue_volume';

START TRANSACTION;
SELECT '--- 违约：volume = 1.5（应报 ERROR 3819；表当前无行，先造 probe 行） ---' AS sub;
INSERT INTO music_queue_state
  (queue_id, owner_id, device_id, track_ids_json, current_index, position_sec, play_mode, volume, version)
VALUES ('mqs_dbaudit_probe2','usr_demo_bob','dbaudit-dev','[]',0,0.000,'SEQUENCE',1.000,1);
UPDATE music_queue_state SET volume = 1.500 WHERE queue_id='mqs_dbaudit_probe2';
ROLLBACK;

START TRANSACTION;
SELECT '--- 违约：volume = -0.1（应报 ERROR 3819） ---' AS sub;
INSERT INTO music_queue_state
  (queue_id, owner_id, device_id, track_ids_json, current_index, position_sec, play_mode, volume, version)
VALUES ('mqs_dbaudit_probe3','usr_demo_bob','dbaudit-dev','[]',0,0.000,'SEQUENCE',1.000,1);
UPDATE music_queue_state SET volume = -0.100 WHERE queue_id='mqs_dbaudit_probe3';
ROLLBACK;

SELECT '--- 回滚后确认无残留行 ---' AS sub;
SELECT COUNT(*) AS rows_now FROM music_queue_state;