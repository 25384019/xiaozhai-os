$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){ $h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 10))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content;bytes=$r.RawContentStream.ToArray()}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x;bytes=@()}};return [pscustomobject]@{status=-1;body=$_.Exception.Message;bytes=@()}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 650){$b=$b.Substring(0,650)+'...'};return "[$($r.status)] $b"}
function UploadMd([string]$tk,[string]$n,[string]$c){$b='----xz'+[guid]::NewGuid().ToString('N');$mp="--$b`r`nContent-Disposition: form-data; name=`"file`"; filename=`"$n`"`r`nContent-Type: text/markdown`r`n`r`n$c`r`n--$b--`r`n";$p=@{Uri="$base/api/v1/files/upload";Method='Post';Headers=@{Authorization="Bearer $tk"};ContentType="multipart/form-data; boundary=$b";Body=[Text.Encoding]::UTF8.GetBytes($mp);UseBasicParsing=$true;TimeoutSec=60};try{$r=Invoke-WebRequest @p;return($r.Content|ConvertFrom-Json)}catch{return $null}}
$ta=Login 'demo_alice';$tb=Login 'demo_bob'
$log+="TOKENS $($ta.Length)/$($tb.Length) time=$(Get-Date -Format o)"

# KB-001 成环重测（唯一名）
$log+="`n########## AC-KB-001 层级无环（唯一名重测） ##########"
$rnd=Get-Random -Minimum 10000 -Maximum 99999
$f1r=Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name="环A-$rnd"}
$f1=J $f1r
$f2r=Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name="环B-$rnd";parentId=$f1.folderId}
$f2=J $f2r
$f3r=Call 'POST' '/api/v1/kb/bases/kbb_alice_default/folders' $ta @{name="环C-$rnd";parentId=$f2.folderId}
$f3=J $f3r
$log+="K1b.1 建三层: A=$($f1.folderId) B=$($f2.folderId) C=$($f3.folderId) status=$($f1r.status)/$($f2r.status)/$($f3r.status)"
$cyc=Call 'PATCH' "/api/v1/kb/bases/kbb_alice_default/folders/$($f1.folderId)" $ta @{parentId=$f3.folderId}
$log+="K1b.2 把 A 挂到 C 下（成环） -> $(S $cyc)"

# FILE-001
$log+="`n########## AC-FILE-001 上传下载一致/越权/穿越 ##########"
$content="# 文件往返 QA`n`n唯一串 FILE-QA-$rnd`n"
$b='----xz'+[guid]::NewGuid().ToString('N')
$mp="--$b`r`nContent-Disposition: form-data; name=`"file`"; filename=`"qa-roundtrip.md`"`r`nContent-Type: text/markdown`r`n`r`n$content`r`n--$b--`r`n"
$up=Call 'POST' '/api/v1/files/upload' $ta $null
# 需要 multipart，用专用调用
$pp=@{Uri="$base/api/v1/files/upload";Method='Post';Headers=@{Authorization="Bearer $ta"};ContentType="multipart/form-data; boundary=$b";Body=[Text.Encoding]::UTF8.GetBytes($mp);UseBasicParsing=$true;TimeoutSec=60}
try{$ur=Invoke-WebRequest @pp;$upj=$ur.Content|ConvertFrom-Json}catch{$upj=$null}
$log+="F1.1 上传(不带 workspaceId) -> status=$($ur.StatusCode) fileId=$($upj.fileId) size=$($upj.sizeBytes) mime=$($upj.detectedMimeType)"
$fid=$upj.fileId
$dl=Call 'GET' "/api/v1/files/$fid/content" $ta
$text=[Text.Encoding]::UTF8.GetString($dl.bytes)
$log+="F1.2 下载 status=$($dl.status) bytes=$($dl.bytes.Length) 内容一致=$($text -eq $content)"
$log+="F1.3 bob 下载 -> $(S (Call 'GET' "/api/v1/files/$fid/content" $tb))"
$log+="F1.4 不存在 fileId -> $(S (Call 'GET' '/api/v1/files/fil_not_exist_qa/content' $ta))"
$log+="F1.5 穿越 fileId -> $(S (Call 'GET' '/api/v1/files/..%2F..%2Fetc%2Fpasswd/content' $ta))"
$log+="F1.VERDICT="+$(if($dl.status -eq 200 -and ($text -eq $content) -and (Call 'GET' "/api/v1/files/$fid/content" $tb).status -eq 404){"PASS"}else{"PARTIAL"})

# MUSIC-002 / 003
$log+="`n########## AC-MUSIC-002/003 曲库与队列 ##########"
$fl=(J (Call 'GET' '/api/v1/files?limit=50' $ta)).items
$audio=$fl|Where-Object{$_.detectedMimeType -like 'audio/*'}|Select-Object -First 1
$log+="MUS2.1 音频 fileId=$($audio.fileId) name=$($audio.displayName)"
if($audio){
 $tr=Call 'POST' '/api/v1/music/tracks' $ta @{fileId=$audio.fileId;title='QA 无标签曲目';artist='未知'}
 $trj=J $tr
 $log+="MUS2.2 建曲目 -> $(S $tr)"
 if($trj.trackId){
  $rn=Call 'PATCH' "/api/v1/music/tracks/$($trj.trackId)" $ta @{title='QA 重命名曲目'}
  $log+="MUS2.3 重命名 -> $(S $rn)"
  $sa=& curl.exe -s -o NUL -w '%{http_code}' -H "Authorization: Bearer $ta" "$base/api/v1/music/tracks/$($trj.trackId)/stream"
  $sb=& curl.exe -s -o NUL -w '%{http_code}' -H "Authorization: Bearer $tb" "$base/api/v1/music/tracks/$($trj.trackId)/stream"
  $log+="MUS2.4 alice stream=$sa bob stream=$sb"
  $q=Call 'GET' '/api/v1/music/queue?deviceId=web-default' $ta
  $log+="MUS2.5 queue -> $(S $q)"
  $qj=J $q
  $log+="MUS3.1 playMode=$($qj.playMode) currentIndex=$($qj.currentIndex) positionSec=$($qj.positionSec) items=$(($qj.items|Measure-Object).Count)"
  $rng=& curl.exe -s -o NUL -w '%{http_code}' -H "Authorization: Bearer $ta" -H 'Range: bytes=0-99' "$base/api/v1/music/tracks/$($trj.trackId)/stream"
  $log+="MUS3.2 Range bytes=0-99 -> HTTP $rng"
  $log+="MUS2.VERDICT="+$(if($tr.status -eq 201 -and $rn.status -eq 200 -and $sa -eq '200' -and $sb -eq '404'){"PASS"}else{"PARTIAL"})
 }
}

# TASK-001 / 002
$log+="`n########## AC-TASK-001/002 待办与 AI 任务独立；服务端完成可查 ##########"
$title='同名QA-'+$rnd
$td=Call 'POST' '/api/v1/tasks/todos' $ta @{title=$title;notes='普通待办'}
$tdj=J $td
$runsBefore=(J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$ar=Call 'POST' '/api/v1/tasks/runs' $ta @{goal="整理资料：$title";grantIds=@($g.grantId)}
$arj=J $ar
$log+="T1.1 待办=$($tdj.todoId) AI任务=$($arj.taskRunId) 独立=$($tdj.todoId -ne $arj.taskRunId)"
$dn=Call 'PATCH' "/api/v1/tasks/todos/$($tdj.todoId)" $ta @{status='DONE'}
$runsAfter=(J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$log+="T1.2 勾选 DONE -> $(S $dn)；task_run 数 $runsBefore -> $runsAfter diff=$($runsAfter-$runsBefore)"
$log+="T1.VERDICT="+$(if($tdj.todoId -and $arj.taskRunId -and ($tdj.todoId -ne $arj.taskRunId) -and ($runsAfter-$runsBefore) -eq 0){"PASS"}else{"PARTIAL"})
$done=(J (Call 'GET' '/api/v1/tasks/runs?limit=50' $ta)).items|Where-Object{$_.status -eq 'SUCCEEDED'}|Select-Object -First 1
$log+="T2.1 SUCCEEDED 任务=$($done.taskRunId) createdAt=$($done.createdAt) artifacts=$(($done.artifacts|Measure-Object).Count) verified=$($done.artifacts[0].verified)"
$aud=J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $ta)
$log+="T2.2 审计条数=$($aud.total) 决策="+(($aud.items|ForEach-Object{$_.decision}) -join ',')
$log+="T2.VERDICT="+$(if($done.status -eq 'SUCCEEDED' -and $done.artifacts[0].verified -eq $true -and $aud.total -ge 1){"PASS"}else{"PARTIAL"})

# TOOL-002 计时器
$log+="`n########## AC-TOOL-002 45 分钟计时/切换/结束提醒 ##########"
$tm=Call 'POST' '/api/v1/tools/timers' $ta @{mode='COUNTDOWN';durationSec=2700;label='QA 45分钟'}
$tmj=J $tm
$log+="TL2.1 建 2700s 倒计时 -> $(S $tm)"
if($tmj.timerId){
 $g1=J (Call 'GET' "/api/v1/tools/timers/$($tmj.timerId)" $ta)
 $p1=J (Call 'PATCH' "/api/v1/tools/timers/$($tmj.timerId)" $ta @{action='PAUSE'})
 $r1=J (Call 'PATCH' "/api/v1/tools/timers/$($tmj.timerId)" $ta @{action='RESUME'})
 $c1=J (Call 'PATCH' "/api/v1/tools/timers/$($tmj.timerId)" $ta @{action='CANCEL'})
 $log+="TL2.2 GET status=$($g1.status) remaining=$($g1.remainingSec) endAtUtc=$($g1.endAtUtc)"
 $log+="TL2.3 PAUSE -> $($p1.status) remaining=$($p1.remainingSec)"
 $log+="TL2.4 RESUME -> $($r1.status) endAtUtc=$($r1.endAtUtc)"
 $log+="TL2.5 CANCEL -> $($c1.status)"
 $log+="TL2.6 bob GET alice timer -> $(S (Call 'GET' "/api/v1/tools/timers/$($tmj.timerId)" $tb))"
 $log+="TL2.7 结束提醒通道: 通知中心条数=$((J (Call 'GET' '/api/v1/workspace/notifications?limit=50' $ta)).total)；前端本地提示为静态"
}

# SYS-004
$log+="`n########## AC-SYS-004 任务号回溯；他人日志不可访问 ##########"
$log+="S4.1 alice 审计=$($aud.total) 条，bob 用同一 taskRunId -> $(S (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $tb))"
$log+="S4.VERDICT="+$(if($aud.total -ge 1 -and (J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($done.taskRunId)&limit=50" $tb)).total -eq 0){"PASS"}else{"PARTIAL"})

$log -join "`n" | Set-Content -LiteralPath "$dir\04-file-music-task.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\04-file-music-task.txt" -Encoding UTF8
