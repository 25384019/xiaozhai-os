# XiaoZhaiOS

个人智能知识管理与综合服务工作台（Glass Workspace）。

## 项目结构

- `backend/` — Spring Boot + MyBatis-Plus + MySQL 后端服务
- `frontend/` — Vue 3 + TypeScript + Vite + Pinia 前端应用（双主题液态玻璃 UI、沉浸式 ASCII 水母 AI 对话、物理邻近放大 Dock、Liquid Precision V4 控件体系）
- `sql/` — 数据库建表脚本 (`schema.sql`) 与演示种子数据 (`seed_demo.sql`)
- `docs/` — 架构设计与交付文档
- `XiaoZhai-UI/` — XiaoZhai UI v0.4.0 动效与微交互原型参考库

## 快速启动

### 1. 初始化数据库
在 MySQL 中依次导入 `sql/schema.sql` 和 `sql/seed_demo.sql`。

### 2. 启动后端
```bash
cd backend
mvn spring-boot:run
```
默认监听 `http://127.0.0.1:8080`（可通过环境变量 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`、`APP_MASTER_KEY` 覆盖配置）。

### 3. 启动前端
```bash
cd frontend
npm install
npm run dev
```
默认访问 `http://127.0.0.1:5173`，演示账号：`demo_alice` / `Password123!`。
