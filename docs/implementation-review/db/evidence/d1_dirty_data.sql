-- ============================================================
-- D. 脏数据 / 孤儿数据扫描（全部只读）
-- ============================================================
SELECT '=== D1. 任务书要求的三个孤儿检查（全部应为 0） ===' AS section;
SELECT 'kb_chunk -> kb_revision 不存在' AS orphan_kind, COUNT(*) AS n
  FROM kb_chunk c LEFT JOIN kb_revision r ON r.revision_id=c.revision_id WHERE r.revision_id IS NULL
UNION ALL
SELECT 'chat_message -> chat_session 不存在', COUNT(*)
  FROM chat_message m LEFT JOIN chat_session s ON s.session_id=m.session_id WHERE s.session_id IS NULL
UNION ALL
SELECT 'agent_step -> agent_run 不存在', COUNT(*)
  FROM agent_step s LEFT JOIN agent_run a ON a.agent_run_id=s.agent_run_id WHERE a.agent_run_id IS NULL;

SELECT '=== D2. 扩展孤儿扫描（全表关系，全部应为 0） ===' AS section;
SELECT 'kb_chunk -> kb_document 不存在' AS orphan_kind, COUNT(*) AS n
  FROM kb_chunk c LEFT JOIN kb_document d ON d.doc_id=c.doc_id WHERE d.doc_id IS NULL
UNION ALL
SELECT 'kb_chunk.revision 不属于同 doc（悬挂修订）', COUNT(*)
  FROM kb_chunk c JOIN kb_revision r ON r.revision_id=c.revision_id
  WHERE r.doc_id <> c.doc_id
UNION ALL
SELECT 'kb_document.current_revision_id -> kb_revision 不存在', COUNT(*)
  FROM kb_document d LEFT JOIN kb_revision r ON r.revision_id=d.current_revision_id
  WHERE d.current_revision_id IS NOT NULL AND r.revision_id IS NULL
UNION ALL
SELECT 'kb_document.current_revision_id 属于别的文档', COUNT(*)
  FROM kb_document d JOIN kb_revision r ON r.revision_id=d.current_revision_id
  WHERE r.doc_id <> d.doc_id
UNION ALL
SELECT 'kb_document -> kb_base 不存在', COUNT(*)
  FROM kb_document d LEFT JOIN kb_base b ON b.kb_id=d.kb_id WHERE b.kb_id IS NULL
UNION ALL
SELECT 'kb_revision -> kb_document 不存在', COUNT(*)
  FROM kb_revision r LEFT JOIN kb_document d ON d.doc_id=r.doc_id WHERE d.doc_id IS NULL
UNION ALL
SELECT 'kb_folder.parent 不存在', COUNT(*)
  FROM kb_folder f LEFT JOIN kb_folder p ON p.folder_id=f.parent_id
  WHERE f.parent_id IS NOT NULL AND p.folder_id IS NULL
UNION ALL
SELECT 'file_version -> file_object 不存在', COUNT(*)
  FROM file_version v LEFT JOIN file_object f ON f.file_id=v.file_id WHERE f.file_id IS NULL
UNION ALL
SELECT 'file_object -> file_workspace 不存在', COUNT(*)
  FROM file_object f LEFT JOIN file_workspace w ON w.workspace_id=f.workspace_id WHERE w.workspace_id IS NULL
UNION ALL
SELECT 'file_folder.parent 不存在', COUNT(*)
  FROM file_folder f LEFT JOIN file_folder p ON p.folder_id=f.parent_id
  WHERE f.parent_id IS NOT NULL AND p.folder_id IS NULL
UNION ALL
SELECT 'chat_stream_event -> chat_message 不存在', COUNT(*)
  FROM chat_stream_event e LEFT JOIN chat_message m ON m.message_id=e.message_id WHERE m.message_id IS NULL
UNION ALL
SELECT 'chat_message -> chat_session 不存在（重复）', COUNT(*)
  FROM chat_message m LEFT JOIN chat_session s ON s.session_id=m.session_id WHERE s.session_id IS NULL
UNION ALL
SELECT 'agent_plan -> agent_run 不存在', COUNT(*)
  FROM agent_plan p LEFT JOIN agent_run a ON a.agent_run_id=p.agent_run_id WHERE a.agent_run_id IS NULL
UNION ALL
SELECT 'agent_run -> task_run 不存在', COUNT(*)
  FROM agent_run a LEFT JOIN task_run t ON t.task_run_id=a.task_run_id WHERE t.task_run_id IS NULL
UNION ALL
SELECT 'agent_step -> agent_run 不存在（重复）', COUNT(*)
  FROM agent_step s LEFT JOIN agent_run a ON a.agent_run_id=s.agent_run_id WHERE a.agent_run_id IS NULL
UNION ALL
SELECT 'tool_invocation_attempt -> agent_step 不存在', COUNT(*)
  FROM tool_invocation_attempt x LEFT JOIN agent_step s ON s.step_id=x.step_id WHERE s.step_id IS NULL
UNION ALL
SELECT 'task_event_log -> task_run 不存在', COUNT(*)
  FROM task_event_log e LEFT JOIN task_run t ON t.task_run_id=e.task_run_id WHERE t.task_run_id IS NULL
UNION ALL
SELECT 'auth_approval -> task_run 不存在（有 taskRunId 时）', COUNT(*)
  FROM auth_approval a LEFT JOIN task_run t ON t.task_run_id=a.task_run_id
  WHERE a.task_run_id IS NOT NULL AND t.task_run_id IS NULL
UNION ALL
SELECT 'auth_approval -> agent_step 不存在（有 stepId 时）', COUNT(*)
  FROM auth_approval a LEFT JOIN agent_step s ON s.step_id=a.step_id
  WHERE a.step_id IS NOT NULL AND s.step_id IS NULL
UNION ALL
SELECT 'mem_entry.replaced_by -> mem_entry 不存在', COUNT(*)
  FROM mem_entry m LEFT JOIN mem_entry r ON r.memory_id=m.replaced_by_memory_id
  WHERE m.replaced_by_memory_id IS NOT NULL AND r.memory_id IS NULL
UNION ALL
SELECT 'mem_usage_log -> mem_entry 不存在', COUNT(*)
  FROM mem_usage_log l LEFT JOIN mem_entry m ON m.memory_id=l.memory_id WHERE m.memory_id IS NULL
UNION ALL
SELECT 'music_track -> file_object 不存在', COUNT(*)
  FROM music_track t LEFT JOIN file_object f ON f.file_id=t.file_id WHERE f.file_id IS NULL
UNION ALL
SELECT 'ai_provider_config.secret_ref -> sys_secret_vault 不存在（有引用时）', COUNT(*)
  FROM ai_provider_config p LEFT JOIN sys_secret_vault v ON v.secret_ref_id=p.secret_ref_id
  WHERE p.secret_ref_id IS NOT NULL AND v.secret_ref_id IS NULL
UNION ALL
SELECT 'auth_session -> sys_user 不存在', COUNT(*)
  FROM auth_session s LEFT JOIN sys_user u ON u.user_id=s.owner_id WHERE u.user_id IS NULL
UNION ALL
SELECT '所有 owner_id 指向不存在用户（逐表汇总）', COUNT(*)
  FROM (
    SELECT owner_id FROM kb_document UNION ALL SELECT owner_id FROM kb_base
    UNION ALL SELECT owner_id FROM kb_revision UNION ALL SELECT owner_id FROM kb_chunk
    UNION ALL SELECT owner_id FROM file_object UNION ALL SELECT owner_id FROM file_version
    UNION ALL SELECT owner_id FROM file_workspace UNION ALL SELECT owner_id FROM chat_session
    UNION ALL SELECT owner_id FROM chat_message UNION ALL SELECT owner_id FROM chat_stream_event
    UNION ALL SELECT owner_id FROM mem_entry UNION ALL SELECT owner_id FROM mem_usage_log
    UNION ALL SELECT owner_id FROM agent_run UNION ALL SELECT owner_id FROM agent_plan
    UNION ALL SELECT owner_id FROM agent_step UNION ALL SELECT owner_id FROM task_run
    UNION ALL SELECT owner_id FROM task_event_log UNION ALL SELECT owner_id FROM tool_invocation_attempt
    UNION ALL SELECT owner_id FROM auth_approval UNION ALL SELECT owner_id FROM auth_grant
    UNION ALL SELECT owner_id FROM auth_session UNION ALL SELECT owner_id FROM ai_provider_config
    UNION ALL SELECT owner_id FROM ai_model_usage UNION ALL SELECT owner_id FROM prod_timer_session
    UNION ALL SELECT owner_id FROM music_track UNION ALL SELECT owner_id FROM music_queue_state
    UNION ALL SELECT owner_id FROM ext_tool_user_state UNION ALL SELECT owner_id FROM task_manual_todo
    UNION ALL SELECT owner_id FROM ws_recent_app UNION ALL SELECT owner_id FROM ws_notification
  ) x LEFT JOIN sys_user u ON u.user_id=x.owner_id WHERE u.user_id IS NULL;

SELECT '=== D3. 业务语义脏数据 ===' AS section;
SELECT 'kb_document ACTIVE 但 current_revision_id 为空' AS issue, COUNT(*) AS n
  FROM kb_document WHERE status='ACTIVE' AND current_revision_id IS NULL
UNION ALL
SELECT 'kb_document DELETED 但 deleted_at 为空', COUNT(*)
  FROM kb_document WHERE status='DELETED' AND deleted_at IS NULL
UNION ALL
SELECT 'kb_document status 非法值', COUNT(*)
  FROM kb_document WHERE status NOT IN ('ACTIVE','DELETED')
UNION ALL
SELECT 'kb_chunk 偏移非法（char_start<0 或 >=char_end）', COUNT(*)
  FROM kb_chunk WHERE char_start < 0 OR char_start >= char_end
UNION ALL
SELECT 'task_run 有 lease_owner 但已终态', COUNT(*)
  FROM task_run WHERE lease_owner IS NOT NULL
   AND status IN ('SUCCEEDED','FAILED','PARTIAL','CANCELLED')
UNION ALL
SELECT 'task_run 终态但 finished_at 为空', COUNT(*)
  FROM task_run WHERE status IN ('SUCCEEDED','FAILED','PARTIAL','CANCELLED') AND finished_at IS NULL
UNION ALL
SELECT 'task_run status 非法值', COUNT(*)
  FROM task_run WHERE status NOT IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','PARTIAL','PENDING_RECONCILE','CANCELLED')
UNION ALL
SELECT 'agent_run 终态但 finished_at 为空', COUNT(*)
  FROM agent_run WHERE status IN ('SUCCEEDED','FAILED','PARTIAL','CANCELLED') AND finished_at IS NULL
UNION ALL
SELECT 'agent_step SUCCEEDED 但无 artifact_ref_json', COUNT(*)
  FROM agent_step WHERE status='SUCCEEDED' AND artifact_ref_json IS NULL
UNION ALL
SELECT 'mem_entry 为 REVOKED 但仍允许外发', COUNT(*)
  FROM mem_entry WHERE status='REVOKED' AND allow_external_send=1
UNION ALL
SELECT 'mem_entry CONFLICT_PENDING 多于同 topic 的 CONFIRMED（异常冲突堆积）', COUNT(*)
  FROM (SELECT owner_id, topic_key FROM mem_entry WHERE status='CONFLICT_PENDING'
        GROUP BY owner_id, topic_key HAVING COUNT(*)>1) x
UNION ALL
SELECT 'auth_session 已过期但仍 ACTIVE', COUNT(*)
  FROM auth_session WHERE status='ACTIVE' AND expires_at < NOW(3)
UNION ALL
SELECT 'auth_session 非 ACTIVE 但 token_hash 重复', COUNT(*)
  FROM (SELECT token_hash FROM auth_session GROUP BY token_hash HAVING COUNT(*)>1) x
UNION ALL
SELECT 'file_workspace used_bytes 超 quota', COUNT(*)
  FROM file_workspace WHERE used_bytes > quota_bytes
UNION ALL
SELECT 'file_object RECYCLED 但仍占配额（owner 配额合计 > workspace.used_bytes 不该出现）', COUNT(*)
  FROM (SELECT f.owner_id, SUM(v.size_bytes) AS live_bytes FROM file_object f
        JOIN file_version v ON v.file_id=f.file_id AND v.version_no=f.current_version_no
        WHERE f.status='ACTIVE' GROUP BY f.owner_id) x
  JOIN file_workspace w ON w.owner_id=x.owner_id
  WHERE x.live_bytes > w.used_bytes
UNION ALL
SELECT 'ai_model_usage 无对应消息（message_id 悬挂）', COUNT(*)
  FROM ai_model_usage u LEFT JOIN chat_message m ON m.message_id=u.message_id
  WHERE u.message_id IS NOT NULL AND m.message_id IS NULL;