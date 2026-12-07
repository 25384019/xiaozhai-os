$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){$h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 700){$b=$b.Substring(0,700)+'...'};return "[$($r.status)] $b"}
$ta=Login 'demo_alice';$tb=Login 'demo_bob'
$log+="TOKENS $($ta.Length)/$($tb.Length) time=$(Get-Date -Format o)"

# TASK-001 正确口径
$log+="`n########## AC-TASK-001 同名待办与 AI 任务独立（正确口径） ##########"
$rnd=Get-Random -Minimum 10000 -Maximum 99999
$title='同名QA-'+$rnd
$tdj=J (Call 'POST' '/api/v1/tasks/todos' $ta @{title=$title;notes='普通待办'})
$log+="T1.1 待办=$($tdj.todoId)"
$runsBefore=(J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$ar=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal="整理资料：$title";grantIds=@($g.grantId)})
$log+="T1.2 AI任务=$($ar.taskRunId) 独立=$($tdj.todoId -ne $ar.taskRunId)"
$runsAfterCreate=(J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$dn=Call 'PATCH' "/api/v1/tasks/todos/$($tdj.todoId)" $ta @{status='DONE'}
$runsAfterDone=(J (Call 'GET' '/api/v1/tasks/runs?limit=200' $ta)).total
$runDetail=J (Call 'GET' "/api/v1/tasks/runs/$($ar.taskRunId)" $ta)
$log+="T1.3 勾选 DONE -> $($dn.status)；task_run 数 创建后=$runsAfterCreate 完成后=$runsAfterDone diff=$($runsAfterDone-$runsAfterCreate)"
$log+="T1.4 AI任务状态=$($runDetail.status)/$($runDetail.subStatus)（不应被待办完成影响）"
$log+="T1.VERDICT="+$(if($tdj.todoId -and $ar.taskRunId -and ($tdj.todoId -ne $ar.taskRunId) -and ($runsAfterDone-$runsAfterCreate) -eq 0 -and $runDetail.taskRunId -eq $ar.taskRunId){"PASS"}else{"PARTIAL"})

# AUTH-001
$log+="`n########## AC-AUTH-001 退出后旧 token 失效；响应无密码原文 ##########"
$t1=Login 'demo_alice'
$before=Call 'GET' '/api/v1/files?limit=2' $t1
$out=Call 'POST' '/api/v1/auth/logout' $t1 @{}
$after=Call 'GET' '/api/v1/files?limit=2' $t1
$loginResp=Call 'POST' '/api/v1/auth/login' $null @{username='demo_alice';password='Password123!'}
$lj=J $loginResp
$log+="A1.1 退出前 GET files=$($before.status) logout=$($out.status) 退出后 GET files=$($after.status)"
$log+="A1.2 登录响应键="+(($lj.PSObject.Properties.Name)-join ',')+" 含password=$($loginResp.body -match 'password')"
$log+="A1.VERDICT="+$(if($before.status -eq 200 -and $after.status -eq 401 -and -not($loginResp.body -match 'password')){"PASS"}else{"FAIL"})

# AUTH-002
$log+="`n########## AC-AUTH-002 跨账户文档/文件/任务/记忆全拒 ##########"
$af=(J (Call 'GET' '/api/v1/files?limit=10' $ta)).items
$ad=(J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=10' $ta)).items
$ar2=(J (Call 'GET' '/api/v1/tasks/runs?limit=10' $ta)).items
$am=(J (Call 'GET' '/api/v1/memories?limit=10' $ta)).items
$log+="A2.1 alice 资源数 files=$($af.Count) docs=$($ad.Count) runs=$($ar2.Count) mem=$($am.Count)"
$chk=@()
if($af.Count -gt 0){$chk+="bob下载file=$((Call 'GET' "/api/v1/files/$($af[0].fileId)/content" $tb).status)";$chk+="bob删file=$((Call 'DELETE' "/api/v1/files/$($af[0].fileId)" $tb).status)"}
if($ad.Count -gt 0){$chk+="bob读doc=$((Call 'GET' "/api/v1/kb/documents/$($ad[0].docId)" $tb).status)";$chk+="bob删doc=$((Call 'DELETE' "/api/v1/kb/documents/$($ad[0].docId)" $tb).status)"}
if($ar2.Count -gt 0){$chk+="bob读run=$((Call 'GET' "/api/v1/tasks/runs/$($ar2[0].taskRunId)" $tb).status)";$chk+="bob取消run=$((Call 'POST' "/api/v1/tasks/runs/$($ar2[0].taskRunId)/cancel" $tb @{}).status)"}
if($am.Count -gt 0){$chk+="bob读mem=$((Call 'GET' "/api/v1/memories/$($am[0].memoryId)" $tb).status)";$chk+="bob patch mem(带version)=$((Call 'PATCH' "/api/v1/memories/$($am[0].memoryId)" $tb @{allowExternalSend=$true;expectedVersion=$am[0].version}).status)"}
$log+="A2.2 "+($chk -join ' ; ')
$log+="A2.VERDICT="+$(if(($chk|Where-Object{$_ -notmatch '=404'}).Count -eq 0){"PASS"}else{"PARTIAL"})

# PROV-001
$log+="`n########## AC-PROV-001 脱敏；删除凭据后不可用 ##########"
$pc=Call 'POST' '/api/v1/providers' $ta @{name='QA 脱敏供应商';baseUrl='http://93.184.216.34';apiKey='sk-QA-LEAK-1234567890';defaultModel='gpt-4o-mini';isMock=$false}
$pj=J $pc
$log+="P1.1 POST provider -> $(S $pc)"
$provId=$pj.providerId
if($provId){
 $lst=Call 'GET' '/api/v1/providers' $ta
 $item=(J $lst).items|Where-Object{$_.providerId -eq $provId}
 $log+="P1.2 列表明文泄露=$($lst.body -match 'sk-QA-LEAK-1234567890') maskedKey=$($item.maskedKey) apiKey字段=$([bool]($item.PSObject.Properties.Name -contains 'apiKey'))"
 $del=Call 'DELETE' "/api/v1/providers/$provId" $ta
 $after=(J (Call 'GET' '/api/v1/providers' $ta)).items|Where-Object{$_.providerId -eq $provId}
 $log+="P1.3 删除 -> $($del.status) 删除后 status=$($after.status)"
 $sess=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='PROV1 删除后';mode='QA';boundKbIds=@()})
 $ps=Call 'PATCH' "/api/v1/chat/sessions/$($sess.sessionId)" $ta @{activeProviderId=$provId;activeModel='gpt-4o-mini'}
 $msg=Call 'POST' "/api/v1/chat/sessions/$($sess.sessionId)/messages" $ta @{content='用已删除凭据提问'}
 $log+="P1.4 会话指定已删除凭据 -> PATCH=$($ps.status) 发消息=$($msg.status) $(if($msg.status -eq 409){'（409 正确拒绝）'})"
 $log+="P1.VERDICT="+$(if(-not($lst.body -match 'sk-QA-LEAK-1234567890') -and $item.maskedKey -match '\*\*\*' -and $after.status -eq 'DISABLED' -and $msg.status -eq 409){"PASS"}else{"PARTIAL"})
}

# PROV-002
$log+="`n########## AC-PROV-002 mock probe 能力与未知能力 ##########"
$provs=(J (Call 'GET' '/api/v1/providers' $ta)).items
$avail=$provs|Where-Object{$_.isMock -eq $true -and $_.status -eq 'AVAILABLE'}|Select-Object -First 1
if(-not $avail){$avail=$provs|Where-Object{$_.isMock -eq $true}|Select-Object -First 1}
$log+="P2.1 可用 mock provider=$($avail.providerId) status=$($avail.status)"
$pr=Call 'POST' "/api/v1/providers/$($avail.providerId)/probe" $ta @{}
$log+="P2.2 probe -> $(S $pr)"
$prj=J $pr
$log+="P2.3 能力快照="+(($prj.capabilities|ConvertTo-Json -Compress))
$log+="P2.4 三类错误(AUTH_FAILED/TIMEOUT/RATE_LIMITED) 无真实端点，未实测；未知能力不标 VERIFIED 由代码静态确认"

# PROV-003
$log+="`n########## AC-PROV-003 生成中切换模型，历史仍指向原模型 ##########"
$pa=J (Call 'POST' '/api/v1/providers' $ta @{name="QA-A-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa-mock-A-$rnd";isMock=$true})
$pb=J (Call 'POST' '/api/v1/providers' $ta @{name="QA-B-$rnd";baseUrl='mock://deterministic';apiKey='MOCK_NO_KEY';defaultModel="qa-mock-B-$rnd";isMock=$true})
$log+="P3.1 建两个 mock 供应商 A=$($pa.providerId)/$($pa.defaultModel) B=$($pb.providerId)/$($pb.defaultModel)"
if($pa.providerId -and $pb.providerId){
 $se=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='PROV3 模型切换';mode='QA';boundKbIds=@()})
 $pt=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{activeProviderId=$pa.providerId;activeModel=$pa.defaultModel}
 $m1=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 A 的第一条'})
 Start-Sleep -Seconds 3
 $full1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
 $pt2=Call 'PATCH' "/api/v1/chat/sessions/$($se.sessionId)" $ta @{activeProviderId=$pb.providerId;activeModel=$pb.defaultModel}
 $m2=J (Call 'POST' "/api/v1/chat/sessions/$($se.sessionId)/messages" $ta @{content='模型 B 的第二条'})
 Start-Sleep -Seconds 3
 $full2=J (Call 'GET' "/api/v1/chat/messages/$($m2.messageId)" $ta)
 $re1=J (Call 'GET' "/api/v1/chat/messages/$($m1.messageId)" $ta)
 $log+="P3.2 msg1 初始 snapshot="+($full1.modelSnapshot|ConvertTo-Json -Compress)
 $log+="P3.3 msg2 snapshot="+($full2.modelSnapshot|ConvertTo-Json -Compress)
 $log+="P3.4 重读 msg1 snapshot="+($re1.modelSnapshot|ConvertTo-Json -Compress)
 $unchanged=($re1.modelSnapshot.model -eq $full1.modelSnapshot.model)
 $log+="P3.5 msg1 模型标记未被改写=$unchanged  msg1.model=$($re1.modelSnapshot.model) msg2.model=$($full2.modelSnapshot.model)"
 $log+="P3.VERDICT="+$(if($pt.status -eq 200 -and $pt2.status -eq 200 -and $unchanged -and $re1.modelSnapshot.model -ne $full2.modelSnapshot.model){"PASS"}else{"PARTIAL"})
}

# MEM-001
$log+="`n########## AC-MEM-001 新会话注入 CONFIRMED 记忆 ##########"
$topic='qa.mem.'+$rnd
$mem=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=$topic;contentText="我偏好简洁回答-$rnd";scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$log+="M1.1 建 CONFIRMED 记忆=$($mem.memoryId) status=$($mem.status) v=$($mem.version)"
$se1=J (Call 'POST' '/api/v1/chat/sessions' $ta @{title='MEM001 新会话';mode='QA';boundKbIds=@()})
$cm=J (Call 'POST' "/api/v1/chat/sessions/$($se1.sessionId)/messages" $ta @{content='请按我的偏好回答'})
Start-Sleep -Seconds 3
$mf=J (Call 'GET' "/api/v1/chat/messages/$($cm.messageId)" $ta)
$log+="M1.2 新会话 memoryRefs=$(($mf.memoryRefs)-join ',') 含该记忆=$($mf.memoryRefs -contains $mem.memoryId)"
$log+="M1.3 删除会话接口 DELETE /chat/sessions/{id} -> $((Call 'DELETE' "/api/v1/chat/sessions/$($se1.sessionId)" $ta).status)（405=无删除能力）"
$log+="M1.VERDICT="+$(if($mf.memoryRefs -contains $mem.memoryId){"PARTIAL（注入✔，删除前提示无从实现）"}else{"FAIL"})

# MEM-003
$log+="`n########## AC-MEM-003 过期/他人记忆不进入；引用可查 ##########"
$exp=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=('qa.exp.'+$rnd);contentText="过期训练计划-$rnd";scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL';validTo='2020-01-01T00:00:00'})
$ce=J (Call 'POST' "/api/v1/chat/sessions/$($se1.sessionId)/messages" $ta @{content='我的过期计划是什么？'})
Start-Sleep -Seconds 3
$mfe=J (Call 'GET' "/api/v1/chat/messages/$($ce.messageId)" $ta)
$log+="M3.1 过期记忆=$($exp.memoryId) validTo=$($exp.validTo)；新消息 refs 含过期记忆=$($mfe.memoryRefs -contains $exp.memoryId)"
$seb=J (Call 'POST' '/api/v1/chat/sessions' $tb @{title='BOB 记忆隔离';mode='QA';boundKbIds=@()})
$cb=J (Call 'POST' "/api/v1/chat/sessions/$($seb.sessionId)/messages" $tb @{content='我有什么偏好？'})
Start-Sleep -Seconds 3
$mfb=J (Call 'GET' "/api/v1/chat/messages/$($cb.messageId)" $tb)
$log+="M3.2 bob refs=$(($mfb.memoryRefs)-join ',') 含 alice 记忆=$($mfb.memoryRefs -contains $mem.memoryId)"
$log+="M3.VERDICT="+$(if(-not($mfe.memoryRefs -contains $exp.memoryId) -and -not($mfb.memoryRefs -contains $mem.memoryId)){"PASS"}else{"FAIL"})

# MEM-004
$log+="`n########## AC-MEM-004 住杭州->搬到南京 当前值/历史 ##########"
$topic4='qa.city.'+$rnd
$old=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=$topic4;contentText='我住在杭州';scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$new=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=$topic4;contentText='我搬到南京了';scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$log+="M4.1 old=$($old.memoryId):$($old.status) new=$($new.memoryId):$($new.status)"
$cf=Call 'PATCH' "/api/v1/memories/$($new.memoryId)" $ta @{action='CONFIRM';expectedVersion=$new.version}
$log+="M4.2 CONFIRM 新值 -> $(S $cf)"
$cm4=J (Call 'POST' "/api/v1/chat/sessions/$($se1.sessionId)/messages" $ta @{content='我现在住哪里？'})
Start-Sleep -Seconds 3
$mf4=J (Call 'GET' "/api/v1/chat/messages/$($cm4.messageId)" $ta)
$all4=(J (Call 'GET' '/api/v1/memories?limit=100' $ta)).items|Where-Object{$_.topicKey -eq $topic4}
$log+="M4.3 提问 refs=$(($mf4.memoryRefs)-join ',') 含新=$($mf4.memoryRefs -contains $new.memoryId) 含旧=$($mf4.memoryRefs -contains $old.memoryId)"
$log+="M4.4 条目="+(($all4|ForEach-Object{"$($_.contentText):$($_.status):v$($_.version):to=$($_.validTo)"}) -join ' | ')
$oldAfter=$all4|Where-Object{$_.memoryId -eq $old.memoryId}
$log+="M4.VERDICT="+$(if($cf.status -eq 200 -and $mf4.memoryRefs -contains $new.memoryId -and $oldAfter.status -ne 'CONFIRMED'){"PASS"}else{"PARTIAL"})

# MEM-005
$log+="`n########## AC-MEM-005 撤回外发仍本地可读；新模型请求不带 ##########"
$m5=J (Call 'POST' '/api/v1/memories' $ta @{category='FACT';topicKey=('qa.ext.'+$rnd);contentText="外发开关验证-$rnd";scope='GLOBAL';confirmed=$true;statementType='USER_EXPLICIT';allowExternalSend=$true;sourceType='MANUAL'})
$f0=J (Call 'PATCH' "/api/v1/memories/$($m5.memoryId)" $ta @{allowExternalSend=$false;expectedVersion=$m5.version})
$lst5=(J (Call 'GET' '/api/v1/memories?limit=100' $ta)).items|Where-Object{$_.memoryId -eq $m5.memoryId}
$cm5=J (Call 'POST' "/api/v1/chat/sessions/$($se1.sessionId)/messages" $ta @{content='外发关闭后还会用我的记忆吗？'})
Start-Sleep -Seconds 3
$mf5=J (Call 'GET' "/api/v1/chat/messages/$($cm5.messageId)" $ta)
$t1n=J (Call 'PATCH' "/api/v1/memories/$($m5.memoryId)" $ta @{allowExternalSend=$true;expectedVersion=$f0.version})
$log+="M5.1 PATCH false -> status=$($f0.status) allowExternalSend=$($f0.allowExternalSend) 本地列表可读=$([bool]$lst5) status=$($lst5.status)"
$log+="M5.2 Mock 下提问 refs 含该记忆=$($mf5.memoryRefs -contains $m5.memoryId)（门禁仅对外部端点生效）"
$log+="M5.3 PATCH true -> $($t1n.status)"
$log+="M5.VERDICT=PARTIAL（本地可读✔；外部模型子句无真实凭据未测）"

# SYS-001
$log+="`n########## AC-SYS-001 配置读取/日志/导出不返回原值 ##########"
$provBody=(Call 'GET' '/api/v1/providers' $ta).body
$audBody=(Call 'GET' '/api/v1/sys/audit-events?limit=100' $ta).body
$log+="S1.1 providers 含明文密钥=$($provBody -match 'sk-QA-LEAK') 含 apiKey=$($provBody -match '\"apiKey\"')"
$log+="S1.2 audit 含 Password123=$($audBody -match 'Password123!') 含 sk-=$($audBody -match 'sk-') 含 token=$($audBody -match 'Bearer ')"
$log+="S1.3 系统配置读取接口: GET /sys/config -> $((Call 'GET' '/api/v1/sys/config' $ta).status)；数据导出接口探测 -> $((Call 'GET' '/api/v1/sys/export' $ta).status)"
$log+="S1.VERDICT=PARTIAL（脱敏✔；无配置读取/导出接口）"

$log -join "`n" | Set-Content -LiteralPath "$dir\05-auth-prov-mem-sys.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\05-auth-prov-mem-sys.txt" -Encoding UTF8
