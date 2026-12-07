# -*- coding: utf-8 -*-
import json
out=r"E:\java-training\workspace\docs\implementation-review\api"
details=json.load(open(out+r"\_details.json",encoding="utf-8"))
old=[(o["method"],o["path"]) for o in details["ops"]]
live={
 "GET /api/v1/auth/me":"200","GET /api/v1/auth/grants":"200","GET /api/v1/auth/approvals":"200",
 "GET /api/v1/workspace/apps":"200","GET /api/v1/workspace/recent":"200(空)","GET /api/v1/workspace/notifications":"200(空)",
 "GET /api/v1/files":"200","GET /api/v1/kb/bases":"200","GET /api/v1/kb/bases/{kbId}/folders":"200(空)",
 "GET /api/v1/kb/documents":"200","GET /api/v1/kb/documents/{docId}":"200","GET /api/v1/kb/documents/{docId}/export":"200",
 "GET /api/v1/kb/citations/resolve":"200","GET /api/v1/chat/sessions":"200","GET /api/v1/chat/sessions/{sessionId}/messages":"200",
 "GET /api/v1/chat/messages/{messageId}":"200","GET /api/v1/chat/streams/{messageId}":"200(text/event-stream)",
 "GET /api/v1/memories":"200","GET /api/v1/providers":"200","GET /api/v1/tasks/todos":"200(空)","GET /api/v1/tasks/runs":"200",
 "GET /api/v1/tasks/runs/{taskRunId}":"200","GET /api/v1/tasks/runs/{taskRunId}/events":"200(text/event-stream)",
 "GET /api/v1/extensions/tools":"200","GET /api/v1/music/tracks":"200","GET /api/v1/music/queue":"200",
 "GET /api/v1/music/tracks/{trackId}/stream":"206(Range)","GET /api/v1/tools/timers/{timerId}":"200",
 "GET /api/v1/sys/health":"200","GET /api/v1/sys/audit-events":"200","GET /api/v1/files/{fileId}/content":"206(Range)",
 "POST /api/v1/auth/login":"200","POST /api/v1/auth/logout":"204","POST /api/v1/auth/register":"409/400(异常分支)",
 "POST /api/v1/auth/grants":"201","POST /api/v1/auth/grants/{grantId}/revoke":"200","POST /api/v1/files/upload":"201",
 "POST /api/v1/kb/bases":"201","POST /api/v1/kb/bases/{kbId}/folders":"201","POST /api/v1/kb/documents":"201",
 "POST /api/v1/kb/documents/import":"200","POST /api/v1/kb/search":"200","POST /api/v1/providers":"201",
 "POST /api/v1/providers/{providerId}/probe":"200","POST /api/v1/chat/sessions":"201",
 "POST /api/v1/chat/sessions/{sessionId}/messages":"202","POST /api/v1/chat/messages/{messageId}/cancel":"200",
 "POST /api/v1/tasks/runs":"201(另测 goal 缺失=400)","POST /api/v1/tasks/runs/{taskRunId}/pause":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/resume":"200","POST /api/v1/tasks/runs/{taskRunId}/cancel":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/reconcile":"409(非PENDING_RECONCILE守护)","POST /api/v1/tools/timers":"201",
 "POST /api/v1/tasks/todos":"201","POST /api/v1/workspace/recent":"200",
 "PATCH /api/v1/workspace/apps/{appKey}":"200","PATCH /api/v1/kb/bases/{kbId}/folders/{folderId}":"200",
 "PATCH /api/v1/kb/documents/{docId}/location":"200","PATCH /api/v1/providers/{providerId}":"200",
 "PATCH /api/v1/extensions/tools/{toolKey}":"200","PATCH /api/v1/tools/timers/{timerId}":"200",
 "PATCH /api/v1/tasks/todos/{todoId}":"200","PATCH /api/v1/memories/{memoryId}":"200/409(乐观锁)",
 "PATCH /api/v1/chat/sessions/{sessionId}":"200",
 "PUT /api/v1/kb/documents/{docId}":"200","PUT /api/v1/music/queue":"200/409(版本冲突)",
 "DELETE /api/v1/files/{fileId}":"204","DELETE /api/v1/kb/documents/{docId}":"204","DELETE /api/v1/providers/{providerId}":"204",
 "DELETE /api/v1/memories/{memoryId}":"400(缺参)/204(带参)",
}
# 原始 5 偏差涉及的操作（审查起始时）
orig_dev={
 "GET /api/v1/chat/sessions":"原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收",
 "POST /api/v1/chat/sessions":"原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收",
 "PATCH /api/v1/chat/sessions/{sessionId}":"原偏差#1（+createdAt/updatedAt）→ 契约 17:02 已吸收",
 "GET /api/v1/files":"原偏差#2（顶层 +usedBytes/quotaBytes/workspaceId）→ 契约 17:02 已吸收",
 "POST /api/v1/files/upload":"原偏差#4（workspaceId 必填→可选）→ 契约 17:02 已吸收",
 "DELETE /api/v1/memories/{memoryId}":"原偏差#5（expectedVersion 声明可选）→ 代码 16:59 收紧为必填",
}
# 77 op order from current OAS: rebuild from _ops2
ops2=json.load(open(out+r"\_ops2.json",encoding="utf-8"))
lines=["| # | 路径 | 方法 | 契约一致 | 实测/核对 | 偏差说明 |","|---|---|---|---|---|---|"]
n=0
for o in ops2:
    key=o["method"]+" "+o["path"]
    n+=1
    tested=("实测 %s"%live[key]) if key in live else "静态核对"
    if key in orig_dev:
        verdict="✅ 已闭环"
        note=orig_dev[key]
    else:
        verdict="✅ 一致"
        note="路径/方法/请求字段/响应结构/状态码与契约一致"
    if key=="POST /api/v1/tasks/runs":
        note="原偏差#3（契约外 additive）→ 契约 17:02 已补入；惟 sourceType 枚举未强校验（见 §5.1）"
    lines.append("| %d | `%s` | %s | %s | %s | %s |"%(n,o["path"],o["method"],verdict,tested,note))
open(out+r"\_table_final.md","w",encoding="utf-8").write("\n".join(lines))
print("rows(excl header):",n)
