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
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 420) { $b = $b.Substring(0,420) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'

$log += "########## AC-PROV-003 切换模型不改既有消息模型标记（修正字段名后） ##########"
$pv = (J (Call 'GET' '/api/v1/providers' $ta)).items
$log += "P3.1 供应商: " + (($pv | ForEach-Object { "$($_.providerId):$($_.isMock):$($_.status)" }) -join ' | ')
# 先恢复一个 AVAILABLE mock
$mock = $pv | Where-Object { $_.isMock -eq $true -and $_.status -eq 'AVAILABLE' } | Select-Object -First 1
if (-not $mock) {
  $nm = J (Call 'POST' '/api/v1/providers' $ta @{ name='P3 Mock'; baseUrl='mock://deterministic'; defaultModel='mock-a'; isMock=$true })
  $log += "P3.2 新建 mock 供应商 -> $($nm.providerId)"
  $mock = $nm
}
$pvA = J (Call 'GET' '/api/v1/providers' $ta)
$pvA = $pvA.items | Where-Object { $_.isMock -eq $true } 
$p1 = $pvA[0]
$provB = J (Call 'POST' '/api/v1/providers' $ta @{ name='P3 MockB'; baseUrl='mock://deterministic'; defaultModel='mock-b'; isMock=$true })
$log += "P3.3 供应商 A=$($p1.providerId)/$($p1.defaultModel)  B=$($provB.providerId)/$($provB.defaultModel)"

$sess = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='PROV003 模型切换'; mode='QA'; boundKbIds=@() })
$pt1 = Call 'PATCH' "/api/v1/chat/sessions/$($sess.sessionId)" $ta @{ providerId=$p1.providerId; model=$p1.defaultModel }
$log += "P3.4 会话设为 A -> $(S $pt1)"
$m1 = J (Call 'POST' "/api/v1/chat/sessions/$($sess.sessionId)/messages" $ta @{ content='模型A回答一' })
Start-Sleep -Seconds 3
$v1 = J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log += "P3.5 消息1 modelSnapshot=" + ($v1.modelSnapshot | ConvertTo-Json -Compress)
$pt2 = Call 'PATCH' "/api/v1/chat/sessions/$($sess.sessionId)" $ta @{ providerId=$provB.providerId; model=$provB.defaultModel }
$log += "P3.6 切换到 B -> $(S $pt2)"
$m2 = J (Call 'POST' "/api/v1/chat/sessions/$($sess.sessionId)/messages" $ta @{ content='模型B回答二' })
Start-Sleep -Seconds 3
$v2 = J (Call 'GET' "/api/v1/chat/messages/$($m2.messageId)" $ta)
$v1again = J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log += "P3.7 消息2 modelSnapshot=" + ($v2.modelSnapshot | ConvertTo-Json -Compress)
$log += "P3.8 切换后重读消息1 modelSnapshot=" + ($v1again.modelSnapshot | ConvertTo-Json -Compress)
$log += "P3.9 消息1 模型标记被改写? $($v1again.modelSnapshot.model -ne $v1.modelSnapshot.model)（应 False）"
$log += "P3.10 两条消息 provider 不同? $($v2.modelSnapshot.providerId -ne $v1.modelSnapshot.providerId)"

$log += "`n########## AC-TOOL-001 单位换算/计算器类工具 ##########"
$tools = J (Call 'GET' '/api/v1/extensions/tools' $ta)
$log += "TOOL1.1 工具目录: " + (($tools.items | ForEach-Object { $_.toolKey }) -join ', ')
$log += "TOOL1.2 是否存在换算/计算器工具: $((($tools.items | ForEach-Object { $_.toolKey }) -match 'convert|calc|unit|math').Count -gt 0)"

$log += "`n########## AC-TOOL-002 计时器 45 分钟 + 结束提醒 ##########"
$tm = J (Call 'POST' '/api/v1/tools/timers' $ta @{ mode='COUNTDOWN'; durationSec=2700 })
$log += "TOOL2.1 建 45 分钟 -> timerId=$($tm.timerId) endAt=$($tm.endAtUtc) status=$($tm.status)"
$g = J (Call 'GET' "/api/v1/tools/timers/$($tm.timerId)" $ta)
$log += "TOOL2.2 GET -> status=$($g.status) remaining=$($g.remainingSec)"
$p = J (Call 'PATCH' "/api/v1/tools/timers/$($tm.timerId)" $ta @{ action='PAUSE' })
$log += "TOOL2.3 PAUSE -> status=$($p.status) remaining=$($p.remainingSec)"
$r2 = J (Call 'PATCH' "/api/v1/tools/timers/$($tm.timerId)" $ta @{ action='RESUME' })
$log += "TOOL2.4 RESUME -> status=$($r2.status) endAt=$($r2.endAtUtc)"
$c = J (Call 'PATCH' "/api/v1/tools/timers/$($tm.timerId)" $ta @{ action='CANCEL' })
$log += "TOOL2.5 CANCEL -> status=$($c.status)"
$log += "TOOL2.6 结束提醒（通知投递通道）: 系统无 notifications 投递实现（P0 无通道），仅 timer.status=COMPLETED"

$log += "`n########## AC-MUSIC-001/003 切页不断播（前端实现核对） ##########"
$log += "MUS1.1 GlobalAudioPlayer 挂在 WorkspaceShell（router-view 之外）: frontend/src/layouts/WorkspaceShell.vue:68"
$log += "MUS1.2 usePlayerStore 顶层单例: frontend/src/stores/player.ts"
$q = J (Call 'GET' '/api/v1/music/queue?deviceId=web-default' $ta)
$log += "MUS1.3 queue PUT/GET version=$($q.version) trackIds=$($q.trackIds.Count) index=$($q.currentIndex) playMode=$($q.playMode)"

$log += "`n########## AC-CORE-004 窄屏编辑草稿（前端实现核对） ##########"
$log += "CORE4.1 KbView/ChatView 草稿存于组件内 ref（非持久化）: ChatView.vue:58, KbView"
$log += "CORE4.2 无 localStorage 草稿持久化实现（全局 grep draft 仅组件 ref）"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe8.out.txt" -Encoding utf8
"WROTE probe8.out.txt"