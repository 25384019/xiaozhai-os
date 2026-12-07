| # | 表名 | schema.sql 列数 | 实际列数 | 期望索引数 | 实际索引数 | 字段完整 | 索引完整 | 备注 |
|---|---|---|---|---|---|---|---|---|
| 1 | `agent_plan` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 2 | `agent_run` | 17 | 17 | 3 | 3 | ✅ | ✅ |  |
| 3 | `agent_step` | 16 | 16 | 3 | 3 | ✅ | ✅ |  |
| 4 | `ai_model_usage` | 17 | 17 | 2 | 2 | ✅ | ✅ |  |
| 5 | `ai_provider_config` | 12 | 12 | 2 | 2 | ✅ | ✅ |  |
| 6 | `auth_approval` | 15 | 15 | 2 | 2 | ✅ | ✅ |  |
| 7 | `auth_grant` | 12 | 12 | 2 | 2 | ✅ | ✅ |  |
| 8 | `auth_session` | 9 | 9 | 3 | 3 | ✅ | ✅ |  |
| 9 | `chat_message` | 15 | 15 | 3 | 3 | ✅ | ✅ |  |
| 10 | `chat_session` | 9 | 9 | 2 | 2 | ✅ | ✅ |  |
| 11 | `chat_stream_event` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 12 | `ext_tool_definition` | 13 | 13 | 2 | 2 | ✅ | ✅ |  |
| 13 | `ext_tool_user_state` | 8 | 8 | 2 | 2 | ✅ | ✅ |  |
| 14 | `file_folder` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 15 | `file_object` | 16 | 16 | 2 | 2 | ✅ | ✅ |  |
| 16 | `file_version` | 10 | 10 | 3 | 3 | ✅ | ✅ |  |
| 17 | `file_workspace` | 7 | 7 | 2 | 2 | ✅ | ✅ | CHECK 括号展开，语义一致 |
| 18 | `kb_base` | 7 | 7 | 2 | 2 | ✅ | ✅ |  |
| 19 | `kb_chunk` | 10 | 10 | 4 | 4 | ✅ | ✅ | 见下 |
| 20 | `kb_document` | 13 | 13 | 2 | 2 | ✅ | ✅ |  |
| 21 | `kb_folder` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 22 | `kb_revision` | 11 | 11 | 3 | 3 | ✅ | ✅ |  |
| 23 | `mem_entry` | 20 | 20 | 2 | 2 | ✅ | ✅ |  |
| 24 | `mem_usage_log` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 25 | `music_queue_state` | 11 | 11 | 2 | 2 | ✅ | ✅ | CHECK 括号展开，语义一致 |
| 26 | `music_track` | 12 | 12 | 3 | 3 | ✅ | ✅ |  |
| 27 | `prod_timer_session` | 11 | 11 | 2 | 2 | ✅ | ✅ |  |
| 28 | `sys_audit_event` | 15 | 15 | 4 | 4 | ✅ | ✅ |  |
| 29 | `sys_config` | 6 | 6 | 1 | 1 | ✅ | ✅ |  |
| 30 | `sys_idempotency_record` | 10 | 10 | 2 | 2 | ✅ | ✅ |  |
| 31 | `sys_secret_vault` | 10 | 10 | 3 | 3 | ✅ | ✅ |  |
| 32 | `sys_user` | 9 | 9 | 2 | 2 | ✅ | ✅ |  |
| 33 | `task_event_log` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 34 | `task_manual_todo` | 8 | 8 | 2 | 2 | ✅ | ✅ |  |
| 35 | `task_run` | 19 | 19 | 4 | 4 | ✅ | ✅ |  |
| 36 | `tool_invocation_attempt` | 14 | 14 | 3 | 3 | ✅ | ✅ |  |
| 37 | `ws_app_registry` | 6 | 6 | 2 | 2 | ✅ | ✅ |  |
| 38 | `ws_notification` | 10 | 10 | 2 | 2 | ✅ | ✅ |  |
| 39 | `ws_recent_app` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
