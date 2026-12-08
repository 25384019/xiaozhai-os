# BASELINE-AUDIT · 工程基线审计

- 审计时间：2026-12-08（Asia/Shanghai）
- 审计者：Coordinator（主控）
- 工程根：`E:\java-training\workspace`（独立 git 仓库，分支 `master`，工作区干净）
- 基线提交：`dc3433a`（工作区整理）
- 说明：所有结论均来自本机实际命令输出，不引用未核实的调研数据。

## 一、仓库结构

| 目录 | 内容 | 状态 |
|---|---|---|
| `workspace/` | 工程唯一权威（backend / frontend / sql / docs） | 独立 git 仓库，master |
| `requirements/` | 需求与前期设计文档（含 47 条验收标准） | 只读参考 |
| `ui-library/` | XiaoZhai-UI v0.1~v0.4、open-motion、动效 skills | 只读参考 |
| `archive/` | 旧代码快照 | 禁止开发 |
| `_scratch/` | 历史一次性验证脚本 | 非工程代码 |

## 二、实际技术栈（已从构建文件核实）

### 后端 `backend/pom.xml`
- Java 17（本机 `java version "17.0.6"`）
- Spring Boot **3.3.5**（parent）
- MyBatis-Plus **3.5.9**（`mybatis-plus-spring-boot3-starter`）
- Spring Security（Bearer Token 无状态认证 + BCrypt）
- MySQL Connector/J（runtime）
- Lombok（optional）、spring-boot-starter-test、spring-security-test
- **无** AI 框架依赖（无 LangChain4j / Spring AI）、无向量库客户端、无 MCP SDK
- 源码规模：**211 个 Java 文件**，13 个业务模块：
  `agent 27 / auth 14 / chat 21 / core 23 / extension 10 / file 16 / kb 16 / kernel 19 / memory 11 / provider 20 / sys 7 / task 26`

### 前端 `frontend/package.json`
- Vue **3.5.13**、TypeScript **5.6.3**、Vite **5.4.11**、Pinia **2.2.6**、vue-router **4.4.5**
- **无** UI 组件库、无 Markdown 编辑器、无动画库、无数学渲染库、无图谱库
- 结构：15 个页面视图（含计算器）、40+ 自研控件组件（`components/xiaozhai-ui/*`）、
  `components/biz/*`、`layouts/WorkspaceShell.vue`、`api/{http,sse,types}.ts`、`stores/{auth,player}.ts`

### 数据库
- 本机运行：MySQL **9.3.0**，端口 **3307**，库 `xiaozhaios`（另有历史隔离库 `xiaozhaios_agt03`、`xiaozhaios_aibudget`）
- `sql/schema.sql`：**39 张表**，InnoDB / utf8mb4；`kb_chunk` 含 ngram 全文索引
- 注意：设计文档写 MySQL 8.0，本机实际是 9.3；未据此做任何升级/迁移

### 运行环境
- Maven **不在 PATH**，实际位于 IntelliJ 内置：`C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd`
- Node **24.14.0** / npm **11.9.0** / Python **3.13.3**
- 后端 **已在 8080 运行**（PID 23224，健康检查 `{"status":"UP"}`）
- 前端 **未运行**

## 三、实际构建与测试结果（本次实测）

| 项目 | 命令 | 结果 |
|---|---|---|
| 后端单测 | `mvn -o test` | **Tests run: 69, Failures: 0, Errors: 0, Skipped: 10** → BUILD SUCCESS |
| 前端类型检查+构建 | `npm run build` | `vue-tsc --noEmit && vite build` **EXIT=0**，1.61s |

> 10 个 Skipped 来自 `TaskReliabilityIntegrationTest`（需独立 DB 环境的集成测试，默认跳过）。
> `mvn` 经 PowerShell 管道会把 stderr 当成错误返回 exit 1，但 Maven 本身是 BUILD SUCCESS，需按输出判定。

## 四、P0 验收基线（历史记录，非当前结论）

`docs/implementation-review/P0-final/P0-FINAL-VERDICT.md`（基线 `13d2f11`）：
**PASS 25 / PARTIAL 16 / FAIL 0 / NOT_TESTED 6（合计 47）**。

**该文档相对 HEAD 已过期**：其后还有提交
`2d4d63f`（多步规划器+步数预算、会话删除、sys config/export）、
`4a50f9b`（AGENT-001 file.read_meta、AGENT-006 写入后暂停）、
`b8d9b92`（MUSIC-003 playMode）、`0060eb4`（真实模型接入 allowlist）。
因此 47 条必须**重新核验**，不得直接引用旧结论。

## 五、已确认的能力缺口（静态检索证据）

全仓检索 `mathml|katex|shiki|milkdown|reka|motion|qdrant|mcp`：**无任何命中**（除 CSS 变量名 `--xz-motion-*` 与 `prefers-reduced-motion`）。
即：数学公式渲染、代码高亮、Markdown 编辑器、无头组件库、动画引擎、向量检索、MCP 均**尚未接入**。

## 六、主要风险与阻塞

| # | 风险 | 影响 | 处理 |
|---|---|---|---|
| R1 | 无真实模型供应商凭据；出站 SSRF 白名单为空 | 真实模型/错误分类/外发门禁无法实测 | 标 NOT_VERIFIED，Mock 实测，不伪造 |
| R2 | 8080 后端为共享实例 | 多名成员并发重启会造成互相干扰 | 成员不得重启 8080；集成测试用独立端口+独立 schema |
| R3 | MySQL 为共享外部服务 | 并发写库互相污染 | 只安排受控写手；测试数据自建自清 |
| R4 | 前端依赖改动会影响全部前端切片 | 冲突 | `package.json` 由主控独占修改 |
| R5 | Maven 不在 PATH | 命令失败 | 统一使用 IntelliJ 内置 mvn 绝对路径 |
| R6 | 调研 PDF 自称未读取子目录源码 | 其版本/性能/许可数据不可直接采信 | 逐项以官方来源核实后再决策 |

## 七、结论（G0）

**G0 满足**：工程可编译、可测试、可启动，基线明确，可以进行后续开发与验证。
