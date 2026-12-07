# P0 最终验收裁定（47 条）

> 裁定者：Coordinator（主控）　独立验收者：Agent-04（`agent-qa`，47 条逐条实测）
> 基线：已合并 4 名成员全部成果（`agent-basic` a0e7e51 / `agent-ai` 74f8890 / `agent-task` 81f14df / 主控 6004f14・fb40a1d）
> 明细矩阵：[qa/P0-FINAL-MATRIX.md](qa/P0-FINAL-MATRIX.md)（含"实际测试步骤/证据/未满足条件"）
> 增量证据：[evidence/INCREMENTAL-ACCEPTANCE.md](evidence/INCREMENTAL-ACCEPTANCE.md)、[evidence/regression.py](evidence/regression.py)

---

## 一、最终计数（四项合计 = 47）

| 结果 | 条数 | 占比 |
|---|---|---|
| **PASS** | **25** | 53.2% |
| **PARTIAL** | **16** | 34.0% |
| **FAIL** | **0** | 0.0% |
| **NOT_TESTED** | **6** | 12.8% |
| **合计** | **47** | 100% |

主控裁定与 Agent-04 独立验收**计数完全一致**。

### 相对上一版（PASS 21 / PARTIAL 16 / FAIL 4 / NOT_TESTED 6）的改判

| 编号 | 上版 | 终版 | 依据（谁实测） |
|---|---|---|---|
| AC-EXT-001 | FAIL | **PASS** | 停用 kb → `PARTIAL/STEP_SKIPPED_ALL`、artifacts=0、文档 0→0、审计 `kb.create_note/DENY`；启用 → SUCCEEDED、文档 0→1（主控 + Agent-04 双份） |
| AC-TASK-007 | FAIL | **PASS** | 通知自动投递、`unreadCount` 正常、`read-all` 生效、清送达标记重投后仍 1 条（`dedupe_key` 唯一键）（主控 + Agent-04） |
| AC-CORE-001 | FAIL | **PASS** | 停用后启动器卡片变 disabled、快捷入口消失、直接访问 `/kb` → `/workspace?disabledApp=kb`（本项由主控实现修复，Agent-04 独立复测） |
| AC-MUSIC-001 | PARTIAL | **PASS** | Agent-04 自建 8s WAV 实测：播放 0.43s(paused=false) → SPA 切 `/kb` → **3.34s, paused=false**（跨页不断播） |
| AC-AGENT-004 | FAIL | **PARTIAL** | 预算 4 类原因码实测均能终止且**工具派发 0 次**；但「maxSteps=2 + 三步计划」在 Mock 规划器恒 1 步下**无法构造**，多步上限仅单测补偿 |

> 说明：主控最初倾向把 AC-AGENT-004 判 PASS，但 Agent-04 指出验收原文要求「步数设为 2、最多派发 2 步」这一具体场景不可构造，**判 PARTIAL 更诚实**。本裁定采纳独立验收意见。

---

## 二、16 条 PARTIAL 的具体缺口

| 编号 | 缺口 |
|---|---|
| **AC-AGENT-004** | 预算机制与 4 类终止原因码实测生效且零派发；但「步数=2 + 三步骤、最多派发 2 步」因 Mock 规划器恒 1 步不可构造（单测补偿） |
| **AC-CORE-004** | 草稿不丢、隔离正确、点开文档逐字恢复+提示；但 **F5/切页返回不自动重开编辑区**，需再点一次 |
| AC-CHAT-002 | 「真实断网」未构造（以主动取消等价覆盖） |
| AC-CHAT-004 | QA 模式零写入 ✔；AGENT 模式不建 task_run（会话与 Agent 链路未打通） |
| AC-TOOL-002 | 计时器状态机全通；「结束只提醒一次」缺通知通道联动验证 |
| AC-MUSIC-003 | 队列结构与 Range 206 正常；「两曲连播后停止 + 拖动续播」未端到端实测 |
| AC-AUTH-003 | 撤权后批准 → 零写入已实测；「审批目标 A 改 B」需改库，按纪律未测（单测补偿） |
| AC-SYS-001 | 掩码与审计脱敏 ✔；`/sys/config`、`/sys/export` 接口不存在（404） |
| AC-PROV-002 | mock probe 正常；AUTH_FAILED/TIMEOUT/RATE_LIMITED 三类错误无真实端点 |
| AC-PROV-004 | 取消保留半段 ✔；「上游断网」未构造 |
| AC-AGENT-001 | 空资料不读文件 ✔；补选后计划未映射出 file.* 步骤 |
| AC-AGENT-002 | 停用工具零写入 ✔；审计缺拒绝步骤的 DENY 明细 |
| AC-AGENT-005 | 正常路径 `verified=true` ✔；负向分支未构造 |
| AC-AGENT-006 | 单记录与取消 ✔；「写入后暂停继续」当前状态机不可达（PAUSE 409） |
| AC-MEM-001 | 新会话注入 CONFIRMED ✔；无删除会话接口（DELETE 405），「删除前提示」无从实现 |
| AC-MEM-005 | 外发开关双向 ✔；Mock 下仍注入，真实外部模型「不带该条目」未实测 |

---

## 三、6 条 NOT_TESTED（外部依赖 / 纪律限制，均附补偿证据）

| 编号 | 原因 |
|---|---|
| AC-PROV-006 | 无真实供应商凭据，无法注入模型超时 |
| AC-AGENT-003 | 需改库篡改审批指纹（按纪律禁止），单测 `AuthzPortImplTest` 3 处断言补偿 |
| AC-AGENT-007 | 需在 DISPATCHED 状态重启注入中断 |
| AC-TASK-005 | 需重启 + 双工作者并发（已做条件 SQL 级租约互斥验证：A=1 / B=0） |
| AC-EXT-002 | 工具仅 Agent 内部调用，无法注入非法类型；代码亦无 JSON-Schema 类型校验 |
| AC-EXT-005 | 无 MCP/外部工具接入路径，场景不可构造 |

---

## 四、主控自证（不依赖子 Agent 自述）

独立抽查 **13/13 全 PASS**：认证 401、越权 404、ngram 检索带出处、记忆 CONFIRMED、**幂等键重复 409**、通知接口、番茄钟 RUNNING、音频 `audio/wav`、**Range 206**、审计可查、**错误码 404/405/400**。
回归基线 `evidence/regression.py` **14/14**。

## 五、质量指标

| 指标 | 结果 |
|---|---|
| 后端单测 | **65 例全绿**（24 → 65） |
| 前端构建 | `vue-tsc --noEmit && vite build` **EXIT=0** |
| 回归基线 | **14/14** |
| 崩溃恢复 | **8/8 PASS**（隔离实例 8082 + 独立 schema） |
| OpenAPI | **61 路径**（登记 `/tasks/notifications`、`/tasks/notifications/read-all`） |
| 回滚 | tag `p0-final-baseline` + 逐阶段提交 |

## 六、能否宣布 P0 完成

**4 条补全需求全部实现并实测通过；47 条中 FAIL 归零。但仍有明确阻塞项，不能宣布"全部强制条件通过"：**

1. **真实模型能力未验证**（无合法凭据 → PROV-006 / MEM-005 外发 / PROV-002 错误分类受影响）
2. **PARTIAL 中 5 条是真实功能缺口**：AGENT-001（计划不映射文件）、AGENT-006（写入后不可暂停）、MEM-001（无会话删除）、SYS-001（无配置/导出接口）、CORE-004（不自动重开）
3. **检查器限制型 PARTIAL/NOT_TESTED 3 条**：AGENT-003（禁改库）、AGENT-007（禁故障注入）、TASK-005（禁双实例）
4. **MUSIC-003 缺端到端播放复测**（可用一次独占浏览器窗口补齐）

> 结论表述建议：「P0 功能已补全，47 条验收 FAIL 归零，PASS 25 / PARTIAL 16 / NOT_TESTED 6；剩余未通过项集中于真实模型凭据缺失、5 处功能细化缺口，以及 3 处受测试纪律限制无法注入的场景。」
