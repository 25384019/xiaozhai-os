# XiaoZhaiOS Phase 1 架构与工程底座交接说明（供后续 AI / Swarm Worker 读取）

> 本文档用于向后续接手的 AI（含 4 个 DeepSeek Swarm Worker）说明 **Phase 1 架构与工程底座负责人** 已落盘的全部成果、契约边界与并行开发指令。  
> 所有产物均位于 `e:\java实训\工作区\` 下，严格遵循 V1.1 独立审计修订候选（仅 P0 范围，零 Redis / 零 Qdrant / 零 MinIO / 零 Quartz）。

---

## 一、已完成产物总览

```text
e:\java实训\工作区\
├── PHASE1_HANDOFF.md                # 本交接文档
├── sql\
│   ├── schema.sql                   # 39 张 P0 表 MySQL 8.0 DDL（InnoDB / utf8mb4 / ngram 全文索引）
│   └── seed_demo.sql                # 演示账号、默认空间/知识库、Mock 供应商、内置工具目录
├── backend\                         # Java 17 + Spring Boot 3.3.5 + MyBatis-Plus 3.5.9 + Spring Security
│   ├── pom.xml
│   └── src\
│       ├── main\resources\application.yml
│       ├── main\java\com\xiaozhaios\
│       │   ├── XiaoZhaiOsApplication.java
│       │   ├── kernel\              # 已完成的公共底座（禁止下游 Worker 破坏性修改）
│       │   ├── provider\spi\        # 已完成的 AiModelClient + DeterministicMockProvider + OpenAiCompatibleProvider
│       │   ├── auth\                # [Worker-Core 独占]
│       │   ├── sys\                 # [Worker-Core 独占]
│       │   ├── core\                # [Worker-Core 独占]
│       │   ├── file\                # [Worker-Core 独占]
│       │   ├── kb\                  # [Worker-Core 独占]
│       │   ├── provider\            # [Worker-AI 独占，除 spi/ 外]
│       │   ├── chat\                # [Worker-AI 独占]
│       │   ├── memory\              # [Worker-AI 独占]
│       │   ├── task\                # [Worker-Agent 独占]
│       │   ├── agent\               # [Worker-Agent 独占]
│       │   └── extension\           # [Worker-Agent 独占]
│       └── test\java\com\xiaozhaios\kernel\KernelFoundationTest.java
└── frontend\                        # Vue 3 + Vite 5 + TypeScript + Pinia + Vue Router
    ├── package.json
    ├── vite.config.ts               # 已配置 /api -> http://127.0.0.1:8080 代理
    └── src\
        ├── api\{types.ts, http.ts, sse.ts}
        ├── stores\{auth.ts, player.ts}
        ├── layouts\WorkspaceShell.vue
        ├── components\GlobalAudioPlayer.vue
        ├── router\index.ts          # 已配置 P0 14 个核心页面路由
        └── views\*.vue              # [Worker-Frontend 独占填充]
```

---

## 二、数据库底座（39 张 P0 表）

脚本路径：`sql/schema.sql`、`sql/seed_demo.sql`。

### 39 张 P0 表清单（按领域分组）
1. **Auth & Identity (4)**：`sys_user`, `auth_session`, `auth_grant`, `auth_approval`
2. **System / Vault / Audit / Config / Idempotency (4)**：`sys_secret_vault`, `sys_audit_event`, `sys_config`, `sys_idempotency_record`
3. **Workspace Core (3)**：`ws_app_registry`, `ws_recent_app`, `ws_notification`
4. **File Storage (4)**：`file_workspace`, `file_folder`, `file_object`, `file_version`
5. **Knowledge Base (5)**：`kb_base`, `kb_folder`, `kb_document`, `kb_revision`, `kb_chunk`（含 `FULLTEXT KEY ft_kb_chunk_text (chunk_text) WITH PARSER ngram`）
6. **AI Provider & Usage (2)**：`ai_provider_config`, `ai_model_usage`
7. **Chat & SSE Stream (3)**：`chat_session`, `chat_message`, `chat_stream_event`
8. **Agent Execution (4)**：`agent_run`, `agent_plan`, `agent_step`, `tool_invocation_attempt`
9. **Memory (2)**：`mem_entry`, `mem_usage_log`
10. **Extension & Tool Catalog (2)**：`ext_tool_definition`, `ext_tool_user_state`
11. **Tasks & Background Execution (3)**：`task_manual_todo`, `task_run`, `task_event_log`
12. **Productivity & Music (3)**：`prod_timer_session`, `music_track`, `music_queue_state`

### 关键约束与种子数据
- `file_folder.parent_key` 与 `kb_folder.parent_key` 默认 `'ROOT'`，避免 MySQL 唯一索引下 `NULL` 重复。
- 所有私有表均含 `owner_id VARCHAR(36) NOT NULL`；`sys_config`、`ext_tool_definition` 为全局表；`sys_audit_event.owner_id` 可空。
- 预置测试账号（明文密码统一为 `Password123!`，BCrypt cost 10 已通过 Spring Security 验证）：
  - `demo_alice`（`usr_demo_alice`, `USER`）
  - `demo_bob`（`usr_demo_bob`, `USER`）
  - `demo_admin`（`usr_demo_admin`, `ADMIN`）
- 预置内置工具目录：`kb.search`、`kb.create_note`、`kb.read_doc`、`file.read_meta`、`task.create_todo`（均为 `1.0.0`）。

---

## 三、后端公共底座清单（`backend/src/main/java/com/xiaozhaios/`）

| 路径 | 职责说明 |
|---|---|
| `kernel/config/XiaoZhaiProperties.java` | 绑定 `xiaozhai.*` 配置（本地存储目录、`APP_MASTER_KEY`、SSRF 白名单、会话 TTL） |
| `kernel/web/ApiResponse.java` | 统一响应包装 `ApiResponse<T>` |
| `kernel/web/ErrorResponse.java` | 对齐 OpenAPI 的 `ErrorResponse` 记录类 |
| `kernel/web/TraceIdFilter.java` | 生成/透传 `X-Trace-Id` 并写入 MDC 与响应头 |
| `kernel/exception/ErrorCode.java` | 标准错误码枚举（含 `VERSION_CONFLICT`、`APPROVAL_MISMATCH`、`GRANT_REQUIRED_OR_REVOKED`、`RESOURCE_NOT_FOUND_OR_UNAUTHORIZED` 404 越权隐身等） |
| `kernel/exception/BizException.java` | 统一业务异常（含 `BizException.notFoundOrUnauthorized()` 404 工厂方法） |
| `kernel/exception/GlobalExceptionHandler.java` | 全局异常拦截，输出 OpenAPI `ErrorResponse` 与 `X-Trace-Id` |
| `kernel/security/CurrentUser.java` | 当前登录主体上下文记录（`userId`, `username`, `role`, `sessionId`, `timezone`） |
| `kernel/security/CurrentUserContext.java` | ThreadLocal 持有器，提供 `require()`、`requireUserId()`、`assertOwner()`（越权直接抛 404） |
| `kernel/security/TokenSessionResolver.java` | 会话解析 SPI（由 `Worker-Core` 在 `auth` 模块实现 `auth_session` 查询 Bean 后自动替代默认空实现） |
| `kernel/security/BearerTokenAuthFilter.java` | 解析 `Authorization: Bearer <token>` -> SHA-256 -> 查询活跃会话 |
| `kernel/security/SecurityConfig.java` | Spring Security 6 无状态配置与 `BCryptPasswordEncoder` |
| `kernel/crypto/AesGcmCryptoService.java` | AES-256-GCM 加密/解密（12 字节随机 IV + `keyVersion` + `maskSecret` 脱敏） |
| `kernel/security/OutboundUrlValidator.java` | 出站 SSRF 校验器（默认阻断回环、私有 IPv4/IPv6、链路本地与云元数据地址，支持白名单） |
| `kernel/util/IdGenerator.java` | 带域前缀的 `<= 36` 位 ID 生成器、256-bit Bearer Token 生成器与 SHA-256 工具 |
| `kernel/port/in/KbPort.java` | 跨模块知识库契约（供 Chat / Agent 调用 `createNote`、`readDocument`、`searchChunks`） |
| `kernel/port/in/FilePort.java` | 跨模块文件契约（供 KB / Music / Agent 校验归属并读取 ACTIVE 文件路径） |
| `kernel/port/in/AuthzPort.java` | 跨模块授权与高风险审批核验契约 |
| `kernel/port/in/AuditPort.java` | 跨模块脱敏审计事件写入契约 |
| `provider/spi/AiModelClient.java` | 模型供应商统一 SPI |
| `provider/spi/DeterministicMockProvider.java` | 确定性 Mock 供应商（支持分段流式、模拟调用 `kb.create_note`、以及 `[FAULT:401]`/`[FAULT:429]`/`[FAULT:TIMEOUT]`/`[FAULT:DROP]` 故障触发） |
| `provider/spi/OpenAiCompatibleProvider.java` | 标准 OpenAI 兼容 HTTPS 直连适配器（强制经过 `OutboundUrlValidator`） |

---

## 四、前端工程底座清单（`frontend/src/`）

- `api/types.ts`：完整对齐 OpenAPI V1.1 的 P0 TypeScript 类型定义。
- `api/http.ts`：基于 `fetch` 的统一请求客户端，自动注入 `Authorization: Bearer <token>`、`Idempotency-Key`，处理 401 自动登出，抛出结构化 `ApiError`。
- `api/sse.ts`：严格基于 `fetch` 读取 `text/event-stream` 的 SSE 客户端（禁用原生 `EventSource`），支持 `Authorization` 头、`Last-Event-ID` 断线重放与 `AbortSignal` 取消。
- `stores/auth.ts`、`stores/player.ts`：Pinia 认证状态与跨路由音频队列状态。
- `layouts/WorkspaceShell.vue` + `components/GlobalAudioPlayer.vue`：顶层外壳与全局单例 `<audio>` 播放器（位于 `<router-view />` 之外，切换路由不中断播放进度）。
- `router/index.ts` + `views/*.vue`：已建立 P0 14 个核心页面占位路由（`/login`, `/workspace`, `/files`, `/kb`, `/chat`, `/tasks`, `/approvals`, `/providers`, `/memory`, `/extensions`, `/music`, `/timer`, `/audit`, `/settings`）。

---

## 五、给 4 个 DeepSeek Swarm Worker 的并行任务指令（严格目录隔离）

> 规则：所有 Worker 禁止修改 `kernel/`、`provider/spi/` 与 `sql/schema.sql`；跨模块调用一律通过 `com.xiaozhaios.kernel.port.in.*` 接口。

### 1. Worker-Core（核心基础业务）
- **独占目录**：`backend/src/main/java/com/xiaozhaios/{auth,sys,core,file,kb}/`
- **必做任务**：
  1. `auth/`：实现注册/登录/登出/`/auth/me`、实现 `TokenSessionResolver` Bean（查询 `auth_session` SHA-256 哈希与过期校验）、实现 `auth_grant` 授权签发/撤销、`auth_approval` 审批单查询与裁决，并实现 `AuthzPort`。
  2. `sys/`：实现 `/api/v1/sys/health`、`/api/v1/sys/audit-events`（脱敏查询），并实现 `AuditPort` 与 `sys_secret_vault` / `sys_idempotency_record` 通用服务。
  3. `core/`：实现工作台 `/api/v1/workspace/{apps,recent,notifications}`、番茄钟 `/api/v1/tools/timers/*`、音乐曲库与 Range 流式播放 `/api/v1/music/*`。
  4. `file/`：实现 `/api/v1/files/*`（上传配额校验、魔数 MIME 检测、SHA-256、本地落盘、Range 下载、逻辑删除），并实现 `FilePort`。
  5. `kb/`：实现 `/api/v1/kb/*`（知识库/目录无环移动/乐观锁修订保存/ngram 分片与全文检索引用定位/TXT&MD 导入导出），并实现 `KbPort`。

### 2. Worker-AI（模型供应商、对话与长期记忆）
- **独占目录**：`backend/src/main/java/com/xiaozhaios/{provider,chat,memory}/`（复用但不修改 `provider/spi/`）
- **必做任务**：
  1. `provider/`：实现 `/api/v1/providers/*`（使用 `AesGcmCryptoService` 加密存储密钥至 `sys_secret_vault`、返回掩码、调用 `AiModelClient.probe` 更新能力状态、记录 `ai_model_usage`）。
  2. `chat/`：实现 `/api/v1/chat/sessions/*`、`/api/v1/chat/messages/*`、`/api/v1/chat/streams/{messageId}`（SSE 流式推送并持久化到 `chat_stream_event`，支持 `Last-Event-ID` 增量重放与取消保留部分文本；QA 模式通过 `KbPort` 检索引用）。
  3. `memory/`：实现 `/api/v1/memories/*`（候选/确认/冲突裁决 `CONFLICT_PENDING`/外发开关/立即撤销与 `mem_usage_log` 记录）。

### 3. Worker-Agent（后台任务、Agent 执行与工具目录）
- **独占目录**：`backend/src/main/java/com/xiaozhaios/{task,agent,extension}/`
- **必做任务**：
  1. `task/`：实现普通待办 `/api/v1/tasks/todos/*`（不触发 AI）、后台任务 `/api/v1/tasks/runs/*`（DB 租约调度与 `lease_version` 乐观锁、暂停/恢复/取消/澄清/切模型/人工核对）、SSE 事件流 `/api/v1/tasks/runs/{taskRunId}/events`（基于 `task_event_log` 支持 `Last-Event-ID` 重放）。
  2. `agent/`：实现 `agent_run` / `agent_plan` / `agent_step` / `tool_invocation_attempt` 执行状态机，通过 `AuthzPort` 实时校验授权与高风险审批，通过 `KbPort` / `FilePort` 执行内置工具，记录在途回执。
  3. `extension/`：实现 `/api/v1/extensions/tools/*`（读取全局 `ext_tool_definition` 并叠加用户级 `ext_tool_user_state` 启停开关，严禁修改全局工具定义）。

### 4. Worker-Frontend（前端 14 页交互对接）
- **独占目录**：`frontend/src/views/*.vue` 及新增业务组件 `frontend/src/components/{kb,file,chat,task,music}/`
- **必做任务**：
  1. 复用 `src/api/http.ts`、`src/api/sse.ts`、`src/api/types.ts`、`src/stores/{auth,player}.ts`，逐页实现 14 个 P0 页面的真实接口联调与交互。
  2. 对话页与任务详情页统一通过 `subscribeSse()` 实现流式渲染与断线重连。
  3. 音乐页通过 `usePlayerStore()` 将音轨送入 `GlobalAudioPlayer`，验证切换路由时播放不中断。

---

## 六、本机验证命令备忘

- **后端编译与测试**（本机 Maven 位于 IntelliJ 内置目录）：
  ```powershell
  Set-Location "e:\java实训\工作区\backend"
  & "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd" test-compile test
  ```
- **前端类型检查与构建**：
  ```powershell
  Set-Location "e:\java实训\工作区\frontend"
  npm run build
  ```
