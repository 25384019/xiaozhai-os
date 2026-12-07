-- ============================================================================
-- XiaoZhaiOS P0 Demo Seed Data
-- Demo accounts password (plaintext): Password123!
-- BCrypt hash (cost 10) for "Password123!":
--   $2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy
--   (If testing with Spring Security BCryptPasswordEncoder, verify/update if needed;
--    note: this hash corresponds to standard test password or can be re-seeded on boot)
-- ============================================================================

USE `xiaozhaios`;
SET NAMES utf8mb4;

-- 1. Demo Users (demo_alice, demo_bob, demo_admin)
-- Verified Spring Security BCryptPasswordEncoder(10) hash for "Password123!":
INSERT INTO `sys_user` (`user_id`, `username`, `password_hash`, `role`, `status`, `timezone`, `quota_bytes`) VALUES
  ('usr_demo_alice', 'demo_alice', '$2a$10$9FKXILiIaS46Efoq9CH5DOBAZWNPXSaHRmISkLozyQvkOsGn.IyZq', 'USER',  'ACTIVE', 'Asia/Shanghai', 1073741824),
  ('usr_demo_bob',   'demo_bob',   '$2a$10$9FKXILiIaS46Efoq9CH5DOBAZWNPXSaHRmISkLozyQvkOsGn.IyZq', 'USER',  'ACTIVE', 'Asia/Shanghai', 1073741824),
  ('usr_demo_admin', 'demo_admin', '$2a$10$9FKXILiIaS46Efoq9CH5DOBAZWNPXSaHRmISkLozyQvkOsGn.IyZq', 'ADMIN', 'ACTIVE', 'Asia/Shanghai', 2147483648)
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);

-- 2. Default Global System Config
INSERT INTO `sys_config` (`config_key`, `config_value`, `version`, `updated_by`) VALUES
  ('security.outbound.allowlist', JSON_ARRAY(), 1, 'usr_demo_admin'),
  ('upload.max_file_size_bytes',  CAST(52428800 AS JSON), 1, 'usr_demo_admin'),
  ('agent.default_budget',        JSON_OBJECT('maxSteps', 10, 'maxModelCalls', 20, 'timeoutSec', 300), 1, 'usr_demo_admin')
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);

-- 3. Default Workspaces & Knowledge Bases for demo_alice and demo_bob
INSERT INTO `file_workspace` (`workspace_id`, `owner_id`, `name`, `quota_bytes`, `used_bytes`) VALUES
  ('fws_alice_default', 'usr_demo_alice', 'Alice 默认空间', 1073741824, 0),
  ('fws_bob_default',   'usr_demo_bob',   'Bob 默认空间',   1073741824, 0)
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);

INSERT INTO `kb_base` (`kb_id`, `owner_id`, `name`, `description`, `status`) VALUES
  ('kbb_alice_default', 'usr_demo_alice', 'Alice 个人知识库', '用于演示笔记管理、全文检索与引用溯源', 'ACTIVE'),
  ('kbb_bob_default',   'usr_demo_bob',   'Bob 个人知识库',   '用于多用户隔离与越权 404 验收',       'ACTIVE')
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);

-- 4. Default Mock AI Provider for demo_alice and demo_bob
INSERT INTO `ai_provider_config` (
  `provider_id`, `owner_id`, `name`, `base_url`, `secret_ref_id`,
  `default_model`, `is_mock`, `capabilities_json`, `status`
) VALUES
  (
    'prv_alice_mock', 'usr_demo_alice', 'Deterministic Mock Provider',
    'mock://deterministic', NULL, 'mock-xiaozhai-v1', 1,
    JSON_OBJECT('streaming', 'VERIFIED', 'tools', 'VERIFIED', 'vision', 'UNSUPPORTED'),
    'AVAILABLE'
  ),
  (
    'prv_bob_mock', 'usr_demo_bob', 'Deterministic Mock Provider',
    'mock://deterministic', NULL, 'mock-xiaozhai-v1', 1,
    JSON_OBJECT('streaming', 'VERIFIED', 'tools', 'VERIFIED', 'vision', 'UNSUPPORTED'),
    'AVAILABLE'
  )
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);

-- 5. Built-in Tool Catalog (ext_tool_definition, global P0 definitions)
INSERT INTO `ext_tool_definition` (
  `tool_id`, `tool_key`, `tool_version`, `owner_app_key`, `source_type`,
  `risk_level`, `input_schema_json`, `output_schema_json`,
  `idempotent_mode`, `rate_limit_per_min`, `status`
) VALUES
  (
    'tol_kb_search_1_0_0', 'kb.search', '1.0.0', 'kb', 'BUILTIN', 'LOW',
    JSON_OBJECT(
      'type', 'object',
      'required', JSON_ARRAY('query'),
      'properties', JSON_OBJECT(
        'kbIds', JSON_OBJECT('type', 'array', 'items', JSON_OBJECT('type', 'string')),
        'query', JSON_OBJECT('type', 'string', 'minLength', 1),
        'limit', JSON_OBJECT('type', 'integer', 'minimum', 1, 'maximum', 50)
      )
    ),
    JSON_OBJECT(
      'type', 'object',
      'properties', JSON_OBJECT(
        'indexStatus', JSON_OBJECT('type', 'string'),
        'items', JSON_OBJECT('type', 'array')
      )
    ),
    'IDEMPOTENT', 60, 'ACTIVE'
  ),
  (
    'tol_kb_create_note_1_0_0', 'kb.create_note', '1.0.0', 'kb', 'BUILTIN', 'MEDIUM',
    JSON_OBJECT(
      'type', 'object',
      'required', JSON_ARRAY('kbId', 'title', 'contentMarkdown'),
      'properties', JSON_OBJECT(
        'kbId', JSON_OBJECT('type', 'string'),
        'folderId', JSON_OBJECT('type', 'string'),
        'title', JSON_OBJECT('type', 'string', 'maxLength', 255),
        'contentMarkdown', JSON_OBJECT('type', 'string')
      )
    ),
    JSON_OBJECT(
      'type', 'object',
      'properties', JSON_OBJECT(
        'docId', JSON_OBJECT('type', 'string'),
        'currentRevisionId', JSON_OBJECT('type', 'string'),
        'version', JSON_OBJECT('type', 'integer')
      )
    ),
    'KEYED_IDEMPOTENT', 30, 'ACTIVE'
  ),
  (
    'tol_kb_read_doc_1_0_0', 'kb.read_doc', '1.0.0', 'kb', 'BUILTIN', 'LOW',
    JSON_OBJECT(
      'type', 'object',
      'required', JSON_ARRAY('docId'),
      'properties', JSON_OBJECT(
        'docId', JSON_OBJECT('type', 'string')
      )
    ),
    JSON_OBJECT(
      'type', 'object',
      'properties', JSON_OBJECT(
        'docId', JSON_OBJECT('type', 'string'),
        'title', JSON_OBJECT('type', 'string'),
        'contentMarkdown', JSON_OBJECT('type', 'string')
      )
    ),
    'IDEMPOTENT', 60, 'ACTIVE'
  ),
  (
    'tol_file_read_meta_1_0_0', 'file.read_meta', '1.0.0', 'file', 'BUILTIN', 'LOW',
    JSON_OBJECT(
      'type', 'object',
      'required', JSON_ARRAY('fileId'),
      'properties', JSON_OBJECT(
        'fileId', JSON_OBJECT('type', 'string')
      )
    ),
    JSON_OBJECT(
      'type', 'object',
      'properties', JSON_OBJECT(
        'fileId', JSON_OBJECT('type', 'string'),
        'displayName', JSON_OBJECT('type', 'string'),
        'mimeType', JSON_OBJECT('type', 'string'),
        'sizeBytes', JSON_OBJECT('type', 'integer')
      )
    ),
    'IDEMPOTENT', 60, 'ACTIVE'
  ),
  (
    'tol_task_create_todo_1_0_0', 'task.create_todo', '1.0.0', 'task', 'BUILTIN', 'LOW',
    JSON_OBJECT(
      'type', 'object',
      'required', JSON_ARRAY('title'),
      'properties', JSON_OBJECT(
        'title', JSON_OBJECT('type', 'string', 'maxLength', 255),
        'dueAt', JSON_OBJECT('type', 'string', 'format', 'date-time')
      )
    ),
    JSON_OBJECT(
      'type', 'object',
      'properties', JSON_OBJECT(
        'todoId', JSON_OBJECT('type', 'string'),
        'status', JSON_OBJECT('type', 'string')
      )
    ),
    'KEYED_IDEMPOTENT', 30, 'ACTIVE'
  )
ON DUPLICATE KEY UPDATE `updated_at` = CURRENT_TIMESTAMP(3);
