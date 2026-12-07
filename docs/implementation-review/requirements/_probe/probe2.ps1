$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\requirements\_probe'
$log  = @()

function Call([string]$method, [string]$path, [string]$token, $bodyObj, [string]$rawBody, [string]$contentType) {
  $hdr = @{}
  if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 40; UseBasicParsing = $true }
  if ($bodyObj -ne $null) {
    $params['ContentType'] = 'application/json; charset=utf-8'
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes(($bodyObj | ConvertTo-Json -Depth 10))
  }
  if (-not [string]::IsNullOrEmpty($rawBody)) {
    $params['ContentType'] = $contentType
    $params['Body'] = [Text.Encoding]::UTF8.GetBytes($rawBody)
  }
  for ($i = 0; $i -lt 3; $i++) {
    try {
      $resp = Invoke-WebRequest @params
      return [pscustomobject]@{ status = [int]$resp.StatusCode; body = $resp.Content; bytes = $resp.RawContentStream.ToArray() }
    } catch {
      if ($_.Exception.Response) {
        $code = [int]$_.Exception.Response.StatusCode
        try { $sr = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream()); $txt = $sr.ReadToEnd() } catch { $txt = '' }
        return [pscustomobject]@{ status = $code; body = $txt; bytes = [byte[]]@() }
      }
      Start-Sleep -Milliseconds 900
    }
  }
  return [pscustomobject]@{ status = -1; body = 'CONNECTION_FAILED'; bytes = [byte[]]@() }
}

function Login([string]$u) { ((Call 'POST' '/api/v1/auth/login' $null @{ username = $u; password = 'Password123!' }).body | ConvertFrom-Json).accessToken }
function J($r) { try { return ($r.body | ConvertFrom-Json) } catch { return $null } }
function S($r) { $b = $r.body; if ($b.Length -gt 700) { $b = $b.Substring(0,700) + '...' }; return "[$($r.status)] $b" }

$ta = Login 'demo_alice'; $tb = Login 'demo_bob'
"TOKENS alice=$($ta.Length) bob=$($tb.Length)"

# ============================== AC-AUTH-001 ==============================
$log += "`n########## AC-AUTH-001 旧会话退出后再访问私有文档被拒；DB 无密码原文 ##########"
$t1 = Login 'demo_alice'
$r = Call 'GET' '/api/v1/files?limit=2' $t1
$log += "A1.1 退出前 GET /files -> $(S $r)"
$r = Call 'POST' '/api/v1/auth/logout' $t1 @{}
$log += "A1.2 POST /logout -> $(S $r)"
$r = Call 'GET' '/api/v1/files?limit=2' $t1
$log += "A1.3 退出后同 token GET /files -> $(S $r)"
$r = Call 'GET' '/api/v1/auth/me' $t1
$log += "A1.4 退出后同 token GET /auth/me -> $(S $r)"

# ============================== AC-AUTH-002 ==============================
$log += "`n########## AC-AUTH-002 两账户交换文档/下载/任务标识 -> 全拒 ##########"
$aliceFiles = (J (Call 'GET' '/api/v1/files?limit=10' $ta)).items
$bobFiles   = (J (Call 'GET' '/api/v1/files?limit=10' $tb)).items
$log += "A2.0 alice files=$($aliceFiles.Count) bob files=$($bobFiles.Count)"
$aliceDocs = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=10' $ta)).items
$bobDocs   = (J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_bob_default&limit=10' $tb)).items
$log += "A2.1 aliceDocs=$($aliceDocs.Count) bobDocs=$($bobDocs.Count)"
if ($aliceFiles.Count -gt 0) {
  $fid = $aliceFiles[0].fileId
  $r = Call 'GET' "/api/v1/files/$fid/content" $tb
  $log += "A2.2 bob 用 alice 的 fileId 下载 -> $(S $r)"
  $r = Call 'DELETE' "/api/v1/files/$fid" $tb
  $log += "A2.3 bob DELETE alice 文件 -> $(S $r)"
}
if ($aliceDocs.Count -gt 0) {
  $did = $aliceDocs[0].documentId; if (-not $did) { $did = $aliceDocs[0].docId }
  $log += "A2.4 alice docId=$did"
  $r = Call 'GET' "/api/v1/kb/documents/$did" $tb
  $log += "A2.5 bob GET alice 文档 -> $(S $r)"
  $r = Call 'DELETE' "/api/v1/kb/documents/$did" $tb
  $log += "A2.6 bob DELETE alice 文档 -> $(S $r)"
}
$aliceRuns = (J (Call 'GET' '/api/v1/tasks/runs?limit=10' $ta)).items
if ($aliceRuns.Count -gt 0) {
  $rid = $aliceRuns[0].taskRunId
  $r = Call 'GET' "/api/v1/tasks/runs/$rid" $tb
  $log += "A2.7 bob GET alice taskRunId=$rid -> $(S $r)"
  $r = Call 'POST' "/api/v1/tasks/runs/$rid/cancel" $tb @{}
  $log += "A2.8 bob POST cancel alice run -> $(S $r)"
}
$aliceMem = (J (Call 'GET' '/api/v1/memories?limit=10' $ta)).items
if ($aliceMem.Count -gt 0) {
  $mid = $aliceMem[0].memoryId
  $r = Call 'PATCH' "/api/v1/memories/$mid" $tb @{ allowExternalSend = $true }
  $log += "A2.9 bob PATCH alice memory -> $(S $r)"
}

# ============================== AC-AUTH-003 ==============================
$log += "`n########## AC-AUTH-003 审批目标从 A 改 B 无法执行；撤权后排队步骤被阻止 ##########"
$grants = (J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items
$kbWrite = ($grants | Where-Object { $_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE' }).grantId
$log += "A3.0 alice KB-WRITE grant=$kbWrite"
$mk = Call 'POST' '/api/v1/tasks/runs' $ta @{ goal = '帮我写一篇笔记，总结今天的评审结论'; grantIds = @($kbWrite) }
$log += "A3.1 POST /tasks/runs -> $(S $mk)"
$runId = (J $mk).taskRunId
if ($runId) {
  Start-Sleep -Seconds 4
  $detail = J (Call 'GET' "/api/v1/tasks/runs/$runId" $ta)
  $log += "A3.2 任务状态=$($detail.status)/$($detail.subStatus) steps=$(($detail.steps | ForEach-Object { "$($_.stepNo):$($_.status):$($_.toolKey)" }) -join ',')"
  $apps = (J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items
  $apr = $apps | Where-Object { $_.taskRunId -eq $runId } | Select-Object -First 1
  if ($apr) {
    $log += "A3.3 PENDING approval=$($apr.approvalId) targetId=$($apr.targetId) hash=$($apr.canonicalParamsHash) expires=$($apr.expiresAt)"
    Set-Content -LiteralPath "$dir\a3_approvalId.txt" -Value $apr.approvalId -NoNewline
    Set-Content -LiteralPath "$dir\a3_runId.txt" -Value $runId -NoNewline
    Set-Content -LiteralPath "$dir\a3_aid.txt" -Value $ta -NoNewline
  } else { $log += "A3.3 未找到该任务的 PENDING 审批" }
}

# ============================== AC-KB-005 ==============================
$log += "`n########## AC-KB-005 删除命中笔记后立即重复检索 -> 结果与上下文均无该笔记 ##########"
$kw = '蓝鲸航海日志' + (Get-Random -Minimum 1000 -Maximum 9999)
$docBody = @{ kbId = 'kbb_alice_default'; title = '蓝鲸检索验证'; contentMarkdown = "# 蓝鲸检索验证`n`n$kw 是本篇独有词，用于验证删除即不可搜。`n`n第二段包含 $kw 的第二次出现。" }
$cr = Call 'POST' '/api/v1/kb/documents' $ta $docBody
$doc = J $cr
$log += "K5.1 建文档 -> $(S $cr)"
$docId = $doc.documentId; if (-not $docId) { $docId = $doc.docId }
$log += "K5.2 docId=$docId"
$s1 = J (Call 'POST' '/api/v1/kb/search' $ta @{ kbIds = @('kbb_alice_default'); query = $kw; limit = 10 })
$hit1 = if ($s1.items) { $s1.items.Count } else { 0 }
$log += "K5.3 删除前 search indexStatus=$($s1.indexStatus) hits=$hit1"
if ($hit1 -gt 0) { $log += ("K5.4 首条=" + (($s1.items[0] | ConvertTo-Json -Depth 5 -Compress))) }
$del = Call 'DELETE' "/api/v1/kb/documents/$docId" $ta
$log += "K5.5 DELETE 文档 -> $(S $del)"
$s2 = J (Call 'POST' '/api/v1/kb/search' $ta @{ kbIds = @('kbb_alice_default'); query = $kw; limit = 10 })
$hit2 = if ($s2.items) { $s2.items.Count } else { 0 }
$log += "K5.6 删除后 search indexStatus=$($s2.indexStatus) hits=$hit2"
$chat = J (Call 'POST' '/api/v1/chat/sessions' $ta @{ title = 'KB5 删文验证'; mode = 'QA'; boundKbIds = @('kbb_alice_default') })
$sessId = $chat.sessionId
$log += "K5.7 建会话 -> sessionId=$sessId"
if ($sessId) {
  $msg = Call 'POST' "/api/v1/chat/sessions/$sessId/messages" $ta @{ content = "请回答：$kw 是什么？"; kbIds = @('kbb_alice_default') }
  $log += "K5.8 发消息 -> $(S $msg)"
  $m = J $msg
  $mid = $m.assistantMessageId; if (-not $mid) { $mid = $m.messageId }
  Start-Sleep -Seconds 3
  if ($mid) {
    $mres = Call 'GET' "/api/v1/chat/messages/$mid" $ta
    $log += "K5.9 GET 消息 -> $(S $mres)"
  }
}

# ============================== AC-FILE-001 ==============================
$log += "`n########## AC-FILE-001 上传后下载一致；越权文件号与越界路径无法读写 ##########"
$content = "# 文件往返验证`n`n唯一串: FILE-ROUNDTRIP-$((Get-Random -Minimum 100000 -Maximum 999999))`n"
$boundary = '----xz' + [guid]::NewGuid().ToString('N')
$mp = "--$boundary`r`nContent-Disposition: form-data; name=`"file`"; filename=`"roundtrip.md`"`r`nContent-Type: text/markdown`r`n`r`n$content`r`n--$boundary--`r`n"
$up = Call 'POST' '/api/v1/files/upload' $ta $null $mp "multipart/form-data; boundary=$boundary"
$upj = J $up
$log += "F1.1 上传(不带 workspaceId) -> $(S $up)"
$fid = if ($upj) { $upj.fileId } else { $null }
if ($fid) {
  $log += "F1.2 fileId=$fid sha256=$($upj.sha256) size=$($upj.sizeBytes) mime=$($upj.detectedMimeType)"
  $dl = Call 'GET' "/api/v1/files/$fid/content" $ta
  $text = [Text.Encoding]::UTF8.GetString($dl.bytes)
  $same = $text -eq $content
  $log += "F1.3 下载 status=$($dl.status) bytes=$($dl.bytes.Length) 内容完全一致=$same"
  $log += "F1.4 下载正文前缀=" + ($text.Substring(0, [Math]::Min(80, $text.Length)) -replace "`r?`n", '\n')
  $r = Call 'GET' "/api/v1/files/$fid/content" $tb
  $log += "F1.5 bob 下载 alice 文件 -> $(S $r)"
  $r = Call 'GET' '/api/v1/files/fil_does_not_exist_123/content' $ta
  $log += "F1.6 不存在 fileId -> $(S $r)"
  $r = Call 'GET' '/api/v1/files/..%2F..%2Fetc%2Fpasswd/content' $ta
  $log += "F1.7 路径穿越 fileId ../../etc/passwd -> $(S $r)"
}

# ============================== AC-MEM-001/004/005 ==============================
$log += "`n########## AC-MEM-001/004/005 记忆创建/冲突/撤回外发 ##########"
$topic = 'demo.residence.' + (Get-Random -Minimum 1000 -Maximum 9999)
$m1 = Call 'POST' '/api/v1/memories' $ta @{ category = 'FACT'; topicKey = $topic; contentText = '我住在杭州'; scope = 'GLOBAL'; statementType = 'USER_EXPLICIT'; allowExternalSend = $true; sourceType = 'MANUAL' }
$mj1 = J $m1
$log += "M1.1 创建 '住杭州' -> $(S $m1)"
$memId1 = $mj1.memoryId
$m2 = Call 'POST' '/api/v1/memories' $ta @{ category = 'FACT'; topicKey = $topic; contentText = '我搬到南京了'; scope = 'GLOBAL'; statementType = 'USER_EXPLICIT'; allowExternalSend = $true; sourceType = 'MANUAL' }
$log += "M1.2 同 topicKey 创建 '搬到南京' -> $(S $m2)"
$lst = J (Call 'GET' "/api/v1/memories?limit=50" $ta)
$sameTopic = $lst.items | Where-Object { $_.topicKey -eq $topic }
$log += "M1.3 同 topicKey 条目: " + (($sameTopic | ForEach-Object { "$($_.memoryId):$($_.status):$($_.contentText):v$($_.version)" }) -join ' | ')
if ($memId1) {
  $upd = Call 'PATCH' "/api/v1/memories/$memId1" $ta @{ contentText = '我住在南京'; expectedVersion = ($sameTopic | Where-Object { $_.memoryId -eq $memId1 }).version }
  $log += "M4.1 PATCH 改住杭州->住南京 -> $(S $upd)"
  $rev = Call 'PATCH' "/api/v1/memories/$memId1" $ta @{ allowExternalSend = $false; expectedVersion = ((J $upd).version) }
  $log += "M5.1 PATCH 撤回外发 allowExternalSend=false -> $(S $rev)"
  $rev2 = Call 'PATCH' "/api/v1/memories/$memId1" $ta @{ allowExternalSend = $true; expectedVersion = ((J $rev).version) }
  $log += "M5.2 PATCH 恢复外发 allowExternalSend=true -> $(S $rev2)"
  $rev3 = Call 'DELETE' "/api/v1/memories/$memId1?expectedVersion=$((J $rev2).version)" $ta
  $log += "M5.3 DELETE 撤销(带版本) -> $(S $rev3)"
  $again = J (Call 'GET' "/api/v1/memories?limit=50" $ta).items | Where-Object { $_.memoryId -eq $memId1 }
  $log += "M5.4 撤销后该条 status=$($again.status) version=$($again.version)"
  $rev4 = Call 'DELETE' "/api/v1/memories/$memId1" $ta
  $log += "M5.5 DELETE 不带 expectedVersion -> $(S $rev4)"
}

# ============================== AC-PROV-001 ==============================
$log += "`n########## AC-PROV-001 重新打开页面只能见脱敏值；删除连接后新请求不能使用该凭据 ##########"
$pv = Call 'GET' '/api/v1/providers' $ta
$log += "P1.1 GET /providers -> $(S $pv)"
$pc = Call 'POST' '/api/v1/providers' $ta @{ name = 'P1 探测供应商'; baseUrl = 'mock://deterministic-p1'; apiKey = 'sk-plaintext-SHOULD-NOT-LEAK-123456'; defaultModel = 'mock-xiaozhai-v1'; isMock = $false }
$log += "P1.2 POST 新供应商(带明文 apiKey) -> $(S $pc)"
$pj = J $pc
$provId = if ($pj) { $pj.providerId } else { $null }
if ($provId) {
  $lst2 = Call 'GET' '/api/v1/providers' $ta
  $log += "P1.3 重新 GET 列表（是否含明文 sk-plaintext） -> $($lst2.body.Contains('sk-plaintext-SHOULD-NOT-LEAK'))  | $(S $lst2)"
  $del = Call 'DELETE' "/api/v1/providers/$provId" $ta
  $log += "P1.4 DELETE 连接 -> $(S $del)"
  $lst3 = Call 'GET' '/api/v1/providers' $ta
  $log += "P1.5 删除后列表仍含该 providerId? $($lst3.body.Contains($provId))"
  $pr = Call 'POST' "/api/v1/providers/$provId/probe" $ta @{}
  $log += "P1.6 删除后 probe 该凭据 -> $(S $pr)"
}

# ============================== AC-TASK-001 ==============================
$log += "`n########## AC-TASK-001 普通待办与 AI 任务独立标识，完成一个不影响另一个 ##########"
$title = '同名任务-' + (Get-Random -Minimum 1000 -Maximum 9999)
$td = Call 'POST' '/api/v1/tasks/todos' $ta @{ title = $title; notes = '普通待办' }
$log += "T1.1 建普通待办 title=$title -> $(S $td)"
$tdj = J $td
$runsBefore = (J (Call 'GET' '/api/v1/tasks/runs?limit=100' $ta)).total
$agBefore = (J (Call 'POST' '/api/v1/tasks/runs' $ta @{ goal = "整理资料：$title"; grantIds = @($kbWrite) }))
$log += "T1.2 建 AI 任务同标题 -> $(S $agBefore)"
if ($tdj.todoId) {
  $done = Call 'PATCH' "/api/v1/tasks/todos/$($tdj.todoId)" $ta @{ status = 'DONE' }
  $log += "T1.3 勾选 DONE -> $(S $done)"
  $runsAfter = (J (Call 'GET' '/api/v1/tasks/runs?limit=100' $ta)).total
  $log += "T1.4 勾选前后 task_run 总数: before=$runsBefore after=$runsAfter diff=$($runsAfter-$runsBefore)"
  $log += "T1.5 待办 id=$($tdj.todoId) ; AI 任务 id=$((J $agBefore).taskRunId) -> 独立=$($tdj.todoId -ne (J $agBefore).taskRunId)"
}

$log -join "`n" | Set-Content -LiteralPath "$dir\probe2.out.txt" -Encoding utf8
"WROTE probe2.out.txt"