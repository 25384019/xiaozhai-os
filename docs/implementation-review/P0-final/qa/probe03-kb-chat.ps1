$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:8080'
$dir  = 'E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log  = @()
function Call([string]$method, [string]$path, [string]$token, $bodyObj) {
  $hdr = @{}; if ($token) { $hdr['Authorization'] = "Bearer $token" }
  $params = @{ Uri = "$base$path"; Method = $method; Headers = $hdr; TimeoutSec = 60; UseBasicParsing = $true }
  if ($bodyObj -ne $null) { $params['ContentType']='application/json; charset=utf-8'; $params['Body']=[Text.Encoding]::UTF8.GetBytes(($bodyObj|ConvertTo-Json -Depth 10)) }
  try { $r=Invoke-WebRequest @params; return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content} }
  catch { if($_.Exception.Response){ $c=[int]$_.Exception.Response.StatusCode; try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$t=$sr.ReadToEnd()}catch{$t=''}; return [pscustomobject]@{status=$c;body=$t} }; return [pscustomobject]@{status=-1;body=$_.Exception.Message} }
}
function Login([string]$u){ ((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken }
function J($r){ if(-not $r -or -not $r.body){return $null}; try{return ($r.body|ConvertFrom-Json)}catch{return $null} }
function S($r){ $b=$r.body; if($b -and $b.Length -gt 700){$b=$b.Substring(0,700)+'...'}; return "[$($r.status)] $b" }
function UploadMd([string]$tk,[string]$name,[string]$content){
  $b='----xz'+[guid]::NewGuid().ToString('N')
  $mp="--$b`r`nContent-Disposition: form-data; name=`"file`"; filename=`"$name`"`r`nContent-Type: text/markdown`r`n`r`n$content`r`n--$b--`r`n"
  $p=@{Uri="$base/api/v1/files/upload";Method='Post';Headers=@{Authorization="Bearer $tk"};ContentType="multipart/form-data; boundary=$b";Body=[Text.Encoding]::UTF8.GetBytes($mp);UseBasicParsing=$true;TimeoutSec=60}
  try{ $r=Invoke-WebRequest @p; return ($r.Content|ConvertFrom-Json) }catch{ return $null }
}
$ta=Login 'demo_alice'; $tb=Login 'demo_bob'
$log += "TOKENS alice=$($ta.Length) bob=$($tb.Length)  time=$(Get-Date -Format o)"

# 1 CORE-002
$log += "`n########## AC-CORE-002 最近使用排序与去重 ##########"
Call 'POST' '/api/v1/workspace/recent' $ta @{appKey='kb'} | Out-Null
Call 'POST' '/api/v1/workspace/recent' $ta @{appKey='music'} | Out-Null
Call 'POST' '/api/v1/workspace/recent' $ta @{appKey='kb'} | Out-Null
$rec = J (Call 'GET' '/api/v1/workspace/recent?limit=10' $ta)
$log += "C2.1 连续打开 kb->music->kb 后 recent=" + (($rec.items | ForEach-Object { $_.appKey }) -join ',')
$log += "C2.2 首项=$($rec.items[0].appKey) kb 出现次数=$(($rec.items | Where-Object {$_.appKey -eq 'kb'} | Measure-Object).Count)"
$log += "C2.VERDICT=" + $(if($rec.items[0].appKey -eq 'kb' -and (($rec.items|Where-Object{$_.appKey -eq 'kb'}|Measure-Object).Count) -eq 1){"PASS"}else{"FAIL"})

# 2 CHAT-001
$log += "`n########## AC-CHAT-001 两会话交替提问、历史隔离 ##########"
$a = J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='CHAT001 A';mode='QA';boundKbIds=@('kbb_alice_default')})
$b = J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='CHAT001 B';mode='QA';boundKbIds=@('kbb_alice_default')})
$m1=Call 'POST' "/api/v1/chat/sessions/$($a.sessionId)/messages" $ta @{content='A会话第一条：苹果';kbIds=@('kbb_alice_default')}
$m2=Call 'POST' "/api/v1/chat/sessions/$($b.sessionId)/messages" $ta @{content='B会话第一条：香蕉';kbIds=@('kbb_alice_default')}
Start-Sleep -Seconds 3
$m3=Call 'POST' "/api/v1/chat/sessions/$($a.sessionId)/messages" $ta @{content='A会话第二条：橙子';kbIds=@('kbb_alice_default')}
Start-Sleep -Seconds 3
$msgsA = J (Call 'GET' "/api/v1/chat/sessions/$($a.sessionId)/messages?limit=50" $ta)
$msgsB = J (Call 'GET' "/api/v1/chat/sessions/$($b.sessionId)/messages?limit=50" $ta)
$log += "C1.1 A会话消息数=$($msgsA.items.Count) B会话消息数=$($msgsB.items.Count)"
$log += "C1.2 A 含香蕉=$([bool]($msgsA.items | Where-Object {$_.contentText -match '香蕉'}))  B 含苹果/橙子=$([bool]($msgsB.items | Where-Object {$_.contentText -match '苹果|橙子'}))"
$log += "C1.VERDICT=" + $(if(($msgsA.items.Count -ge 4) -and ($msgsB.items.Count -ge 2) -and -not ($msgsA.items|Where-Object{$_.contentText -match '香蕉'}) -and -not ($msgsB.items|Where-Object{$_.contentText -match '苹果|橙子'})){"PASS"}else{"PARTIAL/FAIL"})

# 3 CHAT-003
$log += "`n########## AC-CHAT-003 引用定位当时版本；越权不展示原文 ##########"
$kw='引文定位'+ (Get-Random -Minimum 1000 -Maximum 9999)
$d0 = J (Call 'POST' '/api/v1/kb/documents' $ta @{kbId='kbb_alice_default';title='CHAT003 引用';contentMarkdown="# 引用`n`n$kw 这段文字用于引用定位验证。"})
$s0 = J (Call 'POST' '/api/v1/kb/search' $ta @{kbIds=@('kbb_alice_default');query=$kw;limit=5})
$sn = $s0.items[0]
$log += "C3.1 检索 hits=$($s0.items.Count) doc=$($sn.docId) rev=$($sn.revisionId) char=$($sn.charStart)-$($sn.charEnd)"
$r1 = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($sn.docId)&revisionId=$($sn.revisionId)&charStart=$($sn.charStart)&charEnd=$($sn.charEnd)" $ta
$log += "C3.2 原版本 resolve -> $(S $r1)"
$cur = J (Call 'GET' "/api/v1/kb/documents/$($sn.docId)" $ta)
$upd = Call 'PUT' "/api/v1/kb/documents/$($sn.docId)" $ta @{expectedVersion=$cur.version;title='CHAT003 引用 新版本';contentMarkdown="# 引用新版本`n`n内容已改写为第二版。"}
$log += "C3.3 改写新版本 -> $(S $upd)"
$r2 = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($sn.docId)&revisionId=$($sn.revisionId)&charStart=$($sn.charStart)&charEnd=$($sn.charEnd)" $ta
$log += "C3.4 旧 revision resolve（应仍定位当时版本） -> $(S $r2)"
$r3 = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($sn.docId)&revisionId=$($sn.revisionId)&charStart=$($sn.charStart)&charEnd=$($sn.charEnd)" $tb
$log += "C3.5 bob resolve alice 引用 -> $(S $r3)"
$log += "C3.VERDICT=" + $(if($r1.status -eq 200 -and $r2.status -eq 200 -and $r3.status -eq 404){"PASS"}else{"PARTIAL"})

# 4 KB-001
$log += "`n########## AC-KB-001 移动目录后旧引用定位、层级无环 ##########"
$kw2='移动引用'+(Get-Random -Minimum 1000 -Maximum 9999)
$d1 = J (Call 'POST' '/api/v1/kb/documents' $ta @{kbId='kbb_alice_default';title='KB001 移动';contentMarkdown="# 移动`n`n$kw2 移动后引用定位词。"})
$s1 = J (Call 'POST' '/api/v1/kb/search' $ta @{kbIds=@('kbb_alice_default');query=$kw2;limit=5})
$sn1 = $s1.items[0]
$folder = J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name='KB001 目录'})
$cur1 = J (Call 'GET' "/api/v1/kb/documents/$($d1.docId)" $ta)
$mv = Call 'PATCH' "/api/v1/kb/documents/$($d1.docId)/location" $ta @{folderId=$folder.folderId;expectedVersion=$cur1.version}
$log += "K1.1 移动文档 -> $(S $mv)"
$rs = Call 'GET' "/api/v1/kb/citations/resolve?docId=$($sn1.docId)&revisionId=$($sn1.revisionId)&charStart=$($sn1.charStart)&charEnd=$($sn1.charEnd)" $ta
$log += "K1.2 移动后旧引用 resolve -> $(S $rs)"
$s2 = J (Call 'POST' '/api/v1/kb/search' $ta @{kbIds=@('kbb_alice_default');query=$kw2;limit=5})
$log += "K1.3 移动后再检索 hits=$($s2.items.Count) folderId=$($s2.items[0].folderId)"
$f1=J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name='环A'})
$f2=J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name='环B';parentId=$f1.folderId})
$f3=J (Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name='环C';parentId=$f2.folderId})
$cyc=Call 'PATCH' "/api/v1/kb/bases/kbb_alice_default/folders/$($f1.folderId)" $ta @{parentId=$f3.folderId}
$log += "K1.4 三层成环提交 -> $(S $cyc)"
$log += "K1.VERDICT=" + $(if($rs.status -eq 200 -and $cyc.status -eq 409){"PASS"}else{"PARTIAL"})

# 5 KB-002
$log += "`n########## AC-KB-002 两标签页版本冲突 ##########"
$d2 = J (Call 'POST' '/api/v1/kb/documents' $ta @{kbId='kbb_alice_default';title='KB002 版本冲突';contentMarkdown='# v1'})
$v2 = Call 'PUT' "/api/v1/kb/documents/$($d2.docId)" $ta @{expectedVersion=$d2.version;title='KB002 版本冲突';contentMarkdown='# v2 第一次保存'}
$log += "K2.1 提交 v2 -> $(S $v2)"
$v3 = Call 'PUT' "/api/v1/kb/documents/$($d2.docId)" $ta @{expectedVersion=$d2.version;title='KB002 版本冲突';contentMarkdown='# v3 后提交者内容'}
$log += "K2.2 用旧版本再提交 -> $(S $v3)"
$cur2 = J (Call 'GET' "/api/v1/kb/documents/$($d2.docId)" $ta)
$log += "K2.3 库内当前正文=$($cur2.contentMarkdown) version=$($cur2.version)"
$log += "K2.VERDICT=" + $(if($v3.status -eq 409 -and $cur2.contentMarkdown -match 'v2'){"PASS"}else{"FAIL"})

# 6 KB-003
$log += "`n########## AC-KB-003 导出后重新导入保留标题与段落 ##########"
$d3 = J (Call 'POST' '/api/v1/kb/documents' $ta @{kbId='kbb_alice_default';title='KB003 导出导入';contentMarkdown="# 一级标题`n`n第一段：导出导入验证。`n`n## 二级标题`n`n第二段：段落应保留。"})
$exp = J (Call 'GET' "/api/v1/kb/documents/$($d3.docId)/export" $ta)
$log += "K3.1 export title=$($exp.title) mdLen=$($exp.markdown.Length)"
$f = UploadMd $ta 'qa-reimport.md' $exp.markdown
$log += "K3.2 上传导出文件 fileId=$($f.fileId)"
$pv = Call 'POST' '/api/v1/kb/documents/import' $ta @{kbId='kbb_alice_default';fileId=$f.fileId;mode='PREVIEW'}
$cm = Call 'POST' '/api/v1/kb/documents/import' $ta @{kbId='kbb_alice_default';fileId=$f.fileId;mode='COMMIT';title='KB003 导出导入'}
$cmj = J $cm
$log += "K3.3 PREVIEW -> $(S $pv)"
$log += "K3.4 COMMIT -> $(S $cm)"
if ($cmj.docId) {
  $log += "K3.5 导入文档 title=$($cmj.title) 两段保留=$((($cmj.contentMarkdown -match '第一段') -and ($cmj.contentMarkdown -match '第二段'))) sourceFileId=$($cmj.sourceFileId)"
}
$log += "K3.VERDICT=" + $(if($pv.status -eq 200 -and $cm.status -eq 201 -and $cmj.contentMarkdown -match '第一段' -and $cmj.contentMarkdown -match '第二段'){"PASS"}else{"PARTIAL"})

# 7 KB-005
$log += "`n########## AC-KB-005 删除后立即检索与模型上下文均无 ##########"
$kw3='蓝鲸删除'+(Get-Random -Minimum 1000 -Maximum 9999)
$d4 = J (Call 'POST' '/api/v1/kb/documents' $ta @{kbId='kbb_alice_default';title='KB005 删除';contentMarkdown="# 删除`n`n$kw3 是本篇独有词。"})
$h1 = J (Call 'POST' '/api/v1/kb/search' $ta @{kbIds=@('kbb_alice_default');query=$kw3;limit=10})
$log += "K5.1 删除前 hits=$($h1.items.Count)"
$del = Call 'DELETE' "/api/v1/kb/documents/$($d4.docId)" $ta
$h2 = J (Call 'POST' '/api/v1/kb/search' $ta @{kbIds=@('kbb_alice_default');query=$kw3;limit=10})
$log += "K5.2 DELETE -> $($del.status); 删除后 hits=$($h2.items.Count)"
$cs = J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='KB005 删文上下文';mode='QA';boundKbIds=@('kbb_alice_default')})
$cm2 = J (Call 'POST' "/api/v1/chat/sessions/$($cs.sessionId)/messages" $ta @{content="请回答：$kw3 是什么？";kbIds=@('kbb_alice_default')})
Start-Sleep -Seconds 3
$msg = J (Call 'GET' "/api/v1/chat/messages/$($cm2.messageId)" $ta)
$log += "K5.3 删文后新消息 citations=$(($msg.citations|Measure-Object).Count)"
$log += "K5.VERDICT=" + $(if($h1.items.Count -ge 1 -and $h2.items.Count -eq 0 -and (($msg.citations|Measure-Object).Count) -eq 0){"PASS"}else{"PARTIAL"})

# 8 AGENT-009
$log += "`n########## AC-AGENT-009 跨用户引用拒绝 + 产物可打开 ##########"
$done = (J (Call 'GET' '/api/v1/tasks/runs?limit=30' $ta)).items | Where-Object {$_.status -eq 'SUCCEEDED' -and $_.artifacts.Count -gt 0} | Select-Object -First 1
if ($done) {
  $art = $done.artifacts[0]
  $log += "A9.1 任务=$($done.taskRunId) artifact docId=$($art.docId) verified=$($art.verified)"
  $openA = Call 'GET' "/api/v1/kb/documents/$($art.docId)" $ta
  $openB = Call 'GET' "/api/v1/kb/documents/$($art.docId)" $tb
  $getB = Call 'GET' "/api/v1/tasks/runs/$($done.taskRunId)" $tb
  $log += "A9.2 alice 打开产物 -> $($openA.status)；bob 打开产物 -> $($openB.status)；bob 读任务 -> $($getB.status)"
  $log += "A9.VERDICT=" + $(if($openA.status -eq 200 -and $openB.status -eq 404 -and $getB.status -eq 404){"PASS"}else{"PARTIAL"})
} else { $log += "A9.1 无带产物的 SUCCEEDED 任务" }

$log -join "`n" | Set-Content -LiteralPath "$dir\03-kb-chat-core.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\03-kb-chat-core.txt" -Encoding UTF8
