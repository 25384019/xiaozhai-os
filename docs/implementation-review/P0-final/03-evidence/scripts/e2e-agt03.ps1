# Agent-03 隔离实例（8082 / xiaozhaios_agt03）通知 + 崩溃恢复端到端验证脚本
# 用法：pwsh -File e2e-agt03.ps1
# 说明：所有请求走 UTF-8 字节体，避免 PowerShell 控制台编码把中文目标变成 ????
$ErrorActionPreference = 'Stop'
$base = 'http://127.0.0.1:8082'
$work = 'C:\Windows\Temp\xz_agt03'
$out = Join-Path $work 'e2e'
New-Item -ItemType Directory -Force $out | Out-Null

function Write-Utf8([string]$json, [string]$name) {
    [System.IO.File]::WriteAllText((Join-Path $out $name), $json, (New-Object System.Text.UTF8Encoding($false)))
}

function Post-Json([string]$path, [string]$json, [hashtable]$headers) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    return Invoke-RestMethod -Uri ($base + $path) -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $bytes
}

function Get-Json([string]$path, [hashtable]$headers) {
    return Invoke-RestMethod -Uri ($base + $path) -Headers $headers
}

# ---------- 0. 登录 ----------
$loginBody = '{"username":"demo_alice","password":"Password123!","deviceLabel":"agent-task-it"}'
$login = Post-Json '/api/v1/auth/login' $loginBody @{}
$token = $login.accessToken
$h = @{ Authorization = "Bearer $token" }
Write-Utf8 ($login | ConvertTo-Json -Depth 5) '00-login.json'
Write-Host ("[0] login ok userId=" + $login.user.userId)

# ---------- 1. 写授权 ----------
$grantBody = '{"granteeType":"TASK","resourceDomain":"KB","resourceScopeRef":"kbb_alice_default","actionScope":"WRITE"}'
$grant = Post-Json '/api/v1/auth/grants' $grantBody $h
Write-Utf8 ($grant | ConvertTo-Json -Depth 5) '01-grant-write.json'
Write-Host ("[1] write grant=" + $grant.grantId)

$readBody = '{"granteeType":"TASK","resourceDomain":"KB","resourceScopeRef":"kbb_alice_default","actionScope":"READ"}'
$readGrant = Post-Json '/api/v1/auth/grants' $readBody $h
Write-Host ("[1b] read grant=" + $readGrant.grantId)

# ---------- 2. 创建会规划 kb.create_note 的任务 ----------
$goal = '帮我写一篇笔记，整理今天的任务通知与崩溃恢复评审结论'
$createBody = '{"goal":"' + $goal + '","grantIds":["' + $grant.grantId + '","' + $readGrant.grantId + '"],"kbIds":["kbb_alice_default"],"fileIds":[]}'
$run = Post-Json '/api/v1/tasks/runs' $createBody $h
$runId = $run.taskRunId
Write-Utf8 ($run | ConvertTo-Json -Depth 6) '02-task-create.json'
Write-Host ("[2] task=" + $runId + " status=" + $run.status)

# ---------- 3. 等到 WAITING_APPROVAL ----------
$deadline = (Get-Date).AddSeconds(60)
$detail = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1500
    $detail = Get-Json ("/api/v1/tasks/runs/" + $runId) $h
    Write-Host ("[3] status=" + $detail.status + " sub=" + $detail.subStatus + " steps=" + $detail.steps.Count)
    if ($detail.subStatus -in @('WAITING_APPROVAL', 'WAITING_CLARIFICATION')) { break }
    if ($detail.status -in @('SUCCEEDED', 'FAILED', 'PARTIAL', 'CANCELLED')) { break }
}
Write-Utf8 ($detail | ConvertTo-Json -Depth 6) '03-task-waiting.json'

# ---------- 4. 等待期通知（WAITING_APPROVAL）应已投递且不推进终态标记 ----------
Start-Sleep -Seconds 3
$notif1 = Get-Json '/api/v1/tasks/notifications?limit=50' $h
Write-Utf8 ($notif1 | ConvertTo-Json -Depth 6) '04-notifications-waiting.json'
Write-Host ("[4] notifications total=" + $notif1.total + " unread=" + $notif1.unreadCount)

if ($detail.subStatus -ne 'WAITING_APPROVAL') {
    Write-Host ('[abort] 任务未进入 WAITING_APPROVAL，实际 subStatus=' + $detail.subStatus)
    exit 2
}

# ---------- 5. 批准审批单 ----------
$approvals = Get-Json '/api/v1/auth/approvals?status=PENDING&limit=20' $h
Write-Utf8 ($approvals | ConvertTo-Json -Depth 6) '05-approvals-pending.json'
$approval = $approvals.items | Where-Object { $_.taskRunId -eq $runId } | Select-Object -First 1
if (-not $approval) { $approval = $approvals.items | Select-Object -First 1 }
Write-Host ("[5] approving " + $approval.approvalId + " actionType=" + $approval.actionType)
$decisionBody = '{"decision":"APPROVED","comment":"agent-task 隔离验证"}'
$dec = Post-Json ('/api/v1/auth/approvals/' + $approval.approvalId + '/decision') $decisionBody $h
Write-Utf8 ($dec | ConvertTo-Json -Depth 5) '06-approval-approved.json'

# ---------- 6. 等终态 ----------
$deadline = (Get-Date).AddSeconds(90)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1500
    $detail = Get-Json ("/api/v1/tasks/runs/" + $runId) $h
    Write-Host ("[6] status=" + $detail.status + " artifacts=" + $detail.artifacts.Count + " notifPending=" + $detail.notificationPending)
    if ($detail.status -in @('SUCCEEDED', 'FAILED', 'PARTIAL', 'CANCELLED')) { break }
}
Write-Utf8 ($detail | ConvertTo-Json -Depth 6) '07-task-terminal.json'
Write-Host ("[6] terminal=" + $detail.status)

# ---------- 7. 终态通知：应有一条 SUCCEEDED/FAILED 事件 + 之前的 WAITING_APPROVAL ----------
Start-Sleep -Seconds 3
$notif2 = Get-Json '/api/v1/tasks/notifications?limit=50' $h
Write-Utf8 ($notif2 | ConvertTo-Json -Depth 6) '08-notifications-terminal.json'
$mine = $notif2.items | Where-Object { $_.sourceId -eq $runId } | Sort-Object createdAt
Write-Host ("[7] 该任务通知数=" + $mine.Count)
$mine | ForEach-Object { Write-Host ("    eventKey=" + $_.eventKey + " isRead=" + $_.isRead + " title=" + $_.title) }

# ---------- 8. 已读：单条 + 全部已读 ----------
if ($mine.Count -gt 0) {
    Invoke-RestMethod -Uri ($base + '/api/v1/workspace/notifications/' + $mine[0].notificationId + '/read') -Method Post -Headers $h | Out-Null
}
$readAll = Post-Json '/api/v1/tasks/notifications/read-all' '{}' $h
Write-Utf8 ($readAll | ConvertTo-Json -Depth 4) '09-read-all.json'
$notif3 = Get-Json '/api/v1/tasks/notifications?limit=50' $h
Write-Host ("[8] 全部已读后 unread=" + $notif3.unreadCount + " readAll.updated=" + $readAll.updated)

# ---------- 9. 崩溃注入：RUNNING + sub_status=NULL + 租约过期 → 调度器接管 ----------
# 直接在隔离库里造现场（只操作本测试自己的 taskRunId 之外的新行，不动共享库）
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$crashId = 'tsk_it_crash_' + (Get-Random -Maximum 999999)
$sql = @"
INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_owner,
  lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at)
VALUES ('$crashId','usr_demo_alice','MANUAL','RUNNING',NULL,'node-killed', 4,
  UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE, '[]', 'trc_it_crash',
  UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE);
"@
& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 --database=xiaozhaios_agt03 -e $sql 2>$null
& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 --database=xiaozhaios_agt03 -e "SELECT task_run_id,status,sub_status,lease_owner,lease_version,lease_expires_at FROM task_run WHERE task_run_id='$crashId';" 2>$null | Out-File (Join-Path $out '10-crash-injected.txt') -Encoding utf8
Write-Host ("[9] 已注入崩溃现场 taskRunId=" + $crashId + "（RUNNING + sub_status=NULL + 租约过期 5 分钟）")

# ---------- 10. 等隔离实例的调度器自己接管（不 kill 共享 8080） ----------
$deadline = (Get-Date).AddSeconds(45)
$taken = $false
$lastRow = ''
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $row = & $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=xiaozhaios_agt03 -e "SELECT CONCAT(status,'|',COALESCE(sub_status,'-'),'|',COALESCE(lease_owner,'-'),'|',lease_version) FROM task_run WHERE task_run_id='$crashId';" 2>$null
    $row = ($row | Out-String).Trim()
    $lastRow = $row
    Write-Host ("[10] " + $row)
    # 被本实例（agent-node-*）接管：lease_owner 从 node-killed 换成真实节点，或 lease_version 增长
    if ($row -match 'agent-node-') { $taken = $true; break }
    if ($row -match 'FAILED|SUCCEEDED|PARTIAL') { $taken = $true; break }
}
Write-Host ("[10] 崩溃任务被接管=" + $taken + " 最终行=" + $lastRow)
& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 --database=xiaozhaios_agt03 -e "SELECT task_run_id,status,sub_status,lease_owner,lease_version,error_code FROM task_run WHERE task_run_id='$crashId'; SELECT event_type,seq_id FROM task_event_log WHERE task_run_id='$crashId' ORDER BY seq_id;" 2>$null | Out-File (Join-Path $out '11-crash-takeover.txt') -Encoding utf8

Write-Host "DONE"