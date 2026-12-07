# XiaoZhaiOS P0 前端 14 页面浏览器真实实测报告

- **执行人**：Agent-01（agent-fe）
- **测试时间**：2026-12-07 16:52 — 17:40（Asia/Shanghai）
- **测试方式**：`playwriter` 驱动真实 Chrome，逐页走查 + 真实点击/填表/上传 + 抓取控制台日志与网络 4xx/5xx；关键数据落库用 MySQL / REST API 交叉核验
- **环境**：前端 dev `http://127.0.0.1:5173` · 后端 `http://127.0.0.1:8080` · MySQL `127.0.0.1:3307`
- **测试账号**：demo_alice / demo_bob / demo_admin（密码 `Password123!`）
- **只读边界**：只写本目录（截图 + 报告），未改任何源码/配置/库结构；未重启任何服务

> 说明：本轮测试窗口内后端曾被动过热修（见缺陷 D-2），因此对个别一次性的 5xx 采用「多次复测 + API 直连」甄别，无法稳定复现的按要求如实标注，不虚报 PASS/FAIL。

---

## 一、总览

| 页面 | 渲染 | 控制台错误 | 网络 | 按钮可用 | 数据读写 | 刷新保留 | 加载/空/错误态 | 用户隔离 | 证据截图 | 结论 |
|---|---|---|---|---|---|---|---|---|---|---|
| /login | ✅ 正常 | 仅 favicon 404 | 200 | ✅ 真实登录/退出 | ✅ 登录写 session | — | ✅ 有 | ✅ 退出→/login | 01-login.png | **PASS** |
| /workspace | ✅ 正常 | 无 | 无 4xx/5xx | ✅ 刷新概览/启停 | ✅ 应用/最近/通知真实接口 | ✅ | ✅ 空态「暂无」正确 | ✅ | 02-workspace.png | **PASS** |
| /files | ✅ 正常 | 无 | 201 上传 | ✅ 上传/下载/删除 | ✅ 上传 .md 成功、配额更新 | ✅ 刷新仍在 | ✅ 空/错误提示有 | ✅ bob 看不到 alice 文件 | 03-files.png | **PASS** |
| /kb | ✅ 正常 | 无（曾 1 次偶发 500，见 D-2） | 201/200/204/409 | ✅ 新建/保存/检索/删除 | ✅ 建文档→编辑 v2→检索带出处→删文即不可搜 | ✅ 刷新仍在 | ✅ 0 篇空态 + 409 冲突条 | ✅ 隔离 404 | 04-kb.png | **PASS** |
| /chat | ✅ 正常 | 无 | 202 流式 | ✅ 新建会话/发消息 | ✅ 流式回答 + 引用出处 | ✅ 消息持久化（点开会话可见） | ✅ 空态引导有 | ✅ 会话按人隔离 | 05-chat.png | **PASS** |
| /tasks | ✅ 正常 | 无 | 201/200 SSE | ✅ 建任务/审批/暂停继续 | ✅ 建任务→事件流→审批→SUCCEEDED→artifact verified | ✅ 事件流回放 | ✅ 空态/待审卡有 | ✅ 任务按人隔离 | 06-tasks.png | **PASS** |
| /approvals | ✅ 正常 | 无 | 200 | ✅ 同意/拒绝 | ✅ 拒绝→卡片移出 PENDING | ✅ | ✅ 空态「无待处理」 | ✅ 审批按人隔离 | 07-approvals.png | **PASS** |
| /providers | ✅ 正常 | 无 | 200 探测 | ✅ 探测/新增/编辑/删除 | ✅ 仅 mask 密钥 + probe 结果 | ✅ | ✅ | ✅ provider 按 owner | 08-providers.png | **PASS** |
| /memory | ✅ 正常 | 无 | 201/200 | ✅ 新建/确认/撤销 | ✅ 建记忆→CONFIRMED→撤销 REVOKED v2 | ✅ 刷新仍在 | ✅ 空态有 | ✅ 记忆按人隔离 | 09-memory.png | **PASS** |
| /extensions | ✅ 正常 | 无 | 200 PATCH | ✅ 启停开关 | ✅ 5 工具目录 + 用户级启停 | ✅ | ✅ | ✅ 仅写本人 state | 10-extensions.png | **PASS** |
| /music | ✅ 正常 | 无 | 201/200 | ✅ 上传/播放/切歌/恢复队列 | ✅ 上传音频→登记曲目→真实播放 | ✅ 队列持久化 | ✅ 空态有 | ✅ 曲库按人隔离 | 11-music-crosspage.png | **PASS** |
| /timer | ✅ 正常 | 无（GET 列表接口 500，见 D-1） | POST 201；**GET /tools/timers 500** | ✅ 秒表/倒计时/持久计时 | ✅ 秒表计时/暂停/重置；持久计时刷新恢复 | ✅ 刷新恢复剩余 | ✅ 空态「还没有会话」 | ✅ timer 按 owner | 12-timer.png | **PARTIAL** |
| /audit | ✅ 正常 | 无 | 200 | ✅ 查询/重置 | ✅ 230 条，按 taskRunId 精确过滤 4 条 | ✅ | ✅ 空态 | ✅ 只本人脱敏 | 13-audit.png | **PASS** |
| /settings | ✅ 正常 | 无 | 200 | ✅ 刷新 | ✅ /auth/me + /sys/health(UP) | ✅ | ✅ DEGRADED 提示位有 | ✅ 仅本人 | 14-settings.png | **PASS** |

---

## 二、统计

| 结论 | 数量 | 页面 |
|---|---|---|
| **PASS** | **13** | /login /workspace /files /kb /chat /tasks /approvals /providers /memory /extensions /music /audit /settings |
| **PARTIAL** | **1** | /timer |
| **FAIL** | **0** | — |
| 合计 | 14 | — |

**重点必做交互结果（全部真实执行）**

| 重点项 | 结果 | 证据 |
|---|---|---|
| Login：真实登录 alice→工作台；退出后受保护页跳 /login | ✅ 通过 | 登录→/workspace；退出→token=null→访问 /workspace 被重定向 /login |
| Files：上传 .md→列表出现→刷新仍在 | ✅ 通过 | `alice-note.md` 214B text/markdown，刷新后仍在，配额 182B→396B |
| Kb：建库/文档→编辑保存→搜索带出处→刷新仍在 | ✅ 通过 | 建「浏览器实测笔记3」→保存 v2「已保存，当前版本 v2」→检索 `indexStatus:HEALTHY` 命中 `doc_0edf…/rev_3785…/48-69/评审结论笔记>检索关键词`→右侧「引用出处」`<mark>` 高亮→刷新仍在；删文后同关键词命中 1→0；旧版本保存返回 **409 VERSION_CONFLICT** |
| Chat：发消息→流式+引用→刷新会话仍在 | ✅ 通过 | AI 回「已检索到 1 条知识库资料…」+「引用出处 [1] doc_0edf…」；DB/API 确认 USER+ASSISTANT 消息持久化，点开会话重新渲染 |
| Tasks：新建 Agent 任务→事件时间线→审批卡 | ✅ 通过 | `tsk_9e68581d…`：`task.queued→plan.updated→approval.required`；点「同意并执行」→`SUCCEEDED`，step `SUCCEEDED`，artifact `verified:true`（重读核验），产物 `doc_4f1dd46b…` |
| Memory：新建记忆→确认/撤销 | ✅ 通过 | 建 `ui-browser-test-topic`→CONFIRMED v1→撤销（confirm 弹窗）→REVOKED v2 |
| Music：上传音频→播放→**切页不断播** | ✅ 通过（关键） | 上传 `tone-5s.wav`→曲目 4 首；播放后 `<audio>` currentTime 0.95s→切到 /workspace→1.94s 且 `paused=false`；「恢复队列」还原队列 |
| Timer：本地秒表/倒计时可用 | ✅ 通过（核心） | 秒表 00:01.60→暂停冻结 00:04.00→重置 00:00.00；持久计时 POST 201 RUNNING，刷新后恢复 24:14 |

---

## 三、发现的缺陷（现象 + 复现步骤 + 涉及页面）

### D-1（中，实现缺陷）`GET /api/v1/tools/timers` 列表接口稳定返回 500
- **现象**：请求计时器列表接口返回 `500 {"code":"INTERNAL_ERROR","message":"服务内部异常…","traceId":"trc_…"}`；而 `POST /tools/timers`（创建）与 `GET /tools/timers/{timerId}`（单条）均正常。
- **复现步骤**：
  1. 登录拿 token：`POST /api/v1/auth/login {demo_alice/Password123!}`
  2. `GET /api/v1/tools/timers` 带 `Authorization: Bearer <token>` → 连续 3 次 **均 500**
  3. 对照：`POST /api/v1/tools/timers {"mode":"POMODORO","durationSec":1500}` → 2/2 **201**
- **判定**：OpenAPI 中 `tools/timers` 仅定义了 `post`、`tools/timers/{timerId}` 定义了单条方法，**没有列表 GET**。该路径属契约外路由，本应返回 404，却落进全局异常处理器返回 500（应为「未匹配路由→404」问题）。前端 TimerView **不调用**该列表接口（页面加载时无 `/tools/timers` 请求），故不影响页面主流程，但接口存在且返回 500 属真实缺陷。
- **涉及页面**：/timer（间接）。
- **影响**：不影响页面展示与持久计时；但污染 5xx 指标、误导监控，且可能掩盖异常探测。建议补 `NoResourceFoundException → 404` 映射，或移除该未实现路由。

### D-2（低，偶发未复现）KB 新建笔记 `POST /api/v1/kb/documents` 曾出现 1–2 次 500
- **现象**：首次在 /kb 页连点两次「新建」时，浏览器收到 500（提示「创建笔记失败：Internal Server Error · 错误码 HTTP_500 · 可重试」），但**数据实际已落库**（列表刷新后可见「评审结论笔记2」）。
- **复现步骤**：无法稳定复现。随后用同一请求体走 API 直连 8/8 成功、经 5173 代理 8/8 成功（共 16/16 201）；此后 UI 新建、编辑保存、检索、删除、409 冲突全部正常。
- **推断**：测试窗口内后端被热修/并发写入时的一次性瞬时异常（同期后端确有热修，见其他组报告），非稳定缺陷；数据未丢失。
- **涉及页面**：/kb。

### D-3（极低，UX 观察）Chat 页刷新后不自动恢复上次会话的消息
- **现象**：发送消息后刷新 /chat，页面停留在空白新会话区，需在左侧会话列表手动点开上次会话才重新渲染历史消息。
- **核验**：数据**已持久化**（`GET /chat/sessions/{id}/messages` 返回 USER+ASSISTANT、DB 有记录、含 citations）；点开会话即可正确回显。属"未记住上次选中会话"的 UX 细节，非数据丢失。
- **涉及页面**：/chat。

### D-4（极低，无害）/login 控制台一条 favicon 404
- **现象**：登录页控制台出现 `Failed to load resource: 404 (Not Found)`（favicon 未提供）。
- **影响**：无功能影响，不阻塞任何流程。

### 说明（非应用缺陷，仅供记录）
- 自动化截图中，旧标签页（长期运行且曾在页面播放过音频）出现 `page.screenshot` 卡在字体加载超时；`08-providers / 13-audit / 14-settings` 三张改由**新建标签页 + CDP `Page.captureScreenshot`** 补拍，内容已逐一核验为对应页面真实截图。此为客户机 Chrome/Playwright 工具侧现象，与应用本身无关。

---

## 四、用户隔离验证（demo_alice vs demo_bob）

| 资源 | demo_alice | demo_bob | 跨用户访问 |
|---|---|---|---|
| 文件 | 9 个（含 alice-note.md 等） | 1 个（sec_bob.md 69B） | bob→alice 文件内容 **404** |
| 知识库 | 「Alice 个人知识库」「契约审查库」 | 「Bob 个人知识库」 | 各有独立库，互不可见 |
| 记忆 | 25 条 | 1 条 | 按 owner 隔离 |
| 浏览器视图 | 见 9 文件 | 仅见 `sec_bob.md`（1 个），库仅「Bob 个人知识库」 | —— |

- 前端在 demo_bob 登录（清 localStorage 后真实登录）：「文件空间」仅 `sec_bob.md`，「知识库」仅 `Bob 个人知识库」，**均看不到 alice 的数据**。
- API 层交叉：bob 以自己 token 访问 alice 的 fileId 内容 / docId 文档，均返回 **404**（隐身，不泄露存在性）。
- 退出登录：点「退出登录」→ 跳 `/login`，localStorage `xiaozhaios_access_token=null`；随后直接访问受保护路由 `/workspace` 被重定向回 `/login`。

---

## 五、截图清单（本目录）

| 序号 | 文件 | 页面 | 说明 |
|---|---|---|---|
| 01 | 01-login.png | /login | 登录页（登录/注册切换、用户名/密码/时区） |
| 02 | 02-workspace.png | /workspace | 工作台首页（应用启动器/最近/通知，demo_alice） |
| 03 | 03-files.png | /files | 文件空间（含已上传 alice-note.md，配额进度条） |
| 04 | 04-kb.png | /kb | 知识库（检索带出处 + 右侧引用高亮 + 编辑器） |
| 05 | 05-chat.png | /chat | AI 对话（流式回答 + 引用出处 + 对话内审批卡） |
| 06 | 06-tasks.png | /tasks | 任务 Agent（事件时间线 SSE + 审批卡 + VERIFIED 产物） |
| 07 | 07-approvals.png | /approvals | 授权与审批（PENDING 卡片 + 授权列表） |
| 08 | 08-providers.png | /providers | 模型供应商（仅 mask 密钥 + 探测结果） |
| 09 | 09-memory.png | /memory | 长期记忆（CONFIRMED/REVOKED 列表 + 操作） |
| 10 | 10-extensions.png | /extensions | 工具目录（5 工具 + 风险等级 + 启停） |
| 11 | 11-music-crosspage.png | /music | 个人音乐（曲库 + 队列 + 全局播放器，切页不断播） |
| 12 | 12-timer.png | /timer | 番茄钟（本地秒表/倒计时 + 持久计时 RUNNING 24:12） |
| 13 | 13-audit.png | /audit | 审计日志（230 条 + taskRunId/traceId 查询） |
| 14 | 14-settings.png | /settings | 账号与系统（/auth/me + /sys/health 全 UP） |

---

## 六、结论

- **14 页全部可正常渲染，无白屏、无 pageerror、无未捕获异常**；唯一控制台 error 为 favicon 404（无害）。
- **13 页 PASS，1 页 PARTIAL（/timer，因契约外 `GET /tools/timers` 返回 500，但页面核心秒表/持久计时功能正常），0 页 FAIL。**
- **重点答辩主线的浏览器侧交互全部真实跑通**：登录隔离与退出重定向、文件上传持久化、KB 编辑/检索溯源/删文即不可搜/409 冲突、Chat 流式+引用、Tasks 建任务→审批→SUCCEEDED→artifact verified、Memory 确认撤销、**Music 切页不断播**、Timer 秒表/持久计时刷新恢复。
- 需后端关注：**D-1（tools/timers 列表 500，建议未匹配路由 404）**；**D-2（KB 偶发 500，未复现，建议关注并发/异常日志）**。
