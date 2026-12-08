# 知识库专业能力升级（kb-upgrade 交付说明）

> 范围：仅在既有 MySQL 权威库之上**增量**实现，保持现有 ngram 全文检索与全部 KB API 契约不变。
> 归属：swarm 成员 `kb-upgrade`（schema.sql 唯一写手）。可改边界：`backend/src/main/java/com/xiaozhaios/kb/**`、`backend/src/test/java/com/xiaozhaios/kb/**`、`sql/schema.sql` 末尾追加。

## 1. 新增能力总览

| 能力 | 入口 | 说明 |
|---|---|---|
| 可选语义检索（Qdrant） | `POST /api/v1/kb/search/hybrid` | 关键词 + 向量 RRF 融合；Qdrant 不可用自动降级并回传 `mode` |
| 索引运维 | `GET /vector/status`、`GET /vector/consistency`、`POST /vector/rebuild`、`POST /vector/retry` | 状态查询、一致性核对、全量重建、失败重试 |
| 文档解析适配 | `GET /parser/capabilities` + `POST /documents/import` | TXT/MD/HTML 原生；DOCX/PDF 返回 UNSUPPORTED |
| 知识图谱 | `GET /api/v1/kb/graph` | 真实文档-标签-双向链接节点/边 |
| 标签 | `GET/POST /api/v1/kb/tags`、`POST/GET /documents/{docId}/tags` | 按 owner 隔离 |
| 双向链接 | `GET /api/v1/kb/documents/{docId}/links` | 正文 `[[目标]]` / `[[doc:id]]` 解析 |

**向后兼容**：原 `POST /api/v1/kb/search` 响应仅新增 `mode` 字段（值为 `KEYWORD`），既有 `indexStatus`/`items` 不变；`GetDocument` 等契约未改。

## 2. Qdrant 可选语义检索

### 2.1 调用方式（零新增依赖）
- JDK 17 `java.net.http.HttpClient` + 现有 Jackson `ObjectMapper` 调用 Qdrant REST（默认 `127.0.0.1:6333`）。
- 代码：`kb/vector/QdrantClient.java`、`ConfiguredEmbeddingClient.java`、`VectorSearchService.java`、`RrfFusion.java`、`QdrantAddressPolicy.java`。

### 2.2 Embedding 与密钥
- 可配置 OpenAI 兼容端点：`xiaozhai.kb.vector.embedding.base-url` / `model` / `dimension`。
- API Key **不落配置文件明文**：优先读环境变量（`api-key-env`，默认 `KB_EMBEDDING_API_KEY`）；否则经现有 `SecretVaultService`（AES-GCM 加密库）按 `secret-ref-id` + `owner-id` 解密。
- `embedding.mock=true` 为内置确定性哈希向量，模型版本记为 `mock-hash-v1`，**仅离线验证**，绝不冒充真实语义模型。

### 2.3 索引生命周期
- 切片复用现有 `MarkdownChunker`；向量写入 Qdrant，payload 含 `ownerId/kbId/docId/revisionId/revisionNo/chunkId/headingPath/charStart/charEnd`。
- **增量更新**：写新修订前按 `docId` 清理旧向量，保证只保留当前修订。
- **文档删除**：`onDocumentDeleted` 按 `docId` 清理向量。
- **索引状态**：`kb_vector_index` 记录 `vector_state/model_version/dimension/point_count/retry_count/last_error`。
- **失败重试**：`embedWithRetry` 指数退避（可重试异常），超限记 `FAILED`；后台任务 `KbIndexBackgroundTask` 周期重试。
- **模型版本记录**：状态表 `model_version` 与响应 `modelVersion` 一致；一致性核对会发现版本漂移。

### 2.4 混合检索与 RRF
- 关键词通道始终执行（复用 `KbService.keywordSearchChunks`，即 MySQL ngram，行为不变）。
- 向量通道可选；RRF：`score(d)=Σ 1/(60+rank_i(d))`，详见 `RrfFusion`。
- 每条结果带 `docId`（来源文档）、`revisionId`（内容版本）、`channels`（命中通道）、`score`。

### 2.5 降级与权限（硬约束）
- `mode` 三态：`KEYWORD` / `HYBRID` / `KEYWORD_FALLBACK`。Qdrant 或 Embedding 不可用 → `KEYWORD_FALLBACK`，**不伪装成向量检索**。
- 服务端复核：向量命中逐条校验 `docId` 属主、文档 `ACTIVE`、`currentRevisionId == chunk.revisionId`，正文以 DB 为准；越权/过期命中直接丢弃。
- Qdrant 地址强校验：`QdrantAddressPolicy` 只允许本机/内网（RFC1918/ULA/loopback），**拒绝公网与通配地址 0.0.0.0**。

## 3. DocumentParser 统一适配
- 接口：`kb/parser/DocumentParser.java`（`supports` / `parse`，返回 `OK|UNSUPPORTED|FAILED`）。
- 原生实现：`NativeDocumentParser`（TXT/MD 直取 UTF-8；HTML 正则剥离 script/style/标签、反转义实体、标题转 Markdown 标题）。
- 预留扩展点：`UnsupportedDocumentParser`（DOCX/PDF 返回 `UNSUPPORTED`，**不伪解析**）。
- 注册中心：`DocumentParserRegistry`（按文件名后缀优先、MIME 兜底路由；新增格式只需注册 Bean）。

## 4. 知识图谱（真实数据）
- 数据来源：`kb_doc_tag`（文档-标签）、`kb_doc_link`（文档-文档，`[[目标]]` 解析，双向落边）。
- 无任何随机/模拟数据；无数据即为空图。
- 标签/链接维护在文档创建/更新时自动重建；标签通过接口显式维护。

## 5. 索引后台任务与一致性
- `KbIndexBackgroundTask`：复用平台 `@Scheduled`（未引入 Quartz），默认关闭时零开销，周期重试 `FAILED` 索引。
- `consistencyCheck`：比对 ACTIVE 文档当前修订与向量状态，输出 `missing`（缺失/待索引/失败）与 `stale`（已删除/跳过/模型版本漂移）。

## 6. Schema 变更（仅追加，未破坏既有 39 张表）
追加于 `sql/schema.sql` 末尾（`CREATE TABLE IF NOT EXISTS`）：
- `kb_vector_index`：向量索引状态。
- `kb_tag`：标签。
- `kb_doc_tag`：文档-标签关联。
- `kb_doc_link`：文档双向链接。

## 7. 配置项（默认关闭）

`xiaozhai.kb.vector.*` 全部内建默认值于 `KbVectorProperties`（`enabled=false`），**无需改动全局 `application.yml`**。
需要启用时通过 Spring Boot 宽松绑定，任选其一：

- 环境变量：`KB_VECTOR_ENABLED=true`、`KB_QDRANT_URL=http://127.0.0.1:6333`、`KB_EMBEDDING_BASE_URL=...`、`KB_EMBEDDING_MODEL=...`、`KB_EMBEDDING_API_KEY_ENV=KB_EMBEDDING_API_KEY`；
- 启动参数：`--xiaozhai.kb.vector.enabled=true --xiaozhai.kb.vector.qdrant-url=...`。

关闭时检索完全走 MySQL ngram，无任何向量副作用；开关打开但 Qdrant 不可用时自动降级（见 §2.5）。

## 8. 测试与验证
- 单测：`RrfFusionTest`（RRF 排序）、`HybridSearchFallbackTest`（降级 + 权限过滤）、`DocumentParserTest`（解析/UNSUPPORTED）、`WikiLinkParserTest`（链接解析）、`QdrantAddressPolicyTest`（内网地址策略）。
- 端到端（独立 schema `xiaozhaios_kbup` + 端口 8092，未触碰共享 8080）：
  - 无 Qdrant：`/search/hybrid` 返回 `mode=KEYWORD_FALLBACK`；`/vector/status` 如实 `failed` 计数。
  - 图谱：真实 4 节点 3 边；双向链接 OUT/IN；跨用户越权 404。
  - 导入：DOCX → 400 UNSUPPORTED；TXT → 200 正常。

## 9. NOT_TESTED（有 Qdrant 才能验证）
- Qdrant 真实建库/写入/向量召回的**正向**链路（本机无 Qdrant 实例）。
- 真实 embedding 端点的语义召回质量与维度自动探测（当前以 mock 向量验证管线连通性）。
