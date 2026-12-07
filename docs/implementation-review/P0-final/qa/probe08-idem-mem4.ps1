$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b,$hdrs){$h=@{};if($t){$h['Authorization']="Bearer $t"};if($hdrs){foreach($k in $hdrs.Keys){$h[$k]=$hdrs[$k]}};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 700){$b=$b.Substring(0,700)+'...'};return "[$($r.status)] $b"}
$ta=Login 'demo_alice';$tb=Login 'demo_bob';$rnd=Get-Random -Minimum 10000 -Maximum 99999
$log+="TOKENS $($ta.Length)/$($tb.Length) time=$(Get-Date -Format o) HEAD=$(git -C E:\java-training\workspace rev-parse --short HEAD)"

# AC-FILE-004 幂等键
$log+="`n########## AC-FILE-004 Idempotency-Key 重复提交只一个版本 ##########"
$content="# 幂等验证 $rnd`n`n同一 key 重复上传只应产生一个文件。"
$bnd='----xz'+[guid]::NewGuid().ToString('N')
$mp="--$bnd`r`nContent-Disposition: form-data; name=`"file`"; filename=`"qa-idem-$rnd.md`"`r`nContent-Type: text/markdown`r`n`r`n$content`r`n--$bnd--`r`n"
function Upload([string]$tk,[string]$key){
  $q=@{Uri="$base/api/v1/files/upload";Method='Post';Headers=@{Authorization="Bearer $tk";'Idempotency-Key'=$key};ContentType="multipart/form-data; boundary=$bnd";Body=[Text.Encoding]::UTF8.GetBytes($mp);UseBasicParsing=$true;TimeoutSec=60}
  try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}
}
$key="qa-idem-$rnd"
$u1=Upload $ta $key
$u2=Upload $ta $key
$u3=Upload $ta "qa-idem-other-$rnd"
$log+="F4.1 首次提交(key=$key) -> $(S $u1)"
$log+="F4.2 重复提交同 key -> $(S $u2)"
$log+="F4.3 换 key 提交 -> $(S $u3)"
$idem=(J (Call 'GET' '/api/v1/tasks/runs?limit=1' $ta))
$log+="F4.VERDICT="+$(if($u1.status -eq 201 -and ($u2.status -eq 409 -or ($u2.status -eq 201 -and (J $u2).fileId -eq (J $u1).fileId)) -and $u3.status -eq 201){"PASS"}else{"PARTIAL"})

# AC-MEM-004 复测（新提交 CONFIRM 应关闭旧值）
$log+="`n########## AC-MEM-004 复测（6004f14 后 CONFIRM 是否关闭旧值） ##########"
$topic='qa4.city.'+$rnd
$old=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=$topic;contentText='我住在杭州';scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$new=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=$topic;contentText='我搬到南京了';scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$cf=Call 'PATCH' "/api/v1/memories/$($new.memoryId)" $ta @{action='CONFIRM';expectedVersion=$new.version}
$all=(J (Call 'GET' '/api/v1/memories?limit=100' $ta)).items|Where-Object{$_.topicKey -eq $topic}
$log+="M4.1 old=$($old.memoryId):$($old.status) new=$($new.memoryId):$($new.status)"
$log+="M4.2 CONFIRM -> $(S $cf)"
$log+="M4.3 条目="+(($all|ForEach-Object{"$($_.contentText):$($_.status):v$($_.version):to=$($_.validTo)"}) -join ' | ')
$se=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='MEM4 复测';mode='QA';boundKbIds=@()})
$cm=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='我现在住哪里？'})
Start-Sleep -Seconds 3
$mf=J (Call 'GET' "/api/v1/chat/messages/$($cm.messageId)" $ta)
$oldAfter=$all|Where-Object{$_.memoryId -eq $old.memoryId}
$log+="M4.4 提问 refs 含新=$($mf.memoryRefs -contains $new.memoryId) 含旧=$($mf.memoryRefs -contains $old.memoryId)"
$log+="M4.VERDICT="+$(if($mf.memoryRefs -contains $new.memoryId -and -not($mf.memoryRefs -contains $old.memoryId)){"PASS"}else{"PARTIAL"})

$log -join "`n" | Set-Content -LiteralPath "$dir\08-idem-mem4.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\08-idem-mem4.txt" -Encoding UTF8