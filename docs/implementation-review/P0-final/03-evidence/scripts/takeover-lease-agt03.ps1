# 场景 1（崩溃接管）与场景 3（租约互斥）的独立取证脚本
# 只操作隔离库 xiaozhaios_agt03 + 隔离实例 8082。
$ErrorActionPreference = 'Continue'
$work = 'C:\Windows\Temp\xz_agt03'
$out = Join-Path $work 'e2e'
New-Item -ItemType Directory -Force $out | Out-Null
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$db = 'xiaozhaios_agt03'
$script:timeline = New-Object System.Collections.Generic.List[string]

function Sql([string]$q) {
    return (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=$db -e $q 2>$null | Out-String).Trim()
}
function Save([string]$text, [string]$name) {
    [System.IO.File]::WriteAllText((Join-Path $out $name), $text, (New-Object System.Text.UTF8Encoding($false)))
}
function Note([string]$s) { Write-Host $s; $script:timeline.Add($s) }

Note "=== 场景1：崩溃现场 RUNNING + sub_status=NULL + 租约过期 → 调度器接管（DEF-011 修复运行时取证）==="
$crashId = 'tsk_it_takeover_' + (Get-Random -Maximum 999999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_owner, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$crashId','usr_demo_alice','MANUAL','RUNNING',NULL,'node-killed',4, UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE, '[]','trc_takeover', UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE);" | Out-Null
Note ("注入现场: " + (Sql "SELECT CONCAT(status,'|sub=',COALESCE(sub_status,'NULL'),'|owner=',COALESCE(lease_owner,'-'),'|ver=',lease_version,'|expired_at=',DATE_FORMAT(lease_expires_at,'%H:%i:%s')) FROM task_run WHERE task_run_id='$crashId';"))

$takenAt = $null
$deadline = (Get-Date).AddSeconds(45)
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 1
    $row = Sql "SELECT CONCAT(status,'|sub=',COALESCE(sub_status,'NULL'),'|owner=',COALESCE(lease_owner,'-'),'|ver=',lease_version) FROM task_run WHERE task_run_id='$crashId';"
    Note ("  观测: " + $row)
    if ($row -match 'owner=agent-node-') { $takenAt = Get-Date; break }
    if ($row -match 'sub=WAITING' -and $row -match 'owner=-|owner=NULL') { $takenAt = Get-Date; break }
}
$final = Sql "SELECT CONCAT(status,'|sub=',COALESCE(sub_status,'NULL'),'|owner=',COALESCE(lease_owner,'-'),'|ver=',lease_version) FROM task_run WHERE task_run_id='$crashId';"
Note ("最终: " + $final)
Note ("接管成功: " + ($null -ne $takenAt) + "  接管时刻: " + $takenAt)

$events = Sql "SELECT CONCAT(seq_id,'|',event_type,'|',DATE_FORMAT(created_at,'%H:%i:%s')) FROM task_event_log WHERE task_run_id='$crashId' ORDER BY seq_id;"
Note "接管后事件流（证明真的执行过，不是仅仅改了租约）:"; Note $events

Note ""
Note "=== 场景3：租约互斥（并发抢同一行，只有一个成功；租约未过期不可抢）==="
$leaseId = 'tsk_it_lease_' + (Get-Random -Maximum 999999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$leaseId','usr_demo_alice','MANUAL','QUEUED',NULL,0,'[]','trc_lease', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3));" | Out-Null
$acquireSql = "UPDATE task_run SET status='RUNNING', lease_owner='{NODE}', lease_version=lease_version+1, lease_expires_at=UTC_TIMESTAMP(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=UTC_TIMESTAMP(3) WHERE task_run_id='$leaseId' AND lease_version={VER} AND (status='QUEUED' OR (status='RUNNING' AND (sub_status IS NULL OR sub_status IN ('WAITING_APPROVAL','RECOVERING')))) AND (lease_expires_at IS NULL OR lease_expires_at <= UTC_TIMESTAMP(3));"
function Affected([string]$sql) {
    # 必须与 UPDATE 同一连接执行 ROW_COUNT()；--skip-column-names 下第二行即受影响行数
    $raw = (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=$db -e "$sql SELECT ROW_COUNT();" 2>$null | Out-String)
    $lines = @(($raw -split "`r?`n") | Where-Object { $_.Trim() -ne '' })
    if ($lines.Count -eq 0) { return 'ERR' }
    return $lines[$lines.Count - 1].Trim()
}
$r1 = Affected ($acquireSql.Replace('{NODE}', 'node-A').Replace('{VER}', '0'))
Note ("A 抢 ver=0 → 影响行数=" + $r1 + "（期望 1）")
$r2 = Affected ($acquireSql.Replace('{NODE}', 'node-B').Replace('{VER}', '0'))
Note ("B 抢 ver=0（陈旧版本）→ 影响行数=" + $r2 + "（期望 0，乐观锁拒绝）")
$r3 = Affected ($acquireSql.Replace('{NODE}', 'node-B').Replace('{VER}', '1'))
Note ("B 抢 ver=1（版本对但租约未过期）→ 影响行数=" + $r3 + "（期望 0，不能打断 A）")
$rowNow = Sql "SELECT CONCAT(status,'|owner=',COALESCE(lease_owner,'-'),'|ver=',lease_version,'|expires=',DATE_FORMAT(lease_expires_at,'%H:%i:%s')) FROM task_run WHERE task_run_id='$leaseId';"
Note ("当前租约: " + $rowNow)
Sql "UPDATE task_run SET lease_expires_at = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE task_run_id='$leaseId';" | Out-Null
$r4 = Affected ($acquireSql.Replace('{NODE}', 'node-B').Replace('{VER}', '1'))
Note ("租约过期后 B 抢 ver=1 → 影响行数=" + $r4 + "（期望 1，允许接管）")
$r5 = Affected ($acquireSql.Replace('{NODE}', 'node-C').Replace('{VER}', '1'))
Note ("C 抢 ver=1（B 已抢走到 ver=2 之后）→ 影响行数=" + $r5 + "（期望 0，唯一执行者）")
Note ("最终租约: " + (Sql "SELECT CONCAT('owner=',COALESCE(lease_owner,'-'),'|ver=',lease_version) FROM task_run WHERE task_run_id='$leaseId';"))

# 清理这两个测试行，避免残留干扰（隔离库，安全）
Start-Sleep -Seconds 6
Sql "DELETE FROM task_event_log WHERE task_run_id IN ('$crashId','$leaseId'); DELETE FROM task_run WHERE task_run_id IN ('$crashId','$leaseId');" | Out-Null
Note "已清理本次取证用的两行测试任务"

Save ($script:timeline -join "`n") '60-takeover-and-lease.txt'
Write-Host "TAKEOVER-DONE"