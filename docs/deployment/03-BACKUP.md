# 03 · 数据备份

## 一、先分清哪些是"丢了就回不来"的数据

| 数据 | 位置 | 备份优先级 | 说明 |
|---|---|---|---|
| 业务数据（知识库文档、任务、审计、会话…） | MySQL 容器 → 卷 `xiaozhaios-mysql-data` | **P0** | 权威数据，39 张表 |
| 供应商 API Key / 密钥密文 | MySQL 表 `sys_secret_vault`（AES-256-GCM） | **P0** | 密文与 `APP_MASTER_KEY` **强绑定** |
| 附件（上传文件、音频） | 卷 `xiaozhaios-storage`（`/var/lib/xiaozhaios/storage`） | **P0** | 数据库里只有元数据 |
| 环境变量 / 主密钥 | 宿主机 `.env` | **P0** | 丢了 `APP_MASTER_KEY`，`sys_secret_vault` 永久解不开 |
| Qdrant 向量索引 | 卷 `xiaozhaios-qdrant-data` | P2 | **派生数据**，可从文档重建，不必备份 |
| 容器/镜像本身 | — | 不需要 | 由本仓库 compose 重建 |

> 结论：一份"完整备份" = MySQL dump + storage 卷归档 + `.env`（含主密钥）。
> 三者缺一，恢复都会缺胳膊少腿。

## 二、备份前的一致性选择

| 方式 | 做法 | 适用 |
|---|---|---|
| 冷备（最稳） | `docker compose stop backend` 后再 dump/打包，完事 `start` | 数据量大、在意一致性 |
| 热备（可接受） | 不停服，`mysqldump --single-transaction` | 个人使用、写入不频繁；dump 会看到某个一致快照，但附件目录可能与 DB 差几秒 |

下文默认热备；要求强一致就加 `stop backend`。

## 三、MySQL 备份（推荐：mysqldump 逻辑备份）

```bash
mkdir -p backups
docker compose exec -T mysql \
  sh -c 'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" \
      --single-transaction --quick --routines --triggers \
      --set-gtid-purged=OFF --default-character-set=utf8mb4 \
      --databases xiaozhaios' \
  > "backups/xiaozhaios-$(date +%Y%m%d-%H%M%S).sql"
```

要点：
- 密码用**容器内环境变量**展开（`sh -c` 里的 `$MYSQL_ROOT_PASSWORD`），不写在命令行，
  避免进宿主 shell history。
- `--single-transaction`：InnoDB 一致性快照，不锁表。
- `--set-gtid-purged=OFF`：避免恢复到另一实例时报 GTID 冲突。
- `--default-character-set=utf8mb4`：中文注释/内容不花。
- **PowerShell 用户注意**：`>` 重定向在 PowerShell 里会用 UTF-16 写文件，导致 dump
  损坏。改用 cmd 的重定向：

```powershell
cmd /c "docker compose exec -T mysql sh -c ""exec mysqldump -uroot -p$env:MYSQL_ROOT_PASSWORD --single-transaction --quick --routines --triggers --set-gtid-purged=OFF --default-character-set=utf8mb4 --databases xiaozhaios"" > backups\xiaozhaios.sql"
```

（更稳的做法：进 `cmd.exe` 手动执行上一条 bash 版；或 `docker compose exec ... | Out-File` 不行，
`Out-File` 一样会加 BOM/UTF-16。）

校验备份是否可用（不要只看文件大小）：

```bash
tail -3 backups/xiaozhaios-*.sql          # 应包含 "-- Dump completed"
grep -c "CREATE TABLE" backups/xiaozhaios-*.sql    # 期望 ≥ 39
head -5 backups/xiaozhaios-*.sql          # 应有 mysqldump 头、SET NAMES utf8mb4
```

## 四、附件目录备份（storage 卷）

卷名固定为 `xiaozhaios-storage`（`name:` 显式声明，不随目录名变），可直接用临时容器打包：

```bash
docker run --rm \
  -v xiaozhaios-storage:/data:ro \
  -v "$(pwd)/backups:/backup" \
  alpine:3.20.3 \
  tar czf /backup/storage-$(date +%Y%m%d-%H%M%S).tgz -C /data .
```

PowerShell 把 `$(pwd)/backups` 换成绝对路径（Windows 需要 `//c/...` 风格或引号包裹）：

```powershell
docker run --rm -v xiaozhaios-storage:/data:ro `
  -v "${PWD}\backups:/backup" `
  alpine:3.20.3 tar czf /backup/storage.tgz -C /data .
```

校验：

```bash
tar tzf backups/storage-*.tgz | head     # 能看到文件列表即结构可读
```

## 五、主密钥与环境变量备份

`.env` 里最要命的是 `APP_MASTER_KEY`：`sys_secret_vault` 用
`SHA-256(master_key)` 派生 AES-256-GCM 密钥（见
`backend/src/main/java/com/xiaozhaios/kernel/crypto/AesGcmCryptoService.java`）。
换 key = 已存密文全部解不开，且**没有找回途径**。

做法：
1. 把 `.env` 与备份文件放一起，但**加密**保存（例如用 7-Zip 带密码、或 `age`/`gpg`）；
2. 至少留两份离线副本（不同介质），不要只放同一块盘；
3. 记录 `APP_MASTER_KEY` 的**校验指纹**（不记录原文）：

```bash
# 只留指纹，用于恢复后确认"是不是同一把钥匙"
printf '%s' "$APP_MASTER_KEY" | sha256sum | cut -c1-16
```

恢复时比对这个指纹，就能避免"dump 对了但 key 用错"的经典事故。

## 六、Qdrant（如果启用了 extras）

向量索引是派生数据，**不需要做常规备份**：恢复后用文档重建即可。
确实要备份时用官方 snapshot REST（仅在 qdrant 起来时可用）：

```bash
curl -fsS -X POST "http://127.0.0.1:6333/collections/${QDRANT_COLLECTION}/snapshots"
```

产物在容器 `/qdrant/snapshots/`，可用 `docker cp` 取出。注意：**恢复 snapshot
不能替代 MySQL 备份**，向量不是真相源。

## 七、建议的备份节奏与留存

| 频率 | 内容 | 保留 |
|---|---|---|
| 每次升级/改配置前 | 全量（DB + storage + .env） | 永久保留 3 份 |
| 每周 | DB + storage | 最近 4 周 |
| 每月 | 全量 | 最近 12 个月（可选） |

单次体积参考：DB 逻辑 dump 在个人数据量下通常几十 MB 内；storage 取决于附件。
本机磁盘占用检查：

```bash
docker system df
du -sh backups/
```

## 八、恢复演练（强烈建议）

备份没验证过 = 没有备份。最低成本演练：**用另一套项目名**起一份临时环境，
把 dump 灌进去、起后端、登录、搜一条文档，然后删掉：

```bash
COMPOSE_PROJECT_NAME=xiaozhaios-drill docker compose up -d mysql
# 灌 dump（命令见 04-RESTORE.md），验证后：
COMPOSE_PROJECT_NAME=xiaozhaios-drill docker compose down -v
```

这不会碰到正式环境的卷（卷名带项目名前缀）。**注意**：`down -v` 只删 drill 的卷，确认
`COMPOSE_PROJECT_NAME` 前缀拼对了再执行。
