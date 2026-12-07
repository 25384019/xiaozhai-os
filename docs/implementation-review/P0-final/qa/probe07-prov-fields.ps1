$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){$h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 600){$b=$b.Substring(0,600)+'...'};return "[$($r.status)] $b"}
$ta=Login 'demo_alice';$tb=Login 'demo_bob';$rnd=Get-Random -Minimum 10000 -Maximum 99999
$log+="TOKENS $($ta.Length)/$($tb.Length) time=$(Get-Date -Format o)"

# PROV-003 正确字段
$log+="`n########## AC-PROV-003 生成中切换模型（providerId/model 正确字段） ##########"
$pa=J (Call 'POST' '/api/v1/providers' $ta @{name="QA7A-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa7-model-A-$rnd";isMock=$true})
$pb=J (Call 'POST' '/api/v1/providers' $ta @{name="QA7B-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa7-model-B-$rnd";isMock=$true})
$log+="P3.1 A=$($pa.providerId)/$($pa.defaultModel) B=$($pb.providerId)/$($pb.defaultModel) 初始status=$($pa.status)/$($pb.status)"
Call 'POST' "/api/v1/providers/$($pa.providerId)/probe" $ta @{} | Out-Null
Call 'POST' "/api/v1/providers/$($pb.providerId)/probe" $ta @{} | Out-Null
$se=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='PROV3 正确字段';mode='QA';boundKbIds=@()})
$pt=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{providerId=$pa.providerId;model=$pa.defaultModel}
$log+="P3.2 PATCH 会话->A -> $(S $pt)"
$m1=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 A 第一条'})
Start-Sleep -Seconds 3
$f1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$pt2=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{providerId=$pb.providerId;model=$pb.defaultModel}
$log+="P3.3 PATCH 会话->B -> $(S $pt2)"
$m2=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 B 第二条'})
Start-Sleep -Seconds 3
$f2=J (Call 'GET' "/api/v1/chat/messages/$($m2.messageId)" $ta)
$r1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
$log+="P3.4 msg1 初始 snapshot="+($f1.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3.5 msg2 snapshot="+($f2.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3.6 重读 msg1="+($r1.modelSnapshot|ConvertTo-Json -Compress)
$log+="P3.7 msg1 未被改写=$($r1.modelSnapshot.model -eq $f1.modelSnapshot.model) 两消息模型不同=$($r1.modelSnapshot.model -ne $f2.modelSnapshot.model)"
$log+="P3.VERDICT="+$(if($pt.status -eq 200 -and $pt2.status -eq 200 -and $r1.modelSnapshot.model -eq $f1.modelSnapshot.model -and $r1.modelSnapshot.model -ne $f2.modelSnapshot.model){"PASS"}else{"PARTIAL"})

# PROV-001 删除凭据后新请求不可用（正确字段）
$log+="`n########## AC-PROV-001b 删除凭据后新请求不能使用 ##########"
$pc=J (Call 'POST' '/api/v1/providers' $ta @{name="QA7DEL-$rnd";baseUrl='http://93.184.216.34';apiKey='sk-QA7-LEAK-99887766';defaultModel='gpt-4o-mini';isMock=$false})
$log+="P1b.1 建供应商=$($pc.providerId) maskedKey=$($pc.maskedKey) 含明文=$((Call 'GET' '/api/v1/providers' $ta).body -match 'sk-QA7-LEAK-99887766')"
$del=Call 'DELETE' "/api/v1/providers/$($pc.providerId)" $ta
$after=(J (Call 'GET' '/api/v1/providers' $ta)).items|Where-Object{$_.providerId -eq $pc.providerId}
$se2=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='PROV1b 删除后';mode='QA';boundKbIds=@()})
$ps=Call 'PATCH' "/api/v1/chat/sessions/$($se2.sessionId)" $ta @{providerId=$pc.providerId;model='gpt-4o-mini'}
$msg=Call 'POST' "/api/v1/chat/sessions/$($se2.sessionId)/messages" $ta @{content='用已删除凭据提问'}
$log+="P1b.2 删除=$($del.status) 删除后status=$($after.status)"
$log+="P1b.3 PATCH 指定已删除凭据 -> $(S $ps)"
$log+="P1b.4 发消息 -> $(S $msg)"
$log+="P1b.VERDICT="+$(if($after.status -eq 'DISABLED' -and ($ps.status -eq 409 -or $msg.status -eq 409)){"PASS"}else{"PARTIAL"})

$log -join "`n" | Set-Content -LiteralPath "$dir\07-prov-correct-fields.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\07-prov-correct-fields.txt" -Encoding UTF8