# TASK-BACKLOG · 任务清单

- 建立时间：2026-12-08
- 状态口径：`TODO` / `DOING` / `DONE` / `BLOCKED` / `NOT_VERIFIED`
- 一条任务 = 一个可独立验证的切片（目标 / 文件边界 / 完成定义）

---

## 阶段零：工程接管 ✅

| # | 任务 | 状态 | 证据 |
|---|---|---|---|
| S0-1 | 读取 git 分支、工作区状态、最近提交 | DONE | `master` @ `dc3433a`，工作区干净，无 remote |
| S0-2 | 核实 pom.xml / package.json / 锁文件真实版本 | DONE | `BASELINE-AUDIT.md` §2 |
| S0-3 | 核实 schema.sql 与数据库实际状态 | DONE | 39 张表；MySQL 9.3.0 @3307 |
| S0-4 | 执行构建与测试基线 | DONE | 后端 `mvn -o test` 69/69 通过（10 skip）；前端 build EXIT=0 |
| S0-5 | 建立 `docs/development/` 执行记录 | DONE | 本目录 |
| S0-6 | 完整阅读并核实开源调研 PDF | DONE | 11 页全文抽取，版本逐一 `npm view` 核实 |

**G0 质量门：满足。**

---

## 阶段一：P0 核心功能复核与修复

| # | 任务 | 负责 | 状态 | 完成定义 |
|---|---|---|---|---|
| P1-1 | 47 条 P0 需求在 HEAD 上重新核验 | p0-reverify（只读） | DOING | `docs/development/P0-REVERIFY.md`，47 条逐条附真实证据 |
| P1-2 | 后端缺陷修复（认证/权限/CHAT/PROVIDER/TASK/SYS） | backend-fixes | **DOING（有回归证据）** | 本轮 Agent 供应商路由/tool_calls、MCP grant 透传、过期记忆冲突修复、撤权后审批恢复 guard 回归、planner 唯一 kbId 校验（`8085857`）均已验证；剩余高风险其他模块缺陷仍须逐项盘点，禁止据此整体标 DONE |
| P1-3 | 前端 47 条相关页面复测与缺陷修复 | frontend-ux | DOING | `npm run build` EXIT=0 + 相关页面可用 |

### 已知待关闭缺陷（来自历史证据，需在当前 HEAD 复测确认）

| 缺陷 | 严重度 | 说明 |
|---|---|---|
| 撤权后已挂起步骤仍执行并写入 | **已核实当前已拦截** | APPROVED resume 在消费审批前重新 assertGrant；`AgentRuntimeBudgetTest` 撤权零工具调用/不消费审批/DENY + 正常路径回归；受控移除 guard 时 RED，287 项全量 0 失败（2026-12-08） |
| 应用级停用不拦截 Agent 工具写入 | **已核实当前已拦截** | `AgentDisabledAppTest` 2 项回归（停用零写入+DENY、启用正常）；受控移除 gate 时 RED，恢复后 GREEN；全量后端 292 项 0 失败（2026-12-08） |
| 编辑页草稿跳页即丢 | 中（复核中） | `useDraft` 自动落盘/恢复已存在；@draft-nav 正在检验跨路由/多文档隔离，勿重复实现 |
| 无步数预算多步场景 | **部分验证** | 实预算实现已有测试；旧确定性 Mock 单步不能证真实模型多步执行，仍需真实 OpenAI 兼容多步 IT（NOT_VERIFIED） |
| 工具入参缺 JSON-Schema 类型校验 | **已实现** | `ToolArgumentValidatorTest` 覆盖类型/required/enum/边界 13 项通过（2026-12-08） |
| 拒绝步骤缺审计 DENY 明细 | **已实现** | `AgentRuntimeBudgetTest` + `McpClientServiceTest` 覆盖 APP_DISABLED/ARGUMENT_SCHEMA_INVALID DENY，28 项通过（2026-12-08） |
| 无 MCP 外部工具接入路径 | **已实现** | MCP 客户端 + Agent grantIds 透传 `b9a43fa`；`McpClientServiceTest` + `BuiltinToolExecutorExternalToolTest` 验证 |

---

## 阶段二：知识库专业能力升级

| # | 任务 | 负责 | 状态 | 完成定义 |
|---|---|---|---|---|
| P2-1 | Markdown 编辑器（Milkdown Crepe 唯一） | frontend-ux | **DONE** | 代码核实：Crepe 双向同步/LaTeX/代码块/slash/`useDraft` 草稿恢复/双主题；主工作区 `npm run build` EXIT=0（2026-12-08） |
| P2-2 | Qdrant 可选语义检索 + RRF 融合 + 降级 | kb-upgrade | **DONE** | 代码核实 `HybridKbSearchService`+`RrfFusion`；`HybridSearchFallbackTest`/`RrfFusionTest` 13 项通过（2026-12-08）。**Qdrant 在线检索仍 NOT_TESTED**（未连真实 Qdrant） |
| P2-3 | DocumentParser 统一适配（TXT/MD/HTML 原生，DOCX/PDF 预留） | kb-upgrade | **DONE** | `DocumentParserRegistry` + 明确 UNSUPPORTED；`DocumentParserTest` 7 项通过（2026-12-08 实测） |
| P2-4 | 知识图谱后端真实关系 API | kb-upgrade | **DONE** | `KbGraphService` 基于真实关系 + 跨租户 tag 过滤；`KbGraphServiceTest` 等检索聚焦共 13 项通过，后端全量 277 项通过（2026-12-08） |
| P2-5 | 知识图谱前端视图（G6） | frontend-ux | **DONE** | G6 缩放/拖拽/搜索/高亮/打开文档已存在；修复隐藏 host 导致首次 canvas 仅 100px 宽：`nextTick` 后可见再 render。独立浏览器浅/深主题实测 600×458；主工作区 `npm run build` EXIT=0（2026-12-08） |

---

## 阶段三：AI Agent 与长期记忆

| # | 任务 | 负责 | 状态 | 完成定义 |
|---|---|---|---|---|
| P3-1 | MCP 客户端（Streamable HTTP，默认关闭，走自有权限网关） | agent-memory-mcp | **DONE** | `McpClientServiceTest` 21 项通过（含 tools/list nextCursor 翻页、鉴权/审批/审计）；Agent 侧 `grant_ids` 透传修复 `b9a43fa`（2026-12-08） |
| P3-2 | 长期记忆增强（冲突/supersede/来源可信度/人工修正） | agent-memory-mcp | **DONE** | 提示词注入带来源/可信度/生效时间、同键去重；CONFIRM 限定同 scope；过期同键冲突修复 `6055d4b`；`MemoryConflictTest`+`MemoryExpiryConflictIT`(真实 MySQL) 23 项通过。并发同键竞态仍 NOT_TESTED |
| P3-3 | 工具参数 JSON-Schema 类型校验 | agent-memory-mcp | **DONE** | `ToolArgumentValidator`（类型/required/enum/边界），`ToolArgumentValidatorTest` 13 项通过（2026-12-08 实测） |
| P3-4 | 拒绝/跳过步骤写入审计 DENY 明细 | agent-memory-mcp | **DONE** | `AgentRuntimeBudgetTest`（DENY/APP_DISABLED）+ `McpClientServiceTest`（DENY/ARGUMENT_SCHEMA_INVALID）28 项通过（2026-12-08 实测） |

---

## 阶段四：前端交互与 Liquid Precision V4

| # | 任务 | 负责 | 状态 | 完成定义 |
|---|---|---|---|---|
| P4-1 | 前端依赖接入（6 个 MIT 包） | coordinator | **DONE** | `b673ba9`，build EXIT=0 |
| P4-2 | Reka UI 按需补齐无头原语 | frontend-ux | **DONE** | Reka Menu/Tooltip + `GlassSelect` 键盘/焦点/ARIA（提交 `5d88215`）；主工作区前端构建通过（2026-12-08） |
| P4-3 | Shiki 代码高亮 + KaTeX 公式 | frontend-ux | **DONE** | 已核实 Shiki fine-grained 动态加载/安全转义回退、KaTeX `trust:false`；主工作区 `npm run build` 通过（2026-12-08） |
| P4-4 | 全局命令面板 Ctrl+K | frontend-ux | **DONE** | 已核实 `GlassCommandPalette` Ctrl/Cmd+K、聚合真实应用/最近项/知识库/文件/音乐/任务并导航；主工作区 `npm run build` 通过（2026-12-08） |
| P4-5 | motion-v 决策 | coordinator | **DONE（延后）** | `DECISION-LOG.md` D-006 |

---

## 阶段五：安全与工程基础设施

| # | 任务 | 负责 | 状态 | 完成定义 |
|---|---|---|---|---|
| P5-1 | 依赖安全公告处置 | coordinator | **DONE** | `DECISION-LOG.md` D-007，不破坏性升级 + 缓解 |
| P5-2 | 安全复核（密钥/脱敏/越权/注入/SSRF/路径穿越） | 待派 | TODO | `SECURITY-REVIEW.md` |
| P5-3 | 部署与运维说明（.env.example、启动、备份、恢复、排障） | 待派 | **DONE（备份恢复已实测）** | `docs/deployment/` 01-06 全套 + `.env.example` + compose；2026-12-08 在独立 MySQL 3307 实测 `mysqldump` → 恢复：源/目标均 43 表，`mem_entry` 2=2、`sys_user` 5=5；恢复端必须带 `--default-character-set=utf8mb4`（否则 UTF-8 内容报 `Unknown command '\…'`）。隔离实例可复现启动另由 E2E 记录 |
| P5-4 | 可选组件隔离（Docker Compose profiles） | 待派 | TODO | Qdrant 等不设强制依赖 |

---

## 阶段六：交付文档

| # | 文档 | 状态 |
|---|---|---|
| D-1 | EXECUTION-STATE.md | DOING（持续更新） |
| D-2 | BASELINE-AUDIT.md | **DONE** |
| D-3 | TASK-BACKLOG.md | **DONE**（本文件） |
| D-4 | DECISION-LOG.md | **DONE**（持续追加） |
| D-5 | DEPENDENCY-REGISTER.md | **DONE**（待补新增依赖表） |
| D-6 | CHANGELOG.md | TODO |
| D-7 | VALIDATION-REPORT.md | TODO |
| D-8 | SECURITY-REVIEW.md | TODO |
| D-9 | REQUIREMENT-COVERAGE.md | TODO |
| D-10 | FINAL-DELIVERY.md | TODO |

---

## 纪律约束（全员生效）

1. 不得伪造 API 返回、模型结果、测试结果或任务完成状态。
2. 不得通过删除测试、弱化断言或跳过安全检查制造通过。
3. 共享资源（8080 后端、MySQL 主库）只允许受控访问；集成测试用独立端口与独立 schema。
4. `package.json` / `pom.xml` / `sql/schema.sql` 由主控或唯一指定写手修改。
5. 外部服务不可用时，核心系统必须仍能启动并降级。
