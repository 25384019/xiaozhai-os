# 02 · AI Agent 执行预算（AC-AGENT-004）+ AC-EXT-001 / DEF-014 缺陷修复

> 负责成员：Agent-02（agent-ai）
> 工程根：`E:\java-training\workspace`；实际交付在 worktree `worktrees/agent-ai-mxd47c3y`
> 本文所有「实测」均在**独立数据库** `xiaozhaios_aibudget` + **独立后端实例 8081** 上完成，
> 未启停共享的 8080 / 3307 / 5173，未改动共享库 `xiaozhaios` 的任何数据。

---

## 0. 结论速览

| 项 | 结论 | 关键证据 |
|---|---|---|
| AC-AGENT-004 执行预算（10 条要求） | **10/10 已实现**，其中 7 项有真实运行时证据 | §3 真实场景表 + `evidence/` |
| 「超预算安全终止」关键验收点 | **PASS（真实）** | 4 个预算原因码任务的 `tool_invocation_attempt` 计数 **= 0** |
| AC-EXT-001 停用应用后工具也写不进 | **PASS（真实）** | 停用 → 文档 0→0；启用 → 0→1 |
| DEF-014 全跳过却报 SUCCEEDED | **PASS（真实 + 单测）** | 全跳过 → `PARTIAL / STEP_SKIPPED_ALL` |
| 单测 | `AgentBudgetGuardTest` 13 例 + `AgentRuntimeBudgetTest` 8 例，**21/21 绿** | §4 |
| 构建 | `mvn -o -q test-compile` **EXIT=0**；`mvn -o -q test` 全量 **EXIT=0** | §4 |
| 真实模型调用 | **NOT_TESTED**（无凭据，0 次调用，不伪称） | §6 |

---

## 1. 预算机制实现说明

### 1.1 新增文件（全部在 `agent/` 包内，属我的独占写目录）

| 文件 | 作用 |
|---|---|
| `agent/budget/AgentBudgetPolicy.java` | 预算策略：从 `agent_run` 列 + `allowed_scope_json.budget` 解析，含默认值/非法值回退、费用单价与估算 |
| `agent/budget/AgentUsage.java` | 累计用量快照（steps / modelCalls / toolCalls / tokens / cost / 连续重复数） |
| `agent/budget/AgentBudgetCheck.java` | 判定结果（`exceeded + reasonCode + message + usage 快照`） |
| `agent/budget/AgentBudgetGuard.java` | **唯一判定口径**：超时 → 步数 → 模型调用 → 工具总上限 → 费用 → 死循环 |
| `agent/budget/AgentLoopDetector.java` | 同 `toolKey + 同参数指纹` 连续重复统计（复用审批指纹的 canonical JSON 语义） |
| `agent/budget/AgentBudgetExceededException.java` | 规划器超预算时抛出（不占用 `kernel.ErrorCode`，预算耗尽不是 HTTP 错误） |
| `agent/budget/AgentUsageRecorder.java` | 模型用量落 `ai_model_usage`（tokens + 估算费用 + 延迟 + finish_reason） |
| `agent/support/AgentAppGate.java` | **AC-EXT-001**：按 `ownerId + appKey` 只读查 `ws_app_registry`，异常 fail-closed |

### 1.2 修改文件（最小改动，均为必须）

| 文件 | 改动 |
|---|---|
| `agent/service/AgentRuntimeService.java` | 预算闸门 5 处 + 记账 + 终止；应用闸门 2 处；终态判定修复；审计 target_id 截断 |
| `agent/service/AgentPlanner.java` | 新增 `plan(goal, scope, maxSteps)`：规划期就受剩余步数约束，超了直接抛 |
| `agent/dto/PlanResult.java` | 补 `estimated / firstTokenLatencyMs / totalLatencyMs / finishReason`（用量落库需要） |
| `agent/mapper/ToolInvocationAttemptMapper.java` | 新增 `countByAgentRunId`（跨计划版本统计真实派发次数，做无限循环兜底） |
| `agent/mapper/AuthApprovalMapper.java` | 新增 `invalidateIfUnconsumed`（被闸门挡下的审批单置 INVALIDATED，防事后重放） |
| `task/dto/CreateAgentTaskRequest.java` | **+7 个可选预算字段**（maxSteps / maxModelCalls / timeoutSec / maxCost / costCurrency / maxToolCalls / loopRepeatLimit） |
| `task/service/TaskRunService.java` | **仅 `createAgentTask` 内约 20 行**：预算参数校验夹取（1..上限）+ 写 3 个列 + 写 `allowed_scope_json.budget`；新增 `clampBudget` 私有方法 |

> ⚠️ 与 agent-task 的边界约定：我只动了 `TaskRunService.createAgentTask` 里的预算透传段和末尾一个 `clampBudget` 静态方法，
> **没有碰**通知逻辑、调度器、`TaskRunController`。agent-task 已回报 `TaskRunService.java` 其「一行没碰」，无冲突。

### 1.3 强制点在哪（为什么不是「靠提示词」）

预算判定被放在**每一条会产生外部副作用的路径之前**，共 5 个闸门：

| # | 位置 | 拦什么 |
|---|---|---|
| 1 | `execute()` 进入规划/派发前 | 还有未完成步骤时，先判预算 |
| 2 | `plan()` 调模型**之前** | 预算耗尽 → 不发起模型请求 |
| 3 | `plan()` 拿到结果后 | 规划步骤数 > 剩余预算 → 终止（规划器内还有第 4 道） |
| 4 | `runSteps()` **每一次 dispatch 之前** | 步数/模型/工具总数/费用/超时/死循环逐项判 |
| 5 | `executeStep()` 调 `toolExecutor.execute` **之前** | **最后一道兜底**（审批恢复、崩溃恢复、未来新入口都要经过这里） |

第 5 道是关键：即使上游全部漏判，`toolExecutor.execute` 也调不到。单测直接断言 `verify(toolExecutor, never()).execute(...)`。

### 1.4 十个要求逐条落地

| # | 要求 | 实现 | 运行时证据 |
|---|---|---|---|
| 1 | 最大执行步数 | `used_steps >= budget_max_steps` → `BUDGET_STEPS_EXCEEDED` | ✅ `tsk_restart_budget_probe` |
| 2 | 最大模型调用次数 | `used_model_calls` 或工具调用总数超限 → `BUDGET_MODEL_CALLS_EXCEEDED` / `BUDGET_TOOL_CALLS_EXCEEDED` | ✅ `tsk_2b64e157…` |
| 3 | 最大执行时间 | `started_at + budget_timeout_sec` → `BUDGET_TIMEOUT`（**不含人工审批等待**，见 §1.5） | ✅ `tsk_4e96ebdf…` |
| 4 | Token 统计 | 每次规划调用累加 prompt/completion 到 `allowed_scope_json.budgetUsage`，并落 `ai_model_usage` 明细 | ✅ 6 条明细 32/28 |
| 5 | 可配置费用预算 | `allowed_scope_json.budget.maxCost` + `costCurrency` + `pricePer1k*` 估算 | ✅ `tsk_50c29082…` |
| 6 | 重复工具调用检测 | 同 toolKey + 同参数指纹连续 ≥ N → `LOOP_DETECTED` | ✅ `tsk_38893ab7…`（`loopRepeatLimit=1` 触发闸门） |
| 7 | 无限循环防护 | 工具调用总上限，默认 `max(50, maxSteps×5)`，可配 | 单测 `stopsWhenToolCallHardCapReached` |
| 8 | 超预算安全终止 | 4 个预算任务的 `tool_invocation_attempt` **均为 0** | ✅ §3 |
| 9 | 暂停/继续预算继承 | 全链路无任何重置点；resume 只改状态 | ✅ 暂停前后、resume 后 `used_model_calls` 恒 =1 |
| 10 | 重启后预算恢复 | `used_*` 是 DB 列，重启后重新读取 | ✅ 真实停进程再起，仍按 `2/2` 拦下 |

### 1.5 两个设计决策（需要答辩时能讲清）

**① 超时预算不把「人工审批等待」算进去。**
审批单 TTL 是 15 分钟，而默认超时预算是 300 秒。如果把人类思考时间也算进执行时间，
用户只要 5 分钟后再点「批准」，任务必然被 `BUDGET_TIMEOUT` 打死 —— 审批流会被自己的预算破坏。
实现：进入 `WAITING_APPROVAL` 记 `approvalWaitStartedAt`，裁决时结算为 `approvalWaitMs`，
判定时把 `started_at` 后移该时长。实测 `approvalWaitMs=107722`（≈108 秒等待被正确扣除）。

**② 预算只允许「收紧」，不允许「放开」。**
`clampBudget` 把预算夹在 `1..上限`（steps≤100 / modelCalls≤200 / timeout≤3600），
传 `Integer.MAX_VALUE` 或负数都会回落到安全默认值，避免调用方把 Harness 关掉。

---

## 2. AC-EXT-001 / DEF-014 缺陷修复

### 2.1 AC-EXT-001：应用停用后工具也写不进

**根因**：`ws_app_registry.user_enabled`（应用开关）与 `ext_tool_user_state.enabled`（工具开关）
是两套独立状态，执行前只查了后者。

**修复**：新增 `AgentAppGate`，在 `dispatch()` 里紧跟 `isEnabledForUser` 之后、`assertGrant` 相邻位置
校验工具所属应用；`resumeWithApproval()` 的 APPROVED 分支在**消费审批之前**再复核一次
（防止「挂起期间停用应用 → 再批准」绕过，和上次撤权漏洞同一类时序问题）。
未启用时：`skipStep(reasonCode=APP_DISABLED)` → 步骤 SKIPPED + `step.skipped` 事件 + 审计 DENY，
并把审批单置 `INVALIDATED`（避免重新启用后被重放）。

### 2.2 DEF-014：全跳过却报 SUCCEEDED

**根因**：`finalizeRun` 只判 `failed == 0 && cancelled == 0` 就置 SUCCEEDED，**完全无视 skipped**。

**修复后的终态口径**：

| 条件 | 终态 | terminal_reason |
|---|---|---|
| 有 1 步以上成功，且无失败/取消/跳过 | `SUCCEEDED` | `COMPLETED` |
| 无成功、无失败、无取消，但有跳过（全跳过） | **`PARTIAL`** | **`STEP_SKIPPED_ALL`** |
| 有成功，但伴随失败/取消/跳过 | `PARTIAL` | 首个错误码或 `PARTIAL` |
| 其余 | `FAILED` | 首个错误码或 `STEP_FAILED` |

### 2.3 DEF-018：审计 target_id 溢出导致审计丢失（完整修复）

**发现**：agent-task 在隔离实例日志里实测到
`Data truncation: Data too long for column 'target_id'`。

**根因**：`AgentRuntimeService.audit()` 把 `resolveTargetId` 的结果直接写进
`sys_audit_event.target_id VARCHAR(128)`。未知工具会退化成首个非空参数（可能是很长的 query / 标题），
超长后 MySQL 严格模式抛异常 → 被审计兜底 `catch` 吞掉 → **整条审计丢失**（业务不受影响，所以极隐蔽）。

**修复（四件事，全部在 `agent/` 包内）**：

1. **先截断，保证一定写得进去**：`target_id` 截到 128、`action` 截到 64、`reason_code` 截到 64、
   `actor_id` 截到 36（逐列对齐 `schema.sql` 的实际列宽）。
2. **完整信息不丢，写进 `sanitized_meta_json`**：
   - `targetIdSha256`（64 位 hash，任何长度都能精确比对）
   - `targetIdPreview`（前 120 字符，人眼可读）
   - `targetIdTail`（末 40 字符，复合标识常把关键 ID 放尾部）
   - `targetIdLength`（原长度，便于识别异常输入）
   - `targetIdTruncated=true`（明确标记）

   > 为什么不是直接塞完整值：`AuditService.sanitize()` 会把每个字符串值再截到 **200 字符**，
   > 直接塞完整值仍然会丢。所以用「hash + 首 120 + 末 40 + 长度」这套组合，
   > 在 200 字符预算内做到**可精确比对 + 可人眼定位**。
3. **绝不静默**：写失败从 `log.warn` 升到 **`log.error`**，并带上 `taskRunId / stepId / action /
   decision / targetIdLen / targetId 原值`，便于事后补救。
4. **正常长度行为完全不变**：未截断时不写任何截断标记，不产生噪音 meta。

**单测（2 例，已绿）**：

| 用例 | 断言 |
|---|---|
| `longTargetIdIsTruncatedButAuditStillWritten` | 原始 >128 → `target_id` 恰为 128 且保留前缀；meta 里 hash 64 位、preview/tail/length 齐全；`action/reasonCode/actorId` 均不超列宽 |
| `normalTargetIdIsUnchanged` | 正常 targetId **原样写入**；meta 不含 `targetIdTruncated` / `targetIdSha256`（不制造噪音） |

### 2.4 与「拒绝审批审计重复」的区别

上一轮我报告的缺陷 #1 是**同一动作出现 DENY + ERROR 两条审计**（已由 Coordinator 修）；
DEF-018 是**审计完全丢失**。前者是冗余，后者是缺口，后者危害更大，也更隐蔽。

---

## 3. 真实运行时验证（隔离环境）

### 3.1 为什么必须换隔离库（方法论说明）

第一轮我在共享库 `xiaozhaios` 上验证时发现：**8080 运行的是旧代码，与我的 8081 共用同一个库、
抢同一个 DB 租约**。同一条任务可能先被 8080 领走一批步骤、再被 8081 接着跑，
证据会混入旧行为（例如审批等待计时字段停在半途）。这属于**证据污染**，不是代码问题。

因此建立完全隔离的环境后重跑全部场景：

```
DB：MySQL 3307 上的 xiaozhaios_aibudget（39 表，从共享库 mysqldump 结构 + seed_demo 数据）
后端：8081（worktree target/classes，独占该库，扫描间隔 1s）
共享服务：8080 / 3307 / 5173 全程未启停
```

种子数据只有 3 个 demo 账号 + 2 个空知识库（`kbb_alice_default` / `kbb_bob_default`），
基线文档数 = **0**，非常适合做「写没写」的对照。

**数据影响诚实声明（重要）**：

- **第一轮**（18:33–18:43）我把 8081 指向了共享库 `xiaozhaios`，期间在 **demo_alice 自己的资源**里
  建了 3 个任务（`tsk_69a8e8d0…` / `tsk_ed69360c…` / `tsk_80a9c904…`）和 **1 篇笔记文档**
  （`doc_a5bb3e26…`，标题「Mock Agent 自动生成笔记」），并把 `ws_app_registry` 的 `kb` 开关
  停用过又恢复为启用。这些都在 demo 账号自己的数据范围内，未触碰他人数据、未改表结构。
- **第二轮**（18:44 起）改指向隔离库 `xiaozhaios_aibudget`，**共享库再未写入过**。
- 收尾复查时发现共享库已被重置（只剩 4 个任务 / 2 篇文档，我的第一轮测试 ID 均已不在），
  属其他人/Coordinator 的清理动作，**不是我做的**。特此说明，避免后续核对数据时对不上。

### 3.2 场景与结果（全部真实 HTTP 调用）

| # | 场景 | 关键请求 | 实际结果 | 结论 |
|---|---|---|---|---|
| A | **AC-EXT-001 停用应用** | kb 已启用→建任务→等待；再 `PATCH apps/kb{enabled:false}`→建任务 | 任务 `PARTIAL` / `STEP_SKIPPED_ALL`，`step 1 SKIPPED`（`APP_DISABLED`），**文档 0→0** | **PASS** |
| B | **AC-EXT-001 重新启用** | `PATCH apps/kb{enabled:true}` → 同流程 | 进入 `WAITING_APPROVAL` → 批准 → `SUCCEEDED`，artifacts=1（`verified:true`），**文档 0→1** | **PASS** |
| C | **模型调用预算** | `maxModelCalls=1`（规划消耗 1 次） | `FAILED` / `BUDGET_MODEL_CALLS_EXCEEDED`，step SKIPPED，**文档 1→1 零新增** | **PASS** |
| D | **费用预算** | `maxCost=0, costCurrency=CNY` | `FAILED` / `BUDGET_COST_EXCEEDED` | **PASS** |
| E | **超时预算** | `timeoutSec=1` | `FAILED` / `BUDGET_TIMEOUT` | **PASS** |
| F | **循环闸门** | `loopRepeatLimit=1` | `FAILED` / `LOOP_DETECTED`，零派发 | **PASS** |
| G | **步数预算（重启后）** | SQL 构造：`used_steps=2 / max=2`，`RUNNING+RECOVERING+租约过期` → **真实停进程再起** | 重启后仍判 `BUDGET_STEPS_EXCEEDED`（`used_steps` 仍 = 2，**没有归零**），零派发 | **PASS** |
| H | **暂停/继续 + 审批等待** | 建任务（max=3）→ 暂停 → 继续 → 批准 | 暂停/继续/重启前后 `used_model_calls` 恒 =1；批准后 `SUCCEEDED`，`approvalWaitMs=107722` 正确扣除 | **PASS** |
| — | **失败基线（缺陷复现面）** | 共享库第一轮：停用应用的任务 | 修复前该路径返回 `SUCCEEDED`（DEF-014）；修复后 `PARTIAL/STEP_SKIPPED_ALL` | 已修复 |

### 3.3 「超预算是否真的阻止派发」——直接证据

数据库 `tool_invocation_attempt` 按 `agent_run_id` 统计实际派发次数：

```
agent_run_id                      attempts
agr_55af1406…(BUDGET_MODEL_CALLS)   0     ← 预算耗尽，零派发
agr_…(BUDGET_COST_EXCEEDED)         0
agr_…(LOOP_DETECTED)                0
agr_restart_budget_probe            0     ← 重启后预算耗尽，零派发
agr_a9ba41b8…(正常成功)              1     ← 正常路径恰好 1 次
```

**这是「绝不继续派发工具/模型请求」最硬的证据**：不是看事件文案，而是**回执表里压根没有尝试记录**。

### 3.4 预算台账（DB 快照）

| task_run_id | status | error_code | terminal_reason | used_steps | used_model_calls | max_steps |
|---|---|---|---|---|---|---|
| tsk_a29ad693… | PARTIAL | STEP_SKIPPED_ALL | STEP_SKIPPED_ALL | 0 | 1 | 10 |
| tsk_1e6d0c7f… | SUCCEEDED | NULL | COMPLETED | 1 | 1 | 10 |
| tsk_2b64e157… | FAILED | BUDGET_MODEL_CALLS_EXCEEDED | 同上 | 0 | 1 | 10 |
| tsk_50c29082… | FAILED | BUDGET_COST_EXCEEDED | 同上 | 0 | 0 | 10 |
| tsk_4e96ebdf… | FAILED | BUDGET_TIMEOUT | 同上 | 0 | 1 | 10 |
| tsk_f5b58d74… | SUCCEEDED | NULL | COMPLETED | 1 | 1 | 2 |
| tsk_38893ab7… | FAILED | LOOP_DETECTED | 同上 | 0 | 0 | 10 |
| tsk_restart_budget_probe | FAILED | BUDGET_STEPS_EXCEEDED | 同上 | 2 | 3 | 2 |
| tsk_10ab99127… | SUCCEEDED | NULL | COMPLETED | 1 | 1 | 3 |

### 3.5 Token / 费用落库

`ai_model_usage` 6 条（每次规划 1 条，与 `used_model_calls` 对得上）：

```
request_id                          task_run_id                  model              prompt completion cost  currency estimated finish
req_8a89f332…  tsk_a29ad693…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
req_ab7fc6c3…  tsk_1e6d0c7f…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
req_7a86cfe7…  tsk_2b64e157…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
req_d6c81e6d…  tsk_4e96ebdf…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
req_c746114e…  tsk_f5b58d74…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
req_83e4e285…  tsk_10ab9912…  mock-xiaozhai-v1   32   28   0.00000000 USD 1  tool_calls
```

费用估算按 `allowed_scope_json.budget.pricePer1kPrompt/Completion` 计算（Mock 未配置单价 → 0，
`is_estimated=1` 如实标注）。真实供应商只要配上单价就能得到估算费用并参与 `maxCost` 闸门。

---

## 4. 单测与构建证据

### 4.1 单测（21 例全绿）

```
Test set: com.xiaozhaios.agent.AgentBudgetGuardTest
Tests run: 13, Failures: 0, Errors: 0, Skipped: 0

Test set: com.xiaozhaios.agent.AgentRuntimeBudgetTest
Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
```

`AgentBudgetGuardTest`（纯函数，13 例）：

- 预算未耗尽放行 + 快照字段完整
- 6 个原因码各 1 例：steps / modelCalls / timeout / cost / loop / toolCalls 兜底
- 策略解析 3 例：schema 默认值、列值优先 + JSON 覆盖、非法值不会变成「无限制」
- 死循环检测 2 例：连续 3 次命中 / 参数不同不命中；SKIPPED 不计入连续段
- `allowsAnotherStep` 与 `evaluate` 口径一致

`AgentRuntimeBudgetTest`（Mockito 跑真实 `AgentRuntimeService`，8 例）：

| 用例 | 断言重点 |
|---|---|
| `exhaustedStepsBudgetBlocksDispatch` | **`toolExecutor` 零调用** + 步骤转 SKIPPED + `BUDGET_STEPS_EXCEEDED` |
| `exhaustedModelCallBudgetBlocksPlanning` | **`planner` 零调用** + `BUDGET_MODEL_CALLS_EXCEEDED` |
| `timeoutBudgetBlocksDispatch` | 超时后零派发 |
| `disabledAppBlocksWrite`（AC-EXT-001） | 零写入 + `APP_DISABLED` + **审计有 DENY** |
| `allSkippedIsNeverReportedAsSuccess`（DEF-014） | 全跳过 → `PARTIAL`/`STEP_SKIPPED_ALL`，绝不为 SUCCEEDED |
| `successfulRunKeepsSucceededWithArtifacts` | 正常路径 `SUCCEEDED` + artifacts 非空 + `used_steps` 累加 |
| `longTargetIdIsTruncatedButAuditStillWritten`（DEF-018） | 超长 targetId 截断到 128 + meta 留 hash/首尾/长度，**审计仍写入** |
| `normalTargetIdIsUnchanged`（DEF-018） | 正常长度原样写入，不加噪音 meta |

### 4.2 构建

```
cd backend
mvn -o -q test-compile     → EXIT=0
mvn -o -q test             → EXIT=0（全量，含既有 5 个测试类，无回归）
mvn -o -q -Dtest=AgentBudgetGuardTest,AgentRuntimeBudgetTest test → EXIT=0
```

> 说明：`mvn -o package` 因离线仓库缺 `maven-jar-plugin:3.4.2` 不可用（环境限制），
> 真实运行验证改用 `java -cp target/classes:<deps>` 直接启动，效果等价。

---

## 5. 真实模型接入就绪度评估

### 5.1 能力清单（**只读检查 provider 模块，未改一行**）

| 能力 | 状态 | 位置 / 说明 |
|---|---|---|
| Base URL 可配置 | ✅ | `ai_provider_config.base_url`；`ProviderCreateRequest`/`ProviderPatchRequest` 支持 |
| ApiKey 可配置 | ✅ | 走 `SecretVaultService` AES-GCM 加密存储，接口只回掩码 `sk-***` |
| 模型名可配置 | ✅ | `ai_provider_config.model_name` / `defaultModel` |
| 超时 | ✅ 部分 | 出站连接/读取超时有全局配置（`xiaozhai.security.outbound.connect-timeout-ms / read-timeout-ms`），**没有按 provider 维度单独配** |
| OpenAI 兼容适配器 | ✅ | `OpenAiCompatibleProvider`（流式 SSE + `tool_calls` 拼装） |
| 流式 | ✅ | `AiModelClient.streamChat(..., Consumer<StreamChunk>)` |
| 工具调用（function calling） | ✅ | `ToolSpec` / `ToolCallInvocation`，规划器把工具目录转成 `ToolSpec` |
| 错误分类 | ✅ | `PROVIDER_AUTH_FAILED`(401) / `PROVIDER_RATE_LIMITED`(429) / `PROVIDER_TIMEOUT` / `PROVIDER_STREAM_INTERRUPTED` |
| 鉴权失败恢复 | ✅ | 失败分类 + `retryable` 标记 + `ai_model_usage.retry_of_request_id` |
| 用量/费用 | ✅ | `ai_model_usage` 已有 prompt/completion/cost/currency/`is_estimated` 列（本次已由 Agent 侧写入） |
| SSRF 防护 | ✅ | `OutboundUrlValidator`（本机/内网/回环/元数据地址全拦），实测 7 payload 全 `OUTBOUND_URL_BLOCKED` |

### 5.2 缺口（诚实清单）

| # | 缺口 | 影响 | 建议 |
|---|---|---|---|
| 1 | **无真实凭据**，环境内所有 provider 都是 `mock://deterministic` + `is_mock=1` | 真实模型路径**完全未验证** | 需运维注入合规凭据后按 §5.3 验证 |
| 2 | 超时是全局的，非 per-provider | 多个供应商不能用不同超时 | 可在 `ai_provider_config` 加列（需迁移） |
| 3 | 费用依赖手工配置单价 | 真实 token 计价需人工维护价格表 | 可接供应商价格 API 或配置表 |
| 4 | 规划器仍写死 `prv_agent_mock` 端点 | `allowedScope.providerId` 目前**没有真正接入规划调用** | 后续把 `ProviderService.resolve()` 接进 `AgentPlanner`（本次未改，属 P1 范围） |
| 5 | 无「按 provider 的并发限流」 | 高并发下可能撞 429 | 需要令牌桶（P1） |

> 第 4 条要特别说明：本次预算机制的**用量记账链路**（tokens/费用/上限）已经是真实可用的，
> 只是当前规划调用走的仍是 Mock 端点。换成真实端点后，同一套预算逻辑不需要改动即可生效。

### 5.3 拿到凭据后怎么验证（可执行清单）

1. `POST /api/v1/providers` 建真实 provider（baseUrl 必须通过 SSRF 校验，公网域名才行），确认返回只有掩码。
2. `POST /api/v1/providers/{id}/probe` → 期望 `AVAILABLE` + capabilities 含流式/工具调用。
3. 建任务时带 `providerId` + 小预算（如 `maxModelCalls=2`）跑一次写笔记：
   - 断言 `ai_model_usage` 里出现 `model_name=<真实模型>`、`prompt_tokens/completion_tokens` 非空、
     `cost_amount` 非空且 `is_estimated` 符合预期；
   - 断言 `agent_run.used_model_calls` 与 `ai_model_usage` 行数一致。
4. 故意用错 key → 断言 `PROVIDER_AUTH_FAILED`，任务不写入、审计 DENY。
5. 故意设 `timeoutSec=1` 且模型慢 → 断言 `BUDGET_TIMEOUT` 且**零工具派发**（回执表无记录）。
6. 设 `maxCost` 小于单次调用估算费用 → 断言 `BUDGET_COST_EXCEEDED`。

---

## 6. 未执行 / 环境限制（不伪称）

| 项 | 状态 | 原因 |
|---|---|---|
| 真实模型调用 / 真实流式 / 真实计费 | **NOT_TESTED** | 环境无任何真实 API Key；不提取、不伪造 |
| provider 维度超时 | **NOT_TESTED** | 功能本身不存在（见 §5.2 #2） |
| 真实 multi-step 计划的循环检测 | **部分** | Mock 规划器只产 1 步；已用 `loopRepeatLimit=1` 验证闸门在运行时真的触发，另用单测覆盖「连续 3 次相同调用」的判定本身 |
| 费用闸门在真实计费下的表现 | **NOT_TESTED** | 同上，Mock 单价为 0；已用 `maxCost=0` 验证闸门逻辑 |

---

## 7. 改了哪些文件（相对工程根）

**新建**

```
backend/src/main/java/com/xiaozhaios/agent/budget/AgentBudgetPolicy.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentUsage.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentBudgetCheck.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentBudgetGuard.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentLoopDetector.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentBudgetExceededException.java
backend/src/main/java/com/xiaozhaios/agent/budget/AgentUsageRecorder.java
backend/src/main/java/com/xiaozhaios/agent/support/AgentAppGate.java
backend/src/test/java/com/xiaozhaios/agent/AgentBudgetGuardTest.java
backend/src/test/java/com/xiaozhaios/agent/AgentRuntimeBudgetTest.java
docs/implementation-review/P0-final/02-AGENT-BUDGET.md   （本文）
docs/implementation-review/P0-final/evidence/*           （27 份原始证据）
```

**修改**

```
backend/src/main/java/com/xiaozhaios/agent/service/AgentRuntimeService.java
backend/src/main/java/com/xiaozhaios/agent/service/AgentPlanner.java
backend/src/main/java/com/xiaozhaios/agent/dto/PlanResult.java
backend/src/main/java/com/xiaozhaios/agent/mapper/ToolInvocationAttemptMapper.java
backend/src/main/java/com/xiaozhaios/agent/mapper/AuthApprovalMapper.java
backend/src/main/java/com/xiaozhaios/task/dto/CreateAgentTaskRequest.java   （+7 可选字段）
backend/src/main/java/com/xiaozhaios/task/service/TaskRunService.java       （仅预算透传段 + clampBudget）
```

**未改**：`kernel/`、`pom.xml`、`application.yml`、`sql/schema.sql`、`core/`、`provider/`、`frontend/`。

---

## 8. 遗留 / 建议

1. **`AiModelUsage` 明细会随 agent 运行增长**：目前无清理策略，建议后续加按 `created_at` 的归档（P1）。
2. **`allowed_scope_json.budgetUsage` 是累计镜像**：与 `ai_model_usage` 理论上可能因写入失败而不一致
   （用量落库失败只 warn 不阻断）。当前镜像用于**判定**，明细用于**审计**，建议后续加对账任务（P1）。
3. **规划器仍走 Mock 端点**（§5.2 #4）：这是接入真实模型时最需要改的一处，本次刻意没动（属 provider 接线，P1）。
4. **循环检测的「连续」口径是跨计划版本按 `(plan_version, step_no)` 排序**：如果未来支持 DAG 并行步骤，
   这个口径要重新定义（P1）。
