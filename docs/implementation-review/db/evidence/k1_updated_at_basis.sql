-- ============================================================
-- K. updated_at 的基准混写（比 created_at 更危险：直接影响「最近/排序」）
-- 机制：DDL 上 updated_at 带 ON UPDATE CURRENT_TIMESTAMP(3)，
--       MySQL 在「UPDATE 语句未显式给 updated_at 赋值」时用服务器本地时区(+08)填值；
--       而 Java 侧显式 setUpdatedAt(utcNow()) 时写的是 UTC。
--       两者混在同一列 → 同一列的数值基准不一致 → ORDER BY updated_at 失真。
-- 判定：updated_at 比 UTC_TIMESTAMP(3) 快 > 4 小时 = 本地时间写入
-- ============================================================
SELECT '=== K0. 当前 UTC 与本地时钟 ===' AS step;
SELECT UTC_TIMESTAMP(3) AS utc_now, NOW(3) AS local_now;

SELECT '=== K1. updated_at 基准确认：chat_session（同表两种基准） ===' AS step;
SELECT session_id, title, created_at, updated_at,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08)' ELSE 'UTC' END AS updated_basis,
       CASE WHEN created_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 'LOCAL(+08)' ELSE 'UTC' END AS created_basis
FROM chat_session ORDER BY updated_at DESC LIMIT 6;

SELECT '=== K2. 由于混写，ORDER BY updated_at DESC 的首行其实是「更早」的会话 ===' AS step;
SELECT session_id, title, updated_at,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
            THEN CONCAT('该值按本地+08存储，真实 UTC = ', DATE_SUB(updated_at, INTERVAL 8 HOUR))
            ELSE CONCAT('该值按 UTC 存储，真实 UTC = ', updated_at) END AS real_utc
FROM chat_session ORDER BY updated_at DESC LIMIT 3;

SELECT '=== K3. 逐表统计 updated_at 为「本地时间」的行数 ===' AS step;
SELECT 'chat_session' AS t, SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR) AS local_rows, COUNT(*) AS total FROM chat_session
UNION ALL SELECT 'kb_document', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM kb_document
UNION ALL SELECT 'file_object', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM file_object
UNION ALL SELECT 'auth_session', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM auth_session
UNION ALL SELECT 'task_run', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM task_run
UNION ALL SELECT 'mem_entry', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM mem_entry
UNION ALL SELECT 'agent_run', SUM(updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR), COUNT(*) FROM agent_run
UNION ALL SELECT 'chart_placeholder', NULL, NULL FROM (SELECT 1) x WHERE 1=0;

SELECT '=== K4. 触发路径静态证据：哪些 service 用 updateById 且未显式 set updated_at ===' AS step;
SELECT 'chat_session: 由 ChatSessionService.patch 显式 setUpdatedAt(utcNow()) → UTC；'
       '但 ChatService 第 163 行 sessionUpdate.setUpdatedAt(now) 同样 UTC；'
       '本行出现 LOCAL 说明存在「未显式赋值」的 UPDATE 路径（ON UPDATE 触发）' AS note;
SELECT '实测命中行（is_local=1）即证明该路径存在' AS note2;
SELECT session_id, title, updated_at,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR THEN 1 ELSE 0 END AS is_local
FROM chat_session
WHERE updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR;

SELECT '=== K5. 排序失真举证：按 updated_at DESC 取前 5（混写会让旧行排到前面） ===' AS step;
SELECT session_id, title,
       updated_at AS stored_value,
       CASE WHEN updated_at > UTC_TIMESTAMP(3) + INTERVAL 4 HOUR
            THEN DATE_SUB(updated_at, INTERVAL 8 HOUR) ELSE updated_at END AS real_utc_value
FROM chat_session ORDER BY updated_at DESC LIMIT 5;