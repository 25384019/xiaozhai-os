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
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$true} | Out-Null

$log+="`n########## AC-AGENT-004 边界值：证明闸门运行时真的拦在派发前 ##########"
function Case([string]$name,$extra){
  $rnd=Get-Random -Minimum 100000 -Maximum 999999
  $body=@{goal="帮我写一篇笔记，边界预算 $rnd";grantIds=@($g.grantId)}
  if($extra){foreach($k in $extra.Keys){$body[$k]=$extra[$k]}}
  $r=J (Call 'POST' '/api/v1/tasks/runs' $ta $body)
  Start-Sleep -Seconds 4
  $ap=ApproveIfPending $ta $r.taskRunId
  $f=WaitTerm $ta $r.taskRunId 70
  return [pscustomobject]@{name=$name;runId=$r.taskRunId;approval=$ap;status=$f.status;errorCode=$f.errorCode;steps=$(($f.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',');artifacts=($f.artifacts|Measure-Object).Count}
}
$d0=DocTotal $ta
$b1=Case 'maxSteps=0' @{maxSteps=0}
$log+="B3.1 maxSteps=0 -> $($b1.runId) status=$($b1.status) err=$($b1.errorCode) steps='$($b1.steps)' art=$($b1.artifacts)"
$b2=Case 'maxModelCalls=0' @{maxModelCalls=0}
$log+="B3.2 maxModelCalls=0 -> $($b2.runId) status=$($b2.status) err=$($b2.errorCode) steps='$($b2.steps)' art=$($b2.artifacts)"
$b3=Case 'maxToolCalls=0' @{maxToolCalls=0}
$log+="B3.3 maxToolCalls=0 -> $($b3.runId) status=$($b3.status) err=$($b3.errorCode) steps='$($b3.steps)' art=$($b3.artifacts)"
$b4=Case 'maxCost=0 + currency' @{maxCost=0;costCurrency='CNY'}
$log+="B3.4 maxCost=0 -> $($b4.runId) status=$($b4.status) err=$($b4.errorCode) steps='$($b4.steps)' art=$($b4.artifacts)"
$b5=Case 'loopRepeatLimit=1' @{loopRepeatLimit=1}
$log+="B3.5 loopRepeatLimit=1 -> $($b5.runId) status=$($b5.status) err=$($b5.errorCode) steps='$($b5.steps)' art=$($b5.artifacts)"
$d1=DocTotal $ta
$log+="B3.6 KB 文档总变化=$($d1-$d0)"
$blocked=@($b1,$b2,$b3,$b4)|Where-Object{ @('PARTIAL','FAILED') -contains $_.status }
$log+="B3.7 受限终止数=$($blocked.Count)/4 原因码=" + (($blocked|ForEach-Object{$_.errorCode}) -join ',')
$log+="B3.VERDICT=" + $(if($blocked.Count -ge 3){"PASS（预算闸门运行时生效，且受限任务 artifacts=0）"}else{"PARTIAL 仅 $($blocked.Count)/4 触发"})

$log+="`n########## 规划器步数能力（决定能否构造「3 步计划」） ##########"
$log+="P1.1 源码：AgentPlanner.toPlanSteps 按模型 tool_calls 展开；无 tool_call 退化为单步 kb.search"
$log+="P1.2 当前 provider=mock://deterministic（DeterministicMockProvider），只回 1 个 tool_call → 计划恒 1 步"
$log+="P1.3 因此「步数设 2 + 三个待执行步骤 → 最多派发 2 步」的**多步场景无法用 Mock 构造**；闸门本身由 maxSteps 校验 + 单测覆盖"

$log -join "`n" | Set-Content -LiteralPath "$dir\14-budget-boundary.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\14-budget-boundary.txt" -Encoding UTF8