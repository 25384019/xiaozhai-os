-- ============================================================
-- I. 时间语义扫描：created_at 是否存在「UTC 与本地时间混写」
-- 证据来源：DB 会话时区=SYSTEM(+08:00)，Java 侧多数服务用 LocalDateTime.now(ZoneOffset.UTC)
--   若某行 created_at 由 DB DEFAULT CURRENT_TIMESTAMP(3) 生成 → 本地时间(+08)
--   若某行 created_at 由 Java 显式 setCreatedAt(utcNow()) 生成 → UTC
-- 判定：created_at 与 UTC_TIMESTAMP() 的差 > 4 小时 视为「本地时间写入」
-- ============================================================
SELECT '=== I0. 服务器时钟 ===' AS step;
SELECT NOW(3) AS db_now_local, UTC_TIMESTAMP(3) AS db_now_utc,
       TIMESTAMPDIFF(HOUR, UTC_TIMESTAMP(3), NOW(3)) AS server_offset_hours;

SELECT '=== I1. 同一条 row 内 created_at 与 updated_at 的偏差（>4 小时即为混写） ===' AS step;
SELECT 'kb_document' AS t, doc_id AS id, created_at, updated_at,
       TIMESTAMPDIFF(MINUTE, created_at, updated_at) AS delta_min
FROM kb_document WHERE ABS(TIMESTAMPDIFF(HOUR, created_at, updated_at)) > 4
UNION ALL
SELECT 'file_object', file_id, created_at, updated_at, TIMESTAMPDIFF(MINUTE, created_at, updated_at)
FROM file_object WHERE ABS(TIMESTAMPDIFF(HOUR, created_at, updated_at)) > 4
UNION ALL
SELECT 'auth_session', session_id, created_at, last_seen_at, TIMESTAMPDIFF(MINUTE, created_at, last_seen_at)
FROM auth_session WHERE ABS(TIMESTAMPDIFF(HOUR, created_at, last_seen_at)) > 4
UNION ALL
SELECT 'prod_timer_session', timer_id, created_at, updated_at, TIMESTAMPDIFF(MINUTE, created_at, updated_at)
FROM prod_timer_session WHERE ABS(TIMESTAMPDIFF(HOUR, created_at, updated_at)) > 4
UNION ALL
SELECT 'ai_provider_config', provider_id, created_at, updated_at, TIMESTAMPDIFF(MINUTE, created_at, updated_at)
FROM ai_provider_config WHERE ABS(TIMESTAMPDIFF(HOUR, created_at, updated_at)) > 4
LIMIT 30;

SELECT '=== I2. 逐表统计「本地时间写入」的行数（created_at 相对 UTC 快 >4h） ===' AS step;
SELECT 'kb_document' AS t, SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR) AS local_tz_rows, COUNT(*) AS total FROM kb_document
UNION ALL SELECT 'kb_revision', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM kb_revision
UNION ALL SELECT 'kb_chunk', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM kb_chunk
UNION ALL SELECT 'file_object', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM file_object
UNION ALL SELECT 'file_version', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM file_version
UNION ALL SELECT 'auth_session', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM auth_session
UNION ALL SELECT 'auth_grant', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM auth_grant
UNION ALL SELECT 'auth_approval', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM auth_approval
UNION ALL SELECT 'sys_user', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM sys_user
UNION ALL SELECT 'sys_config', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM sys_config
UNION ALL SELECT 'ext_tool_definition', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM ext_tool_definition
UNION ALL SELECT 'ai_provider_config', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM ai_provider_config
UNION ALL SELECT 'chat_session', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM chat_session
UNION ALL SELECT 'chat_message', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM chat_message
UNION ALL SELECT 'mem_entry', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM mem_entry
UNION ALL SELECT 'task_run', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM task_run
UNION ALL SELECT 'task_event_log', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM task_event_log
UNION ALL SELECT 'agent_run', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM agent_run
UNION ALL SELECT 'sys_audit_event', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM sys_audit_event
UNION ALL SELECT 'ai_model_usage', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM ai_model_usage
UNION ALL SELECT 'prod_timer_session', SUM(created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM prod_timer_session
ORDER BY local_tz_rows DESC, t;

SELECT '=== I3. 最直观的反例：同一张表里两种时间基准并存（ai_provider_config） ===' AS step;
SELECT provider_id, name, created_at,
       CASE WHEN created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08, DB默认)'
            ELSE 'UTC(Java写入)' END AS tz_basis
FROM ai_provider_config ORDER BY created_at;

SELECT '=== I4. 最直观的反例：同一行内 created_at(本地) 与 updated_at(UTC) 相差 -8 小时 ===' AS step;
SELECT doc_id, created_at, updated_at,
       TIMESTAMPDIFF(MINUTE, created_at, updated_at) AS delta_min,
       'created_at 由 DB DEFAULT 生成(本地 +08) / updated_at 由 Java 写入(UTC) → 同一行差 480 分钟' AS explanation
FROM kb_document
ORDER BY created_at DESC LIMIT 5;

SELECT '=== I5. 按 created_at 排序的接口会受影响的体现（auth_session 最近会话顺序） ===' AS step;
SELECT session_id, owner_id, created_at, last_seen_at,
       TIMESTAMPDIFF(MINUTE, created_at, last_seen_at) AS delta_min
FROM auth_session ORDER BY created_at DESC LIMIT 5;
-- 注意：本文件是首轮口径（用 NOW() 比较 UTC 值）。审批过期统计已在 j1_timezone_corrected.sql 用 UTC_TIMESTAMP(3) 修正，以 j1 为准。
