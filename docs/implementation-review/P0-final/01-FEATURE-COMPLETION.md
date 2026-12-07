# P0-01 基础功能补全：移动端草稿持久化（AC-CORE-004）+ 计算器与单位换算（AC-TOOL-001）

- 成员：`agent-basic`（Agent-01）
- 工程根：`E:\java-training\workspace`
- 实际改动所在：独立 git worktree `agent-basic-mxd46m5m`，分支 `swarm/agent-basic`（基线 `faf2f23`）
- 时间：2026-12-07
- 铁律遵守情况：**未启停 8080 / 3307 / 5173**；未改 `kernel/`、`pom.xml`、`application.yml`、`sql/schema.sql`、`api/types.ts`、`layouts/`、`stores/`、`GlobalAudioPlayer.vue`；未进入 P1/P2。

---

## 0. 结论速览

| 任务 | 结论 | 依据 |
|---|---|---|
| **A. AC-CORE-004 移动端草稿持久化** | **PASS**（真实浏览器实测 6 项） | 自动保存、刷新恢复、保存后清除、409 保留草稿、文档不串、用户不串，全部有截图为证 |
| **B. AC-TOOL-001 计算器与单位换算** | **PASS**（真实浏览器实测） | 计算器 9 组表达式（含 3 类异常）全对；8 类换算各 1 组实测值与标准值一致；工作台应用注册 + 路由 + 导航 + 响应式均验证 |
| 后端 `mvn -o -q test-compile` | **EXIT=0** | 见 §4 |
| 前端 `npm run build`（vue-tsc + vite build） | **EXIT=0** | 见 §4 |

---

## 1. 任务 A：AC-CORE-004 移动端草稿持久化

### 1.1 实现设计

| 要求 | 实现方式 | 代码位置 |
|---|---|---|
| 编辑区自动保存（防抖 ~800ms） | `useDraftAutosave` 内 `window.setTimeout` 防抖，默认 800ms；KbView 用 `watch([editorTitle, editorContent])` 触发 `schedule()` | `frontend/src/components/biz/useDraft.ts:135-136`、`KbView.vue:71`、`KbView.vue:96-100` |
| 存 localStorage | `writeKbDraft` → `localStorage.setItem`，payload 含 `schema/ownerId/docId/title/content/baseVersion/savedAt` | `useDraft.ts:81-100` |
| **key 必须含 ownerId + docId** | key 形如 `xiaozhaios.kb.draft.v1:<ownerId>:<docId>`（两段均做 `encodeURIComponent`） | `useDraft.ts:33-35` |
| ownerId 来源 = `/auth/me` 的 userId | `ensureOwnerId()` 在 `onMounted` 先调 `GET /api/v1/auth/me` 取 `userId`，失败才退回登录缓存；两者都没有则**不写草稿**（宁可不存，绝不串用户） | `KbView.vue:522-533`、`KbView.vue:71-75` |
| 刷新后自动恢复并提示 | `openDocument()` → `restoreDraftFor()` 读草稿回填编辑器，并置 `draftRestored=true` 渲染提示条 | `KbView.vue:312-341`、`KbView.vue:710-721` |
| 保存成功后清除草稿 | `saveDocument()` 成功后 `draft.clear()` + 刷新 `serverTitle/serverContent` 快照 | `KbView.vue:375-378` |
| 409 冲突时草稿不得丢 | catch 里先 `draft.flush()` 立即落盘，再渲染冲突框；提供「保留草稿并重载」与「放弃草稿用最新版」两个动作 | `KbView.vue:384-395`、`KbView.vue:410-427`、`KbView.vue:765-773` |
| 切文档/切知识库/卸载不丢 | `selectBase`、`openDocument` 开头 `draft.flush()`；`onBeforeUnmount` 内再兜底 `saveNow()` | `KbView.vue:155`、`KbView.vue:343`、`useDraft.ts:186-189` |
| 脏数据自愈 | 草稿 JSON 损坏 → `corrupt`；草稿内 ownerId/docId 与当前不符 → `identity-mismatch`；两者都直接清理，不参与恢复 | `useDraft.ts:45-79`、`KbView.vue:312-320` |
| 草稿与服务端一致时自动清理 | 恢复前比对 title/content，完全一致视为「上次其实已保存」→ `clearKbDraft` 并跳过提示 | `KbView.vue:326-331` |
| 响应式（<768px） | KbView 新增 `@media (max-width: 767px)`：单列布局、搜索行与操作区纵向铺开、按钮整行、列表/预览降高 | `KbView.vue:1146-1175` |

关键安全点：`readKbDraft` 不止按 key 取，**还会再校验草稿内部记录的 ownerId/docId 是否等于当前身份**（`useDraft.ts:70-73`）。即使 localStorage 被人工改写或历史脏数据残留，也不会被别的用户/文档读出。

### 1.2 浏览器真实实测（独立实例：8085 后端 + 5174 前端预览）

环境隔离说明：为不干扰他人，我在 worktree 内自起 **8085** 后端（DB 仍连 127.0.0.1:3307，只操作 demo 账号自己的资源）与 **5174** 前端预览（`vite preview` + `/api` 代理到 8085）。测试结束后两个临时进程已关闭，`vite.config.ts` 已还原为原始内容（`git status` 无该文件改动）。

| # | 用例 | 操作 | 实际观察 | 结论 | 截图 |
|---|---|---|---|---|---|
| A1 | **自动保存** | alice 登录 → 打开 `doc_0edf55a66a3b49528a30cf200d55b7b9`（浏览器实测笔记3）→ 末尾输入 `【草稿持久化验证 A1】…` → 等 1.5s | localStorage 出现 key `xiaozhaios.kb.draft.v1:usr_demo_alice:doc_0edf55a66a3b49528a30cf200d55b7b9`；payload `{"schema":1,"ownerId":"usr_demo_alice","docId":"doc_0edf…","title":"浏览器实测笔记3","baseVersion":2,"savedAt":"2026-12…"}`，content 末尾含 A1 文本；页面状态条显示「草稿已自动保存」 | **PASS** | `P0-01-draft-typed-before-reload.png` |
| A2 | **刷新后恢复** | 整页 `goto /kb`（等价 F5 刷新）→ 重新选中 Alice 个人知识库 → 点开同一文档 | 顶部出现提示条「📝 已恢复上次未提交的草稿（基于 v2，自动保存于 …）」；textarea 内容包含 A1 文本；`data-testid=draft-status` 显示已自动保存 | **PASS** | `P0-02-draft-restored-after-reload.png` |
| A3 | **保存后清除草稿** | 点「保存为新修订」 | 版本 v2→**v3**；`localStorage` 中该草稿 key **消失**（`DRAFT KEYS AFTER SAVE: []`）；恢复提示条消失（`BANNER PRESENT: 0`）；无 error 日志 | **PASS** | `P0-03-draft-cleared-after-save.png` |
| A4 | **409 冲突时草稿保留** | 继续输入 `【草稿冲突验证 A2】…` → 用**另一个客户端**（页内 fetch 模拟另一人）`PUT` 同 docId（expectedVersion=3）成功把服务端推到 **v4** → 再点保存 | 保存返回 **409**；冲突框文案「你的内容已自动存为本地草稿，不会丢失…」；localStorage 中该草稿仍在，且 content **仍含 A2 文本**（`DRAFT KEEPS A2: true`） | **PASS** | `P0-04-conflict-draft-kept.png` |
| A5 | **不同文档不串** | 切到同库另一篇 `doc_e555115f…`（引用定位文档）→ 观察 → 在其中输入 `【草稿持久化验证 A3-文档B】` | 该文档打开时 A1/A2 文本均不存在（`HAS A1: false HAS A2: false`）、无恢复提示条（banner=0）；随后 localStorage 出现**两条互相独立**的 key（`…:usr_demo_alice:doc_e555115f…` 与 `…:usr_demo_alice:doc_0edf55a6…`），各自 content 尾部对应各自文档 | **PASS** | 见 A6 截图上下文；key 与 payload 原文见本报告 §1.3 |
| A6 | **不同用户不串** | 退出 → **demo_bob** 登录（同一浏览器、同一 localStorage）→ 进 /kb → 打开自己那篇「Mock Agent 自动生成笔记」→ 输入 `【草稿持久化验证 A4-bob】` | bob 打开文档时**看不到** alice 的 A1/A2/A3 任何内容（三项均 false）、无恢复提示条；bob 输入后新增 key 为 `xiaozhaios.kb.draft.v1:usr_demo_bob:doc_f815f4ba…`，与 alice 两条 key **完全独立**；刷新后 bob 能恢复**自己**的草稿（`BOB RESTORE own draft: true`、`no alice draft: true`），提示条显示「基于 v1」 | **PASS** | `P0-05-bob-isolation-no-draft-leak.png` |
| A7 | **窄屏可用** | `setViewportSize(390×844)` 观察 /kb | `.kb-split` 由两列降为单列（实测 `grid-template-columns: 210.762px`，即单列）；`document.scrollWidth > innerWidth` = **false**（无横向溢出）；编辑器 textarea 与按钮正常可交互 | **PASS** | `P0-06-kb-narrow-390px.png` |

> 注：浏览器实测中 `innerWidth` 报 487 是因为 headless viewport 受扩展栏/缩放影响，代码断点是 `max-width: 767px`，487 < 767 已落在窄屏分支内，故该用例对窄屏行为的验证有效。

### 1.3 关键原始数据（可直接复查）

```
key1 = xiaozhaios.kb.draft.v1:usr_demo_alice:doc_e555115f1527407691216752a01c72ac
  { "docId":"doc_e555115f1527407691216752a01c72ac", "baseVersion":2,
    "tail":"# 已改写，原词消失了\n【草稿持久化验证 A3-文档B】18:27" }
key2 = xiaozhaios.kb.draft.v1:usr_demo_alice:doc_0edf55a66a3b49528a30cf200d55b7b9
  { "docId":"doc_0edf55a66a3b49528a30cf200d55b7b9", "baseVersion":3,
    "tail":"…是未保存草稿 18:25:30\n【草稿冲突验证 A2】本地未保存内容 18:26" }
key3 = xiaozhaios.kb.draft.v1:usr_demo_bob:doc_f815f4baacf84d2daa2fef977d9dd4fb
  { "ownerId":"usr_demo_bob", "docId":"doc_f815f4baacf84d2daa2fef977d9dd4fb",
    "tail":"…你根据目标拟定。\n【草稿持久化验证 A4-bob】18:29" }
```

`GET /auth/me`（两账号 userId 不同，正是 key 的第二段）：
- alice → `{"userId":"usr_demo_alice",…}`
- bob → `{"userId":"usr_demo_bob",…}`

### 1.4 遗留与说明（诚实标注）

1. **跨设备/跨浏览器不同步**：需求只要求「移动端本地草稿持久化」，当前是 localStorage 单设备方案，换设备不恢复（符合 P0 范围，未做服务端草稿表——那会超出我的写目录且需要改 schema）。
2. **草稿不加密**：localStorage 明文存正文。属 P0 已接受风险；因 key 已按 owner 隔离且读写都做身份校验，正常路径不会串号。若答辩追问，建议 P1 引入服务端草稿或本地加密。
3. **冲突时的自动合并未做**：只做「保留草稿 + 提示 + 两个明确动作（保留并重载 / 放弃用最新版）」，不自动三方合并。这是有意为之——自动合并 Markdown 正文风险高于收益。
4. **窄屏断点只覆盖 KbView 与计算器页**：其他页面不在本次派单范围。

---

## 2. 任务 B：AC-TOOL-001 计算器与单位换算

### 2.1 计算器：手写 tokenizer + 递归下降 parser（**无 eval**）

| 能力 | 实现 | 位置 |
|---|---|---|
| 词法分析 | 手写 `tokenize()`，产出 `number / operator / lparen / rparen / percent` 五类 token，带 `position` 便于报错定位；全角 `（）＋－×÷％．` 自动归一 | `frontend/src/components/biz/calculator.ts:59-107` |
| 语法分析 | 递归下降 `ExpressionParser`：additive → multiplicative → unary → postfix(%) → primary，生成 AST 后求值 | `calculator.ts:126-243` |
| 四则/小数/括号/一元正负 | 原生支持，括号可嵌套 | 同上 |
| 百分比 | `%` 后缀：乘除按 /100（`200 × 15% = 30`）；**加减按左操作数比例**（`200 + 10% = 220`、`200 - 10% = 180`），贴合日常计算器直觉 | `calculator.ts:220-233` |
| 除零 | 求值时 `right === 0` → 抛 `CalculatorError('除数不能为 0')`，UI 转红字提示，**不崩溃** | `calculator.ts:253-256` |
| 非法字符 | tokenizer 抛「不支持的字符「x」（位置 n）」 | `calculator.ts:103` |
| 括号不匹配 | 少右括号 →「括号不匹配：缺少对应的右括号「)」」；多右括号 →「多了一个右括号」 | `calculator.ts:170-172`、`calculator.ts:196-198` |
| 数值展示 | `formatNumber` 用 `toPrecision(12)` 消掉 `0.1+0.2` 浮点尾差；极端值转科学计数法 | `calculator.ts:280-291` |
| 历史记录 + 可清空 | `loadHistory/saveHistory/clearHistory` 存 localStorage（最多 50 条），只存算式+结果，不含账号信息；点击历史可复用算式 | `calculator.ts:300-350`、`CalculatorPanel.vue` |

**安全自证：全文件无 `eval` / `new Function` / `Function(`**（可用 `grep -n "eval\|new Function" frontend/src/components/biz/calculator.ts` 复核，命中 0 条）。

### 2.2 单位换算：8 类 + 温度单列非线性

| 类别 | 基准单位 | 单位集合 | 关键系数 | 位置 |
|---|---|---|---|---|
| 长度 | m | mm cm m km in ft yd mi | `in=0.0254`、`ft=0.3048`、`mi=1609.344` | `units.ts:44-62` |
| 质量 | kg | mg g kg t oz lb 市斤 | `lb=0.45359237`、`oz=0.028349523125`、`斤=0.5` | `units.ts:63-85` |
| 面积 | m² | mm² cm² m² km² ha 亩 acre ft² | `acre=4046.8564224`、`亩=10000/15`、`ha=10000` | `units.ts:86-113` |
| 体积 | L | mL L cm³ m³ fl oz gal | `gal=3.785411784`、`floz=0.0295735295625` | `units.ts:114-136` |
| **温度** | K（绝对温标） | °C °F K | **仿射换算**：`toKelvin`（`°C+273.15`、`(°F-32)*5/9+273.15`、`K`）、`fromKelvin` 逆变换；低于绝对零度抛错 | `units.ts:229-254` |
| 时间 | s | ms s min h d w | `d=86400`、`w=604800` | `units.ts:150-166` |
| 速度 | m/s | m/s km/h mph kn | `km/h=1/3.6`、`mph=0.44704`、`节=0.5144444444444445` | `units.ts:167-181` |
| 数据存储 | B | bit B KB MB GB TB KiB MiB GiB TiB | 十进制 1000 与二进制 1024 **并存不混淆** | `units.ts:182-215` |

线性类别统一 `value * fromFactor / toFactor`；温度走独立分支（`convertValue()` 内 `if (category.kind === 'temperature')`），**绝不套系数**。结果用 `formatConverted`：保留 10 位有效数字、去尾随 0、极端值科学计数法（`units.ts:285-295`）。

### 2.3 注册为工作台应用 + 路由 + 导航 + 响应式

| 要求 | 实现 | 位置 |
|---|---|---|
| WorkspaceCatalog 追加 `calculator` | `new AppDefinition("calculator", "计算器", "/calculator", "calculator")`（**仅追加这一条**，其余 12 条应用定义原封不动） | `backend/src/main/java/com/xiaozhaios/core/service/WorkspaceCatalog.java:24` |
| 路由 `/calculator` | 在 `children` 内**仅追加一条** `/calculator`，其余路由不动 | `frontend/src/router/index.ts:88-94` |
| 导航可见 | 工作台首页「应用启动器」由 `GET /workspace/apps` 驱动，calculator 已出现在列表（13 个应用）；左侧固定导航未改（`layouts/` 属禁改区） | 见 §3 API 证据 |
| 响应式 | 计算器页 `max-width: 920px`；`@media (max-width:767px)` 下 tab 整行、键盘缩小、单位换算 4 列降为 1 列、交换按钮左对齐 | `CalculatorView.vue`、`CalculatorPanel.vue`、`UnitConverterPanel.vue` 各自 scoped 样式 |

### 2.4 浏览器真实实测

#### 计算器（9 组表达式，含 3 类异常）

| # | 输入 | 期望 | 实测 | 结论 |
|---|---|---|---|---|
| 1 | `1.5 + 2.5` | 4 | `= 4` | PASS |
| 2 | `(2 + 3) × 4` | 20 | `= 20` | PASS |
| 3 | `10 / 4` | 2.5 | `= 2.5` | PASS |
| 4 | `200 × 15%` | 30 | `= 30` | PASS |
| 5 | `200 + 10%` | 220 | `= 220` | PASS |
| 6 | `1 / 0` | 明确错误 | `⚠ 除数不能为 0` | PASS |
| 7 | `2 + (3` | 括号不匹配提示 | `⚠ 括号不匹配：缺少对应的右括号「)」` | PASS |
| 8 | `abc + 1` | 非法字符提示 | `⚠ 不支持的字符「a」（位置 1）` | PASS |
| 9 | `3.14 × 2` | 6.28 | `= 6.28` | PASS |

历史记录：上述 6 次**成功**求值进入历史（错误不记历史），`[data-testid="calc-history"] li` 计数 = **6**；「清空历史」按钮存在且在有记录时可用。

#### 单位换算（8 类各 1 组，实测值 vs 标准值）

| 类别 | 输入 | 标准值 | 实测输出 | 结论 |
|---|---|---|---|---|
| 长度 | 1 m → ft | 3.280839895 | `3.280839895 ft` | **PASS** |
| 质量 | 1 kg → lb | 2.204622622 | `2.204622622 lb` | **PASS** |
| 面积 | 1 m² → ft² | 10.76391042 | `10.76391042 ft²` | **PASS** |
| 体积 | 1 L → gal | 0.2641720524 | `0.2641720524 gal` | **PASS** |
| **温度** | 100 °C → °F | 212 | `212 °F` | **PASS** |
| 时间 | 1 h → min | 60 | `60 min` | **PASS** |
| 速度 | 1 km/h → m/s | 0.277777778 | `0.2777777778 m/s` | **PASS** |
| 数据存储 | 1 GB → MiB | 953.6743164 | `953.6743164 MiB` | **PASS** |

窄屏：`setViewportSize(390×844)` 后换算面板可用（温度 chip 仍可见）、`scrollWidth > innerWidth` = `false`；计算器同样无横向溢出、`42` 求值正常。

截图：`P0-07-calc-errors-and-history.png`、`P0-08-units-8-categories.png`、`P0-09-units-narrow-390px.png`、`P0-10-calc-narrow-390px.png`。

### 2.5 遗留与说明

1. **未做科学计算器**（sin/log/幂）——超出 AC-TOOL-001 的「四则、小数、括号、百分比」范围，未自行扩围。
2. **单位类别只做需求要求的 8 类**，未加「角度/压力/能量」等，避免既定验收口径外的膨胀。
3. **calculator 应用接入启动器由后端目录驱动**：`WorkspaceCatalog` 一改，`GET /workspace/apps` 立即返回 13 个应用；但**左侧固定导航**未含 calculator（`layouts/WorkspaceShell.vue` 属禁改区）。若要左侧导航也出现，需要 Coordinator 合并后自行在 `layouts/` 追加一行 —— 这条已如实上报。

---

## 3. 独立实例 API 证据（worktree 后端 8085）

原始输出：`P0-evidence-api.txt`（同目录）。

| 步骤 | 请求 | 关键结果 |
|---|---|---|
| 1 | `GET /api/v1/sys/health` | `{"status":"UP","components":{"database":"UP","storage":"UP","api":"UP"}}` |
| 2 | `POST /api/v1/auth/login` (demo_alice) | 200，`userId=usr_demo_alice`，`enabledApps` **含 calculator** |
| 3 | `GET /api/v1/auth/me` | `enabledApps: [files,kb,chat,tasks,approvals,memory,music,timer,calculator,providers,extensions,audit,settings]` |
| 4 | `GET /api/v1/workspace/apps` | 13 项，含 `{"appKey":"calculator","displayName":"计算器","enabled":true,"routePath":"/calculator","iconKey":"calculator"}`，`total=13` |
| 5 | `PATCH /workspace/apps/calculator {enabled:false}` | 返回 `enabled:false` |
| 6 | `GET /auth/me`（停用后） | `enabledApps` **不再含 calculator**（证明是真实用户级启停，不是写死） |
| 7 | `PATCH … {enabled:true}` | 恢复 `enabled:true`（**测试后已恢复，未污染环境**） |
| 8 | `GET /auth/me`（恢复后） | `enabledApps` 再次含 calculator |

> 说明：8085 是 worktree 代码的独立实例，DB 复用共享的 127.0.0.1:3307。本次只改 demo_alice 自己的 `ws_app_registry` 记录且**已恢复原值**；未触碰他人数据，未启停 8080/3307/5173。

---

## 4. 构建与编译验收

| 命令 | 目录 | 结果 |
|---|---|---|
| `mvn -o -q test-compile` | `worktree\backend` | **EXIT=0**（无输出即无错误） |
| `npm run build`（`vue-tsc --noEmit && vite build`） | `worktree\frontend` | **EXIT=0**，`✓ built in 1.01s`，产物含 `CalculatorView-BRyb_fE6.js 16.97 kB`、`KbView-CTgVUfD0.js 18.01 kB` |

类型检查要点：`vue-tsc` 在 `strict + noUnusedLocals + noUnusedParameters` 下通过，说明新增的 `useDraft.ts / calculator.ts / units.ts` 及其 .vue 消费者类型完全自洽。

---

## 5. 改动文件清单（相对工程根）

### 5.1 新建

| 路径 | 行数级别 | 作用 |
|---|---|---|
| `frontend/src/components/biz/useDraft.ts` | ~200 | 草稿 key 生成、读写/清除、身份二次校验、800ms 防抖自动保存 composable |
| `frontend/src/components/biz/calculator.ts` | ~350 | tokenizer + 递归下降 parser + 求值 + 格式化 + 历史记录（无 eval） |
| `frontend/src/components/biz/units.ts` | ~300 | 8 类单位定义与换算（温度单列仿射公式） |
| `frontend/src/components/biz/CalculatorPanel.vue` | — | 计算器 UI（输入/键盘/结果/错误/历史） |
| `frontend/src/components/biz/UnitConverterPanel.vue` | — | 单位换算 UI（8 类 chip + 同值换算表 + 交换） |
| `frontend/src/views/CalculatorView.vue` | — | `/calculator` 页面（两个 tab + 响应式） |
| `docs/implementation-review/P0-final/01-FEATURE-COMPLETION.md` | 本文件 | 报告 |
| `docs/implementation-review/P0-final/P0-01…P0-10.png`（10 张） | — | 浏览器实测截图 |
| `docs/implementation-review/P0-final/P0-evidence-api.txt` | — | 8085 独立实例 API 原始证据 |

### 5.2 修改（严格限制在派单允许的范围内）

| 路径 | 改动内容 | 是否在允许范围 |
|---|---|---|
| `backend/src/main/java/com/xiaozhaios/core/service/WorkspaceCatalog.java` | **仅追加 1 行** calculator 应用定义（+1 行注释），其余 12 条原样 | ✅ 派单明确允许 |
| `frontend/src/router/index.ts` | **仅追加 1 条** `/calculator` 子路由（+1 行注释），其余路由不动 | ✅ 派单明确允许（已即时上报） |
| `frontend/src/views/KbView.vue` | 仅草稿持久化相关：新增 ownerId/草稿状态、`useDraftAutosave` 接入、`applyServerContent/restoreDraftFor/discardDraftAndReload`、恢复提示条、冲突双按钮、`data-testid`、窄屏 media query | ✅ 派单明确允许（仅草稿部分） |

### 5.3 未改动（有意保留）

`kernel/`、`pom.xml`、`application.yml`、`sql/schema.sql`、`frontend/src/api/types.ts`、`frontend/src/layouts/`、`frontend/src/stores/`、`frontend/src/components/GlobalAudioPlayer.vue`、`frontend/vite.config.ts`（临时改过代理端口，**已 `git checkout` 还原**）。

---

## 6. 环境与数据影响声明

1. **未启停共享服务**：8080 / 3307 / 5173 全程可用（实测收尾时三者仍 `True`）。
2. **临时服务已回收**：我为验证自起的 8085 后端与 5174 预览进程已 `Stop-Process` 关闭。
3. **数据写入**：全部为 demo_alice / demo_bob **自己的**资源（无跨用户写入、无删他人数据）。
   - alice「浏览器实测笔记3」被保存为 v3，后由「另一客户端模拟」推到 v4（这两次都是该文档正常修订，可追溯 history）。
   - alice「引用定位文档」与 bob「Mock Agent 自动生成笔记」仅产生**本地 localStorage 草稿**，未提交到服务端。
   - `ws_app_registry` 中 alice 的 calculator 记录：停用→启用，**已恢复 enabled=true**。
4. **未改表结构**，未执行任何 DDL/DML 直连改库（仅 1 次只读 `SELECT` 核对 demo 账号状态）。

---

## 7. 需要 Coordinator 决策/知晓的 3 点

1. **`layouts/WorkspaceShell.vue` 左侧固定导航**未加「计算器」入口（属禁改区）。目前 calculator 通过「工作台首页 → 应用启动器」进入，且 `/calculator` 路由直达可用。**若要左侧导航也出现，请在合并后自行追加一行** —— 我没有越界改。
2. **`vite.config.ts` 的 `preview` 段已还原**：如果你希望仓库里长期保留 5174 预览端口配置，需要你决定是否加（我原本加过，为避免污染已撤回）。
3. **`frontend/src/views/KbView.vue` 从 926 行增至 1187 行**（+261，全为草稿持久化与窄屏样式）。合并时若与他人对该文件的改动冲突，草稿相关代码块是独立的，可按 `useDraft`/`draft`/`draftRestored` 关键词定位。

---

## 8. 逐条对照验收要求

| 派单验收要求 | 是否满足 | 证据 |
|---|---|---|
| A1 自动保存（防抖 ~800ms，localStorage） | ✅ | §1.2 A1；`useDraft.ts:136` |
| A2 key 含 ownerId + docId，不同用户/文档不串 | ✅ | §1.2 A5/A6 + §1.3 三条独立 key |
| A3 刷新后自动恢复并提示「已恢复上次未提交的草稿」 | ✅ | §1.2 A2；`KbView.vue:710-721` |
| A4 保存成功后清除草稿 | ✅ | §1.2 A3（`DRAFT KEYS AFTER SAVE: []`） |
| A5 冲突（409）提示且草稿保留不丢 | ✅ | §1.2 A4（`DRAFT KEEPS A2: true`） |
| A6 窄屏 <768px 可用 | ✅ | §1.2 A7 / §2.4 窄屏项 |
| B1 四则/小数/括号/百分比/历史（可清空）/异常友好 | ✅ | §2.4 计算器 9 组 + 历史计数 6 + 清空按钮 |
| B2 **严禁 eval**，手写 tokenizer + 递归下降 | ✅ | §2.1；`calculator.ts:59/126` 全文件无 eval |
| B3 除零/非法字符/括号不匹配给明确错误 | ✅ | §2.4 第 6/7/8 组 |
| B4 8 类换算，温度非线性单列 | ✅ | §2.2 + §2.4 八类实测表 |
| B5 注册工作台应用 `calculator` + 路由 `/calculator` + 导航可见 | ✅（导航见 §7-1 说明） | §3 步骤 4；`WorkspaceCatalog.java:24`；`router/index.ts:88-94` |
| B6 响应式布局 | ✅ | §2.4 窄屏两项，`overflowX=false` |
| 后端 `mvn -o -q test-compile` EXIT=0 | ✅ | §4 |
| 前端 `npm run build` EXIT=0 | ✅ | §4 |
| 真实浏览器验证（demo_alice） | ✅ | §1.2 / §2.4 共 10 张截图 |
| 两个用户/两篇文档交叉验证不串 | ✅ | §1.2 A5 + A6 |