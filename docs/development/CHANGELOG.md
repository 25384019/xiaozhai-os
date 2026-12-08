# CHANGELOG · 变更记录

格式：按时间倒序，每个可独立验证的变更一组。
每条必须能对应到 git 提交或明确的工作区改动，不写「预计/计划」。

---

## [未发布] 2026-12-08

### 新增 · 前端依赖（提交 `b673ba9`）

| 包 | 版本 | 许可 | 用途 |
|---|---|---|---|
| @milkdown/crepe | 7.24.0 | MIT | Markdown 所见即所得编辑器（唯一编辑器） |
| @milkdown/vue | 7.24.0 | MIT | Milkdown 的 Vue 3 绑定 |
| katex | 0.19.1 | MIT | 数学公式渲染 |
| shiki | 4.6.1 | MIT | 代码块高亮 |
| reka-ui | 2.12.0 | MIT | 无头交互原语（焦点/ESC/键盘/ARIA） |
| @antv/g6 | 5.1.1 | MIT | 知识图谱可视化 |

- 装包实测：`added 328 packages`
- 兼容性核验：Vue 实际 **3.5.47** ≥ reka-ui 要求 `>= 3.5.22`
- 构建验证：`npm run build` **EXIT=0**
- `package-lock.json` 已同步

### 新增 · 执行记录文档

- `docs/development/BASELINE-AUDIT.md` —— 工程基线审计（技术栈、构建测试、风险）
- `docs/development/DEPENDENCY-REGISTER.md` —— 依赖登记与开源组件采用/延后/拒绝决策
- `docs/development/DECISION-LOG.md` —— 技术决策记录（D-001 ~ D-010）
- `docs/development/TASK-BACKLOG.md` —— 任务切片与状态
- `docs/development/EXECUTION-STATE.md` —— 断点续跑状态
- 本文件

### 变更 · 事实纠正（对调研报告）

- 报告称「Milkdown Crepe 内置流式 AI 辅助编辑与内联 Diff 审阅浮层」→ **不成立**。
  Crepe 7.24.0 的 `dependencies` 中无任何 AI 包，详见 `DECISION-LOG.md` D-004。
- 报告称 Shiki v3 / Milkdown v7.23.x → 实测最新分别为 **4.6.1 / 7.24.0**。

### 变更 · 安全公告登记（不破坏性升级）

- `npm audit` 9 项（1 high / 4 moderate / 4 low）。
- `vite` 全部公告影响 `<=6.4.3`，Vite 5 分支无修复版；`vue-tsc` 需 2→3 大版本。
- 决策：**不做 `audit fix --force`**，登记缓解措施，升级作为独立技术任务。详见 `DECISION-LOG.md` D-007。

### 内部 · 蜂群执行异常

- `backend-fixes` 成员首次执行失败且无产出（worktree 干净、无提交、无汇报），已 kill 回收，工作区已清理。重新聚焦后再派单，不计入任何功能完成。

---

## [未发布] 2026-12-08 · 本次完整交付（`dc3433a` → `2b5819f`）

### 新增 · 知识库升级（merge `3cd4822`）
- 可选 Qdrant 语义检索（零新增 Maven 依赖）、RRF 混合检索、`KEYWORD_FALLBACK` 真实降级
- DocumentParser 统一适配；知识图谱（真实标签 + 双向链接）；索引后台任务与一致性核对
- schema 追加 4 张表（39 → 43），既有表未动

### 新增 · Agent / 记忆 / MCP（merge `721d5ef`）
- MCP 客户端（JSON-RPC 2.0 over Streamable HTTP），默认关闭，权限网关 + 审批不可绕过
- ToolVisibilityPort 跨用户工具隔离（fail-closed）
- 记忆 SUPERSEDED 的 `valid_to`、来源可信度分层、使用日志、外发双闸门
- JSON-Schema 工具参数校验

### 新增 · 前端 UX（merge `2bb9fc7`）
- Milkdown Crepe 编辑器、KaTeX、Shiki、Reka UI 原语、Ctrl+K 命令面板、G6 图谱
- 保留自研 Liquid Precision V4 视觉，无 UI 框架

### 修复 · 安全（merge `0688589` + `a3bf27b`）
- S-1 主密钥生产 fail-fast、H-1 多版本 keyring + 幂等重加密
- H-2 登录限流、H-3 撤销授权不回滚
- M-1 上传回放、M-5 planSteps 生产禁用、M-7 流式摘要、M-10 安全响应头

### 修复 · P0 尾部（merge `6b152fe`）
- AC-CHAT-004：会话 AGENT 模式建真实 task_run（kernel `TaskRunPort`）
- AC-TOOL-002：计时器到期写 `ws_notification`，唯一键保证只提醒一次
- 到期推进独立事务（`REQUIRES_NEW`），避免 409 回滚已发提醒

### 新增 · 部署运维（merge `531d5ae`）
- Compose core/extras 分 profile、`.env.example`、备份/恢复/排障/校验文档、58 条静态断言

### 验证
- 后端：**274 通过 / 14 跳过 / 0 失败**；P0 E2E 补测 7/7 通过
- 前端：`npm run build` **EXIT=0**
- P0 47 条：**PASS 41 / PARTIAL 1 / FAIL 0 / NOT_VERIFIED 5**

---

## 基线（本次任务开始前，提交 `dc3433a`）

- 后端：Spring Boot 3.3.5 / Java 17 / MyBatis-Plus 3.5.9，211 个 Java 文件
- 前端：Vue 3.5 / TS / Vite 5 / Pinia / vue-router，15 页面 + 40+ 自研组件
- 数据库：MySQL 39 张表
- 基线测试：后端 69 通过 / 10 跳过 / 0 失败；前端 build EXIT=0
- P0 历史验收（旧基线 `13d2f11`）：PASS 25 / PARTIAL 16 / FAIL 0 / NOT_TESTED 6 —— 已被后续提交部分修复，需重新核验
