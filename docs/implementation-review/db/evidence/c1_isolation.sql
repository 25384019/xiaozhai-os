-- ============================================================
-- C. 数据隔离抽查（全部只读）
-- ============================================================
SELECT '=== C0. 每个私有表的 owner_id 取值分布（防止出现越界 owner / NULL owner） ===' AS section;

SELECT 'kb_document' AS t, owner_id, COUNT(*) AS n FROM kb_document GROUP BY owner_id
UNION ALL SELECT 'kb_base', owner_id, COUNT(*) FROM kb_base GROUP BY owner_id
UNION ALL SELECT 'kb_revision', owner_id, COUNT(*) FROM kb_revision GROUP BY owner_id
UNION ALL SELECT 'kb_chunk', owner_id, COUNT(*) FROM kb_chunk GROUP BY owner_id
UNION ALL SELECT 'file_object', owner_id, COUNT(*) FROM file_object GROUP BY owner_id
UNION ALL SELECT 'file_version', owner_id, COUNT(*) FROM file_version GROUP BY owner_id
UNION ALL SELECT 'file_workspace', owner_id, COUNT(*) FROM file_workspace GROUP BY owner_id
UNION ALL SELECT 'chat_session', owner_id, COUNT(*) FROM chat_session GROUP BY owner_id
UNION ALL SELECT 'chat_message', owner_id, COUNT(*) FROM chat_message GROUP BY owner_id
UNION ALL SELECT 'chat_stream_event', owner_id, COUNT(*) FROM chat_stream_event GROUP BY owner_id
UNION ALL SELECT 'mem_entry', owner_id, COUNT(*) FROM mem_entry GROUP BY owner_id
UNION ALL SELECT 'mem_usage_log', owner_id, COUNT(*) FROM mem_usage_log GROUP BY owner_id
UNION ALL SELECT 'agent_run', owner_id, COUNT(*) FROM agent_run GROUP BY owner_id
UNION ALL SELECT 'agent_plan', owner_id, COUNT(*) FROM agent_plan GROUP BY owner_id
UNION ALL SELECT 'agent_step', owner_id, COUNT(*) FROM agent_step GROUP BY owner_id
UNION ALL SELECT 'task_run', owner_id, COUNT(*) FROM task_run GROUP BY owner_id
UNION ALL SELECT 'task_event_log', owner_id, COUNT(*) FROM task_event_log GROUP BY owner_id
UNION ALL SELECT 'tool_invocation_attempt', owner_id, COUNT(*) FROM tool_invocation_attempt GROUP BY owner_id
UNION ALL SELECT 'auth_approval', owner_id, COUNT(*) FROM auth_approval GROUP BY owner_id
UNION ALL SELECT 'auth_grant', owner_id, COUNT(*) FROM auth_grant GROUP BY owner_id
UNION ALL SELECT 'auth_session', owner_id, COUNT(*) FROM auth_session GROUP BY owner_id
UNION ALL SELECT 'ai_provider_config', owner_id, COUNT(*) FROM ai_provider_config GROUP BY owner_id
UNION ALL SELECT 'ai_model_usage', owner_id, COUNT(*) FROM ai_model_usage GROUP BY owner_id
UNION ALL SELECT 'prod_timer_session', owner_id, COUNT(*) FROM prod_timer_session GROUP BY owner_id
UNION ALL SELECT 'sys_audit_event', owner_id, COUNT(*) FROM sys_audit_event GROUP BY owner_id
ORDER BY t, owner_id;

SELECT '=== C1. 跨用户串数据检测：子表 owner 与父表 owner 不一致（应为 0 行） ===' AS section;
SELECT 'kb_chunk.owner != kb_document.owner' AS rule, COUNT(*) AS violations
  FROM kb_chunk c JOIN kb_document d ON d.doc_id=c.doc_id WHERE c.owner_id <> d.owner_id
UNION ALL
SELECT 'kb_chunk.owner != kb_revision.owner', COUNT(*)
  FROM kb_chunk c JOIN kb_revision r ON r.revision_id=c.revision_id WHERE c.owner_id <> r.owner_id
UNION ALL
SELECT 'kb_revision.owner != kb_document.owner', COUNT(*)
  FROM kb_revision r JOIN kb_document d ON d.doc_id=r.doc_id WHERE r.owner_id <> d.owner_id
UNION ALL
SELECT 'kb_document.owner != kb_base.owner', COUNT(*)
  FROM kb_document d JOIN kb_base b ON b.kb_id=d.kb_id WHERE d.owner_id <> b.owner_id
UNION ALL
SELECT 'chat_message.owner != chat_session.owner', COUNT(*)
  FROM chat_message m JOIN chat_session s ON s.session_id=m.session_id WHERE m.owner_id <> s.owner_id
UNION ALL
SELECT 'chat_stream_event.owner != chat_message.owner', COUNT(*)
  FROM chat_stream_event e JOIN chat_message m ON m.message_id=e.message_id WHERE e.owner_id <> m.owner_id
UNION ALL
SELECT 'agent_run.owner != task_run.owner', COUNT(*)
  FROM agent_run a JOIN task_run t ON t.task_run_id=a.task_run_id WHERE a.owner_id <> t.owner_id
UNION ALL
SELECT 'agent_step.owner != agent_run.owner', COUNT(*)
  FROM agent_step s JOIN agent_run a ON a.agent_run_id=s.agent_run_id WHERE s.owner_id <> a.owner_id
UNION ALL
SELECT 'agent_plan.owner != agent_run.owner', COUNT(*)
  FROM agent_plan p JOIN agent_run a ON a.agent_run_id=p.agent_run_id WHERE p.owner_id <> a.owner_id
UNION ALL
SELECT 'tool_invocation_attempt.owner != agent_run.owner（经 step 关联）', COUNT(*)
  FROM tool_invocation_attempt x
  JOIN agent_step s ON s.step_id=x.step_id
  JOIN agent_run a ON a.agent_run_id=s.agent_run_id
  WHERE x.owner_id <> a.owner_id
UNION ALL
SELECT 'task_event_log.owner != task_run.owner', COUNT(*)
  FROM task_event_log e JOIN task_run t ON t.task_run_id=e.task_run_id WHERE e.owner_id <> t.owner_id
UNION ALL
SELECT 'file_object.owner != file_workspace.owner', COUNT(*)
  FROM file_object f JOIN file_workspace w ON w.workspace_id=f.workspace_id WHERE f.owner_id <> w.owner_id
UNION ALL
SELECT 'file_version.owner != file_object.owner', COUNT(*)
  FROM file_version v JOIN file_object f ON f.file_id=v.file_id WHERE v.owner_id <> f.owner_id
UNION ALL
SELECT 'auth_approval.owner != task_run.owner', COUNT(*)
  FROM auth_approval ap JOIN task_run t ON t.task_run_id=ap.task_run_id WHERE ap.owner_id <> t.owner_id;

SELECT '=== C2. 越权可见性抽查：alice 的查询能否看到 bob 的任何东西（都应为 0） ===' AS section;
SELECT 'alice能看到bob的kb_document' AS probe, COUNT(*) AS n
  FROM kb_document WHERE owner_id='usr_demo_alice' AND doc_id IN
  (SELECT doc_id FROM kb_document WHERE owner_id='usr_demo_bob')
UNION ALL
SELECT 'alice能看到bob的file_object', COUNT(*)
  FROM file_object WHERE owner_id='usr_demo_alice' AND file_id IN
  (SELECT file_id FROM file_object WHERE owner_id='usr_demo_bob')
UNION ALL
SELECT 'alice能看到bob的mem_entry', COUNT(*)
  FROM mem_entry WHERE owner_id='usr_demo_alice' AND memory_id IN
  (SELECT memory_id FROM mem_entry WHERE owner_id='usr_demo_bob')
UNION ALL
SELECT 'alice能看到bob的chat_session', COUNT(*)
  FROM chat_session WHERE owner_id='usr_demo_alice' AND session_id IN
  (SELECT session_id FROM chat_session WHERE owner_id='usr_demo_bob')
UNION ALL
SELECT 'alice能看到bob的task_run', COUNT(*)
  FROM task_run WHERE owner_id='usr_demo_alice' AND task_run_id IN
  (SELECT task_run_id FROM task_run WHERE owner_id='usr_demo_bob');

SELECT '=== C3. 每个用户的私有资源计数概览（人工核对是否左右串） ===' AS section;
SELECT u.username,
       (SELECT COUNT(*) FROM kb_document d WHERE d.owner_id=u.user_id) AS kb_docs,
       (SELECT COUNT(*) FROM file_object f WHERE f.owner_id=u.user_id) AS files,
       (SELECT COUNT(*) FROM mem_entry m WHERE m.owner_id=u.user_id) AS memories,
       (SELECT COUNT(*) FROM chat_session c WHERE c.owner_id=u.user_id) AS chat_sessions,
       (SELECT COUNT(*) FROM task_run t WHERE t.owner_id=u.user_id) AS task_runs,
       (SELECT COUNT(*) FROM ai_provider_config p WHERE p.owner_id=u.user_id) AS providers,
       (SELECT COUNT(*) FROM auth_grant g WHERE g.owner_id=u.user_id) AS grants,
       (SELECT COUNT(*) FROM auth_approval a WHERE a.owner_id=u.user_id) AS approvals,
       (SELECT COUNT(*) FROM sys_audit_event e WHERE e.owner_id=u.user_id) AS audit_events
FROM sys_user u ORDER BY u.username;