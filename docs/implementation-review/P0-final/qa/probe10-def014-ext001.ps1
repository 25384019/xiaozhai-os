$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){$h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 800){$b=$b.Substring(0,800)+'...'};return "[$($r.status)] $b"}
function DocTotal([string]$t){return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=100' $t)).total)}
function WaitSub([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and ($l.subStatus -eq 'WAITING_APPROVAL' -or $l.subStatus -eq 'WAITING_CLARIFICATION')){break};if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function WaitTerm([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function RunFlow([string]$token,[string]$goal){
  $docsB=DocTotal $token
  $g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $token)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
  $mk=J (Call 'POST' '/api/v1/tasks/runs' $token @{goal=$goal;grantIds=@($g.grantId)})
  $st=WaitSub $token $mk.taskRunId 40
  $ap=(J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $token)).items|Where-Object{$_.taskRunId -eq $mk.taskRunId}|Select-Object -First 1
  $apr=$null
  if($ap){ $d=Call 'POST' "/api/v1/auth/approvals/$($ap.approvalId)/decision" $token @{decision='APPROVED'}; $apr="$($ap.approvalId)/$($d.status)" }
  $fin=WaitTerm $token $mk.taskRunId 40
  $docsA=DocTotal $token
  return [pscustomobject]@{runId=$mk.taskRunId;waitStatus=$st.status;waitSub=$st.subStatus;approval=$apr;final=$fin;docsBefore=$docsB;docsAfter=$docsA;steps=$(($fin.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',')}
}
$ta=Login 'demo_alice';$rnd=Get-Random -Minimum 10000 -Maximum 99999
$log+="TOKEN=$($ta.Length) time=$(Get-Date -Format o) HEAD=$(git -C E:\java-training\workspace rev-parse --short HEAD)"

# DEF-014: 全跳过
$log+="`n########## DEF-014 全跳过是否仍报 SUCCEEDED（HEAD 6004f14） ##########"
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$false} | Out-Null
$r=RunFlow $ta "帮我写一篇笔记：DEF014 全跳过 $rnd"
$log+="D14.1 任务=$($r.runId) 等待态=$($r.waitStatus)/$($r.waitSub) 审批=$($r.approval)"
$log+="D14.2 终态=$($r.final.status)/$($r.final.subStatus) artifacts=$(($r.final.artifacts|Measure-Object).Count) 文档delta=$($r.docsAfter-$r.docsBefore)"
$log+="D14.3 steps=$($r.steps)"
$log+="D14.VERDICT="+$(if($r.final.status -eq 'SUCCEEDED' -and ($r.final.artifacts|Measure-Object).Count -eq 0){"FAIL（零产物报成功）"}elseif(@('PARTIAL','FAILED') -contains $r.final.status){"PASS（已降级）"}else{"需人工判读 status=$($r.final.status)/$($r.final.subStatus)"})
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null

# EXT-001: 应用停用
$log+="`n########## AC-EXT-001 停用知识库应用是否拦截工具写入（HEAD 6004f14） ##########"
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$true} | Out-Null
$off=Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$false}
$apps=(J (Call 'GET' '/api/v1/workspace/apps' $ta)).items|Where-Object{$_.appKey -eq 'kb'}
$tool=(J (Call 'GET' '/api/v1/extensions/tools' $ta)).items|Where-Object{$_.toolKey -eq 'kb.create_note'}
$log+="E1.1 停用 kb 应用 -> $($off.status) apps.kb.enabled=$($apps.enabled) tool.enabled=$($tool.enabled)"
$r2=RunFlow $ta "帮我写一篇笔记：EXT001 应用停用 $rnd"
$log+="E1.2 任务=$($r2.runId) 等待态=$($r2.waitStatus)/$($r2.waitSub) 审批=$($r2.approval)"
$log+="E1.3 终态=$($r2.final.status) artifacts=$(($r2.final.artifacts|Measure-Object).Count) 文档 delta=$($r2.docsAfter-$r2.docsBefore) steps=$($r2.steps)"
$log+="E1.VERDICT="+$(if(($r2.docsAfter-$r2.docsBefore) -eq 0){"PASS（零写入）"}else{"FAIL（应用停用仍写入 delta=$($r2.docsAfter-$r2.docsBefore)）"})
Call 'PATCH' '/api/v1/workspace/apps/kb' $ta @{enabled=$true} | Out-Null

# 对照：应用启用 + 工具启用 -> 应成功写入
$log+="`n########## 对照组：应用启用 + 工具启用 -> 成功写入 ##########"
$r3=RunFlow $ta "帮我写一篇笔记：对照组 $rnd"
$log+="C1.1 任务=$($r3.runId) 终态=$($r3.final.status) artifacts=$(($r3.final.artifacts|Measure-Object).Count) 文档 delta=$($r3.docsAfter-$r3.docsBefore) steps=$($r3.steps)"
$log+="C1.VERDICT="+$(if($r3.final.status -eq 'SUCCEEDED' -and ($r3.final.artifacts|Measure-Object).Count -ge 1 -and ($r3.docsAfter-$r3.docsBefore) -ge 1){"PASS（正常成功）"}else{"PARTIAL/FAIL"})

$log -join "`n" | Set-Content -LiteralPath "$dir\10-def014-ext001.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\10-def014-ext001.txt" -Encoding UTF8