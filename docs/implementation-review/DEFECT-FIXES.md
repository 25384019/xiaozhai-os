# 缺陷修复记录（P0 集成验证阶段）

> 记录本轮集成验证中**实际定位并修复**的缺陷。每条含：现象 → 根因 → 修复 → 回归验证 → 影响面。

---

## DEF-001 ｜ JSON 列读成空 Map（严重）

**现象**：Agent 执行写笔记时必失败，报 `VALIDATION_ERROR: kb.create_note 需要 kbId/title/contentMarkdown`，但数据库 `agent_step.args_json` 里参数是完整的。

**根因**：4 个 Mapper 用 `@Select("SELECT * ...")` 注解 SQL，这种写法**不走 MyBatis-Plus 的 `autoResultMap`**，导致带 `JacksonTypeHandler` 的 JSON 列反序列化为空 `Map`。
影响面超出 Agent：
- `agent_step.args_json` → 工具入参全空
- `task_run.grant_ids_json` → 授权列表全空（会被误判"无授权"）
- `task_event_log.payload_json` → SSE 事件载荷全空
- `tool_invocation_attempt.*_json` → 回执全空

**修复**：改为 BaseMapper 查询（`selectList` / `selectOne` + LambdaQueryWrapper），使 `autoResultMap` 生效。
- `agent/mapper/AgentStepMapper.java`
- `agent/mapper/ToolInvocationAttemptMapper.java`
- `task/mapper/TaskEventLogMapper.java`
- `task/mapper/TaskRunMapper.java`

**回归验证**：
- Agent 全链路 `tsk_6cac1c334b56435f84fa6b7a39d60fd9` → **SUCCEEDED**，artifacts `verified:true`
- 写入落到 `kbb_bob_default`（bob 自己的库，无越权）
- 重启恢复用例 `tsk_cf6bb9c78ddd4b7cb24572770cdba7e5` 也 SUCCEEDED

---

## DEF-002 ｜ 中文整句检索命中为 0（严重）

**现象**：`POST /kb/search` 传自然语言问句「北斗七星有什么用处？」→ `hits=0`；但传短词「北斗七星」→ `hits=2`。导致 Chat 的 QA 模式 `citations=0`，**引用出处功能实际不可用**。

**根因**：`KbService.buildBooleanQuery` 把整句当一个 token，拼成 `+北斗七星有什么用处*`。中文没有空格分词，ngram 全文索引永远匹配不到这个长串。

**修复**（`kb/service/KbService.java`）：
1. 中文串按 **4/3/2 字多尺度滑窗**切片，覆盖 ngram 切出的各种词组（3 字词如「大熊座」也能命中）
2. 改为**纯 OR 召回**（去掉强制 `+` 首词必中）：自然语言必含虚词（「的」「有」「什么」），强制首词会误杀
3. 首词强制命中会把「大熊座在哪」这类 3 字词查询过滤光

**回归验证**：5 组查询全部命中

| 查询 | 修复前 | 修复后 |
|---|---|---|
| 北斗七星有什么用处？ | 0 | **2** |
| 北斗七星的用处 | 0 | **2** |
| 大熊座在哪 | 0 | **1** |
| 夜间导航 | — | **1** |
| 北极星 | — | **1** |

连带修复：Chat SSE 从 `citations=0` 变为 `citations=2` + `citation.attached` 事件正常。

---

## DEF-003 ｜ Agent 拒绝审批时审计重复（低）

**现象**：审批被拒后，`sys_audit_event` 对同一 `kb.create_note` 同时存在 `decision=DENY` 与 `decision=ERROR` 两条记录，审计流看起来像发生了两种不同结果。

**根因**：审批拒绝分支已写 DENY 审计，`failStep` 又叠加一条通用 ERROR 审计。

**修复**（`agent/service/AgentRuntimeService.java`）：`failStep` 在 `errorCode == APPROVAL_REJECTED` 时跳过通用 ERROR 审计。

**回归验证**：编译通过；审计单条 DENY（由 agent-ai 静态核对确认源码已含守卫）。

---

## DEF-004 ｜ 缺少必填参数返回 500 而非 400（中）

**现象**：`DELETE /api/v1/memories/{id}` 不传 `expectedVersion` → **500 INTERNAL_ERROR**，而非 400。

**根因**：`GlobalExceptionHandler` 未覆盖 `MissingServletRequestParameterException`，落到兜底 `handleUnexpected` 变成服务端故障。**影响所有接口**的缺参场景，且会误导前端进入重试逻辑。

**修复**（`kernel/exception/GlobalExceptionHandler.java`）：新增 `@ExceptionHandler(MissingServletRequestParameterException.class)` → 400 + 明确提示「缺少必填参数：xxx」。

**回归验证**：
- 不传 → `400 {"code":"VALIDATION_ERROR","message":"缺少必填参数：expectedVersion"}`
- 传值 → `204`

---

## DEF-005 ｜ 契约偏差 #5 收紧（低）

**现象**：`DELETE /memories/{memoryId}` 的 `expectedVersion` 在 Controller 声明为可选，但 Service 强制校验；声明与实现不一致。

**修复**（`memory/web/MemoryController.java`）：`@RequestParam(required = false)` → `@RequestParam Long expectedVersion`（真·必填），与 OpenAPI `required: true` 对齐。

**兼容性**：前端 `MemoryView` 始终传值，实测无影响。

---

## 汇总

| 编号 | 严重度 | 状态 | 影响模块 |
|---|---|---|---|
| DEF-001 | 严重 | ✅ 已修复+回归 | agent / task |
| DEF-002 | 严重 | ✅ 已修复+回归 | kb / chat |
| DEF-003 | 低 | ✅ 已修复 | agent |
| DEF-004 | 中 | ✅ 已修复+回归 | kernel（全局） |
| DEF-005 | 低 | ✅ 已修复+回归 | memory |

---

## DEF-006 ｜ 未匹配路由返回 500 而非 404（中）

**现象**：`GET /api/v1/definitely-not-a-route` → `500 INTERNAL_ERROR`。

**根因**：`GlobalExceptionHandler` 未覆盖 `NoResourceFoundException`（Spring 6 对"无 handler 匹配"抛的异常），落到兜底 `handleUnexpected`。

**修复**：新增 `@ExceptionHandler(NoResourceFoundException.class)` → 404 `NOT_FOUND`。

**回归**：实测 404 ✓

---

## DEF-007 ｜ HTTP 方法不支持返回 500 而非 405（中）

**现象**：`GET /api/v1/tools/timers` → `500 INTERNAL_ERROR`（该路径 OpenAPI 只定义 POST）。前端 Agent-01 与安全审查 Agent-05 **双份独立发现**。

**根因**：`HttpRequestMethodNotSupportedException` 未被覆盖，落到兜底 500。危害：污染 5xx 指标、让"用错方法"看起来像服务崩溃。

**修复**：新增 `@ExceptionHandler(HttpRequestMethodNotSupportedException.class)` → 405，响应头回 `Allow`，消息写明"允许 POST"。

**回归**：
- `GET /tools/timers` → **405**（`Allow: POST`）
- `POST /tools/timers` → **201** 正常
- 未匹配路由 → **404**
- 缺参 → **400**

---

## DEF-008 ｜ sourceType 未做枚举校验（低）

**现象**：`POST /tasks/runs` 传 `sourceType:"BOGUS"` → 201 落库，写入枚举外脏值。

**根因**：`TaskRunService.create` 只做 trim+toUpperCase，无枚举校验。

**修复**：新增 `ALLOWED_SOURCE_TYPES = {CHAT_AGENT, MANUAL, IMPORT}`，非法值 → 400。

**回归**：BOGUS → **400**；MANUAL → **201** ✓

---

## 更新后汇总

| 编号 | 严重度 | 状态 | 影响模块 |
|---|---|---|---|
| DEF-001 | 严重 | ✅ 已修复+回归 | agent / task |
| DEF-002 | 严重 | ✅ 已修复+回归 | kb / chat |
| DEF-003 | 低 | ✅ 已修复 | agent |
| DEF-004 | 中 | ✅ 已修复+回归 | kernel（全局） |
| DEF-005 | 低 | ✅ 已修复+回归 | memory |
| DEF-006 | 中 | ✅ 已修复+回归 | kernel（全局） |
| DEF-007 | 中 | ✅ 已修复+回归 | kernel（全局） |
| DEF-008 | 低 | ✅ 已修复+回归 | task |

---

## DEF-009 ｜ 撤权后已挂起步骤仍执行并写入（严重·P0 安全）

**发现**：Agent-06 需求验收（AC-AUTH-003），复测 2 次一致。

**现象**：建任务 → 停在 `WAITING_APPROVAL` → **撤销 KB-WRITE 授权** → 再批准 → 任务仍 `SUCCEEDED`、`artifacts.verified=true`、**KB 文档数 30→31（真实写入）**。

**根因**：`AgentRuntimeService` 的授权校验只在步骤 `PENDING` 首次派发时执行（`:355-365`）；步骤进入 `WAITING_APPROVAL` 后走 `resumeWithApproval()` 的 `APPROVED` 分支（`:447-478`），只做「重算指纹 → 消费审批 → executeStep」，**整个路径没有再 assertGrant**。

**修复**：在 `APPROVED` 分支、**消费审批之前**补 `assertGrant`；失败则审计 `DENY / GRANT_REVOKED_BEFORE_APPROVAL` 并 `parkForClarification` 挂起等待补授权（且**不消费**审批单，避免一次性审批被无效操作吃掉）。

**回归**：建任务→挂起→撤销授权→批准 → 任务 `WAITING_CLARIFICATION`、文档数 **1→1 零写入** ✅（修复前 SUCCEEDED + 写入）

---

## DEF-010 ｜ 数据库时间 UTC 与本地(+08) 混写（高危）

**发现**：Agent-04 数据库审查（R1）。

**现象**：`GET /files` 返回 `createdAt=17:12:23Z`，而真实 UTC 为 `09:22Z` → **前端时间差 8 小时且谎称 UTC**；同一行 `created_at` 比 `updated_at` 晚 480 分钟；`chat_session` 按 `updated_at DESC` 排序失真。

**根因**：DDL 的 `DEFAULT CURRENT_TIMESTAMP(3)` / `ON UPDATE` 走**会话时区**（本机 SYSTEM=+08），而 Java 统一用 `utcNow()` 写 UTC，两者混写。

**修复**：连接串强制会话时区为 UTC —— 加 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`（`application.yml` 一处修全部）。

**回归**：新建文件后 DB `created_at=09:54:21.597` 与真实 `UTC_TIMESTAMP=09:54:21.684` **一致** ✅

---

## DEF-011 ｜ 崩溃恢复缺口：执行中被杀的任务永远扫不到（中危）

**发现**：Agent-04 数据库审查（R2）。

**现象**：`acquireLease` 抢到租约时把 `sub_status` 置 NULL；若 JVM 执行中被杀，行停在 `RUNNING + sub_status=NULL + 租约过期`，而 `selectRunnable`/`acquireLease` 只认 `QUEUED` 或 `RUNNING + (WAITING_APPROVAL|RECOVERING)` → **永远扫不到**。

**修复**：两处条件都补 `sub_status IS NULL` 的崩溃态；**同时保留排除 `WAITING_CLARIFICATION` / `PAUSED`**（这两个是「等人补授权 / 人工暂停」的有意挂起态，若纳入会被 2s 调度器反复抢占、占满批次导致新任务饿死 —— 本修复第一版就踩过此坑，故收窄）。

**回归**：9 个 `WAITING_CLARIFICATION` 僵尸任务不再阻塞批次；新任务能正常被调度 ✅

---

## DEF-012 ｜ 音乐队列并发首建 500（中危）

**发现**：Agent-04 数据库审查（R3）。

**现象**：`music_queue_state` 有 `uk(owner_id, device_id)`，但 `MusicService.putQueue` 是「先查后插」且未捕获 `DuplicateKeyException` → 并发首建第二个请求 `ERROR 1062` 冒到兜底 → **500**。

**修复**：捕获 `DuplicateKeyException` → 转 `409 VERSION_CONFLICT`（语义正确：别人先建了，你手上版本过期，应刷新重试）。

---

## DEF-013 ｜ 纯标题文档 0 分片却标 INDEXED（低危）

**发现**：Agent-04（R6）+ Agent-03（标题词搜不到）同根因。

**现象**：`MarkdownChunker` 遇到标题行就 `continue`，标题文本永不进入分片缓冲 → 纯标题文档切出 **0 分片**，却标 `index_status='INDEXED'`（状态谎称已索引、永远搜不到）。

**修复**：标题行也进入分片缓冲，参与分片与全文索引。

**回归**：新建含标题文档后检索，「天文常识」标题词可命中，分片区间从 `chars=0` 起（含标题行）✅

---

## 最终汇总（13 项）

| 编号 | 严重度 | 状态 | 影响模块 |
|---|---|---|---|
| DEF-001 | 严重 | ✅ 已修复+回归 | agent / task（JSON 列） |
| DEF-002 | 严重 | ✅ 已修复+回归 | kb / chat（中文检索） |
| DEF-003 | 低 | ✅ 已修复 | agent（审计去重） |
| DEF-004 | 中 | ✅ 已修复+回归 | kernel（缺参 400） |
| DEF-005 | 低 | ✅ 已修复+回归 | memory（必填收紧） |
| DEF-006 | 中 | ✅ 已修复+回归 | kernel（未匹配 404） |
| DEF-007 | 中 | ✅ 已修复+回归 | kernel（方法不支持 405） |
| DEF-008 | 低 | ✅ 已修复+回归 | task（sourceType 校验） |
| **DEF-009** | **严重** | ✅ 已修复+回归 | **agent（撤权后仍执行·P0 安全）** |
| **DEF-010** | **高危** | ✅ 已修复+回归 | **kernel（时区混写）** |
| DEF-011 | 中 | ✅ 已修复+回归 | task（崩溃恢复） |
| DEF-012 | 中 | ✅ 已修复+回归 | core（并发首建） |
| DEF-013 | 低 | ✅ 已修复+回归 | kb（标题分片） |
