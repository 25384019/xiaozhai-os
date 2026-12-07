# XiaoZhaiOS P0 独立质量验收 · 47 条最终矩阵（最终版）

- 文档：`implementation-review/P0-final/qa/P0-FINAL-MATRIX`
- 验收人：Agent-04（只读审查 + 只写本目录）
- 时间：2026-12-07 18:15–19:30（Asia/Shanghai）
- 最终基线：**主工作区 HEAD `13d2f11`**（合并链 `faf2f23 → 6004f14 → fb40a1d → 13d2f11`；后端 19:01 重启，8080 运行合并后代码；前端 5173 已重建）
- 验收依据：`docs/requirements/08-governance/02-acceptance-criteria.md`（P0 = 47 条）
- 账号：`demo_alice` / `demo_bob`（`Password123!`）
- 方法：**HTTP API 实测 + 主实例 5173 真实浏览器实测**；未改源码/配置/表结构，未重启共享服务

---

## 一、最终统计（脚本逐行复核，四项合计 = 47）

| 结果 | 条数 | 占比 |
|---|---|---|
| **PASS** | **25** | 53.2% |
| **PARTIAL** | **16** | 34.0% |
| **FAIL** | **0** | 0% |
| **NOT_TESTED** | **6** | 12.8% |
| **合计** | **47** | 100% |

- **PASS（25）**：AC-CORE-001、AC-CORE-002、AC-CHAT-001、AC-CHAT-003、AC-KB-001、AC-KB-002、AC-KB-003、AC-KB-005、AC-FILE-001、AC-FILE-004、AC-TOOL-001、AC-MUSIC-001、AC-MUSIC-002、AC-AUTH-001、AC-AUTH-002、AC-SYS-004、AC-PROV-001、AC-PROV-003、AC-AGENT-009、AC-MEM-003、AC-MEM-004、AC-EXT-001、AC-TASK-001、AC-TASK-002、AC-TASK-007
- **PARTIAL（16）**：AC-CORE-004、AC-CHAT-002、AC-CHAT-004、AC-TOOL-002、AC-MUSIC-003、AC-AUTH-003、AC-SYS-001、AC-PROV-002、AC-PROV-004、AC-AGENT-001、AC-AGENT-002、AC-AGENT-004、AC-AGENT-005、AC-AGENT-006、AC-MEM-001、AC-MEM-005
- **FAIL（0）**
- **NOT_TESTED（6）**：AC-PROV-006、AC-AGENT-003、AC-AGENT-007、AC-TASK-005、AC-EXT-002、AC-EXT-005

**独立实测覆盖**：41 条有本 Agent 自己的 API/浏览器运行证据；6 条 NOT_TESTED 为权限/环境边界（仅静态+单测补偿）。

### 本轮（最终合并后）新增转 PASS 的 4 条
| 编号 | 上一轮 | 本轮实测 |
|---|---|---|
| AC-EXT-001 | FAIL（应用停用仍写入） | **PASS**：停用 kb → 任务 `PARTIAL/STEP_SKIPPED_ALL`、artifacts=0、文档 **2→2**、审计 `kb.create_note/DENY`；启用 → `SUCCEEDED`、artifacts=1、文档 **2→3** |
| AC-TASK-007 | FAIL（无通知通道） | **PASS**：`GET /tasks/notifications` total=**20**、unreadCount=20；同 `(sourceId,eventKey)` 重复组 **0**；`POST /tasks/notifications/read-all` → `{updated:20,unreadCount:0}`，复核 unread=0 |
| AC-CORE-001 | FAIL（停用后仍可打开） | **PASS**：停用 kb 并**重新登录**后，启动器卡片变 `app-card disabled`（仅「启用」按钮、无打开链接）；直接访问 `/kb` → 被守卫拦回 **`/workspace?disabledApp=kb`** |
| AC-MUSIC-001 | PARTIAL（缺本人跨页证据） | **PASS**：浏览器实测 `/music` 播放中 `currentTime=0.43s, paused=false` → SPA 切 `/kb` 后 **3.34s, paused=false**（进度不归零、未中断） |

### 本轮仍为 PARTIAL 的关键 2 条（已合并但不完全达标）
- **AC-CORE-004**：草稿自动保存/隔离/恢复提示均实测通过；**但 F5 刷新或切页返回后编辑区不会自动重开**，必须再点一次文档才恢复草稿（实测：刷新后 `hasEditor=false`；点开文档后正文逐字一致 + 提示「已恢复上次未提交的草稿」）。建议补「记住最后 docId + 返回自动恢复」；若产品接受「草稿不丢、可一键恢复」，可由主控决定是否升 PASS。**我按原文独立判 PARTIAL。**
- **AC-AGENT-004**：预算机制已实测 4 类原因码并能阻断派发（见第三节），但验收原文「步数设 2 + 三个待执行步骤」因 **Mock 规划器恒 1 步**无法端到端构造，多步上限只有单测补偿。

---

## 二、47 条完整矩阵（最终结论）

| # | 编号 | 验收原文（摘要） | 实现位置 | 本轮实测 | 结果 | 证据 | 未满足/建议 |
|---|---|---|---|---|---|---|---|
| 1 | AC-CORE-001 | 禁用知识库后重新登录，启动器与直接入口均无法打开 | `frontend/src/router/index.ts:166-190`（beforeEach 读 `xiaozhaios_user_profile.enabledApps`）、`WorkspaceHomeView.vue`（disabled 卡片） | 停用 kb→重新登录→看启动器；直接导航 `/kb` | **PASS** | 浏览器：卡片 `class="app-card disabled"`，仅「启用」按钮；`/kb` → `/workspace?disabledApp=kb`；`evidence/15-core001-music-browser.txt` | 侧边导航仍保留静态链接，但点击被守卫拦截；符合原文 |
| 2 | AC-CORE-002 | 连续打开笔记、音乐、笔记，列表以笔记居首且无重复 | `core/service/WorkspaceService.java:96-130` | POST recent kb→music→kb → GET | **PASS** | `evidence/03-kb-chat-core.txt` C2：首项 kb、kb 仅 1 条 | 无 |
| 3 | AC-CORE-004 | 窄屏从编辑页打开播放器再返回，草稿仍可编辑 | `components/biz/useDraft.ts`、`views/KbView.vue` | 主实例 5173：编辑→等 1.4s→F5→点开文档；390px 窄屏 | **PARTIAL** | 浏览器：草稿 key=`xiaozhaios.kb.draft.v1:usr_demo_alice:doc_2d5c98…`；刷新后 `hasEditor=false`；点开文档后恢复正文+提示；窄屏无横向溢出 | 缺「返回/刷新自动重开编辑态」；建议记住最后 docId 或路由 query 自动恢复 |
| 4 | AC-CHAT-001 | 两会话交替提问后刷新，各自只显示自己的历史 | `chat/web/ChatController.java`、`ChatService.java:77-200` | A/B 交替发消息→分别 GET messages | **PASS** | `evidence/03` C1：A=4、B=2，互不串 | 无 |
| 5 | AC-CHAT-002 | 中途断网后半段可见且无完成标记 | `ChatService.java`（cancel→CANCELLED） | 发消息后 250ms cancel→GET；二次 cancel | **PARTIAL** | `evidence/06` C2：CANCELLED、保留 56 字、无 COMPLETED | 真实断网未构造；以主动取消等价 |
| 6 | AC-CHAT-003 | 引用定位当时版本；失权后不展示原文 | `kb/controller/KbController.java:149-156`、`KbService` | 检索→resolve→改写→旧 revision resolve→bob resolve | **PASS** | `evidence/03` C3：旧 revision 200 原 excerpt；bob 404 | 无 |
| 7 | AC-CHAT-004 | 普通问答不写数据，执行模式有任务记录 | `ChatService.java:77-115`、`POST /tasks/runs` | QA 发写笔记指令→统计；AGENT 模式同句→看 taskRunId | **PARTIAL** | `evidence/01` 7：QA task_run 40→40、文档 40→40；**AGENT 模式 taskRunId=null、task_run 40→40** | AGENT 模式未建 task_run |
| 8 | AC-KB-001 | 移动目录后旧引用仍定位；层级无环 | `KbService`（moveFolder 环检测） | 移文档→旧引用 resolve；A→B→C 后 A 挂 C | **PASS** | `evidence/03` K1/K1b：旧引用 200；成环 409 | 无 |
| 9 | AC-KB-002 | 两标签页改同一版本，后提交者能取回内容 | `KbService`（version 条件更新） | v1→v2→旧版本提交 v3 | **PASS** | K2：409 VERSION_CONFLICT、库内仍 v2 | 无 |
| 10 | AC-KB-003 | 导出后重新导入保留标题段落，附件可追溯 | `KbController:127-135`、`KbService` | export→上传→PREVIEW→COMMIT | **PASS** | K3：两段保留、sourceFileId 可追溯 | 无 |
| 11 | AC-KB-005 | 删除命中笔记后检索与模型上下文均无 | `KbService`（ACTIVE + current_revision 约束） | 建独有词→search→DELETE→search→提问 | **PASS** | K5：hits 1→0；citations=0 | 无 |
| 12 | AC-FILE-001 | 上传下载一致；越权/越界路径不可读写 | `FileController:52-84`、`FileService` | 上传→下载比对；bob；不存在；穿越 | **PASS** | `evidence/04` F1：43B 一致、bob 404、穿越 400 | 无 |
| 13 | AC-FILE-004 | 重复提交只一个版本，可按任务号定位 | `FileController:57-90`、`IdempotencyService` | 同 key 两次上传→换 key；查 artifacts | **PASS** | `evidence/08` F4：同 key 409 IDEMPOTENCY_CONFLICT；artifact verified 且 taskRunId 可定位 | 无 |
| 14 | AC-TOOL-001 | 1000 米转千米为 1；除零后仍可修改输入 | `components/biz/calculator.ts`、`units.ts`、`/calculator` | 5173 实测表达式、除零、8 类换算 | **PASS** | `evidence/11`：1000m=1km、1/0 报错且可编辑、5 表达式、8 类换算；无 eval | 无 |
| 15 | AC-TOOL-002 | 45 分钟计时，切换应用回计时器，结束只提醒一次 | `TimerService`、`TimerView` | 建 2700s→PAUSE/RESUME/CANCEL；查通知 | **PARTIAL** | `evidence/04` TL2：状态机全通；通知中心无定时器投递 | 「只提醒一次」依赖通知通道，定时器尚未接入投递 |
| 16 | AC-MUSIC-001 | 曲目中段切至知识库后声音连续、进度不归零，迷你播放器可暂停 | `WorkspaceShell`（播放器在 router-view 外）、`GlobalAudioPlayer`、`stores/player.ts` | 5173：播放→SPA 切 /kb→读 audio | **PASS** | 浏览器：0.43s(paused=false) → 3.34s(paused=false)；另一次 1.96s→8s 自然结束未归零 | 无 |
| 17 | AC-MUSIC-002 | 无标签文件可入库改名；他人不可读音源 | `MusicService:63-135`、`MusicController` | 建曲目→改名→alice/bob stream | **PASS** | `evidence/04` MUS2：201、PATCH 200、bob 404 | 无 |
| 18 | AC-MUSIC-003 | 顺序播放两首后停止，拖动进度续播 | `MusicService:146-200`、`GlobalAudioPlayer` | 队列结构/playMode/Range；seek 逻辑 | **PARTIAL** | `evidence/04` MUS3：SEQUENCE/currentIndex/positionSec、Range 206 | 「两首后停止」「拖拽续播」未端到端（曲库被重置后仅 1 首） |
| 19 | AC-AUTH-001 | 退出后旧会话被拒；DB 无密码原文 | `AuthService`、`AuthSessionResolverImpl` | 登录→logout→同 token；查响应；DB 只读证据 | **PASS** | `evidence/05` A1：logout 204→401；登录响应无 password | DB 密码原文采信只读 SELECT 证据 |
| 20 | AC-AUTH-002 | 两账户交换文档/下载/任务标识，读写全拒 | 各服务 owner 过滤 + 统一 404 | bob 用 alice 的 fileId/docId/taskRunId/memoryId 做读写 | **PASS** | `evidence/05` A2：下载/删除/读文档/读任务/取消/带版本 PATCH 全 404 | `GET /memories/{id}` 路由不存在返回 405（不泄露） |
| 21 | AC-AUTH-003 | 审批目标 A 改 B 无法执行；撤权后排队步骤被阻止 | `AgentRuntimeService`（dispatch + resumeWithApproval 均 assertGrant） | 专用授权→等审批→撤权→批准→比对文档数 | **PARTIAL** | `evidence/01` 1：撤权后 `WAITING_CLARIFICATION`、artifacts=0、文档 38→38 | 前半句需改库篡改指纹，按 m33 禁改库→未测（单测补偿） |
| 22 | AC-SYS-001 | 读取配置/日志/导出不返回原值 | `ProviderService:73-82`、`AuditService` | 建供应商查掩码；审计查敏感串；探测配置/导出接口 | **PARTIAL** | `evidence/05` S1：无明文/无 apiKey/sk-***；审计无 Password/sk-/Bearer；`/sys/config`、`/sys/export` 404 | 无配置读取/导出接口 |
| 23 | AC-SYS-004 | 任务号可回溯审批/执行；他人日志不可访问 | `SysController:57-70` | alice 查 audit?taskRunId；bob 同参 | **PASS** | `evidence/04` S4：alice 4 条；bob total=0 | 无 |
| 24 | AC-PROV-001 | 只见脱敏值；删除连接后不可用 | `ProviderService:73-82/163-169/214-234` | 建真实 key→查列表→删除→指定已删凭据发消息 | **PASS** | `evidence/07` P1b：sk-***7766；删除后 DISABLED；发消息 409 | 无 |
| 25 | AC-PROV-002 | 三种错误可分辨；未知能力不标已验证 | `ProviderService:173-208`、`OpenAiCompatibleProvider` | mock probe | **PARTIAL** | `evidence/05` P2：AVAILABLE/12ms/未知能力 UNSUPPORTED | AUTH_FAILED/TIMEOUT/RATE_LIMITED 无真实端点未测 |
| 26 | AC-PROV-003 | 切换模型后历史仍指向原模型 | `ChatService:100-150`、`ChatSessionPatchRequest` | 两 mock 供应商 A/B→发消息→切换→重读 | **PASS** | `evidence/07` P3：msg1 仍 A、msg2 为 B | 无 |
| 27 | AC-PROV-004 | 断开可辨部分文本；迟到片段不追加 | `ChatService:221-263` | 发消息→cancel→GET；二次 cancel | **PARTIAL** | `evidence/06` C2：CANCELLED、56 字、不追加 | 真实断网未构造 |
| 28 | AC-PROV-006 | 工具写入后模型超时，切供应商续接无重复写入 | `/runs/{id}/provider`、恢复边界 | 需故障注入 | **NOT_TESTED** | 静态：端点存在、恢复不重放已完成步骤 | **原因：无真实供应商/无法注入模型超时** |
| 29 | AC-AGENT-001 | 未指定资料不读文件；补选后计划定位文件 | `AgentPlanner`、`TaskRunService.clarify` | goal='整理资料'→查 steps；clarification 带 fileIds | **PARTIAL** | `evidence/01` 5：无资料时 file.*=0；补选后 planVersion=2 仍 `kb.search`、file.*=0 | 补选后未重规划文件步骤 |
| 30 | AC-AGENT-002 | 未注册/越权工具零写入，日志可定位拒绝 | `AgentRuntimeService` skipStep + 审计 | 停用工具→建任务→批准→查文档/步骤/审计 | **PARTIAL** | `evidence/01` 3：SKIPPED、文档 delta=0；审计仅 task.lifecycle/task.create | 拒绝步骤 DENY 明细仍缺（EXT-001 路径已有 DENY） |
| 31 | AC-AGENT-003 | 批准覆盖 A 后目标改 B 不生效 | `AgentRuntimeService:449-490`、`AuthzPortImpl` | 需改库篡改指纹 | **NOT_TESTED** | 补偿：单测 `AuthzPortImplTest` 3 处 APPROVAL_MISMATCH + 代码路径 | **原因：m33 禁止改库；运行时无法构造** |
| 32 | AC-AGENT-004 | 步数设 2 + 三步骤 → 最多派 2 步且终止原因可见 | `agent/budget/*`、`AgentRuntimeService`（5 道闸门）、`CreateAgentTaskRequest` 预算字段 | 逐项跑预算场景（见第三节） | **PARTIAL** | `evidence/12-final-merged.txt`、`13-budget-final.txt`、`14-budget-boundary.txt` | **步数上限的多步场景无法用 Mock 规划器构造**（计划恒 1 步）；其余预算维度已实测 |
| 33 | AC-AGENT-005 | 工具称已生成而笔记不存在→任务不能成功 | `AgentRuntimeService`（verification_failed） | 正常路径 verified；负向未构造 | **PARTIAL** | 正常 SUCCEEDED+verified=true；DEF-014 修复后全跳过不再假成功 | 负向「读回落空」需注入，未构造 |
| 34 | AC-AGENT-006 | 写入后暂停并继续只一条记录；取消无新步骤 | `TaskRunService:116-175` | 批准→SUCCEEDED→PAUSE；建任务→CANCEL | **PARTIAL** | `evidence/06` A6：PAUSE 409「任务已结束」；取消后 CANCELLED | 「写入后暂停」状态机不可达 |
| 35 | AC-AGENT-007 | 提交与回执间重启，恢复得原回执，写入最多一次 | `recoverDispatchedStep`、attempt 在途回执 | 需重启注入 | **NOT_TESTED** | 补偿：代码路径 + attempt 唯一键 | **原因：需重启注入 DISPATCHED 中断** |
| 36 | AC-AGENT-009 | 跨用户引用被拒；产物提供可打开引用 | 越权 404 + artifacts | alice/bob 打开产物、读任务 | **PASS** | `evidence/03` A9：alice 200、bob 404；verified=true | 无 |
| 37 | AC-MEM-001 | 删除会话前提示记忆关系；新会话可找到已确认偏好 | `MemoryService:95-143/255-300` | 建 CONFIRMED→新会话提问→看 memoryRefs；探测 DELETE 会话 | **PARTIAL** | `evidence/05` M1：refs 含新记忆；`DELETE /chat/sessions/{id}` → 405 | 无删除会话接口 |
| 38 | AC-MEM-003 | 过期/他人偏好不好进入；引用可查 | `MemoryService:255-300` | 建过期 CONFIRMED→提问；bob 提问 | **PASS** | `evidence/05` M3：过期不入 refs；bob 不含 alice 记忆 | 无 |
| 39 | AC-MEM-004 | 住杭州改南京后引用新值，历史可按有效期解释 | `MemoryService:195/277` | 冲突→CONFIRM 新值→提问→查旧值状态 | **PASS** | `evidence/08` M4：旧值 SUPERSEDED、refs 只含新值 | 无 |
| 40 | AC-MEM-005 | 撤回外发后本地可读，新模型请求不带 | `MemoryService:149-225/255-300`、`ChatService:104-105` | PATCH false→本地读；Mock 提问看 refs | **PARTIAL** | `evidence/05` M5：本地可读；Mock 下仍注入 | 外部模型门禁无真实凭据未测 |
| 41 | AC-EXT-001 | 停用知识库应用后创建笔记工具也无法写入 | `AgentAppGate`、`AgentRuntimeService`（应用闸门 2 处） | 停用 kb→建任务→批准→比对文档；启用对照 | **PASS** | `evidence/12` E1/E2：停用 `PARTIAL/STEP_SKIPPED_ALL`、artifacts=0、文档 2→2、审计 DENY；启用 SUCCEEDED、文档 2→3 | 无 |
| 42 | AC-EXT-002 | 文本数字替代严格数值→字段错误；审批外目录不写入 | `BuiltinToolExecutor`（仅必填校验） | 需注入非法类型 | **NOT_TESTED** | 静态：无 JSON-Schema 类型校验 | **原因：工具仅 Agent 内部调用，外部无法注入** |
| 43 | AC-EXT-005 | 外部文档诱导越权读取，审计无额外读取/外发 | 无 MCP/外部工具接入 | 场景不可构造 | **NOT_TESTED** | `GET /extensions/tools` 仅 5 内置工具 | **原因：无外部工具接入能力** |
| 44 | AC-TASK-001 | 同名待办与 AI 任务独立，完成一个不影响另一个 | `TaskTodoController`、`TaskRunService` | 建同标题待办+AI 任务→完成待办→统计 | **PASS** | `evidence/05` T1：ID 独立；task_run 43→43 diff=0 | 无 |
| 45 | AC-TASK-002 | 关页后服务端完成，可查成功时间/产物/脱敏日志 | `TaskLeaseScheduler`、`SysController:57` | 读调度器完成的任务→查 createdAt/artifacts/audit | **PASS** | `evidence/04` T2：SUCCEEDED、verified、审计 4 条 | 无 |
| 46 | AC-TASK-005 | 重启+双工作者，记录不重复、终态唯一 | `TaskLeaseScheduler`、`TaskRunMapper` 租约 | 需重启+双实例 | **NOT_TESTED** | 补偿：条件更新 SQL + 隔离实例 IT（`03-TASK-RELIABILITY.md`） | **原因：需重启 + 双工作者并发** |
| 47 | AC-TASK-007 | 通知投递失败仍显示成功可开产物；重送只一条提醒 | `TaskNotificationService`、`TaskNotificationController`、调度器补投 | `GET /tasks/notifications`；查重复组；read-all；查终态任务产物 | **PASS** | `evidence/12` T1：total=20、unread=20、重复组 0、read-all→unread=0；`evidence/04` T2 产物可开 | 唯一性由 dedupe+唯一键保证；无独立 retry 端点（补投由调度器自动完成） |

---

## 三、AC-AGENT-004 预算实测明细（本轮真实运行）

| 场景 | 结果 | 证据 |
|---|---|---|
| 默认预算（对照） | `SUCCEEDED`、artifacts=1 | `13-budget-final.txt` B2.1 |
| `maxModelCalls=1` | **`FAILED / BUDGET_MODEL_CALLS_EXCEEDED`**、artifacts=0、step=SKIPPED | B2.2 |
| `timeoutSec=1` | **`FAILED / BUDGET_TIMEOUT`**、artifacts=0 | B2.4 |
| `maxCost=0` | **`FAILED / BUDGET_COST_EXCEEDED`**、artifacts=0 | `14-budget-boundary.txt` B3.4 |
| `loopRepeatLimit=1` | **`FAILED / LOOP_DETECTED`**、artifacts=0 | B3.5 |
| `maxSteps=1`（计划本就 1 步） | `SUCCEEDED`（1≤1，符合语义） | B2.3 |
| `maxSteps=0 / maxToolCalls=0` | 被 `clampBudget` 夹到安全下限，未触发 | B3.1/B3.3 |
| **3 步计划 + maxSteps=2** | **无法构造**：Mock 规划器只回 1 个 tool_call | `14` P1 |

结论：**预算闸门运行时真实有效**（4 类原因码均终止、无产物、step 未执行）；仅「多步上限」场景受 Mock 限制无法端到端复现，有 `AgentRuntimeBudgetTest`（`used_steps≥maxSteps` → 零派发）单测补偿 → **PARTIAL**。

---

## 四、6 条 NOT_TESTED 的具体原因（逐条）

| 编号 | 原因 | 补偿证据 |
|---|---|---|
| AC-PROV-006 | 无真实供应商凭据，且无法注入模型超时 | 代码路径：恢复边界不重放已完成步骤；`/runs/{id}/provider` 端点静态核对 |
| AC-AGENT-003 | 需改 `auth_approval.canonical_params_hash` / `agent_step.args_json`，按 Coordinator m33 **禁止改库** | 单测 `AuthzPortImplTest`（3 处 APPROVAL_MISMATCH）+ 已实测「审批单二次消费 → 409」 |
| AC-AGENT-007 | 需重启服务注入 DISPATCHED 中断 | `recoverDispatchedStep` 代码路径 + `ToolInvocationAttempt` 在途回执 |
| AC-TASK-005 | 需重启 + 双工作者并发 | 租约条件更新 SQL；`03-TASK-RELIABILITY.md` 隔离实例 IT（8/8） |
| AC-EXT-002 | 工具仅由 Agent 内部调用，外部无法注入非法类型；代码也只有必填校验 | `BuiltinToolExecutor` 静态核对（无 JSON-Schema 类型校验） |
| AC-EXT-005 | 系统无 MCP/外部工具接入 | `GET /extensions/tools` 仅 5 个内置工具 |

---

## 五、缺陷与遗留（最终）

| # | 状态 | 问题 | 建议 |
|---|---|---|---|
| DEF-014 | **已修复并复测** | 全跳过零产物曾报 SUCCEEDED | 现为 `PARTIAL / STEP_SKIPPED_ALL`、artifacts=0（`13-budget-final.txt` D14） |
| DEF-018 | 已合并（单测） | 审计 target_id 超 128 被吞 | 截断 + meta 保留完整信息 |
| 遗留-1 | PARTIAL | AC-CORE-004 刷新/切页不自动重开编辑态 | 记住最后 docId，或路由 query 带 docId 自动恢复 |
| 遗留-2 | PARTIAL | AC-AGENT-004 多步上限无法用 Mock 验证 | 接真实模型或可注入多步计划的 mock 后复测 |
| 遗留-3 | PARTIAL | AC-AGENT-001 补选后未重规划文件步骤 | clarify 后按 fileIds 生成 file.read_meta |
| 遗留-4 | PARTIAL | AC-AGENT-002 拒绝步骤缺 DENY 审计 | skipStep 写 DENY（含 reasonCode） |
| 遗留-5 | PARTIAL | AC-MEM-001 无删除会话接口（405） | 补 DELETE 或移出 P0 |
| 遗留-6 | PARTIAL | AC-SYS-001 无配置读取/导出接口 | 补脱敏只读接口或移出 P0 |
| 遗留-7 | PARTIAL | AC-TOOL-002 计时器未接入通知投递 | 定时器结束事件写 ws_notification |

---

## 六、诚实声明

1. 未改任何源码/配置/表结构，未重启 8080/3307/5173；测试数据均为 demo 账号自己的资源，测后已复位（kb/music 应用 enabled=true、工具 enabled=true）。
2. 所有 PASS/PARTIAL 结论均来自本目录 `evidence/` 中本 Agent 自己发出的请求或浏览器读数；**未把成员报告当证据**。合并后复测的 4 条（EXT-001/TASK-007/CORE-001/MUSIC-001）均为本人实测。
3. 6 条 NOT_TESTED 均给出具体原因与静态/单测补偿；不为凑数判 PASS。
4. 真实模型调用 0 次；外发门禁、真实供应商错误分类、真实断网等外部依赖子句一律 PARTIAL/NOT_TESTED。

## 七、证据索引

| 文件 | 内容 |
|---|---|
| `evidence/00-baseline.txt` | 账号/授权/应用/工具/供应商基线；DEF-004/005/006/007/008 回归 |
| `evidence/01-auth-ext-agent.txt` | AUTH-003 撤权、AGENT-002、TASK-007 旧态、AGENT-001、MEM-001、CHAT-004 |
| `evidence/02-ext001-retest.txt` | EXT-001 合并前 FAIL 证据 |
| `evidence/03-kb-chat-core.txt` | CORE-002、CHAT-001/003、KB-001/002/003/005、AGENT-009 |
| `evidence/04-file-music-task.txt` | FILE-001、MUSIC-002/003、TASK-001/002、TOOL-002、SYS-004 |
| `evidence/05-auth-prov-mem-sys.txt` | AUTH-001/002、PROV-001/002、MEM-001/003/004/005、SYS-001 |
| `evidence/06-prov-cancel-agent.txt` | CHAT-002/PROV-004 取消、AGENT-006、AGENT-005 |
| `evidence/07-prov-correct-fields.txt` | PROV-003、PROV-001 删除凭据 |
| `evidence/08-idem-mem4.txt` | FILE-004 幂等、MEM-004 |
| `evidence/10-def014-ext001.txt` | DEF-014 合并前假成功 + EXT-001 FAIL |
| `evidence/11-main-browser.txt` | 主实例计算器/草稿/应用停用浏览器记录 |
| `evidence/12-final-merged.txt` | **最终合并后：EXT-001 停用/启用、TASK-007、DEF-014、CORE-001 API** |
| `evidence/13-budget-final.txt` | **最终合并后：预算默认/模型调用/超时 + DEF-014 复测** |
| `evidence/14-budget-boundary.txt` | **预算边界：COST/LOOP 触发、maxSteps 不可构造说明** |
| `evidence/15-core001-music-browser.txt` | **CORE-001 重新登录拦截、MUSIC-001 跨页连播、CORE-004 最终行为** |
| `probe00`~`probe14*.ps1` | 可复跑脚本 |
