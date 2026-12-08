# VALIDATION-REPORT · 验证报告

> 生成时间：2026-12-08 · 最终提交 `b5ee974`（master）
> 原则：**只记录真实执行过的验证**。未执行的一律标 `NOT_TESTED` 并说明原因与补偿证据。

---

## 一、构建与测试

### 后端（后端 = Spring Boot 3.3.5 / Java 17 / Maven 多模块）

| 项 | 命令 | 结果 |
|---|---|---|
| 编译+单测 | `mvn -o test` | **Tests run: 274, Failures: 0, Errors: 0, Skipped: 14 — BUILD SUCCESS** |
| P0 补证据集成测试 | `mvn -o -Dtest=P0PartialVerifyIT -Dxiaozhai.it.p0verify=true test` | **Tests run: 7, Failures: 0, Errors: 0, Skipped: 0 — BUILD SUCCESS** |
| 跳过项 | `TaskReliabilityIntegrationTest`（10）等 | 需独立 schema，默认 skip，非失败 |

**测试数量演进（全程未削弱任何既有断言）**

| 阶段 | 用例数 | 增量来源 |
|---|---|---|
| 基线 `dc3433a` | 69（10 skip） | 原始 |
| 知识库升级 | 94（10 skip） | +25 kb |
| Agent/MCP/记忆 | 139（10 skip） | +45 |
| 安全加固 B | 162（10 skip） | +23 |
| 主密钥环 | 201（14 skip） | +39 |
| P0 尾巴 | 223（14 skip） | +22 |
| 安全中危收尾 | 254（14 skip） | +31 |
| 安全收尾复审 | 271（14 skip） | +17 |
| 预算超限修复 | **274（14 skip）** | +3 |
| 双工作者租约并发证据 | **274（14 skip）** | 新增 `TaskDualWorkerConcurrencyIT`（默认 skip，需独立 schema），不增加默认执行数 |

验证方式：`git diff --name-only <基线> HEAD -- backend/src/test` 确认既有测试文件未被削弱；
两处语义调整（`KernelFoundationTest` 的 allowlist→privateAllowlist、`P0PartialVerifyIT#agent004StepBudget`
的 `stepRows<=2`→`==3` + 5 条更强断言）均在对应成员汇报中逐条说明理由，且属**收紧**而非放宽。

### 前端（Vue 3.5 / Vite 5 / TypeScript）

| 项 | 命令 | 结果 |
|---|---|---|
| 生产构建 | `npm run build` | **EXIT=0**，`✓ built in 16.37s` |

已知提示（非错误）：`KnowledgeGraph` 1.43MB、`MarkdownEditor` 1.20MB 超过 500KB 告警阈值。
两者均已用 `defineAsyncComponent` **懒加载**（仅打开对应面板时加载），不影响首屏；进一步拆分登记为后续优化。

---

## 二、端到端验证（真实启动 + 真实 HTTP）

所有 E2E 均在**独立 schema + 独立端口**上进行，全程未触碰共享 `8080`，验证后清理。

| 场景 | 方式 | 结果 |
|---|---|---|
| 知识库混合检索降级 | 8092 + `xiaozhaios_kbup` | 无 Qdrant 时 `mode=KEYWORD_FALLBACK`；`/vector/status` 如实报 `qdrantAvailable=false`；索引状态 `FAILED:1` 不伪装 |
| 知识图谱真实关系 | 同上 | `nodes=4 edges=3 docs=3 tags=1`，含 DOC_TAG 与双向 DOC_LINK |
| 越权隔离 | 同上 | demo_bob 读 demo_alice 文档 → **HTTP 404** |
| 文档解析 | 同上 | DOCX → 400 明确 UNSUPPORTED；TXT → 200 正常 |
| 登录限流 | 8093 + `xiaozhaios_sechard` | 3×401 → 第 4 次 **429 + Retry-After:60**；其他用户不误锁 |
| 授权撤销不回滚 | 同上 | 撤销 6 条 → 重登录 → **ACTIVE=0**，6 条 REVOKED 保留 |
| 上传回放防护 | 同上 | `evil.html`（声明 text/html）→ **attachment + nosniff**；PNG 伪称 text/html → 仍判 `image/png` inline |
| planSteps 通道 | 同上 | 带 planSteps → **403**，请求不落库；无 planSteps → 201 |
| AGENT 模式建任务 | 8094 + `xiaozhaios_chatfix` | `taskRunId=tsk_...` → `GET /tasks/runs/{id}` 200 QUEUED；DB 有 `CHAT_AGENT` + `agent_run PENDING` |
| QA 模式零写入 | 同上 | task_run 前后均为 0，`linked_task_run_id` 为 NULL |
| 计时器到期通知 | 同上 | 2 秒计时读 3 次全 `COMPLETED`，通知 **total=1**；45 分钟计时拨到期后 `PATCH PAUSE`→409，通知仍 1 行 |

### 共享实例状态说明（重要）

共享 `8080` 运行的是**早于 HEAD 的旧构建**，实测：

```
GET /api/v1/kb/graph        -> 404   (HEAD 代码中存在)
GET /api/v1/sys/crypto/status -> 404 (HEAD 代码中存在)
GET /api/v1/mcp/servers     -> 404   (HEAD 代码中存在)
GET /api/v1/kb/bases        -> 200
GET /api/v1/sys/config      -> 200
```

因此**未**把旧实例的 200 当作 HEAD 的通过证据；HEAD 判定以「代码 + 单测」为主，运行期只作基线回归。
若需运行期证据代表 HEAD，必须重启一次（本报告未执行，标 `NOT_TESTED`）。

---

## 三、安全验证（详见 SECURITY-REVIEW.md）

| 级别 | 修复前 | 修复后 |
|---|---|---|
| 严重 | 1（S-1 主密钥默认值无校验） | **0** |
| 高 | 3（H-1 轮换失效 / H-2 无限流 / H-3 授权回滚） | **0** |
| 中 | 10 | M-1/M-3/M-4/M-5/M-7/M-10 **已修**；M-6/M-8/M-9 **已修**；**M-2 部分缓解（仍属遗留风险）** |

**各项真实状态**（不虚报）：
- M-2（SSRF DNS rebinding TOCTOU）：**部分缓解、仍属遗留风险**。allowlist 命中已不再跳过地址校验、
  `private:` 已收窄（元数据 169.254.169.254 / 0.0.0.0/8 / CGNAT 永拒）、不再错误收紧 DNS 正缓存 TTL；
  但 JDK17 `java.net.http` 会在连接期重解析域名，**校验与连接之间的 rebinding 窗口无法在本仓库闭合**。
  原「返回已校验 IP 直连 / 连接后 assertPeerAllowed」是零调用的死代码，已删除。闭环需改为自实现「已校验 IP 直连 + 保留 Host/SNI」。
- M-6（检索片段/记忆拼 prompt）：**已修**。数据边界区块 + 容量上限 + 注入特征标注；
  并修复了「摘录自带 `</untrusted_data>` / `---- 数据结束 ----` / `[SUSPICIOUS]` / 自带 `1. ` 可自闭合逃逸」。
- M-8（审计脱敏）：**已修**。敏感键名黑名单 + 值形态识别 + 递归；工具回执 `sanitizeArgs` 统一走 `AuditSanitizer`。
- M-9（异常原文回传）：**已修**。对外稳定错误码 + 通用文案，原始异常只进日志（traceId 关联）；
  顺带修 `provider/spi/OpenAiCompatibleProvider` 的异常消息回传。

**新增安全能力**：主密钥环 + 生产 fail-fast + 幂等重加密 + 登录限流 + 上传 MIME 强制 + 安全响应头 + JSON-Schema 参数校验。

---

## 四、P0 验收复核（详见 P0-REVERIFY.md）

HEAD 上 47 条逐条核验并由后续实测更新：

| 结果 | 条数 | 说明 |
|---|---:|---|
| **PASS** | **41** | 原 32 + 后续已实测升级 |
| **PARTIAL** | **3** | AC-MUSIC-003、AC-AGENT-007（模拟 DISPATCHED 恢复）、AC-TASK-005（DB 租约竞争 + 模拟接管） |
| **FAIL** | **0** | — |
| **NOT_VERIFIED** | **3** | AC-PROV-006、AC-AGENT-003、AC-EXT-005 |

证据索引：`P0-REVERIFY.md` 的原逐条复核以 `027e484` 为基线，文首/相关条目附本轮及后续补证更新；当前统计已反映补证后的分类。`P0-VERIFY-2.md` 保存另一组后续补测记录（正文保留当时的 AC-AGENT-004 PARTIAL 结论，开头附最终升级说明）。

---

## 五、NOT_TESTED 清单（诚实登记）

| 项 | 缺失条件 | 补偿证据 |
|---|---|---|
| 重启 8080 到 HEAD 后的运行期复核 | 未获授权重启共享实例 | 全部判定基于代码+单测；E2E 已在独立实例覆盖 |
| Qdrant 真实写入/向量召回正向链路 | 本机无 Qdrant 实例 + 无 embedding 端点 | 降级路径已实测；地址策略有单测 |
| 真实模型供应商语义质量 | 无真实 API 凭据（仅 mock） | 模型适配层有单测；mock 链路端到端通过 |
| 真实第三方 MCP 服务端互操作 | 本机无外部 MCP 实例 | 用 JDK 假 MCP 服务器验证协议行为（含真实请求计数） |
| Docker 镜像构建与容器启动 | 本机未安装 Docker | compose `config` 解析 EXIT=0；58 条静态断言 PASS |
| 多实例并发下计时器只提醒一次 | 未起双 JVM 对打 | 单测模拟「条件更新影响 0 行」+ 唯一键兜底 |
| 任务执行至 SUCCEEDED 完整链路 | 需调度器跑完整规划/工具链 | 断言到 QUEUED/PENDING；既有 Agent 链路有测试覆盖 |
| M-2 SSRF 连接期 rebinding 窗口的真实闭环 | JDK17 `java.net.http` 无法注入自定义 DNS 解析器 / 无法在连接后读对端地址 | 已如实标「部分缓解、仍属遗留风险」；已删除零调用的死代码；闭环需改为「已校验 IP 直连 + 保留 Host/SNI」自实现 |
| 前端 npm audit | 离线约束 | 已登记 9 条公告与缓解措施（DECISION-LOG D-007） |

---

## 六、复现命令

```powershell
# 后端全量测试
cd E:\java-training\workspace\backend
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.3\plugins\maven\lib\maven3\bin\mvn.cmd" -o test

# 前端构建
cd E:\java-training\workspace\frontend
npm run build

# 部署配置静态校验（无 Docker 也可）
cd E:\java-training\workspace
python docs\deployment\tools\check-deploy.py
```

> Maven 不在 PATH，需用绝对路径；`-o` 为离线模式（依赖已在本地仓库）。
