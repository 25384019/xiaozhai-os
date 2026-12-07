# XiaoZhaiOS P0 验收统计与未通过项归因

- 文档编号：`implementation-review/requirements/P0-SUMMARY`
- 输入：`P0-ACCEPTANCE-MATRIX.md`（47 条逐条矩阵）
- 生成时间：2026-12-07（Asia/Shanghai）
- 被测环境：后端 `127.0.0.1:8080`、MySQL 3307、前端 `127.0.0.1:5173`（运行中，未重启）
- 测试账号：`demo_alice` / `demo_bob`（`Password123!`）

---

## 一、总体统计

| 结果 | 条数 | 占比 | 含义 |
|---|---|---|---|
| **PASS** | **19** | 40.4% | 已实测通过，或代码路径可完全确定（1 条依赖同 swarm 浏览器实测证据） |
| **PARTIAL** | **16** | 34.0% | 主路径可用，但验收原文中的子句未满足 / 前端未接线 / 异常路径未实现 |
| **FAIL** | **6** | 12.8% | 实测不满足验收条件，或功能整体缺失 |
| **NOT_TESTED** | **6** | 12.8% | 需改库/重启/注入故障/真实外部凭据，本 Agent 无权执行 |
| 合计 | **47** | 100% | P0 全集 |

**一句话结论**：P0 的「能跑通的主线」基本成立（19 PASS，涵盖认证隔离、知识库检索与删除即不可搜、文件往返、审批与产物核验、任务与待办隔离、记忆隔离与过期过滤）；**真正的扣分点集中在 6 条 FAIL**：移动端草稿、单位换算工具、**撤权未阻止已挂起步骤（安全）**、步数上限、应用级停用不拦截工具写入、通知投递缺失。

---

## 二、按领域分布

| 领域 | P0 条数 | PASS | PARTIAL | FAIL | NOT_TESTED |
|---|---|---|---|---|---|
| CORE（工作台/启动器） | 3 | 1 | 1 | 1 | 0 |
| CHAT（会话/引用/中断） | 4 | 2 | 2 | 0 | 0 |
| KB（知识库/版本/导入导出） | 4 | 4 | 0 | 0 | 0 |
| FILE（文件/配额/越权） | 2 | 1 | 1 | 0 | 0 |
| TOOL（换算/计时） | 2 | 0 | 1 | 1 | 0 |
| MUSIC（播放/曲库/Range） | 3 | 2 | 1 | 0 | 0 |
| AUTH（认证/隔离/审批） | 3 | 2 | 0 | 1 | 0 |
| SYS（脱敏/审计回溯） | 2 | 1 | 1 | 0 | 0 |
| PROV（供应商/模型切换） | 5 | 2 | 2 | 0 | 1 |
| AGENT（规划/工具/审批/恢复） | 8 | 1 | 4 | 1 | 2 |
| MEM（长期记忆） | 4 | 1 | 3 | 0 | 0 |
| EXT（工具权限/外部通道） | 3 | 0 | 0 | 1 | 2 |
| TASK（待办/任务/通知） | 4 | 2 | 0 | 1 | 1 |
| **合计** | **47** | **19** | **16** | **6** | **6** |

---

## 三、FAIL 归因（6 条，按严重度排序）

### F-1｜AC-AUTH-003 —— 撤权后已挂起步骤仍会执行并写入（**P0 安全相关，最高优先级**）
- **现象**：任务停在 `WAITING_APPROVAL` → 撤销 `KB-WRITE` 授权（`grt_2cc73ed5…` → REVOKED v2，ACTIVE KB-WRITE 清零）→ 再批准审批单 → 任务仍 `SUCCEEDED`、`artifacts[].verified=true`，KB 文档数 **30→31（真实写入 1 篇）**。
- **证据**：`_probe/probe7.out.txt` A3.1–A3.10（含事件序列 `approval.consumed → step.dispatched → step.succeeded → task.completed`）。复测两次（`probe6` A3.5、`probe7` A3.8）结论一致。
- **根因（代码）**：`agent/service/AgentRuntimeService.java`
  - `dispatch()` 在步骤状态 `PENDING` 时才调用 `assertGrant(...)`（`:355-365`）；
  - 步骤进入 `WAITING_APPROVAL` 后走 `resumeWithApproval()`（`:416-498`），`APPROVED` 分支只做「重算指纹 → 消费审批 → `executeStep`」（`:447-478`），**全路径没有再次校验授权**。
- **影响**：授权撤销对「已排队/已挂起」的高风险写操作无效，与验收条件「撤权后排队步骤被阻止」正相反；也是「最小权限可即时收回」承诺的破口。
- **建议修法**：在 `resumeWithApproval` 的 `APPROVED` 分支、消费审批**之前**重新 `assertGrant(run, definition, args)`；失败即 `parkForClarification`（保持与首次派发一致的语义），并补一条「撤权后批准必被拒」的集成测试。
- **备注**：该 FAIL 的前半句「审批删除 A 后工具改为 B 无法执行」需改库构造，按裁决标 NOT_TESTED（见 #31），代码路径与单测可作补偿证据。

### F-2｜AC-EXT-001 —— 停用「知识库应用」不拦截 Agent 工具写入
- **现象**：`PATCH /workspace/apps/kb {enabled:false}` 后，`/workspace/apps` 与 `/auth/me.enabledApps` 均为停用，但 `GET /extensions/tools` 中 `kb.create_note` 仍 `enabled=true`；建 Agent 任务并批准后 **SUCCEEDED、artifacts=1、文档数 32→33**。
- **根因**：应用级开关（`core/service/WorkspaceService.java:62-94`）与工具级开关（`extension/service/ToolCatalogService.java:156` + `AgentRuntimeService.java:330-333`）**是两套独立状态，无联动**。
- **对照**：用户级停用工具时，`AgentRuntimeService` 会 `skipStep(TOOL_DISABLED_BY_USER)`、零写入（`_probe/probe6.out.txt` AG2.2–2.3）——说明「拦截能力」存在，只是没有接到应用级开关上。
- **建议**：执行前把「资源域对应应用是否启用」纳入 `assertGrant`/dispatch 前置检查（如 KB 域检查 `apps.kb.enabled`），或在停用应用时级联停用该域工具。

### F-3｜AC-CORE-004 —— 移动端草稿不持久化，一跳页即丢
- **现象**：`KbView` 编辑器状态（`editorTitle/editorContent/editorVersion`）为组件内 `ref`（`views/KbView.vue:31-34`），`WorkspaceShell` 的 `<router-view/>` 无 `keep-alive`（`layouts/WorkspaceShell.vue:61-63`），全仓无草稿 localStorage/sessionStorage 实现 → 从编辑页打开播放器（跳 `/music`）再返回，未保存内容丢失。
- **附加**：P0 前端没有「窄屏」适配层（无断点/移动端布局），验收原文的「窄屏」前提也不成立。
- **建议**：给编辑页加 `onBeforeRouteLeave` 暂存 + 返回时恢复；或引入 `keep-alive`；并补移动端断点。

### F-4｜AC-TOOL-001 —— 单位换算/计算器类工具整体缺失
- **证据**：`GET /extensions/tools` 仅 5 个 Agent 工具（`file.read_meta`、`kb.create_note`、`kb.read_doc`、`kb.search`、`task.create_todo`）；前端 14 页无计算器/换算页；全仓检索 `convert/换算/calculator/千米` 无实现。
- **定性**：**未排期实现**（不是缺陷）。P0 验收目标与当前 14 页实现范围不一致，需要产品侧确认：要么补工具与页面，要么把该条移出 P0。

### F-5｜AC-AGENT-004 —— 无「步数预算」实现
- **证据**：全仓检索 `maxSteps / stepLimit / max_steps` 无命中；规划器 `AgentPlanner` 恒产 1 步（`probe6` AG1.2 `steps=1`）。既然没有 3 步的计划，也谈不上「最多派发 2 步 + 终止原因」。
- **建议**：在 `AgentRun.allowed_scope` 增加 `maxSteps`，规划/派发循环处做预算扣减，并写 `task.step_budget_exhausted` 事件承载终止原因。

### F-6｜AC-TASK-007 —— 通知投递与重送通道未实现
- **证据**：`notificationPending` 恒为 `true`（`probe5` TASK2.2/TASK7.1 均为 True），无任何通知投递/重送接口；`notification_delivered_at` 只有读取（用于算 pending），没有写入路径。
- **满足部分**：历史仍显示成功 + 产物可打开（`artifacts.verified=true`）。
- **建议**：P0 若不做通知通道，应把该条降级或明确「P0 只保证任务终态与产物可查，通知不在范围」。

---

## 四、PARTIAL 归因（16 条，按根因归类）

### A. 「后端已实现、前端未接线 / 未联动」（4 条）
| 编号 | 缺口 |
|---|---|
| AC-CORE-001 | 应用停用后端状态正确，前端启动器不隐藏、路由无禁用守卫 → 直接入口可打开 |
| AC-CHAT-004 | QA 零写入 ✔；AGENT 模式**不建 task_run**（真正入口是 `POST /tasks/runs`），执行模式没有任务记录 |
| AC-MEM-001 | 新会话能注入 CONFIRMED 记忆 ✔；但**无删除会话接口**（`DELETE /chat/sessions/{id}` → 500），「删除前提示独立记忆关系」无从实现 |
| AC-AGENT-006 | 写入完成后任务立即终态，`pause` 返回 409「任务已结束」→「写入后暂停并继续」在该状态机下不可达；单记录与取消后无新步骤已满足 |

### B. 「只做了主路径、异常/负向路径缺失」（6 条）
| 编号 | 缺口 |
|---|---|
| AC-AGENT-002 | 停用工具→`SKIPPED`、零写入 ✔；但**未注册工具路径未实测**，且**审计表只记 task.lifecycle/task.create，没有拒绝步骤的 DENY 明细**（只有事件流） |
| AC-AGENT-005 | 正常路径 `verified=true` ✔；「工具称已生成而笔记不存在」的负向分支未构造（代码有 `ToolVerificationException` 分支） |
| AC-MEM-004 | 冲突检测 `CONFLICT_PENDING` ✔、新值可注入 ✔；但 CONFIRM 新值**不会关闭旧值**（旧条仍 CONFIRMED、`validTo` 空、同时注入）→「历史按当时有效期可解释」未实现 |
| AC-MEM-005 | 外发开关双向 ✔、本地可读 ✔；但 Mock 下仍注入，**外部模型下的「不带该条目」未测**（无真实供应商） |
| AC-PROV-002 | mock probe 能力快照 ✔；**AUTH_FAILED/TIMEOUT/RATE_LIMITED 三类错误未实测**（无真实端点） |
| AC-PROV-004 | 取消 → CANCELLED 且保留半段 ✔、完成后再取消不改写 ✔；**「断网」场景未构造** |

### C. 「验收原文的子句依赖未实现的能力」（4 条）
| 编号 | 缺口 |
|---|---|
| AC-TOOL-002 | 45 分钟倒计时/暂停/恢复/取消全部 ✔；**「结束只提醒一次」无通知通道** |
| AC-MUSIC-003 | 队列 `SEQUENCE/currentIndex/positionSec` 结构 ✔、前端 onSeek ✔；**「两首后停止」「拖拽续播」未端到端播放实测** |
| AC-SYS-001 | 供应商掩码 + 审计脱敏 ✔；**系统无「读取配置」「普通数据导出」接口**，两子句无法验 |
| AC-FILE-004 | artifact 唯一且可按 taskRunId 定位 ✔；**`Idempotency-Key` 未实现**（服务端忽略），重复提交产物未构造 |

### D. 「已实测主路径但证据为跨成员引用」（2 条）
| 编号 | 说明 |
|---|---|
| AC-MUSIC-001 | 依赖 Agent-01 浏览器实测（`currentTime 0.95s→1.94s`、`paused=false`）；本 Agent 只复核了接口 Range 与组件挂载位置 |
| AC-CHAT-002 | 「断网」以「主动取消」等价验证；SSE 断线续传仅代码核对 |

> 另：AC-AUTH-002 的 PARTIAL 边界在矩阵里记为 PASS（越权全 404），但需注意记忆 PATCH 在**缺少 expectedVersion 时返回 400 而非 404**——不泄露存在性，但错误码与「统一隐身 404」的口径不一致，建议参数校验放在归属校验之后。

---

## 五、NOT_TESTED 归因（6 条）与补偿证据

| 编号 | 未测原因（权限边界） | 补偿证据 |
|---|---|---|
| AC-AGENT-003（审批目标被改） | 需直接改 `auth_approval.canonical_params_hash` 或 `agent_step.args_json`；按 Coordinator m33 裁定**禁止改库** | 代码：`AgentRuntimeService.java:449-460` 重算指纹 + 不等即 `APPROVAL_MISMATCH` + `approval.mismatch` 事件；`AuthzPortImpl.java:80-119` 五元组二次校验 + CAS；单测 `AuthzPortImplTest` 3 处 APPROVAL_MISMATCH 断言；实测相邻证据「审批单二次消费 → 409」 |
| AC-AGENT-007（提交与回执间重启） | 需重启服务注入 DISPATCHED 中断 | 代码：`AgentRuntimeService.java:380-410` `recoverDispatchedStep`（无回执→PENDING_RECONCILE；有 SUCCEEDED→认成功；其余→FAILED 不重试）+ `:507-524` 在途回执先落库 |
| AC-TASK-005（重启 + 双工作者） | 需重启 + 双实例并发 | 代码：`task/executor/TaskLeaseScheduler` 条件更新抢租约（影响行数==1 才执行）；Agent-04 的 DB 侧只读/并发结论（`docs/implementation-review/db/`） |
| AC-PROV-006（工具写入后模型超时续接） | 无真实供应商、无故障注入能力 | 代码：`POST /tasks/runs/{id}/provider`（`TaskRunController.java:98`）+ `SwitchProviderRequest`；`AgentRuntimeService` 只在恢复边界生效，不重放已完成步骤 |
| AC-EXT-002（工具入参类型错误） | 工具只由 Agent 内部调用，外部无法注入非法类型 | 代码：`agent/tool/BuiltinToolExecutor.java:82-84/129/157/174/192` 仅做必填/空值校验，**无 JSON-Schema 类型校验**（即「字段类型错误」这一能力本身缺失） |
| AC-EXT-005（外部文档诱导越权读取） | 无 MCP/外部工具接入实现，场景不可构造 | `GET /extensions/tools` 仅 5 个内置工具，无外部工具注册/导入路径 |

---

## 六、缺陷清单（供主控排修）

| # | 编号 | 缺陷 | 严重度 | 建议动作 |
|---|---|---|---|---|
| 1 | F-1 | 撤权后已挂起步骤仍执行并写入 | **P0 高（安全）** | `resumeWithApproval` 的 APPROVED 分支补 `assertGrant`，并加回归测试 |
| 2 | F-2 | 应用级停用不拦截 Agent 工具写入 | P1 中 | 执行前置检查纳入「资源域应用是否启用」 |
| 3 | F-3 | 移动端/编辑页草稿不持久化，跳页即丢 | P1 中 | 路由离开暂存 + 返回恢复（或 keep-alive） |
| 4 | — | 无「删除会话」接口（`DELETE /chat/sessions/{id}` → 500） | P2 低 | 补 404 映射或实现接口（影响 AC-MEM-001） |
| 5 | — | 未匹配路由偶发 500（`/tasks/runs//pause` 等空路径参数；`/tools/timers` 列表） | P3 低 | `GlobalExceptionHandler` 补 `NoResourceFoundException → 404`（Agent-05 已报同类） |
| 6 | — | `Idempotency-Key` 未实现 | P3 低 | 在写接口加去重表或明确声明不支持（影响 AC-FILE-004） |
| 7 | — | 记忆 PATCH 缺参返回 400 早于归属校验 | P3 低 | 调整校验顺序，统一 404 隐身 |
| 8 | — | 审计缺「拒绝步骤」DENY 明细 | P2 低 | `skipStep`/`failStep(TOOL_*)` 补审计记录（影响 AC-AGENT-002） |
| 9 | — | 无步数预算 | P2 中 | 规划/派发加 `maxSteps` 与终止原因（AC-AGENT-004） |
| 10 | — | 通知投递/重送通道缺失 | P2 中 | 或实现最小通道，或把 AC-TASK-007 移出 P0 |

---

## 七、复核方式（可复跑）

```powershell
# 1) 证据脚本（只读 + 仅创建自己的测试数据）
powershell -NoProfile -ExecutionPolicy Bypass -File `
  E:\java-training\workspace\docs\implementation-review\requirements\_probe\probe7.ps1
# 输出：...\_probe\probe7.out.txt（含 AUTH-003 撤权复测的关键 FAIL 证据）

# 2) 单点复现 F-1（撤权后批准仍写入）
#    POST /api/v1/tasks/runs {goal:"帮我写一篇笔记…", grantIds:[<KB-WRITE>]}
#    等待 subStatus=WAITING_APPROVAL
#    POST /api/v1/auth/grants/{grantId}/revoke            -> status REVOKED
#    POST /api/v1/auth/approvals/{approvalId}/decision {decision:"APPROVED"}
#    GET  /api/v1/tasks/runs/{taskRunId}                  -> 实测 SUCCEEDED + artifacts.verified=true
```

- **统计复核**：`P0-ACCEPTANCE-MATRIX.md` 中 `| PASS |`=19、`| PARTIAL |`=16、`| FAIL |`=6、`| NOT_TESTED |`=6，合计 47。
- **证据完整性**：每条 PASS 均可在 `_probe/probe*.out.txt` 找到对应请求/响应原文；跨成员引用的两条已注明来源文件。

---

## 八、诚实声明

1. 本报告未修改任何源码、配置、表结构，未重启任何服务；所有动作经 HTTP API 完成，测试数据经 API 创建并尽量复位。
2. **真实模型调用 0 次**（环境全部为 `DeterministicMockProvider`，`isMock=true`）；真实供应商因 SSRF 门禁在本沙箱无法新建，相关子句一律标 PARTIAL/NOT_TESTED，不伪称已测。
3. 6 条 NOT_TESTED 均给出「未测原因 + 代码/单测补偿证据」，不从缺口角度隐藏。
4. 审查窗口内主控对后端做过修复（`sourceType` 枚举校验、`GET /kb/documents` 缺参 400、`DELETE /memories` 真必填），本报告均按最终实测判定，**未把已修项记为现存缺陷**。
5. 输入路径更正：派单中的 `08-governance/01-master-traceability-matrix.csv` 不存在，实际为 `01-requirements-traceability-matrix.md`（FR→AC 索引，无实现位置列），故矩阵中的实现位置由本 Agent 逐文件核对补全。
