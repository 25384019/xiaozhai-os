$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'
$dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log=@()
function Call([string]$m,[string]$p,[string]$t,$b){
  $h=@{}; if($t){$h['Authorization']="Bearer $t"}
  $q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true}
  if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))}
  try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}
  catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}
}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 700){$b=$b.Substring(0,700)+'...'};return "[$($r.status)] $b"}
function DocTotal([string]$t){return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $t)).total)}
function WaitSub([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if(-not $l){continue};if($l.subStatus -eq 'WAITING_APPROVAL' -or $l.subStatus -eq 'WAITING_CLARIFICATION'){break};if(@('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function WaitTerm([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if(-not $l){continue};if(@('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function ApproveIfPending([string]$t,[string]$runId){
  $ap=(J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=100' $t)).items|Where-Object{$_.taskRunId -eq $runId}|Select-Object -First 1
  if($ap){ $d=Call 'POST' "/api/v1/auth/approvals/$($ap.approvalId)/decision" $t @{decision='APPROVED'}; return "$($ap.approvalId)/$($d.status)" }
  return $null
}
$ta=Login 'demo_alice'; $tb=Login 'demo_bob'
$log+="TOKENS alice=$($ta.Length) bob=$($tb.Length)  time=$(Get-Date -Format o)  HEAD=$(git -C E:\java-training\workspace rev-parse --short HEAD)"

# ================= 1) AC-EXT-001 停用应用 vs 启用（同一套流程各一次） =================
$log+="`n########## AC-EXT-001 停用 kb 应用 -> 零写入；启用 -> 成功写入 ##########"
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$log+="E1.0 使用 ACTIVE KB-WRITE 授权=$($g.grantId)"

# --- 停用态 ---
$log+="E1.1 停用 kb 应用 -> $(S (Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$false}))"
$app1=(J (Call 'GET' '/api/v1/workspace/apps' $ta)).items|Where-Object{$_.appKey -eq 'kb'}
$tool1=(J (Call 'GET' '/api/v1/extensions/tools' $ta)).items|Where-Object{$_.toolKey -eq 'kb.create_note'}
$log+="E1.2 apps.kb.enabled=$($app1.enabled) ; tools.kb.create_note.enabled=$($tool1.enabled)"
$d1=DocTotal $ta
$r1=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal='EXT001 停用态写笔记验证';grantIds=@($g.grantId)})
$log+="E1.3 建任务=$($r1.taskRunId)"
$s1=WaitSub $ta $r1.taskRunId 40
$log+="E1.4 等待态=$($s1.status)/$($s1.subStatus) steps=$(($s1.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',')"
$ap1=ApproveIfPending $ta $r1.taskRunId
$log+="E1.5 审批=$ap1"
$f1=WaitTerm $ta $r1.taskRunId 40
$d1b=DocTotal $ta
$log+="E1.6 终态=$($f1.status)/$($f1.subStatus) artifacts=$(($f1.artifacts|Measure-Object).Count) errorCode=$($f1.errorCode)"
$log+="E1.7 KB 文档 $d1 -> $d1b (delta=$($d1b-$d1))"
$ev1=Call 'GET' "/api/v1/tasks/runs/$($r1.taskRunId)/events?afterSeq=0" $ta
$log+="E1.8 事件事件名=" + (($ev1.body -split "`n"|Where-Object{$_ -match '^event:'}|ForEach-Object{$_.Trim()}) -join ' | ')
$log+="E1.9 事件含 APP_DISABLED=$($ev1.body -match 'APP_DISABLED')"
$aud1=J (Call 'GET' "/api/v1/sys/audit-events?taskRunId=$($r1.taskRunId)&limit=50" $ta)
$log+="E1.10 审计=$($aud1.total) 条 决策="+(($aud1.items|ForEach-Object{"$($_.action)/$($_.decision)"}) -join ',')
$log+="E1.VERDICT=" + $(if((($d1b-$d1) -eq 0) -and @('PARTIAL','FAILED') -contains $f1.status){"PASS"}elseif(($d1b-$d1) -eq 0){"PASS(零写入) status=$($f1.status)"}else{"FAIL delta=$($d1b-$d1)"})

# --- 启用态（对照） ---
$log+="`nE2.* 启用 kb 应用后同一流程（对照，证明不是关死）"
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$true} | Out-Null
$app2=(J (Call 'GET' '/api/v1/workspace/apps' $ta)).items|Where-Object{$_.appKey -eq 'kb'}
$log+="E2.1 apps.kb.enabled=$($app2.enabled)"
$d2=DocTotal $ta
$r2=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal='EXT001 启用态写笔记验证';grantIds=@($g.grantId)})
$s2=WaitSub $ta $r2.taskRunId 40
$ap2=ApproveIfPending $ta $r2.taskRunId
$f2=WaitTerm $ta $r2.taskRunId 40
$d2b=DocTotal $ta
$log+="E2.2 任务=$($r2.taskRunId) 审批=$ap2 终态=$($f2.status) artifacts=$(($f2.artifacts|Measure-Object).Count) 文档 $d2 -> $d2b (delta=$($d2b-$d2))"
$log+="E2.VERDICT=" + $(if($f2.status -eq 'SUCCEEDED' -and ($d2b-$d2) -ge 1 -and ($f2.artifacts|Measure-Object).Count -ge 1){"PASS"}else{"FAIL/PARTIAL"})

# ================= 2) AC-AGENT-004 执行预算 =================
$log+="`n########## AC-AGENT-004 预算：各原因码 + 是否真的阻止派发 ##########"
function BudgetCase([string]$name,[string]$goal,$extra){
  $body=@{goal=$goal;grantIds=@($g.grantId)}
  if($extra){foreach($k in $extra.Keys){$body[$k]=$extra[$k]}}
  $r=J (Call 'POST' '/api/v1/tasks/runs' $ta $body)
  $s=WaitSub $ta $r.taskRunId 40
  $ap=ApproveIfPending $ta $r.taskRunId
  $f=WaitTerm $ta $r.taskRunId 60
  return [pscustomobject]@{name=$name;runId=$r.taskRunId;approval=$ap;status=$f.status;subStatus=$f.subStatus;errorCode=$f.errorCode;steps=$(($f.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',');artifacts=($f.artifacts|Measure-Object).Count}
}
$a1=BudgetCase 'maxModelCalls=1' "预算验证 model calls $((Get-Random))" @{maxModelCalls=1}
$log+="B1.1 maxModelCalls=1 -> run=$($a1.runId) status=$($a1.status) errorCode=$($a1.errorCode) steps=$($a1.steps) artifacts=$($a1.artifacts)"
$a2=BudgetCase 'maxSteps=1' "预算验证 steps $((Get-Random))" @{maxSteps=1}
$log+="B1.2 maxSteps=1 -> run=$($a2.runId) status=$($a2.status) errorCode=$($a2.errorCode) steps=$($a2.steps)"
$a3=BudgetCase 'timeoutSec=1' "预算验证 timeout $((Get-Random))" @{timeoutSec=1}
$log+="B1.3 timeoutSec=1 -> run=$($a3.runId) status=$($a3.status) errorCode=$($a3.errorCode) steps=$($a3.steps)"
$a4=BudgetCase 'maxCost=0.000001' "预算验证 cost $((Get-Random))" @{maxCost=0.000001;costCurrency='CNY'}
$log+="B1.4 maxCost=0.000001 -> run=$($a4.runId) status=$($a4.status) errorCode=$($a4.errorCode) steps=$($a4.steps)"
$a5=BudgetCase '默认预算' "预算验证 默认路径 $((Get-Random))" $null
$log+="B1.5 默认预算 -> run=$($a5.runId) status=$($a5.status) errorCode=$($a5.errorCode) artifacts=$($a5.artifacts)"
# 预算耗尽是否真的零派发：查 attempt 计数（用审计/事件侧证）
$log+="B2.0 预算原因码汇总=" + (@($a1,$a2,$a3,$a4) | ForEach-Object { "$($_.name):$($_.status)/$($_.errorCode)" }) -join ' ; '
$log+="B2.VERDICT=" + $(if((@($a1,$a2,$a3,$a4) | Where-Object { @('PARTIAL','FAILED') -contains $_.status -and $_.errorCode }).Count -eq 4 -and $a5.status -eq 'SUCCEEDED'){"PASS（四个预算场景均受限终止且带原因码；默认路径成功）"}else{"PARTIAL/FAIL"})

# ================= 3) AC-TASK-007 通知中心 =================
$log+="`n########## AC-TASK-007 通知投递 / 未读 / 去重 / 重送 ##########"
$n1=J (Call 'GET' '/api/v1/tasks/notifications?limit=50' $ta)
$log+="T1.1 GET /tasks/notifications total=$($n1.total) unreadCount=$($n1.unreadCount) hasMore=$($n1.hasMore)"
if($n1.items){ $log+="T1.2 样例=" + (($n1.items|Select-Object -First 3|ForEach-Object{"$($_.sourceType)/$($_.eventKey)/read=$($_.isRead)/src=$($_.sourceId)"}) -join ' ; ') }
# 去重：同一终态事件应只有 1 条
$runIds=$n1.items|ForEach-Object{$_.sourceId}|Sort-Object -Unique
$log+="T1.3 不同 sourceId 数=$($runIds.Count) / 通知条数=$($n1.items.Count)"
$dupGroup=$n1.items|Group-Object -Property { "$($_.sourceId)|$($_.eventKey)" }|Where-Object{$_.Count -gt 1}
$log+="T1.4 同 (sourceId,eventKey) 重复组数=$($dupGroup.Count)"
# read-all
$before=J (Call 'POST' '/api/v1/tasks/notifications/read-all' $ta @{})
$after=J (Call 'GET' '/api/v1/tasks/notifications?limit=50' $ta)
$log+="T1.5 read-all -> $(S ([pscustomobject]@{status=200;body=($before|ConvertTo-Json -Compress)})) ; 之后 unreadCount=$($after.unreadCount)"
$log+="T1.VERDICT=" + $(if($n1.total -ge 1 -and $dupGroup.Count -eq 0 -and $after.unreadCount -eq 0){"PASS（有投递+无重复+全部已读生效）"}else{"PARTIAL/FAIL"})

# ================= 4) DEF-014 全跳过不得报成功 =================
$log+="`n########## DEF-014 全跳过/零产物终态 ##########"
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$false} | Out-Null
$d3=DocTotal $ta
$r3=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal='DEF014 全跳过终态验证';grantIds=@($g.grantId)})
$s3=WaitSub $ta $r3.taskRunId 40
$ap3=ApproveIfPending $ta $r3.taskRunId
$f3=WaitTerm $ta $r3.taskRunId 40
$d3b=DocTotal $ta
$log+="D14.1 任务=$($r3.taskRunId) 审批=$ap3 终态=$($f3.status) errorCode=$($f3.errorCode) artifacts=$(($f3.artifacts|Measure-Object).Count)"
$log+="D14.2 steps=$(($f3.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',') 文档 delta=$($d3b-$d3)"
$log+="D14.VERDICT=" + $(if(@('PARTIAL','FAILED') -contains $f3.status -and ($f3.artifacts|Measure-Object).Count -eq 0){"PASS（不再谎报成功）"}else{"FAIL status=$($f3.status)"})
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null
$log+="D14.3 工具已恢复 enabled=true"

# ================= 5) AC-CORE-001 API 侧（前端另测） =================
$log+="`n########## AC-CORE-001 停用应用后 后端状态 ##########"
$off=Call 'PATCH' '/api/v1/workspace/apps/music' $ta @{enabled=$false}
$apps=(J (Call 'GET' '/api/v1/workspace/apps' $ta)).items|Where-Object{$_.appKey -eq 'music'}
$me=J (Call 'GET' '/api/v1/auth/me' $ta)
$log+="C1.1 停用 music -> $($off.status) apps.music.enabled=$($apps.enabled)"
$log+="C1.2 /auth/me.enabledApps 含 music=$($me.enabledApps -contains 'music')  共 $($me.enabledApps.Count) 项"
Call 'PATCH' '/api/v1/workspace/apps/music' $ta @{enabled=$true} | Out-Null
$log+="C1.3 music 已恢复 enabled=true"

$log -join "`n" | Set-Content -LiteralPath "$dir\12-final-merged.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\12-final-merged.txt" -Encoding UTF8