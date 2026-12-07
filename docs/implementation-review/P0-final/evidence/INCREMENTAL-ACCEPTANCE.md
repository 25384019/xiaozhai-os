# P0 补全增量验收证据（Coordinator 真实实测）

> 环境：后端 8080（最终合并版）· MySQL 3307 · 前端 5173
> 账号：demo_core1（本喵专用，避免共享污染）

## 1. AC-EXT-001 停用应用后工具也写不进

| 场景 | 任务终态 | artifacts | KB 文档数 | 结论 |
|---|---|---|---|---|
| 停用 kb 应用 → 建任务 → 批准 | **PARTIAL** | **0** | **0 → 0** | PASS 零写入 |
| 启用 kb 应用 → 同流程 | **SUCCEEDED** | 1 | **0 → 1** | PASS 真实写入 |

**关键**：停用时状态是 `PARTIAL` 而非 `SUCCEEDED`——同时证明了 DEF-014（全跳过不许谎报成功）的修复。

## 2. AC-AGENT-004 执行预算（超预算真的阻止派发）

| 场景 | task 终态 | terminal_reason | **tool_invocation_attempt 计数** |
|---|---|---|---|
| `maxModelCalls=1` | **FAILED** | `BUDGET_MODEL_CALLS_EXCEEDED` | **0（零派发）** |
| 默认预算（对照） | SUCCEEDED | — | 1 |

`agent_run` 实测：`used_steps=0, used_model_calls=1, budget_max_model_calls=1, terminal_reason=BUDGET_MODEL_CALLS_EXCEEDED`

**意义**：预算耗尽后回执表里**一条派发记录都没有**——说明拦在 `toolExecutor.execute` 之前，不是"事后把状态标成失败"。

## 3. AC-TOOL-001 计算器（浏览器真实点击，data-testid 定位）

| 表达式 | 实际结果 | 结论 |
|---|---|---|
| `1.5+2.5` | `= 4` | PASS |
| `(2+3)*4` | `= 20` | PASS |
| `10/4` | `= 2.5` | PASS |
| `200*15%` | `= 30` | PASS |
| `200+10%` | `= 220` | PASS |
| `1/0` | `⚠ 除数不能为 0` | PASS（友好报错） |
| `2+(3` | `⚠ 括号不匹配：缺少对应的右括号「)」` | PASS |
| `abc+1` | `⚠ 不支持的字符「a」（位置 1）` | PASS |

## 4. AC-TOOL-001 单位换算（8 类，精确匹配选择器）

| 换算 | 实际结果 | 标准值 | 结论 |
|---|---|---|---|
| 1000 米 → 千米 | `1 km` | 1 km | PASS |
| 1 米 → 厘米 | `100 cm` | 100 cm | PASS |
| 1 千克 → 克 | `1000 g` | 1000 g | PASS |
| 1 升 → 毫升 | `1000 mL` | 1000 mL | PASS |
| 100 摄氏度 → 华氏度 | `212 °F` | 212 °F | PASS |
| 1 小时 → 分钟 | `60 min` | 60 min | PASS |

> 备注：首次测试曾因选择器 `includes('米')` 先命中「毫米」而误判 1000 倍偏差；
> 改用**精确文本匹配**后结果全部正确——这是测试脚本问题，不是产品缺陷。

## 5. AC-CORE-004 草稿持久化（浏览器真实实测）

| 验证点 | 实测结果 |
|---|---|
| 自动保存 | 输入后 1.5s，localStorage 出现 key `xiaozhaios.kb.draft.v1:{ownerId}:{docId}` |
| 刷新恢复 | 刷新后提示「📝 已恢复上次未提交的草稿（基于 v1，自动保存于 19:07:59）」，正文 `DRAFT-MARK-1796641678748` **逐字一致** |
| 保存后清除 | 点「保存为新修订」→ 版本 v1→**v2**，`draftKeysAfterSave = []` |
| 跨用户隔离 | bob 打开自己文档：`hint=false`、`aliceLeak=false`（alice 草稿 key 含 alice 的 ownerId，bob 不匹配） |

## 6. AC-CORE-001 停用应用后前端不可达（本喵修复项）

| 验证点 | 停用前 | 停用后 |
|---|---|---|
| 快捷入口卡片数 | 7（含「个人音乐」） | **6（「个人音乐」已消失）** |
| 直接点导航 `/music` | 可进入 | **拦回 `/workspace?disabledApp=music`** |
| `/auth/me.enabledApps` | 含 `music` | **不含 `music`** |

## 7. AC-TASK-007 通知中心（本喵独立复验）

| 验证点 | 实测 |
|---|---|
| 任务进入 WAITING_CLARIFICATION 自动投递 | `GET /tasks/notifications` 出现 1 条，标题「任务等待补充授权或目标」，`unreadCount=1` |
| 全部已读 | `POST /tasks/notifications/read-all` → `{updated:1, unreadCount:0}` |
| 去重（清送达标记诱导重投） | 通知数仍为 **1**，`dedupe_key=task:{id}:WAITING_CLARIFICATION` |
