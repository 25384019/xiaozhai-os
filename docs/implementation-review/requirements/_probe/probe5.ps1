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
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 550) { $b = $b.Substring(0,550) + '...' }; return "[$($r.status)] $b" }
function UploadMd([string]$token, [string]$name, [string]$content) {
  $boundary = '----xz' + [guid]::NewGuid().ToString('N')
  $mp = "--$boundary`r`nContent-Disposition: form-data; name=`"file`"; filename=`"$name`"`r`nContent-Type: text/markdown`r`n`r`n$content`r`n--$boundary--`r`n"
  $params = @{ Uri = "$base/api/v1/files/upload"; Method = 'Post'; Headers = @{ Authorization = "Bearer $token" }; ContentType = "multipart/form-data; boundary=$boundary"; Body = [Text.Encoding]::UTF8.GetBytes($mp); UseBasicParsing = $true; TimeoutSec = 60 }
  try { $r = Invoke-WebRequest @params; return ($r.Content | ConvertFrom-Json) } catch { return $null }
}

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'

# ---------- AC-KB-003 导出 -> 重新导入（走真实 fileId import） ----------
$log += "########## AC-KB-003 导出后重新导入保留标题与段落 ##########"
$d = J (Call 'POST' '/api/v1/kb/documents' $ta @{ kbId='kbb_alice_default'; title='KB003 导出导入'; contentMarkdown="# 一级标题`n`n第一段：导出导入验证。`n`n## 二级标题`n`n第二段：段落应保留。" })
$log += "KB3.1 建文档 docId=$($d.docId) version=$($d.version)"
$exp = J (Call 'GET' "/api/v1/kb/documents/$($d.docId)/export" $ta)
$log += "KB3.2 export title=$($exp.title) rev=$($exp.revisionId) mdLen=$($exp.markdown.Length)"
$f = UploadMd $ta 'reimport-003.md' $exp.markdown
$log += "KB3.3 上传导出内容为文件 fileId=$($f.fileId)"
if ($f.fileId) {
  $pv = Call 'POST' '/api/v1/kb/documents/import' $ta @{ kbId='kbb_alice_default'; fileId=$f.fileId; mode='PREVIEW' }
  $log += "KB3.4 import PREVIEW -> $(S $pv)"
  $cm = Call 'POST' '/api/v1/kb/documents/import' $ta @{ kbId='kbb_alice_default'; fileId=$f.fileId; mode='COMMIT'; title='KB003 导出导入' }
  $log += "KB3.5 import COMMIT -> $(S $cm)"
  $newDoc = J $cm
  if ($newDoc.docId) {
    $log += "KB3.6 导入文档 docId=$($newDoc.docId) 标题=$($newDoc.title) sourceFileId=$($newDoc.sourceFileId)"
    $log += "KB3.7 正文是否保留两段: $((($newDoc.contentMarkdown -match '第一段') -and ($newDoc.contentMarkdown -match '第二段')))"
    $log += "KB3.8 正文首行=$((($newDoc.contentMarkdown -split "`n")[0]))"
  }
  $pv2 = Call 'POST' '/api/v1/kb/documents/import' $ta @{ kbId='kbb_alice_default'; fileId=$f.fileId; mode='PREVIEW' }
  $log += "KB3.9 重复 PREVIEW 同文件 -> $(S $pv2)"
}

# ---------- AC-KB-001 移动目录后旧引用仍定位 ----------
$log += "`n########## AC-KB-001 移动目录后旧引用定位 + 层级无环 ##########"
$kw = '移动引用' + (Get-Random -Minimum 1000 -Maximum 9999)
$d1 = J (Call 'POST' '/api/v1/kb/documents' $ta @{ kbId='kbb_alice_default'; title='KB001 移动验证'; contentMarkdown="# 移动验证`n`n$kw 是移动后引用定位词。" })
$sr = J (Call 'POST' '/api/v1/kb/search' $ta @{ kbIds=@('kbb_alice_default'); query=$kw; limit=5 })
$snip = $sr.items[0]
$log += "KB1.1 移动前检索 hits=$($sr.items.Count) docId=$($snip.docId) rev=$($snip.revisionId)"
$folder = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='KB001 目标目录' })
$cur = J (Call 'GET' "/api/v1/kb/documents/$($d1.docId)" $ta)
$mv = Call 'PATCH' "/api/v1/kb/documents/$($d1.docId)/location" $ta @{ folderId=$folder.folderId; expectedVersion=$cur.version }
$log += "KB1.2 移动到目录 -> $(S $mv)"
if ($snip) {
  $rs = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($snip.docId)&revisionId=$($snip.revisionId)&charStart=$($snip.charStart)&charEnd=$($snip.charEnd)" $ta
  $log += "KB1.3 移动后旧引用解析 -> $(S $rs)"
}
$sr2 = J (Call 'POST' '/api/v1/kb/search' $ta @{ kbIds=@('kbb_alice_default'); query=$kw; limit=5 })
$log += "KB1.4 移动后再检索 hits=$($sr2.items.Count) folderId=$($sr2.items[0].folderId)"
$f1 = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='环A' })
$f2 = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='环B'; parentId=$f1.folderId })
$f3 = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='环C'; parentId=$f2.folderId })
$cyc = Call 'PATCH' "/api/v1/kb/bases/kbb_alice_default/folders/$($f1.folderId)" $ta @{ parentId=$f3.folderId }
$log += "KB1.5 三层目录成环提交（应 409 CONFLICT） -> $(S $cyc)"

# ---------- AC-MEM-004 / 003 冲突与替换、跨用户 ----------
$log += "`n########## AC-MEM-004 住杭州->搬到南京 当前值/历史；AC-MEM-003 跨用户 ##########"
$topic = 'res.city.' + (Get-Random -Minimum 1000 -Maximum 9999)
$old = J (Call 'POST' '/api/v1/memories' $ta @{ category='FACT'; topicKey=$topic; contentText='我住在杭州'; scope='GLOBAL'; confirmed=$true; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL' })
$log += "MEM4.1 CONFIRMED 住杭州 memoryId=$($old.memoryId) v=$($old.version) validFrom=$($old.validFrom)"
$new = Call 'POST' '/api/v1/memories' $ta @{ category='FACT'; topicKey=$topic; contentText='我搬到南京了'; scope='GLOBAL'; confirmed=$true; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL' }
$newj = J $new
$log += "MEM4.2 CONFIRMED 搬到南京（同 topicKey） -> $(S $new)"
$all = (J (Call 'GET' '/api/v1/memories?limit=100' $ta)).items | Where-Object { $_.topicKey -eq $topic }
$log += "MEM4.3 同 topicKey: " + (($all | ForEach-Object { "$($_.memoryId):$($_.status):$($_.contentText):v$($_.version)" }) -join ' | ')
# 裁决冲突：把新的 CONFIRM
$cf = Call 'PATCH' "/api/v1/memories/$($newj.memoryId)" $ta @{ action='CONFIRM'; expectedVersion=$newj.version }
$log += "MEM4.4 对新条目执行 CONFIRM -> $(S $cf)"
$cs = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='MEM004 当前住址'; mode='QA'; boundKbIds=@() })
$cm = J (Call 'POST' "/api/v1/chat/sessions/$($cs.sessionId)/messages" $ta @{ content='我现在住哪里？' })
Start-Sleep -Seconds 3
$full = J (Call 'GET' "/api/v1/chat/messages/$($cm.messageId)" $ta)
$log += "MEM4.5 提问 memoryRefs=$(($full.memoryRefs) -join ',')"
$log += "MEM4.6 refs 含新值(南京)=$($full.memoryRefs -contains $newj.memoryId) 含旧值(杭州)=$($full.memoryRefs -contains $old.memoryId)"
$all2 = (J (Call 'GET' '/api/v1/memories?limit=100' $ta)).items | Where-Object { $_.topicKey -eq $topic }
$log += "MEM4.7 裁决后条目: " + (($all2 | ForEach-Object { "$($_.status):$($_.contentText):v$($_.version):to=$($_.validTo)" }) -join ' | ')
# 跨用户：bob 提问不应含 alice 的记忆
$csb = J (Call 'POST' '/api/v1/chat/sessions' $tb @{ title='BOB 记忆隔离'; mode='QA'; boundKbIds=@() })
$cmb = J (Call 'POST' "/api/v1/chat/sessions/$($csb.sessionId)/messages" $tb @{ content='我住哪里？' })
Start-Sleep -Seconds 3
$fullb = J (Call 'GET' "/api/v1/chat/messages/$($cmb.messageId)" $tb)
$log += "MEM3.1 bob memoryRefs=$(($fullb.memoryRefs) -join ',') 含 alice 记忆=$($fullb.memoryRefs -contains $newj.memoryId)"

# ---------- AC-CHAT-004 QA 不写数据 / AGENT 有任务记录 ----------
$log += "`n########## AC-CHAT-004 普通问答不写数据；执行模式有任务记录 ##########"
$runsBefore = (J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$docsBefore = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$qs = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT004 QA'; mode='QA'; boundKbIds=@('kbb_alice_default') })
$qm = J (Call 'POST' "/api/v1/chat/sessions/$($qs.sessionId)/messages" $ta @{ content='帮我写一篇笔记，总结今天的评审结论'; kbIds=@('kbb_alice_default') })
Start-Sleep -Seconds 4
$qmFull = J (Call 'GET' "/api/v1/chat/messages/$($qm.messageId)" $ta)
$runsAfter = (J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$docsAfter = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "CHAT4.1 QA 模式发写笔记指令 -> messageId=$($qm.messageId) taskRunId=$($qm.taskRunId)  响应体 taskRunId=$((J $qm).taskRunId)"
$log += "CHAT4.2 QA 前后 task_run 数: $runsBefore -> $runsAfter (差 $($runsAfter-$runsBefore))"
$log += "CHAT4.3 QA 前后 kb 文档数: $docsBefore -> $docsAfter (差 $($docsAfter-$docsBefore))"
# AGENT 模式
$as = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='CHAT004 AGENT'; mode='AGENT'; boundKbIds=@() })
$am = J (Call 'POST' "/api/v1/chat/sessions/$($as.sessionId)/messages" $ta @{ content='帮我写一篇笔记，总结今天的评审结论' })
Start-Sleep -Seconds 5
$amFull = J (Call 'GET' "/api/v1/chat/messages/$($am.messageId)" $ta)
$runsAfter2 = (J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$log += "CHAT4.4 AGENT 模式发同一指令 -> taskRunId=$($am.taskRunId)（响应体）"
$log += "CHAT4.5 AGENT 前后 task_run 数: $runsAfter -> $runsAfter2 (差 $($runsAfter2-$runsAfter))"
$log += "CHAT4.6 AGENT 消息状态=$($amFull.status) 正文前40=$($amFull.contentText.Substring(0,[Math]::Min(40,$amFull.contentText.Length)))"

# ---------- AC-AGENT-001 未指定资料时不读文件 ----------
$log += "`n########## AC-AGENT-001 未指定资料 -> 执行记录无文件读取 ##########"
$g = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$gr = ($g | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }).grantId
$r1 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='整理资料'; grantIds=@($gr) })
Start-Sleep -Seconds 5
$rd1 = J (Call 'GET' "/api/v1/tasks/runs/$($r1.taskRunId)" $ta)
$log += "AG1.1 '整理资料' 任务 -> taskRunId=$($r1.taskRunId) status=$($rd1.status)/$($rd1.subStatus)"
$log += "AG1.2 steps=" + (($rd1.steps | ForEach-Object { "$($_.stepNo):$($_.toolKey):$($_.status)" }) -join ', ')
$log += "AG1.3 是否出现 file.* 工具: $((($rd1.steps | ForEach-Object { $_.toolKey }) -match '^file\.').Count -gt 0)"
$ev1 = J (Call 'GET' "/api/v1/tasks/runs/$($r1.taskRunId)/events?afterSeq=0" $ta)
$log += "AG1.4 事件类型: " + (($ev1.items | ForEach-Object { $_.type }) -join ',')

# ---------- AC-AGENT-006 写入后暂停再继续，只产生一个业务记录 ----------
$log += "`n########## AC-AGENT-006 暂停/继续只产生一个业务记录；取消后无新步骤 ##########"
$docsB = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$r2 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：暂停继续验证'; grantIds=@($gr) })
Start-Sleep -Seconds 3
$rd2 = J (Call 'GET' "/api/v1/tasks/runs/$($r2.taskRunId)" $ta)
$log += "AG6.1 任务 $($r2.taskRunId) 状态=$($rd2.status)/$($rd2.subStatus) steps=$(($rd2.steps | ForEach-Object { $_.status }) -join ',')"
$pa = Call 'POST' "/api/v1/tasks/runs/$($r2.taskRunId)/pause" $ta @{}
$log += "AG6.2 PAUSE -> $(S $pa)"
$rd3 = J (Call 'GET' "/api/v1/tasks/runs/$($r2.taskRunId)" $ta)
$log += "AG6.3 暂停后状态=$($rd3.status)/$($rd3.subStatus)"
$re = Call 'POST' "/api/v1/tasks/runs/$($r2.taskRunId)/resume" $ta @{}
$log += "AG6.4 RESUME -> $(S $re)"
Start-Sleep -Seconds 5
$rd4 = J (Call 'GET' "/api/v1/tasks/runs/$($r2.taskRunId)" $ta)
$log += "AG6.5 继续后状态=$($rd4.status)/$($rd4.subStatus) steps=$(($rd4.steps | ForEach-Object { "$($_.status):$($_.toolKey)" }) -join ',')"
$docsC = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $ta)).total
$log += "AG6.6 暂停继续前后文档数: $docsB -> $docsC (差 $($docsC-$docsB)) artifacts=$(($rd4.artifacts).Count)"
# 取消后无新步骤
$r3 = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记：取消验证'; grantIds=@($gr) })
Start-Sleep -Seconds 2
$ca = Call 'POST' "/api/v1/tasks/runs/$($r3.taskRunId)/cancel" $ta @{}
$log += "AG6.7 CANCEL -> $(S $ca)"
Start-Sleep -Seconds 4
$rd5 = J (Call 'GET' "/api/v1/tasks/runs/$($r3.taskRunId)" $ta)
$log += "AG6.8 取消后状态=$($rd5.status) steps=$(($rd5.steps | ForEach-Object { $_.status }) -join ',') 等待5s后仍为取消态=$($rd5.status -eq 'CANCELLED')"

# ---------- AC-PROV-001 真实供应商脱敏（找一个可解析公网域名） ----------
$log += "`n########## AC-PROV-001 真实供应商脱敏/删除后不可用 ##########"
foreach ($host1 in @('api.openai.com','api.deepseek.com','www.baidu.com')) {
  $p = Call 'POST' '/api/v1/providers' $ta @{ name="P1-$host1"; baseUrl="https://$host1"; apiKey='sk-LEAK-PROBE-123456'; defaultModel='gpt-4o-mini'; isMock=$false }
  $log += "PROV1.$host1 -> $(S $p)"
  $pj = J $p
  if ($pj.providerId) {
    $lst = Call 'GET' '/api/v1/providers' $ta
    $log += "PROV1.$host1.list 明文泄露? $($lst.body -match 'sk-LEAK-PROBE-123456')  片段含 maskedKey=" + ($lst.body -match '"maskedKey"')
    $log += "PROV1.$host1.masked=" + (($lst.body | ConvertFrom-Json).items | Where-Object { $_.providerId -eq $pj.providerId } | Select-Object -ExpandProperty maskedKey)
    $del = Call 'DELETE' "/api/v1/providers/$($pj.providerId)" $ta
    $log += "PROV1.$host1.delete -> $(S $del)"
    $after = (J (Call 'GET' '/api/v1/providers' $ta)).items | Where-Object { $_.providerId -eq $pj.providerId }
    $log += "PROV1.$host1.after status=$($after.status)"
    # 删除后用该 provider 发消息
    $cs2 = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title='PROV1 删除后'; mode='QA'; boundKbIds=@() })
    $pm = Call 'PATCH' "/api/v1/chat/sessions/$($cs2.sessionId)" $ta @{ activeProviderId=$pj.providerId; activeModel='gpt-4o-mini' }
    $log += "PROV1.$host1.patchSession -> $(S $pm)"
    $msg = Call 'POST' "/api/v1/chat/sessions/$($cs2.sessionId)/messages" $ta @{ content='用已删除的凭据提问' }
    $log += "PROV1.$host1.chatAfterDelete -> $(S $msg)"
    break
  }
}

# ---------- AC-MUSIC-002 无标签音频入库 + 重命名 + 他人不可读 ----------
$log += "`n########## AC-MUSIC-002 无标签音频入库/重命名/他人不可读 ##########"
$fl = (J (Call 'GET' '/api/v1/files?limit=40' $ta)).items
$audio = $fl | Where-Object { $_.detectedMimeType -like 'audio/*' } | Select-Object -First 1
$log += "MUS2.1 可用音频 fileId=$($audio.fileId) name=$($audio.displayName)"
if ($audio) {
  $tr = Call 'POST' '/api/v1/music/tracks' $ta @{ fileId=$audio.fileId; title='无标签音频-别名'; artist='未知' }
  $log += "MUS2.2 建曲目 -> $(S $tr)"
  $trj = J $tr
  if ($trj.trackId) {
    $rn = Call 'PATCH' "/api/v1/music/tracks/$($trj.trackId)" $ta @{ title='重命名后的曲名' }
    $log += "MUS2.3 重命名 -> $(S $rn)"
    $streamA = & curl.exe -s -o NUL -w '%{http_code}' -H "Authorization: Bearer $ta" "$base/api/v1/music/tracks/$($trj.trackId)/stream"
    $streamB = & curl.exe -s -o NUL -w '%{http_code}' -H "Authorization: Bearer $tb" "$base/api/v1/music/tracks/$($trj.trackId)/stream"
    $log += "MUS2.4 alice stream=$streamA  bob stream=$streamB（bob 应 404）"
    $q = Call 'GET' '/api/v1/music/queue?deviceId=web-default' $ta
    $log += "MUS2.5 queue -> $(S $q)"
  }
}

# ---------- AC-TASK-002 服务端完成 + 产物 + 审计 ----------
$log += "`n########## AC-TASK-002 关页后服务端完成，登录可查产物与脱敏日志 ##########"
$done = (J (Call 'GET' '/api/v1/tasks/runs?limit=50' $ta)).items | Where-Object { $_.status -eq 'SUCCEEDED' } | Select-Object -First 1
if ($done) {
  $log += "TASK2.1 已完成任务 $($done.taskRunId) artifacts=" + (($done.artifacts | ConvertTo-Json -Depth 4 -Compress))
  $log += "TASK2.2 notificationPending=$($done.notificationPending) createdAt=$($done.createdAt)"
  $ev = J (Call 'GET' "/api/v1/tasks/runs/$($done.taskRunId)/events?afterSeq=0" $ta)
  $log += "TASK2.3 事件序列=" + (($ev.items | ForEach-Object { $_.type }) -join ',')
  $aud = J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $ta)
  $log += "TASK2.4 审计条数=$($aud.items.Count) 决策=" + (($aud.items | ForEach-Object { $_.decision }) -join ',')
}
# TASK-007 通知投递失败 -> 历史仍成功
$log += "TASK7.1 通知通道未实现（无投递接口），notificationPending=$($done.notificationPending)"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe5.out.txt" -Encoding utf8
"WROTE probe5.out.txt"