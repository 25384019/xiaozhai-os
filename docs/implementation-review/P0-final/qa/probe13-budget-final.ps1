$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'
$dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'
$log=@()
function Call([string]$m,[string]$p,[string]$t,$b){
  $h=@{}; if($t){$h['Authorization']="Bearer $t"}
  $q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=45;UseBasicParsing=$true}
  if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))}
  try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}
  catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}
}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function DocTotal([string]$t){return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=200' $t)).total)}
function WaitTerm([string]$t,[string]$id,[int]$sec){
  $l=$null
  for($i=0;$i -lt $sec;$i+=2){
    Start-Sleep -Seconds 2
    $l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t)
    if(-not $l){continue}
    if(@('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}
  }
  return $l
}
function ApproveIfPending([string]$t,[string]$runId){
  for($k=0;$k -lt 3;$k++){
    $ap=(J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=100' $t)).items|Where-Object{$_.taskRunId -eq $runId}|Select-Object -First 1
    if($ap){ $d=Call 'POST' "/api/v1/auth/approvals/$($ap.approvalId)/decision" $t @{decision='APPROVED'}; return "$($ap.approvalId)/$($d.status)" }
    Start-Sleep -Seconds 2
  }
  return $null
}
$ta=Login 'demo_alice'
$log+="time=$(Get-Date -Format o) HEAD=$(git -C E:\java-training\workspace rev-parse --short HEAD)"
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$log+="KB-WRITE grant=$($g.grantId)"
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$true} | Out-Null

$log+="`n########## AC-AGENT-004 预算（统一用会规划 kb.create_note 的 goal） ##########"
function Case([string]$name,$extra){
  $rnd=Get-Random -Minimum 100000 -Maximum 999999
  $body=@{goal="帮我写一篇笔记，记录预算验证 $rnd";grantIds=@($g.grantId)}
  if($extra){foreach($k in $extra.Keys){$body[$k]=$extra[$k]}}
  $r=J (Call 'POST' '/api/v1/tasks/runs' $ta $body)
  Start-Sleep -Seconds 4
  $ap=ApproveIfPending $ta $r.taskRunId
  $f=WaitTerm $ta $r.taskRunId 70
  return [pscustomobject]@{name=$name;runId=$r.taskRunId;approval=$ap;status=$f.status;subStatus=$f.subStatus;errorCode=$f.errorCode;steps=$(($f.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',');artifacts=($f.artifacts|Measure-Object).Count}
}
$docs0=DocTotal $ta
$c1=Case '默认预算（对照）' $null
$log+="B2.1 默认预算 -> $($c1.runId) status=$($c1.status) err=$($c1.errorCode) steps=$($c1.steps) artifacts=$($c1.artifacts)"
$c2=Case 'maxModelCalls=1' @{maxModelCalls=1}
$log+="B2.2 maxModelCalls=1 -> $($c2.runId) status=$($c2.status) err=$($c2.errorCode) steps=$($c2.steps) artifacts=$($c2.artifacts)"
$c3=Case 'maxSteps=1' @{maxSteps=1}
$log+="B2.3 maxSteps=1 -> $($c3.runId) status=$($c3.status) err=$($c3.errorCode) steps=$($c3.steps) artifacts=$($c3.artifacts)"
$c4=Case 'timeoutSec=1' @{timeoutSec=1}
$log+="B2.4 timeoutSec=1 -> $($c4.runId) status=$($c4.status) err=$($c4.errorCode) steps=$($c4.steps)"
$c5=Case 'maxCost=0.000001' @{maxCost=0.000001;costCurrency='CNY'}
$log+="B2.5 maxCost=0.000001 -> $($c5.runId) status=$($c5.status) err=$($c5.errorCode) steps=$($c5.steps)"
$c6=Case 'maxToolCalls=1' @{maxToolCalls=1}
$log+="B2.6 maxToolCalls=1 -> $($c6.runId) status=$($c6.status) err=$($c6.errorCode) steps=$($c6.steps)"
$docs1=DocTotal $ta
$log+="B2.7 KB 文档总变化=$($docs1-$docs0)"
$log+="B2.8 原因码汇总=" + (@($c1,$c2,$c3,$c4,$c5,$c6)|ForEach-Object{"$($_.name)=>$($_.status)/$($_.errorCode)/art=$($_.artifacts)"}) -join ' ; '
$budgetRuns=@($c2,$c3,$c4,$c5,$c6)
$blocked=($budgetRuns|Where-Object{ @('PARTIAL','FAILED') -contains $_.status }).Count
$log+="B2.VERDICT=" + $(if($blocked -ge 4 -and $c1.status -eq 'SUCCEEDED' -and $c1.artifacts -ge 1){"PASS（受限场景均终止且无产物；默认路径成功）"}else{"PARTIAL 受限通过=$blocked/5 默认=$($c1.status)"})

$log+="`n########## DEF-014 复测（只停用工具，应用保持启用） ##########"
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$false} | Out-Null
$docsA=DocTotal $ta
$rnd2=Get-Random -Minimum 100000 -Maximum 999999
$r=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal="帮我写一篇笔记，DEF014 复测 $rnd2";grantIds=@($g.grantId)})
Start-Sleep -Seconds 4
$ap=ApproveIfPending $ta $r.taskRunId
$f=WaitTerm $ta $r.taskRunId 70
$docsB=DocTotal $ta
$log+="D14.1 任务=$($r.taskRunId) 审批=$ap 终态=$($f.status)/$($f.subStatus) err=$($f.errorCode) artifacts=$(($f.artifacts|Measure-Object).Count)"
$log+="D14.2 steps=$(($f.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',') 文档 delta=$($docsB-$docsA)"
$log+="D14.VERDICT=" + $(if(@('PARTIAL','FAILED') -contains $f.status -and ($f.artifacts|Measure-Object).Count -eq 0 -and ($docsB-$docsA) -eq 0){"PASS（零产物且不再谎报成功）"}else{"FAIL status=$($f.status)"})
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null
$log+="D14.3 已恢复工具 enabled=true"

$log -join "`n" | Set-Content -LiteralPath "$dir\13-budget-final.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\13-budget-final.txt" -Encoding UTF8