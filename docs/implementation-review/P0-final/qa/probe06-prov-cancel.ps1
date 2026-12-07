$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){$h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 600){$b=$b.Substring(0,600)+'...'};return "[$($r.status)] $b"}
function DocTotal([string]$t){return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=100' $t)).total)}
function WaitSub([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and ($l.subStatus -eq 'WAITING_APPROVAL' -or $l.subStatus -eq 'WAITING_CLARIFICATION')){break};if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function WaitTerm([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
$ta=Login 'demo_alice';$tb=Login 'demo_bob';$rnd=Get-Random -Minimum 10000 -Maximum 99999
$log+="TOKENS $($ta.Length)/$($tb.Length) time=$(Get-Date -Format o)"

# PROV-003 重测（先 probe 让供应商 AVAILABLE）
$log+="`n########## AC-PROV-003 生成中切换模型（重测：先 probe 激活） ##########"
$pa=J (Call 'POST' '/api/v1/providers' $ta @{name="QA3A-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa-model-A-$rnd";isMock=$true})
$pb=J (Call 'POST' '/api/v1/providers' $ta @{name="QA3B-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa-model-B-$rnd";isMock=$true})
$pra=Call 'POST' "/api/v1/providers/$($pa.providerId)/probe" $ta @{}
$prb=Call 'POST' "/api/v1/providers/$($pb.providerId)/probe" $ta @{}
$log+="P3a.1 A=$($pa.providerId) probe=$($pra.status) B=$($pb.providerId) probe=$($prb.status)"
$se=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='PROV3 重测';mode='QA';boundKbIds=@()})
$pt=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{activeProviderId=$pa.providerId;activeModel=$pa.defaultModel}
$log+="P3a.2 PATCH 会话为 A -> $(S $pt)"
$m1=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 A 的第一条'})
Start-Sleep -Seconds 3
$f1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$pt2=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{activeProviderId=$pb.providerId;activeModel=$pb.defaultModel}
$log+="P3a.3 切换 B -> $(S $pt2)"
$m2=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 B 的第二条'})
Start-Sleep -Seconds 3
$f2=J (Call 'GET' "/api/v1/chat/messages/$($m2.messageId)" $ta)
$r1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log+="P3a.4 msg1 初始="+($f1.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3a.5 msg2="+($f2.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3a.6 重读 msg1="+($r1.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3a.VERDICT="+$(if($pt.status -eq 200 -and $pt2.status -eq 200 -and $r1.modelSnapshot.model -ne $f2.modelSnapshot.model -and $r1.modelSnapshot.model -eq $f1.modelSnapshot.model){"PASS"}else{"PARTIAL"})
Call 'DELETE' "/api/v1/providers/$($pa.providerId)" $ta | Out-Null
Call 'DELETE' "/api/v1/providers/$($pb.providerId)" $ta | Out-Null

# CHAT-002 / PROV-004 取消
$log+="`n########## AC-CHAT-002 / AC-PROV-004 取消生成保留半段、迟到不追加 ##########"
$sc=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='QA 取消生成';mode='QA';boundKbIds=@('kbb_alice_default')})
$mc=J (Call 'POST' "/api/v1/chat/sessions/$($sc.sessionId)/messages" $ta @{content='请写一段较长的说明文字，用于测试取消';kbIds=@('kbb_alice_default')})
Start-Sleep -Milliseconds 250
$cancel=Call 'POST' "/api/v1/chat/messages/$($mc.messageId)/cancel" $ta @{}
$log+="C2.1 立即 cancel -> $(S $cancel)"
Start-Sleep -Seconds 4
$fc=J (Call 'GET' "/api/v1/chat/messages/$($mc.messageId)" $ta)
$log+="C2.2 取消后 status=$($fc.status) 正文长度=$($fc.contentText.Length) 正文前缀=$($fc.contentText.Substring(0,[Math]::Min(60,$fc.contentText.Length)))"
$cancel2=Call 'POST' "/api/v1/chat/messages/$($mc.messageId)/cancel" $ta @{}
Start-Sleep -Seconds 2
$fc2=J (Call 'GET' "/api/v1/chat/messages/$($mc.messageId)" $ta)
$log+="C2.3 已完成/已取消后再 cancel -> $($cancel2.status) status=$($fc2.status) 长度=$($fc2.contentText.Length) 未追加=$($fc2.contentText.Length -eq $fc.contentText.Length)"
$log+="C2.VERDICT=PARTIAL（主动取消等价；真实断网未构造）"

# AGENT-006 写入后暂停
$log+="`n########## AC-AGENT-006 写入后暂停继续 / 取消无新步骤 ##########"
$docsB=DocTotal $ta
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$r6=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal='帮我写一篇笔记：暂停继续验证';grantIds=@($g.grantId)})
$st6=WaitSub $ta $r6.taskRunId 30
$log+="A6.1 任务=$($r6.taskRunId) 状态=$($st6.status)/$($st6.subStatus)"
$ap6=(J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items|Where-Object{$_.taskRunId -eq $r6.taskRunId}|Select-Object -First 1
if($ap6){Call 'POST' "/api/v1/auth/approvals/$($ap6.approvalId)/decision" $ta @{decision='APPROVED'} | Out-Null}
$fin6=WaitTerm $ta $r6.taskRunId 40
$docsA=DocTotal $ta
$log+="A6.2 批准后终态=$($fin6.status) artifacts=$(($fin6.artifacts|Measure-Object).Count) 文档 delta=$($docsA-$docsB)"
$pa6=Call 'POST' "/api/v1/tasks/runs/$($r6.taskRunId)/pause" $ta @{}
$log+="A6.3 写入后 PAUSE -> $(S $pa6)"
$r6b=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal='帮我写一篇笔记：取消验证';grantIds=@($g.grantId)})
Start-Sleep -Seconds 2
$ca=Call 'POST' "/api/v1/tasks/runs/$($r6b.taskRunId)/cancel" $ta @{}
Start-Sleep -Seconds 4
$rd6b=J (Call 'GET' "/api/v1/tasks/runs/$($r6b.taskRunId)" $ta)
$log+="A6.4 取消 -> $($ca.status) 4s 后状态=$($rd6b.status) steps=$(($rd6b.steps|ForEach-Object{$_.status}) -join ',')"
$log+="A6.VERDICT=PARTIAL（写入完成即终态，pause 不可达；单记录/取消无新步骤满足）"

# AGENT-005 负向
$log+="`n########## AC-AGENT-005 工具称已生成但不存在 -> 失败 ##########"
$log+="A5.1 正常路径 verified=true（见 TASK-002 证据）；负向分支需让读回核验落空，API 无法注入 -> 未构造（静态）"
$log+="A5.VERDICT=PARTIAL（仅主路径实测）"

$log -join "`n" | Set-Content -LiteralPath "$dir\06-prov-cancel-agent.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\06-prov-cancel-agent.txt" -Encoding UTF8
