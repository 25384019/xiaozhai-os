$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log  = @()
function Call([string]$method, [string]$path, [string]$token, $bodyObj) {
  $hdr = @{}; if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 60; UseBasicParsing = $true }
  if ($bodyObj -ne $null) { $params['ContentType'] = 'application/json; charset=utf-8'; $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 10)) }
  try { $resp = Invoke-WebRequest @params; return [pscustomobject]@{ status=[int]$resp.StatusCode; body=$resp.Content } }
  catch { if ($_.Exception.Response) { $code=[int]$_.Exception.Response.StatusCode; try { $sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt=$sr.ReadToEnd() } catch { $txt='' }; return [pscustomobject]@{status=$code;body=$txt} }; return [pscustomobject]@{status=-1;body=$_.Exception.Message} }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username=$u; password='Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b=$r.body; if($b.Length -gt 700){$b=$b.Substring(0,700)+'...'}; return "[$($r.status)] $b" }
function DocTotal([string]$t) { return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=100' $t)).total) }
function WaitSub([string]$t,[string]$id,[int]$sec){ $last=$null; for($i=0;$i -lt $sec;$i+=2){ Start-Sleep -Seconds 2; $last=J (Call 'GET' "/api/v1/tasks/runs/$id" $t); if($last -and ($last.subStatus -eq 'WAITING_APPROVAL' -or $last.subStatus -eq 'WAITING_CLARIFICATION')){break}; if($last -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $last.status){break} }; return $last }
function WaitTerm([string]$t,[string]$id,[int]$sec){ $last=$null; for($i=0;$i -lt $sec;$i+=2){ Start-Sleep -Seconds 2; $last=J (Call 'GET' "/api/v1/tasks/runs/$id" $t); if($last -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $last.status){break} }; return $last }

$ta = Login 'demo_alice'
$log += "TOKEN alice=$($ta.Length)  backend_time=$(Get-Date -Format o)"
$log += "`n########## AC-EXT-001 应用停用必须拦截 Agent 工具写入（重测） ##########"
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$true } | Out-Null
$docsBefore = DocTotal $ta
$log += "E1 前置: kb 应用启用; alice 文档数=$docsBefore"
$off = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$false }
$log += "E2 停用 kb 应用 -> $(S $off)"
$apps = (J (Call 'GET' '/api/v1/workspace/apps' $ta)).items | Where-Object { $_.appKey -eq 'kb' }
$tools = (J (Call 'GET' '/api/v1/extensions/tools' $ta)).items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$log += "E3 apps.kb.enabled=$($apps.enabled) / tools.kb.create_note.enabled=$($tools.enabled)"
$g = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' } | Select-Object -First 1
$log += "E4 使用 ACTIVE KB-WRITE 授权=$($g.grantId)"
$mk = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='应用停用后写笔记验证'; grantIds=@($g.grantId) }
$rid = (J $mk).taskRunId
$log += "E5 建任务 -> $(S $mk) runId=$rid"
$st = WaitSub $ta $rid 40
$log += "E6 状态=$($st.status)/$($st.subStatus) steps=$(($st.steps | ForEach-Object { "$($_.stepNo):$($_.status):$($_.toolKey)" }) -join ',')"
$ap = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid } | Select-Object -First 1
if ($ap) {
  $log += "E7 PENDING 审批=$($ap.approvalId)"
  $log += "E8 批准 -> $(S (Call 'POST' "/api/v1/auth/approvals/$($ap.approvalId)/decision" $ta @{ decision='APPROVED' }))"
  $fin = WaitTerm $ta $rid 40
  $docsAfter = DocTotal $ta
  $log += "E9 终态=$($fin.status)/$($fin.subStatus) artifacts=$(($fin.artifacts|Measure-Object).Count) errorCode=$($fin.errorCode)"
  $log += "E10 文档数 before=$docsBefore after=$docsAfter delta=$($docsAfter-$docsBefore)"
  $ev = Call 'GET' "/api/v1/tasks/runs/$rid/events?afterSeq=0" $ta
  $log += "E11 事件体片段=" + ($ev.body.Substring(0,[Math]::Min(800,$ev.body.Length)) -replace "`r?`n",' ')
  if ($fin.status -eq 'SUCCEEDED' -and ($docsAfter-$docsBefore) -gt 0) { $log += "E.VERDICT=FAIL 应用停用仍写入" }
  elseif (($docsAfter-$docsBefore) -eq 0) { $log += "E.VERDICT=PASS/待合并 零写入（当前主工作区）" }
  else { $log += "E.VERDICT=UNKNOWN" }
} else {
  $log += "E7 无 PENDING 审批 状态=$($st.status)/$($st.subStatus) delta=$((DocTotal $ta)-$docsBefore)"
}
$log += "E12 恢复 kb 应用启用 -> $(S (Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$true }))"
$log -join "`n" | Set-Content -LiteralPath "$dir\02-ext001-retest.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\02-ext001-retest.txt" -Encoding UTF8
