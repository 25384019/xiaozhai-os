# AI Agent 执行链路 / RAG / 长期记忆 —— 真实验证报告

- 文档编号：`IMPL-REVIEW-AI-AGENT`
- 验证对象：XiaoZhaiOS P0 后端（`E:\java-training\workspace\backend`）
- 验证人：Agent-03（swarm worker `agent-ai`）
- 验证时间：2026-12-07 16:53 ~ 17:06（Asia/Shanghai）
- 验证方式：**真实 HTTP 调用运行中的后端**（`http://127.0.0.1:8080`）+ SSE 实流订阅 + 源码只读核对
- 约束遵守：**未改任何源码/配置/数据库结构**；全部写入型数据在验证后已清理或标为可回滚

---

## 0. 环境与可复查标识

| 项 | 值 |
|---|---|
| 后端 | `http://127.0.0.1:8080`（`/sys/health` → `{"status":"UP","components":{"database":"UP","storage":"UP","api":"UP"}}`） |
| 数据库 | MySQL `127.0.0.1:3307`（未改动） |
| 账号 | `demo_alice`（`usr_demo_alice`）、`demo_bob`（用于隔离/对照） |
| 知识库 | `kbb_alice_default`（Alice 个人知识库） |
| 主要任务 ID | `tsk_09b2e07f15884efca1961c2fb8788c07`（主链路 SUCCEEDED） |
| 拒绝路径任务 ID | `tsk_97acb91989b043e69a4fc5cbac9471ff`（FAILED / APPROVAL_REJECTED） |
| 无授权任务 ID | `tsk_36423d97a8064e84b87a794ec98fa2aa`（WAITING_CLARIFICATION） |
| 主链路审批 ID | `apr_b2b2033182b04a289165f62675bd3772`（CONSUMED） |
| 拒绝审批 ID | `apr_41a9e521cb944dff8250342a464f8862`（REJECTED） |
| RAG 测试文档 | `doc_e60882bee49549a6bd522218ba95bfc1` / `rev_ee973b369b4d4ef0954384506ccca650`（验证后已删除） |
| Agent 产物文档 | `doc_4ccdf6f43b8a4e21af9195581432216c` / `rev_d0dc861e8c1a46fc9324212c45104295` |
| 会话 ID | `chs_077887628c80412abed604e770593f6b`（QA 模式，绑定 `kbb_alice_default`） |

> ⚠️ 路径说明：派单写的是 `E:\java-training\workspace\docs\implementation-review\ai-agent\`，本机真实存在的就是该路径（`E:\java实训\工作区\...` 是不存在的别名）。证据文件全部落在前者。

证据目录结构：

```
docs/implementation-review/ai-agent/
├── AI-AGENT-VERIFICATION.md          （本报告）
├── scripts/sse-probe.mjs             （SSE 事件抓取/解析脚本，可复跑）
└── evidence/*.json|*.txt             （每个用例的原始响应/事件流）
```

---

## 1. 结论速览

| 组 | 用例数 | PASS | PARTIAL | FAIL | NOT_TESTED |
|---|---|---|---|---|---|
| A. RAG 检索带出处（QA 模式） | 5 | **5** | 0 | 0 | 0 |
| B. Agent 全链路 | 5 | **5** | 0 | 0 | 0 |
| B 追加（单次消费 / SSE 重放 / 指纹篡改） | 3 | **2** | 0 | 0 | **1**（指纹篡改需改库，被禁止） |
| C. 长期记忆 | 3 | **3** | 0 | 0 | 0 |
| C 追加（外发门禁） | 1 | 0 | 0 | 0 | **1**（无外部模型可用） |
| D. Mock vs 真实模型 | 2 | **1**（Mock 标记已证实） | 0 | 0 | **1**（真实模型未执行） |
| **合计** | **19** | **16** | **0** | **0** | **3** |

**核心结论**：P0 的三条硬主线（RAG 带出处、Agent 审批写操作 + 重读核验、长期记忆注入/撤销）**真实跑通，无 FAIL**。3 项 NOT_TESTED 全部由环境/约束导致（禁止改库、无真实 API Key），**未伪造任何一项**。

---

## 2. A 组：RAG 检索带出处（QA 模式）

### A-1 建文档（含可检索中文关键词）

| 项 | 内容 |
|---|---|
| 用例 | 通过 API 在 `kbb_alice_default` 建一篇含中文关键词的 Markdown 文档 |
| 输入 | `POST /api/v1/kb/documents`，body：`{"kbId":"kbb_alice_default","title":"星河喵引擎设计说明","contentMarkdown":"# 星河喵引擎设计说明\n\n## 一、总体架构\n\n星河喵引擎采用三阶段流水线…"}` |
| 实际观察 | `HTTP 201`，返回 `docId=doc_e60882bee49549a6bd522218ba95bfc1`、`currentRevisionId=rev_ee973b369b4d4ef0954384506ccca650`、`version=1`、`status=ACTIVE`，正文原样回显（中文无乱码） |
| 结论 | **PASS** |
| 证据 | `evidence/getdoc.json`；命令见下 |

```powershell
curl.exe -s -X POST "$base/api/v1/kb/documents" -H "Authorization: Bearer $tok" \
  -H "Content-Type: application/json; charset=utf-8" --data-binary "@doc_body.json"
```

> 备注：首轮用 PowerShell 内联 body 发送时中文被 ANSI 编码成 `?`（`title":"?????????"`），已删除该条并改用 **UTF-8 文件 + curl --data-binary** 重发。这是**验证脚本的坑，不是后端缺陷**。

### A-2 POST /kb/search 命中且带出处四元组

| 项 | 内容 |
|---|---|
| 输入 | `POST /api/v1/kb/search`，body：`{"kbIds":["kbb_alice_default"],"query":"星河喵","limit":5}` |
| 实际观察 | `HTTP 200`，`indexStatus=HEALTHY`，`items` 命中 **2** 条，每条均含 `docId / docTitle / revisionId / headingPath / charStart / charEnd / excerpt`：<br>`headingPath="星河喵引擎设计说明 > 一、总体架构"`, `charStart=24, charEnd=81`<br>`headingPath="星河喵引擎设计说明 > 三、验收要点"`, `charStart=168, charEnd=200` |
| 附加 | `GET /kb/citations/resolve?docId&revisionId&charStart=24&charEnd=81` → 返回**完全一致**的 excerpt 与字符区间（可回溯到原文位置） |
| 结论 | **PASS** |
| 证据 | `evidence/search_resp.json`、`evidence/resolve.json` |

关键 JSON（节选）：

```json
{"indexStatus":"HEALTHY","items":[
  {"docId":"doc_e60882bee49549a6bd522218ba95bfc1","docTitle":"星河喵引擎设计说明",
   "revisionId":"rev_ee973b369b4d4ef0954384506ccca650",
   "headingPath":"星河喵引擎设计说明 > 一、总体架构",
   "charStart":24,"charEnd":81,
   "excerpt":"星河喵引擎采用三阶段流水线：检索、重排、生成。检索阶段依赖 MySQL ngram 全文索引，重排阶段做片段去重。"}]}
```

### A-3 发消息 + SSE 事件（citation.attached / text.delta / stream.completed）

| 项 | 内容 |
|---|---|
| 输入 | 1) `POST /chat/sessions` 建 QA 会话（`kbIds=[kbb_alice_default]`）→ `chs_077887628c80412abed604e770593f6b`<br>2) `POST /chat/sessions/{id}/messages` `{"content":"星河喵引擎的引用溯源要求是什么？","mode":"QA"}`<br>3) 订阅返回的 `streamUrl` |
| 实际观察 | 提交返回 `HTTP 202`，`{"messageId":"msg_983af536966a40ac85e3a733b496d463","taskRunId":null,"streamUrl":"/api/v1/chat/streams/msg_983af536966a40ac85e3a733b496d463"}`；SSE 收到 **11 帧**，事件名依次为：<br>`citation.attached`（seq 1，含 2 条 citations）<br>`text.delta` ×8（seq 2~9）<br>`usage`（seq 10）<br>`stream.completed`（seq 11） |
| 关键观察 | ① **`citation.attached` 先于正文**，前端可提前渲染可点出处；② 首个 delta 是「已检索到 2 条知识库资料，下面据此作答：」引导语，正文层也带出处；③ 事件名与 `API-05-04` 协议一致（`delta→text.delta`、`citation→citation.attached`、`done→stream.completed`） |
| 结论 | **PASS** |
| 证据 | `evidence/A3-chat-sse.json`；脚本 `scripts/sse-probe.mjs` |

SSE 原始帧（节选）：

```
id:1
event:citation.attached
data:{"seq":1,"type":"citation","citations":[{"docId":"doc_e60882…","charStart":24,"charEnd":81,…}],"messageId":"msg_983af536…"}

id:2
event:text.delta
data:{"seq":2,"text":"已检索到 2 条知识库资料，下面据此作答：\n\n","delta":"…","index":-1}
...
id:11
event:stream.completed
data:{"seq":11,"finishReason":"stop",…}
```

### A-4 GET /chat/messages/{id} citations 非空

| 项 | 内容 |
|---|---|
| 输入 | `GET /api/v1/chat/messages/msg_983af536966a40ac85e3a733b496d463` |
| 实际观察 | `HTTP 200`，`status=COMPLETED`、`lastSeq=11`、**`citations` 数组长度 = 2**（非空）、`memoryRefs` 长度 = 2；`citations[0]` 四元组与 A-2 检索结果一致 |
| 结论 | **PASS** |
| 证据 | `evidence/A4-message-snapshot.json` |

```json
{"messageId":"msg_983af536966a40ac85e3a733b496d463","role":"ASSISTANT","status":"COMPLETED",
 "citations":[{"docId":"doc_e60882bee49549a6bd522218ba95bfc1",
               "revisionId":"rev_ee973b369b4d4ef0954384506ccca650",
               "headingPath":"星河喵引擎设计说明 > 一、总体架构",
               "charStart":24,"charEnd":81,"excerpt":"星河喵引擎采用三阶段流水线…"}],
 "memoryRefs":["mem_…"],
 "lastSeq":11}
```

### A-5 边界：删除文档后立即再检索，命中数必须为 0

| 项 | 内容 |
|---|---|
| 输入 | 1) 删除前先搜（基线）；2) `DELETE /kb/documents/doc_e60882bee49549a6bd522218ba95bfc1`；3) **立即**用同一 query 再搜 |
| 实际观察 | 删除前：`HTTP 200`，`hits=2`；删除：`HTTP 204`；**删除后立即再搜：`HTTP 200`，`indexStatus=HEALTHY`，`{"items":[]}`，hits=0**；`GET /kb/documents/{docId}` → `HTTP 404 RESOURCE_NOT_FOUND_OR_UNAUTHORIZED`（隐藏存在性） |
| 结论 | **PASS** |
| 证据 | `evidence/A5-search-before-delete.json`、`evidence/A5-search-after-delete.json` |

说明：检索 SQL 强制 `JOIN kb_document d ON … AND c.revision_id=d.current_revision_id WHERE d.owner_id=? AND d.status='ACTIVE'`，逻辑删除提交瞬间即不可搜，**无缓存延迟**。

---

## 3. B 组：Agent 全链路（创建 → 规划 → 工具 → 审批 → 执行 → 核验）

### B-1 取 ACTIVE 写授权 → 创建任务

| 项 | 内容 |
|---|---|
| 输入 | `GET /auth/grants?status=ACTIVE&limit=100` 过滤 `actionScope=WRITE`（得 KB/FILE/TASK 三条）→ `POST /tasks/runs` `{"goal":"帮我写一篇笔记，总结今天的评审结论","grantIds":[grt_19cb…,grt_5b19…,grt_6a2d…],"kbIds":["kbb_alice_default"]}` |
| 实际观察 | `HTTP 201`，`taskRunId=tsk_09b2e07f15884efca1961c2fb8788c07`，`status=QUEUED`，`latestSeq=1`，`steps=[]`（尚未规划） |
| 结论 | **PASS** |
| 证据 | `evidence/B1-create-task.json` |

### B-2 事件流：task.queued → plan.updated → approval.required

| 项 | 内容 |
|---|---|
| 输入 | 订阅 `GET /tasks/runs/tsk_09b2e07f15884efca1961c2fb8788c07/events` |
| 实际观察 | 收到 3 帧：<br>`id:1 task.queued` → `{"goal":"帮我写一篇笔记，总结今天的评审结论","agentRunId":"agr_e393993848e3453c9a114b796937a36a","sourceType":"CHAT_AGENT"}`<br>`id:2 plan.updated` → `{"planVersion":1,"model":"mock-xiaozhai-v1","steps":[{"stepNo":1,"toolKey":"kb.create_note","summary":"写入：Mock Agent 自动生成笔记","args":{"kbId":"kbb_alice_default","title":"Mock Agent 自动生成笔记",…}}]}`<br>`id:3 approval.required` → `{"approvalId":"apr_b2b2033182b04a289165f62675bd3772","stepId":"stp_2c8ec…","actionType":"kb.create_note","targetId":"kbb_alice_default","riskLevel":"MEDIUM","canonicalParamsHash":"5c4b7c3e…9b84","impactSummary":"Agent 将在您的私有资源上执行高风险写操作…","expiresAt":"2026-12-07T09:12:47.98"}` |
| 结论 | **PASS** |
| 证据 | `evidence/B2-task-events.json` |

> **⚠️ 与派单描述的偏差（如实记录）**：派单写的期望序列是 `task.queued → plan.updated → step.dispatched → approval.required`。**实测为 `task.queued → plan.updated → approval.required`，`step.dispatched` 出现在批准并消费审批之后**（见 B-3 帧 5）。<br>**这符合设计且更安全**：`AI-03-07 §2` 要求「审批通过后、执行前重新计算指纹并 CAS 消费」，所以派发（dispatch）必然在审批之后；设计与源码（`AgentRuntimeService.executeStep` 里先 append `step.dispatched` 再调工具）一致。若产品文档明确要求「先派发再要审批」，那属于**规格与实现的语义分歧**，需要主控裁定，但当前实现是安全侧。

### B-3 批准审批单 → approval.consumed → step.succeeded → task.completed(SUCCEEDED)

| 项 | 内容 |
|---|---|
| 输入 | `POST /auth/approvals/apr_b2b2033182b04a289165f62675bd3772/decision` `{"decision":"APPROVED"}` |
| 实际观察 | 裁决 `HTTP 200`，`status=APPROVED`；随后订阅任务事件，收到 8 帧完整序列：<br>`task.queued(1)` → `plan.updated(2)` → `approval.required(3)` → **`approval.consumed(4)`** → **`step.dispatched(5)`** → **`step.succeeded(6)`** → **`task.completed(7)`** → `task.stream.end` |
| 关键 payload | `approval.consumed`：`{"approvalId":"apr_b2b2…","stepId":"stp_2c8ec…","canonicalParamsHash":"5c4b7c3e…9b84"}`（与审批单存储指纹**完全一致**）<br>`step.succeeded`：`{"status":"SUCCEEDED","result":{"docId":"doc_4ccdf6f43b8a4e21af9195581432216c","title":"Mock Agent 自动生成笔记","verified":true,"currentRevisionId":"rev_d0dc861e8c1a46fc9324212c45104295"},"latencyMs":6}`<br>`task.completed`：`{"status":"SUCCEEDED","succeeded":1,"failed":0,"skipped":0,"artifacts":[{"kind":"kb_document","docId":"doc_4ccdf6f…","title":"Mock Agent 自动生成笔记","verified":true,…}],"planVersion":1}` |
| 结论 | **PASS** |
| 证据 | `evidence/B3-task-events-after-approval.json`（含全部 8 帧） |

任务详情交叉确认（`GET /tasks/runs/{id}`）：`status=SUCCEEDED`、`subStatus=null`、`latestSeq=7`、`planVersion=1`、`steps[0].status=SUCCEEDED`。见 `evidence/B4-task-detail.json`。

> **验证脚本自身的一个坑（已修复，非后端缺陷）**：初版 `sse-probe.mjs` 把 `task.stream.end`（该帧**不带 `id:` 行**）覆盖到了上一个帧上，导致 `task.completed` 看起来「丢失」。用 `?afterSeq=0` 重放后确认后端**确实落盘了 `task.completed`（id:7）**。已修脚本（event 名已存在时另起一帧），复跑得到正确的 8 帧。**后端事件生成正确，是我解析错。**

### B-4 核验产物：artifacts[].verified=true 且重读标题/正文一致

| 项 | 内容 |
|---|---|
| 输入 | 1) `GET /tasks/runs/{id}` 看 artifacts；2) `GET /kb/documents/doc_4ccdf6f43b8a4e21af9195581432216c` 重读产物；3) `POST /kb/search` 用正文词搜该产物 |
| 实际观察 | ① `artifacts[0].verified = true`，`kind=kb_document`，`title="Mock Agent 自动生成笔记"`，`docId=doc_4ccdf6f…`<br>② 重读文档：`title="Mock Agent 自动生成笔记"`、`version=1`、`status=ACTIVE`、`currentRevisionId=rev_d0dc861e…`，**正文与写回内容逐字一致**（`# 自动笔记\n\n根据您的请求生成：\n\n> 用户目标：…`）<br>③ 检索「自动笔记」→ `indexStatus=HEALTHY`，命中该 docId，`headingPath="自动笔记"`，`charStart=8,charEnd=90` |
| 结论 | **PASS**（写入 → 重读核验 → 可再检索，闭环成立） |
| 证据 | `evidence/B4-task-detail.json`、`evidence/B4-agent-doc-readback.json`、`evidence/B4-artifact-searchable.json` |

> 说明：用标题词「Mock Agent」去搜**搜不到**该产物，因为 `kb_chunk` 只索引**正文（chunk_text）**，标题不入全文索引；这是预期行为，不代表写入失败。用正文词「自动笔记」即可命中。

### B-5 异常路径①：拒绝审批 → 任务失败且无写入

| 项 | 内容 |
|---|---|
| 输入 | 建任务 `tsk_97acb91989b043e69a4fc5cbac9471ff`（`goal` 含「笔记」触发写操作）→ 等进入 `WAITING_APPROVAL` → `POST /auth/approvals/apr_41a9e521cb944dff8250342a464f8862/decision` `{"decision":"REJECTED"}` |
| 实际观察 | 事件序列：`approval.required(3)` → **`step.failed(4)`** `{"errorCode":"APPROVAL_REJECTED","reason":"审批被拒绝或失效，未执行写入"}` → **`approval.rejected(5)`** → **`task.completed(6)`** `{"status":"FAILED","failed":1,"succeeded":0,"artifacts":[],"errorCode":"APPROVAL_REJECTED"}`<br>任务详情：`status=FAILED`、`errorCode=APPROVAL_REJECTED`、**`artifacts=0`**、`steps[0].status=FAILED`<br>**无写入证据**：库内文档总数不变（23 篇），标题含「拒绝」的文档数 = **0**；审计有 `kb.create_note DENY` |
| 结论 | **PASS** |
| 证据 | `evidence/B5-reject-events.json`、`evidence/B5-reject-task-detail.json` |

> **发现的可报缺陷（低严重度）**：同一拒绝事件在审计里产生 **两条** `kb.create_note` 记录 —— 一条 `decision=DENY`（来自 `parkForClarification`/审批拒绝分支）与一条 `decision=ERROR`（来自 `failStep` 的通用审计）。语义上「审批被拒绝」应只有一条 DENY；重复的 ERROR 会稀释审计可读性（且 ERROR 容易被误判为系统异常）。建议主控评估是否在 `failStep` 遇 `APPROVAL_REJECTED` 时跳过通用 ERROR 审计。
> 证据：`evidence/audit2.json` 中 `taskRunId=tsk_97acb9…` 的 `kb.create_note` 有 `DENY`(09:00:07.169) 与 `ERROR`(09:00:07.164) 两条。

### B-5b 异常路径②：无授权 → 挂 WAITING_CLARIFICATION（不静默放行）

| 项 | 内容 |
|---|---|
| 输入 | `POST /tasks/runs` `{"goal":"帮我写一篇笔记，验证无授权挂起","grantIds":[],"kbIds":["kbb_alice_default"]}` → `tsk_36423d97a8064e84b87a794ec98fa2aa` |
| 实际观察 | 任务详情：`status=RUNNING`、**`subStatus=WAITING_CLARIFICATION`**、`artifacts=0`、`steps[0].status=PENDING`（**未执行**）<br>事件：`task.queued(1)` → `plan.updated(2)` → **`task.clarification_required(3)`** `{"reasonCode":"GRANT_REQUIRED_OR_REVOKED","reason":"缺少授权范围（grantIds 为空）","requiredResourceDomain":"KB","requiredActionScope":"WRITE","hint":"请通过 POST /api/v1/tasks/runs/{taskRunId}/clarification 补充授权后继续"}` |
| 结论 | **PASS**（未静默放行，符合 `AI-03-02 §1`「模型无权扩大授权」） |
| 证据 | `evidence/B5-noauth-events.json`、`evidence/B5-noauth-task-detail.json` |

### B-6 追加：审批单只能消费一次

| 项 | 内容 |
|---|---|
| 输入 | 对已 `CONSUMED` 的 `apr_b2b2033182b04a289165f62675bd3772` 再次 `POST /auth/approvals/{id}/decision` `{"decision":"APPROVED"}` |
| 实际观察 | `HTTP 409`，`{"code":"APPROVAL_MISMATCH","message":"审批单已被裁决或已失效"}`；查询确认状态仍为 `CONSUMED`，未二次执行 |
| 结论 | **PASS** |
| 证据 | `evidence/B6-approval-single-use.json` |

### B-7 追加：SSE 断线重放（Last-Event-ID）

| 项 | 内容 |
|---|---|
| 输入 | `GET /tasks/runs/tsk_09b2e…/events` 带 `Last-Event-ID: 4` |
| 实际观察 | 只回放 `id:5 step.dispatched` → `id:6 step.succeeded` → `id:7 task.completed` → `task.stream.end`，**不重不漏**（seq 1~4 未重发） |
| 结论 | **PASS** |
| 证据 | `evidence/B7-sse-replay-last-event-id.txt` |

### B-8 追加：审批指纹篡改必须拒绝 —— **NOT_TESTED**

| 项 | 内容 |
|---|---|
| 输入 | 构造「批准后篡改参数/指纹」场景 |
| 未执行原因 | 构造该场景**必须直接改库**（`UPDATE auth_approval SET canonical_params_hash=…` 或改 `agent_step.args_json`），而派单硬约束「**禁止改库结构/禁止改库**」，因此**未执行运行时验证** |
| 静态证据（不代表运行时已验证） | `AgentRuntimeService.resumeWithApproval` 在 `APPROVED` 分支用**当前步骤参数重算指纹**并与审批单存储值比对，不一致即 `failStep(APPROVAL_MISMATCH)` + append `approval.mismatch`；`AuthzPortImplTest` 有 3 个 `APPROVAL_MISMATCH` 断言（`AuthzPortImplTest.java` 第 116/124/132 行） |
| 结论 | **NOT_TESTED**（运行时）；设计/单测层面有覆盖 |
| 建议 | 若主控允许一次受控改库，可由 Agent-04/05 在事务内改完回滚，或新增一个仅测试环境可用的「篡改参数」接口；否则答辩时以单测 + 代码路径说明为准 |

---

## 4. C 组：长期记忆

### C-1 创建 CONFIRMED → 提问时 memoryRefs 含该记忆

| 项 | 内容 |
|---|---|
| 输入 | `POST /api/v1/memories` `{"category":"PREFERENCE","topicKey":"aiagent.memtest.topic","contentText":"我最喜欢的备忘标签是「星光喵」","statementType":"USER_EXPLICIT","confirmed":true,"allowExternalSend":true}` → 然后提问 `"我最喜欢的备忘标签是什么？"` |
| 实际观察 | 创建：`HTTP 201`，`memoryId=mem_6b3fa735667945dfa25d1e8f41e03514`，`status=CONFIRMED`，`version=1`<br>提问后消息快照：`status=COMPLETED`，`memoryRefs=[mem_6b3fa735667945dfa25d1e8f41e03514, mem_a113a4…, mem_717f4b…, mem_60dc8e…]` —— **目标记忆在列**（`contains → True`） |
| 结论 | **PASS** |
| 证据 | `evidence/C1-memory-confirmed.json`、`evidence/C1-message-memoryrefs.json` |

### C-2 同 topicKey 冲突 → CONFLICT_PENDING

| 项 | 内容 |
|---|---|
| 输入 | 用**同一 topicKey**（`aiagent.memtest.topic`）但**不同内容**再建：`{"…","contentText":"我最喜欢的备忘标签其实是「月夜喵」（与旧值冲突）","confirmed":true}` |
| 实际观察 | `HTTP 201`，`memoryId=mem_2e9233b5a81849ff97d49a1a2a816228`，**`status=CONFLICT_PENDING`**（未自动覆盖旧值） |
| 附加 | 随后再提问，`memoryRefs` **不含**该冲突条目（`contains → False`），只有原 CONFIRMED 记忆被注入 —— 冲突项不会污染提示词 |
| 结论 | **PASS**（符合 `AI-03-06 §2` 冲突检测） |
| 证据 | `evidence/C2-memory-conflict-pending.json`、`evidence/C2-conflict-not-injected.json` |

### C-3 撤销后 → 再提问 memoryRefs 不再含它

| 项 | 内容 |
|---|---|
| 输入 | `DELETE /api/v1/memories/mem_6b3fa735667945dfa25d1e8f41e03514?expectedVersion=1` → 再提问 `"撤销后再问一次：我最喜欢的备忘标签是什么？"` |
| 实际观察 | 撤销：`HTTP 204`；列表确认 `status=REVOKED`、`version=2`、`allowExternalSend=false`<br>再提问：`memoryRefs=[mem_a113a4…, mem_717f4b…, mem_60dc8e…]`，**目标记忆已不出现**（`contains → False`） |
| 结论 | **PASS**（撤销即时阻断，无缓存延迟） |
| 证据 | `evidence/C3-revoked-list.json`、`evidence/C3-revoked-not-injected.json` |

> **调用侧注意（非缺陷）**：`DELETE` 必须带 `expectedVersion`，且**缺失时后端返回 400 `VALIDATION_ERROR: expectedVersion 不能为空`**（不是静默放行）。这与 OpenAPI「required=true」一致；但与上轮 api 审查把「required=true 放宽为可选」列为偏差的结论**不完全一致** —— 实际实现是「参数可选声明，但 service 强制校验」，效果等价于必填。建议主控在 api 审查结论里更正 #5 的表述。

### C-4 追加：外发门禁（allowExternalSend）—— **NOT_TESTED**

| 项 | 内容 |
|---|---|
| 输入 | 建一条 `allowExternalSend=false` 的 CONFIRMED 记忆（`mem_5eef0238…`），在 **Mock** 模型下提问 |
| 实际观察 | 该记忆**仍被注入**（`contains → True`），`modelSnapshot.mock=true` |
| 判定 | **这是设计使然，不是缺陷**：`AI-03-06 §2` 的外发门禁仅对**外部非本地端点**生效（`AC-MEM-005`），Mock 属本地确定性模型，注入不受该门禁约束 |
| 因此 | 「外部模型下 allowExternalSend=false 不被注入」**未能验证** → **NOT_TESTED**（环境无可用外部模型，见 D 组） |
| 证据 | `evidence/C4-external-gate-mock.json` |

---

## 5. D 组：Mock vs 真实模型

### D-1 本次全程使用 DeterministicMockProvider（is_mock=1）—— 已证实

| 项 | 内容 |
|---|---|
| 输入 | `GET /api/v1/providers`（alice / bob）；查看消息快照 `modelSnapshot` |
| 实际观察 | alice 3 个 provider **全部** `isMock=true`、`baseUrl="mock://deterministic"`、`maskedKey="MOCK_NO_KEY"`；bob 1 个同样为 Mock<br>消息快照：`{"mock":true,"model":"mock-xiaozhai-v1","providerId":"prv_alice_mock","providerName":"Deterministic Mock Provider","mode":"QA"}`<br>Agent 规划事件：`plan.updated.model="mock-xiaozhai-v1"` |
| 结论 | **PASS（Mock 标记确凿）**：A/B/C 三组的**文本生成内容**均来自 `DeterministicMockProvider`，`is_mock=1` |
| 证据 | `evidence/prov.json`、`evidence/A4-message-snapshot.json`、`evidence/B2-task-events.json` |

> **重要区分**：Mock 只决定「模型文本怎么来」。RAG 检索、审批、授权、核验、记忆过滤这些**业务逻辑是真实执行的（真 SQL、真写库、真重读）**，不是 Mock 出来的。所以 A2/A5/B3/B4/C1~C3 的结论有效，不因 Mock 打折。

### D-2 真实模型测试 —— **NOT_TESTED（未执行）**

| 项 | 内容 |
|---|---|
| 是否有可用真实 Key | **没有**。`application*.yml` 内无 `api-key / openai / deepseek / sk-` 配置；`GET /providers` 无任何非 Mock 供应商；库中 `sys_secret_vault` 无真实凭据（用户可见范围内） |
| 是否尝试过 | 是。为验证真实链路，试建 2 个真实 provider，**均被出站安全策略阻断**（属预期正确行为）：<br>· `baseUrl=http://127.0.0.1:8080` → `HTTP 400 {"code":"OUTBOUND_URL_BLOCKED","message":"禁止访问回环、保留或内网地址: 127.0.0.1"}`<br>· `baseUrl=http://169.254.169.254` → `HTTP 400 {"code":"OUTBOUND_URL_BLOCKED","message":"禁止访问回环、保留或内网地址: 169.254.169.254"}` |
| 是否做了真实模型调用 | **没有。未执行任何真实模型调用（0 次）**。严格遵守「≤3 次调用、受控数据、不循环」预算，但因为连凭据都没有，一次都没发 |
| 结论 | **NOT_TESTED —— 未执行真实模型测试，不伪称已测** |
| 证据 | `evidence/prov_real_resp.json`、`evidence/prov_meta_resp.json`、`evidence/prov.json` |

> 结论表述（可直接引用）：「本次验证**全部在 DeterministicMockProvider（is_mock=1）下完成**；**未执行任何真实模型调用**，原因是环境中不存在可用的真实供应商凭据（所有 provider 均为 mock://，且 SSRF 策略正确阻断了内网/元数据地址）。因此『真实供应商下的流式输出、鉴权失败分类、Token 计费、allowExternalSend 外发门禁』**均未验证**。」

---

## 6. 缺陷 / 风险清单

| # | 现象 | 严重度 | 复现步骤 | 涉及位置 | 判定 |
|---|---|---|---|---|---|
| 1 | 审批被拒绝时，审计里 `kb.create_note` 出现**两条**记录（`DENY` + `ERROR`），语义重复、ERROR 易被误读为系统异常 | 低 | 建写任务 → `POST /auth/approvals/{id}/decision {"decision":"REJECTED"}` → 查 `GET /sys/audit-events` | `agent/service/AgentRuntimeService.java` 的 `failStep`（通用 ERROR 审计）与审批拒绝分支的 DENY 审计叠加 | **已修复（coordinator m33）**：`failStep` 现为 `if (!"APPROVAL_REJECTED".equals(errorCode)) { audit(…ERROR…) }`（当前源码 L938-943），APPROVAL_REJECTED 时不再叠加 ERROR。**静态核对**，未复跑（按 m33「不用再跑测试」） |
| 2 | 派单/可能的规格写「`step.dispatched` 在 `approval.required` 之前」，实际实现是**审批消费后**才 dispatched | 低（偏规格澄清） | 见 B-2/B-3 | 事件顺序：`approval.required → approval.consumed → step.dispatched` | **实际更安全**，建议修订规格文档而非改代码 |
| 3 | 用**标题词**检索不到 Agent 产物（只有正文词可搜） | 信息 | `POST /kb/search {"query":"Mock Agent"}` → 不命中产物；换 `"自动笔记"` 命中 | `kb_chunk` 仅索引 `chunk_text`，不含标题 | 设计如此（`AI-03-05 §1`），非缺陷；需在文档/前端提示「搜正文关键词」 |
| 4 | `DELETE /memories/{id}` 未带 `expectedVersion` 时返回 400「expectedVersion 不能为空」，但接口声明 `required=false` | 信息 | `DELETE /api/v1/memories/{id}`（不带参数）→ 400 | `MemoryController` 声明可选 + `MemoryService.revoke` 强制非空 | 行为正确（等价必填），**建议 api 审查更正对 #5 的定性** |
| 5 | Mock 下 `allowExternalSend=false` 的记忆仍被注入 | 无（设计） | 见 C-4 | `ChatService` 传 `requireExternalAllowed = !resolved.mock()` | 设计使然（`AC-MEM-005` 仅约束外部端点），非缺陷 |

**未发现**：静默放行无授权写操作、审批后可重复消费、删除文档后仍可搜、撤销记忆仍被注入、任务假成功（verified 造假）—— 这几条红线**全部守住**。

---

## 7. 复跑方式（任何人可重放）

```powershell
# 1) 登录取 token
$tok = (Invoke-RestMethod -Uri 'http://127.0.0.1:8080/api/v1/auth/login' -Method Post `
  -ContentType 'application/json' -Body '{"username":"demo_alice","password":"Password123!"}').accessToken

# 2) 建文档 → 检索（UTF-8 文件避免中文被 ANSI 化）
curl.exe -s -X POST 'http://127.0.0.1:8080/api/v1/kb/documents' -H "Authorization: Bearer $tok" `
  -H 'Content-Type: application/json; charset=utf-8' --data-binary "@doc_body.json"

# 3) 订阅 SSE（脚本会输出 frames 并落盘）
node docs/implementation-review/ai-agent/scripts/sse-probe.mjs `
  "http://127.0.0.1:8080/api/v1/chat/streams/<messageId>" $tok 45000 out.json

# 4) 任务全链路
curl.exe -s -X POST 'http://127.0.0.1:8080/api/v1/tasks/runs' -H "Authorization: Bearer $tok" `
  -H 'Content-Type: application/json' --data-binary "@run_body.json"
node docs/implementation-review/ai-agent/scripts/sse-probe.mjs `
  "http://127.0.0.1:8080/api/v1/tasks/runs/<taskRunId>/events" $tok 60000 task-events.json
```

---

## 8. 未执行项汇总（诚实清单）

| 项 | 原因 | 结论 |
|---|---|---|
| B-8 审批指纹篡改（运行时） | 构造需直接改 `auth_approval.canonical_params_hash` 或 `agent_step.args_json`，违反「禁止改库」 | **NOT_TESTED**（有单测 + 代码路径静态证据） |
| C-4 外部模型下 allowExternalSend 门禁 | 无可用外部 provider（无 Key；内网地址被 SSRF 正确拦截） | **NOT_TESTED**（Mock 下门禁不触发属设计） |
| D-2 真实模型调用（流式、鉴权失败、计费、取消） | 同上，无真实凭据 | **NOT_TESTED（0 次调用）** |

> **Coordinator 裁定（m33）**：B-8 **不允许**以受控改库补跑，保持 NOT_TESTED，以单测 + 代码路径 + 已测的「审批单只能消费一次 409」为证据；C-4 维持设计使然的说明；D-2 如实申报未测。
> 三项的**逐条补偿证据与答辩口径**见 §10。

---

## 9. 数据清理声明

验证过程创建并已处理的测试数据：

- 临时文档 `doc_e60882bee49549a6bd522218ba95bfc1`（RAG 测试）→ **已删除**（正是 A-5 用例）
- 临时记忆 `mem_6b3fa735…`（C1/C3 用）、`mem_2e9233b5…`（C2 冲突）、`mem_5eef0238…`（C4 门禁）→ 均**已撤销（REVOKED）**，未物删，可追溯
- 任务 `tsk_09b2e…`（SUCCEEDED）、`tsk_97acb9…`（FAILED）、`tsk_36423d…`（WAITING_CLARIFICATION，仍挂起，可后续补授权演示）、`tsk_3b5e7d…`（tamper 场景，已 **CANCEL** 避免留下 PENDING 审批单）
- 未改动任何表结构、未删除他人数据

---

## 10. NOT_TESTED 说明与补偿证据

> 本节目的：把 3 项 `NOT_TESTED` 讲清楚「为什么不测」「靠什么兜底」，避免答辩时被误当成缺口。
> Coordinator 裁定（m33）：**B-8 不允许改库**，以单测 + 代码路径 + 已测的「审批单只能消费一次」为证据；C-4 属设计使然；D-2 如实说明。
>
> **行号口径**：本节行号以 **2026-12-07 17:07 的源码快照**为准（同轮 coordinator 正在改 `failStep`，文件可能继续变动）。若行号位移，请以**方法名 + 代码片段**为锚点检索：`resumeWithApproval` / `verifyAndConsumeApproval` / `composePromptContext` / `validateAndNormalize`。

### 10.1 B-8 审批指纹篡改（运行时未测）

**为什么没测**

要构造「审批单已批准、但待执行参数/指纹被篡改」的场景，必须直接执行 `UPDATE auth_approval SET canonical_params_hash=…` 或 `UPDATE agent_step SET args_json=…`。派单硬约束「**禁止改库**」，Coordinator 在 m33 也明确**不允许**用受控改库来补这条证据，因此运行时未测，保持 `NOT_TESTED`。

**补偿证据 A｜代码路径：审批后执行前会重算指纹并 CAS 消费**

| 环节 | 位置 | 行为 |
|---|---|---|
| 重算当前参数指纹 | `agent/service/AgentRuntimeService.java:449` | `String recomputed = ApprovalFingerprint.compute(objectMapper, actionType, targetId, targetVersion, args)` |
| 与审批单存储值比对 | `agent/service/AgentRuntimeService.java:451` | `!approval.getCanonicalParamsHash().equals(recomputed)` → 进入拒绝分支 |
| 篡改即失败 + 发事件 | `AgentRuntimeService.java:452,454` | `failStep(…, "APPROVAL_MISMATCH", …)` + append 事件 `approval.mismatch`（带 `expectedHash` / `actualHash`） |
| 审计 DENY | `AgentRuntimeService.java:458` | `audit(run, step, "DENY", "APPROVAL_MISMATCH", …)` |
| 二次校验（授权端口） | `auth/service/AuthzPortImpl.java:81-108` | 依次校验：非空 → APPROVED 且未消费(91) → 未过期(94) → actionType(98) → targetId(101) → targetVersion(104) → **canonicalParamsHash(106-108)**，任一不符抛 `APPROVAL_MISMATCH` |
| 原子消费（CAS） | `AuthzPortImpl.java:114,117` | 条件更新置 `CONSUMED`；并发消费冲突同样抛 `APPROVAL_MISMATCH` |

结论：**「批准后参数被改」在代码层面无任何路径可以执行成功**——重算值必然与存储指纹不同，在执行工具（`executeStep`）之前就被 `failStep` 拦下。

**补偿证据 B｜单测断言（`mvn -o test` 已绿，18~24 项中含这些）**

| 用例 | 文件:行号 | 断言 |
|---|---|---|
| 篡改 paramsHash 被拒 | `core/AuthzPortImplTest.java:112-116` `tamperedParamsHashIsRejected` | `assertEquals(ErrorCode.APPROVAL_MISMATCH, ex.getErrorCode())` |
| targetVersion 漂移被拒 | `AuthzPortImplTest.java:120-124` `targetVersionDriftIsRejected` | 同上 |
| 未批准的审批不能消费 | `AuthzPortImplTest.java:128-132` `pendingApprovalCannotBeConsumed` | 同上 |
| 五元组全匹配才消费成功 | `AuthzPortImplTest.java:104-110` `approvalMatchingAllFiveFieldsIsConsumed` | 正例对照 |
| 指纹对键顺序不敏感且为 64 位 | `agent/AgentApprovalFingerprintTest.java:35-46` | `assertEquals(hash1, hash2)` + `assertEquals(64, hash1.length())` |
| 正文/目标/动作/版本任一篡改指纹必变 | `AgentApprovalFingerprintTest.java:51-67` | 4 个 `assertNotEquals(baseline, tamperedXxx)` |

**补偿证据 C｜我自己在运行时**已经**测到的相邻证据**（这两条是真实跑出来的，不是推断）

1. **B-3**：`approval.consumed` 事件里的 `canonicalParamsHash` 与审批单存储值**逐字符一致**（`5c4b7c3e650876fed3bf348c59983f9e4fd983160371b35ec45b42886a419b84`）→ 证明「正常路径下重算值与存入值相同」这条链路是活的，因此「不相等即拒绝」的比对分支才有意义。
2. **B-6**：对已 `CONSUMED` 的审批单再次裁决 → **`409 APPROVAL_MISMATCH`「审批单已被裁决或已失效」** → 证明「一次性消费 + 状态前置校验」在运行时真的生效。

**答辩口径（可直接照念）**

> 「指纹篡改的运行时复现需要在数据库里改 `canonical_params_hash`，我们约定验证过程不改库，所以这条标 NOT_TESTED。但它有三重兜底：① 代码里批准后会用**当前参数**重算指纹再比对，不等就 `APPROVAL_MISMATCH` 并拒绝执行（`AgentRuntimeService:449-458`）；② 授权端口 `AuthzPortImpl` 会再校验一次五元组并做 CAS 消费（`:81-117`）；③ 单测 `AuthzPortImplTest` 有 3 条 `APPROVAL_MISMATCH` 断言、`AgentApprovalFingerprintTest` 有 4 条篡改必变断言。另外我们在运行时实测到『审批单重复消费返回 409』和『正常消费的指纹与审批单完全一致』，这两个相邻证据也说明这条防线是通的。」

---

### 10.2 C-4 外部模型下 allowExternalSend 门禁（运行时未测）

**为什么没测**

该门禁按设计**只对「外部非本地端点」生效**（`AI-03-06 §2` / `AC-MEM-005`）。本次环境**没有任何真实外部 provider**（见 10.3），所有请求都走 `mock://deterministic`，因此 `requireExternalAllowed` 恒为 `false`，无法触发过滤分支。

**补偿证据｜代码路径（分支是显式的，不是隐式推断）**

| 环节 | 位置 | 行为 |
|---|---|---|
| 判断「是否外部模型」并传参 | `chat/service/ChatService.java:104-105` | `memoryService.composePromptContext(ownerId, assistantMessageId, content, !resolved.mock(), 5)` —— **Mock 时传 `false`** |
| Mock 判定来源 | `provider/service/ProviderService.java:340-341` | `resolved.mock()` 返回 `config.getIsMock()` |
| 门禁过滤本体 | `memory/service/MemoryService.java:277-280` | `if (requireExternalAllowed && !TRUE.equals(row.getAllowExternalSend())) continue;` —— **仅在外部模型时跳过未授权外发的记忆** |
| 硬过滤（状态/有效期） | `MemoryService.java:267-273` | `status='CONFIRMED'` + `valid_to` 空或未过期，与模型类型无关，恒生效 |

**已实测的对照事实（证明分支确实按 mock 走向 `false`）**

- `evidence/C4-external-gate-mock.json`：`allowExternalSend=false` 的 CONFIRMED 记忆在 **Mock** 下**仍被注入**，同一条消息 `modelSnapshot.mock=true`。
- 这个「被注入」的结果本身**正是 `requireExternalAllowed=false` 分支被执行**的证据；若它错误地传了 `true`，该记忆就会被跳过（可见结果会不同）。

**答辩口径**

> 「外发门禁我们验证了**分支逻辑**：Mock 是本地的，按设计不该受外发限制，实测确实照常注入；代码里门禁条件是 `requireExternalAllowed && !allowExternalSend`，而 `requireExternalAllowed = !resolved.mock()`。真正『外部模型下必须显式允许才外发』这段，因为环境没有真实外部 provider，标 NOT_TESTED，不做虚假宣称。」

---

### 10.3 D-2 真实模型调用（未执行，0 次）

**为什么没测（三条硬事实，全部可查）**

1. **无凭据**：`application*.yml` 中检索 `api-key / apiKey / openai / deepseek / sk-` **零命中**；`GET /providers` 下 alice 3 个、bob 1 个 provider **全部** `isMock=true`、`baseUrl="mock://deterministic"`、`maskedKey="MOCK_NO_KEY"`。
2. **无默认真实供应商**：`ProviderService.resolve`（`:214-233`）在没有指定 provider 时走 `findFirstOrCreateDefaultMock`（`:267-282`）**自动补一条 Mock**，保证「零配置也能演示对话」——即系统设计上就不会在无凭据时偷偷发真实请求。
3. **主动尝试即被出站安全策略拦截**（运行时实测，非推断）：`evidence/prov_real_resp.json` / `evidence/prov_meta_resp.json`
   - `POST /providers {baseUrl:"http://127.0.0.1:8080"}` → `400 {"code":"OUTBOUND_URL_BLOCKED","message":"禁止访问回环、保留或内网地址: 127.0.0.1"}`
   - `POST /providers {baseUrl:"http://169.254.169.254"}` → `400 {"code":"OUTBOUND_URL_BLOCKED", …: 169.254.169.254}`
   - 校验实现：`kernel/security/OutboundUrlValidator.java:30-69`（协议/主机名/回环/保留段）、`:90-100`（回环、站点本地、CGNAT、`169.254.0.0/16` 元数据段）

**因此以下能力均未验证（不得声称已测）**

| 能力 | 状态 |
|---|---|
| 真实 OpenAI 兼容端点的流式输出（首字延迟/分片合并） | **NOT_TESTED** |
| `401/403 → PROV_AUTH_FAILED`、`429 → PROV_RATE_LIMITED`、5xx/超时分类与退避重试 | **NOT_TESTED** |
| 真实 Token 计费（`prompt/completion tokens` 是否 `estimated=false`） | **NOT_TESTED** |
| 外部模型下 `allowExternalSend` 外发门禁（与 10.2 同） | **NOT_TESTED** |
| 真实模型下的工具调用拼装（`finish_reason=tool_calls`） | **NOT_TESTED** |

**答辩口径**

> 「本次全部验证在 `DeterministicMockProvider`（`is_mock=1`）下完成，**真实模型调用 0 次**。原因是环境里没有任何真实 API Key，而且我们尝试配置真实端点时被 SSRF 策略正确拦下（回环和元数据地址都返回 `OUTBOUND_URL_BLOCKED`）。所以『Mock 与真实模型的差异项』我们**不宣称已测**。但要强调：Mock 只决定文本怎么生成，**RAG 检索、审批、授权、重读核验、记忆过滤走的都是真 SQL、真写库、真读回**，这部分结论不受 Mock 影响。」

---

### 10.4 三项 NOT_TESTED 一页速查（答辩备用）

| 编号 | 项目 | 未测原因（一句话） | 主要补偿证据 | 可对外结论 |
|---|---|---|---|---|
| **B-8** | 审批指纹篡改（运行时） | 构造需改库，已约定不允许改库 | 代码 `AgentRuntimeService:449-458` + `AuthzPortImpl:81-117`；单测 `AuthzPortImplTest:112/120/128`、`AgentApprovalFingerprintTest:35-67`；运行时相邻证据 B-3（指纹一致）、B-6（重复消费 409） | 防线在代码与单测层面成立；运行时未篡改验证 |
| **C-4** | 外部模型下外发门禁 | 环境无外部 provider，门禁分支不触发 | 代码 `ChatService:104-105` → `MemoryService:277-280`；实测 Mock 下 `allowExternalSend=false` 仍注入（证明走的是 `false` 分支） | 分支逻辑已验证；外部场景未验证 |
| **D-2** | 真实模型调用 | 无真实凭据，0 次调用 | `ProviderService:214-233/267-282`（无凭据自动回退 Mock）；SSRF 实测拦截 `evidence/prov_*.json`；`OutboundUrlValidator:30-100` | 明确未测，不做虚假宣称 |

> 三项均不影响 A/B/C 的 16 项 PASS 结论：那 16 项全部是**真实 HTTP + 真 SQL + 真实事件流**观察到的结果。

---

**报告结论**：A/B/C 共 13 项核心用例 **PASS 13 / FAIL 0**，追加 6 项中 PASS 3、NOT_TESTED 3。P0 的 RAG 带出处、Agent 审批写操作+重读核验、长期记忆注入/冲突/撤销三条主线**在真实运行环境中成立**。D 组明确：**全程 Mock（is_mock=1），未执行任何真实模型测试**。3 项 NOT_TESTED 的成因与补偿证据见 §10。