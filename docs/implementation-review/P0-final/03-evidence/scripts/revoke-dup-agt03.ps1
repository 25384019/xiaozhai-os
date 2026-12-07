# Agent-03 隔离实例验证（二）：撤权后恢复 / 重复写入 / 重复工具执行 / 重启后补投
# 只用隔离库 xiaozhaios_agt03 + 隔离实例 8082，绝不触碰共享库与 8080。
$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8082'
$work = 'C:\Windows\Temp\xz_agt03'
$out = Join-Path $work 'e2e'
New-Item -ItemType Directory -Force $out | Out-Null
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$db = 'xiaozhaios_agt03'

function Sql([string]$q) {
    return (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=$db -e $q 2>$null | Out-String).Trim()
}
function Post-Json([string]$path, [string]$json, [hashtable]$headers) {
    $bytes = [System.Text.Encoding]::UTF8.GetBytes($json)
    return Invoke-RestMethod -Uri ($base + $path) -Method Post -Headers $headers -ContentType 'application/json; charset=utf-8' -Body $bytes
}
function Get-Json([string]$path, [hashtable]$headers) {
    return Invoke-RestMethod -Uri ($base + $path) -Headers $headers
}
function Save([object]$obj, [string]$name) {
    [System.IO.File]::WriteAllText((Join-Path $out $name), ($obj | ConvertTo-Json -Depth 8), (New-Object System.Text.UTF8Encoding($false)))
}
function Log([string]$msg) { Write-Host $msg }

# ---------- 登录 ----------
$login = Post-Json '/api/v1/auth/login' '{"username":"demo_alice","password":"Password123!"}' @{}
$h = @{ Authorization = "Bearer " + $login.accessToken }
Log ("[login] " + $login.user.userId)

# ---------- 场景 8：挂起后撤权，再批准 → 必须被拒、零写入 ----------
Log ""
Log "=== 场景8：撤权后恢复必须被拒（AC-AUTH-003 修复运行时验证）==="
$docBefore = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
Log ("基线: 生效文档数 = " + $docBefore)

$grantBody = '{"granteeType":"TASK","resourceDomain":"KB","resourceScopeRef":"kbb_alice_default","actionScope":"WRITE"}'
$grant = Post-Json '/api/v1/auth/grants' $grantBody $h
$readGrant = Post-Json '/api/v1/auth/grants' '{"granteeType":"TASK","resourceDomain":"KB","resourceScopeRef":"kbb_alice_default","actionScope":"READ"}' $h
Save @{ writeGrant = $grant; readGrant = $readGrant } '30-grants.json'
Log ("授权: " + $grant.grantId + " (WRITE) / " + $readGrant.grantId + " (READ)")

$goal = '帮我写一篇笔记，验证撤权后不能再写入'
$createBody = '{"goal":"' + $goal + '","grantIds":["' + $grant.grantId + '","' + $readGrant.grantId + '"],"kbIds":["kbb_alice_default"],"fileIds":[]}'
$run = Post-Json '/api/v1/tasks/runs' $createBody $h
$runId = $run.taskRunId
Log ("任务: " + $runId)

$deadline = (Get-Date).AddSeconds(60); $detail = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1200
    $detail = Get-Json ("/api/v1/tasks/runs/" + $runId) $h
    if ($detail.subStatus -eq 'WAITING_APPROVAL') { break }
    if ($detail.status -in @('SUCCEEDED','FAILED','PARTIAL','CANCELLED')) { break }
}
Save $detail '31-task-waiting-approval.json'
Log ("停点: status=" + $detail.status + " sub=" + $detail.subStatus)

$approvals = Get-Json '/api/v1/auth/approvals?status=PENDING&limit=20' $h
Save $approvals '32-approvals-pending.json'
$approval = $approvals.items | Where-Object { $_.taskRunId -eq $runId } | Select-Object -First 1
Log ("审批单: " + $approval.approvalId + " actionType=" + $approval.actionType)

# 撤销 WRITE 授权
$revoke = Post-Json ('/api/v1/auth/grants/' + $grant.grantId + '/revoke') '{}' $h
Save $revoke '33-grant-revoked.json'
Log ("撤权结果: " + $revoke.status)

# 再批准
$dec = Post-Json ('/api/v1/auth/approvals/' + $approval.approvalId + '/decision') '{"decision":"APPROVED","comment":"撤权后批准，应被拒"}' $h
Save $dec '34-approval-approved-after-revoke.json'
Log ("批准后审批单状态: " + $dec.status)

# 观察任务结论
$deadline = (Get-Date).AddSeconds(40); $after = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1200
    $after = Get-Json ("/api/v1/tasks/runs/" + $runId) $h
    if ($after.subStatus -eq 'WAITING_CLARIFICATION' -or $after.status -in @('SUCCEEDED','FAILED','PARTIAL','CANCELLED')) { break }
}
Save $after '35-task-after-revoke-approve.json'
$docAfter = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
$events = Sql "SELECT CONCAT(seq_id,'|',event_type) FROM task_event_log WHERE task_run_id='$runId' ORDER BY seq_id;"
$audit = Sql "SELECT CONCAT(decision,'|',COALESCE(reason_code,'-'),'|',COALESCE(step_id,'-')) FROM sys_audit_event WHERE task_run_id='$runId' ORDER BY created_at;"
[System.IO.File]::WriteAllText((Join-Path $out '36-revoke-events.txt'), $events, (New-Object System.Text.UTF8Encoding($false)))
[System.IO.File]::WriteAllText((Join-Path $out '37-revoke-audit.txt'), $audit, (New-Object System.Text.UTF8Encoding($false)))
Log ("结论: status=" + $after.status + " sub=" + $after.subStatus + " artifacts=" + $after.artifacts.Count)
Log ("文档数: " + $docBefore + " -> " + $docAfter + "  (写入发生=" + ($docAfter -gt $docBefore) + ")")
Log "事件流:"; Log $events
Log "审计:"; Log $audit
$stepStatus = Sql "SELECT status FROM agent_step WHERE step_id IN (SELECT step_id FROM agent_step WHERE agent_run_id IN (SELECT agent_run_id FROM agent_run WHERE task_run_id='$runId'));"
Log ("步骤状态: " + $stepStatus)

# ---------- 场景 5/6：审批单只能消费一次 + 同一 artifact 只一次 + attempt 不重复 ----------
Log ""
Log "=== 场景5/6：重复批准被拒 + artifact 只一次 + tool_invocation_attempt 不重复 ==="
Log ("已撤销授权任务产出的 artifact 数: " + $after.artifacts.Count + "（应为 0）")

# 换一个正常授权的新任务，验证成功路径下 attempt 恰好 1 条
$grant2 = Post-Json '/api/v1/auth/grants' $grantBody $h
$goal2 = '帮我写一篇笔记，验证产物唯一与工具只执行一次'
$createBody2 = '{"goal":"' + $goal2 + '","grantIds":["' + $grant2.grantId + '","' + $readGrant.grantId + '"],"kbIds":["kbb_alice_default"],"fileIds":[]}'
$run2 = Post-Json '/api/v1/tasks/runs' $createBody2 $h
$runId2 = $run2.taskRunId
Log ("任务2: " + $runId2)

$deadline = (Get-Date).AddSeconds(60); $d2 = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1200
    $d2 = Get-Json ("/api/v1/tasks/runs/" + $runId2) $h
    if ($d2.subStatus -eq 'WAITING_APPROVAL') { break }
}
$ap2 = (Get-Json '/api/v1/auth/approvals?status=PENDING&limit=20' $h).items | Where-Object { $_.taskRunId -eq $runId2 } | Select-Object -First 1
Log ("审批单2: " + $ap2.approvalId)

$docBefore2 = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
$dec2 = Post-Json ('/api/v1/auth/approvals/' + $ap2.approvalId + '/decision') '{"decision":"APPROVED"}' $h
$deadline = (Get-Date).AddSeconds(60); $f2 = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Milliseconds 1200
    $f2 = Get-Json ("/api/v1/tasks/runs/" + $runId2) $h
    if ($f2.status -in @('SUCCEEDED','FAILED','PARTIAL','CANCELLED')) { break }
}
Save $f2 '38-task2-terminal.json'
$docAfter2 = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
Log ("任务2 结论: " + $f2.status + " artifacts=" + $f2.artifacts.Count + " 文档 " + $docBefore2 + " -> " + $docAfter2)

$stepId2 = $f2.steps[0].stepId
$attemptRows = Sql "SELECT CONCAT(attempt_id,'|',attempt_no,'|',tool_key,'|',COALESCE(receipt_status,'IN-FLIGHT')) FROM tool_invocation_attempt WHERE step_id='$stepId2' ORDER BY attempt_no;"
[System.IO.File]::WriteAllText((Join-Path $out '39-attempt-rows.txt'), $attemptRows, (New-Object System.Text.UTF8Encoding($false)))
Log "tool_invocation_attempt:"; Log $attemptRows
$attemptCount = [int](Sql "SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id='$stepId2';")
Log ("attempt 条数(应=1): " + $attemptCount)

# 再次批准同一审批单 → 必须 409，且不再产生写入
try {
    $dec3 = Post-Json ('/api/v1/auth/approvals/' + $ap2.approvalId + '/decision') '{"decision":"APPROVED"}' $h
    Save $dec3 '40-second-decision.json'
    Log ("第二次裁决: 未报错 status=" + $dec3.status)
} catch {
    $code = $_.Exception.Response.StatusCode.value__
    $sr = New-Object IO.StreamReader($_.Exception.Response.GetResponseStream())
    $body = $sr.ReadToEnd()
    [System.IO.File]::WriteAllText((Join-Path $out '40-second-decision.json'), ("HTTP " + $code + "`n" + $body), (New-Object System.Text.UTF8Encoding($false)))
    Log ("第二次裁决: HTTP " + $code + " " + $body)
}
Start-Sleep -Seconds 4
$docAfter3 = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
$attemptAfter3 = [int](Sql "SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id='$stepId2';")
Log ("重复批准后文档数: " + $docAfter2 + " -> " + $docAfter3 + "（应不变）")
Log ("重复批准后 attempt 条数: " + $attemptAfter3 + "（应不变）")

# ---------- 场景 6b：崩溃恢复（DISPATCHED + 已有 SUCCEEDED 回执）不重复执行工具 ----------
Log ""
Log "=== 场景6b：DISPATCHED 中断但已有 SUCCEEDED 回执 → 采纳回执，不重复执行工具 ==="
Log ("当前 task2 步骤状态: " + (Sql "SELECT status FROM agent_step WHERE step_id='$stepId2';"))
$artifactsBefore = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
# 造中断现场：把已成功的步骤回拨为 DISPATCHED + 任务回拨 RUNNING/租约过期（模拟 JVM 在执行后、置终态前被杀）
Sql "UPDATE agent_step SET status='DISPATCHED', finished_at=NULL WHERE step_id='$stepId2';" | Out-Null
Sql "UPDATE agent_run SET status='RUNNING' WHERE task_run_id='$runId2';" | Out-Null
Sql "UPDATE task_run SET status='RUNNING', sub_status=NULL, lease_owner='node-killed', lease_expires_at = UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE, finished_at=NULL, notification_delivered_at=NULL, artifacts_json='[]' WHERE task_run_id='$runId2';" | Out-Null
Log "已注入: step=DISPATCHED / task=RUNNING+NULL+租约过期"
$deadline = (Get-Date).AddSeconds(60); $f2b = $null
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $f2b = Get-Json ("/api/v1/tasks/runs/" + $runId2) $h
    if ($f2b.status -in @('SUCCEEDED','FAILED','PARTIAL','CANCELLED')) { break }
}
Save $f2b '41-task2-recovered.json'
$artifactsAfter = [int](Sql "SELECT COUNT(*) FROM kb_document WHERE owner_id='usr_demo_alice' AND status='ACTIVE';")
$attemptAfterRecover = [int](Sql "SELECT COUNT(*) FROM tool_invocation_attempt WHERE step_id='$stepId2';")
Log ("恢复后: status=" + $f2b.status + " artifacts=" + $f2b.artifacts.Count)
Log ("文档数: " + $artifactsBefore + " -> " + $artifactsAfter + "（不应重复写入）")
Log ("attempt 条数: " + $attemptAfterRecover + "（不应新增执行）")
$events2 = Sql "SELECT CONCAT(seq_id,'|',event_type) FROM task_event_log WHERE task_run_id='$runId2' ORDER BY seq_id;"
[System.IO.File]::WriteAllText((Join-Path $out '42-task2-events.txt'), $events2, (New-Object System.Text.UTF8Encoding($false)))
Log "task2 事件流:"; Log $events2

# ---------- 场景 2：重启后识别（停实例 → 造 QUEUED → 启实例 → 被领取） ----------
Log ""
Log "=== 场景2：服务重启后 QUEUED/可恢复任务被正确领取 ==="
Log ("见 crash-recovery-agt03.ps1 的 A 段与本次重启前后的对比输出：重启前后均从 DB 取 lease_version 抢租约")

Write-Host "DONE"