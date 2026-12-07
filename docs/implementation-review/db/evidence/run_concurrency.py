#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
只读/可回滚 的并发与乐观锁验证（不落任何永久改动）。

原则：
1. 所有写操作都在显式事务里，最后 ROLLBACK；出错时连接关闭也隐式回滚。
2. 先用「陈旧版本号」做条件 UPDATE，天然 0 行，绝无副作用。
3. 并发用例用两个独立 mysql 连接 + SLEEP 制造重叠，观察锁等待/超时（ERROR 1205）。

用法: python run_concurrency.py
输出: evidence/b2-b3-concurrency-output.txt
"""
import io
import os
import subprocess
import sys
import threading
import time

MYSQL = r"C:\Program Files\MySQL\MySQL Server 9.3\bin\mysql.exe"
EVID = r"E:\java-training\workspace\docs\implementation-review\db\evidence"
DB = "xiaozhaios"

ENV = dict(os.environ)
ENV["MYSQL_PWD"] = "root"

BUFF = io.StringIO()
LOCK = threading.Lock()


def log(msg):
    with LOCK:
        BUFF.write(msg + "\n")
        print(msg)


def run(name, sql, background=False, delay=0.0):
    """在独立连接里顺序执行 sql（多语句用分号分隔），返回 (rc, out)。"""
    def _do():
        if delay:
            time.sleep(delay)
        p = subprocess.run(
            [MYSQL, "-h", "127.0.0.1", "-P", "3307", "-u", "root",
             "--default-character-set=utf8mb4", "--table", DB],
            input=sql, capture_output=True, text=True, encoding="utf-8",
            errors="replace", env=ENV, timeout=120,
        )
        with LOCK:
            log("### [%s] rc=%s" % (name, p.returncode))
            if p.stdout.strip():
                log(p.stdout.rstrip())
            if p.stderr.strip():
                log("--- stderr ---")
                log(p.stderr.rstrip())
            log("")
        return p

    if background:
        t = threading.Thread(target=_do, daemon=True)
        t.start()
        return t
    return _do()


def q(sql):
    """只读查询，返回原始 stdout 文本。"""
    p = subprocess.run(
        [MYSQL, "-h", "127.0.0.1", "-P", "3307", "-u", "root",
         "--default-character-set=utf8mb4", "--table", "-B", DB],
        input=sql, capture_output=True, text=True, encoding="utf-8",
        errors="replace", env=ENV, timeout=60,
    )
    return p.stdout.strip()


def main():
    log("=" * 78)
    log("0. 环境快照（只读）")
    log("=" * 78)
    log(q("SELECT VERSION() AS mysql_version, @@transaction_isolation AS iso, "
          "@@innodb_lock_wait_timeout AS lock_wait_timeout, @@autocommit;"))

    log("=" * 78)
    log("1. kb_document.version 乐观锁（KbService.updateDocument 的条件 UPDATE 原文结构）")
    log("=" * 78)
    log("1.1 当前数据")
    log(q("SELECT doc_id, owner_id, title, version, status FROM kb_document "
          "WHERE status='ACTIVE' ORDER BY doc_id;"))

    # 取一个 ACTIVE 文档
    row = subprocess.run(
        [MYSQL, "-h", "127.0.0.1", "-P", "3307", "-u", "root",
         "--default-character-set=utf8mb4", "-N", "-B", DB,
         "-e", "SELECT doc_id, version FROM kb_document WHERE status='ACTIVE' ORDER BY doc_id LIMIT 1;"],
        capture_output=True, text=True, encoding="utf-8", env=ENV, timeout=60,
    ).stdout.strip().split("\t")
    doc_id, ver = row[0], int(row[1])
    log("用例文档: %s 当前 version=%d" % (doc_id, ver))

    log("")
    log("1.2 【陈旧版本】用 version-1 做条件 UPDATE → 期望 0 行，且事务回滚后无变化")
    log(run("kb-stale-version",
            "START TRANSACTION;\n"
            "UPDATE kb_document SET title=title, version = %d + 1\n"
            " WHERE doc_id='%s' AND version=%d AND status='ACTIVE';\n"
            "SELECT ROW_COUNT() AS affected_rows;\n"
            "ROLLBACK;\n" % (ver - 1, doc_id, ver - 1)))

    log("1.3 【正确版本】用 version 做条件 UPDATE → 期望 1 行（正向对照，随后回滚）")
    log(run("kb-correct-version",
            "START TRANSACTION;\n"
            "UPDATE kb_document SET title=title, version = %d + 1\n"
            " WHERE doc_id='%s' AND version=%d AND status='ACTIVE';\n"
            "SELECT ROW_COUNT() AS affected_rows;\n"
            "SELECT version FROM kb_document WHERE doc_id='%s';\n"
            "ROLLBACK;\n"
            "SELECT version AS version_after_rollback FROM kb_document WHERE doc_id='%s';\n"
            % (ver, doc_id, ver, doc_id, doc_id)))

    log("1.4 【并发双写】两个连接同时抢同一 version（A 持锁 SLEEP 3s，B 等锁）")
    log("  期望：B 在 innodb_lock_wait_timeout=2 内拿到 ERROR 1205（锁等待超时），")
    log("        说明 DB 层把并发写串行化，不会两个都改成 version+1（丢失更新）")
    ta = run("kb-concurrent-A",
             "SET SESSION innodb_lock_wait_timeout=2;\n"
             "START TRANSACTION;\n"
             "UPDATE kb_document SET version = %d + 1 WHERE doc_id='%s' AND version=%d;\n"
             "SELECT ROW_COUNT() AS A_affected, SLEEP(3) AS holding_lock;\n"
             "ROLLBACK;\n" % (ver, doc_id, ver), background=True)
    tb = run("kb-concurrent-B",
             "SET SESSION innodb_lock_wait_timeout=2;\n"
             "START TRANSACTION;\n"
             "UPDATE kb_document SET version = %d + 1 WHERE doc_id='%s' AND version=%d;\n"
             "SELECT ROW_COUNT() AS B_affected;\n"
             "ROLLBACK;\n" % (ver, doc_id, ver), background=True, delay=0.5)
    ta.join()
    tb.join()

    log("=" * 78)
    log("2. mem_entry.version 乐观锁（MemoryService.patch / revoke 的条件 UPDATE 原文结构）")
    log("=" * 78)
    log("2.1 当前数据")
    log(q("SELECT memory_id, owner_id, topic_key, status, version FROM mem_entry ORDER BY owner_id, memory_id;"))

    mem = subprocess.run(
        [MYSQL, "-h", "127.0.0.1", "-P", "3307", "-u", "root",
         "--default-character-set=utf8mb4", "-N", "-B", DB,
         "-e", "SELECT memory_id, version, owner_id FROM mem_entry WHERE status='CONFIRMED' ORDER BY memory_id LIMIT 1;"],
        capture_output=True, text=True, encoding="utf-8", env=ENV, timeout=60,
    ).stdout.strip().split("\t")
    mid, mver, mowner = mem[0], int(mem[1]), mem[2]
    log("用例记忆: %s owner=%s 当前 version=%d" % (mid, mowner, mver))

    log("")
    log("2.2 【陈旧版本】PATCH 语义用 version-1 → 期望 0 行")
    log(run("mem-stale-version",
            "START TRANSACTION;\n"
            "UPDATE mem_entry SET allow_external_send=0, version = version + 1, updated_at=NOW(3)\n"
            " WHERE memory_id='%s' AND owner_id='%s' AND version=%d;\n"
            "SELECT ROW_COUNT() AS affected_rows;\n"
            "ROLLBACK;\n" % (mid, mowner, mver - 1)))

    log("2.3 【撤销语义】DELETE ?expectedVersion=旧版本 同样必须 0 行")
    log(run("mem-stale-revoke",
            "START TRANSACTION;\n"
            "UPDATE mem_entry SET status='REVOKED', allow_external_send=0, version = version + 1\n"
            " WHERE memory_id='%s' AND owner_id='%s' AND version=%d;\n"
            "SELECT ROW_COUNT() AS affected_rows;\n"
            "ROLLBACK;\n" % (mid, mowner, mver - 1)))

    log("2.4 【跨用户】owner 不匹配时同一 memoryId 必须 0 行（隔离 + 乐观锁双重约束）")
    log(run("mem-cross-owner",
            "START TRANSACTION;\n"
            "UPDATE mem_entry SET status='REVOKED', version = version + 1\n"
            " WHERE memory_id='%s' AND owner_id='usr_demo_bob' AND version=%d;\n"
            "SELECT ROW_COUNT() AS affected_rows;\n"
            "ROLLBACK;\n" % (mid, mver)))

    log("=" * 78)
    log("3. music_queue_state.version 乐观锁（MusicService.updateQueue 的条件 UPDATE）")
    log("=" * 78)
    log("3.1 当前数据（该表当前为空，属空态）")
    log(q("SELECT queue_id, owner_id, device_id, current_index, volume, version FROM music_queue_state;"))
    log("3.2 事务内构造一条 queue 行 → 用 version=1 更新成功 → 用过期 version=1 再更新失败 → ROLLBACK（不留痕）")
    log(run("music-queue-optimistic",
            "START TRANSACTION;\n"
            "INSERT INTO music_queue_state (queue_id, owner_id, device_id, track_ids_json, current_index,\n"
            "  position_sec, play_mode, volume, version) VALUES\n"
            "  ('mqs_dbaudit_probe','usr_demo_bob','dbaudit-dev','[]',0,0.000,'SEQUENCE',1.000,1);\n"
            "UPDATE music_queue_state SET current_index=1, version=version+1\n"
            " WHERE queue_id='mqs_dbaudit_probe' AND version=1;\n"
            "SELECT ROW_COUNT() AS first_update_rows;\n"
            "UPDATE music_queue_state SET current_index=2, version=version+1\n"
            " WHERE queue_id='mqs_dbaudit_probe' AND version=1;\n"
            "SELECT ROW_COUNT() AS stale_update_rows;\n"
            "SELECT version, current_index FROM music_queue_state WHERE queue_id='mqs_dbaudit_probe';\n"
            "ROLLBACK;\n"
            "SELECT COUNT(*) AS rows_left FROM music_queue_state WHERE queue_id='mqs_dbaudit_probe';"))

    log("=" * 78)
    log("4. task_run 租约互斥（TaskRunMapper.acquireLease 注解 SQL 原文）")
    log("=" * 78)
    log("4.1 当前 task_run 租约状态（终态任务 lease_owner 均为 NULL，符合『执行完释放』）")
    log(q("SELECT task_run_id, status, sub_status, lease_owner, lease_version, lease_expires_at FROM task_run;"))
    log("4.2 事务内把一个任务改成可抢占状态（QUEUED, lease_version=0），两连接并发抢租约 → 只应 1 个成功，最后 ROLLBACK")
    tid = subprocess.run(
        [MYSQL, "-h", "127.0.0.1", "-P", "3307", "-u", "root",
         "--default-character-set=utf8mb4", "-N", "-B", DB,
         "-e", "SELECT task_run_id FROM task_run ORDER BY created_at LIMIT 1;"],
        capture_output=True, text=True, encoding="utf-8", env=ENV, timeout=60,
    ).stdout.strip()
    log("用例任务: %s" % tid)

    # 单连接顺序验证：同一条件更新连做两次，第二次必须 0 行
    log("4.2.1 单连接顺序两次抢占（模拟同一节点重复扫到）：第 1 次 1 行，第 2 次 0 行")
    log(run("lease-sequential",
            "START TRANSACTION;\n"
            "UPDATE task_run SET status='QUEUED', lease_owner=NULL, lease_version=0, sub_status=NULL,\n"
            "  lease_expires_at=NULL WHERE task_run_id='%s';\n"
            "UPDATE task_run SET status='RUNNING', lease_owner='node-A', lease_version=lease_version+1,\n"
            "  lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)\n"
            " WHERE task_run_id='%s' AND lease_version=0 AND (status='QUEUED'\n"
            "   OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))\n"
            "   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));\n"
            "SELECT ROW_COUNT() AS A_rows;\n"
            "UPDATE task_run SET status='RUNNING', lease_owner='node-B', lease_version=lease_version+1,\n"
            "  lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)\n"
            " WHERE task_run_id='%s' AND lease_version=0 AND (status='QUEUED'\n"
            "   OR (status='RUNNING' AND sub_status IN ('WAITING_APPROVAL','RECOVERING')))\n"
            "   AND (lease_expires_at IS NULL OR lease_expires_at <= NOW(3));\n"
            "SELECT ROW_COUNT() AS B_rows;\n"
            "SELECT lease_owner, lease_version, status FROM task_run WHERE task_run_id='%s';\n"
            "ROLLBACK;\n" % (tid, tid, tid, tid)))

    log("4.3 两连接真并发抢租约（A 持锁 SLEEP 3s，B 等锁超时 → ERROR 1205）")
    log("  说明：DB 行锁把抢占串行化；B 拿不到锁就直接超时，绝不会两个节点同时持有")
    def lease_sql(node, verdict):
        return ("SET SESSION innodb_lock_wait_timeout=2;\n"
                "START TRANSACTION;\n"
                "UPDATE task_run SET status='QUEUED', lease_owner=NULL, lease_version=0, sub_status=NULL,\n"
                "  lease_expires_at=NULL WHERE task_run_id='%s';\n"
                "UPDATE task_run SET status='RUNNING', lease_owner='%s', lease_version=lease_version+1,\n"
                "  lease_expires_at=NOW(3)+INTERVAL 120 SECOND, sub_status=NULL, updated_at=NOW(3)\n"
                " WHERE task_run_id='%s' AND lease_version=0;\n"
                "SELECT ROW_COUNT() AS %s_rows, SLEEP(%s) AS hold;\n"
                "ROLLBACK;\n" % (tid, node, tid, verdict, "3" if verdict == "A" else "0"))

    ta = run("lease-concurrent-A", lease_sql("node-A", "A"), background=True)
    tb = run("lease-concurrent-B", lease_sql("node-B", "B"), background=True, delay=0.5)
    ta.join()
    tb.join()

    log("=" * 78)
    log("5. 收尾确认：以上全部 ROLLBACK，数据未变")
    log("=" * 78)
    log(q("SELECT doc_id, version, status FROM kb_document ORDER BY doc_id;"))
    log(q("SELECT memory_id, status, version FROM mem_entry ORDER BY memory_id;"))
    log(q("SELECT task_run_id, status, lease_owner, lease_version FROM task_run ORDER BY task_run_id;"))
    log(q("SELECT COUNT(*) AS music_queue_rows FROM music_queue_state;"))

    out = os.path.join(EVID, "b2-b3-concurrency-output.txt")
    with io.open(out, "w", encoding="utf-8") as f:
        f.write(BUFF.getvalue())
    print("\n>>> written: %s" % out)


if __name__ == "__main__":
    main()