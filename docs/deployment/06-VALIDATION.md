# 06 · 校验记录、镜像来源、未验证清单

这份文档存在的意义：**把"我说它能跑"和"我证明了它什么"分开。**

- 「已验证」= 本机真的执行过、能贴出输出；
- 「NOT_TESTED」= 需要 Docker 或需要联网构建才能证明，本次**没有**执行。

---

## 一、执行环境（真实探测结果）

| 项 | 结果 | 怎么得到的 |
|---|---|---|
| Docker Engine | **未安装** | `docker --version` → `无法将"docker"项识别为 cmdlet...`；`C:\Program Files\Docker` 不存在；`podman` 也没有 |
| Docker Compose | **未安装为插件**；但下载了独立二进制用于校验 | `docker-compose.exe version` → `Docker Compose version v2.32.4` |
| Python / PyYAML | `Python 3.13.3` / `PyYAML 6.0.3` | 用于结构断言 |
| Java | `java version "17.0.6" 2023-01-17 LTS` | 本机 JDK |
| Node | `v24.14.0` | 本机 Node（容器构建用 node:22.11.0，与宿主版本无关） |
| 既有运行态 | `127.0.0.1:8080`（后端）、`127.0.0.1:3307`（MySQL 9.3）在监听 | `Get-NetTCPConnection`；本次交付**没有**重启/杀死它们 |
| 磁盘可用 | ≈ 75 GB | `Get-PSDrive C` |

> 说明：独立版 compose 二进制只用来跑 `config`（纯本地解析+插值+合并，不需要
> Docker 守护进程）。它**不能**证明镜像能拉、容器能起、健康检查能过。

---

## 二、已验证项（命令 + 真实输出）

### 2.1 YAML / compose 语法与插值

```
$ docker-compose.exe -f docker-compose.yml config  > core.yaml
EXIT=0      # core.yaml 232 行，stderr 0 字节
$ docker-compose.exe -f docker-compose.yml -f docker-compose.extras.yml \
      --profile extras config > extras.yaml
EXIT=0      # extras.yaml 290 行，stderr 0 字节
```

关键点：**stderr 为空**说明没有"variable is not set"这类插值告警。
（第一版确实踩过坑：nginx 的 `$host/$uri` 被 compose 当插值吃掉，告警原文
`The "uri" variable is not set. Defaulting to a blank string.`；已改成 `$$host/$$uri`
并把这条写进注释与排障文档。）

### 2.2 静态约束断言（58 条，全部 PASS）

```
$ python docs/deployment/tools/check-deploy.py --compose-bin <docker-compose.exe>
...
PASS  core 渲染结果恰好是 {mysql, backend, frontend}
PASS  可选组件不在 core 渲染结果里
PASS  extras 渲染结果 = core + {qdrant, adminer}
PASS  core/mysql 镜像未使用 latest           -> mysql:8.4.5
PASS  extras/qdrant 镜像标签含版本号          -> qdrant/qdrant:v1.15.4
PASS  core 所有发布端口绑定 127.0.0.1
PASS  extras 所有发布端口绑定 127.0.0.1
PASS  mysql 不发布宿主端口
PASS  backend 不发布宿主端口
PASS  nginx 含 文件回放加 CSP sandbox（缓解 M-1）
PASS  nginx 含 上传体积与后端 55MB 对齐
PASS  nginx 变量已在 compose 中转义（$$host/$$uri）
PASS  data 网络 internal: true（无出站）
PASS  mysql 只接入 data 网络
PASS  核心服务 backend 不依赖 extras 组件      -> ['mysql']
PASS  extras 服务 qdrant 声明 profiles: [extras]
PASS  缺少 APP_MASTER_KEY / DB_PASSWORD 时 compose 拒绝启动（fail-closed）
PASS  .env.example 覆盖 compose 引用的全部变量
PASS  .env.example 不含真实凭据特征
PASS  DB_URL 保留 forceConnectionTimeZoneToSession=true
==== 汇总：58/58 通过 ====
```

`check-deploy.py` 固定用 `--env-file .env.example` 做插值，所以断言结果不依赖
开发者本地的 `.env`；fail-closed 那条会额外用「空 env 文件 + 清空相关环境变量」
再跑一次 `config`，要求**必须失败**。

这条脚本是可以被别人重跑的（改完 compose 就自查），用法见脚本头部注释。

### 2.3 渲染后的实际暴露面（来自 `extras.yaml`）

| 服务 | 镜像（渲染值） | 发布端口（host_ip:port） | 备注 |
|---|---|---|---|
| mysql | `mysql:8.4.5` | 无 | `internal: true` 的 data 网络 |
| backend | `xiaozhaios-backend:0.1.0`（本地构建） | 无 | mem_limit 1 GiB |
| frontend | `xiaozhaios-frontend:0.1.0`（本地构建） | `127.0.0.1:5173` | 唯一入口 |
| qdrant（extras） | `qdrant/qdrant:v1.15.4` | `127.0.0.1:6333`、`127.0.0.1:6334` | mem_limit 1 GiB |
| adminer（extras） | `adminer:4.8.1` | `127.0.0.1:8081` | 调试用 |

### 2.4 文档覆盖度自查

| 要求 | 文档 |
|---|---|
| 本地启动 | 01-LOCAL-START.md（容器 / 纯本机两条路径） |
| 可选组件 | 02-OPTIONAL-COMPONENTS.md（启停、Qdrant、Adminer、新增组件规则） |
| 数据备份 | 03-BACKUP.md（DB / 附件卷 / 主密钥 / 校验方法 / 留存节奏） |
| 恢复 | 04-RESTORE.md（从零重建 / 回滚 / 版本回退 / 密钥不匹配 / 止损） |
| 故障排查 | 05-TROUBLESHOOTING.md（16 类症状，含本机真实踩坑） |

---

## 三、镜像来源与摘要（固定版本，非 latest）

用 Docker Hub Registry API 逐个查过 tag 存在性（HTTP 200）并取 manifest 摘要，
查询时间 **2026-12-08**。命令样例：

```bash
curl -fsS https://registry.hub.docker.com/v2/repositories/library/mysql/tags/8.4.5
```

| 用途 | 镜像 | 来源仓库 | manifest 摘要（sha256） | amd64 子清单摘要 |
|---|---|---|---|---|
| 数据库 | `mysql:8.4.5` | Docker Hub 官方 `library/mysql`（MySQL 8.4 LTS 线） | `679e7e924f38a3cbb62a3d7df32924b83f7321a602d3f9f967c01b3df18495d6` | `bd045a5ea8c8d25f497731fea5c50c3aceae7bb22bff543c424bb60052d55840` |
| 前端运行时 | `nginx:1.27.3-alpine` | 官方 `library/nginx` | `814a8e88df978ade80e584cc5b333144b9372a8e3c98872d07137dbf3b44d0e4` | `679a5fd058f6ca754a561846fe27927e408074431d63556e8fc588fc38be6901` |
| 前端构建 | `node:22.11.0-alpine3.20` | 官方 `library/node` | tag 存在（200），摘要未取 | — |
| 后端构建 | `maven:3.9.9-eclipse-temurin-17` | 官方 `library/maven` | tag 存在（200），摘要未取 | — |
| 后端运行时 | `eclipse-temurin:17.0.13_11-jre-jammy` | 官方 `library/eclipse-temurin` | `7b8b90b35214757840f79fc78794bf4b06cb6ac92a8853429de16366e837c302` | `c0a4e9ce589b256e6bfd30977c5a5ae90d83628887dcff9bd0ce37e7d7a9b4a8` |
| 向量库（可选） | `qdrant/qdrant:v1.15.4` | Docker Hub `qdrant/qdrant` | `6ac4807063bbecddca0250bfbcff52acf18c22263b904d12919349e6d0a408f1` | `b423476ddb45d044916245963ff5eecc68dee0432b9cb96bef95cd6d908c3ba3` |
| DB 客户端（可选） | `adminer:4.8.1` | 官方 `library/adminer` | `34d37131366c5aa84e1693dbed48593ed6f95fb450b576c1a7a59d3a9c9e8802` | — |
| 备份/恢复工具 | `alpine:3.20.3` | 官方 `library/alpine` | tag 存在（200） | — |

**为什么用 mysql 8.4 而不是本机的 9.3**：`sql/schema.sql` 的目标是 MySQL 8.0+
（文件头写明 `MySQL 8.0 / InnoDB / utf8mb4`，使用 `utf8mb4_0900_ai_ci`、`JSON`、
`CHECK`，8.4 全支持）；9.x 是创新版，用于"可复现"的基线不稳。本机 9.3 的验证
结论不代表 8.4，但 8.4 是更保守的选择。

**为什么本机镜像 `xiaozhaios-backend:0.1.0` / `xiaozhaios-frontend:0.1.0` 也算固定**：
它们是本地构建产物，标签由 `image:` 显式指定为 `0.1.0`，不会随 `latest` 漂移；
其可复现性来自源码 + 构建阶段的基础镜像（上面已固定）。

> 想更强可复现：把上面的摘要写进 `image:`，例如
> `image: mysql:8.4.5@sha256:679e7e92...`。本次没有强制写死摘要，是因为
> Windows/amd64 与 Apple Silicon/arm64 需要的子清单摘要不同，写死反而会挡住一半用户；
> 这里把摘要记录在案，供需要时 pin。

---

## 四、NOT_TESTED（明确未验证项）

| # | 未验证项 | 原因 | 补偿证据 |
|---|---|---|---|
| 1 | 镜像能否拉取（`docker compose pull`） | 无 Docker 守护进程 | tag/摘要经 Registry API 查证 + 固定版本 |
| 2 | 后端镜像能否构建成功 | 无 Docker；且本机 `mvn -o package` 失败（`maven-jar-plugin:3.4.2` 未在本地仓库，离线解析不到） | 构建步骤与 `pom.xml` 对齐；jar 名按 `artifactId-version` 推导；构建阶段联网解析依赖 |
| 3 | 前端镜像能否构建（`npm ci && npm run build`） | 无 Docker；worktree 内无 `node_modules` | 命令与 `package.json` 的 `build` 脚本一致（`vue-tsc --noEmit && vite build`）；构建失败会阻断镜像（期望行为） |
| 4 | 容器实际启动 / 健康检查转 healthy | 无 Docker | healthcheck 命令、`start_period`、依赖顺序已在配置中定义；静态断言校验了依赖不跨越 extras |
| 5 | MySQL 初始化脚本在 8.4 上执行成功 | 无 Docker | 脚本只读挂载（未改 `sql/`）；8.4 支持脚本用到的全部语法；本机 9.3 上该 schema 已在用 |
| 6 | nginx 配置语法（`nginx -t`） | 无容器/无 nginx | 配置结构与官方 `conf.d` 语义一致；`$$` 转义经 `compose config` 验证（无告警） |
| 7 | 备份 / 恢复命令端到端演练 | 无 Docker | 命令基于官方镜像工具（`mysqldump`/`tar`）；恢复流程含校验与止损步骤 |
| 8 | Qdrant 启动与向量检索正向链路 | 无 Docker；且无真实 Qdrant 实例与 embedding 端点 | 代码已合入（`3cd4822`），降级语义与 `/vector/status` 已实测；正向链路登记 `NOT_TESTED` |
| 9 | SSE 经 nginx 逐帧输出 | 需容器运行 | `proxy_buffering off` + 自测命令写入排障文档 |
| 10 | 上传 >1MB 不被 413 | 需容器运行 | 两层限制都显式配置（nginx `client_max_body_size 55m` + Spring 50/55MB） |

---

## 四之二、安全结论（答复安全审计 M-1 / N-2，与主控 m10 裁定一致）

### M-1 同源判定：**同源，成立 → 按高危处理**

本 compose 的部署形态是**同源 + 反向代理路径分流**：

```
浏览器 origin: http://127.0.0.1:5173
  ├── /            → nginx 静态产物（SPA）
  └── /api/        → proxy_pass http://backend:8080   （同一个 origin，无跨域）
```

前端代码里所有请求都是相对路径 `/api/v1/...`（已核对
`frontend/src/api/http.ts` 与各 view），不存在第二个 API 域名。因此
「上传 `text/html` / `svg` 后经同源 URL 回放」这条链在本部署形态下**真实可达**，
M-1 必须按高危对待——不能因为"只是个人本机"就降级。

### 部署侧已做的缓解（不是根因修复，根因在代码侧）

| 措施 | 位置 | 作用 |
|---|---|---|
| `Content-Security-Policy: sandbox` | `/api/` 全部响应 | 即使某响应被当成文档渲染，也禁止脚本执行与同源访问 |
| `X-Content-Type-Options: nosniff` | server + `/api/` | 阻止浏览器按内容嗅探改类型 |
| `Referrer-Policy: no-referrer` | server + `/api/` | 不向外部泄露内部路径 |
| `X-Frame-Options: SAMEORIGIN` | server + `/api/` | 防被第三方页面嵌框 |

根因修复（下载强制 `attachment`、MIME 不再回退到客户端声明）由 **sec-hardening**
在代码侧完成；本部署的 header 是纵深防御，两者不冲突。**如果代码侧修复合入，
这里的 CSP sandbox 仍建议保留**（成本为零，挡住未知的同类问题）。

### 残留限制（如实说明）

- `/api/` 上的 `CSP: sandbox` 会让"在 iframe 里合法预览 HTML"这类用法失效；
  本项目没有该用法，故接受。
- 未给 SPA 的 `index.html` 加 CSP：Milkdown / KaTeX 会注入内联样式，
  严格 CSP 需要 `style-src 'unsafe-inline'` 或 nonce 方案，**必须在真机浏览器
  实测后再定**，本次不盲加（盲加会白屏，且我无法验证）。
- 未加 HSTS：本方案是纯 HTTP 回环，HSTS 无意义且可能污染 `localhost`；
  将来上 TLS 后再加。

### S-1 的部署侧防线

`docker-compose.yml` 对 `APP_MASTER_KEY` / `DB_PASSWORD` / `MYSQL_ROOT_PASSWORD`
使用 `${VAR:?}`（required）而不是 `${VAR:-默认值}`：**没配置就拒绝渲染/启动**，
不会静默退回 `application.yml` 的内置开发密钥。这一条有自动断言：

```
PASS  缺少 APP_MASTER_KEY / DB_PASSWORD 时 compose 拒绝启动（fail-closed）
```

但部署层无法判断"你填进来的值是不是那个公开的默认串"——**真正的 fail-fast
必须在后端代码里做**（主控 m10 已派 sec-crypto，生产 profile 下默认密钥启动失败）。
本仓库的 `.env.example` 用的是显眼的 `__REPLACE_ME_*__` 占位串，不提供可用的
真实默认值，就是为了让"忘了改"这件事在启动时暴露出来。

### M-10 的边界

部署层只加"不会破坏渲染"的头；`Content-Security-Policy` 的完整策略与
`HSTS` 归代码侧过滤器（sec-hardening）决定并实测，避免部署层与代码层给出
互相矛盾的策略。

---

## 五、已知缺陷 / 风险（不是"待办"，是现在就存在的）

1. ~~**`sql/schema.sql` 中文注释是双重编码乱码**~~ → **主控复核后判定：不成立**。
   文件是合法 UTF-8（Python 严格解码通过，无 BOM；`主键` 的实际字节为
   `e4 b8 bb e9 94 ae`）。`COMMENT '涓婚敭...'` 只是 PowerShell 控制台默认编码的
   显示假象，不是文件内容问题。无需修改 `sql/schema.sql`。
2. **`.gitignore` 未包含 `.env`**。复制 `.env.example` 后存在误提交真实凭据的风险；
   本切片不能改根 `.gitignore`，已在 README 显著提示并上报主控。
3. **仓库没有根 `README.md`**，本次按派单补充了最小 README（只写部署入口）。
4. **`sql/seed_demo.sql` 会写入演示账号**（`Password123!`）。仅适合本机演示；
   非本机环境应移除该挂载（README 与 01 文档都写了做法）。
5. **后端镜像构建需要外网**（Maven Central / npm registry）。完全离线环境需要预置
   `~/.m2` 与 npm cache，或改用宿主构建产物；当前 compose 未提供离线构建变体。
6. **Compose 版本门槛**：`configs.content` 需 ≥ 2.24。低于此版本有降级方案（见 05 §2）。
7. **数据卷命名是显式的**（`xiaozhaios-mysql-data` 等），不随目录名变化；
   若同时跑多个项目实例，务必改 `COMPOSE_PROJECT_NAME`，否则会共用同一套卷。

---

## 六、复验命令（谁来都能重跑）

```bash
# 0) 环境（有 Docker 时）
docker --version && docker compose version

# 1) 配置层
docker compose config >/dev/null && echo CORE_OK
docker compose -f docker-compose.yml -f docker-compose.extras.yml \
      --profile extras config >/dev/null && echo EXTRAS_OK

# 2) 静态约束（58 条）
python docs/deployment/tools/check-deploy.py --docker

# 3) 真机启动（需要 Docker；本机未做）
docker compose up -d --build
docker compose ps
curl -fsS http://127.0.0.1:5173/api/v1/sys/health
```

第 3 步一旦跑通，请把输出补进本文档，并把上面「NOT_TESTED」对应项划掉——
**在那之前，"能启动"只能算设计目标，不是事实。**
