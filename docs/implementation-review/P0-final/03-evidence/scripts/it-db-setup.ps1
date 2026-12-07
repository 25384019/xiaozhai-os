# Agent-03 隔离测试库初始化脚本
# 用途：把 sql/schema.sql + sql/seed_demo.sql 导入独立 schema xiaozhaios_agt03，
#      供 TaskReliabilityIntegrationTest 与 8082 隔离实例使用。
# 说明：只创建/重建 xiaozhaios_agt03，绝不触碰共享库 xiaozhaios。
param(
    [string]$RepoRoot = 'E:\java-training\workspace',
    [string]$Schema = 'xiaozhaios_agt03'
)
$ErrorActionPreference = 'Stop'
$mysql = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$tmp = Join-Path $env:TEMP ('xz_agt03_' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $tmp | Out-Null

# 去掉 'USE `xiaozhaios`;' 行，改由 --database 指定目标 schema
foreach ($name in @('schema.sql', 'seed_demo.sql')) {
    $src = Join-Path $RepoRoot ('sql\' + $name)
    $text = Get-Content -Raw -Encoding UTF8 $src
    $text = $text -replace '(?m)^\s*USE\s+`xiaozhaios`\s*;\s*$', ''
    [System.IO.File]::WriteAllText((Join-Path $tmp $name), $text, (New-Object System.Text.UTF8Encoding($false)))
}

& $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 `
    -e "DROP DATABASE IF EXISTS ``$Schema``; CREATE DATABASE ``$Schema`` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;" 2>$null
if ($LASTEXITCODE -ne 0) { throw 'CREATE DATABASE 失败' }

foreach ($name in @('schema.sql', 'seed_demo.sql')) {
    cmd /c "`"$mysql`" --host=127.0.0.1 --port=3307 --user=root --password=root --default-character-set=utf8mb4 --database=$Schema < `"$tmp\$name`"" 2>$null
    if ($LASTEXITCODE -ne 0) { throw "$name 导入失败" }
}

$cnt = & $mysql --host=127.0.0.1 --port=3307 --user=root --password=root --batch --skip-column-names `
    -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$Schema';" 2>$null
Write-Host "schema=$Schema tables=$cnt (期望 39)"
Remove-Item $tmp -Recurse -Force