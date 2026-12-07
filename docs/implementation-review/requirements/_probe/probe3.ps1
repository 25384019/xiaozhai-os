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
    return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content; bytes = $resp.RawContentStream.ToArray(); hdrs = $resp.Headers }
  } catch {
    if ($_.Exception.Response) {
      $code = [int]$_.Exception.Response.StatusCode
      try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
      $hs = $null
      try { $hs = $_.Exception.Response.Headers } catch {}
      return [pscustomobject]@{ status = $code; body = $txt; bytes = [byte[]]@(); hdrs = $hs }
    }
    return [pscustomobject]@{ status = -1; body = $_.Exception.Message; bytes = [byte[]]@(); hdrs = $null }
  }
}
function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { if (-not $r -or -not $r.body) { return $null }; try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b -and $b.Length -gt 600) { $b = $b.Substring(0,600) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
"TOKENS alice=$($ta.Length) bob=$($tb.Length)"

# ---------- 记忆：确认 / memoryRefs / 冲突 / 撤销 ----------
$log += "`n########## AC-MEM-001 / 003 / 004 / 005 ##########"
$topic = 'resp.city.' + (Get-Random -Minimum 1000 -Maximum 9999)
$mk1 = Call 'POST' '/api/v1/memories' $ta @{ category='FACT'; topicKey=$topic; contentText='我住在杭州'; scope='GLOBAL'; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL' }
$m1 = J $mk1
$log += "MEM.1 create 住杭州 -> $(S $mk1)"
$cf = Call 'PATCH' "/api/v1/memories/$($m1.memoryId)" $ta @{ status='CONFIRMED'; expectedVersion=$m1.version }
$log += "MEM.2 确认 CONFIRMED -> $(S $cf)"

function AskMemory([string]$token, [string]$title, [string]$q) {
  $s = J (Call 'POST' '/api/v1/chat/sessions' $token @{ title=$title; mode='QA'; boundKbIds=@() })
  $m = J (Call 'POST' "/api/v1/chat/sessions/$($s.sessionId)/messages" $token @{ content=$q })
  Start-Sleep -Seconds 3
  $full = J (Call 'GET' "/api/v1/chat/messages/$($m.messageId)" $token)
  return [pscustomobject]@{ sessionId=$s.sessionId; messageId=$m.messageId; refs=$full.memoryRefs; status=$full.status; citations=$full.citations; text=$full.contentText }
}
$ask1 = AskMemory $ta 'MEM 引用验证' '我住哪里？请用记忆回答'
$log += "MEM.3 提问后 memoryRefs = $(($ask1.refs) -join ',')"
$log += "MEM.3b 该记忆是否在 refs 中: $($ask1.refs -contains $m1.memoryId) (memoryId=$($m1.memoryId))"

# 冲突：同一 topicKey 再建不同值（API 支持 explicit conflict? 直接 POST）
$mk2 = Call 'POST' '/api/v1/memories' $ta @{ category='FACT'; topicKey=$topic; contentText='我搬到南京了'; scope='GLOBAL'; statementType='USER_EXPLICIT'; allowExternalSend=$true; sourceType='MANUAL' }
$m2 = J $mk2
$log += "MEM.4 同 topicKey 再建 '搬到南京' -> $(S $mk2)"
$lst = J (Call 'GET' '/api/v1/memories?limit=80' $ta)
$same = $lst.items | Where-Object { $_.topicKey -eq $topic }
$log += "MEM.5 同 topicKey 全部条目: " + (($same | ForEach-Object { "$($_.memoryId):$($_.status):$($_.contentText):v$($_.version)" }) -join ' | ')

# 撤销（带正确 expectedVersion）
$cur = (J (Call 'GET' '/api/v1/memories?limit=80' $ta)).items | Where-Object { $_.memoryId -eq $m2.memoryId }
$log += "MEM.6 撤销前 m2 version=$($cur.version) status=$($cur.status)"
$rev = Call 'DELETE' "/api/v1/memories/$($m2.memoryId)?expectedVersion=$($cur.version)" $ta
$log += "MEM.7 DELETE ?expectedVersion=$($cur.version) -> $(S $rev)"
$after = (J (Call 'GET' '/api/v1/memories?limit=80' $ta)).items | Where-Object { $_.memoryId -eq $m2.memoryId }
$log += "MEM.8 撤销后 status=$($after.status) version=$($after.version)"
$ask2 = AskMemory $ta 'MEM 撤销后验证' '我住哪里？'
$log += "MEM.9 撤销后再提问 memoryRefs=$(($ask2.refs) -join ',') 仍含已撤销=$($ask2.refs -contains $m2.memoryId)"
$log += "MEM.10 是否仍含 住杭州 那条=$($ask2.refs -contains $m1.memoryId)"

# 外发撤回后是否仍本地可读
$off = Call 'PATCH' "/api/v1/memories/$($m1.memoryId)" $ta @{ allowExternalSend=$false; expectedVersion=$m1.version }
$m1v = (J $off).version
$log += "MEM.11 撤回外发 -> $(S $off)"
$on = Call 'PATCH' "/api/v1/memories/$($m1.memoryId)" $ta @{ allowExternalSend=$true; expectedVersion=$m1v }
$log += "MEM.12 恢复外发 -> $(S $on)"
$del = Call 'DELETE' "/api/v1/memories/$($m1.memoryId)?expectedVersion=$((J $on).version)" $ta
$log += "MEM.13 DELETE 住杭州 -> $(S $del)"
$ask3 = AskMemory $ta 'MEM 最终验证' '我住哪里？'
$log += "MEM.14 全部撤销后提问 memoryRefs=$(($ask3.refs) -join ',') 含住杭州=$($ask3.refs -contains $m1.memoryId)"

# ---------- 供应商：脱敏 / 删除 ----------
$log += "`n########## AC-PROV-001 脱敏与删除 ##########"
$bad = Call 'POST' '/api/v1/providers' $ta @{ name='SSRF探测'; baseUrl='http://127.0.0.1:8080'; apiKey='sk-LEAK-TEST-999'; defaultModel='x'; isMock=$false }
$log += "PROV.1 baseUrl=http://127.0.0.1:8080 -> $(S $bad)"
$bad2 = Call 'POST' '/api/v1/providers' $ta @{ name='元数据探测'; baseUrl='http://169.254.169.254'; apiKey='sk-LEAK-TEST-998'; defaultModel='x'; isMock=$false }
$log += "PROV.2 baseUrl=http://169.254.169.254 -> $(S $bad2)"
$ok = Call 'POST' '/api/v1/providers' $ta @{ name='P1脱敏供应商'; baseUrl='https://api.example.com'; apiKey='sk-LEAK-TEST-777'; defaultModel='gpt-x'; isMock=$false }
$okj = J $ok
$log += "PROV.3 建 https 供应商(明文 sk-LEAK-TEST-777) -> $(S $ok)"
$pid2 = $okj.providerId
$listLoud = Call 'GET' '/api/v1/providers' $ta
$log += "PROV.4 列表含明文密钥? $($listLoud.body -match 'sk-LEAK-TEST-777')  maskedKey出现? $($listLoud.body -match '\*\*\*')"
$log += "PROV.4b 列表片段 -> $(S $listLoud)"
if ($pid2) {
  $det = Call 'GET' "/api/v1/providers?providerId=$pid2" $ta
  $log += "PROV.5 单查 -> $(S $det)"
  $delp = Call 'DELETE' "/api/v1/providers/$pid2" $ta
  $log += "PROV.6 DELETE 连接 -> $(S $delp)"
  $after = Call 'GET' '/api/v1/providers' $ta
  $log += "PROV.7 删除后列表仍含该 id? $($after.body -match $pid2)"
  $probe = Call 'POST' "/api/v1/providers/$pid2/probe" $ta @{}
  $log += "PROV.8 删除后 probe -> $(S $probe)"
  $pr3 = Call 'POST' '/api/v1/providers' $ta @{ name='三方探针'; baseUrl='https://api.example.com'; apiKey='sk-LEAK-TEST-666'; defaultModel='gpt-x'; isMock=$false }
  $pr3j = J $pr3
  $log += "PROV.9 再建一条用于 probe -> $(S $pr3)"
  if ($pr3j.providerId) {
    $pb = Call 'POST' "/api/v1/providers/$($pr3j.providerId)/probe" $ta @{}
    $log += "PROV.10 probe 真实不存在的 https 上游(观察是否把密钥外发/超时) -> $(S $pb)"
    $log += "PROV.11 probe 响应是否回显明文密钥? $($pb.body -match 'sk-LEAK-TEST-666')"
  }
}

# ---------- KB：版本冲突 / 导出导入 / 目录环 ----------
$log += "`n########## AC-KB-001 / 002 / 003 ##########"
$doc = J (Call 'POST' '/api/v1/kb/documents' $ta @{ kbId='kbb_alice_default'; title='KB版本冲突验证'; contentMarkdown='# v1 版本内容' })
$log += "KB.1 建文档 -> docId=$($doc.docId) version=$($doc.version) rev=$($doc.currentRevisionId)"
$u1 = Call 'PUT' "/api/v1/kb/documents/$($doc.docId)" $ta @{ expectedVersion=$doc.version; title='KB版本冲突验证'; contentMarkdown='# v2 第一次保存' }
$log += "KB.2 PUT v2 -> $(S $u1)"
$stale = Call 'PUT' "/api/v1/kb/documents/$($doc.docId)" $ta @{ expectedVersion=$doc.version; title='KB版本冲突验证'; contentMarkdown='# v3 用旧的 expectedVersion 提交' }
$log += "KB.3 PUT 用旧 expectedVersion（应 409） -> $(S $stale)"
$log += "KB.3b 冲突响应 code=$((J $stale).code)"
$cur = J (Call 'GET' "/api/v1/kb/documents/$($doc.docId)" $ta)
$log += "KB.4 冲突后文档当前 version=$($cur.version) 正文首行=$(($cur.contentMarkdown -split "`n")[0])"
$exp = Call 'GET' "/api/v1/kb/documents/$($doc.docId)/export" $ta
$log += "KB.5 export -> $(S $exp)"
$imp = Call 'POST' '/api/v1/kb/documents/import' $ta @{ kbId='kbb_alice_default'; mode='PREVIEW'; sourceFileId=$null; filename='reimport.md'; contentMarkdown=((J $exp).contentMarkdown) }
$log += "KB.6 import PREVIEW -> $(S $imp)"
$fld = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='AC-KB-001 父目录' })
$fld2 = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{ name='AC-KB-001 子目录'; parentId=$fld.folderId })
$log += "KB.7 建父/子目录 -> parent=$($fld.folderId) child=$($fld2.folderId)"
$cyc = Call 'PATCH' "/api/v1/kb/bases/kbb_alice_default/folders/$($fld.folderId)" $ta @{ parentId=$fld2.folderId }
$log += "KB.8 把父目录挂到自己的子目录下（应 CONFLICT） -> $(S $cyc)"

# ---------- 文件：Range / 越界路径 ----------
$log += "`n########## AC-MUSIC-007 / AC-FILE-001 补充 ##########"
$fl = (J (Call 'GET' '/api/v1/files?limit=20' $ta)).items
$target = $fl | Where-Object { $_.mimeType -eq 'audio/wav' -or $_.detectedMimeType -eq 'audio/wav' } | Select-Object -First 1
if (-not $target) { $target = $fl[0] }
$log += "RNG.1 目标文件 $($target.fileId) $($target.detectedMimeType) size=$($target.sizeBytes)"
$rg = Call 'GET' "/api/v1/files/$($target.fileId)/content" $ta
# Range 需要额外 header，单独用 Invoke-WebRequest
try {
  $rr = Invoke-WebRequest -Uri "$base/api/v1/files/$($target.fileId)/content" -Headers @{ Authorization="Bearer $ta"; Range='bytes=0-99' } -UseBasicParsing -TimeoutSec 30
  $log += "RNG.2 Range bytes=0-99 -> status=$($rr.StatusCode) Content-Range=$($rr.Headers['Content-Range']) Accept-Ranges=$($rr.Headers['Accept-Ranges']) 长度=$($rr.RawContentStream.Length)"
} catch { $log += "RNG.2 Range ERR $($_.Exception.Message)" }
try {
  $rr2 = Invoke-WebRequest -Uri "$base/api/v1/files/$($target.fileId)/content" -Headers @{ Authorization="Bearer $tb"; Range='bytes=0-99' } -UseBasicParsing -TimeoutSec 30
  $log += "RNG.3 bob Range 下载 alice 文件 -> status=$($rr2.StatusCode)"
} catch { $log += "RNG.3 bob Range 下载 -> [$([int]$_.Exception.Response.StatusCode)] (预期 404)" }
try {
  $rr3 = Invoke-WebRequest -Uri "$base/api/v1/files/$($target.fileId)/content" -Headers @{ Authorization="Bearer $ta"; Range='bytes=999999999-1000000000' } -UseBasicParsing -TimeoutSec 30
  $log += "RNG.4 越界 Range -> status=$($rr3.StatusCode)"
} catch { $log += "RNG.4 越界 Range -> [$([int]$_.Exception.Response.StatusCode)] (预期 416)" }

# ---------- 定时器 ----------
$log += "`n########## AC-TOOL-002 计时器 ##########"
$t1 = Call 'POST' '/api/v1/tools/timers' $ta @{ mode='COUNTDOWN'; durationSec=2700; label='AC-TOOL-002' }
$tj = J $t1
$log += "TIM.1 建 45 分钟倒计时 -> $(S $t1)"
if ($tj.timerId) {
  $g1 = Call 'GET' "/api/v1/tools/timers/$($tj.timerId)" $ta
  $log += "TIM.2 GET 计时器 -> $(S $g1)"
  $p1 = Call 'PATCH' "/api/v1/tools/timers/$($tj.timerId)" $ta @{ action='PAUSE' }
  $log += "TIM.3 PAUSE -> $(S $p1)"
  $p2 = Call 'PATCH' "/api/v1/tools/timers/$($tj.timerId)" $ta @{ action='RESUME' }
  $log += "TIM.4 RESUME -> $(S $p2)"
  $p3 = Call 'PATCH' "/api/v1/tools/timers/$($tj.timerId)" $ta @{ action='CANCEL' }
  $log += "TIM.5 CANCEL -> $(S $p3)"
  $pb = Call 'GET' "/api/v1/tools/timers/$($tj.timerId)" $tb
  $log += "TIM.6 bob GET alice 计时器 -> $(S $pb)"
}

# ---------- 扩展工具 ----------
$log += "`n########## AC-EXT-001 / 002 ##########"
$tools = J (Call 'GET' '/api/v1/extensions/tools' $ta)
$kbTool = $tools.items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$log += "EXT.1 kb.create_note 当前 enabled=$($kbTool.enabled)"
$off1 = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$kbTool.toolVersion; enabled=$false }
$log += "EXT.2 停用 kb.create_note -> $(S $off1)"
$after = (J (Call 'GET' '/api/v1/extensions/tools' $ta)).items | Where-Object { $_.toolKey -eq 'kb.create_note' }
$log += "EXT.3 停用后列表 enabled=$($after.enabled)"
# 停用后创建 Agent 任务，观察是否被拦
$run = J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal='帮我写一篇笔记，记录停用工具后的行为'; grantIds=@((J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' } | Select-Object -ExpandProperty grantId) })
$log += "EXT.4 停用工具后建 Agent 任务 -> taskRunId=$($run.taskRunId)"
Start-Sleep -Seconds 6
$rd = J (Call 'GET' "/api/v1/tasks/runs/$($run.taskRunId)" $ta)
$log += "EXT.5 任务状态=$($rd.status)/$($rd.subStatus) errorCode=$($rd.errorCode) steps=$(($rd.steps | ForEach-Object { "$($_.status):$($_.toolKey)" }) -join ',')"
$ev = Call 'GET' "/api/v1/tasks/runs/$($run.taskRunId)/events?afterSeq=0" $ta
$log += "EXT.6 事件流片段 -> $(S $ev)"
$rb = J (Call 'GET' "/api/v1/tasks/runs?limit=5" $tb)
$log += "EXT.7 bob 是否能看 alice 该任务: $((($rb.items | ForEach-Object { $_.taskRunId }) -contains $run.taskRunId))"
$on1 = Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{ toolVersion=$after.toolVersion; enabled=$true }
$log += "EXT.8 恢复启用 -> $(S $on1)"

$log -join "`n" | Set-Content -LiteralPath "$dir\probe3.out.txt" -Encoding utf8
"WROTE probe3.out.txt"