# XiaoZhaiOS P0 数据库结构、事务、并发与数据一致性审查报告

> **审查者**：Agent-04（`agent-db`）
> **审查对象**：MySQL `127.0.0.1:3307` / 库 `xiaozhaios`，对照 `E:\java-training\workspace\sql\schema.sql`（39 表 DDL）
> **审查方式**：**只读审查**（`SELECT` / `information_schema` / `EXPLAIN`）+ **事务内可回滚验证**（`START TRANSACTION … ROLLBACK`）
> **审查时间**：2026-12-07 16:53 ~ 17:50（UTC+8）
> **可写范围**：仅 `docs/implementation-review/db/`（报告 + `evidence/` 原始 SQL 与输出）
>
> **⚠️ 数据快照时点**：本报告中引用的行数/行内容均为 **2026-12-07 17:20 ~ 17:30（UTC+8）** 的快照。该库是**共享联调环境**，其他成员仍在并发跑用例（`task_run` / `auth_approval` / `kb_document` 行数会漂移），
> **结构、约束、索引、隔离规则、并发语义的结论不随时间变化**；仅「当前有多少行」这类数字会变，复核时请以 `evidence/` 里的原始输出为准。

---

## 0. 结论速览

| 维度 | 结论 | 一句话 |
|---|---|---|
| **A. 结构与 DDL 一致性** | **PASS** | 39/39 表名一致，逐表列数/索引数/类型/可空性/默认值全部一致；`ft_kb_chunk_text` 全文索引存在且 `WITH PARSER ngram`；36 张私有表均有 `owner_id`（缺的 3 张是全局表，符合设计） |
| **B. 事务与一致性** | **PASS**（4/4 硬指标全绿） | 删文/旧修订即刻不可搜、3 处乐观锁拒绝旧版本、租约互斥只有 1 个节点能抢到、配额 CHECK 真实生效 |
| **C. 数据隔离** | **PASS** | 14 条跨用户串数据规则全部 0 违规；alice 对 bob 的任何资源可见性均为 0 |
| **D. 脏数据扫描** | **PASS** | 25 条孤儿/悬挂引用检查全部 0；16 条业务语义检查全部 0 |
| **综合判定** | **PARTIAL** | 一致性硬指标全绿，但发现 **1 个高危（时区混写导致 API 时间错 8 小时）**、**2 个中危（崩溃恢复缺口 / 并发首建 500）**、**3 个低危**，均非结构性问题，属实现层缺陷 |

**核心事实**：数据库**结构与约束层面完全可信**——39 表零偏差、3 个 CHECK 全部硬生效（`ERROR 3819`）、乐观锁与租约互斥在真实并发下被正确串行化。**问题全部出在应用层写入语义**，最严重的是 `created_at` / `updated_at` 存在 UTC 与本地(+08) 两种写入基准（详见 §5）。

---

## 1. 环境与审查方法

### 1.1 环境事实（`evidence/a1_structure-output.txt` §A1/A7、`…/o1_on_update_mechanism-output.txt` §O4）

```sql
SELECT VERSION(), @@port, @@ngram_token_size;
-- 9.3.0 | 3307 | 2

SELECT @@session.time_zone, @@global.time_zone, NOW(3), UTC_TIMESTAMP(3),
       TIMESTAMPDIFF(HOUR, UTC_TIMESTAMP(3), NOW(3));
-- SYSTEM | SYSTEM | 2026-12-07 17:44:38.018 | 2026-12-07 09:44:38.018 | 8
```

| 项 | 值 | 备注 |
|---|---|---|
| MySQL | 9.3.0（官方 MySQL93，未改动） | 服务未启停 |
| 库 | `xiaozhaios` | 表数 39 |
| 引擎/字符集 | 全 39 表 `InnoDB` / `utf8mb4_0900_ai_ci` | 完全一致 |
| 事务隔离级别 | `REPEATABLE-READ`（默认） | 乐观锁依赖此级别 + 条件 UPDATE |
| `autocommit` | 1 | 业务方法由 `@Transactional` 包裹 |
| DB 会话时区 | `SYSTEM` → **+08:00** | ⚠️ 这是 §5 时区混写的根因之一 |
| `ngram_token_size` | 2 | 中文双字起可命中，**单字不可** |
| 外键 | **0 条** | schema.sql 设计即「不建 FK、靠应用层 + CHECK 保证」 |

### 1.2 为什么敢写「真实并发」而不是「看起来对」

- 所有写操作都在**显式事务**内完成，**末尾一律 `ROLLBACK`**，每段脚本收尾都再查一次原值确认**零留痕**（见每份 `*-output.txt` 末尾的「回滚后确认」）。
- 并发用例用**两个独立 mysql 客户端进程**真并发，配合 `SLEEP(3)` 持锁 + `innodb_lock_wait_timeout=2` 制造重叠窗口，观察真实锁等待行为（`ERROR 1205`）。
- 结构比对用脚本 `evidence/cmp_schema.py` 解析 `schema.sql` 与 `mysqldump --no-data` 的实际 DDL，**逐列比对 type/nullable/default、逐索引比对 unique/columns/parser**，不是肉眼扫。

### 1.3 证据文件索引

| 文件 | 内容 |
|---|---|
| `evidence/actual-schema.sql` | 实际 DDL 全量 dump（`mysqldump --no-data`，39 表） |
| `evidence/cmp_schema.py` / `schema-diff.json` | 设计 DDL vs 实际 DDL 的结构比对脚本与结构化结果 |
| `evidence/a1_structure.sql` + `-output.txt` | 表数/引擎/字符集/FK/CHECK/owner_id/FULLTEXT/ngram/EXPLAIN/逐表列索引统计 |
| `evidence/_structure_table.md` | 39 表逐表核对表（本报告 §2 直接引用） |
| `evidence/b1_delete_unsearchable.sql`、`b1b_delete_in_tx.sql`、`b1c_old_revision.sql`（+output） | 删文/旧修订不可搜 |
| `evidence/b2a_kb_document_version.sql`、`b2b_mem_entry_version.sql`、`b2d_music_queue_version.sql`（+output） | 三处乐观锁 |
| `evidence/b2c-concurrent-A/B.sql` + `b2c-A/B-output.txt` | 乐观锁真并发（锁等待超时） |
| `evidence/b3a_lease_sequential.sql`、`b3b-lease-concurrent-A/B.sql`（+output） | 租约互斥（顺序 + 真并发） |
| `evidence/b4_quota_check.sql`、`b4b_other_checks.sql`、`h1_quota_conditional_update.sql`（+output） | 3 个 CHECK + 配额条件更新语义 |
| `evidence/c1_isolation.sql` + `-output.txt` | 隔离抽查（owner 分布 / 14 条串数据规则 / 越权可见性 / 用户资源计数） |
| `evidence/d1_dirty_data.sql` + `-output.txt` | 孤儿扫描（25 条）+ 业务语义扫描（16 条） |
| `evidence/e1_business_consistency.sql` + `-output.txt` | 配额账实一致 / last_seq 一致 / 审批状态 / 唯一键冲突 / 枚举越界 |
| `evidence/f1_crash_recovery_gap.sql` + `-output.txt` | 崩溃恢复缺口（事务内模拟 + 反证） |
| `evidence/g1_race_conditions.sql` + `-output.txt` | 并发首建撞唯一键（ERROR 1062） |
| `evidence/i1_timezone_scan.sql`、`j1_timezone_corrected.sql`、`j2_all_tables_tz.txt`、`k1_updated_at_basis.sql`、`o1_on_update_mechanism.sql`（+output） | 时区混写全量取证与机制证明 |
| `evidence/n1_index_status_gap.sql` + `-output.txt` | `index_status=INDEXED` 但 0 分片 |
| `evidence/m1_waiting_approval_spin.txt` | WAITING_APPROVAL 被 2s 调度器空转抢占实测 |

---

## 2. A. 结构与 DDL 一致性核对（39 表逐表）

### 2.1 总校验

```sql
SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='xiaozhaios';
-- 39  ✅（任务书要求 39）
```

脚本比对结果（`evidence/schema-diff.json` + `cmp_schema.py` 输出）：

```
ref tables : 39
act tables : 39
missing in DB : []
extra in DB   : []
tables with diffs : 3   ← 全部为「书写形式差异」，语义等价，见 §2.3
```

- **表名**：设计 39 = 实际 39，**无缺失、无多余**。
- **列定义**：39 表逐列比对 `type` / `nullable` / `default` / `auto_increment`，**0 处实质差异**。
- **索引**：39 表逐索引比对 `PRIMARY/UNIQUE/KEY/FULLTEXT` 的类别、列顺序、`WITH PARSER`，**0 处实质差异**。

### 2.2 39 表逐表核对表

> 判定口径：`字段完整` = 列名集合、列类型、可空性、默认值全部与 `schema.sql` 一致；`索引完整` = 索引名、类别（PRIMARY/UNIQUE/KEY/FULLTEXT）、列顺序、全文解析器全部一致。

| # | 表名 | schema.sql 列数 | 实际列数 | 期望索引数 | 实际索引数 | 字段完整 | 索引完整 | 备注 |
|---|---|---|---|---|---|---|---|---|
| 1 | `agent_plan` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 2 | `agent_run` | 17 | 17 | 3 | 3 | ✅ | ✅ |  |
| 3 | `agent_step` | 16 | 16 | 3 | 3 | ✅ | ✅ |  |
| 4 | `ai_model_usage` | 17 | 17 | 2 | 2 | ✅ | ✅ |  |
| 5 | `ai_provider_config` | 12 | 12 | 2 | 2 | ✅ | ✅ |  |
| 6 | `auth_approval` | 15 | 15 | 2 | 2 | ✅ | ✅ |  |
| 7 | `auth_grant` | 12 | 12 | 2 | 2 | ✅ | ✅ |  |
| 8 | `auth_session` | 9 | 9 | 3 | 3 | ✅ | ✅ |  |
| 9 | `chat_message` | 15 | 15 | 3 | 3 | ✅ | ✅ |  |
| 10 | `chat_session` | 9 | 9 | 2 | 2 | ✅ | ✅ |  |
| 11 | `chat_stream_event` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 12 | `ext_tool_definition` | 13 | 13 | 2 | 2 | ✅ | ✅ | 全局表，无 `owner_id`（符合设计） |
| 13 | `ext_tool_user_state` | 8 | 8 | 2 | 2 | ✅ | ✅ |  |
| 14 | `file_folder` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 15 | `file_object` | 16 | 16 | 2 | 2 | ✅ | ✅ |  |
| 16 | `file_version` | 10 | 10 | 3 | 3 | ✅ | ✅ |  |
| 17 | `file_workspace` | 7 | 7 | 2 | 2 | ✅ | ✅ | CHECK 括号展开，语义一致 |
| 18 | `kb_base` | 7 | 7 | 2 | 2 | ✅ | ✅ |  |
| 19 | `kb_chunk` | 10 | 10 | 4 | 4 | ✅ | ✅ | 全文索引形式差异，见 §2.3 |
| 20 | `kb_document` | 13 | 13 | 2 | 2 | ✅ | ✅ |  |
| 21 | `kb_folder` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 22 | `kb_revision` | 11 | 11 | 3 | 3 | ✅ | ✅ |  |
| 23 | `mem_entry` | 20 | 20 | 2 | 2 | ✅ | ✅ |  |
| 24 | `mem_usage_log` | 8 | 8 | 3 | 3 | ✅ | ✅ |  |
| 25 | `music_queue_state` | 11 | 11 | 2 | 2 | ✅ | ✅ | CHECK 括号展开，语义一致 |
| 26 | `music_track` | 12 | 12 | 3 | 3 | ✅ | ✅ |  |
| 27 | `prod_timer_session` | 11 | 11 | 2 | 2 | ✅ | ✅ |  |
| 28 | `sys_audit_event` | 15 | 15 | 4 | 4 | ✅ | ✅ | `owner_id` 可空（系统级审计，符合设计） |
| 29 | `sys_config` | 6 | 6 | 1 | 1 | ✅ | ✅ | 全局表，无 `owner_id`（符合设计） |
| 30 | `sys_idempotency_record` | 10 | 10 | 2 | 2 | ✅ | ✅ |  |
| 31 | `sys_secret_vault` | 10 | 10 | 3 | 3 | ✅ | ✅ |  |
| 32 | `sys_user` | 9 | 9 | 2 | 2 | ✅ | ✅ | 身份主表，无 `owner_id`（自身即主体） |
| 33 | `task_event_log` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |
| 34 | `task_manual_todo` | 8 | 8 | 2 | 2 | ✅ | ✅ |  |
| 35 | `task_run` | 19 | 19 | 4 | 4 | ✅ | ✅ | 租约三列 + `idx_task_run_status_lease` 齐备 |
| 36 | `tool_invocation_attempt` | 14 | 14 | 3 | 3 | ✅ | ✅ |  |
| 37 | `ws_app_registry` | 6 | 6 | 2 | 2 | ✅ | ✅ |  |
| 38 | `ws_notification` | 10 | 10 | 2 | 2 | ✅ | ✅ |  |
| 39 | `ws_recent_app` | 7 | 7 | 3 | 3 | ✅ | ✅ |  |

**结论：39/39 全绿。**

### 2.3 3 处 diff 逐一裁定（均为语义等价，**非缺陷**）

| 表 | diff 内容 | 裁定 |
|---|---|---|
| `file_workspace`、`kb_chunk`、`music_queue_state` | `schema.sql` 写 `CHECK (a AND b)`，`information_schema.check_constraints` 回显 `((a) and (b))` | **等价**。MySQL 会把 CHECK 表达式规范化加括号并小写化 `AND`，属存储回显差异 |
| `kb_chunk` | `schema.sql` 写 `FULLTEXT KEY … WITH PARSER ngram`；`SHOW CREATE TABLE` 回显 `/*!50100 WITH PARSER \`ngram\` */` | **等价**。`mysqldump` / `SHOW CREATE TABLE` 对 FULLTEXT 解析器用版本注释包裹（`!50100` = MySQL ≥5.1.0 生效），实际解析器就是 `ngram` |

### 2.4 全文索引专项（任务 A.3）

```sql
SELECT table_name, index_name, index_type, GROUP_CONCAT(column_name ORDER BY seq_in_index)
FROM information_schema.statistics
WHERE table_schema='xiaozhaios' AND index_type='FULLTEXT'
GROUP BY table_name,index_name,index_type;
-- kb_chunk | ft_kb_chunk_text | FULLTEXT | chunk_text   ✅ 全库唯一全文索引
```

`SHOW CREATE TABLE kb_chunk` 实测输出（`evidence/a1_structure-output.txt` §A6）：

```sql
FULLTEXT KEY `ft_kb_chunk_text` (`chunk_text`) /*!50100 WITH PARSER `ngram` */ ,
CONSTRAINT `chk_kb_chunk_offsets` CHECK (((`char_start` >= 0) and (`char_start` < `char_end`)))
```

- ✅ 索引名 `ft_kb_chunk_text` 存在
- ✅ 列 `chunk_text`
- ✅ **`WITH PARSER ngram` 确实生效**（不是普通 FULLTEXT）
- ✅ `ngram_token_size = 2`

**ngram 行为实测（重要，影响检索预期）**：

| 检索词 | 全文命中 | LIKE 命中 | 说明 |
|---|---|---|---|
| `北`（单字） | **0** | 4 | ⚠️ `ngram_token_size=2` → **单字无法全文命中** |
| `北极`（双字） | 3 | — | ✅ 符合预期 |
| `北极星`（三字） | 3 | — | ✅ |

> **风险提示**：单字检索必须靠 `KbService.search` 的空结果 LIKE 兜底才能命中（`KbService.java:502-507`），且此时 `indexStatus` 仍返回 `HEALTHY`（因为全文查询没抛异常，只是没命中）——**语义上「没命中」和「索引不可用」被混为一谈**。见风险 R6。

**执行计划（`evidence/a1_structure-output.txt` §A9）**：

```
id | table | type   | key                    | rows | Extra
1  | c     | ref    | idx_kb_chunk_owner_doc | 1    | Using where; Using filesort
1  | d     | eq_ref | PRIMARY                | 1    | Using where
```

优化器选了 `idx_kb_chunk_owner_doc`（owner 隔离优先）而不是 `ft_kb_chunk_text`——**在 P0 数据量（7 行）下这是正确选择**；当 `kb_chunk` 涨到数万行后优化器会改走 FULLTEXT。当前 `Using filesort` 来自 `ORDER BY MATCH(...)`，P0 可接受。

### 2.5 owner_id 专项（任务 A.4）

```sql
-- 36 张表有 owner_id
SELECT table_name FROM information_schema.columns
WHERE table_schema='xiaozhaios' AND column_name='owner_id';
-- 36 行

-- 缺 owner_id 的只有 3 张
-- ext_tool_definition（全局工具目录）
-- sys_config（全局配置）
-- sys_user（用户主表本身）
```

| 检查项 | 结果 |
|---|---|
| 有 `owner_id` 的表 | **36 / 39** |
| 缺 `owner_id` 的表 | 3 张，**全部为全局表/主体表，符合 schema.sql 设计** |
| `owner_id` 可空性 | 35 张 `NOT NULL`；仅 `sys_audit_event` 为 `NULL`（系统级审计允许 `owner_id=NULL`，schema 注释明确「系统级审计可空」）→ **符合设计** |
| `owner_id` 是否为索引首列 | **36/36 全部为某索引的 `seq_in_index = 1`** → 所有按 owner 过滤的查询都能走索引，隔离查询无全表扫 |

> 结论：**私有表 100% 有 owner_id，且 100% 有以 owner_id 打头的索引**。这是隔离性能与正确性的双重保障。

---

## 3. B. 事务与一致性验证（4 项硬指标）

### 3.1 B.1 文档删除即不可搜 —— **PASS**

被测 SQL 取自生产代码 `backend/src/main/resources/mapper/core/CoreKbChunkMapper.xml:7-17`（`activeChunkJoin`）逐字符同构。

#### 用例 1：`status='DELETED'` 即刻过滤（事务内改状态→同 SQL 复查→回滚）

目标文档 `doc_0edf55a66a3b49528a30cf200d55b7b9`（ACTIVE，当前修订 `rev_3785aab7…`，3 个分片，含正文「今天完成了 XiaoZhaiOS 的 P0 集成验证」）

```sql
-- 删除前
SELECT c.chunk_id, c.revision_id, c.char_start, c.char_end
FROM kb_chunk c INNER JOIN kb_document d ON d.doc_id = c.doc_id
WHERE c.owner_id='usr_demo_alice' AND d.status='ACTIVE'
  AND d.current_revision_id = c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE);
```
命中了当前修订的分片（见 `evidence/b1b_delete_in_tx-output.txt` §1）。

```sql
START TRANSACTION;
UPDATE kb_document SET status='DELETED', deleted_at=NOW(3), updated_at=NOW(3)
 WHERE doc_id='doc_0edf55a66a3b49528a30cf200d55b7b9' AND status='ACTIVE';
-- deleted_rows = 1

-- 同一检索 SQL 立刻复查
SELECT COUNT(*) FROM kb_chunk c INNER JOIN kb_document d ON d.doc_id=c.doc_id
WHERE c.owner_id='usr_demo_alice' AND d.status='ACTIVE'
  AND d.current_revision_id=c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+集成验证*' IN BOOLEAN MODE);
-- hits_after_delete = 0   ✅

-- 对照：去掉 d.status 约束 → 仍能命中 1 行（证明分片没被物理删，只是被过滤掉）
SELECT COUNT(*) … WHERE 不含 d.status='ACTIVE' …
-- hits_without_status_filter = 1   ✅
ROLLBACK;
-- 回滚后 status 恢复 ACTIVE ✅
```

| 断言 | 结果 |
|---|---|
| 删除前可命中 | ✅ 命中当前修订分片 |
| `status='DELETED'` 后同一 SQL 命中数 | **0** ✅ |
| 去掉 status 约束后命中数 | **1**（证明是「过滤」不是「物理删除」）✅ |
| 事务回滚后状态恢复 | ✅ `ACTIVE` |

> **设计评价**：删除是**逻辑删除 + 检索侧 join 过滤**（`kb_chunk` 数据保留，可追溯），而不是物理删分片。检索 SQL 强制 `INNER JOIN kb_document` + 双约束，**索引与锁定解耦**，删文即刻不可搜且无需重建索引。这是正确做法。

#### 用例 2：旧修订不可搜（`current_revision_id = revision_id` 约束）

目标文档 `doc_e555115f1527407691216752a01c72ac`（ACTIVE）：
- 当前修订 `rev_dda81df12e0c478bb10127253d9ad1d9`（改写后：`# 已改写，原词消失了`）→ **0 分片**
- 旧修订 `rev_bf1d1edabf2f44e6921a1b15c4a3d3d4` → **1 分片**，含独有词「引用定位4301」

```sql
-- 1) 生产 SQL（含 current_revision_id 约束）
SELECT COUNT(*) FROM kb_chunk c INNER JOIN kb_document d ON d.doc_id=c.doc_id
WHERE c.owner_id='usr_demo_alice' AND d.status='ACTIVE'
  AND d.current_revision_id=c.revision_id
  AND MATCH(c.chunk_text) AGAINST('+引用定位4301*' IN BOOLEAN MODE);
-- hits_with_current_revision_filter = 0   ✅

-- 2) 对照：去掉 current_revision_id 约束
SELECT c.chunk_id, c.revision_id, LEFT(c.chunk_text,30)
FROM kb_chunk c INNER JOIN kb_document d ON d.doc_id=c.doc_id
WHERE c.owner_id='usr_demo_alice' AND d.status='ACTIVE'
  AND MATCH(c.chunk_text) AGAINST('+引用定位4301*' IN BOOLEAN MODE);
-- 命中 1 行：chk_9ba26d89… | rev_bf1d1eda… | 引用定位4301 是用于引用定位验证的独有词。  ✅

-- 3) LIKE 兜底分支（searchLike）同样受双约束保护
-- like_hits_with_filters = 0（有约束）/ like_hits_without_rev_filter = 1（无约束）✅
```

| 断言 | 结果 |
|---|---|
| 旧修订分片存在（可被索引命中） | ✅ 1 行 |
| 生产 SQL（含 `current_revision_id` 约束） | **0** ✅ |
| LIKE 兜底分支同样被过滤 | **0** ✅ |

> **结论**：`status='ACTIVE' AND current_revision_id = revision_id` **双约束真实生效**，两条检索分支（FULLTEXT / LIKE）都受保护。**文档删除、修订改写都不会留下可搜索的残影。**

---

### 3.2 B.2 乐观锁（3 处）—— **PASS**

#### 3.2.1 `kb_document.version`（`KbService.updateDocument` 同构）

```sql
-- ① 陈旧版本（version-1=0）条件更新
START TRANSACTION;
UPDATE kb_document SET title=title, version = 0 + 1, updated_at=NOW(3)
 WHERE doc_id='doc_4a41ccce88ac44e7a52f54ba29cec451' AND version=0 AND status='ACTIVE';
SELECT ROW_COUNT() AS affected_rows_stale;   -- 0   ✅ 旧版本被拒
ROLLBACK;

-- ② 正确版本（version=1）
START TRANSACTION;
UPDATE … WHERE doc_id='doc_4a41…' AND version=1 AND status='ACTIVE';
SELECT ROW_COUNT() AS affected_rows_correct;  -- 1   ✅ 正确版本放行
SELECT version AS version_inside_tx …;        -- 2
ROLLBACK;
-- 回滚后 version 仍为 1 ✅

-- ③ 同一版本连做两次（模拟两个请求先后到达、都持旧 version）
START TRANSACTION;
UPDATE … WHERE version=1 …;  -- req1_rows = 1
UPDATE … WHERE version=1 …;  -- req2_rows = 0  ✅ 第二个请求被拒（不丢失更新）
ROLLBACK;
```

#### 3.2.2 `mem_entry.version`（`MemoryService.patch` / `revoke` 同构）

| 用例 | SQL 条件 | 期望 | 实测 |
|---|---|---|---|
| PATCH 陈旧版本 | `version=0`（旧）+ `owner=alice` | 0 行 | **0** ✅ |
| DELETE(撤销) 陈旧版本 | `version=0` + `owner=alice` | 0 行 | **0** ✅ |
| 跨用户（正确 version 但 owner=bob） | `version=1` + `owner=bob` | 0 行 | **0** ✅（隔离 + 乐观锁双重约束） |
| 正确 version + 正确 owner | `version=1` + `owner=alice` | 1 行 | **1** ✅（`version` 变 2，回滚后仍 1） |

#### 3.2.3 `music_queue_state.version`（`MusicService.updateQueue` 同构）

表当前为**空态**（0 行），故在事务内构造临时行验证：

```sql
START TRANSACTION;
INSERT INTO music_queue_state (…, version) VALUES ('mqs_dbaudit_probe', …, 1);
UPDATE … SET current_index=1, version=version+1 WHERE queue_id='mqs_dbaudit_probe' AND version=1;
-- first_update_rows = 1     ✅
UPDATE … SET current_index=2, version=version+1 WHERE queue_id='mqs_dbaudit_probe' AND version=1;
-- stale_update_rows = 0     ✅ 旧版本被拒
SELECT version, current_index …;  -- version=2, current_index=1（旧写未生效）✅
ROLLBACK;
-- 回滚后 rows_after=2, probe_rows_left=0（零留痕）✅
```

#### 3.2.4 真并发写（两个独立客户端 + 锁等待）

| 会话 | 行为 | 实测 |
|---|---|---|
| A | 先 `UPDATE … WHERE version=1` 拿到行锁，`SLEEP(3)` | `session_A_rows = 1`（A 成功） |
| B | 同时 `UPDATE … WHERE version=1`，`innodb_lock_wait_timeout=2` | **`ERROR 1205 (HY000): Lock wait timeout exceeded`** ✅ |
| 收尾 | A 回滚 | 文档 `version` 仍为 **1**，`status='ACTIVE'`（零留痕）✅ |

> **结论**：DB 行锁 + 条件 UPDATE 把并发写**串行化**，后到者在锁等待超时后被拒（不是静默丢失更新，而是明确报错）。`REPEATABLE-READ` 下没有出现「两个都更新成功」。**乐观锁在 DB 层是可信的。**

---

### 3.3 B.3 租约互斥（`task_run.lease_version`）—— **PASS**

被测 SQL 取自 `backend/src/main/java/com/xiaozhaios/task/mapper/TaskRunMapper.java:42-53`（`acquireLease`）原文结构。

#### 顺序抢占（`evidence/b3a_lease_sequential-output.txt`）

```sql
START TRANSACTION;
UPDATE task_run SET status='QUEUED', sub_status=NULL, lease_owner=NULL,
       lease_version=0, lease_expires_at=NULL WHERE task_run_id='tsk_cf6bb9c7…';

-- ① 节点 A 抢占（lease_version=0）
UPDATE task_run SET status='RUNNING', lease_owner='node-A', lease_version=lease_version+1,
       lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)
 WHERE task_run_id='tsk_cf6bb9c7…' AND lease_version=0
   AND (status='QUEUED' OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
-- nodeA_rows = 1   ✅

-- ② 节点 B 用同一 lease_version=0 抢占
-- nodeB_rows = 0   ✅ 被 A 抢先

-- ③ 租约未过期时，另一个节点用「正确」version=1 也不能抢
-- nodeC_rows_before_expiry = 0   ✅（租约到期时间是硬闸门）

-- ④ 把租约置为过去 → 故障接管成功
-- nodeC_rows_after_expiry = 1    ✅（崩溃后其它节点可接管）
ROLLBACK;
-- 回滚后：SUCCEEDED / lease_owner=NULL / lease_version=35（原值）✅
```

| 断言 | 结果 |
|---|---|
| 首个抢占者成功 | **1 行** ✅ |
| 同 version 的第二个抢占者 | **0 行** ✅ |
| 租约未过期时不同 version 也抢不到 | **0 行** ✅ |
| 租约过期后可接管（故障恢复） | **1 行** ✅ |
| 事务回滚零留痕 | ✅ |

#### 真并发抢占（`evidence/b3b-A-output.txt` / `b3b-B-output.txt`）

| 会话 | 行为 | 实测 |
|---|---|---|
| A | 置 QUEUED → 抢占 → `SLEEP(3)` 持锁 | `nodeA_acquired_rows = 1` ✅ |
| B | 同时抢占，`innodb_lock_wait_timeout=2` | **`ERROR 1205`** ✅ |
| 收尾 | 回滚 | 全表 24 行 `task_run` 状态复原，`lease_owner` 全为 `NULL` ✅ |

#### 实际数据佐证（生产数据只读，快照 17:26；共享环境下行数会漂移）

```sql
SELECT status, sub_status, COUNT(*) rows_cnt, SUM(lease_owner IS NOT NULL) with_lease_owner
FROM task_run GROUP BY status, sub_status;
```

| status | sub_status | 行数 | 持租约数 | 判定 |
|---|---|---|---|---|
| `SUCCEEDED` | NULL | 8（17:45 复查 13） | **0** | ✅ 终态已释放 |
| `FAILED` | NULL | 5 | **0** | ✅ 终态已释放 |
| `CANCELLED` | NULL | 6（17:45 复查 6） | **0** | ✅ 终态已释放 |
| `RUNNING` | `WAITING_APPROVAL` | 1 | **0** | ✅ 挂起时主动释放 |
| `RUNNING` | `WAITING_CLARIFICATION` | 7（17:45 复查 9） | **0** | ✅ 挂起时主动释放 |
| `RUNNING` | `NULL` | **0** | — | ✅ 无「崩溃残留」行（R2 的前提） |

> **全表 `with_lease_owner` 恒为 0**，说明「执行完/挂起时释放租约」的收尾逻辑在真实数据里是生效的（不是只写在代码里）。**没有任何僵尸租约。**

> **`lease_owner` 在所有终态与挂起态均为 NULL**，说明「执行完/挂起时释放租约」的收尾逻辑在真实数据里是生效的（不是只写在代码里）。**没有任何僵尸租约。**

> ⚠️ 但见风险 **R2（崩溃恢复缺口）**：`RUNNING + sub_status IS NULL + 租约过期`这种状态**不会被 `selectRunnable` 扫到**。当前库里为 0 行（撞上窗口期才会产生），属于**潜在缺陷**，实测已通过事务内模拟证实。

---

### 3.4 B.4 配额约束 `used_bytes <= quota_bytes` —— **PASS（双重保障）**

#### 3.4.1 CHECK 约束硬生效（`evidence/b4-output.txt`）

```sql
-- 现状
SELECT workspace_id, used_bytes, quota_bytes, quota_bytes-used_bytes AS headroom
FROM file_workspace;
-- fws_alice_default | 32440 | 1073741824 | 1073709384
-- fws_bob_default   |    69 | 1073741824 | 1073741755

-- 越界写 1：used_bytes = quota_bytes + 1
START TRANSACTION;
UPDATE file_workspace SET used_bytes = quota_bytes + 1 WHERE workspace_id='fws_alice_default';
-- ❌ ERROR 3819 (HY000): Check constraint 'chk_file_workspace_quota' is violated.   ✅ 被拒
ROLLBACK;

-- 越界写 2：used_bytes = -1
-- ❌ ERROR 3819 … 'chk_file_workspace_quota' is violated.   ✅ 被拒（>=0 也生效）
ROLLBACK;

-- 边界值：used_bytes = quota_bytes（应允许）
-- 成功，used_bytes = 1073741824 = quota_bytes   ✅ 边界允许
ROLLBACK;

-- 回滚后确认：used_bytes 全表恢复（32440 / 0 / 69）✅
```

**另外 2 个 CHECK 同样硬生效**（`evidence/b4b_other_checks-output.txt`）：

| 约束 | 违约用例 | 实测 |
|---|---|---|
| `chk_kb_chunk_offsets`：`char_start >= 0 AND char_start < char_end` | `char_start = char_end` | **ERROR 3819** ✅ |
| 同上 | `char_start = -1` | **ERROR 3819** ✅ |
| `chk_music_queue_volume`：`0.000 <= volume <= 1.000` | `volume = 1.500` | **ERROR 3819** ✅ |
| 同上 | `volume = -0.100` | **ERROR 3819** ✅ |

> **结论：3 个 CHECK 约束 100% 生效**（不是 MySQL 5.7 那种被静默忽略的伪 CHECK）。回滚后原值全部复原，零留痕。

#### 3.4.2 应用层条件 UPDATE 语义（`FileService.java:141-153` 同构）

```sql
-- 配额内（+1 字节）
UPDATE file_workspace SET used_bytes = used_bytes + 1
 WHERE workspace_id='fws_bob_default' AND used_bytes + 1 <= quota_bytes;
-- in_quota_rows = 1     ✅ used_bytes 69 → 70

-- 刚超配额（+headroom+1 字节）
UPDATE file_workspace SET used_bytes = used_bytes + (quota_bytes - used_bytes + 1)
 WHERE workspace_id='fws_bob_default' AND used_bytes + (quota_bytes - used_bytes + 1) <= quota_bytes;
-- over_quota_rows = 0   ✅ used_bytes 仍 69（未变）
-- 对应代码：if (quotaUpdated != 1) → 删落盘文件 + 抛 QUOTA_EXCEEDED(413)

-- 边界（恰好 headroom）
-- boundary_rows = 1     ✅ used_bytes = 1073741824 = quota_bytes
```

> **双重保障成立**：
> 1. **应用层**：`UPDATE … WHERE used_bytes + N <= quota_bytes` 条件更新，`ROW_COUNT() != 1` → 413 并清理落盘文件（不会留孤儿磁盘文件）。
> 2. **DB 层**：即使应用层有 bug（或人工 SQL 写入），`CHECK` 也会硬拒绝（`ERROR 3819`）。
>
> 两条路径互不依赖，属**正确纵深防御**。

---

## 4. C. 数据隔离抽查 —— **PASS**

### 4.1 用户与数据分布（真实数据）

| 用户 | KB 文档 | 文件 | 记忆 | 会话 | 任务 | 供应商 | 授权 | 审批 | 审计 |
|---|---|---|---|---|---|---|---|---|---|
| `demo_admin`（ADMIN） | 0 | 0 | 0 | 0 | 0 | 0 | 6 | 0 | 4 |
| `demo_alice` | 37 | 8 | 25 | 22~23 | 21 | 4 | 7 | 12 | 207 |
| `demo_bob` | 1 | 1 | 1 | 1 | 2 | 1 | 6 | 2 | 31~32 |
| `e2e_user_84191` | 0 | 0 | 0 | 0 | 0 | 0 | 6 | 0 | 2 |

> **观察**：alice 是主力测试账号（数据多），bob 与 e2e 账号各有独立数据；**没有任何表出现「一条记录同时挂在两个用户下」或「某用户的数据出现在别人名下」。**

### 4.2 14 条跨用户串数据规则（全部应为 0）

| # | 规则 | 违规数 |
|---|---|---|
| 1 | `kb_chunk.owner != kb_document.owner` | **0** |
| 2 | `kb_chunk.owner != kb_revision.owner` | **0** |
| 3 | `kb_revision.owner != kb_document.owner` | **0** |
| 4 | `kb_document.owner != kb_base.owner` | **0** |
| 5 | `chat_message.owner != chat_session.owner` | **0** |
| 6 | `chat_stream_event.owner != chat_message.owner` | **0** |
| 7 | `agent_run.owner != task_run.owner` | **0** |
| 8 | `agent_step.owner != agent_run.owner` | **0** |
| 9 | `agent_plan.owner != agent_run.owner` | **0** |
| 10 | `tool_invocation_attempt.owner != agent_run.owner`（经 step 关联） | **0** |
| 11 | `task_event_log.owner != task_run.owner` | **0** |
| 12 | `file_object.owner != file_workspace.owner` | **0** |
| 13 | `file_version.owner != file_object.owner` | **0** |
| 14 | `auth_approval.owner != task_run.owner` | **0** |

> **14/14 全部 0 违规**。父子表 owner 一致性是「隔离是否真的贯穿全链路」的强证据——它证明写入路径每层都带同一个 `ownerId`，不是只在顶层查询时过滤。

### 4.3 越权可见性抽查（alice 视角能否看到 bob 的东西）

| 探针 | 结果 |
|---|---|
| alice 能看到 bob 的 `kb_document` | **0** ✅ |
| alice 能看到 bob 的 `file_object` | **0** ✅ |
| alice 能看到 bob 的 `mem_entry` | **0** ✅ |
| alice 能看到 bob 的 `chat_session` | **0** ✅ |
| alice 能看到 bob 的 `task_run` | **0** ✅ |

### 4.4 owner_id 分布完整性

`evidence/c1_isolation-output.txt` §C0 逐表列出了 `owner_id` 的取值与计数——**每个 owner_id 都能对应到 `sys_user` 的真实用户**（`e2e_user_84191` / `demo_admin` / `demo_alice` / `demo_bob`），**无 NULL、无凭空出现的 owner_id**（§D2 最后一行「所有 owner_id 指向不存在用户」= 0 行佐证）。

> **结论：C 组 PASS。** 私有表 100% 按 `owner_id` 隔离，父子表 owner 100% 一致，越权可见性 0，无脏 owner_id。

---

## 5. D. 脏数据扫描 —— **PASS（0 脏数据）**

### 5.1 任务书要求的 3 个孤儿检查

| 孤儿类型 | 结果 |
|---|---|
| `kb_chunk` → `kb_revision` 不存在 | **0** ✅ |
| `chat_message` → `chat_session` 不存在 | **0** ✅ |
| `agent_step` → `agent_run` 不存在 | **0** ✅ |

### 5.2 扩展孤儿扫描（22 条，全部为 0）

| 关系 | 结果 |
|---|---|
| `kb_chunk` → `kb_document` 不存在 | 0 |
| `kb_chunk.revision` 不属于同 doc（悬挂修订） | 0 |
| `kb_document.current_revision_id` → `kb_revision` 不存在 | 0 |
| `kb_document.current_revision_id` 属于别的文档 | 0 |
| `kb_document` → `kb_base` 不存在 | 0 |
| `kb_revision` → `kb_document` 不存在 | 0 |
| `kb_folder.parent` 不存在 | 0 |
| `file_version` → `file_object` 不存在 | 0 |
| `file_object` → `file_workspace` 不存在 | 0 |
| `file_folder.parent` 不存在 | 0 |
| `chat_stream_event` → `chat_message` 不存在 | 0 |
| `agent_plan` → `agent_run` 不存在 | 0 |
| `agent_run` → `task_run` 不存在 | 0 |
| `tool_invocation_attempt` → `agent_step` 不存在 | 0 |
| `task_event_log` → `task_run` 不存在 | 0 |
| `auth_approval` → `task_run` 不存在（有 taskRunId 时） | 0 |
| `auth_approval` → `agent_step` 不存在（有 stepId 时） | 0 |
| `mem_entry.replaced_by` → `mem_entry` 不存在 | 0 |
| `mem_usage_log` → `mem_entry` 不存在 | 0 |
| `music_track` → `file_object` 不存在 | 0 |
| `ai_provider_config.secret_ref` → `sys_secret_vault` 不存在 | 0 |
| `auth_session` → `sys_user` 不存在 | 0 |
| 所有 `owner_id` 指向不存在用户（逐表汇总） | 0 |

> **`kb_document.current_revision_id 属于别的文档`** 这条尤其重要——它同时验证了「修订不会串文档」。**0 违规。**

### 5.3 业务语义脏数据（16 条，全部为 0）

| 检查 | 结果 |
|---|---|
| `kb_document` ACTIVE 但 `current_revision_id` 为空 | 0 |
| `kb_document` DELETED 但 `deleted_at` 为空 | 0 |
| `kb_document.status` 非法值 | 0 |
| `kb_chunk` 偏移非法（`char_start<0` 或 `>=char_end`） | 0 |
| `task_run` 有 `lease_owner` 但已终态（僵尸租约） | 0 |
| `task_run` 终态但 `finished_at` 为空 | 0 |
| `task_run.status` 非法值 | 0 |
| `agent_run` 终态但 `finished_at` 为空 | 0 |
| `agent_step` SUCCEEDED 但无 `artifact_ref_json` | 0 |
| `mem_entry` REVOKED 但仍允许外发 | 0 |
| `mem_entry` CONFLICT_PENDING 异常堆积 | 0 |
| `auth_session` 已过期但仍 ACTIVE | 0 |
| `auth_session` 非 ACTIVE 但 `token_hash` 重复 | 0 |
| `file_workspace.used_bytes > quota` | 0 |
| `file_object` 配额账实不一致 | 0 |
| `ai_model_usage` 的 `message_id` 悬挂 | **0** |

### 5.4 账实一致性（额外验证，比孤儿检查更严）

```sql
SELECT w.workspace_id, w.used_bytes,
       SUM(CASE WHEN f.status='ACTIVE' THEN f.size_bytes ELSE 0 END) AS active_bytes,
       w.used_bytes - SUM(...) AS delta
FROM file_workspace w LEFT JOIN file_object f ON f.workspace_id=w.workspace_id
GROUP BY w.workspace_id, w.used_bytes;
```

| workspace | used_bytes | ACTIVE 文件字节和 | delta |
|---|---|---|---|
| `fws_alice_default` | 930725 | 930725 | **0** ✅ |
| `fws_b1b77…`（e2e） | 0 | 0 | **0** ✅ |
| `fws_bob_default` | 69 | 69 | **0** ✅ |

> **配额账实完全一致（delta=0）**——说明「上传加 / 删除减 / 回收减」的配额维护没有漂移。这比单纯「不超过 quota」更严。

其他一致性佐证（`evidence/e1_business_consistency-output.txt`）：

| 检查 | 结果 |
|---|---|
| `chat_message.last_seq` vs 实际最大 `seq_id` | **0 处偏差** ✅ |
| 5 类唯一键冲突（`chat_stream_event`/`task_event_log`/`agent_step`/`kb_chunk`/`kb_revision`） | **全部 0 重复组** ✅ |
| 枚举越界（15 个枚举列取值普查） | **全部落在设计枚举内** ✅（详见 §5.5） |
| `tool_invocation_attempt` 回执状态 | 仅 `SUCCEEDED`/`FAILED`，**无残留 `DISPATCHED`/`UNKNOWN_EFFECT`** ✅ |

### 5.5 枚举取值普查（15 列）

| 列 | 实际出现的值 | 判定 |
|---|---|---|
| `auth_grant.status` | `ACTIVE, REVOKED` | ✅ 子集 |
| `auth_approval.status` | `CONSUMED, PENDING, REJECTED` | ✅ 子集 |
| `auth_session.status` | `ACTIVE, REVOKED` | ✅ 子集 |
| `kb_document.status` | `ACTIVE, DELETED` | ✅ 子集 |
| `file_object.status` | `ACTIVE, RECYCLED` | ✅ 子集 |
| `chat_message.status` | `COMPLETED` | ✅ 子集 |
| `chat_message.role` | `ASSISTANT, USER` | ✅ 子集 |
| `mem_entry.status` | `CANDIDATE, CONFIRMED, CONFLICT_PENDING, REVOKED` | ✅ 子集 |
| `agent_run.status` | `CANCELLED, FAILED, SUCCEEDED, WAITING_CLARIFICATION` | ✅ 子集 |
| `agent_step.status` | `CANCELLED, FAILED, PENDING, SKIPPED, SUCCEEDED` | ✅ 子集 |
| `task_run.status` | `CANCELLED, FAILED, RUNNING, SUCCEEDED` | ✅ 子集 |
| `task_run.sub_status` | `WAITING_CLARIFICATION` | ✅ 子集 |
| `sys_audit_event.decision` | `ALLOW, DENY, ERROR` | ✅ 完全匹配 |
| `ai_provider_config.status` | `AVAILABLE, DISABLED` | ✅ 子集 |
| `tool_invocation_attempt.receipt_status` | `FAILED, SUCCEEDED` | ✅ 子集 |

> **无任何越界写值**。schema 里没有枚举 CHECK（只有 3 个数值 CHECK），**枚举正确性完全靠应用层保证**——这 15 列全绿说明应用层的枚举校验是有效的。

---

## 6. 发现的问题（按严重度）

### R1【高危·实现缺陷】`created_at` / `updated_at` 存在 UTC 与本地(+08) 两种写入基准 → API 返回时间**晚 8 小时**

**现象（真实 API 实测）**：

```
GET /api/v1/files → items[0].createdAt = "2026-12-07T17:12:23.642Z"
真实 UTC 时间                            = "2026-12-07T09:22:xx.xxxZ"
→ 偏差 +8 小时，且带 "Z" 后缀谎称为 UTC
```

**根因（三段证据链，已逐段实测）**：

1. **DB 会话时区是 SYSTEM=+08**（`evidence/o1…-output.txt` §O4），而 DDL 的 `created_at` / `updated_at` 默认值是 `CURRENT_TIMESTAMP(3)` —— MySQL 用**会话时区**填值。
2. **Java 侧大多数服务用 `LocalDateTime.now(ZoneOffset.UTC)` 显式写 `createdAt/updatedAt`**（grep 到 20+ 处 `setCreatedAt(now)` / `.set(…UpdatedAt, utcNow())`）。
3. **两条路径混写同一列**：一条得到 +08，一条得到 UTC。

**逐表普查（`evidence/j2_all_tables_tz.txt`）**：

| 基准 | 表（`loc_created` 数量） |
|---|---|
| **本地 +08（DB 默认值写入）** | `auth_session` 111/111、`kb_document` 40/40、`auth_grant` 26/26、`file_object` 11/11、`kb_folder` 7/7、`prod_timer_session` 6/6、`ext_tool_definition` 5/5、`music_track` 5/5、`kb_base` 4/4、`sys_user` 4/4、`file_workspace` 3/3、`sys_config` 3/3、`ws_recent_app` 3/3、`music_queue_state` 2/2、`ws_app_registry` 2/2 |
| **UTC（Java 显式写入）** | `task_run` 31/31、`agent_run` 31/31、`agent_step` 30/30、`ai_model_usage` 32/32、`chat_message` 56/56、`auth_approval` 18/18、`mem_entry` 26/26、`tool_invocation_attempt` 9/9、`sys_secret_vault` 1/1、`task_manual_todo` 2/2 |
| **同表混用** | `ai_provider_config` 5 行中 **2 行本地（seed 写入）+ 3 行 UTC（Java 写入）**；`chat_session` 25 行 `updated_at` 中 **1 行本地 + 24 行 UTC**（该行更可能来自早期代码版本或人工/测试 SQL——当前源码里 `chat_session` 的 4 处 UPDATE 都显式 `setUpdatedAt(utcNow())`；但**机制本身已由 O1 实验证死**，且 `kb_document` / `file_object` / `auth_session` 等表的 `created_at` 混写是**当前代码必然产生**的：这些表 insert 时根本不设 `createdAt`，全靠 DB 默认值） |

**最直观的「同一行差 480 分钟」证据**：

| doc_id | created_at | updated_at | delta |
|---|---|---|---|
| `doc_023cdd82…` | `16:57:30.564`（本地+08） | `08:57:30.565`（UTC） | **−479 分钟** |
| `doc_e27405ac…` | `17:09:44.910` | `09:09:45.010` | **−479 分钟** |

> **同一行内 `created_at` 比 `updated_at` 晚 8 小时**——这在任何时序分析里都是荒谬的，但确实是库里的现状。

**机制已用带对照的实验证明**（`evidence/o1_on_update_mechanism-output.txt`，事务内 + 回滚）：

| 实验 | `updated_at` 结果 | 判定 |
|---|---|---|
| O1：真实改 `title`，**不显式给 `updated_at` 赋值** | `17:44:38.015`（本地+08） | ⚠️ `ON UPDATE CURRENT_TIMESTAMP(3)` 用**服务器时区**填值 |
| O2：改 `title` 并**显式** `SET updated_at = UTC_TIMESTAMP(3)` | `09:44:38.016`（UTC） | ✅ 显式赋值时尊重写入值 |

**影响面（按严重度）**：

| # | 影响 | 说明 |
|---|---|---|
| 1 | **前端展示错 8 小时** | `FilesView` / `KbView` / `ChatView` 显示的创建/更新时间直接错 8 小时，且标了 `Z`（谎称 UTC） |
| 2 | **`ORDER BY updated_at/created_at` 排序失真** | `chat_session` 按 `updated_at DESC` 排序时，那条 LOCAL 行（`16:32:53`）**排到了真实更晚的 `09:10:40` 前面**（`evidence/k1…-output.txt` §K2/K5）——用户看到「旧会话排第一」 |
| 3 | **跨表时间线无法对齐** | `task_run`（UTC）与 `kb_document`（local）的 `created_at` 差 8 小时，审计时间线/任务-文档关联无法直连比较 |
| 4 | **过期判断的时钟口径极易踩坑** | 事实：`expires_at` 由 Java 写 UTC，而 `NOW(3)` 是服务器本地 +08（比 UTC 大 8 小时）。<br>① 若写「已过期」判据为 `expires_at < NOW()`：会把**还有 8 小时才到期**的单子误判为已过期 → 实测 `evidence/j1…-output.txt` §J2 中 3 条 PENDING 有 **2 条（实际剩 5 / 8 分钟）被误判为已过期**；<br>② 若写「仍有效」判据为 `expires_at > NOW()`：会让**已过期 8 小时以内**的单子被误判为仍有效；<br>③ 实测 `auth_session`（TTL=7 天）用 `NOW(3)` 查「已过期仍 ACTIVE」得 **0 条**——不是口径正确，而是 8 小时偏移不足以跨越 7 天 TTL，**属于侥幸**。<br>代码 `AuthService.decideApproval` / `AgentRuntimeService.resumeWithApproval` 均用 `utcNow()`（UTC），所以**当前业务未触发错误**；但任何新写的 SQL 判据都会踩雷 → 属「脆弱实现」而非「已发生的 bug」 |

**定级理由**：不破坏数据完整性、不影响隔离与并发正确性，但**直接可见、可复现、影响所有带时间的列表页**，且属于「一旦有人用 `NOW()` 比较就会立刻踩雷」的隐患。

**建议修法（三选一，按成本排序）**：

| 方案 | 做法 | 评价 |
|---|---|---|
| **A（推荐，最彻底）** | 把 MySQL 会话时区固定为 UTC：连接串加 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`（MySQL Connector/J 8.0.23+），或 DB 侧 `default-time-zone='+00:00'` | 一次修好所有 `CURRENT_TIMESTAMP` 默认值，Java 侧无需改 |
| **B（应用侧统一）** | 所有 `insert` 都显式 `setCreatedAt(utcNow())`、所有 `update` 都显式 `.set(UpdatedAt, utcNow())`（当前 `KbService.createDocument` 第 301 行 `documentMapper.insert(doc)` 就没设 `createdAt`） | 改动点多（约 20 处 service + 全部 MP 的 `updateById` 都要补），易遗漏 |
| **C（最小改动）** | 把 DDL 的 `DEFAULT CURRENT_TIMESTAMP(3)` 去掉，强制应用层赋值 | 需要改 schema（本审查禁止） |

> ⚠️ **本次未改任何代码/schema**（只读审查）。这条需要 @coordinator 决策后由对应模块 owner 修。

---

### R2【中危·实现缺陷】崩溃恢复缺口：`RUNNING + sub_status IS NULL + 租约过期` 的任务**永远不会被重新捡起**

**代码事实**（`TaskRunMapper.java:27-36` 的 `selectRunnable` 与 `:42-53` 的 `acquireLease` 是**同一套状态条件**）：

```java
.and(w -> w.eq(TaskRun::getStatus, "QUEUED")
        .or(o -> o.eq(TaskRun::getStatus, "RUNNING")
                .in(TaskRun::getSubStatus, "WAITING_APPROVAL", "RECOVERING")))
```

```sql
AND (status = 'QUEUED'
   OR (status = 'RUNNING' AND sub_status IN ('WAITING_APPROVAL', 'RECOVERING')))
```

而 `TaskLeaseScheduler.scanAndExecute` 抢占成功时会把 **`sub_status` 置 NULL**：

```sql
UPDATE task_run SET status='RUNNING', lease_owner=?, lease_version=lease_version+1,
       …, sub_status = NULL … WHERE …
```

**缺口**：如果 JVM 在「已抢到租约、正在执行步骤」时被强杀（Ctrl-C / OOM / kill -9），行会停在：

```
status='RUNNING', sub_status=NULL, lease_owner='已死节点', lease_expires_at=过去
```

**这个状态不满足上面任何一个条件** → `selectRunnable` 扫不到，`acquireLease` 的状态条件也过不了 → **任务永久卡在 RUNNING，租约到期也无人接管**。

**实测证明**（`evidence/f1_crash_recovery_gap-output.txt`，事务内模拟 + 反证 + 回滚）：

```sql
START TRANSACTION;
-- 模拟崩溃：RUNNING / sub_status=NULL / 租约过期
UPDATE task_run SET status='RUNNING', sub_status=NULL, lease_owner='node-crashed',
       lease_expires_at=NOW(3)-INTERVAL 1 SECOND WHERE task_run_id='tsk_cf6bb9c7…';

-- ① 用 selectRunnable 的真实条件扫
SELECT COUNT(*) … WHERE task_run_id='tsk_cf6bb9c7…'
  AND (status='QUEUED' OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))
  AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));
-- scanned_by_selectRunnable = 0        ❌ 扫不到

-- ② 即使强行拿它的 lease_version 去 acquireLease
-- acquire_after_crash_rows = 0         ❌ 状态条件过不了

-- ③ 反证：把 sub_status 设为 RECOVERING
UPDATE task_run SET sub_status='RECOVERING' WHERE …;
-- scanned_after_recovering = 1         ✅ 立刻可被扫到并接管
ROLLBACK;
-- 回滚后恢复 SUCCEEDED / lease_owner=NULL ✅
```

**当前生产数据**：`RUNNING AND sub_status IS NULL` = **0 行**（撞窗口才产生）→ 属**潜在缺陷，尚未发生**。

**影响**：一旦发生，该任务的用户会看到「任务一直转圈不结束」，且**系统不会自愈**（无 `ApplicationRunner` 启动补偿扫描，全仓库 grep 无 `ApplicationRunner`/`CommandLineRunner`）。

**建议**：
- 方案 A：`selectRunnable` 增加一支 `OR (status='RUNNING' AND lease_expires_at <= now)`（不限制 `sub_status`），靠 `acquireLease` 的 `lease_version` CAS 保证不重复执行；
- 方案 B：启动时（`ApplicationRunner`）把所有 `status='RUNNING'` 且租约已过期的行重置为 `QUEUED`；
- 方案 C（最小）：抢占成功后把 `sub_status` 置为 `RUNNING`（而非 NULL），并在 `selectRunnable` 里允许 `RUNNING + 租约过期` 接管。注意 `sub_status` 的可选值需同步到枚举文档。

---

### R3【中危·实现缺陷】并发首建 `music_queue_state` 撞唯一键 → 500 `INTERNAL_ERROR`

**代码事实**（`MusicService.putQueue:186-207`）是「先 SELECT、后 INSERT」：

```java
MusicQueueState existing = queueMapper.selectOne(… owner + device …);
if (existing == null) {
    …
    queueMapper.insert(state);   // ← 并发下两个请求都 insert
    return toQueueView(state);
}
```

**DB 事实**（`evidence/g1_race_conditions-output.txt` §G1）：`music_queue_state` 有

```
uk_music_queue_owner_device (owner_id, device_id)   UNIQUE
```

**实测**：同一 `(owner_id, device_id)` 插两次 →

```
ERROR 1062 (23000): Duplicate entry 'usr_demo_bob-dbaudit-race'
for key 'music_queue_state.uk_music_queue_owner_device'
```

**缺口**：`MusicService` **没有捕获 `DuplicateKeyException`**（全仓库只 `KbService:180,215` 与 `TaskEventService:48` 捕获）→ 异常冒到 `GlobalExceptionHandler.handleUnexpected` → **500 `INTERNAL_ERROR`**。

**触发条件**：同一用户两个设备/两个标签页**几乎同时**首次 PUT 队列（例如前端多标签同时挂载 → 各自 `GET /music/queue` 得 404 → 各自 PUT `expectedVersion=0/1`）。P0 演示是单标签，**不易复现**；但前端 `MusicView` 有「1.2s 防抖 PUT」，双标签场景仍可能撞上。

**建议**：捕获 `DuplicateKeyException` → 重查一次 `existing` 并按正常乐观锁路径处理（或直接返回 409 `VERSION_CONFLICT`，让前端刷新版本后重试）。**不要**改成「先查再插 + 全局锁」。

---

### R4【低危·实现缺陷】任务提前终态（取消 / 步骤被跳过）不级联失效其 PENDING 审批单 → 孤儿审批单永久 `PENDING`

**数据事实**（快照 17:45，`auth_approval` 只读联查 `task_run`）：

| approval_id | status | expires_at | 关联 task_run | task 状态 | 是否仍有 `approval.expired` 事件 |
|---|---|---|---|---|---|
| `apr_099934915de44cce8df7205be782e09f` | **PENDING** | `09:09:54`（已过期 **37 分钟**） | `tsk_fb4eb0e3…` | **CANCELLED** | 0（无） |
| `apr_cd9ef5e875784c9eb493d20dbdcb331f` | **PENDING** | `09:27:02`（已过期 **19 分钟**） | `tsk_376be9c4…` | **CANCELLED** | 0（无） |
| `apr_1e9a75c453d3426e91440446d74a0050` | **PENDING** | `09:30:09`（已过期 **16 分钟**） | `tsk_bd44609a…` | **SUCCEEDED** | 0（无） |
| `apr_a306ebcc89ec453994128b417063bf1e` | PENDING（正常等待中） | `10:01:53`（剩 14 分钟） | `tsk_82eee6c5…` | RUNNING / WAITING_APPROVAL | 0 |

> **4 条 PENDING 审批中，3 条所属任务已是终态（CANCELLED ×2 + SUCCEEDED ×1）且早已过期，仍停留在 PENDING。**

**缺口**：没有任何一条路径在「任务提前终态」时失效其 `PENDING` 审批单：

1. `TaskRunService.cancel`（`TaskRunService.java:182-202`）只把步骤置 `CANCELLED`、任务置 `CANCELLED`，**没有把关联的 `auth_approval` 置 `INVALIDATED`**；
2. 步骤因「用户停用该工具」被判 `SKIPPED`（`AgentRuntimeService.dispatch` → `skipStep`，`toolCatalogService.isEnabledForUser` 为 false）后任务可正常 `SUCCEEDED`，但其审批单同样不会被失效——`apr_1e9a75c4…` 正是这种情形；
3. `expireIfPending` 只在 `AgentRuntimeService.resumeWithApproval`（即调度器重新抢到该任务）时才触发；任务一旦终态就不会再被 `selectRunnable` 扫到，**永远不会过期**。

**结果**：库里留下永久 `PENDING` 的审批单。前端 `ApprovalsView` 会一直显示这些「待审批」卡片，用户点同意也无意义（任务已终态）。

**建议**：`cancel` 时把该 `task_run_id` 下 `status='PENDING'` 的审批单置 `INVALIDATED`（幂等，条件更新 `WHERE status='PENDING'`）；`finalizeRun` 结案时同样扫一遍；或加定时清理（`status='PENDING' AND expires_at < UTC_TIMESTAMP(3)` → `EXPIRED`）。

---

### R5【低危·行为缺陷】`WAITING_APPROVAL` 任务被 2s 调度器**空转抢占**（无事件增长，但持续写库）

**实测**（`evidence/m1_waiting_approval_spin.txt`，20 秒采样 6 次）：

| 时刻 | `lease_version` | `lease_owner` | `lease_expires_at` | 事件数 | 审计数 |
|---|---|---|---|---|---|
| 17:25:58 | 321 | NULL | 09:25:57.222 | 3 | 2 |
| 17:26:02 | 323 | NULL | 09:26:01.258 | 3 | 2 |
| 17:26:06 | 325 | NULL | 09:26:05.312 | 3 | 2 |
| 17:26:10 | 327 | NULL | 09:26:09.353 | 3 | 2 |
| 17:26:15 | 329 | NULL | 09:26:13.391 | 3 | 2 |
| 17:26:19 | **331** | NULL | 09:26:17.439 | 3 | 2 |

**解读**：
- `lease_version` 每 4 秒 +2 → **每 2 秒被抢占一次**（`fixedDelay=2000ms`）。
- 每次抢占 → `execute()` → `resumeWithApproval()` 发现单子还是 PENDING → `parkForApprovalWait()` → `releaseLeaseIfOwner()` → 下一轮再来。
- **`ev_cnt` 与 `audit_cnt` 全程不变（3 / 2）** → ✅ **没有事件爆炸 / 没有审计灌水**（这是好的，`parkForApprovalWait` 是静默的）。
- 但**每次空转都产生 2 条 UPDATE**（acquireLease + releaseLeaseIfOwner）→ 一天 = 43200 次无意义写入，`lease_version` 从 2 涨到 331（同一任务 40 分钟内 300+ 次）。

**对比：`WAITING_CLARIFICATION` 不空转**（`lease_version` 稳定为 1，`updated_at` 不变）——因为该状态**不在 `selectRunnable` 的条件里**。

> **注意**：这个「空转」正是审批能被快速接回的原因（2~5 秒内响应批准），**去掉它会让审批响应变慢**。所以这不是纯 bug，而是「用轮询换响应速度」的取舍。
> **建议（低成本）**：`resumeWithApproval` 发现仍是 PENDING 时，把 `lease_expires_at` 设为 `now + APPROVAL_RECHECK_SECONDS(5s)` 之外的更长值（如 +2s 已够），或把 `releaseLeaseIfOwner` 与「仍 PENDING」合并成一次 UPDATE，把每轮 2 次写降为 1 次。**优先级最低**，P0 可接受。

---

### R6【低危·语义缺陷】`index_status='INDEXED'` 但 0 分片：纯标题文档永远搜不到，且状态谎称已索引

**数据事实**（`evidence/n1_index_status_gap-output.txt`）：

- `index_status='INDEXED'` 但**没有任何分片**的 revision：**24 条**
- 其中 **21 个 ACTIVE 文档**的 `current_revision_id` 对应 0 分片

**根因**（`MarkdownChunker.java:52-68`）：标题行不进 `buffer`（只更新 `headingStack`），`flush()` 只对**非标题正文**生成分片。所以：

```
内容 = "# 评审结论笔记2\n\n"   → 0 个分片（标题被跳过，正文为空）
```

而 `KbService.createRevision:407` **无条件**写 `revision.setIndexStatus("INDEXED")`。

| 文档 | 内容 | 分片数 | 判定 |
|---|---|---|---|
| `doc_4a41ccce…`「评审结论笔记2」 | `# 评审结论笔记2\n\n` | **0** | ⚠️ 标 INDEXED 但无分片 |
| `doc_e555115f…`「引用定位文档」（v2） | `# 已改写，原词消失了` | **0** | ⚠️ 同上 |
| 20 条「压测-…」 | `# 压测 N` | **0** | ⚠️ 同上 |

**影响**：
1. 这些文档**永远搜不到**（`kb_chunk.chunk_text` 才是检索列，标题不进索引）。这与 @agent-ai 已报告的「标题词搜不到 Agent 产物」是**同一根因**（设计：只索引正文）。
2. `kb_revision.index_status='INDEXED'` **谎称「已索引」**——运维/监控若按此列判健康，会漏掉这 24 条。
3. `KbService.search` 返回 `indexStatus=HEALTHY` 但命中 0 → 前端无法区分「索引可用但没这篇」与「索引异常」（真实索引异常时才置 `DEGRADED`）。

**建议**（不阻断 P0）：
- `createRevision` 在 `chunks.isEmpty()` 时置 `index_status='SKIPPED_EMPTY'`（或 `EMPTY`），与「真正索引成功」区分；
- 或让 `MarkdownChunker` 对**纯标题文档**生成一个「标题即正文」的分片（但这会改变「只索引正文」的既定设计，需产品决策）。

---

### R7【信息·非缺陷】已到期计时器仍是 `RUNNING`（惰性过期）

`prod_timer_session` 有 2 条 `status='RUNNING'` 但 `end_at_utc` 已过去 31 / 17 分钟：

| timer_id | end_at_utc | 已超时 |
|---|---|---|
| `tmr_acbfa15e…` | `08:53:30` | 31 分钟 |
| `tmr_e08847e5…` | `09:06:55` | 17 分钟 |

这是**设计使然**：`TimerService.get/patch` 调 `autoCompleteIfExpired()` 时才置 `COMPLETED`，无后台定时任务。**P0 可接受**（用户下次打开页面就变 COMPLETED），但：
- 「运行中的计时器」统计类查询若直接 `WHERE status='RUNNING'` 会虚高；
- 多设备场景下一个设备不会主动感知另一个设备已到期。

> 仅记录，**不作为缺陷**。

---

## 7. 需要 @coordinator 决策/派单的项

| 编号 | 严重度 | 归属模块 | 建议动作 |
|---|---|---|---|
| **R1** | **高危** | 全局（DB 连接配置 + 多处 service） | **需决策**：优选方案 A（连接串强制 UTC 会话时区），一处改动修全部；或改 schema 默认值（禁止本次改） |
| **R2** | 中危 | `task/` （@worker-agent / task owner） | 放宽 `selectRunnable`/`acquireLease` 的状态条件，或加启动补偿扫描 |
| **R3** | 中危 | `core/MusicService`（@worker-core） | 捕获 `DuplicateKeyException` → 409 或重查 |
| **R4** | 低危 | `task/TaskRunService.cancel`（@worker-agent） | 取消任务时把关联 PENDING 审批置 `INVALIDATED` |
| **R5** | 低危 | `agent/AgentRuntimeService.parkForApprovalWait`（@worker-agent） | 合并两次 UPDATE，减少空转写；**可不修**（否则审批响应会变慢） |
| **R6** | 低危 | `kb/KbService.createRevision` + `MarkdownChunker`（@worker-core） | `index_status` 区分「空内容跳过」；检索提示「搜正文关键词」 |

---

## 8. 一致性 PASS / PARTIAL / FAIL 判定

| 组 | 项 | 结果 | 依据 |
|---|---|---|---|
| A.1 39 表 vs schema.sql（表名） | 1 | **PASS** | 39=39，missing/extra 均空 |
| A.1 字段完整（逐列 type/nullable/default） | 39 表 | **PASS** | 0 处实质差异 |
| A.1 索引完整（类别/列序/parser） | 39 表 | **PASS** | 0 处实质差异 |
| A.2 表数 = 39 | 1 | **PASS** | `39` |
| A.3 `ft_kb_chunk_text` + `WITH PARSER ngram` | 1 | **PASS** | `SHOW CREATE TABLE` 实测 |
| A.4 私有表都有 `owner_id` | 1 | **PASS** | 36/36 私有表有，3 张全局表符合设计；100% 有 owner 首列索引 |
| B.1 删文即不可搜 | 1 | **PASS** | 改 DELETED 后 hits 0，去约束后 1（过滤非物理删） |
| B.1 旧修订不可搜 | 1 | **PASS** | 双约束下 0，去 `current_revision_id` 后 1；LIKE 分支同样受保护 |
| B.2 `kb_document.version` 乐观锁 | 1 | **PASS** | 陈旧 0 行 / 正确 1 行 / 连做两次第 2 次 0 行 / 并发锁等待 1205 |
| B.2 `mem_entry.version` 乐观锁 | 1 | **PASS** | PATCH 陈旧 0 行 / 撤销陈旧 0 行 / 跨 owner 0 行 / 正确 1 行 |
| B.2 `music_queue_state.version` 乐观锁 | 1 | **PASS** | 首次 1 行 / 过期版本 0 行（事务内构造，已回滚） |
| B.3 租约互斥 | 1 | **PASS** | A=1/B=0；未过期正确版本也 0；过期后 1（故障接管）；真并发 B 得 1205；生产数据无僵尸租约 |
| B.4 `used_bytes <= quota_bytes` CHECK | 1 | **PASS** | `quota+1` 与 `-1` 均 `ERROR 3819`；边界 `=quota` 允许；回滚零留痕 |
| B.4 附带 2 个 CHECK | 2 | **PASS** | `chk_kb_chunk_offsets` / `chk_music_queue_volume` 均 3819 |
| B.4 应用层配额条件更新 | 1 | **PASS** | 配额内 1 行 / 超配额 0 行 / 边界 1 行 |
| C 隔离（14 条串数据规则） | 14 | **PASS** | 全部 0 违规 |
| C 隔离（越权可见性） | 5 | **PASS** | 全部 0 |
| C 隔离（owner_id 分布） | 36 表 | **PASS** | 无 NULL、无凭空 owner |
| D 孤儿扫描（任务书 3 项） | 3 | **PASS** | 全 0 |
| D 孤儿扫描（扩展 22 项） | 22 | **PASS** | 全 0 |
| D 业务语义扫描 | 16 | **PASS** | 全 0 |
| D 账实一致（配额/last_seq/唯一键/枚举） | 4 类 | **PASS** | delta=0 / 0 偏差 / 0 重复 / 15 列无越界 |
| **实现层缺陷**（时间语义、崩溃恢复、并发首建、级联失效、索引状态） | 6 | **见 R1~R6** | 不影响结构/隔离/并发正确性 |
| **综合** | — | **PARTIAL** | 一致性硬指标全绿；结构/隔离/并发/脏数据均 PASS；**R1 高危需修** |

> **为什么不是 FAIL**：任务书列出的每一条硬指标（39 表一致、ngram 索引、owner_id、删文不可搜、3 处乐观锁、租约互斥、CHECK 生效、隔离、孤儿）**全部 PASS**。PARTIAL 是因为额外发现了 6 处实现层缺陷（其中 1 处高危），**这些不在任务书的 4 组硬指标内，但会影响验收质量**，故如实降级并列出。

---

## 9. 完整复现命令清单

> **只读**（可任意重跑，无副作用）：

```powershell
# 环境与结构
$my = 'C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe'
$env:MYSQL_PWD='root'
& $my -h 127.0.0.1 -P 3307 -u root --default-character-set=utf8mb4 --table xiaozhaios `
  < 'E:\java-training\workspace\docs\implementation-review\db\evidence\a1_structure.sql'

# 隔离 / 脏数据 / 业务一致性 / 索引状态 / 时区普查
foreach ($f in @('c1_isolation','d1_dirty_data','e1_business_consistency','n1_index_status_gap','j1_timezone_corrected','k1_updated_at_basis')) {
  $sql = Get-Content -Raw -Encoding UTF8 "$ev\$f.sql"
  $sql | & $my -h 127.0.0.1 -P 3307 -u root --default-character-set=utf8mb4 --table --force xiaozhaios
}
```

> **事务内可回滚**（每份脚本自带 `START TRANSACTION` + 末尾 `ROLLBACK` + 「回滚后确认」，可安全重跑）：

```powershell
foreach ($f in @('b1b_delete_in_tx','b1c_old_revision','b2a_kb_document_version',
                 'b2b_mem_entry_version','b2d_music_queue_version','b3a_lease_sequential',
                 'b4_quota_check','b4b_other_checks','f1_crash_recovery_gap',
                 'g1_race_conditions','h1_quota_conditional_update','o1_on_update_mechanism')) {
  $sql = Get-Content -Raw -Encoding UTF8 "$ev\$f.sql"
  $sql | & $my -h 127.0.0.1 -P 3307 -u root --default-character-set=utf8mb4 --table --force xiaozhaios
}
```

> **真并发**（两个客户端，A 持锁 3 秒 + B 等锁 2 秒超时）：

```powershell
# 乐观锁并发
Start-Process cmd.exe -ArgumentList '/c', "`"$my`" … xiaozhaios < `"$ev\b2c-concurrent-A.sql`" > `"$ev\b2c-A-output.txt`" 2>&1"
Start-Sleep -Milliseconds 700
Start-Process cmd.exe -ArgumentList '/c', "`"$my`" … xiaozhaios < `"$ev\b2c-concurrent-B.sql`" > `"$ev\b2c-B-output.txt`" 2>&1" -Wait
# 租约并发：b3b-lease-concurrent-A/B.sql 同理
```

---

## 10. 审查边界声明（诚实清单）

| 项 | 状态 | 说明 |
|---|---|---|
| 改表结构 / DROP / TRUNCATE / 改 schema | **未执行** | 严格遵守「禁止」 |
| 删数据 | **未执行** | 所有验证结束必 `ROLLBACK`，并逐份「回滚后确认」复核原值 |
| 启停 MySQL93 服务 | **未执行** | 全程只连 3307 已运行实例 |
| 修改源码 / 配置 | **未执行** | 本报告只读审查，R1~R6 均为建议，未改一行代码 |
| 真实高并发压测（多线程 100+） | **未执行** | 只做「两连接真并发 + 锁等待超时」的最小必要验证；原因：改数据需大量写入与回滚，风险高于收益 |
| 崩溃恢复的「真实 kill -9 复现」 | **未执行（用事务内模拟替代）** | 真杀 JVM 会影响其他成员的在跑验证，故用「事务内构造该状态 + 用生产 SQL 条件查询 + 反证（改 RECOVERING 后能扫到）」三段式证明 |
| `sys_idempotency_record` / `sys_secret_vault` 业务写入路径 | **静态核对** | 表结构一致已验证，但「幂等去重是否生效」属 API 层（@agent-api 已标 P3「幂等 Key 服务端忽略」），不在 DB 审查范围 |
| 备份 / 恢复演练 | **未执行** | 超出本派单范围 |

---

**报告结束。**
所有原始 SQL 与输出可在 `E:\java-training\workspace\docs\implementation-review\db\evidence\` 逐条复跑。