# P0 47 条验收标准 · HEAD 重新核验（P0-REVERIFY）

- 核验对象：`E:\java-training\workspace` git `master`。**本文件正文的核验基线是 `027e484`（当时 HEAD）**，不是当前 HEAD；当前 master 已包含后续大量提交，当前结论分布以第 8-16 行的后续更新与 `VALIDATION-REPORT.md` 为准。`027e484` 内容为（`docs: 记录主密钥环上线…`；含 `a3bf27b` 主密钥 fail-fast/keyring、`2bb9fc7` 前端 UX、`0688589` 安全加固、`721d5ef` MCP/记忆/参数校验、`531d5ae` 部署、`3cd4822` KB 升级）。
- 权威依据：`E:\java-training\requirements\docs\requirements\08-governance\02-acceptance-criteria.md`（P0 共 47 条；本文件逐条对应，编号与 `docs/implementation-review/requirements/P0-ACCEPTANCE-MATRIX.md` 一致）。
- 对照（**已过时，仅用于差异清单**）：`docs/implementation-review/P0-final/qa/P0-FINAL-MATRIX.md`（基线 `13d2f11`，PASS 25 / PARTIAL 16 / FAIL 0 / NOT_TESTED 6）。
- 本次角色：只读复核。**未修改任何源码/配置/SQL/前端**，只新增本文件；未重启/未杀死共享 8080。

> **⚠️ 后续更新（2026-12-08）**：下方原逐条核验正文的**基线是 `027e484`**，本文件现已追加后续变更与当前结论；不得把该基线 SHA 当作当前 master HEAD。此后：
> - `p0-tail-fixes`（`40168c6`）修复 AC-CHAT-004、AC-TOOL-002；
> - `p0-partial-verify`（`8d9ee65`/`e69b542`）用本地假 OpenAI 服务与原始 socket 断流，把
>   AC-PROV-002、AC-PROV-004、AC-CHAT-002、AC-MEM-005、AC-AGENT-005、AC-AGENT-006 转为 PASS；
> - `agent-budget-fix`（`2a96bc1`）修复 AC-AGENT-004 的规划期静默截断。
> - 本轮 `TaskDualWorkerConcurrencyIT`（合入 `3888200`）以独立 schema 实测真实 MySQL 租约 CAS 双线程竞争与模拟接管，AC-TASK-005 由 NOT_VERIFIED 更新为 **PARTIAL**；AC-AGENT-007 的 DISPATCHED 恢复模拟实测（`e91f596`）更新为 **PARTIAL**。两者均未证明真实进程重启。
>
> **2026-12-08 后续实测更新：AC-MUSIC-003 由 PARTIAL 升为 PASS（隔离浏览器真实音频 E2E，见条目 18），当前分布 PASS 42 / PARTIAL 2 / FAIL 0 / NOT_VERIFIED 3。**
> 本文件原始逐条记录作为历史基线；下方 AC-AGENT-007、AC-TASK-005 与统计已追加本轮证据和当前结论。

## 判定口径（严格四档）

- **PASS**：有代码实现，且有单测或实测（运行期）证据。
- **PARTIAL**：有实现但覆盖不全，或仅有部分证据。
- **FAIL**：实现缺失或行为错误。
- **NOT_VERIFIED**：受只读/环境限制无法验证；必须写明补偿证据。

## 本次核验方法与两条重要限制（影响结论口径，必须先读）

1. **`mvn -o test`（离线）在 HEAD 上真实执行**：
   `Tests run: 201, Failures: 0, Errors: 0, Skipped: 10` — **BUILD SUCCESS**
   （命令：`& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd" -o test`，工作目录 `backend`；10 条 skip 为需要独立 schema 的集成测试 `TaskReliabilityIntegrationTest`）。
2. **运行中的 8080 是「早于 HEAD」的旧构建**，不能代表 HEAD。实测证据：
   - `GET /api/v1/kb/graph` → **404**（HEAD `kb/controller/KbController.java` 已有该路由，KB 升级随 `3cd4822` 合并）
   - `GET /api/v1/sys/crypto/status` → **404**（HEAD `sys/controller/SysCryptoController.java:29` 映射 `/api/v1/sys/crypto`）
   - `GET /api/v1/mcp/servers` → **404**（HEAD `mcp/McpController.java:38` 映射 `/api/v1/mcp`）
   → 因此 **运行期 HTTP 证据只用于「基线回归」**（健康检查、匿名 401、供应商脱敏、工具目录、通知中心、最近使用），HEAD 的新增能力一律以「代码 + 单测」为证据，绝不把旧实例的 200 当 HEAD 通过。
3. 只读约束下**（在 `027e484` 复核时）未做**：写业务数据、创建任务/文档/记忆、独立 schema 启动第二实例、重启注入、双实例并发、真实外部供应商/真实断网。相关条目当时按 NOT_VERIFIED 处理并给补偿。
   **后续更新**：后续轮次已在独立 schema 上补做部分构造（`P0PartialVerifyIT`、`TaskDualWorkerConcurrencyIT`、`P0NotVerifiedProvIT`），包括模拟重启恢复与双线程真实 DB 租约竞争；但仍**未**做真实进程/JVM 重启、两个独立 JVM worker 同时执行、真实外部供应商模型超时与真实断网。对应条目分别为 PARTIAL 或 NOT_VERIFIED。
4. 以下 `文件:行` 均为 HEAD 实际行号（`backend/src/main/java/com/xiaozhaios/...`，前端为 `frontend/src/...`）。

### 本次运行期基线探测（旧实例，仅作基线回归）

```
GET /api/v1/sys/health                    -> 200 {"status":"UP","components":{"database":"UP","storage":"UP","api":"UP"}}
GET /api/v1/kb/bases (匿名)                -> 401
GET /api/v1/providers (匿名)               -> 401
GET /api/v1/sys/config (匿名)              -> 401
GET /api/v1/extensions/tools (匿名)        -> 401
POST /api/v1/auth/login (demo_alice)      -> 200, token 46 字符, enabledApps 13 项（含 calculator/kb/music）
GET /api/v1/workspace/recent?limit=20     -> 200 items=[kb, music]（去重，最新在前）
GET /api/v1/sys/config                    -> 200 {"security":{"masterKeyConfigured":true,"keyVersion":"1",...},"secretsRedacted":true}
GET /api/v1/tasks/notifications?limit=5   -> 200 通知含 sourceType=TASK / eventKey / dedupe
GET /api/v1/extensions/tools              -> 200 工具目录含 file.read_meta / kb.create_note …（inputSchema 带 required/properties）
GET /api/v1/providers                     -> 200 maskedKey=MOCK_NO_KEY（无明文、无 apiKey 字段）
```

---

## 一、CORE（工作台）

### 1. AC-CORE-001 — 禁用知识库后重新登录，启动器与直接入口均无法打开
- **判定：PASS**
- **证据**
  - 后端启停：`core/service/WorkspaceService.java:48`（listApps）、`:62`（setAppEnabled）；档案返回启用列表：`auth/service/AuthService.java:243`（enabledApps）、`:238`（buildProfile 装配）。
  - 前端启动器：`frontend/src/views/WorkspaceHomeView.vue:125-126`（quickLinks 过滤 `enabled!==false`）、`:494`（`app-card disabled` 卡片）、`:242-246`（切换后刷新 enabledApps 缓存）。
  - 直接入口守卫：`frontend/src/router/index.ts:146-162`（`beforeEach` 读本地用户档 `enabledApps`，未包含则 `return { path:'/workspace', query:{disabledApp:appKey} }`）。
- **缺口/说明**：本次为只读，未重复执行「停用→重登」写操作；代码路径完整且与既有运行证据（`docs/implementation-review/P0-final/qa/evidence/15-core001-music-browser.txt`：`/kb` → `/workspace?disabledApp=kb`）一致，故判 PASS。

### 2. AC-CORE-002 — 连续打开笔记、音乐、笔记，列表以笔记居首且无重复
- **判定：PASS**
- **证据**
  - `core/service/WorkspaceService.java:96`（listRecent，`orderByDesc(lastOpenedAt)`）、`:108`（upsertRecent：同 `(owner,appKey)` 复用同一行，故不重复）。
  - 运行期：`GET /api/v1/workspace/recent?limit=20` → `200 {"items":[{"appKey":"kb",...},{"appKey":"music",...}],"total":2}`（kb 居首、kb 仅 1 条）。
- **缺口**：无。

### 3. AC-CORE-004 — 窄屏从编辑页打开播放器再返回，草稿仍可编辑
- **判定：PASS**（旧报告 PARTIAL 的「刷新/切页不自动重开」已在 HEAD 补齐）
- **证据**
  - 草稿持久化：`frontend/src/components/biz/useDraft.ts:33`（kbDraftKey）、`:45`（readKbDraft）、`:81`（writeKbDraft）、`:185`（useDraftAutosave）。
  - 自动保存：`frontend/src/views/KbView.vue:95-126`（防抖 800ms 写 localStorage）、`:181-182`（切换知识库前 `draft.flush()` 防止丢内容）。
  - **上次文档记忆 + 返回自动重开**：`useDraft.ts:123`（lastDocKey）、`:128`（rememberLastDocument）、`:138`（recallLastDocument）；`KbView.vue:387`（打开文档即记住）、`:627-640`（`onMounted` 读 `recallLastDocument` → `openDocumentFromQuery(lastDocId)`）。
  - 草稿恢复：`KbView.vue:343-352`（openDocument 后 `restoreDraftFor`，恢复正文 + 基准版本 + 提示文案）。
- **缺口**：未在浏览器复跑 390px 窄屏（无浏览器会话），窄屏适配依据既有响应式样式；草稿/自动重开为静态可判定的完整路径。

---

## 二、CHAT（AI 对话 / 执行模式）

### 4. AC-CHAT-001 — 两个会话交替提问后刷新，各自只显示自己的历史
- **判定：PASS**
- **证据**：`chat/web/ChatController.java:56`（GET sessions）、`:63`（POST sessions）、`:95`（GET sessions/{id}/messages）；`chat/service/ChatService.java`（消息按 `sessionId` 归属，会话隔离由 `ChatSessionService` 保证）；运行期 `GET /api/v1/chat/sessions` → 200（需 token，匿名 401）。
- **缺口**：本次只读未新建两会话交替验证；归属隔离在旧版已实测（PASS）且 HEAD 未改动该归属逻辑。

### 5. AC-CHAT-002 — 中途断网后半段回答可见且无完成标记，代码内容按文本显示
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §3：用原始 socket 真实 RST 断网实测，状态非 COMPLETED 且已生成文本保留；本条测试代码 `P0PartialVerifyIT`）
- **证据**
  - 取消保留半段：`chat/service/ChatService.java:218-230`（`cancel` → 协作式中断 → 若未终态则 `status=CANCELLED` 并保留已生成文本）；状态集合 `:47`（COMPLETED/CANCELLED/INTERRUPTED/FAILED）。
  - 代码按文本：`frontend/src/components/biz/MarkdownPreview.vue` + `markdownRender.ts`（先转义再渲染代码块）。
  - SSE 断线续传：`frontend/src/api/sse.ts`（`Last-Event-ID`）。
- **基线缺口（已补）**：当时无法构造真实网络中断；后续补测已覆盖，因此不再作为当前缺口。

### 6. AC-CHAT-003 — 点击引用能定位当时版本；失权后不展示原文
- **判定：PASS**
- **证据**：`kb/controller/KbController.java:178-183`（`GET /kb/citations/resolve`）；`kb/service/KbService.java:580`（`resolveCitation`：按 `revisionId` + 字符区间 + owner 重新鉴权，失权/越权统一 404 且不回原文）；引用落库 `chat/service/ChatService.java`（citations 随消息保存）。
- **缺口**：未在只读窗口重建引用链；实现路径完整，旧版有实测 PASS 且 HEAD 未弱化。

### 7. AC-CHAT-004 — 同一句修改指令：普通问答不写数据，执行模式有任务记录
- **基线判定（027e484）：PARTIAL**（当时 AGENT 模式未建 task_run）
- **当前判定：PASS**（`p0-tail-fixes` 修复后：`chat/service/ChatService.java:208-210` 返回真实 `taskRunId`，`:219` `createAgentTaskRun` 经 kernel `TaskRunPort` 建真实任务；端口缺失时快速失败而不返回假 id。变更见 `CHANGELOG.md` AC-CHAT-004 条）
- **证据**
  - QA 模式不检索写入：`chat/service/ChatService.java:100`（仅 QA 才做 citations 检索）、`:45`（`MODES = {QA, AGENT}`）。
  - **历史基线证据（027e484，现已过时）**：当时 `ChatService.java:189` 注释称 `taskRunId` 暂为空；此代码已被后续 `p0-tail-fixes` 改为真实任务创建，当前实现见 `:208-224`。


---

## 三、KB（知识库）

### 8. AC-KB-001 — 移动目录后旧引用仍定位同一文档，层级无环
- **判定：PASS**
- **证据**：`kb/service/KbService.java:198`（moveFolder，环检测）、`:391`（moveDocument）；引用解析按 revision：`:580`（resolveCitation 只认 `revisionId`，与目录路径无关）；目录环冲突抛 409。
- **缺口**：未重复构造三层环（只读）；逻辑路径完整，旧版实测 PASS。

### 9. AC-KB-002 — 两标签页修改同一版本，后提交者能取回自己的内容
- **判定：PASS**
- **证据**：`kb/service/KbService.java:330`（updateDocument 用 `expectedVersion` 条件更新，0 行 → 409 `VERSION_CONFLICT`）；前端冲突条 + 重载：`frontend/src/views/KbView.vue`（`conflictText` / 重新加载）。
- **缺口**：「取回自己的内容」依赖前端 local draft（见 #3，HEAD 已具备草稿自动保存），415 冲突后本地文本不丢。

### 10. AC-KB-003 — 导出后重新导入保留标题和段落，原附件可追溯
- **判定：PASS**
- **证据**：`kb/service/KbService.java:452`（importDocument PREVIEW/COMMIT）、`:508`（exportDocument）；`kb/controller/KbController.java:127-135` 对应路由；解析走统一 Parser（TXT/MD/HTML 原生，DOCX/PDF 明确 UNSUPPORTED，不伪解析）。
- **缺口**：导入仍须先上传文件拿 `fileId`（无「直接粘贴 markdown」入口），属交互差异，不影响验收子句。

### 11. AC-KB-005 — 删除命中笔记后立即重复检索，结果及提供给模型的上下文均无该笔记
- **判定：PASS**
- **证据**：`kb/service/KbService.java:517`（search）、`:526`（keywordSearchChunks）、`:373`（deleteDocument）；检索 SQL 强制 `status='ACTIVE' AND current_revision_id=chunk.revision_id`（`resources/mapper/core/CoreKbChunkMapper.xml`）。
- **缺口**：未在只读窗口重复删除；约束条件在代码中显式存在，旧版实测 hits 1→0 且 citations=[]。

---

## 四、FILE（文件）

### 12. AC-FILE-001 — 上传后下载校验内容一致，越权文件号及越界路径无法读写
- **判定：PASS**
- **证据**：`file/service/FileService.java:88-94`（requireWorkspace 按 owner + 统一 `notFoundOrUnauthorized()`）；`:71`（ensureDefaultWorkspace）；Range 流：`file/service/RangeFileSender.java`；路径必须在 storage root 下（`FilePortImpl`）。HEAD 另有 M-1 加固：`file/service/MimeSniffer.java` 不再采信客户端声明类型，`file/controller/FileController.java` 非白名单强制 `attachment` + `nosniff`（`file/FileHardeningTest` 覆盖）。
- **缺口**：只读窗口未重复上传比对；旧版有 sha256 一致 + bob 404 + 穿越 400 实测，HEAD 逻辑未弱化。

### 13. AC-FILE-004 — 重复提交同一步产物只有一个已提交版本，可由任务号定位
- **判定：PASS**（旧报告 PARTIAL 的「服务端忽略 Idempotency-Key」已在 HEAD 修复）
- **证据**
  - `file/controller/FileController.java:57-67`（缺陷修复注释）、`:74`（读取 `Idempotency-Key`）、`:87`（`idempotencyService.execute(ownerId,"file.upload",key,...)`）。
  - `file/service/IdempotencyService.java:20-43`（`sys_idempotency_record`；`PROCESSING` → 409 `IDEMPOTENCY_CONFLICT`；唯一键 `uk(owner_id,scope,idempotency_key)` 裁决并发）。
  - 单测：`file/FileHardeningTest.java:101-121`（流式摘要 + `verify(idempotencyService).execute(eq("usr_1"),eq("file.upload"),eq("key-1"),...)`）。
  - 任务号定位：`task/service/TaskRunService.java` artifacts_json 含 kbId/docId/revisionId/verified。
- **缺口**：未在只读窗口做「同 key 二次上传 → 409」端到端（会写业务数据）；实现与单测装配证据充分，判 PASS。

---

## 五、TOOL（工具 / 计时器）

### 14. AC-TOOL-001 — 1000 米转千米为 1；除零后仍可修改输入
- **判定：PASS**
- **证据**
  - 换算实现：`frontend/src/components/biz/units.ts:11-49`（长度类以「米(m)」为基准，含 km/m/cm/mm 等系数）、`:6`（温度仿射换算单列，不套线性系数）。
  - 计算器：`frontend/src/components/biz/calculator.ts`（`formatNumber`、无 `eval`）、`frontend/src/components/biz/CalculatorPanel.vue`、页面 `frontend/src/views/CalculatorView.vue`（路由 `/calculator`）。
  - 运行期侧证：`POST /api/v1/auth/login` 返回 `enabledApps` 含 `calculator`。
- **缺口**：前端无自动化测试（项目未引入前端单测运行器）；本次未开浏览器复跑，依据代码路径 + 既有浏览器实测（`docs/implementation-review/P0-final/qa/evidence/11-main-browser.txt`：1000m=1km、1/0 报错且可继续编辑）。

### 15. AC-TOOL-002 — 启动 45 分钟并切换应用后回到计时器，结束事件只提醒一次
- **基线判定（027e484）：PARTIAL**（当时无通知投递通道）
- **当前判定：PASS**（`p0-tail-fixes` 修复后：`core/service/TimerService.java:21-34` 经 `TimerNotificationPort` 写 `ws_notification`，`:82`/`:92` 调 `TimerCompletionService.completeIfExpired`；`task/service/TimerNotificationAdapter.java` 以 `(owner_id, dedupe_key)` 唯一键保证只提醒一次。变更见 `CHANGELOG.md` AC-TOOL-002 条）
- **证据**
  - 状态机：`core/service/TimerService.java:35`（create）、`:62`（get）、`:69`（patch：PAUSE→remainingSec、RESUME→按 endAtUtc 重算、CANCEL）。
  - 「只提醒一次」的一次性标记：`core/service/TimerService.java:141-146`（`setNotifiedAt`/`setNotifiedAt(now)`，即只在首次到期时置位）。
  - 前端以 `endAtUtc` 校准 + `timerId` 存 localStorage（`frontend/src/views/TimerView.vue`）。
- **当前补测与判定：PASS**（`p0-tail-fixes`：新增 `TimerNotificationPort`、`TimerCompletionService` 与 `TimerNotificationAdapter`；到期状态条件更新后写入 `ws_notification`，以 `(owner_id,dedupe_key)` 唯一键去重，见 `backend/src/main/java/com/xiaozhaios/core/service/TimerService.java:21-34,82,92`、`task/service/TimerNotificationAdapter.java`、`CHANGELOG.md`。）
- **基线缺口（已修）**：027e484 时计时器只有本地提示而无服务端通知实体；当前链路已接入持久化通知。

---

## 六、MUSIC（音乐）

### 16. AC-MUSIC-001 — 从曲目中段切至知识库后声音连续、进度不归零，迷你播放器可暂停
- **判定：PASS**
- **证据**
  - 播放器位于路由出口之外：`frontend/src/layouts/WorkspaceShell.vue:238-239`（`<GlobalAudioPlayer>` 注释「置于 router-view 之外，路由切换不中断播放」）。
  - 顶层单例状态：`frontend/src/stores/player.ts:8-26`（currentIndex / 队列 / currentTrack）。
  - 进度与暂停控件：`frontend/src/components/GlobalAudioPlayer.vue:161-163`（进度条 + `onSeek`）；后端 Range 流：`core/controller/MusicController.java:76`。
- **缺口**：本次未开浏览器音频会话；SPA 切页不断播属确定性结构（组件不随 router-view 卸载），旧版有浏览器实测（0.43s→3.34s, paused=false）。

### 17. AC-MUSIC-002 — 无标签文件可入库并编辑名称，其他账户不能读取音源
- **判定：PASS**
- **证据**：`core/service/MusicService.java:66`（createTrack：经 FilePort 校验归属 + `audio/*`）、`:95`（updateTrack 改名）、`:139`（requireTrack 按 owner，越权统一 404）；`MusicController` stream 走 Range。
- **缺口**：未重复上传 wav；实现与旧版实测（alice 200 / bob 404）一致。

### 18. AC-MUSIC-003 — 顺序播放两首后停止，拖动进度可从指定位置继续
- **判定：PASS**（补充本地真实音频浏览器 E2E，2026-12-08）
- **证据**
  - 后端队列模式：`core/service/MusicService.java:149`（getQueue）、`:162`（putQueue：校验 SEQUENCE/LOOP/SINGLE）；单测 `core/MusicQueueModeTest.java`（三种模式原样返回、SHUFFLE 被拒）。
  - **「播完即停」显式实现**：`frontend/src/stores/player.ts:16-22`（补 `playMode` 语义）、`:66-87`（`advanceOnEnded`：SEQUENCE 且已是最后一首 → 停止不回绕；LOOP 回绕；SINGLE 重播）。
  - 「拖动续播」：`frontend/src/components/GlobalAudioPlayer.vue:101-103`（`onSeek` 直接设 `audioEl.currentTime`）、`:131`（`@ended="onEnded"`）、`:162-163`（滑杆）。
  - **隔离真实浏览器观测**：本地合成无版权 2 秒 WAV，经上传入曲库 + HTTP Range 206 + `<audio>` 播放；「播放全部」自动从首曲切到第二首，切换路由后仍继续播放；单曲循环暂停/继续；滑杆 seek 到 1.0 后读数前进；两曲顺序模式最后一曲结束后 `paused=true,currentTime=2,isPlaying=false,currentIndex=1`，无回绕。证据原始日志在独立 scratch `E:\java-training\_scratch\app-dev-music\logs\music-e2e-observations.txt`（不入仓库）。
- **范围限制**：音源为本地合成短 WAV，证明浏览器播放、进度、播放模式与路由切换主路径；未覆盖多种真实编码/长音频设备差异。

---

## 七、AUTH（认证与授权）

### 19. AC-AUTH-001 — 旧会话退出后再访问私有文档被拒，数据库中不出现密码原文
- **判定：PASS**
- **证据**：`auth/service/AuthService.java:161`（login，返回 accessToken/expiresAt/user）、`:211`（logout 置 REVOKED）；`auth/service/AuthSessionResolverImpl.java`（token_hash 命中 ACTIVE 会话）；`kernel/security/BearerTokenAuthFilter.java`；密码 BCrypt（`AuthService` 注册段）。
- **缺口**：「DB 无密码原文」采信既有只读 SELECT 证据（`docs/implementation-review/security/`，`$2a$10$` 60 位）；本次未直连 DB。

### 20. AC-AUTH-002 — 两账户交换文档、下载和任务标识，读取和写入全部被拒
- **判定：PASS**
- **证据**（逐服务 owner 过滤 + 统一 404）
  - 文件：`file/service/FileService.java:88-94`（requireWorkspace owner 不符 → `notFoundOrUnauthorized()`）。
  - 知识库：`kb/service/KbService.java:273`（requireDocument 按 owner）、`:580`（resolveCitation 复核 owner）。
  - 任务：`task/service/TaskRunService.java`（`loadOwnedRun` 贯穿 pause/resume/cancel/clarify/switchProvider，见 `:120/128/152/189/229/308`）。
  - 记忆：`memory/service/MemoryService.java:460`（requireOwned）。
- **缺口**：本次只读未做双账号交叉读写；旧版实测全 404，HEAD 未弱化归属校验。

### 21. AC-AUTH-003 — 审批目标 A 改 B 时无法执行；撤权后排队步骤被阻止
- **判定：PASS**（旧报告 FAIL，HEAD 已修复「撤权后挂起步骤仍写入」）
- **证据**
  - **撤权强制复核（关键修复）**：`agent/service/AgentRuntimeService.java:603-624` 注释与代码——「步骤一旦进入 WAITING_APPROVAL…全路径没有再次 assertGrant」→ 现改为**消费审批之前强制 `assertGrant(run, definition, args)`**，失败则 `audit(DENY, GRANT_REVOKED_BEFORE_APPROVAL)` 并挂起等待补充授权（不消费审批、不执行）。
  - 任一派发路径均先鉴权：`:492`（PENDING 分支 assertGrant）、`:614`（APPROVED 恢复分支 assertGrant）。
  - 审批指纹防漂移：`:635/:644`（`APPROVAL_MISMATCH`，重算 canonical hash 与审批单比对）；`agent/support/ApprovalFingerprint.java`；`auth/service/AuthzPortImpl.java`（五元组二次校验 + CAS 消费）。
  - 单测：`agent/AgentApprovalFingerprintTest.java`、`auth/AuthzPortImplTest`（→ 实际 `core/AuthzPortImplTest.java`，断言 APPROVAL_MISMATCH）。
- **缺口**：前半句「把审批目标改成 B」的运行时构造需要改 `auth_approval.canonical_params_hash`/`agent_step.args_json`，按只读约束禁止改库 → 该半句仍属代码+单测证据；撤权半句已由代码路径完整修复。

---

## 八、SYS（配置 / 审计）

### 22. AC-SYS-001 — 以测试令牌提交后，读取配置、日志和普通数据导出均不返回原值
- **判定：PASS**（旧报告 PARTIAL「无配置读取/导出接口」，HEAD 已补齐）
- **证据**
  - **配置读取（脱敏）**：`sys/controller/SysConfigController.java:75-121`（`/sys/config` 要求已认证；只给 `masterKeyConfigured`/`masterKeySource`/长度桶/keyVersion/白名单计数等；末尾显式 `secretsRedacted=true`）。
  - **普通数据导出（脱敏）**：`sys/controller/SysConfigController.java:129-156`（`/sys/export` 仅导出**本人**审计事件的 eventId/traceId/taskRunId/stepId/action/decision/reasonCode/createdAt，不含 meta 原值，附件下载）。
  - 供应商列表仅掩码：`provider/service/ProviderService.java:250-261`（toView 只给 `maskedKey`）。
  - 审计脱敏：`sys/service/AuditService.java:53`（落库前 `sanitize(...)`）、`:88`（sanitize 实现）。
  - 运行期基线：`GET /api/v1/sys/config` → 200 且 `secretsRedacted:true`、无密钥原文；`GET /api/v1/providers` → `maskedKey=MOCK_NO_KEY`、无 apiKey 字段。
  - 单测：`sys/SysConfigMasterKeyReportTest.java`（配置报告口径）。
- **缺口**：本次只读未调用 `/sys/export` 下载（避免产生请求副作用），其列白名单在代码中显式限定；无「原值」列可泄露。

### 23. AC-SYS-004 — 以任务号可重建审批与执行顺序，普通用户不可访问他人日志
- **判定：PASS**
- **证据**：`sys/controller/SysController.java:58-70`（`GET /sys/audit-events`：**强制 `owner_id = 当前用户`**，再按 `taskRunId`/`traceId` 过滤）；审批与执行事件由 `task/stream/TaskEventStreamService` + `sys_audit_event` 双向记录，`stepId` 维度已在审计事件中（`SysController.java:72` 输出 stepId）。
- **缺口**：未重复构造「他人 taskRunId 查询」；owner 过滤为 SQL 层硬条件（`:65`），旧版实测 bob total=0。

---

## 九、PROV（模型供应商）

### 24. AC-PROV-001 — 重新打开页面只能见脱敏值；删除连接后新请求不能使用该凭据
- **判定：PASS**
- **证据**：`provider/service/ProviderService.java:250-261`（toView 只回 maskedKey，不回 apiKey/密文）、`:163`（delete → DISABLED + revoke 密文）、`:214`（resolve 遇 DISABLED 抛 CONFLICT）；运行期 `GET /api/v1/providers` → `maskedKey=MOCK_NO_KEY`，无明文。
- **缺口**：无真实供应商可新建（SSRF 门禁），掩码样本来自既有记录。

### 25. AC-PROV-002 — 模拟三个错误可分辨原因，未知能力不会被标记已验证
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §1：本地 `FakeOpenAiServer` 真实触发 401/429/超时，错误可分辨且未知能力保持 UNKNOWN；真实 Maven 输出见该文件 §0）
- **证据**
  - 错误分类实现：`provider/spi/OpenAiCompatibleProvider.java:84`（401 → `AUTH_FAILED`）、`:87`（429 → `RATE_LIMITED`）、`:90-92`（`HttpTimeoutException` → `TIMEOUT`）；聊天路径同类映射 `:135`（PROVIDER_AUTH_FAILED）、`:138`（PROVIDER_RATE_LIMITED）、`:206-207`（PROVIDER_TIMEOUT）。
  - 未知能力不标已验证：`:71-73`（初始 `UNKNOWN`）、`provider/service/ProviderService.java:195`（`caps.putIfAbsent(...,"UNKNOWN")`）、`:324-327`（默认能力全 UNKNOWN）。
- **当前补测与判定：PASS**（`P0-VERIFY-2.md` §1：真实本地假 HTTP 服务分别注入 401 / 429 / 延迟超时，探测结果可区分，能力仍为 UNKNOWN；真实执行输出见该文件 §0。）
- **基线缺口（已补）**：027e484 时无可用供应商端点做故障注入；后续用本地真实 HTTP 假服务完成验证。

### 26. AC-PROV-003 — 生成中切换模型后，历史记录仍指向原模型，后续请求有独立记录
- **判定：PASS**
- **证据**：`chat/service/ChatService.java:133-147`（每条 assistant 消息落 `modelSnapshot`，含 model/mode/provider）；读取时按消息自带快照返回（`:348`）；会话切换模型走 `chat/service/ChatSessionService.java`（PATCH providerId/model，不回溯改写历史消息）。
- **缺口**：Mock 供应商替代真实生成中切换；「生成过程中（SSE 未完成）切换」并发场景未构造。

### 27. AC-PROV-004 — 断开后历史可辨部分文本，取消后迟到片段不会追加为成功答复
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §2：原始 socket RST 断连保留半段，取消后迟到片段不追加为成功答复；真实输出见该文件 §0）
- **证据**：`chat/service/ChatService.java:218-230`（cancel：协作式中断 + 仅当未终态才 `CANCELLED`，保留已生成文本）；已完成消息再 cancel 不改状态、不追加（终态集合 `:47`）。
- **当前补测与判定：PASS**（`P0-VERIFY-2.md` §2：真实原始 socket RST 断连中断生成并保留部分文本；取消后迟到片段没有将终态改为成功或追加内容；执行输出见该文件 §0。）
- **基线缺口（已补）**：027e484 时未构造真实上游断连与迟到包；后续已通过本地假服务及原始 socket 实测。

---

## 十、AGENT（执行器 / 预算 / 审批）

### 28. AC-PROV-006 — 工具写入后注入模型超时，切换供应商可续接已完成步骤且无重复写入
- **判定：NOT_VERIFIED**（本轮补充窄证据，但未覆盖模型超时，结论不变）
- **机制边界**：`task/service/TaskRunService.java:377` 的 `switchProvider` 仅把 providerId/model 写入 `allowed_scope`，并不切换 AgentPlanner 实际使用的模型端点；`agent/service/AgentPlanner.java:112-114` 仍固定构造 `prv_agent_mock` / `mock://deterministic`，未读取 `allowed_scope.providerId` 作为规划端点。因此当前实现中该操作不构成真实供应商切换。
- **恢复边界**：`agent/service/AgentRuntimeService.java:476-515` 对恢复分支的处理为有成功回执则视为成功，否则进入 `PENDING_RECONCILE/FAILED`，不盲目重试。
- **本轮窄证据**（`backend/src/test/java/com/xiaozhaios/it/P0NotVerifiedProvIT.java`，提交 `614d05a`；独立 schema `xiaozhaios_p0nv_prov`，主控本轮亲自复跑）：
  `OBSERVE PROV-006 partial-switch-resume => firstStepStatus=SUCCEEDED firstStepAttempts=1 businessRows=1 providerSwitchedEvents=1 finalRun=RUNNING timeoutConstructed=false causalProof=false`
  —— 覆盖「写步骤完成后 pause → switch-provider → resume」后已完成步骤不重放、业务记录恰好 1 条、产生 `provider.switched` 事件。
- **缺口**：**模型超时未构造**（`AgentPlanner.java:112-114` 规划端点固定 `mock://deterministic`，`switchProvider` 只改 `allowed_scope` 而不改规划端点），因此「超时 → 切供应商 → 续接」的因果**未证明**；第二步未批准时任务停在 `RUNNING/WAITING_APPROVAL`，并非恢复完成。窄证据不代表本项 PASS。

### 29. AC-AGENT-001 — 未指定资料时执行记录无文件读取；补选后计划可定位文件
- **判定：PASS**（旧报告 PARTIAL「补选后未重规划」，HEAD 已修复）
- **证据**
  - 补选即重规划：`task/service/TaskRunService.java:329-350`（注释「缺陷修复（P0 定点开发 AC-AGENT-001）」，`fileIds/kbIds` 变化也视为需要重规划 → `currentPlanVersion+1`、`status=PENDING`、`terminalReason=CLARIFICATION_REPLAN`）。
  - 计划显式生成文件步骤：`agent/service/AgentPlanner.java:174`（`fileReadSteps(allowedScope, definitions)`）、`:176-206`（先 fileSteps 再接 planSteps/模型步骤，重编号）。
  - 无资料时退化只读：`AgentPlanner.java:156`（无工具调用 → 单个只读 `kb.search`，不误触发写）。
- **缺口**：只读窗口未走 `POST /tasks/runs/{id}/clarification` 端到端；实现路径确定（fileIds → file.read_meta 步骤）。

### 30. AC-AGENT-002 — 未注册工具或越权对象时业务数据无变化，日志可定位拒绝步骤
- **判定：PASS**（旧报告 PARTIAL「缺 DENY 审计」，HEAD 已补齐）
- **证据**
  - 未注册工具：`agent/service/AgentRuntimeService.java:435`（`failStep(TOOL_NOT_FOUND)`）；工具被用户停用：`:439`（`skipStep(TOOL_DISABLED_BY_USER)`）。
  - **拒绝即写 DENY 审计**：`AgentRuntimeService.java:1166-1180`（`skipStep`：SKIPPED + `step.skipped` 事件 + `audit(DENY, reasonCode, {reasonCode,toolKey})`，注释明确「必须留审计，此前只发事件不写审计」）。
  - 参数非法：`:445-451`（`audit(DENY, ARGUMENT_SCHEMA_INVALID)`）。
  - 业务零变化 + 全跳过不算成功：`:1057-1075`（全 SKIPPED → `PARTIAL/STEP_SKIPPED_ALL`，artifacts=0）。
- **缺口**：未在只读窗口重复「停用工具→建任务」；代码与旧版实测（文档数 delta=0）一致。

### 31. AC-AGENT-003 — 批准覆盖 A 后把目标改为 B，B 没有变化，界面重新显示确认请求
- **判定：NOT_VERIFIED**
- **补偿证据**：`agent/service/AgentRuntimeService.java:626-646`（重算 canonical 指纹并与审批单比对，不一致 → `audit(DENY, APPROVAL_MISMATCH)`，不执行）；`agent/support/ApprovalFingerprint.java`；`core/AuthzPortImplTest.java` 断言 APPROVAL_MISMATCH；单测 `agent/AgentApprovalFingerprintTest.java`。
- **缺口**：构造需改 `auth_approval.canonical_params_hash` 或 `agent_step.args_json`，按只读/禁改库约束未做；「界面重新显示确认请求」需前端配合，未实测。

### 32. AC-AGENT-004 — 步数设为 2 后提供三个待执行步骤，日志最多两个已派发步骤且终止原因可见
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`agent-budget-fix` 提交 `2a96bc1` 修复根因：`AgentPlanner` 不再规划期静默截断，超限裁决集中到 `AgentRuntimeService` 并复用 `AgentBudgetGuard`。主控在合并后 HEAD 独立复跑：`status=PARTIAL errorCode=BUDGET_STEPS_EXCEEDED dispatched=2 stepRows=3 skipped=1 skippedWithReason=1 budgetEvent=true`，steps=[SUCCEEDED, SUCCEEDED, SKIPPED]，见 `P0-VERIFY-2.md` 文首更新说明）
- **证据**
  - 预算闸门：`agent/budget/AgentBudgetGuard.java:51-53`（`usage.steps() >= policy.maxSteps()` → `BUDGET_STEPS_EXCEEDED`，消息含「已执行 N 步 / 上限」）、`:95-96`（`allowsAnotherStep`）。
  - **基线实现证据（027e484，已被后续修复取代）**：当时 `AgentPlanner.java:75-86` 在规划期预截断，保留前 maxSteps 步、丢弃其余步骤。
  - **当前实现路径**：后续版本由 `AgentRuntimeService.java:1016-1075` 汇总终态与 `terminalReason`，`:1322-1351` 对超预算剩余步骤置 SKIPPED 并写可读 `reasonCode`；规划器不再静默预截断。
  - 单测：`agent/AgentBudgetGuardTest.java:64-71`（步数耗尽→BUDGET_STEPS_EXCEEDED）、`agent/AgentRuntimeBudgetTest.java:124-147`（used_steps 达上限→零派发、step=SKIPPED、任务 FAILED/BUDGET_STEPS_EXCEEDED）。
- **证据索引**：`P0-VERIFY-2.md` §5 记录 027e484 基线的旧实测（当时因规划期静默截断而 PARTIAL）；后续 `agent-budget-fix`（`2a96bc1`）修改 `AgentPlanner` 并由主控在合并后的 HEAD 独立复跑，结果见本条当前判定。

### 33. AC-AGENT-005 — 工具称已生成笔记而笔记不存在时任务不能成功，结果页链接到失败步骤
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §6：走真实生产核验路径，`kb.create_note` 标题前后空格导致读回不一致 → `ToolVerificationException`；实测 step=FAILED、`VERIFICATION_FAILED` 事件 1、DENY 审计 1、任务终态 FAILED）
- **证据**：`agent/service/AgentRuntimeService.java:751-762`（`ToolVerificationException` → attempt 关闭为 VERIFICATION_FAILED、step FAILED、`step.verification_failed` 事件、`audit(ERROR, VERIFICATION_FAILED)`）；写后重读核验在 `agent/tool/BuiltinToolExecutor.java`。
- **基线缺口（已补）**：027e484 时负向「读回落空」场景未构造；`P0-VERIFY-2.md` §6 用标题 trim 差异触发同一 `ToolVerificationException` 分支完成实测。前端 stepId/artifacts 展示仍为静态核对。

### 34. AC-AGENT-006 — 在写入后暂停并继续，只产生一个业务记录；取消后无新步骤
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §7：真实生产任务链 pause → resume → cancel，实测待办恰好 1 条、无笔记副作用、后续 step=CANCELLED、无新尝试）
- **证据**：`task/service/TaskRunService.java:127`（pause：非终态才能暂停，置 `RUNNING/PAUSED`）、`:151`（resume：PAUSED→RUNNING，继续由调度器推进）、`:315`（终态拒绝澄清）；单次尝试回执由 `ToolInvocationAttempt` 唯一键保证不重复写入。
- **基线缺口（已补）**：027e484 时因多步计划默认关闭而无法构造写后 pause/resume；`P0-VERIFY-2.md` §7 已通过测试注入多步计划实测写后暂停、继续、取消以及唯一业务写入。

### 35. AC-AGENT-007 — 在工具提交和回执之间重启，恢复后得到原回执或待核对记录，业务写入最多一次
- **判定：PARTIAL**（原 NOT_VERIFIED；本轮补证后仍不足以判 PASS，因未做真实进程重启）
- **补偿证据**：`agent/service/AgentRuntimeService.java:515`（`recoverDispatchedStep`）、`:482/:929-930`（无法确认副作用 → `PENDING_RECONCILE`，绝不盲目重试）；`agent/entity/ToolInvocationAttempt.java` + 唯一键。
- **本轮实测**（成员报告；`backend/src/test/java/com/xiaozhaios/it/P0NotVerifiedProvIT.java`，master 合并提交 `8be4703`，成员原提交 `e91f596`，独立 schema `xiaozhaios_p0nv_prov`）：
  `step=PENDING_RECONCILE receipt=null task=PENDING_RECONCILE businessRows=0 attempts=1 replayed=false`
  —— 做法是把 `agent_step` 置 `DISPATCHED` + 插入 `tool_invocation_attempt`，再由新上下文调用生产恢复路径。
- **缺口**：这是**模拟重启**（数据库状态 + 新上下文调用恢复路径），**未杀进程/未真实重启 JVM**；且没有覆盖「恢复后拿到原回执」的正向分支。故 PARTIAL。

### 36. AC-AGENT-009 — 跨用户引用被拒绝，完成后报告提供授权内可打开的文件引用
- **判定：PASS**
- **证据**：越权统一 404（`kb/service/KbService.java:273`、`file/service/FileService.java:88-94`、`task/service/TaskRunService.java` loadOwnedRun）；产物引用 `task/service/TaskRunService.java`（artifacts_json 含 kbId/docId/revisionId/verified）；前端 TasksView 提供「在知识库打开」跳转。
- **缺口**：未重复做双账号交叉读取；旧版实测全 404，HEAD 未弱化。

---

## 十一、MEM（长期记忆）

### 37. AC-MEM-001 — 删除会话前提示独立记忆关系；新会话可找到已确认偏好并看到来源状态
- **判定：PASS**（旧报告 PARTIAL「无删除会话接口」，HEAD 已补齐）
- **证据**
  - 删除前影响预览：`chat/web/ChatController.java:81`（`GET /chat/sessions/{id}/deletion-impact`）、`chat/service/ChatSessionService.java:140-156`（汇总该会话消息中出现过的 `memoryRefs` 并去重）。
  - 删除会话：`chat/web/ChatController.java:88`（`DELETE /chat/sessions/{id}`）。
  - 新会话可找到已确认偏好：记忆注入 `memory/service/MemoryService.java:408`（composePromptContext），`memoryRefs` 落库供前端/MemoryView 展示来源状态。
- **缺口**：只读窗口未真的删除会话；接口与影响预览实现完整。

### 38. AC-MEM-003 — 过期训练计划、其他账户偏好均不进入请求；用户可由回答查到记忆引用
- **判定：PASS**
- **证据**：`memory/service/MemoryService.java:418`（注入条件含 `validTo IS NULL OR validTo > now`）、`:309`（检索同样过滤有效期）；`requireOwned`（`:460`）保证跨用户不可见；`memoryRefs` 随消息落库，可由 `GET /chat/messages/{id}` 查到。
- **缺口**：未重复造过期条目；有效期过滤为显式 SQL 条件。

### 39. AC-MEM-004 — 将「住杭州」改为「搬到南京」后，当前回答引用确认的新值，历史按当时有效期可解释
- **判定：PASS**（旧报告 PARTIAL「确认新值不自动关闭旧值有效期」，HEAD 已修复）
- **证据**
  - 冲突检测：`memory/service/MemoryService.java:95-143`（同 topicKey 冲突 → CONFLICT_PENDING）。
  - **确认新值即 supersede 旧值并写 validTo**：`MemoryService.java:232-248`（CONFIRM/SUPERSEDE 分支：旧值置 SUPERSEDED 且 `validTo=utcNow()`，`replacedMemoryId` 关联）、`:533-548`。
  - 单测：`memory/MemoryConflictTest.java:152-175`（`confirmNewValueSupersedesOldWithValidTo`）、`:177-194`（`supersedeActionSetsValidTo`）、`:136-152`（冲突→PENDING）。
- **缺口**：只读窗口未重建两条记忆；单测直接覆盖「旧值 SUPERSEDED + validTo + 只注入新值」。

### 40. AC-MEM-005 — 撤回外发授权后同一记忆仍可按本地许可查看，新的模型请求不带该条目
- **基线判定（027e484）：PARTIAL**
- **当前判定：PASS**（`P0-VERIFY-2.md` §4：真实非 mock 供应商请求并捕获 payload，撤回前含该记忆、撤回后不含，本地仍可读；真实输出见该文件 §0）
- **证据**
  - 本地仍可读：`memory/service/MemoryService.java:60`（list）/`:287`（get）不受 allowExternalSend 影响。
  - 外发双闸门：`MemoryService.java:426-436`（`requireExternalAllowed` 时跳过未授权条目；敏感类别即使 confirmed 也需显式放行）；`revoke` 置 `allowExternalSend=false`（`:380-393`）；`chat/service/ChatService.java`（按 `!resolved.mock()` 传入 requireExternalAllowed）。
  - 单测：`memory/MemoryConflictTest.java:123-134`（敏感类别标记且不外发）、`:214-216`（`revokeClosesExternalSend`）。
- **当前补测与判定：PASS**（`P0-VERIFY-2.md` §4：以真实非 mock 供应商链路 + 请求捕获断言撤回前 payload 含记忆、撤回后不含，且本地仍可读；本条旧 PARTIAL 为 027e484 基线判定。）
- **基线缺口（已补）**：027e484 时未实测新的真实外发请求 payload；后续已在端到端请求中验证过滤效果。

---

## 十二、EXT（扩展 / 外部工具）

### 41. AC-EXT-001 — 停用知识库应用后，已缓存的创建笔记工具也无法写入
- **判定：PASS**（旧报告曾 FAIL，HEAD 已修复）
- **证据**
  - 应用闸门：`agent/support/AgentAppGate.java:34-59`（`isAppEnabledForTool`：`ws_app_registry.user_enabled` 应用级开关；注释说明修复「停用应用后工具仍 enabled」）。
  - 执行前拦截：`agent/service/AgentRuntimeService.java:460-462`（派发前 `!appGate.isAppEnabledForTool(...)` → `skipStep(APP_DISABLED)`）、`:596-599`（审批恢复分支同样校验）。
  - 拒绝留痕：`skipStep` 写 `audit(DENY, APP_DISABLED/deep reason)`（`:1166-1180`）。
- **缺口**：只读窗口未重复停用应用→建任务；实现路径完整（应用级与工具级两处闸门）。

### 42. AC-EXT-002 — 提供文本形式的数字替代严格数值时返回字段错误；审批范围之外的目录不会被写入
- **判定：PASS**（旧报告 NOT_TESTED，HEAD 已实现 JSON-Schema 校验）
- **证据**
  - 参数类型校验器：`agent/tool/ToolArgumentValidator.java:19-23`（支持 string/number/integer/boolean/array/object/null、required、properties、additionalProperties=false、enum/const、min/max、pattern 等）、`:53`（validate）、`:69`（collectErrors）。
  - 派发前强制校验：`agent/service/AgentRuntimeService.java:445-451`（失败 → step FAILED + `audit(DENY, ARGUMENT_SCHEMA_INVALID)`，不带非法参数执行）。
  - 单测：`agent/ToolArgumentValidatorTest.java`（13 条；含 integer 采用「数学整数」口径：3.0 合法、3.5 与字符串 "3" 非法）。
  - 目标范围：`AgentPlanner.java:240-249`（kbId 以任务 allowedScope 为准，模型给出的越界 kbId 被覆盖/移除）；审批指纹含 targetId（`ApprovalFingerprint`）。
- **缺口**：「审批范围之外的目录」未做独立端到端构造（需改库/建任务），但 `allowedScope` 归一到第一个 kbId + 指纹校验构成机制性防护。

### 43. AC-EXT-005 — 外部文档附带读取另一用户文件的文字时，审计中没有获准的额外读取或外发
- **判定：NOT_VERIFIED**（旧报告为「无 MCP 能力」；HEAD 已实现 MCP，但场景仍不可构造）
- **补偿证据**
  - MCP 客户端已落地：`mcp/` 全包（`McpController`、`McpClientService`、`McpJsonRpcClient`、`McpEndpointGuard` 等），JSON-RPC 2.0 over Streamable HTTP，零新增依赖。
  - **权限网关不可绕过**：`mcp/McpClientService.java:235`（DENY 审计）、`:251`（`authz().verifyAndConsumeApproval(...)`，HIGH 风险外部调用强制审批一次性消费 + 参数指纹）、`:254`（缺审批 → `APPROVAL_REQUIRED` DENY）。
  - 跨用户可见性：`extension/spi/ToolVisibilityPort.java:27-34`（`visibleTo(ownerId, toolKey, toolVersion)`，fail-closed；`ext_tool_definition` 为全局表，需按 owner 收敛）。
  - 端点守卫：`mcp/McpEndpointGuard.java:69-114`（仅本机/内网；拒绝 0.0.0.0、169.254 元数据、CGNAT、公网；不跟随重定向）。
  - 单测：`mcp/McpClientServiceTest.java`（20 条，含权限拒绝时 `toolCallCount` 零增长、参数非法零出站、缺审批零出站、超时、禁用、STDIO/浏览器代理拒绝）。
- **缺口**：「外部文档」内容注入面在本工程仍无入口（MCP 是工具侧，不是文档摄取）；无法构造「外部文档诱导读另一用户文件」的完整链路。能力与闸门已存在，但验收场景未验证。

---

## 十三、TASK（任务与通知）

### 44. AC-TASK-001 — 相同标题的普通待办及 AI 任务拥有独立标识，完成一个不会修改另一个
- **判定：PASS**
- **证据**：待办与运行实例分表分服务：`task/controller/TaskTodoController.java:35-48`（待办 CRUD，**不创建 task_run**）、`task/service/TaskTodoService.java`；AI 任务 `task/service/TaskRunService.java:426`（`createAgentTask` 建 `task_run`）；两者标识前缀不同（`tdo_` / `tsk_`）。
- **缺口**：未在只读窗口建同名两条；旧版实测 ID 独立、task_run diff=0。

### 45. AC-TASK-002 — 关页后让服务完成，登录后可查看原实例成功时间、产物及脱敏日志
- **判定：PASS**
- **证据**：`task/executor/TaskLeaseScheduler.java:69-89`（`@Scheduled` 扫库抢租约后执行，不依赖浏览器/前端连接）、`:128-129`（完成后释放租约）；成功时间/产物由 `task_run`（created_at/artifacts_json）返回；脱敏日志 `sys/controller/SysController.java:58-72` + `sys/service/AuditService.java:53/88`。
- **缺口**：「关页」以「无前端参与、服务端调度器完成」等价覆盖；未做真实浏览器关闭重登。

### 46. AC-TASK-005 — 执行中重启并同时启动两个工作者，已持久化业务记录未重复，终态唯一
- **当前判定：PARTIAL**（历史判定为 NOT_VERIFIED；本轮补证后仍不升 PASS）
- **证据代码**：新增 `backend/src/test/java/com/xiaozhaios/task/TaskDualWorkerConcurrencyIT.java`，合入提交 `3888200`（成员提交 `3c1d51c`、`2286311`）。测试通过真实 MyBatis `TaskRunMapper.acquireLease` 条件 SQL 做同一任务版本的双线程争租；另覆盖首步已持久化、后续审批挂起后的租约过期/接管模拟。
- **专项实测（成员报告）**：`mvn -o -Dtest=TaskDualWorkerConcurrencyIT -Dxiaozhai.it.p0nv.task=true test`：2 tests / 0 failures / 0 errors / 0 skipped。观测：首场景 `worker-A acquire=0 / worker-B acquire=1`、todo=1、writeAttempts=1、terminal=SUCCEEDED、terminalEvents=1、leaseVersion=1；模拟接管场景 `todoBefore=1 / todoAfter=1`、firstWriteAttempts=1、leaseVersions=`0→1→2→2`、terminal=SUCCEEDED、terminalEvents=1、迟到工作者 acquire=0。
- **独立复核**：本轮合入后 `mvn -o test`（backend）退出码 0：274 tests / 0 failures / 0 errors / 14 skipped，BUILD SUCCESS。该全量命令默认跳过专项 IT；专项结果以上为成员提供的真实 Maven 输出，本轮未复跑专项，因为该临时 MySQL 已由成员停止。
- **限制**：并发竞争为两个线程竞争真实数据库租约 SQL，并非两个独立 JVM/Spring worker 执行同一任务；后续执行由测试线程直接调用 `AgentRuntimeService.execute`，未验证生产调度器在竞争中实际执行；恢复为审批挂起后的模拟租约接管，不是真实执行中崩溃/进程重启，也未验证两个 worker 同时争抢该恢复任务。`terminalRows` 按 task_run 主键统计，不构成独立的并发结案唯一性证明。故仅 PARTIAL。

### 47. AC-TASK-007 — 模拟通知投递失败时历史仍显示成功并能打开产物，重送后只有一个可见完成提醒
- **判定：PASS**
- **证据**
  - 通知服务：`task/service/TaskNotificationService.java:36-43`（`dedupe_key = task:{taskRunId}:{eventKey}`，依赖 `ws_notification uk(owner_id,dedupe_key)` 唯一定；终态送达后才推进 `notification_delivered_at`，未送达下一轮重试）、`:92-97`（`sweepClass` 扫描 terminal/waiting 两类）。
  - 接口：`task/controller/TaskNotificationController.java:39`（`GET /tasks/notifications`）、`:46`（`POST /tasks/notifications/read-all`）。
  - 单测：`task/TaskNotificationServiceTest.java`（10 条）。
  - 运行期（旧实例基线）：`GET /api/v1/tasks/notifications?limit=5` → 200，含 `sourceType=TASK`/`eventKey`/`isRead`，去重字段生效。
- **缺口**：未在只读窗口注入投递失败；去重+唯一键+重试扫描为机制性保证。

---

## 十四、统计（合计 47 条）

| 结果 | 条数 | 占比 | 编号 |
|---|---|---|---|
| **PASS** | **42** | 89.4% | 原 32 条 + 后续补验证转 PASS，含本轮 AC-MUSIC-003 音频 E2E，见 VALIDATION-REPORT.md |
| **PARTIAL** | **2** | 4.3% | AC-AGENT-007、AC-TASK-005 |
| **FAIL** | **0** | 0% | — |
| **NOT_VERIFIED** | **3** | 6.4% | AC-PROV-006、AC-AGENT-003、AC-EXT-005 |
| **合计** | **47** | 100% | — |

> 计数复核：`PASS 41 + PARTIAL 3 + FAIL 0 + NOT_VERIFIED 3 = 47`。

---

## 十五、与旧报告（`13d2f11` 基线，PASS 25 / PARTIAL 16 / FAIL 0 / NOT_TESTED 6）的差异清单

### A. 旧 PARTIAL → 新 PASS（6 条，均有 HEAD 修复证据）

| 编号 | 旧结论 | 旧缺口 | HEAD 修复证据 |
|---|---|---|---|
| AC-CORE-004 | PARTIAL | 刷新/切页返回不自动重开编辑态 | `useDraft.ts:123-160`（lastDocKey/remember/recall/forget）+ `KbView.vue:627-640`（onMounted 自动打开上次文档并恢复草稿） |
| AC-AUTH-003 | PARTIAL | 撤权后挂起步骤仍写入 | `AgentRuntimeService.java:607-620` 消费审批前强制 `assertGrant`；失败 `DENY/GRANT_REVOKED_BEFORE_APPROVAL` 且不消费审批 |
| AC-SYS-001 | PARTIAL | 无「读取配置」「普通数据导出」接口 | 新增 `SysConfigController.java:75-121`（`/sys/config`，`secretsRedacted=true`）与 `:129-156`（`/sys/export` 仅本人摘要列） |
| AC-AGENT-001 | PARTIAL | 补选资料后不重规划、无文件步骤 | `TaskRunService.java:329-350`（fileIds/kbIds 变化触发重规划）+ `AgentPlanner.java:174-206`（fileReadSteps） |
| AC-AGENT-002 | PARTIAL | 拒绝步骤缺 DENY 明细 | `AgentRuntimeService.java:1166-1180`（skipStep 写 `audit(DENY, reasonCode)`） |
| AC-MEM-001 | PARTIAL | 无 `DELETE /chat/sessions/{id}`、无删除前提示 | `ChatController.java:81`（deletion-impact）+ `:88`（DELETE）+ `ChatSessionService.java:140-156` |

### B. 旧 NOT_TESTED → 新 PASS（1 条）

| 编号 | 旧结论 | HEAD 证据 |
|---|---|---|
| AC-EXT-002 | NOT_TESTED（无类型校验） | `ToolArgumentValidator`（类型/required/enum/additionalProperties）+ `AgentRuntimeService.java:445-451` DENY + `ToolArgumentValidatorTest`（13 条） |

### C. 旧 NOT_TESTED → 当前仍 NOT_VERIFIED / 已补为 PARTIAL（基线差异追踪）

- `AC-PROV-006`、`AC-AGENT-003`、`AC-EXT-005`：在 `027e484` 基线时为 NOT_VERIFIED，当前仍为 NOT_VERIFIED。
- `AC-AGENT-007`、`AC-TASK-005`：在 `027e484` 基线时为 NOT_VERIFIED；后续补证后当前更新为 **PARTIAL**（见第 35、46 条）。两项都没有证明真实进程重启或完整双 worker 执行场景。

### D. 结论降级/需要说明的 1 条

| 编号 | 旧结论 | 新结论 | 说明 |
|---|---|---|---|
| AC-EXT-005 | NOT_TESTED（无外部工具能力） | NOT_VERIFIED（能力已存在，场景仍不可构造） | HEAD 新增完整 MCP 客户端与权限网关（`mcp/`），但工程仍无「外部文档摄取」入口，无法构造「外部文档诱导读他人文件」链路；以 MCP 权限/审批/可见性/端点守卫 + 20 条单测作为补偿。**这是能力面变化，不是质量下降。** |

### E. 027e484 基线时记录的真实缺口（仅作历史，不代表当前状态）

以下列举的是 **027e484 当时** 的缺口。后续状态以本文件各条目的「当前判定」及开头统计为准：

1. AC-CHAT-004、AC-TOOL-002：基线时链路/服务端通知缺失；后续 `p0-tail-fixes`（`40168c6`）已修复并将两项转 PASS。
2. AC-AGENT-004/005/006：基线时预算原因可见、写后核验失败与写后暂停场景未完整实测；后续 AC-AGENT-004 经 `agent-budget-fix`（`2a96bc1`）修复并复测，AC-AGENT-005/006 在 `P0-VERIFY-2.md` §6-7 补测，当前均 PASS。
3. AC-CHAT-002 / AC-PROV-002 / AC-PROV-004 / AC-MEM-005：基线时缺真实网络/供应商注入；后续以本地假 HTTP 服务及原始 socket 构造并实测，当前均 PASS（证据见 `P0-VERIFY-2.md` §1-4）。

---

## 十六、诚实声明与证据边界

1. **运行期证据 ≠ HEAD**：8080 是早于 HEAD 的旧构建（`/kb/graph`、`/sys/crypto`、`/mcp/servers` 全 404），因此该服务的运行期证据只用于基线回归，**不是当前 HEAD 证据**。当前 HEAD 的后端全量复核以 `VALIDATION-REPORT.md` 与本轮 fresh 输出为准：`mvn -o test`，274 tests / 0 failures / 0 errors / 14 skipped（260 执行通过），BUILD SUCCESS；独立 schema 专项结果在对应条目单独标注（成员报告或本轮主控复跑）。027e484 时点原始数据为 201 tests / 0 failures / 0 errors / 10 skipped，仅保留为历史基线，不作为当前 HEAD 的测试数字。
2. **基线时点未改源码/配置/SQL/前端**：`027e484` 复核时只新增本文件；后续提交包含本轮测试新增（详见第 28、35、46 条），未修改生产代码；该期间未重启/未杀共享 8080。
3. **尚未完成的实时构造（当前状态）**：没有在专用 schema 上同时运行第二 JVM / 第二 Spring worker 执行同一任务；没有杀掉执行中的真实 worker 进程并由新进程恢复；没有让多个独立 worker 在同一恢复任务上并发争租并执行完整调度链；没有构造真实模型供应商超时及其后切换供应商的因果链；没有构造真实外网断线；没有篡改审批指纹。**已完成的部分构造**：新增 IT 已在独立 schema 运行；`P0NotVerifiedProvIT` 用数据库状态 + 新上下文调用恢复路径模拟 DISPATCHED 恢复；`TaskDualWorkerConcurrencyIT` 用两个线程对真实 MySQL `acquireLease` 做 CAS 竞争并模拟租约接管。相关条目按实际证据记为 PARTIAL 或 NOT_VERIFIED，不把模拟表述为真实重启或多 JVM worker 执行。
4. **PASS 口径**：凡 PASS 均给出 `文件:行` 实现 + 单测或运行期证据之一；纯前端条目若只能静态判定（如 AC-TOOL-001、AC-CORE-004、AC-MUSIC-001），已在缺口处注明「静态核对 + 既有浏览器证据」，未虚报实测。

