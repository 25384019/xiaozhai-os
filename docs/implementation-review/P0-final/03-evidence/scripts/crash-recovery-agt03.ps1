# Agent-03 崩溃恢复注入验证（隔离实例 8082 / 隔离库 xiaozhaios_agt03）
# 只在本测试库内构造状态，绝不触碰共享库 xiaozhaios。
$ErrorActionPreference = 'Continue'
$work = 'C:\Windows\Temp\xz_agt03'
$out = Join-Path $work 'e2e'
New-Item -ItemType Directory -Force $out | Out-Null
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$db = 'xiaozhaios_agt03'

function Sql([string]$q) {
    return (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names --default-character-set=utf8mb4 --database=$db -e $q 2>$null | Out-String).Trim()
}
function SqlFile([string]$q, [string]$name) {
    $r = (& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 --database=$db -e $q 2>$null | Out-String)
    [System.IO.File]::WriteAllText((Join-Path $out $name), $r, (New-Object System.Text.UTF8Encoding($false)))
    return $r.Trim()
}

Write-Host "=== A. 崩溃现场：RUNNING + sub_status=NULL + 租约过期 → 调度器接管 ==="
$crashId = 'tsk_it_crash_' + (Get-Random -Maximum 999999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_owner, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$crashId','usr_demo_alice','MANUAL','RUNNING',NULL,'node-killed',4, UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE, '[]', 'trc_it_crash', UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE);" | Out-Null
Write-Host ("注入: " + (Sql "SELECT CONCAT(status,'|',COALESCE(sub_status,'NULL'),'|',COALESCE(lease_owner,'-'),'|',lease_version) FROM task_run WHERE task_run_id='$crashId';"))

$taken = $false
$deadline = (Get-Date).AddSeconds(40)
$last = ''
while ((Get-Date) -lt $deadline) {
    Start-Sleep -Seconds 2
    $last = Sql "SELECT CONCAT(status,'|',COALESCE(sub_status,'NULL'),'|',COALESCE(lease_owner,'-'),'|',lease_version) FROM task_run WHERE task_run_id='$crashId';"
    Write-Host ("  观测: " + $last)
    if ($last -match 'agent-node-') { $taken = $true; break }
}
Write-Host ("接管结论: " + $taken)
$detail = SqlFile "SELECT task_run_id,status,sub_status,lease_owner,lease_version,error_code FROM task_run WHERE task_run_id='$crashId';" '20-crash-takeover-row.txt'
$events = SqlFile "SELECT seq_id,event_type FROM task_event_log WHERE task_run_id='$crashId' ORDER BY seq_id;" '21-crash-takeover-events.txt'
Write-Host "接管后事件流:"; Write-Host $events

Write-Host ""
Write-Host "=== B. WAITING_CLARIFICATION / PAUSED 不被调度器抢占（队列不饥饿） ==="
$w1 = 'tsk_it_wait_clarify'; $w2 = 'tsk_it_wait_paused'; $w3 = 'tsk_it_wait_approval'
foreach ($row in @(
        @($w1, 'WAITING_CLARIFICATION', 9), @($w2, 'PAUSED', 4), @($w3, 'WAITING_APPROVAL', 2))) {
    Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$($row[0])','usr_demo_alice','MANUAL','RUNNING','$($row[1])',$($row[2]), UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE, '[]', 'trc_it_wait', UTC_TIMESTAMP(3) - INTERVAL 20 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 20 MINUTE);" | Out-Null
}
Start-Sleep -Seconds 12
SqlFile "SELECT task_run_id,status,sub_status,lease_owner,lease_version FROM task_run WHERE task_run_id IN ('$w1','$w2','$w3');" '22-waiting-isolation.txt' | Write-Host
Write-Host "预期: WAITING_CLARIFICATION / PAUSED 的 lease_owner 仍为 NULL 且 lease_version 不变；WAITING_APPROVAL 会被周期重查"

Write-Host ""
Write-Host "=== C. 9 个僵尸 + 新 QUEUED：新任务不被饿死 ==="
for ($i = 1; $i -le 9; $i++) {
    Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('tsk_it_zombie_a$i','usr_demo_alice','MANUAL','RUNNING','WAITING_APPROVAL',5, UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE, '[]', 'trc_it_z', UTC_TIMESTAMP(3) - INTERVAL 40 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 40 MINUTE);" | Out-Null
}
for ($i = 1; $i -le 9; $i++) {
    Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, lease_expires_at, grant_ids_json, trace_id, created_at, updated_at) VALUES ('tsk_it_zombie_c$i','usr_demo_alice','MANUAL','RUNNING','WAITING_CLARIFICATION',5, UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE, '[]', 'trc_it_z', UTC_TIMESTAMP(3) - INTERVAL 30 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 30 MINUTE);" | Out-Null
}
$fresh = 'tsk_it_fresh_' + (Get-Random -Maximum 99999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, grant_ids_json, trace_id, created_at, updated_at) VALUES ('$fresh','usr_demo_alice','MANUAL','QUEUED',NULL,0,'[]','trc_it_fresh', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3));" | Out-Null
Start-Sleep -Seconds 8
Write-Host ("新 QUEUED 任务最终状态: " + (Sql "SELECT CONCAT(status,'|',COALESCE(sub_status,'NULL'),'|',COALESCE(lease_owner,'none'),'|',lease_version) FROM task_run WHERE task_run_id='$fresh';"))
Write-Host ("僵尸 WAITING_CLARIFICATION 被抢占数(应=0): " + (Sql "SELECT COUNT(*) FROM task_run WHERE task_run_id LIKE 'tsk_it_zombie_c%' AND lease_owner IS NOT NULL;"))
Write-Host ("僵尸 PAUSED 不存在; WAITING_APPROVAL 被重查数(允许>0): " + (Sql "SELECT COUNT(*) FROM task_run WHERE task_run_id LIKE 'tsk_it_zombie_a%' AND lease_version > 5;"))
SqlFile "SELECT task_run_id,status,sub_status,lease_owner,lease_version,notification_delivered_at FROM task_run WHERE task_run_id LIKE 'tsk_it_%' ORDER BY task_run_id;" '23-zombie-batch.txt' | Write-Host

Write-Host ""
Write-Host "=== D. 通知补投：已终态但 delivered_at 为 NULL 会被补投且不重复 ==="
$ntId = 'tsk_it_ntf_' + (Get-Random -Maximum 99999)
Sql "INSERT INTO task_run (task_run_id, owner_id, source_type, status, sub_status, lease_version, grant_ids_json, trace_id, finished_at, created_at, updated_at) VALUES ('$ntId','usr_demo_alice','MANUAL','FAILED',NULL,0,'[]','trc_it_ntf', UTC_TIMESTAMP(3), UTC_TIMESTAMP(3) - INTERVAL 2 MINUTE, UTC_TIMESTAMP(3) - INTERVAL 1 MINUTE);" | Out-Null
Start-Sleep -Seconds 8
Write-Host ("补投后 delivered_at: " + (Sql "SELECT COALESCE(DATE_FORMAT(notification_delivered_at,'%Y-%m-%d %H:%i:%s'),'NULL') FROM task_run WHERE task_run_id='$ntId';"))
Write-Host ("通知条数(应=1): " + (Sql "SELECT COUNT(*) FROM ws_notification WHERE source_id='$ntId';"))
Write-Host ("dedupe_key: " + (Sql "SELECT dedupe_key FROM ws_notification WHERE source_id='$ntId';"))
# 清掉标记模拟"重启/崩溃后标记丢失"，验证唯一键兜住重复
Sql "UPDATE task_run SET notification_delivered_at = NULL WHERE task_run_id='$ntId';" | Out-Null
Start-Sleep -Seconds 8
Write-Host ("清标记再补投后通知条数(应仍=1): " + (Sql "SELECT COUNT(*) FROM ws_notification WHERE source_id='$ntId';"))
Write-Host ("补投后 delivered_at 重新收敛: " + (Sql "SELECT COALESCE(DATE_FORMAT(notification_delivered_at,'%Y-%m-%d %H:%i:%s'),'NULL') FROM task_run WHERE task_run_id='$ntId';"))
SqlFile "SELECT notification_id,owner_id,dedupe_key,source_type,source_id,title,is_read,created_at FROM ws_notification ORDER BY created_at;" '24-notifications-all.txt' | Write-Host

Write-Host ""
Write-Host "=== E. 共享库未被污染（对照） ==="
& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names -e "SELECT CONCAT('shared xiaozhaios task_run = ', COUNT(*)) FROM xiaozhaios.task_run WHERE task_run_id LIKE 'tsk_it_%'; SELECT CONCAT('shared xiaozhaios notifications = ', COUNT(*)) FROM xiaozhaios.ws_notification;" 2>$null | Write-Host

Write-Host "DONE"