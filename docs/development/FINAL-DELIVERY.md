# FINAL-DELIVERY · XiaoZhaiOS 存量工程完善与开源生态增量接入

> 提交范围：`dc3433a` → `2b5819f`（master）· 2026-12-08

---

## 一、结论摘要

| 维度 | 结果 |
|---|---|
| P0 验收 47 条 | **PASS 41 / PARTIAL 1 / FAIL 0 / NOT_VERIFIED 5**（补证后：仅 AC-MUSIC-003 仍 PARTIAL） |
| 后端测试 | **274 通过 / 14 跳过 / 0 失败**（基线 69；语义调整均收紧判据，无断言弱化） |
| 前端构建 | `npm run build` **EXIT=0** |
| 安全高危 | 严重 1 + 高 3 **全部修复**；中危 10 条修 6、登记 4 |
| 核心可启动性 | 无 MySQL/Qdrant/模型密钥也能启动（可选组件全部 fail-open 降级） |
| 交付文档 | 开发文档 10 份 + 部署文档 7 份 |

---

## 二、按模块的改动

### 1. 知识库（kb）
- **可选 Qdrant 语义检索**：JDK HttpClient 直连 REST，**零新增 Maven 依赖**；地址策略只允许本机/内网，拒绝公网与 `0.0.0.0`。
- **混合检索**：MySQL ngram 关键词 + 向量 **RRF(k=60) 融合**；Qdrant 不可用自动降级 `mode=KEYWORD_FALLBACK`，**不伪装成向量检索**。
- **安全**：向量命中的每一条都在服务端重新校验 owner / ACTIVE / 当前修订，正文以 MySQL 为准，不信任 Qdrant payload。
- **文档解析**：`DocumentParser` 统一适配，TXT/MD/HTML 原生，DOCX/PDF 返回明确 UNSUPPORTED（**不伪解析**）。
- **知识图谱**：基于真实 `kb_doc_tag` + `kb_doc_link`（`[[目标]]` 双向落边），**无随机数据**。
- **新增 4 张表**（`IF NOT EXISTS` 追加，未动既有 39 张）：`kb_vector_index` / `kb_tag` / `kb_doc_tag` / `kb_doc_link`。

### 2. Agent / 记忆 / MCP
- **MCP 客户端**：JSON-RPC 2.0 over Streamable HTTP，零新增依赖；initialize / tools-list / tools-call、SSE 按 id 匹配、超时、审计。
- **权限网关不可绕过**：每次调用前 `AuthzPort` 校验；HIGH 风险强制审批一次性消费 + 参数指纹。
- **默认关闭**（全局 + 服务级双开关）；STDIO 与浏览器代理明确拒绝；端点仅本机/内网。
- **跨用户隔离**：`ToolVisibilityPort`（fail-closed）堵住全局工具表导致的工具泄露。
- **长期记忆**：SUPERSEDED 补写 `valid_to`（修 AC-MEM-004）、来源可信度分层、全链路使用日志、外发双闸门。
- **Harness**：JSON-Schema 工具参数校验，失败写 `DENY/ARGUMENT_SCHEMA_INVALID`。

### 3. 前端 UX
- **Milkdown Crepe** 作为唯一 Markdown 编辑器（所见即所得）。
- **KaTeX** 数学公式、**Shiki** 代码高亮。
- **Reka UI** 无头原语（焦点/ESC/ARIA），保留自研 Liquid Precision V4 视觉，不引入任何 UI 框架。
- **Ctrl+K 命令面板**、**G6 知识图谱**视图（真实关系数据）。
- 前端 `npm audit` 9 条公告**未做破坏性升级**，登记缓解（Vite 5 分支无修复版）。

### 4. 安全加固
- **S-1 主密钥**：生产 profile 下默认值/弱密钥 → **启动失败**；非生产 WARN 且 `/sys/config` 如实报 `masterKeyConfigured=false`。
- **H-1 密钥轮换**：`MasterKeyRing` 按 `key_version` 选键，旧密文轮换后可读；幂等重加密通路。
- **H-2 登录限流**：滑动窗口（用户名+IP），429 + Retry-After，成功清零。
- **H-3 授权撤销**：撤销后登录不再自动补发（按「任何状态历史」判定）。
- **M-1 上传回放**：不采信客户端 Content-Type，非白名单强制 `attachment` + `nosniff`。
- **M-5**：`planSteps` 注入通道默认关闭，生产恒拒。
- **M-7**：上传摘要 8KB 分块流式，不再全量入内存。
- **M-10**：安全响应头过滤器（nosniff / no-referrer / X-Frame-Options / 基础 CSP，HSTS 仅 https）。

### 5. 部署运维
- `docker-compose.yml`（core）+ `docker-compose.extras.yml`（Qdrant/Adminer，profile 隔离）。
- 宿主仅暴露 `127.0.0.1:5173`；MySQL 与后端**零端口暴露**；`data` 网络 `internal: true`。
- 密钥类环境变量 `${VAR:?}` **fail-closed**。
- 备份 / 恢复 / 排障 / 校验六份文档 + 58 条可重跑静态断言。

### 6. P0 尾部补齐
- **AC-CHAT-004**：会话 AGENT 模式经 kernel `TaskRunPort` 建**真实** task_run，taskRunId 回填响应与消息。
- **AC-TOOL-002**：计时器到期写 `ws_notification`，靠 `(owner_id, dedupe_key)` 唯一键保证只提醒一次。
- 自查修复：到期推进与 PAUSE/CANCEL 事务隔离（`REQUIRES_NEW`），避免 409 把已发提醒回滚。

---

## 三、硬约束遵守情况

| 约束 | 遵守 |
|---|---|
| 不做游戏中心 | ✅ 未新增 |
| 不转传统后台模板 | ✅ 保留 Liquid Precision V4 双主题 |
| 不用 Dify/RAGFlow 替换自研内核 | ✅ Agent Harness / 授权体系 / RAG 全自研 |
| 不伪造 API/模型/测试/任务结果 | ✅ 未验证项一律标 NOT_TESTED 并给补偿证据 |
| 外部服务可选，核心无它也能启动 | ✅ Qdrant/MCP 默认关闭，降级路径实测 |
| 不提交真实密钥/凭据 | ✅ `.env` 已忽略，`.env.example` 全占位 |
| 不删测试/不弱化断言 | ✅ `git diff` 验证既有测试文件零修改 |
| 不反复全文档分析 | ✅ 调研 PDF 只读一遍并逐项核实 |
| 成员 ≤ 10 | ✅ 峰值 6 |

---

## 四、遗留风险与后续建议（按优先级）

| 优先级 | 事项 | 说明 |
|---|---|---|
| 高 | 接入真实模型 API 凭据 | 当前仅 mock，模型质量类能力全部 NOT_VERIFIED |
| 高 | 部署 Qdrant + embedding 端点 | 验证向量召回正向链路 |
| 中 | Vite 8 / vue-tsc 3 升级 | 修复 npm 安全公告；需单独评估破坏性 |
| 中 | 重启运行实例到 HEAD | 当前共享 8080 为旧构建 |
| 中 | 前端大包拆分 | G6 图谱 1.43MB、编辑器 1.20MB（已懒加载） |
| 中 | 剩余 4 条中危（M-2/6/8/9） | SSRF TOCTOU、prompt 数据边界、审计脱敏、错误收敛 |
| 低 | 登录限流分布式化 | 当前单实例内存实现 |
| 低 | MCP 服务端配置持久化 | 当前配置文件驱动（D-015 已裁定） |

---

## 五、文档索引

| 文档 | 内容 |
|---|---|
| BASELINE-AUDIT.md | 工程基线审计 |
| DEPENDENCY-REGISTER.md | 依赖与开源组件采用/延后/拒绝决策 |
| DECISION-LOG.md | 23 条技术决策（D-001 ~ D-023） |
| TASK-BACKLOG.md / EXECUTION-STATE.md | 任务切片与执行状态 |
| CHANGELOG.md | 变更记录 |
| SECURITY-REVIEW.md | 57 条安全结论 |
| P0-REVERIFY.md | 47 条 P0 逐条核验 |
| VALIDATION-REPORT.md | 验证报告与 NOT_TESTED 清单 |
| KB-UPGRADE.md | 知识库升级说明 |
| docs/deployment/* | 部署/备份/恢复/排障/校验 |
