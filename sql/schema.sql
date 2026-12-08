-- ============================================================================
-- XiaoZhaiOS P0 Database Schema (MySQL 8.0 / InnoDB / utf8mb4)
-- Strictly derived from V1.1 08-p0-field-dictionary-reviewed (39 P0 tables)
-- Zero Redis / Zero Qdrant / Zero MinIO / Zero Quartz
-- ============================================================================

CREATE DATABASE IF NOT EXISTS `xiaozhaios`
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_0900_ai_ci;

USE `xiaozhaios`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ============================================================================
-- 1. Auth & Identity Domain (4 tables)
-- ============================================================================

DROP TABLE IF EXISTS `sys_user`;
CREATE TABLE `sys_user` (
  `user_id`       VARCHAR(36)  NOT NULL COMMENT '主键，用户唯一标识（前缀 usr_）',
  `username`      VARCHAR(64)  NOT NULL COMMENT '登录用户名（全局唯一）',
  `password_hash` VARCHAR(100) NOT NULL COMMENT 'BCrypt 密码哈希',
  `role`          VARCHAR(16)  NOT NULL DEFAULT 'USER' COMMENT '角色枚举：USER | ADMIN',
  `status`        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '账号状态枚举：ACTIVE | DISABLED | LOCKED',
  `timezone`      VARCHAR(64)  NOT NULL DEFAULT 'Asia/Shanghai' COMMENT '用户时区（IANA）',
  `quota_bytes`   BIGINT       NOT NULL DEFAULT 1073741824 COMMENT '默认存储配额（字节，默认 1GB）',
  `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`user_id`),
  UNIQUE KEY `uk_sys_user_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户主表';

DROP TABLE IF EXISTS `auth_session`;
CREATE TABLE `auth_session` (
  `session_id`   VARCHAR(36)  NOT NULL COMMENT '主键，会话唯一标识（前缀 ses_）',
  `owner_id`     VARCHAR(36)  NOT NULL COMMENT '归属用户 ID（引用 sys_user.user_id）',
  `device_label` VARCHAR(128) NULL     COMMENT '登录设备标识',
  `token_hash`   CHAR(64)     NOT NULL COMMENT 'Bearer Token 的 SHA-256 十六进制哈希（绝不存明文）',
  `status`       VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '会话状态枚举：ACTIVE | REVOKED | EXPIRED',
  `expires_at`   DATETIME(3)  NOT NULL COMMENT '过期时间（UTC）',
  `last_seen_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '最近活跃时间（UTC）',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`session_id`),
  UNIQUE KEY `uk_auth_session_token_hash` (`token_hash`),
  KEY `idx_auth_session_owner` (`owner_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='认证会话表';

DROP TABLE IF EXISTS `auth_grant`;
CREATE TABLE `auth_grant` (
  `grant_id`           VARCHAR(36)  NOT NULL COMMENT '主键，授权记录 ID（前缀 grt_）',
  `owner_id`           VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `grantee_type`       VARCHAR(16)  NOT NULL COMMENT '被授权主体枚举：AGENT | TASK | MCP',
  `resource_domain`    VARCHAR(32)  NOT NULL COMMENT '资源域：KB | FILE | MEMORY | PROVIDER | EXTENSION',
  `resource_scope_ref` VARCHAR(128) NOT NULL COMMENT '资源范围引用（如 kb_xxx / ws_xxx / *）',
  `action_scope`       VARCHAR(24)  NOT NULL COMMENT '操作范围枚举：READ | WRITE | DELETE | EXTERNAL_SEND',
  `destination`        VARCHAR(512) NULL     COMMENT '外发目标域名/端点（EXTERNAL_SEND 时必填）',
  `grant_version`      BIGINT       NOT NULL DEFAULT 1 COMMENT '授权乐观锁版本号，初始 1',
  `status`             VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '授权状态枚举：PENDING | ACTIVE | REVOKED | EXPIRED',
  `expires_at`         DATETIME(3)  NULL     COMMENT '过期时间（UTC，空表示长期有效直至撤销）',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`grant_id`),
  KEY `idx_auth_grant_owner_status_domain` (`owner_id`, `status`, `resource_domain`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='作用域授权表';

DROP TABLE IF EXISTS `auth_approval`;
CREATE TABLE `auth_approval` (
  `approval_id`           VARCHAR(36)  NOT NULL COMMENT '主键，高风险审批单 ID（前缀 apr_）',
  `owner_id`              VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `task_run_id`           VARCHAR(36)  NULL     COMMENT '关联后台任务 ID',
  `step_id`               VARCHAR(36)  NULL     COMMENT '关联 Agent 步骤 ID',
  `action_type`           VARCHAR(64)  NOT NULL COMMENT '高风险动作类型',
  `target_id`             VARCHAR(64)  NOT NULL COMMENT '目标对象 ID',
  `target_version`        BIGINT       NULL     COMMENT '目标对象版本号（防漂移）',
  `destination`           VARCHAR(512) NULL     COMMENT '外部目标地址',
  `canonical_params_hash` CHAR(64)     NOT NULL COMMENT '规范化参数 SHA-256 指纹',
  `impact_summary`        TEXT         NOT NULL COMMENT '影响面摘要',
  `status`                VARCHAR(24)  NOT NULL DEFAULT 'PENDING' COMMENT '审批状态枚举：PENDING | APPROVED | REJECTED | EXPIRED | CONSUMED | INVALIDATED',
  `expires_at`            DATETIME(3)  NOT NULL COMMENT '审批过期时间（UTC）',
  `decided_at`            DATETIME(3)  NULL     COMMENT '用户裁决时间（UTC）',
  `created_at`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`approval_id`),
  KEY `idx_auth_approval_owner_status_exp` (`owner_id`, `status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='高风险操作审批单表';

-- ============================================================================
-- 2. System, Vault, Audit, Config & Idempotency Domain (4 tables)
-- ============================================================================

DROP TABLE IF EXISTS `sys_secret_vault`;
CREATE TABLE `sys_secret_vault` (
  `secret_ref_id`  VARCHAR(36) NOT NULL COMMENT '主键，密钥引用 ID（前缀 sec_）',
  `owner_id`       VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `purpose`        VARCHAR(32) NOT NULL COMMENT '用途：AI_PROVIDER_KEY 等',
  `cipher_text`    BLOB        NOT NULL COMMENT 'AES-256-GCM 密文（含 16 字节 GCM Tag）',
  `iv`             BINARY(12)  NOT NULL COMMENT '12 字节随机 Nonce/IV（同 key_version 下全局唯一）',
  `key_version`    INT         NOT NULL DEFAULT 1 COMMENT '主密钥版本号',
  `masked_display` VARCHAR(64) NOT NULL COMMENT '脱敏展示串（如 sk-***9f2a）',
  `status`         VARCHAR(16) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态枚举：ACTIVE | REVOKED',
  `created_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`secret_ref_id`),
  UNIQUE KEY `uk_sys_secret_vault_kv_iv` (`key_version`, `iv`),
  KEY `idx_sys_secret_vault_owner` (`owner_id`, `purpose`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='敏感凭据加密保险箱';

DROP TABLE IF EXISTS `sys_audit_event`;
CREATE TABLE `sys_audit_event` (
  `event_id`            VARCHAR(36)  NOT NULL COMMENT '主键，审计事件 ID（前缀 aud_）',
  `owner_id`            VARCHAR(36)  NULL     COMMENT '归属用户 ID（系统级审计可空，仅管理员可看脱敏内容）',
  `trace_id`            VARCHAR(64)  NOT NULL COMMENT '链路追踪 ID',
  `actor_type`          VARCHAR(24)  NOT NULL COMMENT '行为主体类型：USER | AGENT | SYSTEM',
  `actor_id`            VARCHAR(36)  NULL     COMMENT '行为主体 ID',
  `module`              VARCHAR(32)  NOT NULL COMMENT '所属模块',
  `action`              VARCHAR(64)  NOT NULL COMMENT '执行动作',
  `target_type`         VARCHAR(32)  NOT NULL COMMENT '目标资源类型',
  `target_id`           VARCHAR(128) NULL     COMMENT '目标资源 ID',
  `decision`            VARCHAR(16)  NOT NULL COMMENT '裁决结果枚举：ALLOW | DENY | ERROR',
  `reason_code`         VARCHAR(64)  NULL     COMMENT '原因码/错误码',
  `sanitized_meta_json` JSON         NOT NULL COMMENT '脱敏后的元数据 JSON',
  `task_run_id`         VARCHAR(36)  NULL     COMMENT '关联后台任务 ID',
  `step_id`             VARCHAR(36)  NULL     COMMENT '关联步骤 ID',
  `created_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '记录时间（UTC，只追加）',
  PRIMARY KEY (`event_id`),
  KEY `idx_sys_audit_trace` (`trace_id`),
  KEY `idx_sys_audit_owner_created` (`owner_id`, `created_at`),
  KEY `idx_sys_audit_owner_task` (`owner_id`, `task_run_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='安全与行为审计日志（只追加）';

DROP TABLE IF EXISTS `sys_config`;
CREATE TABLE `sys_config` (
  `config_key`   VARCHAR(128) NOT NULL COMMENT '主键，全局配置键',
  `config_value` JSON         NOT NULL COMMENT '配置值 JSON',
  `version`      BIGINT       NOT NULL DEFAULT 1 COMMENT '版本号，初始 1',
  `updated_by`   VARCHAR(36)  NULL     COMMENT '最后修改人 user_id',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='全局系统配置表';

DROP TABLE IF EXISTS `sys_idempotency_record`;
CREATE TABLE `sys_idempotency_record` (
  `record_id`              VARCHAR(36)  NOT NULL COMMENT '主键，幂等记录 ID（前缀 idm_）',
  `owner_id`               VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `scope`                  VARCHAR(64)  NOT NULL COMMENT '接口/操作作用域',
  `idempotency_key`        VARCHAR(128) NOT NULL COMMENT '客户端传入的 Idempotency-Key',
  `payload_hash`           CHAR(64)     NOT NULL COMMENT '请求体 SHA-256 哈希',
  `status`                 VARCHAR(16)  NOT NULL DEFAULT 'PROCESSING' COMMENT '状态枚举：PROCESSING | COMPLETED | FAILED',
  `response_snapshot_json` JSON         NULL     COMMENT '已完成响应快照 JSON',
  `expires_at`             DATETIME(3)  NULL     COMMENT '过期时间（UTC）',
  `created_at`             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`record_id`),
  UNIQUE KEY `uk_sys_idempotency_owner_scope_key` (`owner_id`, `scope`, `idempotency_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='接口幂等防重表';

-- ============================================================================
-- 3. Workspace Core Domain (3 tables)
-- ============================================================================

DROP TABLE IF EXISTS `ws_app_registry`;
CREATE TABLE `ws_app_registry` (
  `registry_id`  VARCHAR(36) NOT NULL COMMENT '主键（前缀 war_）',
  `owner_id`     VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `app_key`      VARCHAR(64) NOT NULL COMMENT '应用标识（全局元数据由服务端定义）',
  `user_enabled` TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '用户级启用开关：1 启用，0 停用',
  `created_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`registry_id`),
  UNIQUE KEY `uk_ws_app_registry_owner_app` (`owner_id`, `app_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作台用户应用启停表';

DROP TABLE IF EXISTS `ws_recent_app`;
CREATE TABLE `ws_recent_app` (
  `recent_id`      VARCHAR(36) NOT NULL COMMENT '主键（前缀 wra_）',
  `owner_id`       VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `app_key`        VARCHAR(64) NOT NULL COMMENT '应用标识',
  `target_ref_id`  VARCHAR(36) NULL     COMMENT '最近打开的目标对象 ID',
  `last_opened_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '最后打开时间（UTC）',
  `created_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`recent_id`),
  UNIQUE KEY `uk_ws_recent_app_owner_app` (`owner_id`, `app_key`),
  KEY `idx_ws_recent_app_owner_opened` (`owner_id`, `last_opened_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作台最近打开应用表';

DROP TABLE IF EXISTS `ws_notification`;
CREATE TABLE `ws_notification` (
  `notification_id` VARCHAR(36)  NOT NULL COMMENT '主键（前缀 ntf_）',
  `owner_id`        VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `dedupe_key`      VARCHAR(128) NOT NULL COMMENT '去重键',
  `source_type`     VARCHAR(32)  NOT NULL COMMENT '来源类型：TASK | APPROVAL | TIMER | SYSTEM',
  `source_id`       VARCHAR(36)  NULL     COMMENT '来源对象 ID',
  `title`           VARCHAR(255) NOT NULL COMMENT '通知标题',
  `summary`         TEXT         NOT NULL COMMENT '通知摘要',
  `is_read`         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否已读：0 未读，1 已读',
  `created_at`      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`notification_id`),
  UNIQUE KEY `uk_ws_notification_owner_dedupe` (`owner_id`, `dedupe_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作台通知中心表';

-- ============================================================================
-- 4. File Storage Domain (4 tables)
-- ============================================================================

DROP TABLE IF EXISTS `file_workspace`;
CREATE TABLE `file_workspace` (
  `workspace_id` VARCHAR(36)  NOT NULL COMMENT '主键，文件工作区 ID（前缀 fws_）',
  `owner_id`     VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `name`         VARCHAR(128) NOT NULL COMMENT '工作区名称',
  `quota_bytes`  BIGINT       NOT NULL DEFAULT 1073741824 COMMENT '配额上限（字节）',
  `used_bytes`   BIGINT       NOT NULL DEFAULT 0 COMMENT '已用空间（字节）',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`workspace_id`),
  KEY `idx_file_workspace_owner` (`owner_id`),
  CONSTRAINT `chk_file_workspace_quota` CHECK (`used_bytes` >= 0 AND `used_bytes` <= `quota_bytes`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人文件工作区表';

DROP TABLE IF EXISTS `file_folder`;
CREATE TABLE `file_folder` (
  `folder_id`    VARCHAR(36)  NOT NULL COMMENT '主键，文件夹 ID（前缀 fld_）',
  `owner_id`     VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `workspace_id` VARCHAR(36)  NOT NULL COMMENT '所属工作区 ID',
  `parent_id`    VARCHAR(36)  NULL     COMMENT '父目录 ID（根目录为 NULL）',
  `name`         VARCHAR(255) NOT NULL COMMENT '目录名称',
  `parent_key`   VARCHAR(36)  NOT NULL DEFAULT 'ROOT' COMMENT '唯一键辅助列：根目录固定 ROOT，子目录等于 parent_id',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`folder_id`),
  UNIQUE KEY `uk_file_folder_ws_parent_name` (`workspace_id`, `parent_key`, `name`),
  KEY `idx_file_folder_owner` (`owner_id`, `workspace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件目录树表';

DROP TABLE IF EXISTS `file_object`;
CREATE TABLE `file_object` (
  `file_id`            VARCHAR(36)  NOT NULL COMMENT '主键，文件对象 ID（前缀 fil_）',
  `owner_id`           VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `workspace_id`       VARCHAR(36)  NOT NULL COMMENT '所属工作区 ID',
  `folder_id`          VARCHAR(36)  NULL     COMMENT '所属目录 ID（根目录为 NULL）',
  `display_name`       VARCHAR(255) NOT NULL COMMENT '展示文件名',
  `mime_type`          VARCHAR(128) NOT NULL COMMENT '声明的 MIME 类型',
  `detected_mime_type` VARCHAR(128) NULL     COMMENT '服务端魔数检测的真实 MIME 类型',
  `size_bytes`         BIGINT       NOT NULL DEFAULT 0 COMMENT '文件字节大小',
  `sha256`             CHAR(64)     NULL     COMMENT 'SHA-256 摘要（仅 STAGING 期间可空，ACTIVE 必填）',
  `storage_rel_path`   VARCHAR(512) NULL     COMMENT '本地存储相对路径（仅 STAGING 期间可空，ACTIVE 必填）',
  `current_version_no` INT          NOT NULL DEFAULT 1 COMMENT '当前版本号，初始 1',
  `status`             VARCHAR(16)  NOT NULL DEFAULT 'STAGING' COMMENT '状态枚举：STAGING | ACTIVE | RECYCLED | PURGING | PURGED',
  `source_task_run_id` VARCHAR(36)  NULL     COMMENT '产物来源任务 ID',
  `deleted_at`         DATETIME(3)  NULL     COMMENT '逻辑删除时间（UTC）',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`file_id`),
  KEY `idx_file_object_owner_ws_status` (`owner_id`, `workspace_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件元数据主表';

DROP TABLE IF EXISTS `file_version`;
CREATE TABLE `file_version` (
  `file_version_id`  VARCHAR(36)  NOT NULL COMMENT '主键，文件版本 ID（前缀 flv_）',
  `owner_id`         VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `file_id`          VARCHAR(36)  NOT NULL COMMENT '关联文件 ID',
  `version_no`       INT          NOT NULL DEFAULT 1 COMMENT '版本序号，从 1 递增',
  `size_bytes`       BIGINT       NOT NULL COMMENT '版本字节大小',
  `sha256`           CHAR(64)     NOT NULL COMMENT '版本内容 SHA-256',
  `storage_rel_path` VARCHAR(512) NOT NULL COMMENT '版本内容相对存储路径',
  `idempotency_key`  VARCHAR(128) NULL     COMMENT '上传幂等键',
  `created_by_actor` VARCHAR(64)  NOT NULL COMMENT '创建主体（如 USER:usr_xxx / AGENT:agr_xxx）',
  `created_at`       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC，只追加）',
  PRIMARY KEY (`file_version_id`),
  UNIQUE KEY `uk_file_version_file_no` (`file_id`, `version_no`),
  KEY `idx_file_version_owner` (`owner_id`, `file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件不可变版本历史表';

-- ============================================================================
-- 5. Knowledge Base Domain (5 tables)
-- ============================================================================

DROP TABLE IF EXISTS `kb_base`;
CREATE TABLE `kb_base` (
  `kb_id`       VARCHAR(36)  NOT NULL COMMENT '主键，知识库 ID（前缀 kbb_）',
  `owner_id`    VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `name`        VARCHAR(128) NOT NULL COMMENT '知识库名称',
  `description` TEXT         NULL     COMMENT '知识库简介',
  `status`      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态枚举：ACTIVE | ARCHIVED | DELETED',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`kb_id`),
  KEY `idx_kb_base_owner_status` (`owner_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人知识库主表';

DROP TABLE IF EXISTS `kb_folder`;
CREATE TABLE `kb_folder` (
  `folder_id`  VARCHAR(36)  NOT NULL COMMENT '主键，知识库目录 ID（前缀 kbf_）',
  `owner_id`   VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `kb_id`      VARCHAR(36)  NOT NULL COMMENT '所属知识库 ID',
  `parent_id`  VARCHAR(36)  NULL     COMMENT '父目录 ID（根目录为 NULL）',
  `name`       VARCHAR(255) NOT NULL COMMENT '目录名称',
  `parent_key` VARCHAR(36)  NOT NULL DEFAULT 'ROOT' COMMENT '唯一键辅助列：根目录固定 ROOT，子目录等于 parent_id',
  `created_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`folder_id`),
  UNIQUE KEY `uk_kb_folder_kb_parent_name` (`kb_id`, `parent_key`, `name`),
  KEY `idx_kb_folder_owner` (`owner_id`, `kb_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库目录表';

DROP TABLE IF EXISTS `kb_document`;
CREATE TABLE `kb_document` (
  `doc_id`              VARCHAR(36)  NOT NULL COMMENT '主键，文档/笔记 ID（前缀 doc_）',
  `owner_id`            VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `kb_id`               VARCHAR(36)  NOT NULL COMMENT '所属知识库 ID',
  `folder_id`           VARCHAR(36)  NULL     COMMENT '所属目录 ID（根目录为 NULL）',
  `title`               VARCHAR(255) NOT NULL COMMENT '文档标题',
  `source_file_id`      VARCHAR(36)  NULL     COMMENT '导入来源文件 ID',
  `current_revision_id` VARCHAR(36)  NULL     COMMENT '当前生效修订 ID（同事务创建后回填）',
  `version`             BIGINT       NOT NULL DEFAULT 1 COMMENT '乐观锁版本号，初始 1',
  `status`              VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态枚举：ACTIVE | ARCHIVED | DELETED',
  `is_starred`          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否星标：0 否，1 是',
  `deleted_at`          DATETIME(3)  NULL     COMMENT '逻辑删除时间（UTC）',
  `created_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`doc_id`),
  KEY `idx_kb_document_owner_kb_status` (`owner_id`, `kb_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文档主表';

DROP TABLE IF EXISTS `kb_revision`;
CREATE TABLE `kb_revision` (
  `revision_id`           VARCHAR(36) NOT NULL COMMENT '主键，不可变修订 ID（前缀 rev_）',
  `owner_id`              VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `doc_id`                VARCHAR(36) NOT NULL COMMENT '所属文档 ID',
  `revision_no`           INT         NOT NULL DEFAULT 1 COMMENT '修订序号，从 1 递增',
  `content_markdown`      LONGTEXT    NOT NULL COMMENT 'Markdown 正文（创建后不可变）',
  `content_hash`          CHAR(64)    NOT NULL COMMENT '正文 SHA-256 哈希',
  `source_type`           VARCHAR(32) NOT NULL COMMENT '来源类型：MANUAL | IMPORT | AGENT',
  `index_generation`      BIGINT      NOT NULL DEFAULT 0 COMMENT '全文分片索引代次',
  `index_status`          VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT '索引状态枚举：PENDING | INDEXED | FAILED',
  `source_citations_json` JSON        NULL     COMMENT '可追溯来源引用元数据 JSON',
  `created_at`            DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  PRIMARY KEY (`revision_id`),
  UNIQUE KEY `uk_kb_revision_doc_no` (`doc_id`, `revision_no`),
  KEY `idx_kb_revision_owner` (`owner_id`, `doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库不可变修订历史表';

DROP TABLE IF EXISTS `kb_chunk`;
CREATE TABLE `kb_chunk` (
  `chunk_id`     VARCHAR(36)  NOT NULL COMMENT '主键，检索分片 ID（前缀 chk_）',
  `owner_id`     VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `doc_id`       VARCHAR(36)  NOT NULL COMMENT '所属文档 ID',
  `revision_id`  VARCHAR(36)  NOT NULL COMMENT '所属修订 ID',
  `chunk_index`  INT          NOT NULL COMMENT '分片序号（从 0 递增）',
  `heading_path` VARCHAR(512) NULL     COMMENT 'Markdown 标题路径',
  `char_start`   INT          NOT NULL COMMENT '原文起始字符偏移（含）',
  `char_end`     INT          NOT NULL COMMENT '原文结束字符偏移（不含）',
  `chunk_text`   TEXT         NOT NULL COMMENT '分片正文',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  PRIMARY KEY (`chunk_id`),
  UNIQUE KEY `uk_kb_chunk_rev_idx` (`revision_id`, `chunk_index`),
  KEY `idx_kb_chunk_owner_doc` (`owner_id`, `doc_id`),
  FULLTEXT KEY `ft_kb_chunk_text` (`chunk_text`) WITH PARSER ngram,
  CONSTRAINT `chk_kb_chunk_offsets` CHECK (`char_start` >= 0 AND `char_start` < `char_end`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库全文检索分片表（MySQL ngram）';

-- ============================================================================
-- 6. AI Provider & Model Usage Domain (2 tables)
-- ============================================================================

DROP TABLE IF EXISTS `ai_provider_config`;
CREATE TABLE `ai_provider_config` (
  `provider_id`       VARCHAR(36)  NOT NULL COMMENT '主键，模型供应商配置 ID（前缀 prv_）',
  `owner_id`          VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `name`              VARCHAR(128) NOT NULL COMMENT '供应商展示名称',
  `base_url`          VARCHAR(512) NOT NULL COMMENT 'OpenAI 兼容 API Base URL',
  `secret_ref_id`     VARCHAR(36)  NULL     COMMENT '加密凭据引用 ID（真实供应商必填，Mock 可空）',
  `default_model`     VARCHAR(128) NOT NULL COMMENT '默认模型名',
  `is_mock`           TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否为确定性 Mock 供应商：0 否，1 是',
  `capabilities_json` JSON         NOT NULL COMMENT '能力探测快照 JSON（streaming/tools/vision）',
  `status`            VARCHAR(24)  NOT NULL DEFAULT 'UNVERIFIED' COMMENT '状态枚举：UNVERIFIED | AVAILABLE | AUTH_FAILED | RATE_LIMITED | DISABLED',
  `last_probed_at`    DATETIME(3)  NULL     COMMENT '最近连通性探测时间（UTC）',
  `created_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`provider_id`),
  KEY `idx_ai_provider_owner_status` (`owner_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户模型供应商配置表';

DROP TABLE IF EXISTS `ai_model_usage`;
CREATE TABLE `ai_model_usage` (
  `request_id`             VARCHAR(36)    NOT NULL COMMENT '主键，模型调用请求 ID（前缀 req_）',
  `owner_id`               VARCHAR(36)    NOT NULL COMMENT '归属用户 ID',
  `provider_id`            VARCHAR(36)    NOT NULL COMMENT '供应商配置 ID',
  `model_name`             VARCHAR(128)   NOT NULL COMMENT '实际模型名称',
  `prompt_tokens`          BIGINT         NULL     COMMENT '输入 Token 数（缺失保持 NULL）',
  `completion_tokens`      BIGINT         NULL     COMMENT '输出 Token 数（缺失保持 NULL）',
  `is_estimated`           TINYINT(1)     NOT NULL DEFAULT 0 COMMENT '是否估算值：0 否，1 是',
  `cost_amount`            DECIMAL(18,8)  NULL     COMMENT '费用金额（缺失保持 NULL）',
  `currency`               VARCHAR(3)     NULL     COMMENT '币种（如 USD/CNY）',
  `latency_first_token_ms` BIGINT         NULL     COMMENT '首字延迟（ms）',
  `latency_total_ms`       BIGINT         NULL     COMMENT '总耗时（ms）',
  `finish_reason`          VARCHAR(64)    NULL     COMMENT '结束原因（stop/length/tool_calls/error）',
  `retry_of_request_id`    VARCHAR(36)    NULL     COMMENT '重试来源请求 ID',
  `task_run_id`            VARCHAR(36)    NULL     COMMENT '关联后台任务 ID',
  `message_id`             VARCHAR(36)    NULL     COMMENT '关联对话消息 ID',
  `created_at`             DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`             DATETIME(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`request_id`),
  KEY `idx_ai_model_usage_owner_created` (`owner_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='模型调用与用量记录表';

-- ============================================================================
-- 7. Chat & SSE Stream Domain (3 tables)
-- ============================================================================

DROP TABLE IF EXISTS `chat_session`;
CREATE TABLE `chat_session` (
  `session_id`         VARCHAR(36)  NOT NULL COMMENT '主键，对话会话 ID（前缀 chs_）',
  `owner_id`           VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `title`              VARCHAR(255) NOT NULL DEFAULT '新对话' COMMENT '会话标题',
  `mode`               VARCHAR(16)  NOT NULL DEFAULT 'QA' COMMENT '模式枚举：QA | AGENT',
  `active_provider_id` VARCHAR(36)  NULL     COMMENT '当前选用供应商 ID',
  `active_model`       VARCHAR(128) NULL     COMMENT '当前选用模型名称',
  `bound_kb_ids_json`  JSON         NOT NULL COMMENT '绑定的知识库 ID 列表 JSON',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`session_id`),
  KEY `idx_chat_session_owner_updated` (`owner_id`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 对话会话表';

DROP TABLE IF EXISTS `chat_message`;
CREATE TABLE `chat_message` (
  `message_id`          VARCHAR(36) NOT NULL COMMENT '主键，对话消息 ID（前缀 msg_）',
  `owner_id`            VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `session_id`          VARCHAR(36) NOT NULL COMMENT '所属会话 ID',
  `parent_message_id`   VARCHAR(36) NULL     COMMENT '父消息 ID',
  `role`                VARCHAR(24) NOT NULL COMMENT '消息角色枚举：USER | ASSISTANT | SYSTEM_SUMMARY',
  `content_text`        LONGTEXT    NOT NULL COMMENT '消息正文',
  `status`              VARCHAR(16) NOT NULL DEFAULT 'COMPLETED' COMMENT '状态枚举：STREAMING | COMPLETED | INTERRUPTED | CANCELLED | FAILED',
  `model_snapshot_json` JSON        NULL     COMMENT '模型配置快照 JSON',
  `linked_task_run_id`  VARCHAR(36) NULL     COMMENT '关联 Agent 后台任务 ID',
  `citations_json`      JSON        NULL     COMMENT '知识库引用列表 JSON',
  `memory_refs_json`    JSON        NULL     COMMENT '命中记忆 ID 列表 JSON',
  `usage_request_id`    VARCHAR(36) NULL     COMMENT '关联模型用量请求 ID',
  `last_seq`            BIGINT      NOT NULL DEFAULT 0 COMMENT '最后已落盘流事件序号',
  `created_at`          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`message_id`),
  KEY `idx_chat_message_session_created` (`session_id`, `created_at`),
  KEY `idx_chat_message_owner` (`owner_id`, `session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 对话消息表';

DROP TABLE IF EXISTS `chat_stream_event`;
CREATE TABLE `chat_stream_event` (
  `event_id`     VARCHAR(36) NOT NULL COMMENT '主键，流式事件 ID（前缀 cse_）',
  `owner_id`     VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `message_id`   VARCHAR(36) NOT NULL COMMENT '所属助手消息 ID',
  `seq_id`       BIGINT      NOT NULL COMMENT '消息内严格递增序号（用于 Last-Event-ID 断线重放）',
  `event_type`   VARCHAR(64) NOT NULL COMMENT '事件类型：delta | citation | usage | done | error',
  `payload_json` JSON        NOT NULL COMMENT '事件载荷 JSON',
  `created_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC，只追加）',
  PRIMARY KEY (`event_id`),
  UNIQUE KEY `uk_chat_stream_msg_seq` (`message_id`, `seq_id`),
  KEY `idx_chat_stream_owner` (`owner_id`, `message_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='对话 SSE 持久事件表（与任务事件流隔离）';

-- ============================================================================
-- 8. Agent Execution Domain (4 tables)
-- ============================================================================

DROP TABLE IF EXISTS `agent_run`;
CREATE TABLE `agent_run` (
  `agent_run_id`           VARCHAR(36) NOT NULL COMMENT '主键，Agent 执行实例 ID（前缀 agr_）',
  `owner_id`               VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `task_run_id`            VARCHAR(36) NOT NULL COMMENT '关联 task_run.task_run_id（一对一）',
  `goal_text`              TEXT        NOT NULL COMMENT '用户目标描述',
  `allowed_scope_json`     JSON        NOT NULL COMMENT '允许访问的资源范围 JSON',
  `status`                 VARCHAR(32) NOT NULL DEFAULT 'PENDING' COMMENT '状态枚举：PENDING | PLANNING | RUNNING | WAITING_APPROVAL | WAITING_CLARIFICATION | PAUSED | SUCCEEDED | PARTIAL | FAILED | CANCELLED',
  `current_plan_version`   INT         NOT NULL DEFAULT 1 COMMENT '当前计划版本号，初始 1',
  `budget_max_steps`       INT         NOT NULL DEFAULT 10 COMMENT '最大步骤预算',
  `budget_max_model_calls` INT         NOT NULL DEFAULT 20 COMMENT '最大模型调用预算',
  `budget_timeout_sec`     INT         NOT NULL DEFAULT 300 COMMENT '超时预算（秒）',
  `used_steps`             INT         NOT NULL DEFAULT 0 COMMENT '已消耗步骤数，初始 0',
  `used_model_calls`       INT         NOT NULL DEFAULT 0 COMMENT '已消耗模型调用数，初始 0',
  `started_at`             DATETIME(3) NULL     COMMENT '开始执行时间（UTC）',
  `finished_at`            DATETIME(3) NULL     COMMENT '结束时间（UTC）',
  `terminal_reason`        VARCHAR(64) NULL     COMMENT '终态原因码',
  `created_at`             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`agent_run_id`),
  UNIQUE KEY `uk_agent_run_task_run` (`task_run_id`),
  KEY `idx_agent_run_owner` (`owner_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 执行主表';

DROP TABLE IF EXISTS `agent_plan`;
CREATE TABLE `agent_plan` (
  `plan_id`       VARCHAR(36) NOT NULL COMMENT '主键，计划版本 ID（前缀 pln_）',
  `owner_id`      VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `agent_run_id`  VARCHAR(36) NOT NULL COMMENT '所属 Agent 执行 ID',
  `plan_version`  INT         NOT NULL DEFAULT 1 COMMENT '计划版本号，从 1 递增',
  `steps_json`    JSON        NOT NULL COMMENT '计划步骤清单 JSON',
  `change_reason` TEXT        NULL     COMMENT '重规划原因说明',
  `created_at`    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC，只追加）',
  PRIMARY KEY (`plan_id`),
  UNIQUE KEY `uk_agent_plan_run_ver` (`agent_run_id`, `plan_version`),
  KEY `idx_agent_plan_owner` (`owner_id`, `agent_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 计划快照表';

DROP TABLE IF EXISTS `agent_step`;
CREATE TABLE `agent_step` (
  `step_id`           VARCHAR(36)  NOT NULL COMMENT '主键，步骤 ID（前缀 stp_）',
  `owner_id`          VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `agent_run_id`      VARCHAR(36)  NOT NULL COMMENT '所属 Agent 执行 ID',
  `plan_version`      INT          NOT NULL DEFAULT 1 COMMENT '所属计划版本',
  `step_no`           INT          NOT NULL COMMENT '步骤序号（从 1 递增）',
  `status`            VARCHAR(32)  NOT NULL DEFAULT 'PENDING' COMMENT '状态枚举：PENDING | WAITING_APPROVAL | DISPATCHED | SUCCEEDED | FAILED | PENDING_RECONCILE | SKIPPED | CANCELLED',
  `tool_key`          VARCHAR(128) NULL     COMMENT '调用工具标识',
  `tool_version`      VARCHAR(32)  NULL     COMMENT '调用工具版本',
  `args_json`         JSON         NULL     COMMENT '工具调用入参 JSON',
  `idempotency_key`   CHAR(64)     NULL     COMMENT '步骤执行幂等指纹',
  `approval_id`       VARCHAR(36)  NULL     COMMENT '关联高风险审批单 ID',
  `artifact_ref_json` JSON         NULL     COMMENT '步骤产物引用 JSON',
  `dispatched_at`     DATETIME(3)  NULL     COMMENT '派发时间（UTC）',
  `finished_at`       DATETIME(3)  NULL     COMMENT '完成时间（UTC）',
  `created_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`step_id`),
  UNIQUE KEY `uk_agent_step_run_plan_no` (`agent_run_id`, `plan_version`, `step_no`),
  KEY `idx_agent_step_owner` (`owner_id`, `agent_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Agent 步骤执行表';

DROP TABLE IF EXISTS `tool_invocation_attempt`;
CREATE TABLE `tool_invocation_attempt` (
  `attempt_id`          VARCHAR(36)  NOT NULL COMMENT '主键，工具调用尝试 ID（前缀 att_）',
  `owner_id`            VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `step_id`             VARCHAR(36)  NOT NULL COMMENT '所属步骤 ID',
  `attempt_no`          INT          NOT NULL DEFAULT 1 COMMENT '尝试次数，从 1 递增',
  `tool_key`            VARCHAR(128) NOT NULL COMMENT '工具标识',
  `tool_version`        VARCHAR(32)  NOT NULL COMMENT '工具版本',
  `sanitized_args_json` JSON         NULL     COMMENT '脱敏后参数 JSON',
  `receipt_status`      VARCHAR(32)  NULL     COMMENT '回执状态（NULL 表示在途）：SUCCEEDED | FAILED | UNKNOWN_EFFECT',
  `receipt_body_json`   JSON         NULL     COMMENT '回执内容 JSON',
  `latency_ms`          BIGINT       NULL     COMMENT '执行耗时（ms）',
  `started_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '开始时间（UTC）',
  `finished_at`         DATETIME(3)  NULL     COMMENT '结束时间（UTC）',
  `created_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`          DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`attempt_id`),
  UNIQUE KEY `uk_tool_attempt_step_no` (`step_id`, `attempt_no`),
  KEY `idx_tool_attempt_owner` (`owner_id`, `step_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工具调用尝试与在途回执表';

-- ============================================================================
-- 9. Memory Domain (2 tables)
-- ============================================================================

DROP TABLE IF EXISTS `mem_entry`;
CREATE TABLE `mem_entry` (
  `memory_id`             VARCHAR(36)  NOT NULL COMMENT '主键，记忆条目 ID（前缀 mem_）',
  `owner_id`              VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `category`              VARCHAR(24)  NOT NULL COMMENT '分类枚举：PREFERENCE | GOAL | PROJECT | FACT | HEALTH | FINANCE',
  `topic_key`             VARCHAR(128) NOT NULL COMMENT '主题键（用于冲突检测与串行写入）',
  `scope`                 VARCHAR(128) NOT NULL DEFAULT 'GLOBAL' COMMENT '作用域（默认 GLOBAL）',
  `content_text`          TEXT         NOT NULL COMMENT '记忆正文',
  `statement_type`        VARCHAR(24)  NOT NULL DEFAULT 'USER_EXPLICIT' COMMENT '陈述来源枚举：USER_EXPLICIT | MODEL_INFERRED | UNCONFIRMED_GUESS',
  `status`                VARCHAR(24)  NOT NULL DEFAULT 'CANDIDATE' COMMENT '状态枚举：CANDIDATE | CONFIRMED | REJECTED | CONFLICT_PENDING | EXPIRED | REVOKED | SUPERSEDED',
  `is_sensitive`          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否敏感记忆：0 否，1 是',
  `allow_external_send`   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否允许外发给外部模型：0 禁止（默认），1 允许',
  `confidence`            DECIMAL(4,3) NULL     COMMENT '置信度 0.000~1.000',
  `importance`            INT          NOT NULL DEFAULT 3 COMMENT '重要度 1~5',
  `valid_from`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '生效起始时间（UTC）',
  `valid_to`              DATETIME(3)  NULL     COMMENT '失效时间（UTC）',
  `source_type`           VARCHAR(32)  NOT NULL COMMENT '来源类型：CHAT | MANUAL | TASK',
  `source_ref_id`         VARCHAR(128) NULL     COMMENT '来源对象引用 ID',
  `replaced_by_memory_id` VARCHAR(36)  NULL     COMMENT '被替代的新记忆 ID',
  `version`               BIGINT       NOT NULL DEFAULT 1 COMMENT '乐观锁版本号，初始 1',
  `created_at`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`memory_id`),
  KEY `idx_mem_entry_owner_topic_scope_status` (`owner_id`, `topic_key`, `scope`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人长期记忆表';

DROP TABLE IF EXISTS `mem_usage_log`;
CREATE TABLE `mem_usage_log` (
  `usage_id`        VARCHAR(36) NOT NULL COMMENT '主键，记忆命中记录 ID（前缀 mul_）',
  `owner_id`        VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `memory_id`       VARCHAR(36) NOT NULL COMMENT '关联记忆 ID',
  `chat_message_id` VARCHAR(36) NULL     COMMENT '关联对话消息 ID',
  `task_run_id`     VARCHAR(36) NULL     COMMENT '关联后台任务 ID',
  `purpose`         VARCHAR(64) NOT NULL COMMENT '使用目的：PROMPT_INJECTION | AGENT_CONTEXT',
  `used_at`         DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '使用时间（UTC）',
  `created_at`      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC，只追加）',
  PRIMARY KEY (`usage_id`),
  KEY `idx_mem_usage_owner_msg` (`owner_id`, `chat_message_id`),
  KEY `idx_mem_usage_owner_task` (`owner_id`, `task_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='长期记忆引用审计表';

-- ============================================================================
-- 10. Extension & Tool Catalog Domain (2 tables)
-- ============================================================================

DROP TABLE IF EXISTS `ext_tool_definition`;
CREATE TABLE `ext_tool_definition` (
  `tool_id`            VARCHAR(36)  NOT NULL COMMENT '主键，全局工具定义 ID（前缀 tol_）',
  `tool_key`           VARCHAR(128) NOT NULL COMMENT '工具唯一键（如 kb.create_note）',
  `tool_version`       VARCHAR(32)  NOT NULL COMMENT '语义化版本号（如 1.0.0）',
  `owner_app_key`      VARCHAR(64)  NOT NULL COMMENT '所属应用键（如 kb / file / task）',
  `source_type`        VARCHAR(24)  NOT NULL DEFAULT 'BUILTIN' COMMENT '来源枚举：BUILTIN | PLUGIN',
  `risk_level`         VARCHAR(16)  NOT NULL COMMENT '风险等级枚举：LOW | MEDIUM | HIGH',
  `input_schema_json`  JSON         NOT NULL COMMENT '输入参数 JSON Schema',
  `output_schema_json` JSON         NOT NULL COMMENT '输出结果 JSON Schema',
  `idempotent_mode`    VARCHAR(24)  NOT NULL COMMENT '幂等模式枚举：IDEMPOTENT | KEYED_IDEMPOTENT | NON_IDEMPOTENT',
  `rate_limit_per_min` INT          NULL     COMMENT '每分钟调用限流次数',
  `status`             VARCHAR(24)  NOT NULL DEFAULT 'ACTIVE' COMMENT '状态枚举：ACTIVE | DEPRECATED | DISABLED',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`tool_id`),
  UNIQUE KEY `uk_ext_tool_key_version` (`tool_key`, `tool_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='全局工具定义目录表（P0 仅全局定义）';

DROP TABLE IF EXISTS `ext_tool_user_state`;
CREATE TABLE `ext_tool_user_state` (
  `state_id`     VARCHAR(36)  NOT NULL COMMENT '主键，用户级工具开关 ID（前缀 tus_）',
  `owner_id`     VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `tool_key`     VARCHAR(128) NOT NULL COMMENT '工具键',
  `tool_version` VARCHAR(32)  NOT NULL COMMENT '工具版本',
  `enabled`      TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '用户级启停开关：1 启用，0 停用',
  `version`      BIGINT       NOT NULL DEFAULT 1 COMMENT '乐观锁版本号，初始 1',
  `created_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`   DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`state_id`),
  UNIQUE KEY `uk_ext_tool_user_state` (`owner_id`, `tool_key`, `tool_version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户级工具启停状态表（不修改全局定义）';

-- ============================================================================
-- 11. Tasks & Background Execution Domain (3 tables)
-- ============================================================================

DROP TABLE IF EXISTS `task_manual_todo`;
CREATE TABLE `task_manual_todo` (
  `todo_id`     VARCHAR(36)  NOT NULL COMMENT '主键，普通待办 ID（前缀 tdo_）',
  `owner_id`    VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `title`       VARCHAR(255) NOT NULL COMMENT '待办标题',
  `due_at`      DATETIME(3)  NULL     COMMENT '截止时间（UTC）',
  `status`      VARCHAR(16)  NOT NULL DEFAULT 'OPEN' COMMENT '状态枚举：OPEN | DONE | ARCHIVED',
  `reminder_at` DATETIME(3)  NULL     COMMENT '提醒时间（UTC）',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`todo_id`),
  KEY `idx_task_manual_todo_owner_status_due` (`owner_id`, `status`, `due_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='普通人工待办表（不触发 AI）';

DROP TABLE IF EXISTS `task_run`;
CREATE TABLE `task_run` (
  `task_run_id`               VARCHAR(36)  NOT NULL COMMENT '主键，后台任务实例 ID（前缀 tsk_）',
  `owner_id`                  VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `schedule_id`               VARCHAR(36)  NULL     COMMENT '周期调度 ID（P0 固定为空，预留 P1）',
  `trigger_key`               VARCHAR(128) NULL     COMMENT '周期触发防重键（P0 固定为空）',
  `source_type`               VARCHAR(24)  NOT NULL COMMENT '来源枚举：CHAT_AGENT | MANUAL | IMPORT',
  `status`                    VARCHAR(24)  NOT NULL DEFAULT 'QUEUED' COMMENT '主状态枚举：QUEUED | RUNNING | SUCCEEDED | PARTIAL | FAILED | PENDING_RECONCILE | CANCELLED',
  `sub_status`                VARCHAR(32)  NULL     COMMENT '子状态枚举：WAITING_APPROVAL | WAITING_CLARIFICATION | PAUSED | RECOVERING',
  `lease_owner`               VARCHAR(64)  NULL     COMMENT '当前持有租约的执行节点标识',
  `lease_version`             BIGINT       NOT NULL DEFAULT 0 COMMENT '租约乐观锁版本号，初始 0',
  `lease_expires_at`          DATETIME(3)  NULL     COMMENT '租约过期时间（UTC）',
  `grant_ids_json`            JSON         NOT NULL COMMENT '绑定授权 ID 列表 JSON',
  `artifacts_json`            JSON         NULL     COMMENT '产物引用列表 JSON',
  `error_code`                VARCHAR(64)  NULL     COMMENT '终态错误码',
  `trace_id`                  VARCHAR(64)  NOT NULL COMMENT '链路追踪 ID',
  `finished_at`               DATETIME(3)  NULL     COMMENT '结束时间（UTC）',
  `interrupt_requested`       VARCHAR(16)  NULL     COMMENT '中断请求标志：PAUSE | CANCEL',
  `notification_delivered_at` DATETIME(3)  NULL     COMMENT '终态通知送达时间（UTC）',
  `created_at`                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`task_run_id`),
  UNIQUE KEY `uk_task_run_scheduled` (`owner_id`, `schedule_id`, `trigger_key`),
  KEY `idx_task_run_status_lease` (`status`, `sub_status`, `lease_expires_at`),
  KEY `idx_task_run_owner_created` (`owner_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='持久化后台任务执行表（DB 租约调度，零 Quartz）';

DROP TABLE IF EXISTS `task_event_log`;
CREATE TABLE `task_event_log` (
  `event_id`     VARCHAR(36) NOT NULL COMMENT '主键，任务事件 ID（前缀 tev_）',
  `owner_id`     VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `task_run_id`  VARCHAR(36) NOT NULL COMMENT '所属后台任务 ID',
  `seq_id`       BIGINT      NOT NULL COMMENT '任务内严格递增序号（用于 SSE Last-Event-ID 重放）',
  `event_type`   VARCHAR(64) NOT NULL COMMENT '事件类型：task.started | plan.updated | step.dispatched | approval.required | task.completed 等',
  `payload_json` JSON        NOT NULL COMMENT '事件载荷 JSON',
  `created_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC，只追加）',
  PRIMARY KEY (`event_id`),
  UNIQUE KEY `uk_task_event_run_seq` (`task_run_id`, `seq_id`),
  KEY `idx_task_event_owner` (`owner_id`, `task_run_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='任务与 Agent 执行 SSE 事件日志表';

-- ============================================================================
-- 12. Productivity & Music Domain (3 tables)
-- ============================================================================

DROP TABLE IF EXISTS `prod_timer_session`;
CREATE TABLE `prod_timer_session` (
  `timer_id`       VARCHAR(36) NOT NULL COMMENT '主键，计时会话 ID（前缀 tmr_）',
  `owner_id`       VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `mode`           VARCHAR(16) NOT NULL COMMENT '模式枚举：POMODORO | COUNTDOWN',
  `duration_sec`   INT         NOT NULL COMMENT '总时长（秒）',
  `started_at_utc` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '开始时间（UTC）',
  `end_at_utc`     DATETIME(3) NULL     COMMENT '预计结束时间（UTC，暂停时可空）',
  `status`         VARCHAR(16) NOT NULL DEFAULT 'RUNNING' COMMENT '状态枚举：RUNNING | PAUSED | COMPLETED | CANCELLED',
  `notified_at`    DATETIME(3) NULL     COMMENT '到点通知时间（UTC）',
  `remaining_sec`  INT         NULL     COMMENT '暂停时保存的剩余秒数',
  `created_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`timer_id`),
  KEY `idx_prod_timer_owner_status` (`owner_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='持久化番茄钟与倒计时表';

DROP TABLE IF EXISTS `music_track`;
CREATE TABLE `music_track` (
  `track_id`      VARCHAR(36)   NOT NULL COMMENT '主键，音轨 ID（前缀 trk_）',
  `owner_id`      VARCHAR(36)   NOT NULL COMMENT '归属用户 ID',
  `file_id`       VARCHAR(36)   NOT NULL COMMENT '关联音频文件 ID（file_object.file_id）',
  `title`         VARCHAR(255)  NOT NULL COMMENT '曲目标题',
  `artist`        VARCHAR(255)  NULL     COMMENT '艺术家',
  `album`         VARCHAR(255)  NULL     COMMENT '专辑',
  `cover_file_id` VARCHAR(36)   NULL     COMMENT '封面图片文件 ID',
  `duration_sec`  DECIMAL(10,3) NULL     COMMENT '音频时长（秒）',
  `mime_type`     VARCHAR(128)  NOT NULL COMMENT '音频 MIME 类型（如 audio/mpeg）',
  `status`        VARCHAR(24)   NOT NULL DEFAULT 'ACTIVE' COMMENT '状态枚举：ACTIVE | MISSING_FILE | DELETED',
  `created_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`track_id`),
  KEY `idx_music_track_owner_status` (`owner_id`, `status`),
  KEY `idx_music_track_owner_artist_album` (`owner_id`, `artist`, `album`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人音乐曲库表';

DROP TABLE IF EXISTS `music_queue_state`;
CREATE TABLE `music_queue_state` (
  `queue_id`       VARCHAR(36)   NOT NULL COMMENT '主键，播放队列状态 ID（前缀 mqs_）',
  `owner_id`       VARCHAR(36)   NOT NULL COMMENT '归属用户 ID',
  `device_id`      VARCHAR(128)  NOT NULL COMMENT '设备标识',
  `track_ids_json` JSON          NOT NULL COMMENT '队列音轨 ID 有序数组 JSON',
  `current_index`  INT           NOT NULL DEFAULT 0 COMMENT '当前播放索引，初始 0',
  `position_sec`   DECIMAL(10,3) NOT NULL DEFAULT 0.000 COMMENT '当前播放进度（秒），初始 0',
  `play_mode`      VARCHAR(16)   NOT NULL DEFAULT 'SEQUENCE' COMMENT '播放模式枚举：SEQUENCE、LOOP、SINGLE',
  `volume`         DECIMAL(4,3)  NOT NULL DEFAULT 1.000 COMMENT '音量 0.000~1.000',
  `version`        BIGINT        NOT NULL DEFAULT 1 COMMENT '乐观锁版本号，初始 1',
  `created_at`     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`queue_id`),
  UNIQUE KEY `uk_music_queue_owner_device` (`owner_id`, `device_id`),
  CONSTRAINT `chk_music_queue_volume` CHECK (`volume` >= 0.000 AND `volume` <= 1.000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='跨路由持久化音乐播放队列状态表';

SET FOREIGN_KEY_CHECKS = 1;

-- ============================================================================
-- 13. Knowledge Base 增量能力（可选语义检索 / 标签 / 双向链接图谱）
--    由 kb-upgrade 追加；仅新增表（IF NOT EXISTS），不修改上述已有 39 张表。
--    无外键约束依赖，置于文件末尾不影响既有建表顺序。
-- ============================================================================

-- 向量索引状态表：记录每个修订的可选语义索引状态、模型版本与一致性信息
CREATE TABLE IF NOT EXISTS `kb_vector_index` (
  `index_id`      VARCHAR(36)  NOT NULL COMMENT '主键，向量索引状态 ID（前缀 vix_）',
  `owner_id`      VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `kb_id`         VARCHAR(36)  NOT NULL COMMENT '所属知识库 ID',
  `doc_id`        VARCHAR(36)  NOT NULL COMMENT '所属文档 ID',
  `revision_id`   VARCHAR(36)  NOT NULL COMMENT '所属修订 ID',
  `revision_no`   INT          NULL     COMMENT '修订序号',
  `vector_state`  VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT '状态枚举：PENDING | INDEXED | FAILED | SKIPPED | DELETED',
  `model_version` VARCHAR(128) NULL     COMMENT 'Embedding 模型版本（用于版本记录与一致性核对）',
  `dimension`     INT          NULL     COMMENT '向量维度',
  `point_count`   INT          NULL     COMMENT '写入 Qdrant 的向量条数',
  `retry_count`   INT          NOT NULL DEFAULT 0 COMMENT '重试次数',
  `last_error`    VARCHAR(512) NULL     COMMENT '最近一次失败原因（截断）',
  `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  `updated_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
  PRIMARY KEY (`index_id`),
  UNIQUE KEY `uk_kb_vector_index_revision` (`revision_id`),
  KEY `idx_kb_vector_index_owner_state` (`owner_id`, `vector_state`),
  KEY `idx_kb_vector_index_owner_doc` (`owner_id`, `doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库可选语义向量索引状态表';

-- 知识库标签表（按 owner 隔离）
CREATE TABLE IF NOT EXISTS `kb_tag` (
  `tag_id`     VARCHAR(36)  NOT NULL COMMENT '主键，标签 ID（前缀 tag_）',
  `owner_id`   VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `name`       VARCHAR(64)  NOT NULL COMMENT '标签名称',
  `created_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  PRIMARY KEY (`tag_id`),
  UNIQUE KEY `uk_kb_tag_owner_name` (`owner_id`, `name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库标签表';

-- 文档-标签关联表
CREATE TABLE IF NOT EXISTS `kb_doc_tag` (
  `id`         VARCHAR(36) NOT NULL COMMENT '主键，关联 ID（前缀 dtg_）',
  `owner_id`   VARCHAR(36) NOT NULL COMMENT '归属用户 ID',
  `doc_id`     VARCHAR(36) NOT NULL COMMENT '文档 ID',
  `tag_id`     VARCHAR(36) NOT NULL COMMENT '标签 ID',
  `created_at` DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_kb_doc_tag` (`doc_id`, `tag_id`),
  KEY `idx_kb_doc_tag_owner_doc` (`owner_id`, `doc_id`),
  KEY `idx_kb_doc_tag_owner_tag` (`owner_id`, `tag_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文档-标签关联表';

-- 文档双向链接表（基于正文 [[目标]] 语法解析，双向落边，不使用随机数据）
CREATE TABLE IF NOT EXISTS `kb_doc_link` (
  `link_id`        VARCHAR(36)  NOT NULL COMMENT '主键，链接 ID（前缀 lnk_）',
  `owner_id`       VARCHAR(36)  NOT NULL COMMENT '归属用户 ID',
  `kb_id`          VARCHAR(36)  NOT NULL COMMENT '所属知识库 ID',
  `source_doc_id`  VARCHAR(36)  NOT NULL COMMENT '源文档 ID',
  `target_doc_id`  VARCHAR(36)  NOT NULL COMMENT '目标文档 ID',
  `target_title`   VARCHAR(255) NULL     COMMENT '目标标题（便于展示）',
  `bidirectional`  TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否双向链接：0 否，1 是',
  `created_at`     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
  PRIMARY KEY (`link_id`),
  UNIQUE KEY `uk_kb_doc_link_src_tgt` (`source_doc_id`, `target_doc_id`),
  KEY `idx_kb_doc_link_owner_src` (`owner_id`, `source_doc_id`),
  KEY `idx_kb_doc_link_owner_tgt` (`owner_id`, `target_doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='知识库文档双向链接表';
