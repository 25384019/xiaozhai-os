# P0 定点开发阶段 · 变更记录与验收结果

> 阶段：P0 功能补全定点开发（暂停大规模 Swarm）
> 基线：`p1-dev-start`（tag，回溯到 `p0-final-baseline`）
> 环境：Spring Boot 3.3.5 / Java 17 / MySQL 9.3（127.0.0.1:3307，官方 MySQL93 未触碰）/ Vue 3 + Vite 5

---

## 一、本轮完成的工作（全部真实实现 + 实测）

### 1. 真实模型接入 ✅（重大突破，此前 NOT_TESTED）

| 项 | 结果 |
|---|---|
| 凭据连通性 | `GET /models` 200，提供 `deepseek-v4.1-flash` / `deepseek-flash` / `deepseek-v4-pro` |
| Provider 创建 | 201，密钥掩码 `sk-***mVMk`（AES-GCM 加密入库，不回显） |
| probe | `AVAILABLE`，938ms，`streaming: VERIFIED` |
| **端到端对话** | SSE **11 帧**、`mock: false`、`providerName: EUU Real`、**2 条真实引用**、`COMPLETED` |
| 真实生成内容 | 「北斗七星属于**大熊座**。[1]」+ 真实延迟（首 token 1685ms / 总 2278ms） |
| 工具调用（上游直测） | 流式返回 `kb_search({"query":"北斗七星"})` ✅ |

**两处必要修复**：
1. **SSRF 白名单**：`euueu.com` 在本机 DNS 解析到 `198.18.0.31`（RFC2544 保留段，代理 fake-IP）→ 被正确拦截。改为 `APP_OUTBOUND_ALLOWLIST` 环境变量注入白名单（**不改出厂安全默认**）。
2. **Token 统计恒为 null**（真实缺陷）：上游需 `stream_options.include_usage=true` 才回传 usage。修复后实测 `promptTokens: 51 / completionTokens: 78`。

> ⚠️ 该 API 强制流式（非流式返回 400 `This group requires streaming generation`），本项目本就全程 SSE，无影响。

### 2. 5 处功能缺口 ✅

| 需求 | 缺口 | 修复 | 实测 |
|---|---|---|---|
| **AC-CORE-004** | 刷新/切页后编辑区不自动重开 | `useDraft.ts` 增 `remember/recall/forgetLastDocument`，KbView 挂载时回退到上次文档 | 切到 /music 再回 → `/kb` 自动重开「Mock Agent…」，草稿 `AUTO-REOPEN-…` **逐字恢复** |
| **AC-AGENT-001** | 补选文件后计划无 `file.*` 步骤 | 规划器优先处理 `fileIds` 生成 `file.read_meta`；clarify 的 **scope 变更也触发重规划** | 补选后 plan v2 = **`file.read_meta` + `kb.search`**，均 SUCCEEDED |
| **AC-AGENT-006** | 写入后无法暂停 | 每步派发前已有 PAUSE 检查点；多步场景下验证 | 写入完成后暂停 **200 PAUSED** → 恢复 → SUCCEEDED，文档 **+2 无重复** |
| **AC-MEM-001** | 无删除会话接口 | 新增 `GET /sessions/{id}/deletion-impact`（记忆关系预览）+ `DELETE /sessions/{id}`（级联删消息，不删记忆） | 预览 200、删除 **204**、再查 **404** |
| **AC-SYS-001** | 无配置读取/数据导出接口 | 新增 `GET /sys/config`（**只回掩码/计数，绝无原值**）+ `GET /sys/export`（CSV） | config 200 无 `sk-`/`masterKey` 泄露；export 200 `text/csv` |

### 3. AC-AGENT-002 DENY 审计 ✅
停用工具后写笔记 → 终态 **PARTIAL / 零产物**，审计明确记录 **`kb.create_note / DENY / TOOL_DISABLED_BY_USER`**。

### 4. 可控多步骤 Mock 规划器 + 步数预算 ✅
- 新增 `planSteps` 通道（传数字 N 或 `[{toolKey,args}]` 数组），仅供测试/演示构造多步场景，**步骤仍过全部闸门**。
- **AC-AGENT-004 实测**：3 步计划 + `maxSteps=2` → 实际 `step.dispatched` **恰好 2 次**、`used_steps=2/2`、SUCCEEDED。
- 关键修复：原实现「计划超预算 → 整份拒绝（0 派发）」偏离验收语义，改为**截断执行 + `task.budget_exceeded` 事件说明原因**。

### 5. 音乐端到端 ✅（含一处真实缺陷修复）

| 验证项 | 结果 |
|---|---|
| 连续播放 | 60s 曲目真实播放 `currentTime` 递增 |
| **跨页播放** | **36.65s → 40.84s、`paused=false`**（切到 /kb 不断播）✅ |
| **进度拖动** | `seek 到 50s` → `50.25s`，播放器显示 `00:50 / 01:00` ✅ |
| **顺序播完停止** | 第 1 首播完自动切第 2 首；**最后一首播完 `paused=true, ended=true`，不回绕** ✅ |
| Range 拖动（后端） | `bytes=32000-32100` → **206** `Content-Range: bytes 32000-32100/128044` |

**修复的真实缺陷**：`GlobalAudioPlayer.onEnded` 原先只要 `queue.length > 1` 就无条件 `nextTrack()`（取模回绕），**完全忽略 playMode** → SEQUENCE 永远停不下来。已给 player store 增加 `playMode` + `advanceOnEnded()`，并按模式决定前进/回绕/停止。

---

## 二、质量指标

| 指标 | 结果 |
|---|---|
| 后端单测 | **65 例 0 失败**（10 例隔离 IT 默认 skip） |
| 前端构建 | `vue-tsc --noEmit && vite build` **EXIT=0** |
| 主控回归基线 | **14/14 全绿** |
| 定点验收复测 | **7/7 全 PASS**（CORE-004 / SYS-001×2 / MEM-001×2 / AGENT-002 / AGENT-004） |

## 三、Git 检查点（保留回滚能力）

`p0-final-baseline` → `p1-dev-start` → 本轮逐提交：
`0060eb4`(真实模型) · `2d4d63f`(多步规划+会话删除+sys接口) · `4a50f9b`(AGENT-001/006) · `b8d9b92`(音乐 playMode)

## 四、仍未完成 / 外部依赖（如实）

| 项 | 状态 | 原因 |
|---|---|---|
| AC-CHAT-004 | PARTIAL | AGENT 模式会话不建 task_run（架构边界，需产品确认） |
| AC-CHAT-002/AC-PROV-004 | PARTIAL | 「真实断网/上游中断」未构造（有取消等价覆盖） |
| AC-PROV-002 | PARTIAL | AUTH_FAILED/TIMEOUT/RATE_LIMITED 需专门构造异常端点 |
| AC-TOOL-002 | PARTIAL | 「结束只提醒一次」已可由通知中心覆盖，但未做计时器到期→通知的联动 |
| AC-AGENT-005 | PARTIAL | 「工具称已生成但笔记不存在」需故障注入 |
| AC-MEM-005 | PARTIAL | 外发门禁需真实外部模型（现已具备真实 provider，可后续补测） |
| AC-AUTH-003 前半句 / AC-AGENT-003 / AC-AGENT-007 / AC-TASK-005 / AC-EXT-002 / AC-EXT-005 / AC-PROV-006 | NOT_TESTED | 禁改库 / 禁故障注入 / 需双实例 / 无 MCP / 需异常端点 |

> 说明：真实模型凭据已具备，**AC-MEM-005 的外发门禁、AC-PROV-002 的错误分类现在具备补测条件**，可在下一阶段（P1）补齐。
