# P0-VERIFY-2：6 条「因无法构造场景而判 PARTIAL」条目的真实实测补证据

- 基线：`docs/development/P0-REVERIFY.md`（HEAD 时点记录，本文件**不修改它**）
- 本文件只覆盖派单点名的 7 条（6 条必做 + AC-CHAT-002 顺带）：**AC-PROV-002 / AC-PROV-004 / AC-MEM-005 / AC-AGENT-004 / AC-AGENT-005 / AC-AGENT-006 / AC-CHAT-002**
- 方法：可控**本地假服务** + **独立 schema `xiaozhaios_p0v2`** + 独立配置上下文（不碰共享 8080、不写共享库 `xiaozhaios`）
- 测试代码：`backend/src/test/java/com/xiaozhaios/it/`（`P0PartialVerifyIT` + `FakeOpenAiServer` + `RawDropServer`）

> **⚠️ 后续更新（2026-12-08，提交 `2a96bc1`）**：本文件第 5 节 AC-AGENT-004 当时判「仍 PARTIAL」。
> 此后 `agent-budget-fix` 修复了根因（`AgentPlanner` 不再规划期静默截断，超限裁决集中到
> `AgentRuntimeService` 并复用既有 `AgentBudgetGuard`）。主控在合并后的 HEAD 上独立复跑实测：
> `status=PARTIAL errorCode=BUDGET_STEPS_EXCEEDED dispatched=2 stepRows=3 skipped=1
> skippedWithReason=1 budgetEvent=true`，steps=[SUCCEEDED, SUCCEEDED, SKIPPED] → **已转 PASS**。
> 本文件正文保留当时结论，作为可追溯记录，不回改。

---

## 0. 复现命令与总结果

```powershell
# 1) 独立 schema（从 sql/schema.sql + sql/seed_demo.sql 复制并改写库名后导入，3307 实例）
#    已执行，结果：tables_created=43, tools=5, 用户 demo_alice/demo_bob/demo_admin（未写共享库 xiaozhaios）

# 2) 跑补证据集成测试（独立 schema + 假服务，WebEnvironment.MOCK，不起 8095 端口）
cd backend
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd" -o "-Dtest=P0PartialVerifyIT" "-Dxiaozhai.it.p0verify=true" test
```

真实输出（关键行）：

```
Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 16.10 s
BUILD SUCCESS
```

常规 `mvn -o test`（不含补证据类，该类默认 `@EnabledIfSystemProperty(xiaozhai.it.p0verify=true)` 跳过）实测：

```
[WARNING] Tests run: 223, Failures: 0, Errors: 0, Skipped: 14
[INFO] BUILD SUCCESS
```

> 说明：本测试类用 `@SpringBootTest(webEnvironment = MOCK)` + `MockMvc`，直接调用真实 Controller / Service / AgentRuntimeService 生产路径，不需要监听端口（故未占用 8095）。假服务用 JDK 自带 `com.sun.net.httpserver`，零新增依赖。

---

## 1. AC-PROV-002（三个错误可分辨原因 + 未知能力不被标已验证）→ **PASS**

### 构造方法
- `FakeOpenAiServer`（`/models` 端点）按模式返回：`AUTH_401`→401、`RATE_429`→429、`TIMEOUT`→sleep(3000ms) 超过客户端 1000ms `connectTimeout`。
- 独立实例 `xiaozhai.security.outbound.allowlist=127.0.0.1`（放行 SSRF 门禁），`connect-timeout-ms=1000`。
- 通过真实 API 建真实供应商（`POST /providers`，非 mock）→ `POST /providers/{id}/probe` 走 `OpenAiCompatibleProvider.probe`。

### 真实输出
```
OBSERVE PROVIDER-002 AUTH_401 => {"status":"AUTH_FAILED","latencyMs":60,"capabilities":{"streaming":"UNKNOWN","tools":"UNKNOWN","vision":"UNKNOWN"}}
OBSERVE PROVIDER-002 RATE_429 => {"status":"RATE_LIMITED","latencyMs":1,"capabilities":{"streaming":"UNKNOWN","tools":"UNKNOWN","vision":"UNKNOWN"}}
OBSERVE PROVIDER-002 TIMEOUT => {"status":"TIMEOUT","latencyMs":1008,"capabilities":{"streaming":"UNKNOWN","tools":"UNKNOWN","vision":"UNKNOWN"}}
OBSERVE PROVIDER-002 OK => {"status":"AVAILABLE","latencyMs":2,"capabilities":{"streaming":"VERIFIED","tools":"UNKNOWN","vision":"UNKNOWN"}}
```

### 结论
- 三种故障真实映射为 **AUTH_FAILED / RATE_LIMITED / TIMEOUT**（来自真实 HTTP 状态码 / `HttpTimeoutException`，非 Mock 分支）。
- 故障时能力全保持 **UNKNOWN**，只有 200 正常才把 streaming 标 **VERIFIED**。
- 代码证据：`provider/spi/OpenAiCompatibleProvider.java:83-92`（401/403→AUTH_FAILED、429→RATE_LIMITED、`HttpTimeoutException`→TIMEOUT）；`ProviderService.java:194-196`（`caps.putIfAbsent(...,"UNKNOWN")`）。

判定：**PASS**（原 PARTIAL 的「无真实供应商端点」缺口已用本地假服务补上）。

---

## 2. AC-PROV-004（断开后历史可见部分文本；取消后迟到片段不追加为成功）→ **PASS**

### 构造方法
- **路径 A（真实网络中断）**：`RawDropServer` 用**原始 socket** 回 200 + 两帧 SSE 分片，flush 后 sleep 600ms（让客户端把已发分片读进用户态），再 `SO_LINGER=0` close 触发 **TCP RST**（真实断连，非应用层 cancel）。
- **路径 B（取消后迟到包）**：`FakeOpenAiServer.LATE_AFTER_CANCEL` 先发「首段-取消前」，停顿 1500ms 后补发「迟到片段-不应追加」，服务端在 500ms 时主动 cancel。

### 真实输出
```
# 路径 A
OBSERVE PROV-004/CHAT-002 drop msg => {"...","contentText":"断网前的第一段断网前的第二段","status":"INTERRUPTED",...}
OBSERVE PROV-004/CHAT-002 status=INTERRUPTED contentLen=14

# 路径 B
OBSERVE PROV-004 late-after-cancel => {"...","contentText":"首段-取消前","status":"CANCELLED",...}
```

### 结论
- 路径 A：真实 RST 断连后消息 **status=INTERRUPTED**（非 COMPLETED），且**已收到的两段文本被完整保留**（`断网前的第一段断网前的第二段`）。
- 路径 B：主动 cancel 后 **status=CANCELLED**，正文仅「首段-取消前」，**迟到片段未被追加**。
- 代码证据：`chat/service/ChatGenerationService.java:166-174`（取消→CANCELLED、BizException→INTERRUPTED，均 `failGracefully` 保留 `text`）；`chat/service/ChatService.java:278-306`（cancel 协作式中断，终态不改写）。

判定：**PASS**（真实 RST 断网 + 真实迟到包两条链路均已实测）。

---

## 3. AC-CHAT-002（中途断网后半段可见且无完成标记）→ **PASS**

### 构造方法
与 AC-PROV-004 路径 A 同一次真实 RST 断网（原始 socket）。

### 真实输出
```
OBSERVE PROV-004/CHAT-002 drop msg => {"...","status":"INTERRUPTED",...}
```

### 结论
- 消息**未标 COMPLETED**（`INTERRUPTED`），已生成文本保留；`chat_stream_event` 无 `done`（无 `stream.completed`）事件。
- 代码证据：`ChatGenerationService.java:175-182`（异常路径不写 done，只写 error 事件并 `updateStatus` 为非 COMPLETED）。

判定：**PASS**（原 PARTIAL 的「真实断网无法构造」缺口已补）。

---

## 4. AC-MEM-005（撤回外发授权后新请求不带该条目；本地仍可读）→ **PASS**

### 构造方法
- 建一条 `CONFIRMED + allowExternalSend=true` 的记忆（内容 `我的车牌号是浙A12345（仅在本地可见）`）。
- **捕获真实请求体**：`FakeOpenAiServer` 记录每次 `POST /chat/completions` 的请求体原文。
- 第一次发消息（外发已授权）→ 断言捕获 payload **含** 该记忆内容。
- `DELETE /memories/{id}?expectedVersion=..`（服务端置 REVOKED 且 allow_external_send=0）。
- 第二次发消息（已撤回）→ 断言捕获 payload **不含** 该记忆内容。
- 本地读取：`GET /memories` 列表按 id 定位，仍能读到正文。

### 真实输出
```
OBSERVE MEM-005 first payload contains memory? true (len=255)
OBSERVE MEM-005 second payload contains memory? false (len=278)
OBSERVE MEM-005 local read => status="REVOKED" allowExternalSend=false
```

### 结论
- 直接在**真实外发请求体**里断言：撤回前含 `浙A12345`，撤回后**不再出现**。
- 同一记忆仍可经本地 API 读到正文（`status=REVOKED`，`allowExternalSend=false`）。
- 代码证据：`memory/service/MemoryService.java:426-439`（`requireExternalAllowed` 时跳过未授权条目）、`:380-401`（revoke 置 REVOKED + 关外发）；`chat/service/ChatService.java:118-119`（`composePromptContext(..., !resolved.mock(), 5)`，非 mock 才要求外发授权）。

判定：**PASS**（原 PARTIAL 的「真实外部模型链路未实测」缺口已补——用真实非 mock 供应商 + 真实捕获 payload）。

---

## 5. AC-AGENT-004（步数上限 2 + 三步计划）→ **仍 PARTIAL**

### 构造方法
- 非生产实例 + `xiaozhai.task.plan-steps-injection-enabled=true`。
- `POST /tasks/runs` 用 `planSteps` 注入 **3 个** `kb.search` 步骤，`maxSteps=2`。
- 显式调用真实 `AgentRuntimeService.execute(taskRunId)`（停掉调度器以保证可重复）。

### 真实输出
```
OBSERVE AGENT-004 => run={"...","status":"SUCCEEDED",...,"steps":[{"stepNo":1,"status":"SUCCEEDED","toolKey":"kb.search"},
{"stepNo":2,"status":"SUCCEEDED","toolKey":"kb.search"}]} dispatched=2 stepRows=2 skipped=0 budgetEvent=false
OBSERVE AGENT-004 gap: skipped=0 budgetEvent=false terminal=SUCCEEDED (验收期望 SKIPPED>0 + 预算超限终态；实际为规划期静默截断)
```

### 结论（**仍 PARTIAL**，具体原因）
- **满足的半句**：确实**最多只有 2 步被派发**（`dispatched=2`、`stepRows=2`），预算上限没被突破。
- **不满足的半句**：验收原文要求「**剩余步骤 SKIPPED 且 reason 可见，任务终态为预算超限**」。实测：
  - 第 3 步**根本没进库**（`skipped=0`，无 SKIPPED 行）；
  - **无 `task.budget_exceeded` 事件**（`budgetEvent=false`）；
  - 任务终态是 **SUCCEEDED** 而非预算超限（`errorCode=null`）。
- **根因（真实缺陷定位）**：`AgentPlanner.plan(goal, ownerId, allowedScope, maxSteps)` 在 `:80-90` **先把计划静默截断到 maxSteps**（保留前 N 步、其余丢弃，不抛异常不发事件）。于是回到 `AgentRuntimeService.plan` 时 `planSteps.size()` 已等于 `remainingSteps`，**不再命中** `:289-315` 那段「截断 + 发 `task.budget_exceeded` 事件 + 后续 finalize 为 PARTIAL」的**可见原因**逻辑——该分支在 planSteps 注入路径下成了不可达代码。
- 结论：实现只做到「不超预算」，没做到「剩余步骤 SKIPPED + 终止原因可见 + 预算超限终态」。**按验收原文不成立，故仍判 PARTIAL**（不假称 PASS）。
- 建议（未在本轮改生产代码，避免触及 AgentPlanner 预算单测面）：让 `AgentPlanner` 不再预截断，交由 `AgentRuntimeService` 统一截断并写 `task.budget_exceeded` 事件，即可满足验收「原因可见」。

---

## 6. AC-AGENT-005（工具称已生成笔记而实际核验不通过 → 任务不能成功）→ **PASS**

### 构造方法
- 走**真实生产核验路径**：`kb.create_note`（MEDIUM 写，需审批）的 `title` 传 `"  P0V2 核验笔记  "`（前后带空格）。
- `BuiltinToolExecutor.createNote`（`:120-168`）用**原始 title** 写入并**重读核验**；而 `KbService.requireTitle`（`:758-767`）落库时做了 `trim()` → 读回标题与原始 title **不一致** → 抛 `ToolVerificationException`。
- 第 1 次 `execute`：建审批单挂起 → `POST /auth/approvals/{id}/decision` 批准 → 第 2 次 `execute` 真正执行。

### 真实输出
```
OBSERVE AGENT-005 => run={"...","status":"FAILED",...,"steps":[{"stepNo":1,"status":"FAILED",
"toolKey":"kb.create_note","summary":"写入：  P0V2 核验笔记  "}],"errorCode":"VERIFICATION_FAILED"}
stepStatus=FAILED stepError=VERIFICATION_FAILED verificationEvents=1 denyAudit=1 docCount=1
```

### 结论
- step **FAILED**、`artifact_ref.errorCode=**VERIFICATION_FAILED**`、`step.verification_failed` 事件 **1 条**、`sys_audit_event.reason_code=VERIFICATION_FAILED` 审计 **1 条**、任务终态 **FAILED**（非 SUCCEEDED）。
- 诚实标注：`docCount=1` 说明**写入副作用确实发生了**（文档已建），但因读回核验不一致，系统**绝不把它标 SUCCEEDED**——这正是验收要防的「工具声称写好了、实际没核对上却报成功」。`BuiltinToolExecutor.java:139-150` 对 `readback==null`（笔记不存在）与标题/正文不一致走的是**同一个 `ToolVerificationException` 分支**，故「笔记不存在」变体由同一路径覆盖。
- 代码证据：`AgentRuntimeService.java:751-764`（`ToolVerificationException` → step FAILED + `step.verification_failed` 事件 + `audit(ERROR, VERIFICATION_FAILED)`）；`BuiltinToolExecutor.java:137-150`（写后重读核验）。

判定：**PASS**（原 PARTIAL 的「负向场景未构造」缺口已用真实生产核验路径补上）。

---

## 7. AC-AGENT-006（写入后暂停再继续只产生一个业务记录；取消后无新步骤）→ **PASS**

### 构造方法
- 多步计划：第 1 步 `task.create_todo`（LOW 写，无审批，产生 1 条业务记录）；第 2 步 `kb.create_note`（MEDIUM 写，需审批 → 执行完第 1 步后停在 `WAITING_APPROVAL`，非终态，可暂停）。
- 第 1 步执行完 → `POST /pause` → `POST /resume` → `POST /cancel`。

### 真实输出
```
OBSERVE AGENT-006 after step1 => todoCount=1 run={"status":"RUNNING","subStatus":"WAITING_APPROVAL",
  "steps":[{"stepNo":1,"status":"SUCCEEDED","toolKey":"task.create_todo"},
           {"stepNo":2,"status":"WAITING_APPROVAL","toolKey":"kb.create_note"}]}
OBSERVE AGENT-006 final => run={"status":"CANCELLED",...} todoFinal=1 docCount=0 attempts=1 step2Status=CANCELLED
```

### 结论
- 业务记录（待办）**恰好 1 条**（`todoFinal=1`）。
- 第 2 步（需审批的笔记）在取消前从未批准 → **文档 0 条**（`docCount=0`，未产生额外业务记录）。
- 取消后第 2 步为 **CANCELLED**，`tool_invocation_attempt` 仍为 1（无新步骤被派发）。
- pause/resume/cancel 三次调用均 200，状态机按 PAUSED→QUEUED→CANCELLED 正常流转。
- 代码证据：`task/service/TaskRunService.java:127-149`（pause）、`:151-186`（resume）、`:188-222`（cancel 把非终态步骤置 CANCELLED）；写入一次性由 `tool_invocation_attempt` 唯一键（`uk_tool_attempt_step_no`）保证。

判定：**PASS**（原 PARTIAL 的「多步计划 pause/resume 无法构造」缺口已补）。

---

## 8. 统计与结论

| 条目 | 原判定 | 本次判定 | 说明 |
|---|---|---|---|
| AC-PROV-002 | PARTIAL | **PASS** | 假服务真实触发 401/429/超时，错误可辨 + 能力保持 UNKNOWN |
| AC-PROV-004 | PARTIAL | **PASS** | 真实 RST 断连保留半段（INTERRUPTED）+ 取消后迟到片段不追加（CANCELLED） |
| AC-CHAT-002 | PARTIAL | **PASS** | 真实断网后非 COMPLETED、文本保留 |
| AC-MEM-005 | PARTIAL | **PASS** | 真实外发 payload 断言：撤回前含、撤回后不含；本地仍可读 |
| AC-AGENT-004 | PARTIAL | **仍 PARTIAL** | 只满足「≤2 步派发」；「剩余 SKIPPED + 原因可见 + 预算超限终态」未满足（`AgentPlanner:80-90` 静默预截断，使 `AgentRuntimeService:289-315` 可见原因分支不可达） |
| AC-AGENT-005 | PARTIAL | **PASS** | 真实核验失败路径：step FAILED + VERIFICATION_FAILED 事件 + 审计 + 任务 FAILED |
| AC-AGENT-006 | PARTIAL | **PASS** | 业务记录恰好 1 条，取消后无新步骤（docCount=0、step2 CANCELLED） |

**6 条必做项：5 条 PARTIAL→PASS，1 条（AC-AGENT-004）仍 PARTIAL（已给根因与修法建议）。**

### 诚实声明
- 所有 PASS 均基于**真实执行**（真实 Spring 上下文 + 真实 Controller/Service/AgentRuntimeService 生产路径 + 真实假服务 HTTP/原始 socket），非 Mock 桩断言。
- AC-AGENT-004 未假称 PASS；其差距是**真实实现缺陷**（规划期静默截断吞掉了可见终止原因），不是环境限制。
- 本轮**未修改任何生产代码**（只在 `backend/src/test/java/com/xiaozhaios/it/**` 新增测试 + 本文件）；未触碰 pom.xml / sql/schema.sql / frontend / application.yml 主密钥段。
- 独立 schema `xiaozhaios_p0v2` 已在 3307 实例创建并用于本次运行；共享 8080 与共享库 `xiaozhaios` 全程未触碰。
