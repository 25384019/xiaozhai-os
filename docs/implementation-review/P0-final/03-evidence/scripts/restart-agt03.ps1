# 场景 2：真实重启验证（停 8082 → 造 QUEUED / 待补投 → 重启 8082 → 观察被领取）
# 只操作隔离库 xiaozhaios_agt03，不触碰共享 8080 / 共享库。
$ErrorActionPreference = 'Continue'
$work = 'C:\Windows\Temp\xz_agt03'
$out = Join-Path $work 'e2e'
New-Item -ItemType Directory -Force $out | Out-Null
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$db = 'xiaozhaios_agt03'
function Sql([string]$q) {
    return (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=$db -e $q 2>$null | Out-String).Trim()
}
function Save([string]$text, [string]$name) {
    [System.IO.File]::WriteAllText((Join-Path $out $name), $text, (New-Object System.Text.UTF8Encoding($false)))
}

function Stop-IsoBackend {
    # 只停本 worktree（agent-task-mxd47xjz）起的隔离实例，绝不动别人的 java 进程
    $marker = 'agent-task-mxd47xjz'
    $procs = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -like ('*' + $marker + '*') }
    foreach ($p in $procs) {
        Write-Host ("  stop iso java pid=" + $p.ProcessId)
        Stop-Process -Id $p.ProcessId -Force
    }
    Start-Sleep -Seconds 3
}

function Start-IsoBackend {
    $p = Start-Process -FilePath 'cmd.exe' -ArgumentList '/c C:\Windows\Temp\xz_agt03\run8082.cmd > C:\Windows\Temp\xz_agt03\logs\backend8082.log 2>&1' -WindowStyle Hidden -PassThru
    Write-Host ("  launcher pid=" + $p.Id)
    $deadline = (Get-Date).AddSeconds(60)
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 2
        try {
            $r = Invoke-RestMethod -Uri 'http://127.0.0.1:8082/api/v1/sys/health' -TimeoutSec 5
            if ($r.status -eq 'UP') { Write-Host '  8082 UP'; return $true }
        } catch { }
    }
    Write-Host '  8082 未起来'
    return $false
}

Write-Host "=== 1. 停掉隔离实例 8082（模拟服务停机 / 崩溃）==="
Stop-IsoBackend
try { Invoke-RestMethod -Uri 'http://127.0.0.1:8082/api/v1/sys/health' -TimeoutSec 3 | Out-Null; Write-Host '  仍有响应（异常）' } catch { Write-Host '  8082 已不可达' }

Write-Host ""
Write-Host "=== 2. 停机期间在库里造：QUEUED 任务 + 已终态但未投递通知的任务 + 崩溃现场 ==="
$queued = 'tsk_it_restart_q' + (Get-Random -Maximum 99999)
$terminal = 'tsk_it_restart_t' + (Get-Random -Maximum 99999)
$crash = 'tsk_it_restart_c' + (Get-Random -Maximum 99999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$queued','usr_demo_alice','MANUAL','QUEUED',NULL,0,'[]','trc_restart_q', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3));" | Out-Null
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, grant_ids_json, trace_id, finished_at, created_at, updated_at) VALUES ('$terminal','usr_demo_alice','MANUAL','CANCELLED',NULL,0,'[]','trc_restart_t', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3) - INTERVAL 3 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE);" | Out-Null
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_owner, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$crash','usr_demo_alice','MANUAL','RUNNING',NULL,'node-killed',6, UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE, '[]','trc_restart_c', UTC_TIMESTAMP(3) - INTERVAL 9 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 9 MINUTE);" | Out-Null
Save (Sql "SELECT task_run_id,status,sub_status,lease_owner,lease_version,notification_delivered_at FROM task_run WHERE task_run_id IN ('$queued','$terminal','$crash');") '50-before-restart.txt'
Write-Host (Sql "SELECT task_run_id,status,sub_status,lease_owner,lease_version,notification_delivered_at FROM task_run WHERE task_run_id IN ('$queued','$terminal','$crash');")

Write-Host ""
Write-Host "=== 3. 重启隔离实例 8082（全新 JVM，无任何内存态）==="
$ok = Start-IsoBackend
if (-not $ok) { Write-Host 'FAIL: 8082 未起来'; exit 1 }

Write-Host ""
Write-Host "=== 4. 观察重启后 DB 真相：QUEUED/崩溃任务被领取，终态通知补投 ==="
$deadline = (Get-Date).AddSeconds(60)
$queuedClaimed = $false; $crashClaimed = $false; $notified = $false
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $q = Sql "SELECT CONCAT(status,'|',COALESCE(sub_status,'NULL'),'|',COALESCE(lease_owner,'none'),'|',lease_version) FROM task_run WHERE task_run_id='$queued';"
    $c = Sql "SELECT CONCAT(status,'|',COALESCE(sub_status,'NULL'),'|',COALESCE(lease_owner,'none'),'|',lease_version) FROM task_run WHERE task_run_id='$crash';"
    $t = Sql "SELECT COALESCE(DATE_FORMAT(notification_delivered_at,'%H:%i:%s'),'NULL') FROM task_run WHERE task_run_id='$terminal';"
    Write-Host ("  queued=" + $q + "  crash=" + $c + "  terminal.delivered=" + $t)
    if ($q -notmatch '^QUEUED\|') { $queuedClaimed = $true }
    if ($c -notmatch 'node-killed') { $crashClaimed = $true }
    if ($t -ne 'NULL') { $notified = $true }
    if ($queuedClaimed -and $crashClaimed -and $notified) { break }
}
Write-Host ("结论：重启后 QUEUED 被领取=" + $queuedClaimed + "，崩溃现场被接管=" + $crashClaimed + "，终态通知补投=" + $notified)
Save (Sql "SELECT task_run_id,status,sub_status,lease_owner,lease_version,notification_delivered_at FROM task_run WHERE task_run_id IN ('$queued','$terminal','$crash');") '51-after-restart.txt'
Save (Sql "SELECT CONCAT(source_id,'|',dedupe_key,'|',title) FROM ws_notification WHERE source_id IN ('$queued','$terminal','$crash') ORDER BY created_at;") '52-after-restart-notifications.txt'
Save (Sql "SELECT CONCAT(task_run_id,'|',seq_id,'|',event_type) FROM task_event_log WHERE task_run_id IN ('$queued','$crash') ORDER BY task_run_id, seq_id;") '53-after-restart-events.txt'
Write-Host "REBOOT-DONE"