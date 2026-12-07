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
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 440) { $b = $b.Substring(0,440) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
$grants = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$gr = ($grants | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' })
$log += "ACTIVE KB-WRITE = $($gr.grantId)"

# ---------- AC-TASK-001 干净测量 ----------
$log += "`n########## AC-TASK-001 待办勾选 DONE 不产生 task_run ##########"
$title = 'TASK001-' + (Get-Random -Minimum 1000 -Maximum 9999)
$td = J (Call 'POST' '/api/v1/tasks/todos' $ta @{ title=$title })
$before = (J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$done = Call 'PATCH' "/api/v1/tasks/todos/$($td.todoId)" $ta @{ status='DONE' }
$after = (J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$log += "T1.1 待办 todoId=$($td.todoId) title=$title"
$log += "T1.2 PATCH DONE -> $(S $done)"
$log += "T1.3 task_run 总数 before=$before after=$after diff=$($after-$before)（应为 0）"
$ag = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal="整理资料：$title"; grantIds=@($gr.grantId) })
$log += "T1.4 AI 任务同标题 -> taskRunId=$($ag.taskRunId)"
$log += "T1.5 两者标识不同：todo=$($td.todoId) run=$($ag.taskRunId) 独立=$($td.todoId -ne $ag.taskRunId)"
Start-Sleep -Seconds 2
$td2 = (J (Call 'GET' '/api/v1/tasks/todos?limit=50' $ta)).items | Where-Object { $_.todoId -eq $td.todoId }
$log += "T1.6 勾选后待办 status=$($td2.status)（AI 任务不受影响，其状态见下）"
$agNow = J (Call 'GET' "/api/v1/tasks/runs/$($ag.taskRunId)" $ta)
$log += "T1.7 AI 任务当前 status=$($agNow.status)/$($agNow.subStatus)"

# ---------- AC-AUTH-003 撤权后排队步骤（复测并留产物） ----------
$log += "`n########## AC-AUTH-003 撤权后排队步骤是否被阻止（关键复测） ##########"
$grNow = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }
$log += "A3.1 使用 KB-WRITE=$($grNow.grantId) v$($grNow.grantVersion)"
$r = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：撤权阻止验证 ' + (Get-Random -Minimum 100 -Maximum 999); grantIds=@($grNow.grantId) })
$rid = $r.taskRunId
Start-Sleep -Seconds 4
$d1 = J (Call 'GET' "/api/v1/tasks/runs/$rid" $ta)
$log += "A3.2 taskRunId=$rid status=$($d1.status)/$($d1.subStatus)"
$docsBefore = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "A3.3 撤权前 kb 文档数=$docsBefore"
$rv = Call 'POST' "/api/v1/auth/grants/$($grNow.grantId)/revoke" $ta @{}
$log += "A3.4 撤销 KB-WRITE（无 body） -> $(S $rv)"
$grAfter = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }
$log += "A3.5 撤权后剩余 ACTIVE KB-WRITE=$(($grAfter | ForEach-Object { $_.grantId }) -join ',')"
$apr = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items | Where-Object { $_.taskRunId -eq $rid } | Select-Object -First 1
if ($apr) {
  $log += "A3.6 已挂起审批单 $($apr.approvalId)"
  $dec = Call 'POST' "/api/v1/auth/approvals/$($apr.approvalId)/decision" $ta @{ decision='APPROVED' }
  $log += "A3.7 撤权后批准 -> $(S $dec)"
}
Start-Sleep -Seconds 8
$d2 = J (Call 'GET' "/api/v1/tasks/runs/$rid" $ta)
$docsAfter = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "A3.8 最终 status=$($d2.status)/$($d2.subStatus) errorCode=$($d2.errorCode) artifacts=" + (($d2.artifacts | ConvertTo-Json -Depth 4 -Compress))
$log += "A3.9 撤权前后 kb 文档数: $docsBefore -> $docsAfter diff=$($docsAfter-$docsBefore)（若 >0 = 撤权未阻止写入）"
$ev = & curl.exe -s --max-time 6 -H "Authorization: Bearer $ta" "$base/api/v1/tasks/runs/$rid/events?afterSeq=0" 2>$null
$types = @(); foreach ($line in $ev) { if ($line -match '^event:\s*(.+)$') { $types += $matches[1].Trim() } }
$log += "A3.10 SSE=" + ($types -join ',')
# 恢复
$rg = Call 'POST' '/api/v1/auth/grants' $ta @{ granteeType='AGENT'; resourceDomain='KB'; resourceScopeRef='*'; actionScope='WRITE' }
$log += "A3.11 恢复 KB-WRITE -> status=$($rg.status) id=$((J $rg).grantId)"

# ---------- AC-PROV-003 / AC-PROV-004 / AC-CHAT-002 ----------
$log += "`n########## AC-PROV-003 切换模型不改既有消息模型标记 ##########"
$pv = (J (Call 'GET' '/api/v1/providers' $ta)).items
$log += "P3.1 供应商: " + (($pv | ForEach-Object { "$($_.providerId):$($_.defaultModel):$($_.status)" }) -join ' | ')
$pA = $pv | Where-Object { $_.status -eq 'AVAILABLE' } | Select-Object -First 1
$pB = $pv | Where-Object { $_.status -eq 'AVAILABLE' -and $_.providerId -ne $pA.providerId } | Select-Object -First 1
if (-not $pB) {
  $np = J (Call 'POST' '/api/v1/providers' $ta @{ name='PROV3-B'; baseUrl='mock://deterministic'; defaultModel='mock-b'; isMock=$true })
  $pB = $np
  $log += "P3.2 新建第二 Mock 供应商 $($np.providerId) model=mock-b"
}
$sess = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='PROV003 模型切换'; mode='QA'; boundKbIds=@() })
$pt = Call 'PATCH' "/api/v1/chat/sessions/$($sess.sessionId)" $ta @{ activeProviderId=$pA.providerId; activeModel=$pA.defaultModel }
$log += "P3.3 会话设为 $($pA.providerId)/$($pA.defaultModel) -> $(S $pt)"
$m1 = J (Call 'POST' "/api/v1/chat/sessions/$($sess.sessionId)/messages" $ta @{ content='模型A的回答' })
Start-Sleep -Seconds 3
$msg1 = J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log += "P3.4 消息1 modelSnapshot=" + ($msg1.modelSnapshot | ConvertTo-Json -Compress)
$pt2 = Call 'PATCH' "/api/v1/chat/sessions/$($sess.sessionId)" $ta @{ activeProviderId=$pB.providerId; activeModel=$pB.defaultModel }
$log += "P3.5 切换到 $($pB.providerId)/$($pB.defaultModel) -> status=$($pt2.status)"
$m2 = J (Call 'POST' "/api/v1/chat/sessions/$($sess.sessionId)/messages" $ta @{ content='模型B的回答' })
Start-Sleep -Seconds 3
$msg2 = J (Call 'GET' "/api/v1/chat/messages/$($m2.messageId)" $ta)
$msg1Again = J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log += "P3.6 消息2 modelSnapshot=" + ($msg2.modelSnapshot | ConvertTo-Json -Compress)
$log += "P3.7 切换后重读消息1 modelSnapshot=" + ($msg1Again.modelSnapshot | ConvertTo-Json -Compress)
$log += "P3.8 消息1模型标记是否被改写: $($msg1Again.modelSnapshot.model -ne $msg1.modelSnapshot.model)（应为 False）"

$log += "`n########## AC-PROV-004 / AC-CHAT-002 取消生成保留半段、无完成标记 ##########"
$s2 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='取消生成验证'; mode='QA'; boundKbIds=@('kbb_alice_default') })
$m3 = J (Call 'POST' "/api/v1/chat/sessions/$($s2.sessionId)/messages" $ta @{ content='请写一段很长的回答，用于测试取消'; kbIds=@('kbb_alice_default') })
Start-Sleep -Milliseconds 300
$cancel = Call 'POST' "/api/v1/chat/messages/$($m3.messageId)/cancel" $ta @{}
$log += "C2.1 立即 CANCEL -> $(S $cancel)"
Start-Sleep -Seconds 3
$msg3 = J (Call 'GET' "/api/v1/chat/messages/$($m3.messageId)" $ta)
$log += "C2.2 取消后消息 status=$($msg3.status) 正文长度=$($msg3.contentText.Length)"
$log += "C2.3 正文片段=" + ($msg3.contentText.Substring(0,[Math]::Min(80,$msg3.contentText.Length)) -replace "`r?`n",'\n')
$log += "C2.4 是否含完成标记/stream.completed 语义: status COMPLETED=$($msg3.status -eq 'COMPLETED')"
# 再去取消已完成的
$m4 = J (Call 'POST' "/api/v1/chat/sessions/$($s2.sessionId)/messages" $ta @{ content='第二条用于已完成后再取消' })
Start-Sleep -Seconds 3
$cancel2 = Call 'POST' "/api/v1/chat/messages/$($m4.messageId)/cancel" $ta @{}
$log += "C2.5 对已完成消息再 CANCEL -> $(S $cancel2)"
$msg4 = J (Call 'GET' "/api/v1/chat/messages/$($m4.messageId)" $ta)
$log += "C2.6 再取消后 status=$($msg4.status)（迟到片段是否被追加：正文长度=$($msg4.contentText.Length)）"

# ---------- AC-PROV-001 mock 删除后不可用 ----------
$log += "`n########## AC-PROV-001 删除连接后新请求不能使用该凭据 ##########"
$mockP = (J (Call 'GET' '/api/v1/providers' $ta)).items | Where-Object { $_.isMock -eq $true } | Select-Object -First 1
$dl = Call 'DELETE' "/api/v1/providers/$($mockP.providerId)" $ta
$log += "PV1.1 DELETE mock 供应商 $($mockP.providerId) -> status=$($dl.status)"
$after = (J (Call 'GET' '/api/v1/providers' $ta)).items | Where-Object { $_.providerId -eq $mockP.providerId }
$log += "PV1.2 删除后该 provider status=$($after.status)（应为 DISABLED）"
$s3 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='PV1 删除凭据后'; mode='QA'; boundKbIds=@() })
$pt3 = Call 'PATCH' "/api/v1/chat/sessions/$($s3.sessionId)" $ta @{ activeProviderId=$mockP.providerId; activeModel=$mockP.defaultModel }
$log += "PV1.3 会话指定已删除供应商 -> $(S $pt3)"
$m5 = Call 'POST' "/api/v1/chat/sessions/$($s3.sessionId)/messages" $ta @{ content='用已删除凭据提问' }
$log += "PV1.4 用已删除凭据发消息 -> $(S $m5)"
$log += "PV1.5 列表是否仍回明文密钥: " + ((Call 'GET' '/api/v1/providers' $ta).body -match 'sk-')

$log -join "`n" | Set-Content -LiteralPath "$dir\probe7.out.txt" -Encoding utf8
"WROTE probe7.out.txt"