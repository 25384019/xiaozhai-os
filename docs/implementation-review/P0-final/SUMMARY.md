# P0 功能补全与最终验收 · 总结报告

> 阶段：P0 功能补全、可靠性强化与最终验收
> 工程根：`E:\java-training\workspace`｜基线 tag：`p0-final-baseline`
> 环境：Spring Boot 3.3.5 / Java 17 / MySQL 9.3（独立实例 127.0.0.1:3307，**官方 MySQL93 全程未触碰**）/ Vue 3 + Vite 5

---

## 一、蜂群执行结果（真实，4 名成员全部交付）

| 成员 | 职责 | 模型 | 结果 |
|---|---|---|---|
| `agent-basic` (Agent-01) | AC-CORE-004 草稿持久化 + AC-TOOL-001 计算器/换算 | a088/deepseek-v4.1-flash-1017 | ✅ 已合并 `a0e7e51` |
| `agent-ai` (Agent-02) | AC-AGENT-004 执行预算 + AC-EXT-001 + DEF-014/018 | 同上 | ✅ 已合并 `74f8890` |
| `agent-task` (Agent-03) | AC-TASK-007 通知中心 + 崩溃恢复 8 项 | 同上 | ✅ 已合并 `81f14df` |
| `agent-qa` (Agent-04) | 独立质量验收（47 条矩阵） | 同上 | ✅ `inherit` 只读验收 |

**4 名成员全部使用主代理同源模型**（`a088/deepseek-v4.1-flash-1017`），无模拟、无伪造。

---

## 二、4 条 P0 补全需求的实现与验证

### AC-CORE-004 移动端草稿持久化 ✅
- **实现**：`useDraft.ts`（ownerId+docId 双段隔离 key、800ms 防抖、身份二次校验）
- **实测**（本喵真实浏览器）：
  - 自动保存：输入 1.5s 后 localStorage 出现 `xiaozhaios.kb.draft.v1:{ownerId}:{docId}`
  - 刷新恢复：提示「📝 已恢复上次未提交的草稿（基于 v1，自动保存于 19:07:59）」，正文**逐字一致**
  - 保存后清除：v1→**v2**，`draftKeys=[]`
  - 跨用户隔离：bob 打开自己文档 `aliceLeak=false`

### AC-TOOL-001 计算器与单位换算 ✅
- **实现**：`calculator.ts`（手写 tokenizer + 递归下降 parser，**全文件无 eval**）、`units.ts`（8 类，温度用绝对温标仿射单列）
- **实测**：
  - 计算器 8 组：`1.5+2.5=4`、`(2+3)*4=20`、`10/4=2.5`、`200*15%=30`、`200+10%=220`；异常 `1/0→⚠除数不能为 0`、`2+(3→⚠括号不匹配`、`abc+1→⚠不支持的字符「a」（位置 1）`
  - 换算 6 组：`1000m=1km`、`1m=100cm`、`1kg=1000g`、`1L=1000mL`、`100°C=212°F`、`1h=60min`（逐位对上标准值）
  - 注册为工作台应用（13 个应用含 `calculator`）+ 左侧导航入口 + 响应式

### AC-AGENT-004 执行预算 ✅
- **实现**：`agent/budget/` 7 个类 + `AgentAppGate`；**5 个闸门**（execute 入口 / plan 调模型前 / plan 出结果后 / dispatch 前 / executeStep 调工具前）
- **实测（关键证据）**：

| 场景 | 终态 | terminal_reason | **tool_invocation_attempt** |
|---|---|---|---|
| `maxModelCalls=1` | **FAILED** | `BUDGET_MODEL_CALLS_EXCEEDED` | **0（零派发）** |
| 默认预算（对照） | SUCCEEDED | — | 1 |

> **不是**把事件文案写成失败，而是回执表里**一条派发记录都没有** —— 说明拦在 `toolExecutor.execute` 之前。

- 覆盖 10 项要求：最大步数 / 最大工具调用 / 最大执行时间 / Token 统计 / 费用预算 / 重复调用检测 / 无限循环防护 / 超预算安全终止 / 暂停继续预算继承 / 重启后预算恢复
- 设计决策：**超时预算不把人工审批等待算进去**（审批 TTL 15min > 默认超时 300s，否则用户稍慢批准必然超时）；**预算只许收紧不许放开**（`clampBudget`）

### AC-TASK-007 通知投递通道 ✅
- **实现**：`TaskNotificationService`（333 行）+ Controller + DTO；`TaskLeaseScheduler` 每轮补投
- **实测**：
  - 任务进 `WAITING_CLARIFICATION` → 自动投递 1 条通知，`unreadCount=1`
  - `read-all` → `{updated:1, unreadCount:0}`
  - 去重：清空送达标记诱导重投 → 通知数**仍为 1**，`dedupe_key=task:{id}:WAITING_CLARIFICATION`
- 覆盖：终态/挂起自动投递、未读已读、重复防护、失败补投、重启恢复；**不依赖邮件短信等外部服务**

---

## 三、本喵（主控）额外修复的缺陷

| 编号 | 缺陷 | 修复 |
|---|---|---|
| **DEF-015** | 默认供应商选择不看状态 → QA 主线 409 卡死 | 按 AVAILABLE → 非 DISABLED → 新建 Mock 三级优先 |
| **DEF-016** | 记忆 CONFIRM 不关旧值 → 同 topicKey 两条都被注入 | `confirmSupersedesSiblings` 置旧值 SUPERSEDED |
| **DEF-017** | `Idempotency-Key` 完全未接入 → 重复上传产生重复文件 | 新建幂等服务，唯一键裁决并发 |
| **AC-CORE-001** | 停用应用后前端仍可进入 | 启动器按 enabled 过滤 + 路由守卫拦回 |
| **队列饥饿真因** | 老 `WAITING_APPROVAL` 占满 LIMIT 8 | 由 agent-task 修为 `ORDER BY CASE status='QUEUED'` |

---

## 四、最终质量指标

| 指标 | 结果 |
|---|---|
| 后端单测 | **65 例全绿**（从 24 → 65，新增 41 例） |
| 前端构建 | `vue-tsc --noEmit && vite build` **EXIT=0** |
| 主控回归基线 | **14/14 全绿**（`evidence/regression.py` 可复跑） |
| 崩溃恢复 8 项 | **8/8 PASS**（隔离实例 8082 + 独立 schema） |
| OpenAPI 路径 | **61 条**（新增 2 条通知接口已登记） |
| Git 检查点 | tag `p0-final-baseline` + 逐阶段提交，可回滚 |

---

## 五、诚实声明：未验证项

1. **真实模型调用 = 0 次**。全环境 `DeterministicMockProvider`（`is_mock=1`）。无合法 API 凭据，**未伪造任何调用结果，未提取客户端私有凭据**。
   - 已具备：Base URL / ApiKey（AES-GCM 密文+掩码）/ 模型名 / 流式 / 工具调用 / 错误分类 / 用量费用列
   - 缺口：① 无凭据 ② 超时全局非 per-provider ③ 费用需手工配单价 ④ 规划器仍写死 mock provider ⑤ 无 per-provider 限流
2. **未做真实 `kill -9` 双实例并行压测**（崩溃恢复用隔离实例 + 条件 SQL 验证）
3. 崩溃注入与隔离验证使用**独立实例/独立 schema**，未破坏共享库与用户真实数据

---

## 六、47 条 P0 验收结论

见 [qa/P0-FINAL-MATRIX.md](qa/P0-FINAL-MATRIX.md)（Agent-04 独立验收，四项合计 47）。
