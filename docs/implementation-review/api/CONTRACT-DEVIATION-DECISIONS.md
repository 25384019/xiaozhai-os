# API 契约偏差裁定记录（Coordinator 裁定）

> 依据：上轮 agent 审查发现 5 处偏差；本轮由主控逐处**核对前端实际依赖 + 实测行为**后裁定。
> 裁定原则：若前端/业务流程**真实依赖**该字段且不破坏既有调用方 → 判定为「合理契约修订」并同步 OpenAPI；若纯属实现随意扩张 → 判定为「实现错误」并收紧。

| # | 偏差 | 位置 | 前端/业务依赖核实 | 裁定 | 处理 |
|---|---|---|---|---|---|
| 1 | `GET/POST/PATCH /chat/sessions` 响应多 `createdAt` / `updatedAt` | `chat/dto/ChatSessionView.java` | **真实依赖**：`ChatView.vue:667` 渲染 `session.updatedAt`；会话列表需按更新时间排序 | ✅ **合理契约修订** | 在 OpenAPI `ChatSession` schema 增补 `createdAt`/`updatedAt`（date-time, nullable） |
| 2 | `GET /files` 响应顶层多 `usedBytes` / `quotaBytes` / `workspaceId` | `file/dto/FileDtos.java` | **真实依赖**：`FilesView.vue` 配额进度条读 `usedBytes`/`quotaBytes`，`components/biz/workspace.ts` 缓存 `workspaceId` 用于上传 | ✅ **合理契约修订** | 在 OpenAPI 该响应 schema 增补三个顶层可选字段 |
| 3 | `POST /tasks/runs`（OpenAPI 仅定义 GET） | `task/controller/TaskRunController.java` | **业务必需**：Agent 执行模式必须由前端创建任务；Chat 模块不建 task_run（架构边界），无此入口主线无触发点 | ✅ **合理契约修订** | 在 OpenAPI `/api/v1/tasks/runs` 增加 `post` 操作（含请求体与 201 响应） |
| 4 | `POST /files/upload` 的 `workspaceId` 由 required=true 放宽为可选 | `file/controller/FileController.java` | **业务必需**：新用户无「列出工作区」接口，无法获知 workspaceId；实现改为缺省落到 owner 默认工作区（已实测 201 且回填 `fws_alice_default`） | ✅ **合理契约修订** | OpenAPI 将该参数 `required` 改为 `false` 并注明缺省行为 |
| 5 | `DELETE /memories/{memoryId}` 的 `expectedVersion` 由 required=true 放宽为可选 | `memory/web/MemoryController.java` | **需收紧**：撤销是破坏性操作，缺省版本号会让并发撤销失去保护；前端 `MemoryView` 实际**总是**传 expectedVersion | ⚠️ **实现错误 → 应收紧** | 建议 Controller 改回 `required=true`；若为兼容保留可选，则内部无版本时也必须拒绝（不能静默放行） |

## 兼容性影响
- 1/2/3/4 为**向后兼容的加法**（新增可选字段 / 新增方法 / 放宽必填），不破坏既有调用方。
- 5 为**收紧**：仅影响"不传 expectedVersion 的调用方"，前端已全部传值，实测无影响。

## 待执行
- [x] 已核对前端依赖（ChatView / FilesView / workspace.ts / MemoryView）
- [ ] OpenAPI 文档同步修订（1~4 增补，5 收紧）
- [ ] 后端 #5 收紧 + 回归
- [ ] 前端 types.ts 补 `createdAt`（ChatSession 目前只有 updatedAt）
