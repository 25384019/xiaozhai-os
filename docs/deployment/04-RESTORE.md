# 04 · 恢复

恢复的目标不同，步骤不同。先判断属于哪一类：

| 场景 | 去向 |
|---|---|
| A. 换机器 / 数据卷全没了 → 从零重建 | §A |
| B. 数据被误改/误删，回滚到某个 dump | §B |
| C. 代码升级后想退回上一个版本 | §C |
| D. 恢复后后端报"解密失败"/密钥相关错误 | §D |

**通用铁律**：恢复前先把当前状态也备份一份（哪怕它是坏的），否则一旦恢复脚本
写错，连"坏但可分析"的数据都没了。

---

## A. 从零重建（新机器 / 卷丢失）

### A.1 准备

1. 拿到三件套：`<时间>-xiaozhaios.sql`、`storage-<时间>.tgz`、`<备份时的>.env`；
2. 把 `.env` 放到仓库根（`cp 备份的.env .env`）；
3. **核对主密钥指纹**（03 号文档 §五），确认是备份时的同一把：

```bash
printf '%s' "$APP_MASTER_KEY" | sha256sum | cut -c1-16
# 必须与备份记录一致，否则 sys_secret_vault 里的密文解不开（见 §D）
```

### A.2 只起 MySQL（让卷和网络先建出来）

```bash
docker compose up -d mysql
docker compose ps                 # 等 mysql 变成 healthy
docker compose logs mysql | tail  # 确认初始化脚本已跑完（首次会建 39 张表 + 演示数据）
```

> 首次启动会自动执行 `sql/schema.sql` + `sql/seed_demo.sql`，这没关系——
> 下一步会把库整个覆盖掉。**不要**在这一步就往库写入正式数据。

### A.3 覆盖数据库

```bash
# 1) 清空并重建空库（dump 里带 CREATE DATABASE IF NOT EXISTS，但不会 DROP 已有表）
docker compose exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "DROP DATABASE IF EXISTS xiaozhaios; CREATE DATABASE xiaozhaios CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"'

# 2) 灌入 dump
docker compose exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 xiaozhaios' \
  < backups/xiaozhaios-<时间>.sql
```

PowerShell 版（避免 `>`/`<` 的编码问题，用 `cmd /c` 包一层）：

```powershell
docker compose exec -T mysql sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 xiaozhaios' < backups\xiaozhaios.sql
```

> PowerShell 的 `<` 输入重定向在 5.1 里**不支持**，请在 `cmd.exe` 里执行，或用
> `Get-Content -Raw` 管道（注意 UTF-8 无 BOM）。最简单的稳妥方式：`cmd /c "docker compose exec -T mysql ... < backups\x.sql"`。

### A.4 恢复附件卷

```bash
# 先确保 backend 没在写
docker compose stop backend

# 清空卷 + 解包（用临时容器，注意属主必须是容器内的 uid 10001）
docker run --rm -v xiaozhaios-storage:/data alpine:3.20.3 sh -c 'rm -rf /data/*'
docker run --rm \
  -v xiaozhaios-storage:/data \
  -v "$(pwd)/backups:/backup:ro" \
  alpine:3.20.3 \
  sh -c 'tar xzf /backup/storage-<时间>.tgz -C /data && chown -R 10001:10001 /data'
```

### A.5 起全栈并验收

```bash
docker compose up -d
docker compose ps
curl -fsS http://127.0.0.1:5173/api/v1/sys/health
```

浏览器逐项验收（每项都要点开，不要只看首页能开）：

1. 登录一个真实用户（不是演示账号）；
2. 知识库：打开一篇文档，确认正文正常、中文不乱码；
3. 搜索：搜一个只存在于旧数据里的关键词，能召回；
4. 附件：下载一个旧附件，能打开（如果 404/500 → 附件卷没恢复对）；
5. 供应商配置：列表里 API Key 仍显示掩码（若报解密错误 → 见 §D）；
6. 聊天：发一条消息，确认 SSE 逐字返回（不逐字 → 反代缓冲，见 05 号文档）。

### A.6 可选组件

Qdrant 不需要恢复。启用后让它重建索引（重建入口由知识库切片提供，命令行口径：
对每个知识库触发一次向量重建；合入前该步骤可跳过，检索会走关键词降级）。

---

## B. 回滚到某个 dump（同一套环境）

与 §A.3 相同，只是不用重建卷：

```bash
docker compose stop backend                       # 停写
docker compose exec -T mysql sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -e "DROP DATABASE IF EXISTS xiaozhaios; CREATE DATABASE xiaozhaios CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"'
docker compose exec -T mysql sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" --default-character-set=utf8mb4 xiaozhaios' < backups/<目标>.sql
docker compose start backend
```

附件是否一起回滚？DB 与附件的时间点必须匹配，否则会出现"有记录没文件"或
"有文件没记录"。回滚 DB 就回滚同期 storage 归档。

> 只能回到 dump 时点。若需要"回到今天 10:23"这种精确时间点，必须另外开启
> binlog 归档（`--log-bin` + 定期 `mysqlbinlog` 备份），当前 compose **没有**开启
> binlog 归档——这是已知限制，不要把它当成"支持 PITR"。

---

## C. 版本回退（配置层）

```bash
git log --oneline -- docker-compose.yml .env.example     # 找到上一个版本
git checkout <commit> -- docker-compose.yml .env.example
docker compose up -d --build
```

如果新版本改过表结构，旧后端可能读不懂新表；同时按 §B 回滚数据库到升级前的 dump。

---

## D. 恢复后"解密失败" / 密钥相关错误

症状：
- 供应商详情里 `apiKey` 读取报错，或后端日志出现
  `AES-256-GCM decryption failed` / `Invalid cipherText or 12-byte IV`；
- 之前能用的模型突然全部鉴权失败。

原因排序：
1. **`APP_MASTER_KEY` 不是备份时的那把**（最常见）→ 比对 §A.1 的指纹；
2. 从别处抄了 `.env` 但只改了数据库密码，忘了 key；
3. 数据库恢复到了"key 变更之后"的 dump（即密文属于新 key，而本地还是旧 key）——
   这种情况必须找回对应 key，没有别的办法。

处理：
- 如果找到正确 key：改 `.env`，`docker compose up -d backend`；
- 如果确实找不到：**唯一的出路是重新录入**所有供应商 API Key（旧密文作废）。
  这也是为什么 03 号文档要求 `.env` 与 dump 一起加密保管。

---

## E. 恢复失败时的"止损"顺序

1. **不要再执行第二条恢复命令**，先 `docker compose logs backend | tail -100` 看清错误；
2. 保存现场：`docker compose exec -T mysql sh -c 'exec mysqldump ...' > backups/failed-state.sql`；
3. 常见分支：
   - `Unknown database`：§A.3 第 1 步没执行；
   - `Access denied`：`.env` 里 `DB_USERNAME/DB_PASSWORD` 与 `MYSQL_USER/MYSQL_PASSWORD`
     不一致（改了其中一个）；
   - 中文乱码：dump 用了 UTF-16（PowerShell 重定向的坑），重新用 `--default-character-set=utf8mb4`
     和 cmd/bash 重定向再备份一次；
   - `Table 'xiaozhaios.xxx' doesn't exist`：dump 不完整（`grep -c "CREATE TABLE"` 应 ≥ 39）。
4. 仍不行就**保留现场**并把 `backups/failed-state.sql` + 日志一起交给维护者，
   不要反复 `down -v` 清库——那会抹掉可恢复的证据。
