# 01 · 本地启动

两条路径，按你的环境选：**A 容器化**（推荐，隔离、可复现）或 **B 纯本机**
（已有 JDK17 / Maven / Node / MySQL 时最快）。

无论哪条路径，都**只在本机回环**提供服务，不配置公网、不申请云资源。

---

## A. 容器化启动（Docker Compose）

### A.0 前置条件

| 依赖 | 要求 | 说明 |
|---|---|---|
| Docker Engine / Docker Desktop | ≥ 24 | 本机交付时**未安装**，未实测 |
| Docker Compose | **≥ 2.24** | 用到 `build.dockerfile_inline` 与 `configs.content`；校验时用的是独立二进制 v2.32.4 |
| 磁盘 | ≥ 4 GB | 镜像 + MySQL 卷 + 附件卷 |
| 网络 | 构建阶段需要 | Maven 依赖（Maven Central）与 npm 依赖（registry.npmjs.org）；**运行阶段不需要外网** |

检查版本：

```bash
docker --version
docker compose version        # 必须是 v2.x，且 ≥ 2.24
```

### A.1 准备环境变量

```bash
cp .env.example .env
```

至少要改这 3 个值（其余有安全默认值，仅够本机用）：

| 变量 | 怎么生成 |
|---|---|
| `APP_MASTER_KEY` | `openssl rand -base64 48`（≥32 字节）；**一旦入库就不能再改**，否则已加密的供应商密钥全部解不开 |
| `MYSQL_ROOT_PASSWORD` | `openssl rand -base64 24` |
| `DB_PASSWORD` | 与 `MYSQL_ROOT_PASSWORD` 不同的另一串 |

> `.env` 会被 compose 自动读取。**注意**：仓库 `.gitignore` 目前没有 `.env`，
> 复制完请 `git status` 确认它没被跟踪（见 README 的"两个缺口"）。

> **fail-closed 行为**：`APP_MASTER_KEY`、`DB_PASSWORD`、`MYSQL_ROOT_PASSWORD`
> 在 compose 里是 `${VAR:?}` 强制项。没填 `.env` 时 `docker compose up` 会直接
> 报 `required variable ... is missing a value` 并拒绝启动——这是刻意的，避免
> 静默用内置开发密钥去加密真实供应商密钥（安全审计 S-1）。

### A.2 启动

```bash
docker compose up -d --build
```

按顺序发生：

1. `mysql` 启动，数据目录为空 → 执行
   `sql/schema.sql`（39 张表）→ `sql/seed_demo.sql`（演示账号与系统配置）；
   健康检查用 `mysqladmin ping`，healthy 前后端不会启动。
2. `backend` 用内联多阶段 Dockerfile 构建：`maven:3.9.9` 打包 →
   `eclipse-temurin:17.0.13_11-jre` 运行；应用以 uid 10001 非 root 运行，
   根文件系统只读，仅 `/tmp` 与附件卷可写。
3. `frontend` 用 `node:22.11.0-alpine3.20` 执行 `npm ci && npm run build`
   （含 `vue-tsc` 类型检查），产物交给 `nginx:1.27.3-alpine`；
   `backend` healthy 之后才启动。

### A.3 验证

```bash
docker compose ps                       # 三个服务应全是 running/healthy
curl -fsS http://127.0.0.1:5173/api/v1/sys/health
# 期望：{"code":"OK","data":{"status":"UP",...}}（实际字段以接口为准）
```

浏览器打开 **http://127.0.0.1:5173**。演示账号（来自 `sql/seed_demo.sql`）：
`demo_alice` / `demo_bob` / `demo_admin`，口令 `Password123!`。

### A.4 端口与暴露面（全部只绑回环）

| 服务 | 宿主机地址 | 容器内 | 说明 |
|---|---|---|---|
| frontend | `127.0.0.1:5173` | 8080 | 唯一对外入口；`/api/*` 反代到 backend |
| backend | **不发布** | 8080 | 仅 `edge` 网络内可达 |
| mysql | **不发布** | 3306 | 仅 `data` 网络（`internal: true`，无出站）内可达 |
| qdrant（extras） | `127.0.0.1:6333` / `127.0.0.1:6334` | 6333/6334 | 需 `--profile extras` |
| adminer（extras） | `127.0.0.1:8081` | 8080 | 需 `--profile extras` |

改端口只改 `.env` 的 `FRONTEND_BIND`（形如 `127.0.0.1:8088`），不要写成 `0.0.0.0:5173`。

### A.5 日常操作

```bash
docker compose logs -f backend          # 看后端日志（json-file，10m×3 滚动）
docker compose restart backend          # 只重启后端
docker compose stop                     # 停服务，保留数据卷
docker compose down                     # 删容器/网络，保留命名卷（数据还在）
docker compose down -v                  # ⚠️ 连命名卷一起删＝丢数据，先做 03 号备份
```

### A.6 首次启动失败的最小排查顺序

1. `docker compose config >/dev/null` —— 配置层是否自洽；
2. `docker compose logs mysql` —— 初始化脚本是否报错；
3. `docker compose logs backend` —— 是否连库失败（`Access denied` / `Unknown database`）；
4. 详见 [05-TROUBLESHOOTING.md](05-TROUBLESHOOTING.md)。

---

## B. 纯本机启动（不用 Docker）

适用：本机已有 JDK 17、Maven、Node 18+、MySQL 8.0+/9.x。当前这台机器就属于这种
状态（已有一个后端跑在 `127.0.0.1:8080`、MySQL 9.3 在 `127.0.0.1:3307`，**不要**
去动它们）。

### B.1 数据库

```powershell
& "C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe" -h 127.0.0.1 -P 3307 -u root -p `
  < sql/schema.sql
& "C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe" -h 127.0.0.1 -P 3307 -u root -p `
  < sql/seed_demo.sql
```

### B.2 后端

```powershell
cd backend
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd" -DskipTests package
# 环境变量（PowerShell 当前会话）
$env:DB_URL="jdbc:mysql://127.0.0.1:3307/xiaozhaios?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC&connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&useSSL=false&allowPublicKeyRetrieval=true"
$env:DB_USERNAME="root"; $env:DB_PASSWORD="你的口令"
$env:APP_MASTER_KEY="至少32字节随机串"
$env:APP_STORAGE_ROOT="./data/storage"
java -jar target/xiaozhaios-backend-0.1.0-SNAPSHOT.jar
```

### B.3 前端

```powershell
cd frontend
npm ci
npm run dev        # 开发模式：http://127.0.0.1:5173，vite 已把 /api 代理到 127.0.0.1:8080
# 或产出静态文件：npm run build   然后用任意静态服务器托管 dist/ 并反代 /api
```

> 静态托管时必须做两件事，否则会出现"刷新页面 404"和"聊天不流式"：
> SPA 回退到 `index.html`；`/api/` 反代关闭缓冲。容器方案里的 nginx 配置
> 就是这两件事的可抄版本（见 `docker-compose.yml` 顶部 `configs`）。

---

## C. 与既有运行环境共存

- 本机 8080 已被一个后端占用（本次交付**没有**重启或杀死它），3307 已被 MySQL 占用。
  容器方案默认把前端放在 `127.0.0.1:5173`，不会和它们抢端口。
- 若确实要让容器后端也用 8080，需要先停掉本机后端；这属于本机操作，不在本次
  交付范围。
