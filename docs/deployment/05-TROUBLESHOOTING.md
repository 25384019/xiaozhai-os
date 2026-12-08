# 05 · 故障排查

按"症状 → 先看什么 → 怎么修"组织。命令默认在仓库根执行。

---

## 0. 先做三件事（80% 的问题 2 分钟内定位）

```bash
docker compose config >/dev/null          # ① 配置本身是否自洽
docker compose ps                         # ② 谁没起来 / 谁 unhealthy
docker compose logs --tail=100 backend    # ③ 后端到底报什么
```

再加一条静态约束自查（端口、镜像、解耦有没有被改坏）：

```bash
python docs/deployment/tools/check-deploy.py --docker
```

---

## 1. `docker: command not found` / `无法将"docker"项识别为...`

**这不是配置问题**：这台交付机器上就没有 Docker（本次交付正是因此只做了静态校验）。

- Windows：装 Docker Desktop（需 WSL2 或 Hyper-V），装完重开终端，
  `docker --version` 与 `docker compose version` 都要有输出。
- 只想在本机跑：走 [01-LOCAL-START.md](01-LOCAL-START.md) 的 B 路径（纯本机）。

## 2. `docker compose` 报 `unknown field "dockerfile_inline"` / `configs.content`

Compose 版本太老。本方案用到：
| 特性 | 需要 Compose |
|---|---|
| `build.dockerfile_inline` | ≥ 2.17 |
| `configs.<name>.content` | ≥ 2.24 |
| `depends_on: condition: service_healthy` | ≥ 2.x 全系 |

```bash
docker compose version     # 低于 v2.24 就升级 Docker Desktop / compose 插件
```

不想升级的降级办法（会破坏"单文件交付"，但能跑）：
把 `docker-compose.yml` 里 `configs.frontend_nginx_conf.content` 的内容另存为
`docs/deployment/nginx/default.conf`，然后把 `configs:` 改成
`volumes: - ./docs/deployment/nginx/default.conf:/etc/nginx/conf.d/default.conf:ro`；
后端/前端把 `dockerfile_inline` 换成标准 `Dockerfile` 文件 + `build.dockerfile`。

## 3. 端口冲突：`bind: address already in use`

```powershell
netstat -ano | findstr ":5173 :6333 :8081 :8080"
```

| 冲突端口 | 处理 |
|---|---|
| 5173（前端） | 改 `.env` → `FRONTEND_BIND=127.0.0.1:8088` |
| 6333/6334（Qdrant） | 改 `QDRANT_HTTP_BIND` / `QDRANT_GRPC_BIND` |
| 8081（Adminer） | 改 `ADMINER_BIND` |
| 8080 | 容器方案**不用** 8080（后端不发布端口）；若你手动加过 publish 要自己让开 |

本机当前 8080 与 3307 已被既有进程占用（一个本机后端 + MySQL 9.3），不要为此杀进程。

## 4. MySQL 一直 unhealthy

```bash
docker compose logs mysql | tail -50
```

| 日志特征 | 原因 | 修法 |
|---|---|---|
| `Access denied`/反复重启 | `.env` 里有 `\r`（Windows 记事本存成 CRLF） | 用编辑器确认 LF；或 `sed -i 's/\r$//' .env` |
| `mysqld: Can't create/write to file` | 卷权限/磁盘满 | `docker system df`；必要时备份后重建卷 |
| 初始化脚本报 SQL 语法错 | `sql/schema.sql` 被改坏（kb 切片会追加表） | 在干净 MySQL 上单测脚本；本切片不负责改 sql/ |
| 首次启动就失败且提示密码为空 | `MYSQL_ROOT_PASSWORD` 没设 | 必须设置；不要用空密码 |

> **初始化只发生一次**：`/docker-entrypoint-initdb.d` 只在数据目录为空时执行。
> 如果改了 `schema.sql` 想让它重新生效，`docker compose down -v` 会**删库**——
> 先按 03 号文档备份。

## 5. 后端起来了但 healthcheck 一直不 healthy → 前端不启动

```bash
docker compose logs backend | tail -80
docker compose exec backend curl -v http://127.0.0.1:8080/api/v1/sys/health
```

| 现象 | 原因 | 修法 |
|---|---|---|
| `Unknown database 'xiaozhaios'` | MySQL 初始化没跑（卷已存在但不是这套 schema） | 备份后 `down -v` 重建；或手工灌 `sql/schema.sql` |
| `Access denied for user 'xiaozhaios'` | `DB_USERNAME/DB_PASSWORD` 与 `MYSQL_USER/MYSQL_PASSWORD` 不一致 | 它们同源于 `.env` 的 `DB_USERNAME/DB_PASSWORD`，别只改一半 |
| `Read-only file system` | 后端根文件系统只读（安全设计），有组件往工作目录写 | 把缓存/临时目录指向 `/tmp`（compose 已给 `/tmp` tmpfs） |
| `curl: not found` | 构建阶段没网，运行镜像里 curl 没装上 | 构建时需要网络；或换成用 `wget`/TCP 探测的 healthcheck |
| 启动 90 秒还没 healthy | 首启慢（JVM + 建连接池） | 调 `healthcheck.start_period`（默认 90s） |

## 6. 前端 502 / `connect() failed` / API 全挂

```bash
docker compose ps                    # frontend 是否 healthy、backend 是否 healthy
docker compose exec frontend wget -qO- http://backend:8080/api/v1/sys/health
```

- `backend` 名字解析失败 → 两个服务不在同一网络；确认没手改 `networks`
  （frontend/backend 都在 `edge`）。
- `/api/` 反代 502 → 后端没起或端口不是 8080。
- 直连 `http://127.0.0.1:8080` 打不开是**正常的**：后端不发布宿主端口。

## 7. 页面刷新 404 / 前端路由打不开

SPA 回退丢了。检查 nginx 配置里必须有：

```nginx
location / { try_files $$uri $$uri/ /index.html; }
```

（`$$` 是 compose 转义；compose 渲染后应为单个 `$`。若你直接改配置文件而不经 compose，
写单个 `$` 即可。）

## 8. 聊天不流式（一次性蹦出来）/ SSE 断流

SSE 被反代缓冲了。检查 `/api/` 段必须包含：

```nginx
proxy_buffering off;
proxy_cache off;
proxy_read_timeout 3600s;
```

自测：

```bash
curl -N -H "Authorization: Bearer <token>" \
  http://127.0.0.1:5173/api/v1/chat/streams/<messageId>
# 应看到逐条 data: 帧陆续出现，而不是最后一次性吐出
```

## 9. 上传大文件 413

两层限制都要放开，缺一层就 413：

| 层 | 配置 | 位置 |
|---|---|---|
| nginx | `client_max_body_size 55m;` | `docker-compose.yml` 的 nginx `content` |
| Spring | `max-file-size: 50MB` / `max-request-size: 55MB` | `backend/src/main/resources/application.yml` |

## 10. 时间差 8 小时 / 列表排序错乱

已知历史缺陷，根因是 MySQL 会话时区与 Java `utcNow()` 不一致。部署侧必须保证：

- `DB_URL` 保留 `serverTimezone=UTC&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`；
- MySQL 容器启动参数带 `--default-time-zone=+00:00`（compose 已带）。

验证：

```sql
-- 进库执行
SELECT @@session.time_zone, NOW(3), UTC_TIMESTAMP(3);
-- 期望 time_zone 为 +00:00，NOW 与 UTC_TIMESTAMP 基本一致
```

## 11. 供应商密钥"解密失败"

见 [04-RESTORE.md](04-RESTORE.md) §D。99% 是 `APP_MASTER_KEY` 换了或没带上。

## 12. Qdrant 打不开 / 检索报错

- `curl http://127.0.0.1:6333/healthz` 连不上 → 没启用 extras：
  `--profile extras` 忘了加，或只跑了 `docker compose up -d`。
- 启用后仍失败 → 看 `docker compose logs qdrant`；确认端口没被占（§3）。
- **搜索还能用吗**：能。设计上 Qdrant 不可用必须降级为关键词检索并返回
  `mode=KEYWORD_FALLBACK`；如果它 500 了，那是实现的 bug，不是部署问题。

## 13. 中文乱码

| 位置 | 检查 |
|---|---|
| 数据库 | 连接串有 `characterEncoding=utf8`；容器参数有 `--character-set-server=utf8mb4` |
| dump/恢复 | 用了 `--default-character-set=utf8mb4`，且**没有**被 PowerShell 重定向成 UTF-16 |
| 已知缺陷 | `sql/schema.sql` 里表/字段的 `COMMENT '...'` 文本本身是**双重编码的乱码**（UTF-8 字节被当 GBK 再存 UTF-8）。只影响注释显示，不影响 DDL 与业务数据。修复属 `sql/` 边界，本切片未改，已上报主控 |

## 14. 内存/CPU 占用高、电脑卡

compose 给了 `mem_limit: 1g`（MySQL / 后端 / Qdrant 各 1g）。个人机器不够就调小或调大：

```yaml
mem_limit: 512m
```

JVM 侧由 `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75` 自适应容器内存上限。

## 15. 想临时连数据库看看

```bash
docker compose exec mysql sh -c 'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" xiaozhaios'
# 或起 extras 里的 Adminer：http://127.0.0.1:8081（服务器填 mysql）
```

**不要**改 compose 给 MySQL 发布 `0.0.0.0:3306`——那是本次交付明令避免的暴露面。

## 16. 收集诊断信息（报问题用）

```bash
docker compose version >  diag.txt
docker compose config  >> diag.txt
docker compose ps      >> diag.txt
docker compose logs --no-color --tail=300 >> diag.txt
docker system df       >> diag.txt
```

提交前**删掉** `diag.txt` 里的密码/密钥（`docker compose config` 会把 `.env` 展开成明文）。

## 17. `required variable APP_MASTER_KEY is missing a value`

这是**故意设计的 fail-closed**，不是 bug：

```
required variable APP_MASTER_KEY is missing a value:
请先 cp .env.example .env 并填入 ≥32 字节随机值（openssl rand -base64 48）
```

| 原因 | 处理 |
|---|---|
| 还没建 `.env` | `cp .env.example .env` |
| 建了但键名拼错/被注释 | 检查 `.env` 里三行必填项：`APP_MASTER_KEY`、`DB_PASSWORD`、`MYSQL_ROOT_PASSWORD` |
| 用了 `docker compose --env-file 别的文件` | 那个文件里也要有这三项 |

为什么不能回退默认值：`backend/src/main/resources/application.yml` 里有一个公开的
开发主密钥，一旦静默回退，所有供应商 API Key 会被这个**公开密钥**加密（安全审计
S-1，严重）。部署层宁可起不来，也不接受这种静默降级。

## 18. 预览上传的 HTML 被拦 / 文件打开是空白页

这是 `/api/` 响应上的 `Content-Security-Policy: sandbox` 生效了（安全审计 M-1 的
部署侧缓解）：浏览器不会执行被下载文件的脚本。**这是期望行为**——文件下载接口
本来就该当附件而不是当页面。

如果业务确实需要"在站内预览 HTML"（当前没有此功能），不要直接删掉这个 header；
正确做法是给预览单独开一个**跨源沙箱子域**，或后端用 `Content-Disposition:
attachment` + 前端本地渲染。删 header 会把 M-1 的存储型 XSS 重新打开。
