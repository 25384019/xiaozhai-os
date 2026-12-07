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
  try {
    $resp = Invoke-WebRequest @params
    return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content; hdrs = $resp.Headers }
  } catch {
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
      return [pscustomobject]@{ status = $code; body = $txt; hdrs = $null }
    }
    return [pscustomobject]@{ status = -1; body = $_.Exception.Message; hdrs = $null }
  }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { if (-not $r -or -not $r.body) { return $null }; try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 600) { $b = $b.Substring(0,600) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'

# ---------- AC-MEM-001：CONFIRMED 记忆 -> 新会话提问 memoryRefs ----------
$log += "########## AC-MEM-001 CONFIRMED 记忆注入 + 删除会话不删记忆 ##########"
$topic = 'mem001.' + (Get-Random -Minimum 1000 -Maximum 9999)
$mk = Call 'POST' '/api/v1/memories' $ta @{ category='PREFERENCE'; topicKey=$topic; contentText='我的代码注释一律用中文'; scope='GLOBAL'; confirmed=$true; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL' }
$mem = J $mk
$log += "MEM001.1 create confirmed=true -> $(S $mk)"
$log += "MEM001.2 status=$($mem.status) version=$($mem.version)"
$cs = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='MEM001 新会话'; mode='QA'; boundKbIds=@() })
$cm = J (Call 'POST' "/api/v1/chat/sessions/$($cs.sessionId)/messages" $ta @{ content='我的注释习惯是什么？' })
Start-Sleep -Seconds 3
$full = J (Call 'GET' "/api/v1/chat/messages/$($cm.messageId)" $ta)
$log += "MEM001.3 新会话($($cs.sessionId)) 提问后 memoryRefs=$(($full.memoryRefs) -join ',')"
$log += "MEM001.4 包含新确认记忆? $($full.memoryRefs -contains $mem.memoryId)"
# 会话内是否有“删除会话”接口？OpenAPI 检查后再定；此处探测
$dels = Call 'DELETE' "/api/v1/chat/sessions/$($cs.sessionId)" $ta
$log += "MEM001.5 DELETE /chat/sessions/{id} -> $(S $dels)"
$after = J (Call 'GET' '/api/v1/memories?limit=80' $ta)
$still = $after.items | Where-Object { $_.memoryId -eq $mem.memoryId }
$log += "MEM001.6 会话相关操作后记忆仍存在? status=$($still.status)"

# ---------- AC-MEM-003：过期记忆不进入请求 ----------
$log += "`n########## AC-MEM-003 过期记忆不进入请求 ##########"
$exp = Call 'POST' '/api/v1/memories' $ta @{ category='PREFERENCE'; topicKey=($topic+'.exp'); contentText='这条已过期偏好不应进入提示词'; scope='GLOBAL'; confirmed=$true; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL'; validTo='2020-01-01T00:00:00' }
$expj = J $exp
$log += "MEM003.1 建 validTo=2020 的过期记忆 -> $(S $exp)"
$cm2 = J (Call 'POST' "/api/v1/chat/sessions/$($cs.sessionId)/messages" $ta @{ content='再过一次偏好' })
Start-Sleep -Seconds 3
$full2 = J (Call 'GET' "/api/v1/chat/messages/$($cm2.messageId)" $ta)
$log += "MEM003.2 memoryRefs=$(($full2.memoryRefs) -join ',') 含过期条目=$($full2.memoryRefs -contains $expj.memoryId)"
$log += "MEM003.3 citations 数=$($full2.citations.Count)"

# ---------- AC-CHAT-001：两会话交替提问，各自历史 ----------
$log += "`n########## AC-CHAT-001 两会话交替提问 -> 各自只显示自己的历史 ##########"
$s1 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT001-A'; mode='QA'; boundKbIds=@() })
$s2 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT001-B'; mode='QA'; boundKbIds=@() })
$log += "CHAT1.1 两个会话 A=$($s1.sessionId) B=$($s2.sessionId)"
$a1 = J (Call 'POST' "/api/v1/chat/sessions/$($s1.sessionId)/messages" $ta @{ content='A 会话第一问' })
Start-Sleep -Seconds 2
$b1 = J (Call 'POST' "/api/v1/chat/sessions/$($s2.sessionId)/messages" $ta @{ content='B 会话第一问' })
Start-Sleep -Seconds 2
$a2 = J (Call 'POST' "/api/v1/chat/sessions/$($s1.sessionId)/messages" $ta @{ content='A 会话第二问' })
Start-Sleep -Seconds 3
$ma = J (Call 'GET' "/api/v1/chat/sessions/$($s1.sessionId)/messages?limit=20" $ta)
$mb = J (Call 'GET' "/api/v1/chat/sessions/$($s2.sessionId)/messages?limit=20" $ta)
$log += "CHAT1.2 A 会话消息 total=$($ma.total)：" + (($ma.items | ForEach-Object { "$($_.role):$($_.contentText.Substring(0,[Math]::Min(12,$_.contentText.Length)))" }) -join ' || ')
$log += "CHAT1.3 B 会话消息 total=$($mb.total)：" + (($mb.items | ForEach-Object { "$($_.role):$($_.contentText.Substring(0,[Math]::Min(12,$_.contentText.Length)))" }) -join ' || ')
$log += "CHAT1.4 A 是否混入 B 的内容? $($ma.items.contentText -match 'B 会话第一问')"
$log += "CHAT1.5 B 是否混入 A 的内容? $($mb.items.contentText -match 'A 会话第')"

# ---------- AC-CHAT-003：引用定位当时版本 ----------
$log += "`n########## AC-CHAT-003 点击引用定位当时版本；失权后不展示原文 ##########"
$kw = '引用定位' + (Get-Random -Minimum 1000 -Maximum 9999)
$d = J (Call 'POST' '/api/v1/kb/documents' $ta @{ kbId='kbb_alice_default'; title='引用定位文档'; contentMarkdown="# 引用定位`n`n$kw 是用于引用定位验证的独有词。" })
$srch = J (Call 'POST' '/api/v1/kb/search' $ta @{ kbIds=@('kbb_alice_default'); query=$kw; limit=5 })
$log += "CHAT3.1 检索命中=$($srch.items.Count)"
$cit = $srch.items[0]
$cs3 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT003 引用'; mode='QA'; boundKbIds=@('kbb_alice_default') })
$c3 = J (Call 'POST' "/api/v1/chat/sessions/$($cs3.sessionId)/messages" $ta @{ content="请解释 $kw"; kbIds=@('kbb_alice_default') })
Start-Sleep -Seconds 4
$m3 = J (Call 'GET' "/api/v1/chat/messages/$($c3.messageId)" $ta)
$log += "CHAT3.2 消息 citations 数=$($m3.citations.Count) -> $(($m3.citations | ConvertTo-Json -Depth 4 -Compress))"
if ($cit) {
  $res = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($cit.docId)&revisionId=$($cit.revisionId)&charStart=$($cit.charStart)&charEnd=$($cit.charEnd)" $ta
  $log += "CHAT3.3 citations/resolve -> $(S $res)"
  $log += "CHAT3.4 resolve excerpt 与 search excerpt 一致? $((J $res).excerpt -eq $cit.excerpt)"
}
# 更新文档产生新版本后，旧 revision 引用是否仍可解析（定位当时版本）
$cur = J (Call 'GET' "/api/v1/kb/documents/$($d.docId)" $ta)
$upd = J (Call 'PUT' "/api/v1/kb/documents/$($d.docId)" $ta @{ expectedVersion=$cur.version; title='引用定位文档'; contentMarkdown='# 已改写，原词消失了' })
$log += "CHAT3.5 文档改写为新版本 version=$($upd.version) newRev=$($upd.currentRevisionId)"
if ($cit) {
  $res2 = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($cit.docId)&revisionId=$($cit.revisionId)&charStart=$($cit.charStart)&charEnd=$($cit.charEnd)" $ta
  $log += "CHAT3.6 改写后按旧 revision 解析引用 -> $(S $res2)"
  # 失权：bob 用同一组引用参数
  $res3 = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($cit.docId)&revisionId=$($cit.revisionId)&charStart=$($cit.charStart)&charEnd=$($cit.charEnd)" $tb
  $log += "CHAT3.7 bob 解析 alice 的引用（失权/越权，应 404 不含原文） -> $(S $res3)"
}

# ---------- Range 用 curl 测 ----------
$log += "`n########## AC-MUSIC-007 音频 Range 分段 ##########"
$fl = (J (Call 'GET' '/api/v1/files?limit=30' $ta)).items
$audio = $fl | Where-Object { $_.detectedMimeType -like 'audio/*' } | Select-Object -First 1
if (-not $audio) { $audio = $fl[0] }
$log += "RNG.0 目标 $($audio.fileId) mime=$($audio.detectedMimeType) size=$($audio.sizeBytes)"
$r1 = & curl.exe -s -o NUL -D - -H "Authorization: Bearer $ta" -H "Range: bytes=0-99" "$base/api/v1/files/$($audio.fileId)/content"
$log += "RNG.1 alice Range bytes=0-99 ->`n" + (($r1 | Select-Object -First 12) -join "`n")
$r2 = & curl.exe -s -o NUL -D - -H "Authorization: Bearer $tb" -H "Range: bytes=0-99" "$base/api/v1/files/$($audio.fileId)/content"
$log += "RNG.2 bob Range 越权 ->`n" + (($r2 | Select-Object -First 8) -join "`n")
$r3 = & curl.exe -s -o NUL -D - -H "Authorization: Bearer $ta" -H "Range: bytes=99999999-100000000" "$base/api/v1/files/$($audio.fileId)/content"
$log += "RNG.3 越界 Range ->`n" + (($r3 | Select-Object -First 8) -join "`n")

# ---------- AC-CORE-001 / AC-CORE-002：启用禁用 + 最近使用 ----------
$log += "`n########## AC-CORE-001 / 002 应用启停与最近使用 ##########"
$off = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$false }
$log += "CORE1.1 PATCH apps/kb enabled=false -> $(S $off)"
$apps = J (Call 'GET' '/api/v1/workspace/apps' $ta)
$kbApp = $apps.items | Where-Object { $_.appKey -eq 'kb' }
$log += "CORE1.2 /workspace/apps 中 kb.enabled=$($kbApp.enabled)"
$me = J (Call 'GET' '/api/v1/auth/me' $ta)
$log += "CORE1.3 /auth/me enabledApps 含 kb? $($me.enabledApps -contains 'kb')"
$t2 = Login 'demo_alice'
$me2 = J (Call 'GET' '/api/v1/auth/me' $t2)
$log += "CORE1.4 重新登录后 enabledApps 含 kb? $($me2.enabledApps -contains 'kb')"
$apps2 = J (Call 'GET' '/api/v1/workspace/apps' $t2)
$log += "CORE1.5 重新登录后 apps 中 kb.enabled=$(($apps2.items | Where-Object { $_.appKey -eq 'kb' }).enabled)"
$on = Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{ enabled=$true }
$log += "CORE1.6 恢复 kb 启用 -> $(S $on)"

# recent: 打开 笔记 -> 音乐 -> 笔记
function Rec([string]$appKey) { Call 'POST' '/api/v1/workspace/recent' $ta @{ appKey=$appKey } }
$log += "CORE2.1 open kb  -> $(S (Rec 'kb'))"
$log += "CORE2.2 open music -> $(S (Rec 'music'))"
$log += "CORE2.3 open kb  -> $(S (Rec 'kb'))"
$rec = J (Call 'GET' '/api/v1/workspace/recent' $ta)
$log += "CORE2.4 recent 顺序: " + (($rec.items | ForEach-Object { "$($_.appKey)@$($_.lastOpenedAt)" }) -join ' | ')
$log += "CORE2.5 是否去重（kb 只出现一次）: $((($rec.items | Where-Object { $_.appKey -eq 'kb' }).Count) -eq 1)  首位是 kb: $($rec.items[0].appKey -eq 'kb')"

# ---------- AC-SYS-004：按任务号重建审批与执行顺序；他人日志 ----------
$log += "`n########## AC-SYS-004 任务号回溯审计 + 越权日志 ##########"
$runs = (J (Call 'GET' '/api/v1/tasks/runs?limit=20' $ta)).items
$done = $runs | Where-Object { $_.status -eq 'SUCCEEDED' } | Select-Object -First 1
if (-not $done) { $done = $runs[0] }
$log += "SYS4.1 取任务 $($done.taskRunId) status=$($done.status)"
$aud = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $ta)
$log += "SYS4.2 按 taskRunId 过滤审计 total=$($aud.total)"
$log += "SYS4.3 事件: " + (($aud.items | ForEach-Object { "$($_.action):$($_.decision)" }) -join ', ')
$audb = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $tb)
$log += "SYS4.4 bob 用同一 taskRunId 查审计 total=$($audb.total)（应 0）"
$log += "SYS4.5 审计 sanitizedMeta 是否含密码/token: " + ($aud.items.sanitizedMeta -match 'Password123|sk-|Bearer xz_')

# ---------- AC-PROV-002：探测错误可分辨 + 未知能力不标记已验证 ----------
$log += "`n########## AC-PROV-002 探测错误可分辨 / 未知能力不标已验证 ##########"
$pv = (J (Call 'GET' '/api/v1/providers?limit=10' $ta)).items
$mock = $pv | Where-Object { $_.isMock -eq $true } | Select-Object -First 1
$pr = Call 'POST' "/api/v1/providers/$($mock.providerId)/probe" $ta @{}
$log += "PROV2.1 probe mock -> $(S $pr)"
if ($mock) {
  $prv = J $pr
  $log += "PROV2.2 capabilities -> $(($prv.capabilities | ConvertTo-Json -Compress))"
}
$uniq = (J (Call 'GET' '/api/v1/providers?limit=10' $ta)).items
$log += "PROV2.3 供应商状态: " + (($uniq | ForEach-Object { "$($_.name):$($_.status)" }) -join ' | ')

# ---------- AC-EXT-002：类型不符应字段错误 ----------
$log += "`n########## AC-EXT-002 工具入参类型校验 ##########"
$runsB = (J (Call 'GET' '/api/v1/tasks/runs?limit=50' $ta)).total
$log += "EXT2.0 当前 runs 总数=$runsB"
# 直接观察 BuiltinToolExecutor 的 schema 校验：通过 Agent 任务触发 kb.create_note（模型给合法入参），
# 类型错误无法从外部注入，故做静态核对 + 记录
$log += "EXT2.1 外部无法直接向工具注入参数（工具只由 Agent 内部调用），类型校验以代码核对为准: agent/tool/BuiltinToolExecutor.java"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe4.out.txt" -Encoding utf8
"WROTE probe4.out.txt"