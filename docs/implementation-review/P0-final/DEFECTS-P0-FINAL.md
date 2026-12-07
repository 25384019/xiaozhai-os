# P0 补全阶段 · 缺陷发现记录（截至当前）

> 本文件只记录**本轮真实复现**的缺陷，所有证据均可复查。

---

## DEF-014（严重）｜所有步骤被跳过、零产物，任务仍判 SUCCEEDED

**复现 ID**：`tsk_f56a3b49206f43dd8fdb26838077378b`

**实测事件流**：
```
task.queued → plan.updated → approval.required
          → step.skipped (reasonCode=TOOL_DISABLED_BY_USER)
          → task.completed {"succeeded":0,"skipped":1,"failed":0,"artifacts":[]}
```
**但** `task_run.status = SUCCEEDED`，`agent_run.terminal_reason = COMPLETED`。

**影响**：零写入、零产物，却对外报告"成功"。这是验收里最危险的**假成功**，会让「任务跑完了」变成不可信信号。

**根因**：`AgentRuntimeService.finalizeRun` 终态判定只比对 `failed == 0 && cancelled == 0`，**未把 `skipped` 计入**；`skipped` 虽已统计但从未被使用。

**修复要求**：成功必须有产物；全跳过 → `PARTIAL`；`terminal_reason` 不得伪装为 `COMPLETED`。

**状态**：已派发 agent-ai（消息板 m47）。

---

## DEF-015（中）｜默认供应商选择不看状态，导致 QA 主线 409

**实测**：`POST /chat/sessions/{id}/messages` → **409 CONFLICT「该模型供应商已停用」**，而库里恰有可用 Mock 供应商 `prv_alice_mock`（AVAILABLE）。

**根因**：`ProviderService.findFirstOrCreateDefaultMock` 只按 `ORDER BY created_at ASC LIMIT 1` 取"最早一条"，**完全不看 `status`**。用户一旦建过供应商（哪怕随后停用），默认选择就可能落到 DISABLED 记录上，把整条对话主线卡死。

**修复**（已实施并验证）：优先级改为 ①最早 AVAILABLE → ②最早非 DISABLED → ③都没有才新建 Mock。只新增可选过滤，不改变既有可用行为。

**回归**：修复后 `POST .../messages` → **202 + streamUrl**；SSE 实测 **11 帧**，含 `citation.attached`（2 条引用带 `charStart/charEnd/headingPath`）+ `stream.completed`。✅

**状态**：已修复并验证。

---

## 待验证但已定位的项

| 编号 | 内容 | 归属 |
|---|---|---|
| AC-EXT-001 | 停用知识库应用后，`kb.create_note` 仍能写入（应用级与工具级开关无联动） | agent-ai（m46） |
| AC-CORE-004 | 移动端草稿持久化缺失 | agent-basic |
| AC-TOOL-001 | 计算器与单位换算整体缺失 | agent-basic |
| AC-AGENT-004 | 执行预算强制未实施 | agent-ai |
| AC-TASK-007 | 通知投递通道未实施 | agent-task |

---

## DEF-016（中）｜确认新值后旧值未关闭，同一 topicKey 两条都被注入

**需求**：AC-MEM-004（冲突裁决后旧值须关闭、不再注入）

**实测复现（修复前）**：
```
[1] 建「我喜欢喝绿茶」 -> CONFIRMED v1
[2] 同 topicKey 建「我喜欢喝红茶」 -> CONFLICT_PENDING（正确）
[3] PATCH action=CONFIRM 确认新值 -> 200 CONFIRMED
[4] 同 topicKey 状态：新值 CONFIRMED，旧值仍 CONFIRMED  [X]
[5] CONFIRMED 条数 = 2（应为 1）
[7] 旧值是否仍被注入 = True  [X]
```

**根因**：`MemoryService` 的 `CONFIRM` 分支只 `update.set(status, CONFIRMED)`，**完全不处理同 topicKey 的其它 CONFIRMED 旧值**；`replacedMemoryId` 参数在 CONFIRM 路径被忽略。

**危害**：记忆注入只挑 CONFIRMED。旧值不关闭 → 同一 topicKey 同时存在多条 CONFIRMED → **全部被注入提示词**，模型拿到互相矛盾的上下文（“喜欢绿茶”与“喜欢红茶”同时生效），回答必然失真。

**修复**：新增 `confirmSupersedesSiblings(ownerId, confirmedMemoryId, replacedMemoryId)`
- 传了 `replacedMemoryId` 则只关闭那一条（先校验归属）
- 未传则关闭该 topicKey 下所有其它 CONFIRMED
- 关闭动作 = 置 `SUPERSEDED` + `replaced_by_memory_id` 回指新值 + `version+1`
- 保留历史可追溯，不做物理删除

**回归验证（修复后，真实 API）**：
```
[4] 新值 CONFIRMED v2 / 旧值 SUPERSEDED v2   [OK]
[5] CONFIRMED 条数 = 1（内容=红茶）           [OK]
[7] 旧值是否仍被注入 = False                  [OK]
[8] 新值是否被注入 = True                     [OK]
```
证据：`evidence/ac-mem-004.txt`

**状态**：已修复并实测通过（AC-MEM-004：PARTIAL -> PASS）

---

## DEF-017（中）｜Idempotency-Key 完全未接入，重复提交产生重复文件

**需求**：AC-FILE-004（幂等与产物唯一定位）

**实测复现（修复前）**：
```
[1] 第1次 (key=idem-xxx): 201 fileId=fil_4c6d65...
[2] 第2次 (同 key):       201 fileId=fil_282adf...   <-- 产生了第二个文件
[4] 名为 idem.md 的文件数 = 2（幂等生效应为 1）
```

**根因**：表 `sys_idempotency_record` 与 `ErrorCode.IDEMPOTENCY_CONFLICT` 都已存在，但**没有任何代码把它们接入上传路径**——`FileController.upload` 根本没读 `Idempotency-Key` 请求头。

**修复**（新增 3 个文件 + 改 1 个）：
- `file/entity/SysIdempotencyRecord.java`（实体，`autoResultMap`）
- `file/mapper/SysIdempotencyRecordMapper.java`
- `file/service/IdempotencyService.java`（幂等执行器）
- `file/controller/FileController.java`（接入 `@RequestHeader("Idempotency-Key")`）

**并发正确性设计**：不靠"先查后插"，而是直接 INSERT 让唯一键
`uk(owner_id, scope, idempotency_key)` 裁决；捕获 `DuplicateKeyException` 说明别人赢了，
再走重放/冲突分支。失败时置 `FAILED` 允许同 key 重试。

**回归验证（修复后，同一 key + 完全相同的文件字节）**：
```
[1] 第1次 (新 key):        201 fileId=fil_48463174...
[2] 第2次 (同 key 同内容): 409 IDEMPOTENCY_CONFLICT「重复请求…请勿重复提交」
[3] 第3次 (同 key 同内容): 409
[4] 换新 key (同内容):     201（未被误挡）
[5] 同名文件最终数量 = 2    <-- 正好等于 1(同key合并) + 1(新key)
```
**未破坏原有行为**：不传 `Idempotency-Key` 时完全保持原逻辑。

**状态**：已修复并实测通过（AC-FILE-004：PARTIAL -> PASS）
