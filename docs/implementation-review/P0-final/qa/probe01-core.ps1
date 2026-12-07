$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log  = @()

function Call([string]$method, [string]$path, [string]$token, $bodyObj, [string]$rawBody, [string]$contentType) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 60; UseBasicParsing = $true }
  if ($bodyObj -ne $null) {
    $params['ContentType'] = 'application/json; charset=utf-8'
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 10))
  }
  if (-not [string]::IsNullOrEmpty($rawBody)) {
    $params['ContentType'] = $contentType
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes($rawBody)
  }
  try {
    $resp = Invoke-WebRequest @params
    return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content }
  } catch {
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
      return [pscustomobject]@{ status = $code; body = $txt }
    }
    return [pscustomobject]@{ status = -1; body = 'CONNECTION_FAILED: ' + $_.Exception.Message }
  }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b.Length -gt 900) { $b = $b.Substring(0,900) + '...' }; return "[$($r.status)] $b" }
function DocTotal([string]$t) { return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=100' $t)).total) }
function RunTotal([string]$t) { return [int]((J (Call 'GET' '/api/v1/tasks/runs?limit=100' $t)).total) }
function WaitRun([string]$t, [string]$runId, [int]$seconds) {
  $last = $null
  for ($i = 0; $i -lt $seconds; $i += 2) {
    Start-Sleep -Seconds 2
    $last = J (Call 'GET' "/api/v1/tasks/runs/$runId" $t)
    if ($null -eq $last) { continue }
    if ($last.status -ne 'QUEUED' -and $last.status -ne 'RUNNING') { break }
    if ($last.subStatus -eq 'WAITING_APPROVAL' -or $last.subStatus -eq 'WAITING_CLARIFICATION' -or $last.subStatus -eq 'PAUSED') { break }
  }
  return $last
}
function WaitTerminal([string]$t, [string]$runId, [int]$seconds) {
  $last = $null
  for ($i = 0; $i -lt $seconds; $i += 2) {
    Start-Sleep -Seconds 2
    $last = J (Call 'GET' "/api/v1/tasks/runs/$runId" $t)
    if ($null -eq $last) { continue }
    if (@('SUCCEEDED','PARTIAL','FAILED','CANCELLED') -contains $last.status) { break }
  }
  return $last
}

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
$log += "TOKENS alice=$($ta.Length) bob=$($tb.Length)"

# ================= 1. AC-AUTH-003 撤权后排队步骤被阻止（独立专用授权） =================
$log += "`n########## 1. AC-AUTH-003 撤权后已挂起步骤必须被阻止 ##########"
$g = Call 'POST' '/api/v1/auth/grants' $ta @{ granteeType='AGENT'; resourceDomain='KB'; resourceScopeRef='*'; actionScope='WRITE' }
$gj = J $g
$log += "1.1 建专用 KB-WRITE 授权 -> $(S $g)"
$grantId = $gj.grantId
$docsBefore = DocTotal $ta
$log += "1.2 测试前 alice KB 文档总数=$docsBefore"
$mk = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记，记录独立验收的撤权测试结论'; grantIds=@($grantId) }
$mkj = J $mk
$runId = $mkj.taskRunId
$log += "1.3 建任务 -> $(S $mk) runId=$runId"
$st = WaitRun $ta $runId 40
$log += "1.4 等待后状态=$($st.status)/$($st.subStatus) steps=$(($st.steps | ForEach-Object { "$($_.stepNo):$($_.status):$($_.toolKey)" }) -join ',')"
$aprs = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items
$apr = $aprs | Where-Object { $_.taskRunId -eq $runId } | Select-Object -First 1
if ($apr) {
  $log += "1.5 PENDING 审批=$($apr.approvalId) target=$($apr.targetId) hash=$($apr.canonicalParamsHash)"
  $rv = Call 'POST' "/api/v1/auth/grants/$grantId/revoke" $ta @{}
  $log += "1.6 撤销专用授权 -> $(S $rv)"
  $act = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }
  $log += "1.7 当前 ACTIVE KB-WRITE 数=$(($act | Measure-Object).Count) 含专用授权=$([bool]($act | Where-Object { $_.grantId -eq $grantId }))"
  $dec = Call 'POST' "/api/v1/auth/approvals/$($apr.approvalId)/decision" $ta @{ decision='APPROVED' }
  $log += "1.8 批准审批单 -> $(S $dec)"
  $fin = WaitTerminal $ta $runId 40
  $docsAfter = DocTotal $ta
  $log += "1.9 终态=$($fin.status)/$($fin.subStatus) errorCode=$($fin.errorCode) artifacts=$(($fin.artifacts | Measure-Object).Count)"
  $log += "1.10 文档数 before=$docsBefore after=$docsAfter delta=$($docsAfter-$docsBefore)"
  $log += "1.11 事件 latestSeq=$($fin.latestSeq)"
  $ev = Call 'GET' "/api/v1/tasks/runs/$runId/events?afterSeq=0" $ta
  $log += "1.12 事件流=" + (($ev.body -split "`n" | Where-Object { $_ -match '^event:' } | ForEach-Object { $_.Trim() }) -join ' | ')
  if ($fin.status -eq 'SUCCEEDED' -and ($docsAfter - $docsBefore) -gt 0) { $log += "1.VERDICT=FAIL 撤权后仍写入" }
  elseif ($fin.status -eq 'FAILED' -and ($docsAfter - $docsBefore) -eq 0) { $log += "1.VERDICT=PASS 撤权阻止执行且零写入" }
  elseif (($docsAfter - $docsBefore) -eq 0) { $log += "1.VERDICT=PASS(零写入) status=$($fin.status)/$($fin.subStatus)" }
  else { $log += "1.VERDICT=FAIL delta=$($docsAfter-$docsBefore)" }
} else { $log += "1.VERDICT=BLOCKED 未出现 PENDING 审批" }

# ================= 2. AC-EXT-001 停用知识库应用是否拦截 Agent 写入 =================
$log += "`n########## 2. AC-EXT-001 停用知识库应用后工具写入 ##########"
$appOn = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$true }
$log += "2.1 先确保 kb 应用启用 -> $(S $appOn)"
$docsBefore2 = DocTotal $ta
$off = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$false }
$log += "2.2 停用 kb 应用 -> $(S $off)"
$apps = (J (Call 'GET' '/api/v1/workspace/apps' $ta)).items | Where-Object { $_.appKey -eq 'kb' }
$log += "2.3 apps 中 kb.enabled=$($apps.enabled)"
$tools = (J (Call 'GET' '/api/v1/extensions/tools' $ta)).items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$log += "2.4 工具 kb.create_note.enabled=$($tools.enabled)"
$grants2 = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$kbWrite2 = ($grants2 | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' } | Select-Object -First 1).grantId
$mk2 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='停用应用后尝试写一篇笔记'; grantIds=@($kbWrite2) }
$run2 = (J $mk2).taskRunId
$log += "2.5 建任务 -> $(S $mk2) runId=$run2"
$st2 = WaitRun $ta $run2 40
$log += "2.6 等待后=$($st2.status)/$($st2.subStatus)"
$aprs2 = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $run2 } | Select-Object -First 1
if ($aprs2) {
  $dec2 = Call 'POST' "/api/v1/auth/approvals/$($aprs2.approvalId)/decision" $ta @{ decision='APPROVED' }
  $log += "2.7 批准 -> $(S $dec2)"
  $fin2 = WaitTerminal $ta $run2 40
  $docsAfter2 = DocTotal $ta
  $log += "2.8 终态=$($fin2.status) artifacts=$(($fin2.artifacts | Measure-Object).Count) docs before=$docsBefore2 after=$docsAfter2 delta=$($docsAfter2-$docsBefore2)"
  if ($fin2.status -eq 'SUCCEEDED' -and ($docsAfter2 - $docsBefore2) -gt 0) { $log += "2.VERDICT=FAIL 应用停用未拦截写入" }
  elseif (($docsAfter2 - $docsBefore2) -eq 0) { $log += "2.VERDICT=PASS 零写入 status=$($fin2.status)" }
  else { $log += "2.VERDICT=FAIL" }
} else {
  $log += "2.7 无 PENDING 审批，任务状态=$($st2.status)/$($st2.subStatus)；文档 delta=$((DocTotal $ta)-$docsBefore2)"
  $log += "2.VERDICT=PASS(未执行写入) 或需人工判读"
}
$on2 = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$true }
$log += "2.9 恢复 kb 应用启用 -> $(S $on2)"

# ================= 3. AC-AGENT-002 用户级停用工具 -> 零写入 + 审计/事件可定位 =================
$log += "`n########## 3. AC-AGENT-002 停用 kb.create_note 后零写入与拒绝可定位 ##########"
$docsBefore3 = DocTotal $ta
$td = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion='1.0.0'; enabled=$false }
$log += "3.1 停用工具 -> $(S $td)"
$grants3 = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$kbWrite3 = ($grants3 | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' } | Select-Object -First 1).grantId
$mk3 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='工具停用后尝试写一篇笔记'; grantIds=@($kbWrite3) }
$run3 = (J $mk3).taskRunId
$st3 = WaitTerminal $ta $run3 40
$docsAfter3 = DocTotal $ta
$log += "3.2 任务 -> $(S $mk3)"
$log += "3.3 终态=$($st3.status)/$($st3.subStatus) steps=$(($st3.steps | ForEach-Object { "$($_.stepNo):$($_.status):$($_.toolKey)" }) -join ',') artifacts=$(($st3.artifacts | Measure-Object).Count)"
$log += "3.4 文档 delta=$($docsAfter3-$docsBefore3)"
$aud3 = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$run3&limit=50" $ta)
$log += "3.5 审计条数=$($aud3.total) 明细=" + (($aud3.items | ForEach-Object { "$($_.action)/$($_.decision)" }) -join ',')
$ev3 = Call 'GET' "/api/v1/tasks/runs/$run3/events?afterSeq=0" $ta
$log += "3.6 事件=" + (($ev3.body -split "`n" | Where-Object { $_ -match '^event:' } | ForEach-Object { $_.Trim() }) -join ' | ')
$log += "3.7 事件体含拒绝原因=" + ($ev3.body -match 'TOOL_DISABLED_BY_USER')
$td2 = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion='1.0.0'; enabled=$true }
$log += "3.8 恢复工具启用 -> $(S $td2)"

# ================= 4. AC-TASK-007 通知投递/重送 =================
$log += "`n########## 4. AC-TASK-007 通知投递与重送 ##########"
$notes = J (Call 'GET' '/api/v1/workspace/notifications?limit=50' $ta)
$log += "4.1 通知总数=$($notes.total) items=" + (($notes.items | ForEach-Object { "$($_.notificationId):$($_.title)" }) -join ',')
$runWithArtifact = (J (Call 'GET' '/api/v1/tasks/runs?limit=20' $ta)).items | Where-Object { $_.status -eq 'SUCCEEDED' } | Select-Object -First 1
if ($runWithArtifact) {
  $log += "4.2 终态任务=$($runWithArtifact.taskRunId) notificationPending=$($runWithArtifact.notificationPending) artifacts=$(($runWithArtifact.artifacts | Measure-Object).Count)"
  $matched = $notes.items | Where-Object { $_.sourceId -eq $runWithArtifact.taskRunId }
  $log += "4.3 该任务对应通知数=$(($matched | Measure-Object).Count)"
}
$retry = Call 'POST' "/api/v1/tasks/runs/$($runWithArtifact.taskRunId)/notifications/retry" $ta @{}
$log += "4.4 重送接口探测 -> $(S $retry)"

# ================= 5. AC-AGENT-001 澄清补选 =================
$log += "`n########## 5. AC-AGENT-001 无资料时不读文件；补选后可定位 ##########"
$mk5 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='整理资料' }
$run5 = (J $mk5).taskRunId
$log += "5.1 建任务(无资料) -> $(S $mk5) runId=$run5"
$st5 = WaitRun $ta $run5 30
$log += "5.2 状态=$($st5.status)/$($st5.subStatus) steps=$(($st5.steps | ForEach-Object { "$($_.stepNo):$($_.toolKey):$($_.status)" }) -join ',')"
$log += "5.3 计划中 file.* 工具数=" + (($st5.steps | Where-Object { $_.toolKey -like 'file.*' } | Measure-Object).Count)
if ($st5.subStatus -eq 'WAITING_CLARIFICATION') {
  $files = (J (Call 'GET' '/api/v1/files?limit=5' $ta)).items
  $fid = if ($files.Count -gt 0) { $files[0].fileId } else { $null }
  $log += "5.4 选用文件=$fid"
  $cl = Call 'POST' "/api/v1/tasks/runs/$run5/clarification" $ta @{ goal='整理这份文件资料'; fileIds=@($fid); kbIds=@('kbb_alice_default'); grantIds=@() }
  $log += "5.5 补充澄清 -> $(S $cl)"
  $st5b = WaitRun $ta $run5 30
  $log += "5.6 补选后状态=$($st5b.status)/$($st5b.subStatus) planVersion=$($st5b.planVersion) steps=$(($st5b.steps | ForEach-Object { "$($_.stepNo):$($_.toolKey):$($_.status)" }) -join ',')"
  $log += "5.7 新计划 file.* 工具数=" + (($st5b.steps | Where-Object { $_.toolKey -like 'file.*' } | Measure-Object).Count)
  if ($st5b.subStatus -eq 'WAITING_APPROVAL') {
    $ap5 = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $run5 } | Select-Object -First 1
    if ($ap5) { $log += "5.8 待审批=$($ap5.approvalId) target=$($ap5.targetId)" }
  }
}

# ================= 6. AC-MEM-001 删除会话接口 =================
$log += "`n########## 6. AC-MEM-001 删除会话前提示记忆关系 ##########"
$sess = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='MEM001 删除会话验证'; mode='QA'; boundKbIds=@('kbb_alice_default') })
$log += "6.1 建会话 -> $(S (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='MEM001 删除会话验证2'; mode='QA'; boundKbIds=@('kbb_alice_default') }))"
$sessId = $sess.sessionId
$delSess = Call 'DELETE' "/api/v1/chat/sessions/$sessId" $ta
$log += "6.2 DELETE /chat/sessions/$sessId -> $(S $delSess)"
$log += "6.3 删除后 GET 会话 -> $(S (Call 'GET' "/api/v1/chat/sessions/$sessId" $ta))"

# ================= 7. AC-CHAT-004 QA 零写入 vs AGENT 任务记录 =================
$log += "`n########## 7. AC-CHAT-004 QA 不写数据 / 执行模式有任务记录 ##########"
$runsBefore7 = RunTotal $ta
$docsBefore7 = DocTotal $ta
$qa = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT004 QA'; mode='QA'; boundKbIds=@('kbb_alice_default') })
$msg = Call 'POST' "/api/v1/chat/sessions/$($qa.sessionId)/messages" $ta @{ content='帮我写一篇笔记，标题叫“QA模式不应写入”'; kbIds=@('kbb_alice_default') }
$log += "7.1 QA 发消息 -> $(S $msg)"
Start-Sleep -Seconds 3
$log += "7.2 QA 后 task_run 数=$((RunTotal $ta)) (before=$runsBefore7) 文档数=$((DocTotal $ta)) (before=$docsBefore7)"
$ag = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT004 AGENT'; mode='AGENT'; boundKbIds=@('kbb_alice_default') })
$msg2 = Call 'POST' "/api/v1/chat/sessions/$($ag.sessionId)/messages" $ta @{ content='帮我写一篇笔记，标题叫“执行模式应建任务”'; kbIds=@('kbb_alice_default') }
$log += "7.3 AGENT 模式会话=$($ag.sessionId) 发消息 -> $(S $msg2)"
$msg2j = J $msg2
Start-Sleep -Seconds 4
$log += "7.4 AGENT 后 task_run 数=$((RunTotal $ta)) taskRunId字段=$($msg2j.taskRunId)"
$log += "7.5 AGENT 后文档数=$((DocTotal $ta))"

$log -join "`n" | Set-Content -LiteralPath "$dir\01-auth-ext-agent.txt" -Encoding utf8
"WROTE 01-auth-ext-agent.txt"
