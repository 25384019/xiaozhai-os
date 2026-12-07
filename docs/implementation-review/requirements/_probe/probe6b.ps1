$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\requirements\_probe'
$log  = @()

function Call([string]$method, [string]$path, [string]$token, $bodyObj) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 30; UseBasicParsing = $true }
  if ($null -ne $bodyObj) {
    $params['ContentType'] = 'application/json; charset=utf-8'
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 10))
  }
  try { $resp = Invoke-WebRequest @params; return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content } }
  catch {
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
      return [pscustomobject]@{ status = $code; body = $txt }
    }
    return [pscustomobject]@{ status = -1; body = $_.Exception.Message }
  }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { if (-not $r -or -not $r.body) { return $null }; try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 460) { $b = $b.Substring(0,460) + '...' }; return "[$($r.status)] $b" }
function Steps($d) { if (-not $d -or -not $d.steps) { return '(none)' }; return (($d.steps | ForEach-Object { "$($_.stepNo):$($_.toolKey):$($_.status)" }) -join ', ') }
function SseDump([string]$token, [string]$path, [int]$maxSec = 5) {
  $raw = & curl.exe -s --max-time $maxSec -H "Authorization: Bearer $token" "$base$path" 2>$null
  $types = @()
  foreach ($line in $raw) { if ($line -match '^event:\s*(.+)$') { $types += $matches[1].Trim() } }
  return ($types -join ',')
}

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
$grants = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$gr = ($grants | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' })
$log += "授权 KB-WRITE=$($gr.grantId) grantVersion=$($gr.grantVersion)"

$log += "`n########## AC-AGENT-001 整理资料 无文件读取 ##########"
$r1 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='整理资料'; grantIds=@($gr.grantId) }
$r1j = J $r1
$log += "AG1.1 POST -> status=$($r1.status) taskRunId=$($r1j.taskRunId)"
if ($r1j.taskRunId) {
  Start-Sleep -Seconds 6
  $d1 = J (Call 'GET' "/api/v1/tasks/runs/$($r1j.taskRunId)" $ta)
  $tools = @($d1.steps | ForEach-Object { $_.toolKey })
  $log += "AG1.2 status=$($d1.status)/$($d1.subStatus) steps=$(Steps $d1)"
  $log += "AG1.3 toolKeys=[$($tools -join ',')] fileCount=$(($tools | Where-Object { $_ -like 'file.*' }).Count)"
  $log += "AG1.4 errorCode=$($d1.errorCode)"
  $log += "AG1.5 SSE=" + (SseDump $ta "/api/v1/tasks/runs/$($r1j.taskRunId)/events?afterSeq=0" 5)
}

$log += "`n########## AC-AGENT-006 暂停继续只产生一个业务记录 ##########"
$docsB = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "AG6.0 开始前 kb 文档数=$docsB"
$r2 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：暂停继续验证'; grantIds=@($gr.grantId) })
$rid2 = $r2.taskRunId
$log += "AG6.1 taskRunId=$rid2"
if ($rid2) {
  Start-Sleep -Seconds 4
  $d2 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.2 status=$($d2.status)/$($d2.subStatus) steps=$(Steps $d2)"
  if ($d2.subStatus -eq 'WAITING_APPROVAL') {
    $apr = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid2 } | Select-Object -First 1
    $log += "AG6.3 PENDING approval=$($apr.approvalId)"
    $dec = Call 'POST' "/api/v1/auth/approvals/$($apr.approvalId)/decision" $ta @{ decision='APPROVED' }
    $log += "AG6.4 批准 -> $(S $dec)"
    Start-Sleep -Seconds 6
    $d3 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
    $log += "AG6.5 批准后 status=$($d3.status)/$($d3.subStatus) steps=$(Steps $d3) artifacts=$(($d3.artifacts).Count)"
  }
  $pa = Call 'POST' "/api/v1/tasks/runs/$rid2/pause" $ta @{}
  $log += "AG6.6 PAUSE -> $(S $pa)"
  $d4 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.7 暂停后 status=$($d4.status)/$($d4.subStatus) steps=$(Steps $d4)"
  $re = Call 'POST' "/api/v1/tasks/runs/$rid2/resume" $ta @{}
  $log += "AG6.8 RESUME -> $(S $re)"
  Start-Sleep -Seconds 6
  $d5 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.9 继续后 status=$($d5.status)/$($d5.subStatus) steps=$(Steps $d5) artifacts=$(($d5.artifacts).Count)"
  $docsC = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
  $log += "AG6.10 文档数 $docsB -> $docsC diff=$($docsC-$docsB) artifacts=$(($d5.artifacts).Count)"
}

$log += "`n########## AC-AUTH-003 撤权后排队步骤被阻止 ##########"
$gTask = ($grants | Where-Object { $_.resourceDomain -eq 'TASK' -and $_.actionScope -eq 'WRITE' })
$r4 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：撤权验证'; grantIds=@($gr.grantId, $gTask.grantId) })
$rid4 = $r4.taskRunId
$log += "A3.1 taskRunId=$rid4"
if ($rid4) {
  Start-Sleep -Seconds 4
  $d6 = J (Call 'GET' "/api/v1/tasks/runs/$rid4" $ta)
  $log += "A3.2 status=$($d6.status)/$($d6.subStatus) steps=$(Steps $d6)"
  $rv = Call 'POST' "/api/v1/auth/grants/$($gr.grantId)/revoke" $ta @{ expectedVersion=$gr.grantVersion }
  $log += "A3.3 撤销 KB-WRITE -> $(S $rv)"
  $apr4 = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid4 } | Select-Object -First 1
  if ($apr4) {
    $dec4 = Call 'POST' "/api/v1/auth/approvals/$($apr4.approvalId)/decision" $ta @{ decision='APPROVED' }
    $log += "A3.4 撤权后批准 -> $(S $dec4)"
  } else { $log += "A3.4 无 PENDING 审批" }
  Start-Sleep -Seconds 8
  $d7 = J (Call 'GET' "/api/v1/tasks/runs/$rid4" $ta)
  $log += "A3.5 status=$($d7.status)/$($d7.subStatus) steps=$(Steps $d7) errorCode=$($d7.errorCode) artifacts=$(($d7.artifacts).Count)"
  $log += "A3.6 SSE=" + (SseDump $ta "/api/v1/tasks/runs/$rid4/events?afterSeq=0" 6)
  $reG = Call 'POST' '/api/v1/auth/grants' $ta @{ resourceDomain='KB'; resourceScopeRef='*'; actionScope='WRITE' }
  $log += "A3.7 恢复 KB-WRITE -> status=$($reG.status)"
}

$log += "`n########## AC-AGENT-002 停用工具 -> 无业务变化 ##########"
$tool = (J (Call 'GET' '/api/v1/extensions/tools' $ta)).items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$docsD = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$offT = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$tool.toolVersion; enabled=$false }
$log += "AG2.1 停用 -> status=$($offT.status)"
$grNow = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }
$r5 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：停用工具验证'; grantIds=@($grNow.grantId) })
Start-Sleep -Seconds 7
$d8 = J (Call 'GET' "/api/v1/tasks/runs/$($r5.taskRunId)" $ta)
$docsE = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "AG2.2 task=$($r5.taskRunId) status=$($d8.status)/$($d8.subStatus) steps=$(Steps $d8) errorCode=$($d8.errorCode)"
$log += "AG2.3 文档数 $docsD -> $docsE diff=$($docsE-$docsD) artifacts=$(($d8.artifacts).Count)"
$log += "AG2.4 SSE=" + (SseDump $ta "/api/v1/tasks/runs/$($r5.taskRunId)/events?afterSeq=0" 5)
$aud5 = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($r5.taskRunId)&limit=50" $ta)
$log += "AG2.5 审计=" + (($aud5.items | ForEach-Object { "$($_.action):$($_.decision)" }) -join ',')
$onT = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$tool.toolVersion; enabled=$true }
$log += "AG2.6 恢复 -> status=$($onT.status)"

$log += "`n########## 路由与错误处理探测 ##########"
$log += "RT.1 DELETE 不存在会话 -> $(S (Call 'DELETE' '/api/v1/chat/sessions/chs_not_exist' $ta))"
$log += "RT.2 GET 不存在会话 -> $(S (Call 'GET' '/api/v1/chat/sessions/chs_not_exist' $ta))"
$log += "RT.3 DELETE 未知路径 -> $(S (Call 'DELETE' '/api/v1/definitely/not/a/route' $ta))"
$log += "RT.4 GET 未知路径 -> $(S (Call 'GET' '/api/v1/definitely/not/a/route' $ta))"
$log += "RT.5 POST /tasks/runs 非法 sourceType -> $(S (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='x'; grantIds=@($grNow.grantId); sourceType='BOGUS' }))"
$log += "RT.6 GET /kb/documents 缺 kbId -> $(S (Call 'GET' '/api/v1/kb/documents' $ta))"
$log += "RT.7 DELETE /memories 缺 expectedVersion -> $(S (Call 'DELETE' '/api/v1/memories/mem_not_exist' $ta))"

$log += "`n########## AC-CORE-002 最近使用去重 ##########"
$log += "CORE2.1 open kb    -> status=$((Call 'POST' '/api/v1/workspace/recent' $ta @{ appKey='kb' }).status)"
$log += "CORE2.2 open music -> status=$((Call 'POST' '/api/v1/workspace/recent' $ta @{ appKey='music' }).status)"
$log += "CORE2.3 open kb    -> status=$((Call 'POST' '/api/v1/workspace/recent' $ta @{ appKey='kb' }).status)"
$r0 = J (Call 'GET' '/api/v1/workspace/recent' $ta)
$log += "CORE2.4 items=" + (($r0.items | ForEach-Object { $_.appKey }) -join ',') + " total=$($r0.total)"
$log += "CORE2.5 kbCount=$(@($r0.items | Where-Object { $_.appKey -eq 'kb' }).Count) first=$($r0.items[0].appKey)"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe6.out.txt" -Encoding utf8
"WROTE probe6.out.txt"