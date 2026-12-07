-- ============================================================
-- E. 额外的业务一致性抽查（只读，超出作业清单但能证明数据可信）
-- ============================================================
SELECT '=== E1. file_workspace.used_bytes 与 ACTIVE 文件实际字节数是否一致 ===' AS section;
SELECT w.workspace_id, w.owner_id, w.used_bytes,
       COALESCE(SUM(CASE WHEN f.status='ACTIVE' THEN f.size_bytes ELSE 0 END),0) AS active_bytes,
       COALESCE(SUM(CASE WHEN f.status='RECYCLED' THEN f.size_bytes ELSE 0 END),0) AS recycled_bytes,
       w.used_bytes - COALESCE(SUM(CASE WHEN f.status='ACTIVE' THEN f.size_bytes ELSE 0 END),0) AS delta
FROM file_workspace w
LEFT JOIN file_object f ON f.workspace_id = w.workspace_id
GROUP BY w.workspace_id, w.owner_id, w.used_bytes
ORDER BY w.workspace_id;

SELECT '=== E2. chat_message.last_seq 与 chat_stream_event 实际最大 seq 是否一致 ===' AS section;
SELECT m.message_id, m.status, m.last_seq,
       COALESCE(MAX(e.seq_id),0) AS max_event_seq,
       m.last_seq - COALESCE(MAX(e.seq_id),0) AS delta
FROM chat_message m
LEFT JOIN chat_stream_event e ON e.message_id = m.message_id
GROUP BY m.message_id, m.status, m.last_seq
HAVING delta <> 0 OR m.last_seq IS NULL;

SELECT '=== E3. task_run.latest_seq 与 task_event_log 实际最大 seq 是否一致（NULL 视为 0） ===' AS section;
SELECT t.task_run_id, t.status,
       COALESCE((SELECT MAX(seq_id) FROM task_event_log e WHERE e.task_run_id=t.task_run_id),0) AS max_seq,
       (SELECT COUNT(*) FROM task_event_log e WHERE e.task_run_id=t.task_run_id) AS events
FROM task_run t ORDER BY t.task_run_id;

SELECT '=== E4. 审批单状态分布 + 是否仍有 PENDING 过期未置 EXPIRED ===' AS section;
SELECT status, COUNT(*) AS n FROM auth_approval GROUP BY status ORDER BY status;
SELECT COUNT(*) AS pending_but_expired
FROM auth_approval WHERE status='PENDING' AND expires_at < NOW(3);

SELECT '=== E5. tool_invocation_attempt 回执状态分布（UNKNOWN_EFFECT / DISPATCHED 是否有残留） ===' AS section;
SELECT receipt_status, COUNT(*) AS n FROM tool_invocation_attempt GROUP BY receipt_status;

SELECT '=== E6. 租约当前实际值（执行中应只有极少数持锁，终态必须 NULL） ===' AS section;
SELECT status, sub_status, COUNT(*) AS rows_cnt,
       SUM(lease_owner IS NOT NULL) AS with_lease_owner,
       MIN(lease_version) AS min_ver, MAX(lease_version) AS max_ver
FROM task_run GROUP BY status, sub_status ORDER BY status, sub_status;

SELECT '=== E7. 唯一键冲突自检：应为 0 行（防止历史脏数据撞唯一约束） ===' AS section;
SELECT 'chat_stream_event(message_id,seq_id)' AS uk, COUNT(*) AS dup_groups FROM
 (SELECT message_id,seq_id FROM chat_stream_event GROUP BY message_id,seq_id HAVING COUNT(*)>1) x
UNION ALL
SELECT 'task_event_log(task_run_id,seq_id)', COUNT(*) FROM
 (SELECT task_run_id,seq_id FROM task_event_log GROUP BY task_run_id,seq_id HAVING COUNT(*)>1) y
UNION ALL
SELECT 'agent_step(agent_run_id,plan_version,step_no)', COUNT(*) FROM
 (SELECT agent_run_id,plan_version,step_no FROM agent_step GROUP BY agent_run_id,plan_version,step_no HAVING COUNT(*)>1) z
UNION ALL
SELECT 'kb_chunk(revision_id,chunk_index)', COUNT(*) FROM
 (SELECT revision_id,chunk_index FROM kb_chunk GROUP BY revision_id,chunk_index HAVING COUNT(*)>1) a
UNION ALL
SELECT 'kb_revision(doc_id,revision_no)', COUNT(*) FROM
 (SELECT doc_id,revision_no FROM kb_revision GROUP BY doc_id,revision_no HAVING COUNT(*)>1) b;

SELECT '=== E8. 参数化 CHECK 之外的枚举越界扫描（状态值是否都在设计枚举内） ===' AS section;
SELECT 'auth_grant.status' AS col, GROUP_CONCAT(DISTINCT status) AS values_found FROM auth_grant
UNION ALL SELECT 'auth_approval.status', GROUP_CONCAT(DISTINCT status) FROM auth_approval
UNION ALL SELECT 'auth_session.status', GROUP_CONCAT(DISTINCT status) FROM auth_session
UNION ALL SELECT 'kb_document.status', GROUP_CONCAT(DISTINCT status) FROM kb_document
UNION ALL SELECT 'file_object.status', GROUP_CONCAT(DISTINCT status) FROM file_object
UNION ALL SELECT 'chat_message.status', GROUP_CONCAT(DISTINCT status) FROM chat_message
UNION ALL SELECT 'chat_message.role', GROUP_CONCAT(DISTINCT role) FROM chat_message
UNION ALL SELECT 'mem_entry.status', GROUP_CONCAT(DISTINCT status) FROM mem_entry
UNION ALL SELECT 'agent_run.status', GROUP_CONCAT(DISTINCT status) FROM agent_run
UNION ALL SELECT 'agent_step.status', GROUP_CONCAT(DISTINCT status) FROM agent_step
UNION ALL SELECT 'task_run.status', GROUP_CONCAT(DISTINCT status) FROM task_run
UNION ALL SELECT 'task_run.sub_status', GROUP_CONCAT(DISTINCT sub_status) FROM task_run
UNION ALL SELECT 'sys_audit_event.decision', GROUP_CONCAT(DISTINCT decision) FROM sys_audit_event
UNION ALL SELECT 'ai_provider_config.status', GROUP_CONCAT(DISTINCT status) FROM ai_provider_config
UNION ALL SELECT 'tool_invocation_attempt.receipt_status', GROUP_CONCAT(DISTINCT receipt_status) FROM tool_invocation_attempt;