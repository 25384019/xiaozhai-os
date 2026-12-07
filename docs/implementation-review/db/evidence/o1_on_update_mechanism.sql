-- ============================================================
-- O. 机制证明（修正版）：UPDATE 真实改动列值、且未显式给 updated_at 赋值时，
--    MySQL 的 ON UPDATE CURRENT_TIMESTAMP(3) 会用「服务器本地时区(+08)」填值；
--    显式 SET updated_at = UTC_TIMESTAMP(3) 时才写 UTC。
-- 全部在事务内，最后 ROLLBACK，不留痕。
-- ============================================================
SELECT '=== O0. 目标行当前值 ===' AS step;
SELECT session_id, title, created_at, updated_at, UTC_TIMESTAMP(3) AS utc_now,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08)' ELSE 'UTC' END AS basis_before
FROM chat_session WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';

START TRANSACTION;
SELECT '=== O1. 真实改动 title、不显式赋值 updated_at → ON UPDATE 触发 ===' AS step;
UPDATE chat_session SET title = CONCAT(title, '-probe')
 WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';
SELECT session_id, title, created_at, updated_at, UTC_TIMESTAMP(3) AS utc_now,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
            THEN 'LOCAL(+08) —— ON UPDATE 用服务器时区填值（与 Java 写入的 UTC 差 8h）'
            ELSE 'UTC' END AS basis_after_update
FROM chat_session WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';

SELECT '=== O2. 对照：显式 SET updated_at = UTC_TIMESTAMP(3) → 写入 UTC ===' AS step;
UPDATE chat_session SET title = CONCAT(title, '-probe2'), updated_at = UTC_TIMESTAMP(3)
 WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';
SELECT session_id, title, created_at, updated_at, UTC_TIMESTAMP(3) AS utc_now,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
            THEN 'LOCAL(+08)' ELSE 'UTC —— 显式赋值时尊重写入值' END AS basis_after_explicit
FROM chat_session WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';
ROLLBACK;

SELECT '=== O3. 回滚后确认未留痕（title / updated_at 保持原值） ===' AS step;
SELECT session_id, title, created_at, updated_at,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08)' ELSE 'UTC' END AS basis
FROM chat_session WHERE session_id='chs_681b75e70bd4487abad5801afeed637b';

SELECT '=== O4. 环境事实 ===' AS step;
SELECT @@session.time_zone AS session_tz, @@global.time_zone AS global_tz,
       NOW(3) AS server_local, UTC_TIMESTAMP(3) AS server_utc,
       TIMESTAMPDIFF(HOUR, UTC_TIMESTAMP(3), NOW(3)) AS offset_hours;