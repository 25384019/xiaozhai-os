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
| 59 | `/api/v1/tasks/runs` | POST | ✅ 一致 | 实测 201(另测 goal 缺失=400) | 原偏差#3（契约外 additive）→ 契约 17:02 已补入；惟 sourceType 枚举未强校验（见 §5.1） |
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