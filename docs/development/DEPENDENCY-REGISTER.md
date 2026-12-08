# DEPENDENCY-REGISTER · 依赖登记与开源组件决策

- 建立时间：2026-12-08
- 依据：调研报告 `XiaoZhaiOS 开源对接优化调研.pdf`（11 页）＋ 本机实际源码核实
- 纪律：**报告不是安装清单**。报告第 1 页自述「未能读取子目录源码（pom.xml / package.json / schema.sql）」，
  故其版本、性能、许可结论一律重新核实后才可采信。

## 一、决策口径

| 决策 | 含义 |
|---|---|
| **采用** | 本轮实际接入，有测试或构建证据 |
| **已有能力覆盖** | 现有自研代码已满足，不重复引入 |
| **延后** | 有价值但需前置条件（凭据/授权/资源），登记路线 |
| **拒绝** | 违反约束（替换自研核心、许可风险、隐性付费、破坏架构） |

## 二、已核实事实（本机命令输出，非报告转述）

### 现有依赖（已从构建文件读取，未做任何升级）
- 后端：Spring Boot **3.3.5** ／ Java **17.0.6** ／ MyBatis-Plus **3.5.9** ／ MySQL Connector/J ／ Lombok(optional)
- 前端：Vue **3.5.13** ／ TypeScript **5.6.3** ／ Vite **5.4.11** ／ Pinia **2.2.6** ／ vue-router **4.4.5**
- 数据库：本机 MySQL **9.3.0**（设计文档写 8.0，实际 9.3，未据此迁移）
- 全仓检索 `mathml|katex|shiki|milkdown|reka|motion|qdrant|mcp`：**零命中** → 这些能力全部未接入

### 候选组件实际版本与许可（`npm view` 实测）

| 包 | 实测版本 | 许可 |
|---|---|---|
| reka-ui | 2.12.0 | MIT |
| motion-v | 2.13.0 | MIT |
| shiki | 4.6.1 | MIT |
| @antv/g6 | 5.1.1 | MIT |
| @tanstack/vue-virtual | 3.13.58 | MIT |
| dexie | 4.4.7 | Apache-2.0 |
| katex | 0.19.1 | MIT |
| markdown-it | 15.0.3 | MIT |
| @milkdown/vue | 7.24.0 | MIT |
| @milkdown/crepe | 7.24.0 | MIT |

### 对报告的关键纠正

| 报告说法 | 核实结果 | 影响 |
|---|---|---|
| Milkdown Crepe「内置流式 AI 辅助编辑与内联 Diff 审阅浮层（支持自定义模型供应商）」 | Crepe 的 `dependencies` 实际为 vue/clsx/katex/dompurify/codemirror/remark-math/@milkdown/kit/@codemirror/*/prosemirror-virtual-cursor，**无任何 AI 包** | AI 辅助编辑必须用 XiaoZhaiOS 自有模型 API + 编辑器扩展实现，**不得宣称是 Milkdown 内置能力** |
| Milkdown 版本 v7.23.x | 实测最新 **7.24.0** | 按 7.24.0 锁定 |
| Shiki v3 | 实测最新 **4.6.1** | 按实际版本接入，不写死 v3 |
| Reka UI v2+ | 实测 **2.12.0** | 采用 |
| Qdrant v1.20.2 | 本地未部署，**无法核实** | 标 NOT_VERIFIED，接入按官方 REST 契约实现 |
| Spring AI 2.0 需 Boot 4.x / LangChain4j 需 Boot 3.5+ | 本工程是 **Boot 3.3.5**，LangChain4j 的 Boot 3.5+ 门槛同样不满足 | 两者**均不采用**，见下 |

## 三、决策清单

### 后端

| 组件 | 决策 | 理由 |
|---|---|---|
| Qdrant（语义检索） | **采用（可选/可降级）** | 现有 MySQL 9.x 无服务端向量索引，是真实能力断层。仅作派生索引，MySQL 保持权威；以 JDK HttpClient 直连 REST，**零新增 Maven 依赖**；不可用时降级 ngram 关键词检索并显式标注检索模式 |
| MCP 客户端 | **采用（默认关闭）** | 契约要求「标准 MCP 客户端适配」。JSON-RPC 2.0 over Streamable HTTP 用 JDK 自实现，**零新增依赖**；强制经过自有权限网关，禁止绕过 |
| DocumentParser | **采用（自研薄适配层）** | TXT/MD/HTML 原生零依赖实现；DOCX/PDF 预留扩展点。不引入 Tika（传递依赖体积大、需单独安全核对） |
| LangChain4j | **拒绝（本轮）** | 官方 Starter 要求 Boot 3.5+，本工程 3.3.5；且会与自研 Agent Harness/AiModelClient 形成第二套工具调用抽象。现有 `AiModelClient` + `OpenAiCompatibleProvider` 已覆盖 Chat/流式/错误分类 |
| Spring AI 2.0 | **拒绝** | 强绑定 Boot 4.x / Framework 7 / Jackson 3，与 Boot 3.3.5 不兼容 |
| Bifrost / New API / LiteLLM 网关 | **延后** | 现有自研 OpenAI 兼容适配器已满足多供应商；加网关属于部署形态变更，需用户授权再评估 |
| LightRAG | **延后** | 需求允许「预留 AI 实体提取接口」。本轮图谱用真实文档-标签-链接关系，不造假数据 |
| Mem0 | **拒绝（本轮）** | 契约明确「不得建立第二套相互冲突的权威记忆库」。现有 mem_entry/mem_usage_log 已覆盖，仅做增强 |
| Docling / MinerU | **延后** | 重型 Python 服务，契约标注「本阶段不强制部署」 |
| Meilisearch | **延后** | 契约「暂不强制接入」；命令面板优先复用现有 MySQL 检索 |
| Google Tink | **拒绝** | 现有 `AesGcmCryptoService` 已是 AES-256-GCM + 随机 IV + keyVersion，安全且已实测；替换无收益 |
| Sa-Token | **拒绝** | 会与 Spring Security 形成双认证体系，契约明令禁止 |
| Milvus | **拒绝** | 资源开销远超个人工作台定位，且 Milvus Lite 与 JVM 运行时割裂 |

### 前端

| 组件 | 决策 | 理由 |
|---|---|---|
| Milkdown Crepe 7.24.0 | **采用（唯一编辑器）** | 原生 Vue 3 绑定、原生 KaTeX/CodeMirror/斜杠命令，MIT。禁用其它编辑器避免多套并存 |
| Reka UI 2.12.0 | **采用（按需）** | 无头原语补齐焦点管理/ESC/键盘导航/ARIA，零样式侵入，不破坏 Liquid Precision V4；**不整体重写已有组件** |
| motion-v 2.13.0 | **采用（按需）** | 仅用于新能力（如新浮层/新列表）；**不替换**已在工作且已支持 prefers-reduced-motion 的 CSS 动效 |
| Shiki 4.6.1 | **采用** | 流式代码高亮，避免流式期间重解析闪烁 |
| KaTeX 0.19.1 | **采用** | 数学公式渲染（经 Milkdown 依赖，另对消息渲染直接使用） |
| @antv/g6 5.1.1 | **采用** | 知识图谱可视化，真实关系数据 |
| @tanstack/vue-virtual | **按需采用** | 仅在实测确有长列表性能问题时接入 |
| dexie | **按需采用** | 仅当草稿量超出 localStorage 上限时 |
| Vue Flow | **拒绝/延后** | 与 G6 职责重叠，契约禁止同功能重复引入 |
| Tiptap / Vditor | **拒绝** | 已选 Milkdown 作为唯一编辑器 |
| Element Plus 等中后台组件库 | **拒绝** | 会破坏设计语言 |
| tldraw v4+ | **拒绝** | Source-Available，生产强制 License Key |
| Excalidraw | **拒绝** | 绑定 React，Vue 工程集成成本高 |
| Tauri 2 | **延后** | 桌面形态属重大变更，需用户授权 |

## 四、新增依赖登记表

> 只在真实 `pom.xml` / `package.json` 发生改动后填写，并附构建证据。

| # | 组件 | 版本 | 许可 | 位置 | 新增理由 | 替代方案 | 状态 |
|---|---|---|---|---|---|---|---|
| — | （待实施后填写） | | | | | | |

## 五、安全与合规约束

1. 不提交真实 API Key、密码、私人数据。
2. Qdrant / MCP 端点默认仅本机或内网，禁止裸露公网。
3. 所有 MCP 工具调用经 XiaoZhaiOS 权限网关与审计。
4. 镜像版本禁止用 `latest`，必须固定并核对官方来源。
5. AGPL 组件（如未来接入 Garage/Readeck/Vikunja）只以未修改的官方容器独立运行，经标准网络接口调用。
