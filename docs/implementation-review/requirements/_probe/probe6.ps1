$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\requirements\_probe'
$log  = @()

function Call([string]$method, [string]$path, [string]$token, $bodyObj) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 60; UseBasicParsing = $true }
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
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 500) { $b = $b.Substring(0,500) + '...' }; return "[$($r.status)] $b" }
function Steps($d) { if (-not $d -or -not $d.steps) { return '(none)' }; return (($d.steps | ForEach-Object { "$($_.stepNo):$($_.toolKey):$($_.status)" }) -join ', ') }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
$grants = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$gr = ($grants | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' })

# ---------- AC-AGENT-001 修正判定 ----------
$log += "########## AC-AGENT-001 未指定资料 -> 无文件读取 ##########"
$r1 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='整理资料'; grantIds=@($gr.grantId) }
$r1j = J $r1
$log += "AG1.1 POST -> $(S $r1)"
if ($r1j.taskRunId) {
  Start-Sleep -Seconds 6
  $d1 = J (Call 'GET' "/api/v1/tasks/runs/$($r1j.taskRunId)" $ta)
  $log += "AG1.2 status=$($d1.status)/$($d1.subStatus) steps=$(Steps $d1)"
  $tools = @($d1.steps | ForEach-Object { $_.toolKey })
  $log += "AG1.3 toolKeys=[$($tools -join ',')] file工具数=$(($tools | Where-Object { $_ -like 'file.*' }).Count)"
  $log += "AG1.4 errorCode=$($d1.errorCode) planVersion=$($d1.planVersion)"
  $ev1 = J (Call 'GET' "/api/v1/tasks/runs/$($r1j.taskRunId)/events?afterSeq=0" $ta)
  $log += "AG1.5 events total=$($ev1.total)"
}

# ---------- AC-AGENT-006 暂停/继续 ----------
$log += "`n########## AC-AGENT-006 写入后暂停继续只产生一个业务记录 ##########"
$docsB = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "AG6.0 开始前 kb 文档数=$docsB"
$r2 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：暂停继续验证'; grantIds=@($gr.grantId) }
$r2j = J $r2
$log += "AG6.1 POST -> $(S $r2)"
$rid2 = $r2j.taskRunId
if ($rid2) {
  Start-Sleep -Seconds 4
  $d2 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.2 创建后 status=$($d2.status)/$($d2.subStatus) steps=$(Steps $d2)"
  # 若在 WAITING_APPROVAL，先批准，让写入发生
  if ($d2.subStatus -eq 'WAITING_APPROVAL') {
    $apr = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid2 } | Select-Object -First 1
    $log += "AG6.3 审批单 $($apr.approvalId) -> 批准"
    $dec = Call 'POST' "/api/v1/auth/approvals/$($apr.approvalId)/decision" $ta @{ decision='APPROVE' }
    $log += "AG6.4 决策 -> $(S $dec)"
    Start-Sleep -Seconds 6
    $d3 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
    $log += "AG6.5 批准后 status=$($d3.status)/$($d3.subStatus) steps=$(Steps $d3) artifacts=$(($d3.artifacts).Count)"
  }
  $pa = Call 'POST' "/api/v1/tasks/runs/$rid2/pause" $ta @{}
  $log += "AG6.6 PAUSE -> $(S $pa)"
  $d4 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.7 暂停后状态=$($d4.status)/$($d4.subStatus) steps=$(Steps $d4)"
  $re = Call 'POST' "/api/v1/tasks/runs/$rid2/resume" $ta @{}
  $log += "AG6.8 RESUME -> $(S $re)"
  Start-Sleep -Seconds 6
  $d5 = J (Call 'GET' "/api/v1/tasks/runs/$rid2" $ta)
  $log += "AG6.9 继续后状态=$($d5.status)/$($d5.subStatus) steps=$(Steps $d5) artifacts=$(($d5.artifacts).Count)"
  $docsC = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
  $log += "AG6.10 暂停继续前后文档数: $docsB -> $docsC (差 $($docsC-$docsB))"
}

# ---------- AC-AUTH-003 撤权后排队步骤被阻止 ----------
$log += "`n########## AC-AUTH-003 撤权后排队步骤被阻止（真实撤权） ##########"
$g2 = ($grants | Where-Object { $_.resourceDomain -eq 'TASK' -and $_.actionScope -eq 'WRITE' })
$log += "A3.1 用于任务创建的授权 TASK-WRITE=$($g2.grantId) KB-WRITE=$($gr.grantId)"
$r4 = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：撤权验证'; grantIds=@($gr.grantId, $g2.grantId) }
$r4j = J $r4
$log += "A3.2 POST 建任务 -> $(S $r4)"
$rid4 = $r4j.taskRunId
if ($rid4) {
  Start-Sleep -Seconds 4
  $d6 = J (Call 'GET' "/api/v1/tasks/runs/$rid4" $ta)
  $log += "A3.3 建后 status=$($d6.status)/$($d6.subStatus) steps=$(Steps $d6)"
  # 撤权 KB-WRITE（乐观锁 grantVersion）
  $rv = Call 'POST' "/api/v1/auth/grants/$($gr.grantId)/revoke" $ta @{ expectedVersion=$gr.grantVersion }
  $log += "A3.4 撤销 KB-WRITE 授权 -> $(S $rv)"
  $apr4 = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid4 } | Select-Object -First 1
  if ($apr4) {
    $dec4 = Call 'POST' "/api/v1/auth/approvals/$($apr4.approvalId)/decision" $ta @{ decision='APPROVE' }
    $log += "A3.5 批准审批单 $($apr4.approvalId) -> $(S $dec4)"
  } else { $log += "A3.5 无 PENDING 审批（可能已在撤权前后变化）" }
  Start-Sleep -Seconds 7
  $d7 = J (Call 'GET' "/api/v1/tasks/runs/$rid4" $ta)
  $log += "A3.6 撤权+批准后 status=$($d7.status)/$($d7.subStatus) steps=$(Steps $d7) errorCode=$($d7.errorCode)"
  $ev4 = J (Call 'GET' "/api/v1/tasks/runs/$rid4/events?afterSeq=0" $ta)
  $log += "A3.7 events=" + (($ev4.items | ForEach-Object { $_.type }) -join ',')
  $log += "A3.8 是否出现 step.failed/approval.mismatch: $((($ev4.items | ForEach-Object { $_.type }) -match 'step.failed|approval.mismatch').Count -gt 0)"
  # 恢复授权，避免污染环境
  $ng = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }
  if (-not $ng) {
    $re = Call 'POST' '/api/v1/auth/grants' $ta @{ resourceDomain='KB'; resourceScopeRef='*'; actionScope='WRITE' }
    $log += "A3.9 恢复 KB-WRITE 授权 -> $(S $re)"
  }
}

# ---------- AC-AGENT-002 未注册工具 -> 业务数据无变化 + 拒绝步骤可见 ----------
$log += "`n########## AC-AGENT-002 未注册/停用工具 -> 无业务变化 ##########"
$tool = (J (Call 'GET' '/api/v1/extensions/tools' $ta)).items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$docsD = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$offT = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$tool.toolVersion; enabled=$false }
$log += "AG2.1 停用 kb.create_note -> $(S $offT)"
$r5 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：停用工具验证'; grantIds=@($gr.grantId) })
Start-Sleep -Seconds 7
$d8 = J (Call 'GET' "/api/v1/tasks/runs/$($r5.taskRunId)" $ta)
$docsE = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "AG2.2 停用后任务 $($r5.taskRunId) status=$($d8.status)/$($d8.subStatus) steps=$(Steps $d8) errorCode=$($d8.errorCode)"
$log += "AG2.3 业务数据变化: 文档数 $docsD -> $docsE (差 $($docsE-$docsD)) artifacts=$(($d8.artifacts).Count)"
$ev5 = J (Call 'GET' "/api/v1/tasks/runs/$($r5.taskRunId)/events?afterSeq=0" $ta)
$log += "AG2.4 events total=$($ev5.total) 类型=" + (($ev5.items | ForEach-Object { $_.type }) -join ',')
$aud5 = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($r5.taskRunId)&limit=50" $ta)
$log += "AG2.5 审计=" + (($aud5.items | ForEach-Object { "$($_.action):$($_.decision)" }) -join ',')
$onT = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$tool.toolVersion; enabled=$true }
$log += "AG2.6 恢复启用 -> [$($onT.status)]"

# ---------- AC-CORE-002 去重计数 ----------
$log += "`n########## AC-CORE-002 最近使用去重与首位 ##########"
$r0 = J (Call 'GET' '/api/v1/workspace/recent' $ta)
$kbCount = @($r0.items | Where-Object { $_.appKey -eq 'kb' }).Count
$log += "CORE2.1 items=" + (($r0.items | ForEach-Object { $_.appKey }) -join ',') + " total=$($r0.total)"
$log += "CORE2.2 kb 出现次数=$kbCount 首位=$($r0.items[0].appKey)"

# ---------- 未知路径 vs 会话删除 500 ----------
$log += "`n########## 路由探测：DELETE /chat/sessions/{id} 500 是否普遍 ##########"
$d1 = Call 'DELETE' '/api/v1/chat/sessions/chs_not_exist' $ta
$log += "RT.1 DELETE 不存在会话 -> $(S $d1)"
$d2 = Call 'GET' '/api/v1/chat/sessions/chs_not_exist' $ta
$log += "RT.2 GET 不存在会话（应 405/404） -> $(S $d2)"
$d3 = Call 'DELETE' '/api/v1/definitely/not/a/route' $ta
$log += "RT.3 完全未知路径 DELETE -> $(S $d3)"
$d4 = Call 'GET' '/api/v1/definitely/not/a/route' $ta
$log += "RT.4 完全未知路径 GET -> $(S $d4)"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe6.out.txt" -Encoding utf8
"WROTE probe6.out.txt"