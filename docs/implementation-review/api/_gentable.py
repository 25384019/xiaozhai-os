# -*- coding: utf-8 -*-
import json
out=r"E:\java-training\workspace\docs\implementation-review\api"
details=json.load(open(out+r"\_details.json",encoding="utf-8"))
ops=details["ops"]
# live results keyed
live={
 "GET /api/v1/auth/me":"200",
 "GET /api/v1/auth/grants":"200",
 "GET /api/v1/auth/approvals":"200",
 "GET /api/v1/workspace/apps":"200",
 "GET /api/v1/workspace/recent":"200(空)",
 "GET /api/v1/workspace/notifications":"200(空)",
 "GET /api/v1/files":"200",
 "GET /api/v1/kb/bases":"200",
 "GET /api/v1/kb/bases/{kbId}/folders":"200(空)",
 "GET /api/v1/kb/documents":"200",
 "GET /api/v1/kb/documents/{docId}":"200",
 "GET /api/v1/kb/documents/{docId}/export":"200",
 "GET /api/v1/kb/citations/resolve":"200",
 "GET /api/v1/chat/sessions":"200",
 "GET /api/v1/chat/sessions/{sessionId}/messages":"200",
 "GET /api/v1/chat/messages/{messageId}":"200",
 "GET /api/v1/chat/streams/{messageId}":"200(text/event-stream)",
 "GET /api/v1/memories":"200",
 "GET /api/v1/providers":"200",
 "GET /api/v1/tasks/todos":"200(空)",
 "GET /api/v1/tasks/runs":"200",
 "GET /api/v1/tasks/runs/{taskRunId}":"200",
 "GET /api/v1/tasks/runs/{taskRunId}/events":"200(text/event-stream)",
 "GET /api/v1/extensions/tools":"200",
 "GET /api/v1/music/tracks":"200",
 "GET /api/v1/music/queue":"200",
 "GET /api/v1/music/tracks/{trackId}/stream":"206(Range)",
 "GET /api/v1/tools/timers/{timerId}":"200",
 "GET /api/v1/sys/health":"200",
 "GET /api/v1/sys/audit-events":"200",
 "POST /api/v1/auth/login":"200",
 "POST /api/v1/auth/logout":"204",
 "POST /api/v1/auth/register":"409/400(异常分支)",
 "POST /api/v1/auth/grants":"201",
 "POST /api/v1/auth/grants/{grantId}/revoke":"200",
 "POST /api/v1/files/upload":"201",
 "POST /api/v1/kb/bases":"201",
 "POST /api/v1/kb/bases/{kbId}/folders":"201",
 "POST /api/v1/kb/documents":"201",
 "POST /api/v1/kb/documents/import":"200",
 "POST /api/v1/kb/search":"200",
 "POST /api/v1/providers":"201",
 "POST /api/v1/providers/{providerId}/probe":"200",
 "POST /api/v1/chat/sessions":"201",
 "POST /api/v1/chat/sessions/{sessionId}/messages":"202",
 "POST /api/v1/chat/messages/{messageId}/cancel":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/pause":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/resume":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/cancel":"200",
 "POST /api/v1/tasks/runs/{taskRunId}/reconcile":"409(非PENDING_RECONCILE守护)",
 "POST /api/v1/tools/timers":"201",
 "POST /api/v1/tasks/todos":"201",
 "POST /api/v1/workspace/recent":"200",
 "PATCH /api/v1/workspace/apps/{appKey}":"200",
 "PATCH /api/v1/kb/bases/{kbId}/folders/{folderId}":"200",
 "PATCH /api/v1/kb/documents/{docId}/location":"200",
 "PATCH /api/v1/providers/{providerId}":"200",
 "PATCH /api/v1/extensions/tools/{toolKey}":"200",
 "PATCH /api/v1/tools/timers/{timerId}":"200",
 "PATCH /api/v1/tasks/todos/{todoId}":"200",
 "PATCH /api/v1/memories/{memoryId}":"200/409(乐观锁)",
 "PATCH /api/v1/chat/sessions/{sessionId}":"200",
 "PUT /api/v1/kb/documents/{docId}":"200",
 "PUT /api/v1/music/queue":"200/409(版本冲突)",
 "DELETE /api/v1/files/{fileId}":"204",
 "DELETE /api/v1/kb/documents/{docId}":"204",
 "DELETE /api/v1/providers/{providerId}":"204",
 "DELETE /api/v1/memories/{memoryId}":"400(缺参)/204(带参)",
 "GET /api/v1/files/{fileId}/content":"206(Range)",
}
# deviation flags for field-level
dev={}
dev["GET /api/v1/chat/sessions"]="偏差#1：响应项多 createdAt/updatedAt（item 为 additionalProperties:false 的内联 schema，严格校验会判超集）"
dev["POST /api/v1/chat/sessions"]="偏差#1：同 GET，响应体含 createdAt/updatedAt"
dev["PATCH /api/v1/chat/sessions/{sessionId}"]="偏差#1：同 GET，响应体含 createdAt/updatedAt"
dev["GET /api/v1/files"]="偏差#2：响应体顶层多 usedBytes/quotaBytes/workspaceId（信封 additionalProperties:false）"

rows=[]
n=0
for o in ops:
    key=o["method"]+" "+o["path"]
    n+=1
    status=live.get(key,"")
    d=dev.get(key,"")
    if key in live:
        tested="实测 %s"%status
    else:
        tested="静态核对"
    if d:
        verdict="偏差"
        note=d
    else:
        verdict="一致"
        note="路径/方法/请求字段/响应结构/状态码与契约一致"
        if o["method"]=="GET" and any(x["name"]=="items" for x in []):
            pass
    rows.append((n,o["path"],o["method"],verdict,tested,note))
# additive op (not in OpenAPI)
rows.append((77,"/api/v1/tasks/runs","POST","(契约外新增)","实测 201","偏差#3：OpenAPI 该 path 仅定义 GET，此为 additive 方法（Agent 任务入口）"))

lines=[]
lines.append("| # | 路径 | 方法 | 契约一致 | 实测/核对 | 偏差说明 |")
lines.append("|---|---|---|---|---|---|")
for r in rows:
    lines.append("| %d | `%s` | %s | %s | %s | %s |"%(r[0],r[1],r[2],r[3],r[4],r[5]))
open(out+r"\_table.md","w",encoding="utf-8").write("\n".join(lines))
print("rows:",len(rows))
print("\n".join(lines[:6]))
