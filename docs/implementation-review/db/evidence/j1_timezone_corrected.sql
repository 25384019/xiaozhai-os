-- ============================================================
-- J. 时区混写的精确复核（修正 I/E4 里用 NOW() 比较 UTC 值的口径错误）
-- 关键：Java 写入的时间是 UTC；DB DEFAULT CURRENT_TIMESTAMP(3) 写入的是会话时区(SYSTEM=+08)
-- 因此「判断过期」必须用 UTC_TIMESTAMP(3)，不能用 NOW(3)
-- ============================================================
SELECT '=== J0. 两种时钟 ===' AS step;
SELECT NOW(3) AS local_now, UTC_TIMESTAMP(3) AS utc_now,
       TIMESTAMPDIFF(HOUR, UTC_TIMESTAMP(3), NOW(3)) AS offset_hours;

SELECT '=== J1. 审批过期：用 UTC 比较（正确口径）→ 期望 0 ===' AS step;
SELECT COUNT(*) AS pending_expired_utc_basis
FROM auth_approval WHERE status='PENDING' AND expires_at < UTC_TIMESTAMP(3);

SELECT '=== J2. 审批过期：用 NOW() 比较（错误口径，会把 8 小时后的单子误判为过期） ===' AS step;
SELECT COUNT(*) AS pending_expired_local_basis
FROM auth_approval WHERE status='PENDING' AND expires_at < NOW(3);

SELECT '=== J3. PENDING 审批的真实剩余时间（UTC 口径） ===' AS step;
SELECT approval_id, owner_id, status, expires_at, UTC_TIMESTAMP(3) AS utc_now,
       TIMESTAMPDIFF(MINUTE, UTC_TIMESTAMP(3), expires_at) AS minutes_left
FROM auth_approval WHERE status='PENDING' ORDER BY expires_at;

SELECT '=== J4. 会话过期：UTC 口径（期望 0 条已过期仍 ACTIVE） ===' AS step;
SELECT COUNT(*) AS active_but_expired_utc
FROM auth_session WHERE status='ACTIVE' AND expires_at < UTC_TIMESTAMP(3);

SELECT '=== J5. 会话过期：NOW() 口径（错误口径，会误判） ===' AS step;
SELECT COUNT(*) AS active_but_expired_local
FROM auth_session WHERE status='ACTIVE' AND expires_at < NOW(3);

SELECT '=== J6. 结论用的对照表：受影响的 created_at 列（DB 默认值写入本地时间） ===' AS step;
SELECT 'kb_document' AS t, 'created_at' AS col, COUNT(*) AS rows_local
  FROM kb_document WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'kb_revision','created_at', COUNT(*) FROM kb_revision WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'kb_chunk','created_at', COUNT(*) FROM kb_chunk WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'file_object','created_at', COUNT(*) FROM file_object WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'file_version','created_at', COUNT(*) FROM file_version WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'auth_session','created_at', COUNT(*) FROM auth_session WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'auth_grant','created_at', COUNT(*) FROM auth_grant WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
UNION ALL SELECT 'prod_timer_session','created_at', COUNT(*) FROM prod_timer_session WHERE created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR;

SELECT '=== J7. 反证：Java 显式写入 created_at 的表，全部是 UTC（差值≈0 分钟） ===' AS step;
SELECT 'task_run' AS t, MIN(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))) AS min_delta_min,
       MAX(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))) AS max_delta_min
FROM task_run
UNION ALL SELECT 'chat_session', MIN(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))), MAX(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))) FROM chat_session
UNION ALL SELECT 'mem_entry', MIN(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))), MAX(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))) FROM mem_entry
UNION ALL SELECT 'sys_audit_event', MIN(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))), MAX(ABS(TIMESTAMPDIFF(MINUTE, created_at, UTC_TIMESTAMP(3)))) FROM sys_audit_event;

SELECT '=== J8. 同一张表混用两种基准：ai_provider_config 按 created_at 升序的实际返回顺序 ===' AS step;
SELECT provider_id, name, created_at,
       CASE WHEN created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08,seed默认)' ELSE 'UTC(Java)' END AS tz_basis
FROM ai_provider_config ORDER BY created_at ASC;