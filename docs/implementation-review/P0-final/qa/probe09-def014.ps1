$ErrorActionPreference='Continue'
$base='http://127.0.0.1:8080'; $dir='E:\java-training\workspace\docs\implementation-review\P0-final\qa\evidence'; $log=@()
function Call([string]$m,[string]$p,[string]$t,$b){$h=@{};if($t){$h['Authorization']="Bearer $t"};$q=@{Uri="$base$p";Method=$m;Headers=$h;TimeoutSec=60;UseBasicParsing=$true};if($b -ne $null){$q['ContentType']='application/json; charset=utf-8';$q['Body']=[Text.Encoding]::UTF8.GetBytes(($b|ConvertTo-Json -Depth 12))};try{$r=Invoke-WebRequest @q;return [pscustomobject]@{status=[int]$r.StatusCode;body=$r.Content}}catch{if($_.Exception.Response){$c=[int]$_.Exception.Response.StatusCode;try{$sr=New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream());$x=$sr.ReadToEnd()}catch{$x=''};return [pscustomobject]@{status=$c;body=$x}};return [pscustomobject]@{status=-1;body=$_.Exception.Message}}}
function Login([string]$u){((Call 'POST' '/api/v1/auth/login' $null @{username=$u;password='Password123!'}).body|ConvertFrom-Json).accessToken}
function J($r){if(-not $r -or -not $r.body){return $null};try{return($r.body|ConvertFrom-Json)}catch{return $null}}
function S($r){$b=$r.body;if($b -and $b.Length -gt 800){$b=$b.Substring(0,800)+'...'};return "[$($r.status)] $b"}
function DocTotal([string]$t){return [int]((J (Call 'GET' '/api/v1/kb/documents?kbId=kbb_alice_default&limit=100' $t)).total)}
function WaitSub([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and ($l.subStatus -eq 'WAITING_APPROVAL' -or $l.subStatus -eq 'WAITING_CLARIFICATION')){break};if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
function WaitTerm([string]$t,[string]$id,[int]$sec){$l=$null;for($i=0;$i -lt $sec;$i+=2){Start-Sleep -Seconds 2;$l=J (Call 'GET' "/api/v1/tasks/runs/$id" $t);if($l -and @('SUCCEEDED','FAILED','CANCELLED','PARTIAL') -contains $l.status){break}};return $l}
$ta=Login 'demo_alice';$rnd=Get-Random -Minimum 10000 -Maximum 99999
$log+="TOKEN=$($ta.Length) time=$(Get-Date -Format o) HEAD=$(git -C E:\java-training\workspace rev-parse --short HEAD)"

$log+="`n########## DEF-014 全跳过仍 SUCCEEDED（主工作区实测） ##########"
$docsB=DocTotal $ta
$off=Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$false}
$log+="D14.1 停用 kb.create_note -> $($off.status) enabled=$((J $off).enabled)"
$g=(J (Call 'GET' '/api/v1/auth/grants?status=ACTIVE&limit=50' $ta)).items|Where-Object{$_.resourceDomain -eq 'KB' -and $_.actionScope -eq 'WRITE'}|Select-Object -First 1
$mk=J (Call 'POST' '/api/v1/tasks/runs' $ta @{goal="DEF014 全跳过验证 $rnd";grantIds=@($g.grantId)})
$log+="D14.2 建任务=$($mk.taskRunId)"
$st=WaitSub $ta $mk.taskRunId 40
$log+="D14.3 等待后=$($st.status)/$($st.subStatus)"
$ap=(J (Call 'GET' '/api/v1/auth/approvals?status=PENDING&limit=50' $ta)).items|Where-Object{$_.taskRunId -eq $mk.taskRunId}|Select-Object -First 1
if($ap){Call 'POST' "/api/v1/auth/approvals/$($ap.approvalId)/decision" $ta @{decision='APPROVED'} | Out-Null; $log+="D14.4 已批准审批=$($ap.approvalId)"}
$fin=WaitTerm $ta $mk.taskRunId 40
$docsA=DocTotal $ta
$log+="D14.5 终态=$($fin.status)/$($fin.subStatus) artifacts=$(($fin.artifacts|Measure-Object).Count) 文档delta=$($docsA-$docsB)"
$log+="D14.6 steps=$(($fin.steps|ForEach-Object{"$($_.stepNo):$($_.status):$($_.toolKey)"}) -join ',')"
$log+="D14.VERDICT="+$(if($fin.status -eq 'SUCCEEDED' -and ($fin.artifacts|Measure-Object).Count -eq 0){"FAIL（零产物却报成功，DEF-014 复现）"}elseif(@('PARTIAL','FAILED') -contains $fin.status){"PASS（已按全跳过降级 status=$($fin.status)）"}else{"需人工判读"})
Call 'PATCH' '/api/v1/extensions/tools/kb.create_note' $ta @{toolVersion='1.0.0';enabled=$true} | Out-Null
$log+="D14.7 已恢复工具启用"

$log -join "`n" | Set-Content -LiteralPath "$dir\09-def014.txt" -Encoding utf8
Get-Content -LiteralPath "$dir\09-def014.txt" -Encoding UTF8