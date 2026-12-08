# 02 · 可选组件（extras profile）与解耦规则

## 一、为什么要把可选组件拆出去

P0 基线明确写着：`Zero Redis / Zero Qdrant / Zero MinIO / Zero Quartz`（见
`sql/schema.sql` 文件头）。而知识库语义检索又需要 Qdrant 这样的外部组件。
所以本项目的部署立场是：

> **MySQL + 后端 + 前端 = 核心，必须永远能独立起来；Qdrant 等 = 可选增强，
> 不装、装坏、连不上，都只能让对应能力降级，不能让核心启动失败。**

## 二、拆分方式（以及为什么不是"给 core 也加 profile"）

```
docker-compose.yml          # core：mysql / backend / frontend（无 profiles，默认）
docker-compose.extras.yml   # extras：qdrant / adminer（profiles: ["extras"]）
```

- **core 服务不带 `profiles`**。Compose 的语义是"带 profile 的服务只有在显式
  启用时才启动"；如果给 core 也加 `profiles: [core]`，那么裸 `docker compose up -d`
  会**一个服务都不起**——这会把"可复现启动"变成"必须先记住加参数"。
- **extras 每个服务都带 `profiles: ["extras"]`**，且 core 的 `depends_on` 里
  **没有** qdrant/adminer。这两条有自动断言（见 06 号文档）：

```
PASS  core 渲染结果恰好是 {mysql, backend, frontend}
PASS  可选组件不在 core 渲染结果里
PASS  核心服务 backend 不依赖 extras 组件  -> ['mysql']
PASS  核心服务 frontend 不依赖 extras 组件 -> ['backend']
PASS  extras 服务 qdrant 声明 profiles: [extras]
```

## 三、启用 / 关闭

```bash
# 1) 先起 core
docker compose up -d

# 2) 叠加 extras（两个 -f 顺序不能反：先 core 再 extras，网络/卷由 core 创建）
docker compose -f docker-compose.yml -f docker-compose.extras.yml \
               --profile extras up -d

# 只起某一个可选组件
docker compose -f docker-compose.yml -f docker-compose.extras.yml \
               --profile extras up -d qdrant

# 关掉 extras（core 继续跑）
docker compose -f docker-compose.yml -f docker-compose.extras.yml \
               --profile extras stop qdrant adminer

# 删掉 extras 容器（保留 qdrant 数据卷）
docker compose -f docker-compose.yml -f docker-compose.extras.yml \
               --profile extras rm -sf qdrant adminer
```

单独用 `-f docker-compose.extras.yml` 启动会报 `network xiaozhaios-data not found`
——这是刻意的：**可选组件不负责创建核心运行环境**。

## 四、Qdrant（语义检索，可选）

| 项 | 值 |
|---|---|
| 镜像 | `qdrant/qdrant:v1.15.4`（Docker Hub 官方 `qdrant/qdrant`；manifest 摘要 `sha256:6ac4807063bbecddca0250bfbcff52acf18c22263b904d12919349e6d0a408f1`） |
| 宿主端口 | `127.0.0.1:6333`（REST + Dashboard）、`127.0.0.1:6334`（gRPC） |
| 数据卷 | `xiaozhaios-qdrant-data` → `/qdrant/storage` |
| 内部地址 | 后端用 `http://qdrant:6333`（同在 `data` 网络） |
| 鉴权 | 默认不开；需要时取消 `docker-compose.extras.yml` 里 `QDRANT__SERVICE__API_KEY` 注释，并把同一个 key 配给后端 |

**验收要求的"仅 127.0.0.1 绑定"**是硬约束：port 映射左侧显式写 `127.0.0.1`，
由 `check-deploy.py` 断言，改了会 FAIL。容器内 `QDRANT__SERVICE__HOST=0.0.0.0`
是**容器网络内**监听（否则宿主端口映射不进来），不是宿主暴露。

就绪检查（官方镜像没承诺内置 curl/wget，所以没配 healthcheck，用宿主侧探测）：

```bash
curl -fsS http://127.0.0.1:6333/healthz        # 期望 "healthz check passed"
curl -fsS http://127.0.0.1:6333/collections    # 期望 {"result":{"collections":[]},...}
```

### 与后端的关系（**已合入，状态已更新**）

- **知识库升级已合入主分支**（提交 `1b4625f` / merge `3cd4822`）。后端现在**会读取**
  Qdrant 配置（`kb/vector/QdrantClient`、`kb/config/KbVectorProperties`），
  `.env.example` 里的 `QDRANT_*` 项已生效。
- 配置项与起效条件：
  - `QDRANT_URL` 只允许本机/内网（`QdrantAddressPolicy` 拒绝公网与 `0.0.0.0`）。
  - 语义检索默认**不开启**：未配置 embedding 端点/密钥时走纯关键词。
  - 向量索引表已随 schema 追加（`kb_vector_index` / `kb_tag` / `kb_doc_tag` / `kb_doc_link`），
    当前真实库共 43 张表。
- **降级语义**（已实测成立）：Qdrant 关了/连不上 → 检索走 MySQL ngram 关键词，
  响应明确 `mode=KEYWORD_FALLBACK`，不伪装成向量检索；`/vector/status` 如实报
  `qdrantAvailable=false`。
- 仍未验证：Qdrant 真实写入与向量召回的正向链路（需真实实例 + embedding 端点），
  当前登记为 `NOT_TESTED`。

## 五、Adminer（数据库网页客户端，可选，仅调试）

| 项 | 值 |
|---|---|
| 镜像 | `adminer:4.8.1`（Docker Hub 官方 `library/adminer`；摘要 `sha256:34d37131366c5aa84e1693dbed48593ed6f95fb450b576c1a7a59d3a9c9e8802`） |
| 访问 | `http://127.0.0.1:8081`，服务器填 `mysql`，用户 `root`/`xiaozhaios` 均可 |
| 风险 | 它等价于**数据库全权**（可执行任意 SQL）。所以：只绑回环、只在 extras 下、`restart: "no"`、用完 `rm -sf` |

## 六、以后要加别的可选组件（比如 MinIO、OCR 服务）

按同一套规则加，不要碰 core：

1. 新服务只写进 `docker-compose.extras.yml`（或新建 `docker-compose.<name>.yml`），
   必须带 `profiles: ["extras"]`；
2. 镜像写**具体版本号**，并在 `docs/deployment/06-VALIDATION.md` 的镜像表里补一行
   （来源 + 摘要），禁止 `latest`；
3. 对外端口一律 `${SOMETHING_BIND:-127.0.0.1:端口}`，不写 `0.0.0.0`；
4. **不许**给 core 服务加 `depends_on` 指向它；后端必须能在它缺席时降级；
5. 组件数据落在自己的命名卷上（`xiaozhaios-<name>-data`），便于单独备份/清理；
6. 改完跑一遍静态校验，确认没有破坏解耦：

```bash
python docs/deployment/tools/check-deploy.py --docker
# 或：--compose-bin <独立 compose 路径> / --rendered-core/--rendered-extras 离线校验
```
