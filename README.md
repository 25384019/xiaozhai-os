# XiaoZhaiOS

个人智能知识管理 & 综合服务平台（P0）：知识库、AI 对话/Agent、任务、文件、
音乐、扩展与系统管理。

- 后端：Spring Boot 3.3.5 / Java 17 / MyBatis-Plus 3.5.9 / MySQL
- 前端：Vue 3.5 / Vite / Pinia / vue-router（Liquid Precision V4 双主题）

## 目录

```
backend/     Spring Boot 服务（默认 8080）
frontend/    Vue 3 前端（开发模式 5173）
sql/         schema.sql（39 张表）+ seed_demo.sql（演示数据）
docs/        需求、实现复核、部署文档
```

## 部署（本机）

只在本机回环运行，不涉及公网与云资源。

```bash
cp .env.example .env          # 先改 APP_MASTER_KEY / MYSQL_ROOT_PASSWORD / DB_PASSWORD
docker compose up -d --build  # 前端 http://127.0.0.1:5173
```

- 完整说明：[docs/deployment/README.md](docs/deployment/README.md)
- 本地启动（含不用 Docker 的路径）：[docs/deployment/01-LOCAL-START.md](docs/deployment/01-LOCAL-START.md)
- 可选组件（Qdrant 等，默认不启用）：[docs/deployment/02-OPTIONAL-COMPONENTS.md](docs/deployment/02-OPTIONAL-COMPONENTS.md)
- 备份 / 恢复 / 排障：[03](docs/deployment/03-BACKUP.md) / [04](docs/deployment/04-RESTORE.md) / [05](docs/deployment/05-TROUBLESHOOTING.md)
- 校验记录与未验证项：[docs/deployment/06-VALIDATION.md](docs/deployment/06-VALIDATION.md)

> 交付时本机未安装 Docker，容器启动属 **NOT_TESTED**；已验证的是 compose
> 语法/插值/合并与 58 条静态约束断言（详见 06 号文档）。
> 安全说明：本方案是**同源部署**（静态站点与 `/api` 共用 `127.0.0.1:5173`），
> 因此安全审计的 M-1（文件内联回放）按高危处理，部署侧已加
> `CSP: sandbox` + `nosniff` 缓解，根因仍在代码侧修。

## 开发

```bash
cd backend  && mvn -DskipTests package     # 或 IDE 直接跑 XiaoZhaiOsApplication
cd frontend && npm ci && npm run dev       # 已配置 /api → 127.0.0.1:8080 代理
```