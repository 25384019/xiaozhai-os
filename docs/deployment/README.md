# XiaoZhaiOS · 部署与运维（docs/deployment）

本目录是「怎么把 XiaoZhaiOS 在这台机器上跑起来、怎么备份、丢了怎么恢复、
坏了怎么查」的唯一入口。所有路径与命令都以**仓库根目录**为基准。

> **先说清楚验证边界（不美化）**：
> 交付时这台机器**没有安装 Docker**（`docker` 命令不存在，`C:\Program Files\Docker`
> 也不存在），因此**没有任何容器被真正启动过**。本次交付提供的是：
> ① 可复现的 compose 配置 + ② 可重复执行的静态校验（真的跑过，输出见
> [06-VALIDATION.md](06-VALIDATION.md)）。凡是需要 Docker 才能证明的项，一律在
> 06 号文档里标 **NOT_TESTED**，不写成"已验证"。

## 一、文件清单

| 路径 | 作用 |
|---|---|
| `docker-compose.yml` | 核心运行环境（MySQL / 后端 / 前端），默认启动集合 |
| `docker-compose.extras.yml` | 可选组件（Qdrant / Adminer），`--profile extras` 才启动 |
| `.env.example` | 全部真实使用的环境变量，全是占位值，可直接提交 |
| `docs/deployment/tools/check-deploy.py` | 58 条静态断言：端口回环、镜像固定、核心不依赖可选组件、fail-closed、安全头等 |

## 二、五件事去哪看

| 要做的事 | 文档 |
|---|---|
| 第一次在本机启动（容器 / 纯本机两种路径） | [01-LOCAL-START.md](01-LOCAL-START.md) |
| 开/关 Qdrant 等可选组件、扩展组件怎么加 | [02-OPTIONAL-COMPONENTS.md](02-OPTIONAL-COMPONENTS.md) |
| 数据备份（数据库 / 附件 / 主密钥） | [03-BACKUP.md](03-BACKUP.md) |
| 恢复（新机器重建 / 回滚 / 密钥对不上） | [04-RESTORE.md](04-RESTORE.md) |
| 故障排查（起不来、端口冲突、时区、SSE、413…） | [05-TROUBLESHOOTING.md](05-TROUBLESHOOTING.md) |
| 校验记录、镜像来源与摘要、**未验证清单** | [06-VALIDATION.md](06-VALIDATION.md) |

## 三、最短路径（三行）

```bash
cp .env.example .env      # 然后至少改 APP_MASTER_KEY / MYSQL_ROOT_PASSWORD / DB_PASSWORD
docker compose up -d --build
# 打开 http://127.0.0.1:5173 ，健康检查 http://127.0.0.1:5173/api/v1/sys/health
```

启动后浏览器访问的是**回环地址**，不是 `0.0.0.0`：本方案按验收要求只允许本机访问，
不存在公网暴露，也不产生任何云资源费用。

## 四、交付边界（本次切片只改这些文件）

- 允许：`docker-compose.yml`、`docker-compose.*.yml`、`.env.example`、`docs/deployment/**`、README 部署小节。
- **未改**：`backend/**`、`frontend/**`、`sql/**`、`docs/development/**`。所以本文档只描述
  现状，不靠改代码去"让部署变简单"。
- 因此 Dockerfile / nginx 站点配置**内联在 compose 里**（`build.dockerfile_inline`、
  `configs.content`），既满足边界，也保证一个仓库文件即完整可复现。

## 五、两个需要主控/他人补的缺口（不在本切片边界内）

1. **`.gitignore` 里没有 `.env`**（当前只有 `backend/target/`、`frontend/node_modules/`、
   `frontend/dist/`、`data/`、`*.log`、`.idea/`、`.vscode/`）。复制 `.env.example` 成 `.env`
   后请先 `git status` 确认它没被跟踪，或由主控在 `.gitignore` 加一行 `.env`。
2. **`sql/seed_demo.sql` 会插入演示账号**（`demo_alice` / `demo_bob` / `demo_admin`，
   口令 `Password123!`）。首次初始化会把它们写进库。**仅供本机演示**；如果这套 compose
   要用于任何非本机环境，应把 `02-seed-demo.sql` 的挂载去掉（改 `docker-compose.yml`
   里那一行 volume 即可，属部署配置范围）。
