# DECISION-LOG · 技术决策记录

- 只记录影响架构、依赖、数据或约束的决策；普通实现细节不入本表。
- 每条包含：决策、理由、替代方案、影响、状态。

---

## D-001｜不升级 Spring Boot 大版本，不引入 LangChain4j / Spring AI

- **决策**：保持 Spring Boot 3.3.5 / Java 17 / MyBatis-Plus 3.5.9 不变；AI 编排继续用自研 `AiModelClient` + `OpenAiCompatibleProvider`。
- **理由**：
  1. 总控指令明确「未经兼容性验证不得直接升级 Spring Boot 大版本」。
  2. Spring AI 2.0 强绑定 Boot 4.x / Framework 7 / Jackson 3 → 不兼容。
  3. LangChain4j 官方 Starter 要求 Boot **3.5+**，本工程 3.3.5 不满足。
  4. 引入后会在自研 Harness 之外形成**第二套工具调用抽象**，违反「保留自研 Agent Harness」。
- **替代**：MCP 客户端与 Qdrant 客户端均用 JDK 17 `java.net.http.HttpClient` + 现有 Jackson 自实现，**零新增 Maven 依赖**。
- **状态**：已执行。

## D-002｜Qdrant 只做派生索引，MySQL 保持权威，且必须可降级

- **决策**：Qdrant 作为可选服务，通过 REST 接入；MySQL 继续承载知识文档、权限、版本；Qdrant 不可用时机读自动降级为 ngram 关键词检索，并在响应中显式标注检索模式。
- **理由**：MySQL 9.x 无服务端向量索引是真实能力断层；但契约禁止把 PostgreSQL 作为主库，也禁止把全文检索伪装成向量检索。
- **影响**：需明确降级路径与检索模式字段；索引可重建，不可作为唯一真相源。
- **状态**：已执行（kb-upgrade 实施）。

## D-003｜MCP 客户端默认关闭，强制经过自有权限网关

- **决策**：实现 JSON-RPC 2.0 over Streamable HTTP 的最小 MCP 客户端；不支持 STDIO 与浏览器代理；所有工具调用必须经 `AuthzPort`/审批/审计。
- **理由**：契约要求「MCP 工具必须经过 XiaoZhaiOS 自有权限网关」「STDIO、本地命令执行、浏览器代理默认关闭」。
- **影响**：外部服务不可用时核心系统仍须正常启动。
- **状态**：已执行（agent-memory-mcp 实施）。

## D-004｜Markdown 编辑器选型：Milkdown Crepe 7.24.0（唯一）

- **决策**：采用 `@milkdown/crepe` + `@milkdown/vue` 7.24.0，弃用 Tiptap / Vditor。
- **核实事实（非报告转述）**：Crepe 真实依赖为 vue / clsx / **katex** / dompurify / codemirror / remark-math / @milkdown/kit / @codemirror/* / prosemirror-virtual-cursor。
- **对调研报告的纠正**：报告称 Crepe「内置流式 AI 辅助编辑与内联 Diff 审阅浮层」——**不成立**，其依赖中无任何 AI 包。AI 辅助编辑必须用 XiaoZhaiOS 自有模型 API + 编辑器扩展实现，不得对外宣称是 Milkdown 内置能力。
- **影响**：正文仍以 Markdown 存储，兼容现有 `kb_revision` 模型。
- **状态**：已执行。

## D-005｜前端依赖批次（2026-12-08 安装）

一次安装、锁定版本，`package.json` 由 Coordinator 独占修改，避免并行写手冲突：

| 包 | 版本 | 许可 |
|---|---|---|
| @milkdown/crepe | 7.24.0 | MIT |
| @milkdown/vue | 7.24.0 | MIT |
| katex | 0.19.1 | MIT |
| shiki | 4.6.1 | MIT |
| reka-ui | 2.12.0 | MIT |
| @antv/g6 | 5.1.1 | MIT |

兼容性核验：已装 Vue **3.5.47**，满足 reka-ui 的 `vue >= 3.5.22`。安装后 `npm run build` 仍 **EXIT=0**。

- **状态**：已执行。

## D-006｜motion-v 延后

- **决策**：本轮不引入 `motion-v`（2.13.0）。
- **理由**：
  1. 它额外要求 peer `@vueuse/core >=10`，现有工程未安装。
  2. 现有 CSS 动效已普遍实现 `prefers-reduced-motion`（实测 20+ 处），契约明确「不得为了引入依赖而替换正常工作的动画代码」。
- **替代**：新能力优先复用现有 CSS 变量与 `--xz-motion-*` 体系。
- **状态**：已执行。

## D-007｜npm 安全公告：不做破坏性升级，登记并缓解

- **实测**：安装后 `npm audit` 报 9 条（1 high / 4 moderate / 4 low）。
- **归因**：
  - **high**：`vite` —— 所有公告影响范围均为 `<=6.4.3`（含 6 分支），**Vite 5 分支无修复版**，`npm audit fix` 只能升到 vite 8.4.1（破坏性大版本）。
  - **moderate**：`vue-tsc` / `@vue/language-core` / `minimatch` —— 修复需 vue-tsc 2→3 破坏性升级。
  - **low**：`katex` 原型污染可绕过 trust 限制 —— 最新版 0.19.1 仍存在。
- **决策**：按「不得未经兼容性验证升级大版本」，**不做 `audit fix --force`**。
- **缓解措施**：
  1. Vite dev server 只绑定本机，不对外暴露（生产走静态产物）。
  2. 渲染层避免向不可信输入开放原始 HTML；KaTeX 使用 **trust=false**（默认），未来启用更严格配置。
  3. 在 `SECURITY-REVIEW.md` 登记为「已知开发期风险 + 后续升级项」。
- **状态**：已执行（升级为独立技术任务，不在本轮强行推进）。

## D-008｜不引入 Element Plus / 中后台模板 / 多套 UI 框架

- **决策**：Reka UI 仅作为无头原语按需补齐交互（焦点、ESC、键盘、ARIA），**不**整体重写现有 `xiaozhai-ui` 组件，不引入任何带样式的组件库。
- **理由**：保护 Liquid Precision V4 双主题液态玻璃、ASCII 水母、物理 Dock 等既有设计资产。
- **状态**：已执行。

## D-009｜知识图谱用真实关系数据

- **决策**：G6 图谱的数据来自真实文档、标签、双向链接关系；禁止随机节点/边。
- **理由**：契约「不得使用随机节点和随机边冒充用户知识网络」。
- **状态**：已执行。

## D-010｜演示账号与默认密钥的处理

- **决策**：保留开发/演示环境的 `demo_*` 账号与 `APP_MASTER_KEY` 默认值，但**生产环境必须由环境变量覆盖**；在部署文档与安全报告中显式标注。
- **理由**：契约要求「生产环境不得启用默认演示账号及密码」，但不允许破坏现有开发流程。
- **状态**：已执行（文档 + 启动校验待补）。

## D-011｜H-3 默认授权：修「撤销被登录回滚」，不改产品语义

- **实测缺陷**：`AuthService.ensureDefaultGrants`（auth/service/AuthService.java:236-249）以「当前 ACTIVE 授权数 == 0」为播种条件，而 `login`（:175）每次登录都会调用它 → 用户撤销全部授权后，下次登录自动恢复 KB/FILE/TASK 的 READ+WRITE、scope='*'。最小权限可被瞬时收回又被瞬间恢复。
- **决策**：默认授权只在「该用户从未产生过任何授权记录（任何状态）」时播种；存在过（含 REVOKED）则不再补发。**不**收窄 READ/WRITE 语义（避免破坏既有 Agent 端到端链路）。
- **理由**：真正的破口是「撤销不生效」，而非「默认给了什么」。收窄写权限是产品语义变更，应单独评审。
- **后续**：scope='*' 的收窄登记为后续项。
- **状态**：已派 sec-hardening。

## D-012｜S-1 主密钥：非生产允许默认值但如实报告，生产 fail-fast

- **实测缺陷**：`application.yml:48` 与 `XiaoZhaiProperties.java:61` 硬编码 `dev-only-32-byte-master-key-0001`，无启动校验，`/sys/config` 仍报 `masterKeyConfigured=true`。
- **决策**：
  1. 非生产：允许默认值，但启动打 WARN，且 `/sys/config` 必须如实返回 `masterKeyConfigured=false`。
  2. 生产 profile：主密钥仍为默认值或长度不足 → **启动失败（fail-fast）**。
  3. 任何情况下不得向前端返回明文密钥。
- **理由**：不能破坏现有开发/演示流程，但生产静默使用公开弱密钥属于严重风险，必须硬拦。
- **状态**：已派 sec-crypto。

## D-013｜H-1 keyring：按密文 keyVersion 选键，并提供重加密通路

- **实测缺陷**：`AesGcmCryptoService.decrypt`（:52-64）不接收 keyVersion，`SecretVaultService` 从不读 `entry.getKeyVersion()` → 轮换主密钥后旧密文永久无法解密（探针实测 decryption failed）。
- **决策**：引入多版本密钥环（`APP_MASTER_KEY_V<n>` + 当前版本 `APP_MASTER_KEY_VERSION`），解密按密文记录的版本选择密钥；未配置多版本时行为等同单密钥（向后兼容）；提供幂等重加密（migrate）通路。
- **理由**：密钥轮换能力是契约明确要求（10.1），且「只写不读 keyVersion」让轮换等于数据毁灭。
- **状态**：已派 sec-crypto。

## D-014｜M-1 上传回放：不依赖部署结论，代码侧强制收紧

- **实测缺陷**：`MimeSniffer` 会回退到客户端声明的 Content-Type；`FileController` 固定 `Content-Disposition: inline` → 同源部署下可回放 HTML/SVG 造成存储型 XSS，窃取 localStorage 中的 Bearer Token。
- **决策**：无论部署是否同源，代码侧一律：不信任客户端 Content-Type；非白名单类型强制 `attachment`；加 `X-Content-Type-Options: nosniff`。
- **理由**：安全边界不能依赖部署形态假设；防护前移到代码最稳妥。
- **状态**：已派 sec-hardening。

## D-015｜MCP 服务端配置暂不建表（配置文件驱动），持久化登记为后续项

- **背景**：`agent-memory-mcp` 交付的 MCP 服务端配置目前来自配置文件 + 进程内注册表，重启回落到配置；理由是要持久化需新增 `mcp_server` 表，超出其文件边界。
- **决策**：**暂不新增 `mcp_server` 表**。
- **理由**：
  1. MCP 是默认关闭的可选扩展能力，配置本就应是「运维/配置文件」职责，而非业务数据；
  2. 工具 Schema 与调用审计已持久化（`ext_tool_definition` / `sys_audit_event`），可追溯性不受影响；
  3. 建一张无人读写的表属于死结构，违反「不为假想需求建表」。
- **后续**：若未来需要多用户自助配置 MCP 服务端，再按「先有读写需求、再有表」的顺序追加。
- **状态**：已裁定，登记入 TASK-BACKLOG。

## D-016｜仓库换行统一为 LF，并忽略本地 .env

- **背景**：`deploy-ops` 指出 `.gitignore` 缺 `.env`（误提交真实凭据风险），且 compose/.env 若带 `\r` 会破坏口令与 DB_URL。
- **决策**：`.gitignore` 增加 `.env` / `.env.local`；新增根 `.gitattributes` 统一 `*.java/yml/sql/sh/md/.env.example` 为 LF，二进制文件标记 binary。
- **理由**：跨平台部署脚本对 CRLF 敏感；凭据误提交是不可逆风险。
- **状态**：已完成。

## D-017｜纠正 deploy-ops 对 schema.sql 编码的误判

- **原判断**：`sql/schema.sql` 中文 COMMENT 是「双重编码乱码」。
- **复核结论**：**不成立**。Python 严格 UTF-8 解码通过、无 BOM，`主键` 字节为 `e4 b8 bb e9 94 ae`；`涓婚敭` 只是 PowerShell 控制台默认编码的显示假象。
- **决策**：不修改 `sql/schema.sql`，并已在 `docs/deployment/06-VALIDATION.md` 更正该条。
- **理由**：文档必须与事实一致，错误的技术判断会误导后续维护者。

## D-018｜planSteps 注入通道默认关闭，生产恒拒

- **背景**：安全审计 M-5：`POST /api/v1/tasks/runs` 的 `planSteps` 可绕过模型规划直接指定工具序列。
- **实测**：默认 403（`FORBIDDEN`），带注入的请求不落库；无 `planSteps` 正常 201；生产 profile 即使打开开关也拒绝。
- **决策**：保持默认关闭。本地 demo/e2e 若需要该通道，必须显式设置
  `XIAOZHAI_TASK_PLAN_STEPS_INJECTION_ENABLED=true`（且非生产 profile）。
- **理由**：安全默认值优先；该通道只用于测试构造多步场景，仓库内无任何脚本依赖它（grep 确认只有文档提及）。
- **代价**：本地演示多步 Agent 时需要多设一个环境变量，已写入文档。

## D-019｜登录限流为单实例内存实现

- **背景**：H-2 修复引入 `LoginRateLimiter`（内存滑动窗口，用户名 + TCP 来源 IP）。
- **决策**：当前接受单实例语义；多实例部署时各节点独立计数。
- **理由**：零依赖约束下不引入 Redis；阈值仍能有效抵御单点撞库。
- **后续**：若需要全局阈值，需引入共享存储（Redis/DB），登记为后续项。
- **注意**：反代部署下按代理 IP 计数，但维度含用户名，不会误锁其他用户；真实客户端 IP 需要可信代理头解析，属部署层配置。

## D-020｜主密钥环与重加密通路上线

- **实现**：`MasterKeyRing` 按版本管理密钥（`APP_MASTER_KEY_V<n>`），当前写入版本由 `APP_MASTER_KEY_VERSION` 指定；未配置任何版本时退化为单密钥，行为与历史完全一致（密钥派生仍是 SHA-256(raw) → AES-256，既有密文不受影响）。
- **S-1 fail-fast**：生产 profile（prod/production）下当前版本若仍是内置默认值或 UTF-8 长度 < 32 字节 → 启动直接失败；历史版本仅用于解密，弱值只告警不阻塞（否则轮换迁移无法启动）。
- **如实上报**：`/sys/config` 在未显式配置时返回 `masterKeyConfigured=false`，不再谎报 true。
- **H-1 轮换**：解密按记录中的 `key_version` 选键；新增单条与全量重加密（幂等，已是当前版本跳过；失败在 UPDATE 之前抛出，旧密文原样保留）。
- **验证**：主工作区全量 **201 通过 / 10 跳过 / 0 失败**，含 keyring 14 例、轮换 4 例、重加密 7 例、生产 fail-fast 6 例。
- **状态**：已合入。

## D-021｜三名成员同时中断的处置

- **现象**：`sec-crypto`、`p0-reverify`、`frontend-ux` 在同一时段无收尾消息退出。
- **实际影响评估**：
  - `frontend-ux`：**已提交完整成果**（`0beea8b`），仅汇报阶段丢失 → 已验收合入，前端 `npm run build` EXIT=0。
  - `sec-crypto`：**代码与测试已全部完成**（133 通过），仅未提交 → 主控代为提交后验收合入。
  - `p0-reverify`：无任何产出（`P0-REVERIFY.md` 不存在），需重做。
- **决策**：已完成部分一律验收合入，不因汇报丢失而丢弃工作；未完成部分重派。后续长任务要求成员**先提交再汇报**，避免汇报失败连带丢失成果。

## D-022｜计时器到期与后续动作事务隔离

- **背景**：`p0-tail-fixes` 实现 AC-TOOL-002 时自查发现：到期推进与 PAUSE/RESUME/CANCEL 原在同一事务内，一次 409 会把**已经发出的提醒**一起回滚，导致「只提醒一次」变成「不提醒」。
- **决策**：拆出 `TimerCompletionService`（`REQUIRES_NEW`），到期收尾一成功即落定；后续动作失败只影响该动作本身。`CANCEL` 对已 `COMPLETED` 的记录改为幂等返回，不再把已到点事件改写成 `CANCELLED`。
- **理由**：提醒的持久性不应取决于用户随后点错什么按钮。这是真实缺陷而非理论风险。
- **验证**：45 分钟计时拨到期后 `PATCH PAUSE` → 409，`status=COMPLETED`，通知仍为 1 行。
- **状态**：已合入。

## D-023｜会话 AGENT 模式经 kernel 端口建任务

- **背景**：AC-CHAT-004 要求「执行模式有任务记录」，原 `ChatService` 注释自承 `taskRunId 暂为空`。
- **决策**：kernel 新增 `TaskRunPort`，chat 只依赖端口，task 模块以 `ChatTaskRunAdapter` 实现并转调真实 `TaskRunService.createAgentTask`。
- **理由**：不引入 chat → task 编译期循环依赖；且必须走**真实生产路径**（source_type 校验、预算夹取、planSteps 闸门、审计），不得为让测试通过而伪造 task_run 行。
- **失败语义**：端口未装配时 AGENT 模式**快速失败**，绝不返回假 taskRunId、绝不静默降级成 QA。
- **状态**：已合入，E2E 实测 taskRunId 可经 `GET /tasks/runs/{id}` 查到。

## D-024｜前端重型依赖不做 manualChunks 归并（实测否证一次「优化」）

- **尝试**：为 G6 / Milkdown Crepe / Shiki / KaTeX 配置 `manualChunks`，直觉上「把稳定大库拆成长期缓存块」应更快。
- **实测结果（反证）**：
  - 拆分后 `index.html` 出现 `<link rel="modulepreload">` 指向 `vendor-editor`（2.8MB）与 `vendor-shiki`（1.3MB），
    并额外渲染阻塞加载 93KB 编辑器 CSS → **首屏并行下载量从 75KB 暴涨到约 4.2MB**。
  - 同时产生 `vendor-editor → vendor-katex → vendor-editor` 循环 chunk 警告（KaTeX 被 Crepe 数学插件直接引用）。
- **真正有效的现状**：这些库本来就是 `defineAsyncComponent` + 动态 `import()` 切出的独立懒加载块，
  `index.html` 只引用 `index.js` + `index.css`，首屏干净。
- **决策**：**回退 manualChunks，只保留 `chunkSizeWarningLimit` 抑制已知大块噪音**，并在配置文件写清反例，避免后人重复踩坑。
- **教训**：构建产物优化必须看真实 `index.html` 的资源引用，不能只看 chunk 体积报告。
- **状态**：已回退，前端 build EXIT=0。
