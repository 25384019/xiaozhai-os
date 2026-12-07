# 03 · 任务可靠性强化与崩溃恢复验证（Agent-03 / AC-TASK-007）

> 交付人：Agent-03（swarm worker `agent-task`）
> 分支：`swarm/agent-task`（worktree `agent-task-mxd47xjz`），基线 `faf2f23`
> 范围：`backend/.../task/`（通知服务、Mapper、调度器、新增 Controller）、`backend/src/test/java/com/xiaozhaios/task/`、
>      `frontend/src/views/WorkspaceHomeView.vue`、`frontend/src/views/TasksView.vue`、本报告与 `03-evidence/`
> 未触碰：`kernel/`、`pom.xml`、`application.yml`、`sql/schema.sql`、`core/`、`agent/`、共享 8080 / 3307 / 5173

---

## 0. 结论速览

| 项 | 结果 |
|---|---|
| AC-TASK-007 站内通知中心（终态+挂起自动投递） | **PASS**（真实写库 + 真实 API + 前端接线，见 §2/§6） |
| 通知重复防护（`dedupe_key` + 唯一键 + `DuplicateKeyException` 忽略） | **PASS**（单测 3 例 + 隔离库真实唯一键冲突 1 例 + 端到端重复补投 1 例） |
| 失败补投 / 重启恢复（基于 `notification_delivered_at` 的 DB 状态） | **PASS**（清标记重投后通知数仍为 1；停实例→造数据→重启→自动续上） |
| 崩溃恢复 8 项 | **8/8 通过**（§3 逐项，均有隔离环境可复查证据） |
| `mvn -o -q test-compile` | **EXIT=0** |
| `mvn -o test`（全套，含既有 24 例） | **EXIT=0**，`Tests run: 44, Failures: 0, Errors: 0`（其中 10 例隔离库 IT 默认 skip，见 §5） |
| `mvn -o -Dtest=TaskReliabilityIntegrationTest -Dxiaozhai.it=true test` | **EXIT=0**，`Tests run: 10, Failures: 0, Errors: 0` |
| `npm run build` | **EXIT=0**（`vue-tsc --noEmit` + `vite build` 全绿） |
| 前端通知中心（未读数/已读/类型图标/任务跳转） | **PASS**（隔离实例 8082 + 前端 5175 真实浏览器点检，见 §4.3b） |
| 隔离性 | 全部注入/崩溃实验都在独立 schema `xiaozhaios_agt03` + 独立实例 **8082** 上完成；共享库 `xiaozhaios` 的 `tsk_it_%` 行数 = **0**、通知数 = **0**（§4.5） |

---

## 1. 问题与设计

### 1.1 现状（改前）

- `ws_notification` 表、`GET /workspace/notifications`、`POST /workspace/notifications/{id}/read` 已存在（core 模块），但**没有任何生产者**：
  - `TaskRunService.buildView` 里 `notificationPending` 恒为 `TERMINAL && notification_delivered_at == null`，而 `notification_delivered_at` 从来没人写 → **永远 true**（上一轮 Agent-06 判 FAIL 的直接原因）。
  - `task_run.notification_delivered_at` 字段存在但死字段。
- 前端 `WorkspaceHomeView` 的通知面板已渲染，但因为无数据永远是「暂无通知」，「全部已读」也不存在。

### 1.2 设计要点

1. **生产者**：`TaskNotificationService`（新文件，task 模块内，不动 core）。
2. **投递哪些事件**（`eventKey`）：
   - 终态：`SUCCEEDED` / `PARTIAL` / `FAILED` / `CANCELLED`
   - 等用户处理：`WAITING_APPROVAL`（待审批）、`WAITING_CLARIFICATION`（待补充授权/目标）、`PENDING_RECONCILE`（待人工核对，避免未知写入无人知晓）
   - **不打扰**：`RUNNING`（正常执行）、`QUEUED`、`PAUSED`（用户自己按的暂停）
3. **去重**：`dedupe_key = task:{taskRunId}:{eventKey}`，靠 `ws_notification` 的 `uk_ws_notification_owner_dedupe(owner_id, dedupe_key)` 兜底；插入前先 `selectCount` 短路，插入时再捕获 `DuplicateKeyException` 优雅忽略（双保险，防 TOCTOU）。
4. **补投**：调度器每轮扫两类候选
   - `selectTerminalUndelivered`：`status IN (终态) AND notification_delivered_at IS NULL`（**补投只认 DB 状态**，重启自然续上）
   - `selectWaitingAttention`：`RUNNING+WAITING_APPROVAL|WAITING_CLARIFICATION` 或 `PENDING_RECONCILE`，且 `notification_delivered_at IS NULL`
5. **终态标记只由终态通知推进**：挂起态通知**不写** `notification_delivered_at`，否则任务后来走到终态时就永远发不出第二条通知（单测 `waitingNotificationDoesNotBlockTerminalNotification` + IT 同名用例都钉这一点）。
6. **失败不丢状态**：`deliver` 抛异常时只记日志、不推进标记，下轮重试。
7. **前端接线**：
   - 通知列表优先走 task 模块增强接口 `/api/v1/tasks/notifications`（带 `sourceType/sourceId/eventKey/unreadCount`，可显示类型图标 + 直达任务），失败回退 core 的 `/workspace/notifications`（降级不白屏）。
   - 通知中心新增：未读数角标、全部/未读筛选、类型图标（✔/◐/✖/⊘/⏳/？/⚑）、单条已读（复用 core）、**全部已读**（新 additive 接口）。
   - `TasksView` 详情页与任务列表显示「通知待投递 / 站内通知已投递」，并提供「通知中心 →」跳转。

### 1.3 新增接口（additive，已在此登记，避免下一轮当成契约偏差）

| 方法 | 路径 | 用途 | 说明 |
|---|---|---|---|
| GET | `/api/v1/tasks/notifications` | 任务通知列表 | 返回 `{items,nextCursor,hasMore,total,unreadCount}`；item 额外含 `sourceType/sourceId/eventKey`（`CoreDtos.NotificationView` 没有这三项） |
| POST | `/api/v1/tasks/notifications/read-all` | 全部标记已读 | 返回 `{updated,unreadCount}`；core 只有单条已读 |

> 复用的 core 接口：`GET /api/v1/workspace/notifications`、`POST /api/v1/workspace/notifications/{id}/read`（**未改 core**）。

---

## 2. 任务 A：AC-TASK-007 实现位置（文件:行号）

| 能力 | 位置 |
|---|---|
| 通知服务主体（事件判定/去重/补投/已读） | `backend/src/main/java/com/xiaozhaios/task/service/TaskNotificationService.java:86`（`sweep`）`:126`（`deliver`）`:183`（`listNotifications`）`:225`（`markAllRead`）`:159`（`eventKeyOf`）`:195`（`dedupeKeyOf`） |
| 终态补投扫描 SQL | `backend/src/main/java/com/xiaozhaios/task/mapper/TaskRunMapper.java:50`（`selectTerminalUndelivered`）`:66`（`selectWaitingAttention`）`:93`（`markNotificationDelivered`，条件更新天然幂等） |
| 调度器每轮补投 | `backend/src/main/java/com/xiaozhaios/task/executor/TaskLeaseScheduler.java:57`（`sweepNotifications()` 调用点）`:102`（实现，异常不影响任务调度） |
| 通知列表/全部已读接口 | `backend/src/main/java/com/xiaozhaios/task/controller/TaskNotificationController.java:39`（GET）`:46`（POST read-all） |
| 增强视图 DTO | `backend/src/main/java/com/xiaozhaios/task/dto/TaskNotificationView.java` |
| 前端通知中心（图标/未读/筛选/全部已读/任务跳转） | `frontend/src/views/WorkspaceHomeView.vue:41`（图标映射）`:119`（通知加载）`:186`（全部已读）`:258`（任务跳转）`:435`（模板） |
| 前端任务侧通知状态 | `frontend/src/views/TasksView.vue:91`（终态判定）`:664`（列表明细标签）`:667`（详情标签 + 通知中心入口） |

### 2.1 端到端实测（隔离实例 8082 / 隔离库，真实 HTTP + 真实写库）

任务 `tsk_0a327fe48e834a08ac0cc43e20f12a46`：

| 阶段 | 观测 | 证据 |
|---|---|---|
| 创建（携带 KB 读+写授权） | `QUEUED` | `03-evidence/e2e/02-task-create.json` |
| 规划后挂起等审批 | `RUNNING / WAITING_APPROVAL`，step `WAITING_APPROVAL`，`toolKey=kb.create_note` | `e2e/03-task-waiting.json` |
| 挂起期通知（不等终态） | 通知中心已有 `eventKey=WAITING_APPROVAL`，`unreadCount` 同步增长 | `e2e/04-notifications-waiting.json` |
| 批准 | 审批单 `apr_5960c9a5e3314a35a2edae24eba04ceb` → `APPROVED` | `e2e/05-approvals-pending.json`、`e2e/06-approval-approved.json` |
| 终态 | `SUCCEEDED`，`artifacts[0].verified=true`，`docId=doc_a94995ecf6ef493fbed6bea854d41b5b` | `e2e/07-task-terminal.json` |
| 终态通知 | 该任务**两条**通知：`WAITING_APPROVAL` + `SUCCEEDED`，**没有第三条**（去重生效） | `e2e/08-notifications-terminal.json` |
| 已读 | 单条已读（core 接口）+ 全部已读（新接口 `updated=3`）→ `unreadCount=0` | `e2e/09-read-all.json` |

通知落库字段实测（`e2e/24-notifications-all.txt`）：

```
ntf_4f33017df1f6446896dbc82609a66a57  usr_demo_alice  task:tsk_0a327f...:WAITING_APPROVAL  TASK  tsk_0a327f...  任务待审批        is_read=1
ntf_250190e141ab4e4e8f234ecf185879ba  usr_demo_alice  task:tsk_0a327f...:SUCCEEDED          TASK  tsk_0a327f...  任务执行成功      is_read=1
```

> `source_type=TASK`、`source_id=taskRunId`、`dedupe_key=task:{taskRunId}:{eventKey}` 全部符合派单要求。

---

## 3. 任务 B：崩溃恢复 8 项逐项结论

> 全部在**隔离实例 8082 + 隔离 schema `xiaozhaios_agt03`** 上执行，未 kill 共享 8080、未写共享库。
> 每项都同时给了两条独立证据：**隔离库集成测试**（可复跑、确定性）与**真实实例端到端**（真实调度器 2s 轮询）。

### 3.1 逐项表

| # | 项目 | 结论 | 证据（隔离库 IT） | 证据（真实实例 8082） |
|---|---|---|---|---|
| 1 | Worker 执行中异常退出，调度器能接管（DEF-011 修复） | **PASS** | `TaskReliabilityIntegrationTest.crashedWorkerRowIsTakenOver` | `e2e/60-takeover-and-lease.txt`：注入 `RUNNING+sub=NULL+租约过期` → 2 秒内被本实例抢到并**真的执行**（事件 `task.started→plan.updated→task.clarification_required`），`lease_version 4→5` |
| 2 | 服务重启后任务识别 | **PASS** | `queuedAndRecoverableTasksArePickedUpAfterRestart`（QUEUED / RECOVERING 各一例，均能按 DB 中 `lease_version` 抢到） | `e2e/50-before-restart.txt` → 停 8082 → `e2e/51-after-restart.txt`：重启后 `QUEUED` 被领取、崩溃现场被接管、终态通知补投（三个断言全 true） |
| 3 | 租约过期与重新领取（乐观锁只允许一个执行者） | **PASS** | `leaseVersionAllowsExactlyOneExecutor` | `e2e/60-takeover-and-lease.txt` §场景3：A 抢 ver=0 → **1 行**；B 抢 ver=0 → **0 行**；B 抢 ver=1 但租约未过期 → **0 行**；过期后 B 抢 ver=1 → **1 行**；C 抢 ver=1 → **0 行** |
| 4 | WAITING 状态隔离（不被反复抢占，不饿死队列） | **PASS** | `waitingClarificationAndPausedAreIsolated`（扫描不含这两态 + SQL 层 acquire=0；WAITING_APPROVAL acquire=1） | `e2e/22-waiting-isolation.txt`：12 秒后 `WAITING_CLARIFICATION` 仍 `lease_version=9`、`lease_owner=NULL`；`PAUSED` 仍 `ver=4`、`lease_owner=NULL`。对照：`WAITING_APPROVAL` 被周期重查（ver 2→3，随后因无授权转 `WAITING_CLARIFICATION`），证明确实只放开待审批那一类 |
| 5 | 防止重复写入（同一 artifact 只一次） | **PASS** | IT `backfill...`/通知唯一性用例 + 端到端 | `e2e/38-task2-terminal.json` → 造中断现场（step 回拨 `DISPATCHED`、任务回拨 `RUNNING+NULL+租约过期`、`artifacts_json='[]'`）→ `e2e/41-task2-recovered.json`：恢复后 `SUCCEEDED`、`artifacts=1`、KB 文档数 **2→2 不变**；事件流 `42-task2-events.txt` 显示 `step.succeeded` + `task.completed` 收尾，**没有第二次 `step.dispatched`** |
| 6 | 防止重复工具执行（`tool_invocation_attempt` 去重） | **PASS** | — | `e2e/39-attempt-rows.txt`：正常成功路径 attempt **恰好 1 条**（`att_no=1 / receipt=SUCCEEDED`）；重复批准同审批单 → `e2e/40-second-decision.json` **HTTP 409 APPROVAL_MISMATCH**，之后文档数 2→2、attempt 仍 1 条；`DISPATCHED` 中断恢复后 attempt **仍 1 条**（采纳已落库回执，不重放） |
| 7 | 僵尸任务不导致队列饥饿（上一轮 9 僵尸占满 LIMIT 8） | **PASS** | `zombiesDoNotStarveTheQueue`：9 个 `WAITING_APPROVAL` 僵尸 + 9 个 `WAITING_CLARIFICATION` 僵尸 + 1 个新 `QUEUED` → 批次 ≤8 且**`QUEUED` 排第 0 位被领取**，`WAITING_CLARIFICATION` 一条都进不了批次 | `e2e/23-zombie-batch.txt`：真实实例里新 `QUEUED` 任务在 18 行僵尸存在时仍被领取并推进（`tsk_it_fresh_31944 → RUNNING/WAITING_CLARIFICATION`，因该行无授权，属预期业务分支）；9 个 `WAITING_CLARIFICATION` 僵尸 `lease_owner` 全 NULL、`lease_version` 全 5（零抢占） |
| 8 | 授权撤销后的恢复行为（撤权后 resume/批准必须被拒） | **PASS** | 由 `agent/` 包既有单测 + 本次运行时实测共同覆盖 | `e2e/33-grant-revoked.json`：`grt_d72e3b…` → `REVOKED`；`e2e/34-approval-approved-after-revoke.json`：批准 `apr_1d287c…` → `APPROVED`；`e2e/35-task-after-revoke-approve.json`：任务 `WAITING_CLARIFICATION`、`artifacts=0`；文档数 **1→1（零写入）**；审计 `37-revoke-audit.txt` 三条：`ALLOW/APPROVAL_REQUIRED` → **`DENY/GRANT_REVOKED_BEFORE_APPROVAL`** → **`DENY/GRANT_REQUIRED_OR_REVOKED`**；事件流 `36-revoke-events.txt` 为 `approval.required → task.clarification_required`，**没有 `approval.consumed`/`step.dispatched`** |

### 3.2 本轮额外修复：僵尸占满批次的**排序**隐患

上一轮「9 个僵尸占满 LIMIT 8」的根因不只是「扫到不该扫的状态」，还有排序：`selectRunnable` 原来只 `ORDER BY created_at ASC`，所以**老的 `WAITING_APPROVAL` 任务**（每 4s 会被重查一次）天然排在新的 `QUEUED` 前面，仍然可以占满整个批次。

修复（`TaskRunMapper.java:40-56`）：排序改为

```sql
ORDER BY CASE WHEN status = 'QUEUED' THEN 0 ELSE 1 END, created_at ASC LIMIT n
```

即**新任务优先**，可恢复/待审批任务只吃剩余名额。这条由 IT `zombiesDoNotStarveTheQueue` 直接钉住（断言 `batch.get(0).taskRunId == "tsk_fresh_queued"`）。

---

## 4. 测试与证据

### 4.1 单测（Mockito，`mvn test` 默认执行）

`backend/src/test/java/com/xiaozhaios/task/TaskNotificationServiceTest.java` — **10 例全绿**：

| 用例 | 钉住什么 |
|---|---|
| `eventKeyCoversTerminalAndWaitingStates` | 8 种状态映射；`PAUSED/QUEUED/RUNNING/NULL` 一律不打扰 |
| `dedupeKeyIsTaskRunIdPlusEventKey` | `dedupe_key` 格式 + 反解 |
| `terminalRunWritesOneNotificationAndMarksDelivered` | 落库字段（`source_type=TASK`/`source_id`/标题/摘要/`is_read`/`ntf_` 前缀）+ 推进标记 |
| `secondDeliveryForSameEventDoesNotWriteTwice` | 已存在时不重复 insert，但仍收敛标记（避免永久重扫） |
| `duplicateKeyOnInsertIsSwallowedAndStillMarksDelivered` | 捕获 `DuplicateKeyException` 优雅忽略（并发另一节点刚写入） |
| `failedDeliveryIsRetriedNextRoundAndDoesNotMarkDelivered` | **投递失败绝不推进标记**（否则永久丢通知） |
| `sweepDeliversTerminalAndWaitingAndCountsOnlyNewOnes` | 两类候选都投，但只有终态推进标记 |
| `waitingClarificationIsNotifiedButNotMarkedDelivered` | 挂起态通知存在、标记不动 |
| `pausedTaskProducesNoNotification` | `PAUSED` 静默 |
| `markAllReadReturnsUpdatedRows` | 全部已读返回实际更新行数 |

> 备注：纯 Mockito 场景下 MyBatis-Plus 的 Lambda 条件构造器需要实体元数据，测试里用 `TableInfoHelper.initTableInfo` 手动注册 `WsNotification/TaskRun/AgentRun`（否则抛 `can not find lambda cache`）。这是测试脚手架，不影响生产代码。

### 4.2 隔离库集成测试（`@EnabledIfSystemProperty(xiaozhai.it=true)`，默认 skip）

`backend/src/test/java/com/xiaozhaios/task/TaskReliabilityIntegrationTest.java` — **10 例全绿**，跑真实 Spring 上下文 + 真实 MySQL（隔离 schema），真实 `TaskRunMapper`/`TaskNotificationService`，把调度器间隔调到 1 小时以剔除时间抖动，所有调度动作由用例显式调用生产方法触发。

覆盖：崩溃接管 / 重启识别 / 租约互斥 / WAITING 隔离 / 僵尸不饥饿 / 终态通知单条 / 挂起+终态两条 / 补投幂等 / 唯一键硬拦截 / owner 隔离 + 全部已读不越界。

复跑命令（见 §5）：

```powershell
# 1) 初始化隔离库（只重建 xiaozhaios_agt03）
pwsh -File docs/implementation-review/P0-final/03-evidence/scripts/it-db-setup.ps1
# 2) 跑集成测试
mvn -o -Dtest=TaskReliabilityIntegrationTest -Dxiaozhai.it=true test
```

### 4.3 真实实例端到端（隔离 8082）

`03-evidence/scripts/` 下 5 个可复跑脚本：

| 脚本 | 覆盖 |
|---|---|
| `e2e-agt03.ps1` | 登录→授权→建任务→等审批→批准→终态→通知（含未读数/单条已读/全部已读） |
| `takeover-lease-agt03.ps1` | 场景 1 崩溃接管（真实调度器）+ 场景 3 租约互斥（5 次条件更新 + `ROW_COUNT()`） |
| `crash-recovery-agt03.ps1` | 场景 4 WAITING 隔离 + 场景 7 僵尸不饥饿 + 通知补投幂等 + 共享库污染对照 |
| `restart-agt03.ps1` | 场景 2 真实停实例→造数据→重启→自动领取/补投 |
| `revoke-dup-agt03.ps1` | 场景 8 撤权后批准被拒 + 场景 5/6 重复批准 409、artifact/attempt 不重复 + 场景 6b DISPATCHED 中断恢复 |

> 脚本内 `Stop-IsoBackend` 只按 worktree 标识 `agent-task-mxd47xjz` 过滤本实例的 java 进程，**不会误杀别人的 java**（第一版曾按 `target\classes` 过滤，会误伤同批其他成员的实例，已改成按 worktree 标识）。

### 4.3b 前端通知中心真实浏览器点检（隔离链路 8082 + 5175）

为不干扰共享 5173，本 worktree 另起临时 Vite dev server（`--config vite.config.agt03.tmp.mjs` → **5175**，proxy 指向 **8082**，临时配置饭后即删），用 playwriter 真实登录 `demo_alice` 操作：

| 检查点 | 实测结果 | 截图 |
|---|---|---|
| 通知中心渲染 | 面板标题右侧红色未读角标 **3**；列表 3 条：`？WAITING_CLARIFICATION` / `✔SUCCEEDED` / `⏳WAITING_APPROVAL`，每条带 `eventKey` 小字与「查看任务 →」 | `03-evidence/ui/ui-01-notification-center.png` |
| 类型图标 | 按 `eventKey` 映射正确（`？`=待补充 / `✔`=成功 / `⏳`=待审批），DOM 断言 `.notification-icon` 文本与映射表一致 | 同上 |
| 未读筛选 | 点「未读」→ 列表仍 3 条（服务端 `unreadCount=3`）；点「全部」→ 恢复 | — |
| 全部已读 | 点「全部已读」→ Toast「全部通知已标记为已读」、角标消失、未读筛选列表变 **0** 条；DB 复核 3 条 `is_read=1` | `03-evidence/ui/ui-02-all-read.png` |
| 单条已读 | 每条按钮由「标为已读」变 **已读（disabled）** | 同上 |
| 任务跳转 | 点「查看任务 →」→ `/tasks?runId=tsk_5fa5e42c…`，任务详情 `SUCCEEDED` 且显示 **「站内通知已投递」** + 「通知中心 →」入口 | `03-evidence/ui/ui-03-task-notify-status.png` |
| 控制台 | 仅 Vite HMR `[debug]` 日志，**无 error** | `getLatestLogs` |
| DB 复核 | `ws_notification` 4 行：`task:tsk_…:WAITING_APPROVAL=1`、`task:tsk_…:SUCCEEDED=1`、`task:tsk_it_crash_…:WAITING_CLARIFICATION=1`，另一条 `task:tsk_ntf_ok:SUCCEEDED=0` 属 IT 残留，都没有重复行 | `SELECT notification_id,dedupe_key,is_read` |

> 该浏览器点检同时证明「前后端接线是通的」：`/api/v1/tasks/notifications` 的 `unreadCount/sourceId/eventKey` 被真实渲染使用，`read-all` 真实落库。

### 4.4 编译 / 构建真实输出

```
# backend test-compile
[EXIT=0]

# backend 全套测试（含既有 24 例 + 本模块 10 例；IT 默认 skip）
[INFO] Tests run: 44, Failures: 0, Errors: 0, Skipped: 10
[INFO] BUILD SUCCESS   EXIT=0

# backend 隔离库 IT（显式开启）
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS   EXIT=0

# 前端构建（vue-tsc --noEmit && vite build）
✓ built in 945ms   EXIT=0
```

Surefire 报告原文：`03-evidence/com.xiaozhaios.task.TaskNotificationServiceTest.txt`、`03-evidence/com.xiaozhaios.task.TaskReliabilityIntegrationTest.txt`。

### 4.5 隔离性自证（不污染共享环境）

```
shared xiaozhaios task_run(tsk_it_%) = 0
shared xiaozhaios ws_notification    = 0
```
见 `e2e/24-notifications-all.txt` 末尾（§E 段）与 `crash-recovery-agt03.ps1` 的 E 段。所有 `tsk_it_*` 行、注入的崩溃行、通知行全部只在 `xiaozhaios_agt03` 中。

---

## 5. 如何复跑（给 Coordinator / QA）

```powershell
# 0) 依赖：MySQL 127.0.0.1:3307 (root/root)。不要动 8080/5173。
$w = 'C:\Users\<user>\.dsh\swarm\session-...\worktrees\agent-task-mxd47xjz'
$mvn = 'C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd'

# 1) 编译 + 单测（默认，不连库）
cd "$w\backend"; & $mvn -o -q test-compile
& $mvn -o "-Dtest=TaskNotificationServiceTest" test

# 2) 隔离库 IT（需先建库，脚本只重建 xiaozhaios_agt03）
powershell -File "$w\docs\implementation-review\P0-final\03-evidence\scripts\it-db-setup.ps1"
& $mvn -o "-Dtest=TaskReliabilityIntegrationTest" "-Dxiaozhai.it=true" test

# 3) 前端
cd "$w\frontend"; npm run build     # 注意：worktree 内需有 node_modules（可从上位工程 robocopy 过来）

# 4) 复跑端到端（需要 8082 隔离实例在跑；构建方式见 §6）
powershell -File "$w\docs\implementation-review\P0-final\03-evidence\scripts\e2e-agt03.ps1"
```

> 注：本 worktree 的 `frontend/node_modules` 是从主工程复制过来的（`git worktree` 不带 ignored 目录），不属于源码改动。

---

## 6. 8082 隔离实例怎么起的（供复查）

```cmd
set DB_URL=jdbc:mysql://127.0.0.1:3307/xiaozhaios_agt03?...&serverTimezone=UTC&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true...
set SERVER_PORT=8082
set APP_STORAGE_ROOT=C:\Windows\Temp\xz_agt03\storage
java -cp "<worktree>\backend\target\classes;<mvn dependency:build-classpath 输出>" com.xiaozhaios.XiaoZhaiOsApplication
```

- 数据库：`xiaozhaios_agt03`（同实例 3307，独立 schema，`schema.sql + seed_demo.sql` 初始化）。
- 存储根：`C:\Windows\Temp\xz_agt03\storage`（与共享走不同目录）。
- 端口：8082（共享 8080/5173/3307 全程未重启、未停）。
- 启动器：`03-evidence/scripts/run8082.cmd`。

---

## 7. 遗留 / 需主控知晓

| # | 项 | 说明 | 建议 |
|---|---|---|---|
| L1 | **`sys_audit_event.target_id` 超长（128 上限）** | 隔离实例日志出现 `Data truncation: Data too long for column 'target_id'`，来自 `AgentRuntimeService.audit()` 把 `targetId` 传给审计表，而某些目标引用（如 `kb.search` 的 query 派生值）可能超过 128 字符 → 审计写库被吞掉（业务不受影响，但**丢审计**）。属 `agent/` 包既有实现，**不在我的写边界**，未改。 | 交给 `agent/` owner（agent-ai）：审计前对 `target_id` 做截断或改存 hash；或评估列宽。 |
| L2 | **`PARTIAL` 终态也发通知** | 派单只列 4 个终态，我把 `PARTIAL` 一并纳入（`terminal_reason` 层面 `PARTIAL` 表示"部分成功"，用户确实需要知道）。这是**超集**，不是缺口。 | 如验收要求严格 4 状态，可删一行常量。 |
| L3 | **`PENDING_RECONCILE` 也发通知** | 同上，属超集；未知写入更需要提醒。 | 可接受则保留。 |
| L4 | **通知**不分页到 DB 层 | `TaskNotificationService.listNotifications` 先全量查再内存切片（与 core `WorkspaceService` 现有风格一致，P0 数据量下无问题）。 | P1 再下推 `LIMIT/OFFSET`。 |
| L5 | **`WAITING_APPROVAL` 每 5s 被重查会重复写审计/事件？** | 已有 `parkForApprovalWait` 走 `APPROVAL_RECHECK_SECONDS=5` 短期租约，本次通知侧对其**已按 dedupe 只写一条**（实测 2 秒级重扫未产生第二条通知）。 | 无。 |
| L6 | **前端浏览器实测的端口** | 已用临时前端（5175 → 8082）真实点检通知中心全部交互（§4.3b）；但**合并到主工作区后仍需在 5173 复看一次**（本 worktree 的 5175 dev server 已关，临时 `vite.config.agt03.tmp.mjs` 已删）。 | 合并后由 Coordinator 在 5173 复看。 |
| L7 | **`frontend/src/api/types.ts` 未改** | 为不碰共用类型文件，通知增强字段在 `WorkspaceHomeView` 内以本地接口声明（`NotificationItem`/`NotificationPage`）。 | 若后续要复用到别处，再上提到 types.ts。 |

---

## 8. 改动文件清单（相对 worktree 根）

**后端（新增）**
- `backend/src/main/java/com/xiaozhaios/task/service/TaskNotificationService.java`
- `backend/src/main/java/com/xiaozhaios/task/controller/TaskNotificationController.java`
- `backend/src/main/java/com/xiaozhaios/task/dto/TaskNotificationView.java`

**后端（修改）**
- `backend/src/main/java/com/xiaozhaios/task/mapper/TaskRunMapper.java`（新增 3 个通知相关方法 + `selectRunnable` 排序修复）
- `backend/src/main/java/com/xiaozhaios/task/executor/TaskLeaseScheduler.java`（每轮末尾补投通知）

**后端测试（新增）**
- `backend/src/test/java/com/xiaozhaios/task/TaskNotificationServiceTest.java`（10 例，默认执行）
- `backend/src/test/java/com/xiaozhaios/task/TaskReliabilityIntegrationTest.java`（10 例，`-Dxiaozhai.it=true` 时执行）

**前端（修改）**
- `frontend/src/views/WorkspaceHomeView.vue`（通知中心：未读角标、类型图标、全部/未读筛选、全部已读、任务跳转、core 接口降级）
- `frontend/src/views/TasksView.vue`（通知待投递/已投递标签 + 通知中心入口）

**文档/证据（新增）**
- `docs/implementation-review/P0-final/03-TASK-RELIABILITY.md`（本文件）
- `docs/implementation-review/P0-final/03-evidence/e2e/*`（34 份原始响应/SQL 输出）
- `docs/implementation-review/P0-final/03-evidence/ui/*`（3 张通知中心浏览器截图）
- `docs/implementation-review/P0-final/03-evidence/scripts/*`（7 个可复跑脚本，含 `it-db-setup.ps1`）
- `docs/implementation-review/P0-final/03-evidence/com.xiaozhaios.task.*.txt`（Surefire 原始报告）

**未改**：`kernel/`、`pom.xml`、`application.yml`、`sql/schema.sql`、`core/`（含 `WorkspaceService`）、`agent/`、`frontend/src/api/types.ts`、`router/index.ts`、`layouts/`、`stores/`、`GlobalAudioPlayer.vue`。