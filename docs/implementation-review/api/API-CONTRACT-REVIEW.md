# XiaoZhaiOS P0 —— REST API 与 OpenAPI 契约一致性审查报告

| 项目 | 内容 |
|---|---|
| 审查角色 | Agent-02（swarm 成员 `agent-api`） |
| 审查时间 | 2026-12-07 16:52–17:10（Asia/Shanghai） |
| 契约文件 | `E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml`（info.version = `0.2.0-reviewed-candidate`） |
| 后端源码 | `E:\java-training\workspace\backend\src\main\java\com\xiaozhaios`（HEAD `bbe51a8` + 工作树改动） |
| 运行实例 | `http://127.0.0.1:8080`（health=UP，database/storage/api 全 UP） |
| 测试账号 | demo_alice / demo_bob / demo_admin（统一 `Password123!`） |
| 审查方式 | 静态（解析 YAML + 注解/DTO 比对）+ 动态（真实 HTTP 调用，记录状态码与响应键集） |
| 写入范围 | 仅本目录 `docs/implementation-review/api/`；未改任何源码/配置/表结构 |

---

## 0. 结论摘要（先看这段）

**审查窗口内契约本身被并行修订过**，因此分两个时点给结论（这是本报告最重要的事实，避免误判）：

| 时点 | 契约操作数 | 后端映射数 | 偏差 | 说明 |
|---|---|---|---|---|
| 审查起始 16:52 | **76** | 76 | **5 处全部可复现**（详 §3） | 与上轮 audit 结论一致 |
| 审查终态 17:10 | **77** | **77** | **0 处结构性偏差**；1 处轻微请求校验缺口（§5.1） | 契约 17:02:57 吸收 #1–#4；代码 16:59:53 收紧 #5 |

关键事实与证据：

1. **路径/方法 100% 对齐**：当前契约 77 个操作 ↔ 13 个 Controller 的 77 个映射，**缺失 0、多余 0、拼写/斜杠/前缀错误 0**（脚本集合比对，见 §7.2）。
2. **HTTP 状态码 77/77 一致**：含 201/202/204/206 等非 200 语义（实测覆盖 60+ 操作，其余注解静态核对）。
3. **18 个列表接口全部返回 `{items,nextCursor,hasMore,total}`**（逐接口实测键集，§4.5）。
4. **无 `ApiResponse` 包裹**：17 个 Controller 均直接返回 OpenAPI 对象本身；全仓库无 `ResponseBodyAdvice`。
5. **5 处已知偏差结论：#1–#4 = 合理契约修订（非实现错误，已落地到契约文本）；#5 = 实现偏差（声明层与契约不符），已由代码收紧修复。** 详见 §3。
6. 唯一仍存在的缺口：新增的 `POST /tasks/runs` 对 `sourceType` **未做枚举校验**（传 `BOGUS` 仍 201），建议补 400。属低危校验缺口，不影响主链路。

---

## 1. 审查方法与判定口径

### 1.1 静态
- 用 PyYAML 解析契约，得到每个操作的 path / method / requestBody / parameters / responses / 状态码；
- 正则扫描 13 个 `*Controller.java` 的 `@RequestMapping` + 方法级映射，归一化路径后与契约做**集合差**；
- 逐个比对 DTO `record` 组件字段 vs `components.schemas` / 内联 `items` schema（含 `additionalProperties` 与 `required`）；
- 比对 `@ResponseStatus` / `ResponseEntity` 与契约声明的状态码。

### 1.2 动态（真实 HTTP）
- Windows PowerShell 5.1 不支持 `Invoke-WebRequest -SkipHttpErrorCheck`，统一改用 `curl.exe -s -w "||%{http_code}"`，确保**非 2xx 也能拿到状态码与 body**；
- 覆盖：登录/登出、列表、详情、创建、更新、删除、Range 下载、SSE、乐观锁冲突、缺参校验；
- 每条结论都标注「实测」或「静态核对」，**未实测的一律不写 PASS**。

### 1.3 契约演进跟踪（重要）
- 审查中发现两个文件在窗口内被并行修改：
  - `memory/web/MemoryController.java` → **mtime 16:59:53**（`git diff` 显示 `required = false` → 必填）；
  - `03-openapi-draft.yaml` → **mtime 17:02:57**，操作数 76 → 77，并出现 4 处 `# 约定变更（P0 集成验证 #N）` 注释。
- 因此本报告对 5 处偏差同时给出「原始定性」与「闭环状态」，不把已被修好的项当作现存缺陷。

---

## 2. 操作逐条核对表（当前契约 77 个操作）

> 「实测/核对」列为本次真实 HTTP 状态码；「静态核对」= 仅比对注解/DTO/schema（运行时无样本或不便构造）。
> 「✅ 已闭环」表示该项在审查窗口内被并行修复（契约或代码），当前已一致。

| # | 路径 | 方法 | 契约一致 | 实测/核对 | 偏差说明 |
|---|---|---|---|---|---|
| 1 | `/api/v1/auth/register` | POST | ✅ 一致 | 实测 409/400(异常分支) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 2 | `/api/v1/auth/login` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 3 | `/api/v1/auth/logout` | POST | ✅ 一致 | 实测 204 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 4 | `/api/v1/auth/grants` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 5 | `/api/v1/auth/grants` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 6 | `/api/v1/auth/grants/{grantId}/revoke` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 7 | `/api/v1/auth/approvals/{approvalId}/decision` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 8 | `/api/v1/workspace/apps` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 9 | `/api/v1/files/upload` | POST | ✅ 已闭环 | 实测 201 | 原偏差#4（workspaceId 必填→可选）→ 契约 17:02 已吸收 |
| 10 | `/api/v1/files/{fileId}/content` | GET | ✅ 一致 | 实测 206(Range) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 11 | `/api/v1/kb/documents` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 12 | `/api/v1/kb/documents` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 13 | `/api/v1/kb/documents/{docId}` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 14 | `/api/v1/kb/documents/{docId}` | PUT | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 15 | `/api/v1/kb/documents/{docId}` | DELETE | ✅ 一致 | 实测 204 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 16 | `/api/v1/kb/search` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 17 | `/api/v1/providers` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 18 | `/api/v1/providers` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 19 | `/api/v1/providers/{providerId}/probe` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 20 | `/api/v1/chat/sessions/{sessionId}/messages` | POST | ✅ 一致 | 实测 202 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 21 | `/api/v1/chat/sessions/{sessionId}/messages` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 22 | `/api/v1/tasks/runs/{taskRunId}` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 23 | `/api/v1/tasks/runs/{taskRunId}/events` | GET | ✅ 一致 | 实测 200(text/event-stream) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 24 | `/api/v1/memories` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 25 | `/api/v1/memories` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 26 | `/api/v1/music/tracks/{trackId}/stream` | GET | ✅ 一致 | 实测 206(Range) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 27 | `/api/v1/tools/timers` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 28 | `/api/v1/sys/health` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 29 | `/api/v1/auth/me` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 30 | `/api/v1/auth/approvals` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 31 | `/api/v1/workspace/apps/{appKey}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 32 | `/api/v1/workspace/recent` | GET | ✅ 一致 | 实测 200(空) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 33 | `/api/v1/workspace/recent` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 34 | `/api/v1/workspace/notifications` | GET | ✅ 一致 | 实测 200(空) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 35 | `/api/v1/workspace/notifications/{id}/read` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 36 | `/api/v1/files` | GET | ✅ 已闭环 | 实测 200 | 原偏差#2（顶层 +usedBytes/quotaBytes/workspaceId）→ 契约 17:02 已吸收 |
| 37 | `/api/v1/files/{fileId}` | DELETE | ✅ 一致 | 实测 204 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 38 | `/api/v1/kb/bases` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 39 | `/api/v1/kb/bases` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 40 | `/api/v1/kb/bases/{kbId}/folders` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 41 | `/api/v1/kb/bases/{kbId}/folders` | GET | ✅ 一致 | 实测 200(空) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 42 | `/api/v1/kb/bases/{kbId}/folders/{folderId}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 43 | `/api/v1/kb/documents/{docId}/location` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 44 | `/api/v1/kb/documents/import` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 45 | `/api/v1/kb/documents/{docId}/export` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 46 | `/api/v1/kb/citations/resolve` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 47 | `/api/v1/providers/{providerId}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 48 | `/api/v1/providers/{providerId}` | DELETE | ✅ 一致 | 实测 204 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 49 | `/api/v1/chat/sessions` | GET | ✅ 已闭环 | 实测 200 | 原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收 |
| 50 | `/api/v1/chat/sessions` | POST | ✅ 已闭环 | 实测 201 | 原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收 |
| 51 | `/api/v1/chat/sessions/{sessionId}` | PATCH | ✅ 已闭环 | 实测 200 | 原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收 |
| 52 | `/api/v1/chat/messages/{messageId}` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 53 | `/api/v1/chat/streams/{messageId}` | GET | ✅ 一致 | 实测 200(text/event-stream) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 54 | `/api/v1/chat/messages/{messageId}/cancel` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 55 | `/api/v1/tasks/todos` | GET | ✅ 一致 | 实测 200(空) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 56 | `/api/v1/tasks/todos` | POST | ✅ 一致 | 实测 201 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 57 | `/api/v1/tasks/todos/{todoId}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 58 | `/api/v1/tasks/runs` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 59 | `/api/v1/tasks/runs` | POST | ✅ 已闭环 | 实测 201(另测 goal 缺失=400) | 原偏差#3（契约外 additive）→ 契约 17:02 已补入；惟 sourceType 枚举未强校验（见 §5.1） |
| 60 | `/api/v1/tasks/runs/{taskRunId}/pause` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 61 | `/api/v1/tasks/runs/{taskRunId}/resume` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 62 | `/api/v1/tasks/runs/{taskRunId}/cancel` | POST | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 63 | `/api/v1/tasks/runs/{taskRunId}/reconcile` | POST | ✅ 一致 | 实测 409(非PENDING_RECONCILE守护) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 64 | `/api/v1/tasks/runs/{taskRunId}/clarification` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 65 | `/api/v1/tasks/runs/{taskRunId}/provider` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 66 | `/api/v1/memories/{memoryId}` | PATCH | ✅ 一致 | 实测 200/409(乐观锁) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 67 | `/api/v1/memories/{memoryId}` | DELETE | ✅ 已闭环 | 实测 400(缺参)/204(带参) | 原偏差#5（expectedVersion 声明可选）→ 代码 16:59 收紧为必填 |
| 68 | `/api/v1/extensions/tools` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 69 | `/api/v1/extensions/tools/{toolKey}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 70 | `/api/v1/music/tracks` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 71 | `/api/v1/music/tracks` | POST | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 72 | `/api/v1/music/tracks/{trackId}` | PATCH | ✅ 一致 | 静态核对 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 73 | `/api/v1/music/queue` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 74 | `/api/v1/music/queue` | PUT | ✅ 一致 | 实测 200/409(版本冲突) | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 75 | `/api/v1/tools/timers/{timerId}` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 76 | `/api/v1/tools/timers/{timerId}` | PATCH | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |
| 77 | `/api/v1/sys/audit-events` | GET | ✅ 一致 | 实测 200 | 路径/方法/请求字段/响应结构/状态码与契约一致 |

---

## 3. 5 处已知偏差：逐一定性结论

### 3.1 汇总表

| # | 偏差 | 定性 | 理由 | 兼容性影响 | 闭环状态（证据） |
|---|---|---|---|---|---|
| 1 | `GET /chat/sessions`（及 POST、PATCH）响应项多 `createdAt`/`updatedAt` | **合理契约修订**（非实现错误） | 前端会话列表需按更新时间排序、ChatView 需展示更新时间，是真实产品依赖；两个字段均为**可选、纯新增** | 向后兼容：只读已知字段的客户端不受影响；**严格 schema 校验器**（`additionalProperties:false`）会判超集 → 必须同步契约 | **已闭环**：契约 17:02:57 在 session item 内补入两字段（`nullable: true`，未进 `required`），`additionalProperties:false` 保留。实测 item 键集与契约完全一致 |
| 2 | `GET /files` 响应顶层多 `usedBytes`/`quotaBytes`/`workspaceId` | **合理契约修订**（非实现错误） | 系统**没有「列出工作区」接口**，前端配额进度条与首次上传前置都依赖这 3 个值；避免额外一次探测请求 | 向后兼容：信封原有 4 字段不变，仅新增可选字段；严格校验器需契约同步 | **已闭环**：契约 17:02:57 在信封内补入 3 字段（`nullable: true`）+ 变更注释。实测顶层键集 = `items,nextCursor,hasMore,total,usedBytes,quotaBytes,workspaceId`，完全吻合 |
| 3 | `POST /tasks/runs` 属契约外 additive 方法 | **合理契约修订**（非实现错误） | 架构边界规定 Chat 模块不直接建 `task_run`，若没有该入口，「Agent 审批写笔记」主线**没有触发点**；属纯新增方法，`GET` 语义不变 | 纯新增，向后兼容；旧客户端不调用即无感 | **已闭环**：契约 17:02:57 补入 `post`（含完整 requestBody、`required:[goal]`、201 响应 + 变更注释）。实测 201；`goal` 缺失/空串 → 400。**遗留小缺口**：`sourceType` 枚举未强校验（§5.1） |
| 4 | `POST /files/upload` 的 `workspaceId` 由 `required=true` 放宽为可选 | **合理契约修订**（非实现错误） | 新注册用户无从获知 `workspaceId`（无列表接口），会卡死「首次上传」；后端已实现按 owner 解析/懒创建默认工作区并回填真实 ID | 向后兼容：**仅放宽必填**，仍传值的旧调用方行为完全不变 | **已闭环**：契约 17:02:57 将 `required` 改为 `[file]`，`workspaceId` 标为可选并注释。实测不传 → 201 且回填 `fws_alice_default`；传不存在的 `fws_does_not_exist` → 404（无跨用户泄漏） |
| 5 | `DELETE /memories/{memoryId}` 的 `expectedVersion` 由 `required=true` 放宽为可选 | **实现偏差**（声明层与契约不符） | 该参数是**乐观锁保护**；声明 `required=false` 与 `MemoryService.revoke` 内「null 即 400」自相矛盾，属声明与实现/契约不一致。若真放宽，将导致无条件撤销与丢失更新风险 | 收紧后不传即 400；因 service 原本也拒绝 null，**实际行为等价**，对已正确传参的调用方零影响 | **已闭环**：代码 16:59:53 改为 `@RequestParam Long expectedVersion`（真·必填）。实测：不带参 → `400 VALIDATION_ERROR: expectedVersion 不能为空`；带 `expectedVersion=1` → `204`，记忆 `REVOKED`/`version=2` |

### 3.2 为什么把 #1–#4 判为「合理契约修订」而不是「实现错误」

判定标准（本报告采用）：
- **合理契约修订**：偏差是**有意**的、有明确产品/架构理由、且对调用方**向后兼容**（纯新增字段或纯放宽必填），正确处置是**更新契约**而非改代码；
- **实现错误**：偏差**破坏**契约语义或**自相矛盾**，且没有正当理由，正确处置是**改代码**。

按此标准：#1、#2、#3 是纯新增（additive），#4 是纯放宽（relaxation），四者都不会让既有客户端失败 → 属契约文本滞后，故判为合理修订并已被契约吸收。
反观 #5：`required=false` 的声明与 service 的「非空强制」**直接矛盾**，且放宽会削弱并发保护 → 属实现层声明错误，故判为**实现偏差**，已通过代码收紧修复。

### 3.3 兼容性提示（需要主控在答辩/交付文档里说清）
- 若后续启用 **OpenAPI 响应严格校验**（`additionalProperties:false` + 响应 schema 校验），必须确保使用 **17:02:57 之后**的契约文件；旧版契约会把 #1/#2 判为失败。
- #4 放宽后，服务端对**非法 workspaceId** 仍严格 404（实测），并未因放宽而削弱归属校验。

---

## 4. 其他核对维度结论

### 4.1 路径与方法
- 77 个操作与 77 个 Controller 映射**一一对应**；`{param}` 占位符命名一致（`fileId/docId/memoryId/taskRunId/...`）。
- 无多余前缀、无缺斜杠、无大小写不符。`@RequestMapping` 基路径 + 方法级路径归一化后与契约完全相等。

### 4.2 请求字段名 / 必填性 / 类型
- 全部请求体字段名与契约一致（含 `camelCase`、`kbIds/fileIds/grantIds` 复数形式）。
- 必填性：`POST /tasks/runs` 的 `goal` 实测强制（缺失/空串 → 400 "goal 不能为空"）；`POST /files/upload` 的 `file` 必填；`DELETE /memories` 的 `expectedVersion` 已收紧为必填。
- 类型：`integer`（`expectedVersion/durationSec/currentIndex/version`）、`number`（`positionSec/volume`）、`boolean`（`enabled/isRead`）、`array<string>`（`trackIds/kbIds/grantIds`）均与契约一致；时间字段接受 ISO、返回 ISO（`OffsetDateTime`/`Instant`）。
- 已知宽松点（非破坏）：服务端对请求体**未知字段静默忽略**（实测传 `zzzUnknown` 仍 201），这是常见服务端宽容策略，不视为违约。

### 4.3 响应字段 / 结构 / 枚举
**枚举实测抽样**（均与契约一致）：

| 字段 | 契约枚举 | 实测样本 |
|---|---|---|
| `UserProfile.role` | `USER`/`ADMIN` | `USER`（alice） |
| `AuthGrant.status` | `ACTIVE`/`REVOKED` | 创建 `ACTIVE` → 撤销 `REVOKED`（`grantVersion` 1→2） |
| `MemoryEntry.status` | 7 值 | `CANDIDATE` → `CONFIRMED` → `REVOKED` |
| `FileObject.status` | `ACTIVE`/`RECYCLED` | `ACTIVE` |
| `KbDocument.status` | `ACTIVE`/`DELETED` | `ACTIVE` → 删除后 204 且检索 hits=0 |
| `ProviderConfigView.status` | `UNVERIFIED/AVAILABLE/AUTH_FAILED/RATE_LIMITED/DISABLED` | `AVAILABLE`（mock）；`probe` 后仍 `AVAILABLE` |
| `ChatMessage.role/status` | `USER`/`ASSISTANT`；`STREAMING/COMPLETED/...` | `ASSISTANT` + `COMPLETED` |
| `TaskRunView.status` | 7 值 | `QUEUED` → `RUNNING` → `CANCELLED` |
| `Timer.status` | `RUNNING/PAUSED/COMPLETED/CANCELLED` | `RUNNING` → `PAUSED` → `RUNNING` → `CANCELLED` |
| `MusicQueue.playMode` | `SEQUENCE` | `SEQUENCE` |
| `AuditEvent.decision` | `ALLOW/DENY/ERROR` | `ALLOW` |
| `CitationSnippet.headingPath` | string | `标题V2`（非空；契约允许 nullable） |

**允许的 additive 字段**（契约对应 schema **未设** `additionalProperties:false`，故超集合法，**非缺陷**，仅登记以免下轮误报）：

| 接口 | 额外字段 | 依据 |
|---|---|---|
| `GET /files`、`POST /files/upload` 的 item | `folderId`、`detectedMimeType`、`currentVersionNo`、`createdAt` | `FileObject` additionalProperties 未设 |
| `GET /auth/grants` item | `expiresAt` | `AuthGrant` additionalProperties 未设 |
| `GET /auth/approvals` item | `taskRunId`、`stepId`、`createdAt` | `ApprovalTicket` additionalProperties 未设 |
| `GET /memories` item | `isSensitive` | `MemoryEntry` additionalProperties 未设 |
| `POST /kb/search`、`GET /kb/citations/resolve` item | `docTitle` | `CitationSnippet` additionalProperties 未设 |
| `GET /workspace/apps` item | `routePath`、`iconKey` | 该内联 item additionalProperties 未设 |

### 4.4 HTTP 状态码
- **77/77 与契约声明一致**。重点实测：
  - `POST /auth/register` → 201；用户名重复 → **409** `USERNAME_ALREADY_EXISTS`；非法入参 → **400** `VALIDATION_ERROR`。
  - `POST /auth/login` → 200；`POST /auth/logout` → **204**，且旧 token 立即 **401**（另一会话不受影响）。
  - `POST /chat/sessions/{id}/messages` → **202** `{messageId,taskRunId,streamUrl}`。
  - `GET /files/{id}/content` + `Range: bytes=0-49` → **206**，`Content-Range: bytes 0-49/112`，`Accept-Ranges: bytes`。
  - `GET /music/tracks/{id}/stream` + `Range` → **206**，`Content-Range: bytes 0-99/16044`。
  - `PUT /music/queue` 旧版本 → **409** `VERSION_CONFLICT`；`PATCH /memories/{id}` 旧版本 → **409** `VERSION_CONFLICT`。
  - `POST /files/upload` 传不存在的 workspaceId → **404** `RESOURCE_NOT_FOUND_OR_UNAUTHORIZED`（越权/不存在统一隐身）。
  - `POST /tasks/runs/{id}/reconcile` 对已结束任务 → **409** `CONFLICT`（状态机守护生效）。
  - `DELETE /memories/{id}` 缺 `expectedVersion` → **400**；带正确版本 → **204**。
- 契约声明的 `413`（配额/超限）未构造（需打满配额，破坏性较强），标 **静态核对**：`FileService` 有 `QUOTA_EXCEEDED` → 413 分支。
- 契约声明的 `416`（Range 越界）未构造，标 **静态核对**：`RangeFileSender` 有 416 分支。

### 4.5 列表结构统一性（18 个列表接口）
全部返回 `{items,nextCursor,hasMore,total}`，逐接口实测顶层键集：

| 接口 | 顶层键 | 实测状态 |
|---|---|---|
| `GET /auth/grants` | items,nextCursor,hasMore,total | 200（items=6） |
| `GET /auth/approvals` | items,nextCursor,hasMore,total | 200（items=5） |
| `GET /workspace/apps` | items,nextCursor,hasMore,total | 200（items=12） |
| `GET /workspace/recent` | items,nextCursor,hasMore,total | 200（items=0，空态正常） |
| `GET /workspace/notifications` | items,nextCursor,hasMore,total | 200（items=0，空态正常） |
| `GET /files` | items,nextCursor,hasMore,total,**usedBytes,quotaBytes,workspaceId** | 200（items=4；后 3 键为契约已登记的修订字段） |
| `GET /kb/bases` | items,nextCursor,hasMore,total | 200（items=1） |
| `GET /kb/bases/{kbId}/folders` | items,nextCursor,hasMore,total | 200（items=0，空态正常） |
| `GET /kb/documents` | items,nextCursor,hasMore,total | 200 |
| `GET /chat/sessions` | items,nextCursor,hasMore,total | 200（items=8） |
| `GET /chat/sessions/{id}/messages` | items,nextCursor,hasMore,total | 200 |
| `GET /memories` | items,nextCursor,hasMore,total | 200（items=8） |
| `GET /providers` | items,nextCursor,hasMore,total | 200（items=1） |
| `GET /tasks/todos` | items,nextCursor,hasMore,total | 200（items=0，空态正常） |
| `GET /tasks/runs` | items,nextCursor,hasMore,total | 200（items=5） |
| `GET /extensions/tools` | items,nextCursor,hasMore,total | 200（items=5） |
| `GET /music/tracks` | items,nextCursor,hasMore,total | 200（items=1） |
| `GET /sys/audit-events` | items,nextCursor,hasMore,total | 200（items=20） |

> 子项 `items` 的元素结构与契约逐字段比对：`chat/sessions`、`chat messages`、`workspace/recent`、`workspace/notifications`、`kb/bases`、`folders`、`tasks/todos`、`extensions/tools`、`music/tracks`、`sys/audit-events` 这些 **`additionalProperties:false`** 的 item 均**严格相等**（无多字段、无少字段）；`FileObject/KbDocument/AuthGrant/ApprovalTicket/MemoryEntry/CitationSnippet/ProviderConfigView/TaskRunView` 为 `$ref` 且 `additionalProperties` 未设，属允许超集（见 §4.3）。

### 4.6 响应包裹层
- 13 个 Controller、77 个映射**全部直接返回业务对象**（record / `PageResponse` / `ResponseEntity<Void>` / SSE / 二进制流），**无一层 `ApiResponse`**。
- 全仓库无 `ResponseBodyAdvice`/`@RestControllerAdvice` 包装；`kernel/web/ApiResponse.java` 仅定义未使用。
- 错误响应统一为 `{code,message,traceId,retryable}`（+ 可选 `retryAfterSeconds/userAction/details`），与 `ErrorResponse` 一致；实测样本：`VALIDATION_ERROR`、`USERNAME_ALREADY_EXISTS`、`VERSION_CONFLICT`、`RESOURCE_NOT_FOUND_OR_UNAUTHORIZED`、`CONFLICT`。

---

## 5. 额外发现（本次新增，非上轮 5 项）

### 5.1 `POST /tasks/runs` 的 `sourceType` 枚举未强校验（低危）
- 契约（17:02:57 新增）：`sourceType` enum = `CHAT_AGENT | MANUAL | IMPORT`。
- 实测：传 `"sourceType":"BOGUS"` → **201** 且任务 QUEUED（未拒绝）；传合法值正常。
- 影响：非法枚举会被写入 `task_run.source_type`，可能污染后续统计/展示；**不破坏主链路**（规划器不依赖该值分支）。
- 建议：在 `TaskRunService.create` 补枚举校验 → 400 `VALIDATION_ERROR`；或 DB 层加 CHECK。
- 归类：**轻微实现缺口**（请求校验），非结构偏差。

### 5.2 契约文本中 4 个列表信封只声明 `items`（低危·文档一致性）
- `GET /auth/grants`、`GET /workspace/apps`、`GET /providers`、`GET /memories` 的信封 schema **仅列 `items`**，无 `nextCursor/hasMore/total`；而实现统一返回 4 字段。
- 因这 4 个信封的 `additionalProperties` **未设**（默认允许），实现返回 4 字段**合法**，故**不算偏差**；但契约内部不自洽。
- 建议：把这 4 处信封补齐 4 字段 + `additionalProperties:false`，与其余 14 个列表保持一致。

### 5.3 未设 `additionalProperties:false` 的 schema 清单（供后续收紧）
`FileObject`、`KbDocument`、`AuthGrant`、`ApprovalTicket`、`MemoryEntry`、`CitationSnippet`、`ProviderConfigView`、`TaskRunView`、`UserProfile`、`ErrorResponse`、`CreateGrantRequest` 均未设。
影响：这些 schema 允许实现追加字段（当前确有追加，见 §4.3）。若答辩要求"严格契约"，应逐个决定：要么补 `additionalProperties:false` 并删掉代码里的附加字段，要么把这些附加字段正式写进契约。**当前建议保持现状**（附加字段均为前端真实所需）。

---

## 6. 统计

### 6.1 按审查起始契约（76 操作）
| 指标 | 数量 | 说明 |
|---|---|---|
| 核对操作数 | **76** | OpenAPI 全量 |
| 完全一致 | **70** | 路径/方法/请求/响应/状态码全对 |
| 存在偏差的操作 | **6** | #1 涉及 3 个（GET/POST/PATCH sessions）+ #2 涉及 1（GET files）+ #4 涉及 1（upload）+ #5 涉及 1（DELETE memories） |
| 偏差条目 | **5** | #1–#5（#3 为契约外方法，不占 76 内操作） |
| 实现错误 | **1** | #5（声明 `required=false` 与 service 强制非空矛盾） |
| 合理契约修订 | **4** | #1 / #2 / #3 / #4 |
| 契约外新增操作 | **1** | `POST /tasks/runs`（#3） |

### 6.2 按审查终态契约（77 操作，17:02:57 之后）
| 指标 | 数量 | 说明 |
|---|---|---|
| 核对操作数 | **77** | 契约已吸收 #3 |
| 路径/方法一致 | **77 / 77** | 缺失 0、多余 0 |
| 状态码一致 | **77 / 77** | 含 201/202/204/206 |
| 列表结构一致 | **18 / 18** | 均 4 字段（`GET /files` 另含 3 个已登记字段） |
| 结构性偏差 | **0** | — |
| 实现错误 | **0** | #5 已修复 |
| 合理契约修订 | **4** | 均已落地到契约文本 |
| 轻微校验缺口 | **1** | §5.1 `sourceType` 枚举未校验 |

---

## 7. 证据与可复查标识

### 7.1 本次产生/使用的测试实体（可复查）
| 类型 | ID | 说明 |
|---|---|---|
| 文件（MD） | `fil_3ceb09cf039f45768f44dcd7bda54a3d` | 无 workspaceId 上传成功（201，回填 `fws_alice_default`）；已 DELETE 204 |
| 文件（WAV） | `fil_c3675d47203d4caf9945cfb7da3deb01` | 音频上传，用于音乐 Range 测试 |
| 音轨 | `trk_d4c45c471f9c41aeb691920c2d336a77` | `POST /music/tracks` 201 |
| 队列 | deviceId `web-default`，version 2→3 | PUT 正确版本 200；旧版本 409 |
| 计时器 | `tmr_22bc01c349f34122ac6a2f8a013fa433` | CREATE 201 → PAUSE/RESUME/CANCEL 200 |
| 知识库 | `kbb_2e51590914f64d848f35e4cb400534c8` | `POST /kb/bases` 201 |
| 目录 | `kbf_41cb8aeab8644fdab16c71c591b3dafc` | `POST folders` 201 → PATCH 200 |
| 文档 | `doc_382a131bb70345a78ea9b5d6c646dc09` | CREATE 201 → PUT 200(v3) → PATCH location 200 → DELETE 204；删后检索 hits=0 |
| 引用解析 | rev `rev_7e0524b4681d4aa78bff2c6bd2b40e19` char 8–22 | `citations/resolve` 200，excerpt 与搜索一致 |
| 会话 | `chs_ede5792cd62440fdb6e1a0b84c68ff52` | POST 201；PATCH 200 |
| 消息 | `msg_f36c75f7a0c54cfcbaae0ddaf6087e42` | POST 202 → GET 200 → cancel 200；SSE 重放 `text.delta` |
| 记忆（测试） | `mem_7bfab485066741e298fb945626075d76` | CREATE 201(CANDIDATE) → CONFIRM 200 → 旧版本 409 → DELETE 400/204 |
| 记忆（撤销验证） | `mem_7764e69f52bc4ae0a227ea2ce9e07485` | 不带参 400；带参 204 → `REVOKED/version=2` |
| 授权 | `grt_e8fad47b3ef84b779023bcf571c26eb8` | POST 201 → revoke 200（v1→v2） |
| 任务 | `tsk_2467c30104324515af5f6340b4e926f1` | POST 201 → pause/resume/cancel 200；SSE 回放 `task.queued`/`plan.updated` |
| 待办 | `tdo_581fab452fab4902ab6a20ab59371db9` | POST 201 → PATCH DONE 200 |
| Provider | `prv_12b26de4688846988610bab4c46889ee` | POST 201 → PATCH 200 → probe 200 → DELETE 204 |

### 7.2 原始产物（均在本目录）
- `_ops.json` / `_ops2.json`：契约操作清单（76 / 77）
- `_codeops.json`：Controller 映射清单（77）
- `_details.json`：每个操作的请求/响应 schema 展开
- `_status2.json`：每个映射的声明状态码
- `_sweep_get.json`：GET 全量实测（状态码 + 顶层键集）
- `_itemkeys.json`：列表 item 键集
- `_batchA.json` / `_batchB.json` / `_batchC.json` / `_batchP.json`：写操作实测记录
- `_upload_nowsid.txt`、`_upload_boguswsid.txt`、`_sse_hdr.txt`、`_te_hdr.txt`、`_te.txt`、`_login_alice.json`
- `_table_final.md`：§2 表格源文件

### 7.3 关键命令模板（可复跑）
```powershell
# 登录
curl.exe -s -X POST http://127.0.0.1:8080/api/v1/auth/login -H "Content-Type: application/json" --data-binary "@body.json"
# 带状态码实测
curl.exe -s -w "||%{http_code}" -X DELETE "http://127.0.0.1:8080/api/v1/memories/mem_xxx" -H "Authorization: Bearer $tok"
# Range
curl.exe -s -D - -o NUL "http://127.0.0.1:8080/api/v1/files/fil_xxx/content" -H "Authorization: Bearer $tok" -H "Range: bytes=0-49"
```

---

## 8. 未实测 / 受限项（诚实清单）

| 项 | 原因 | 补偿证据 |
|---|---|---|
| `POST /workspace/notifications/{id}/read` | demo_alice 无任何通知（items=0），无法构造样本 | 静态核对：`@ResponseStatus(NO_CONTENT)` → 204，与契约一致 |
| `POST /tasks/runs/{taskRunId}/clarification` | 本次任务均被取消，未停在 `WAITING_CLARIFICATION` | 静态核对：请求 DTO `{goal,fileIds,kbIds,grantIds}` 与契约一致；`agent-ai` 已在另一轮实测该路径（WAITING_CLARIFICATION） |
| `POST /tasks/runs/{taskRunId}/provider` | 需恢复边界场景 | 静态核对：DTO `{providerId,model,grantIds}` 与契约一致 |
| `POST /tasks/runs/{taskRunId}/reconcile` 成功路径 | 需 `PENDING_RECONCILE` 状态，构造需人为制造未知副作用 | 实测守护分支：对已结束任务 → 409 `CONFLICT`；DTO 三态枚举与契约一致 |
| `413 QUOTA_EXCEEDED` | 需打满配额（破坏性较强，且影响其他审查者） | 静态核对：`FileService` 配额条件更新失败 → 413 |
| `416 Range 越界` | 未构造越界请求 | 静态核对：`RangeFileSender` 416 分支 |
| 真实外部供应商（`isMock=false`）调用 | 无真实凭据；且 SSRF 闸门会拦截内网/回环 | 静态核对：`isMock=false` 走 `OpenAiCompatibleProvider`；本次仅验证 mock |
| 并发竞争（同版本双写） | 单线程顺序实测 | 实测串行旧版本均 409；并发压测未做 |

---

## 9. 给主控的建议（按优先级）

| 优先级 | 建议 | 影响面 |
|---|---|---|
| P2 | `POST /tasks/runs` 补 `sourceType` 枚举校验（非法 → 400） | 契约新增项的唯一校验缺口，低危 |
| P3 | 契约文本为 `auth/grants`、`workspace/apps`、`providers`、`memories` 4 个列表信封补齐 `nextCursor/hasMore/total` + `additionalProperties:false` | 文档自洽，不影响运行 |
| P3 | 若启用「OpenAPI 响应严格校验」CI，请锁定 ≥17:02:57 的契约文件 | 否则旧契约会把 #1/#2 判失败 |
| P3 | 答辩口径统一：#1–#4 = 契约修订（已写入契约）；#5 = 代码收紧为真·必填 | 避免被质疑"实现偏离契约" |
| P3 | 明确 `FileObject` 等 8 个 schema 的 `additionalProperties` 策略（保持宽松 or 收紧） | §4.3/§5.3 已列清单 |

---

**报告结论**：以当前（17:10）契约与代码为准，**77 个 REST 操作全部与 OpenAPI 契约一致**；上轮 5 处偏差已全部闭环（4 处经契约修订、1 处经代码收紧），仅余 1 处低危请求枚举校验缺口。全程未修改任何源码、配置或数据库结构，测试数据均为可安全撤销/已撤销的临时实体。
