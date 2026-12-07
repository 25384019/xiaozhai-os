#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""比较 schema.sql（设计 DDL）与 mysqldump 出来的实际 DDL 的结构差异。
只读：不改库，只解析两个文本文件。"""
import re
import sys
import json
import io

REF = r"E:\java-training\workspace\sql\schema.sql"
ACT = r"E:\java-training\workspace\docs\implementation-review\db\evidence\actual-schema.sql"
OUT = r"E:\java-training\workspace\docs\implementation-review\db\evidence\schema-diff.json"


def read(p):
    with io.open(p, "r", encoding="utf-8", errors="replace") as f:
        return f.read()


def split_tables(text):
    """返回 {表名: 表体文本}，表体是 CREATE TABLE (... ) 括号内的内容。"""
    out = {}
    for m in re.finditer(r"CREATE TABLE\s+`([A-Za-z0-9_]+)`\s*\(", text, re.I):
        name = m.group(1)
        i = m.end() - 1  # 指向 '('
        depth = 0
        j = i
        in_str = False
        while j < len(text):
            ch = text[j]
            if in_str:
                if ch == "'":
                    # 处理 '' 转义
                    if j + 1 < len(text) and text[j + 1] == "'":
                        j += 2
                        continue
                    in_str = False
                elif ch == "\\":
                    j += 2
                    continue
                j += 1
                continue
            if ch == "'":
                in_str = True
            elif ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    break
            j += 1
        out[name] = text[i + 1:j]
    return out


def split_top_level(body):
    """按顶层逗号切分列/索引定义（忽略括号内逗号与字符串内逗号）。"""
    parts, buf, depth, in_str = [], [], 0, False
    i = 0
    while i < len(body):
        ch = body[i]
        if in_str:
            buf.append(ch)
            if ch == "'":
                if i + 1 < len(body) and body[i + 1] == "'":
                    buf.append("'")
                    i += 2
                    continue
                in_str = False
            i += 1
            continue
        if ch == "'":
            in_str = True
            buf.append(ch)
        elif ch == "(":
            depth += 1
            buf.append(ch)
        elif ch == ")":
            depth -= 1
            buf.append(ch)
        elif ch == "," and depth == 0:
            parts.append("".join(buf).strip())
            buf = []
        else:
            buf.append(ch)
        i += 1
    if buf:
        parts.append("".join(buf).strip())
    return [p for p in parts if p]


def norm_type(t):
    t = t.strip().lower()
    t = re.sub(r"\s+", "", t)
    t = t.replace("integer", "int")
    return t


def norm_default(d):
    if d is None:
        return None
    d = d.strip()
    if re.fullmatch(r"'([^']*)'", d):
        d = d[1:-1]
    d = d.lower()
    if d in ("current_timestamp(3)", "current_timestamp"):
        return "<now3>"
    if d == "null":
        return None
    return d


COL_RE = re.compile(r"^`([A-Za-z0-9_]+)`\s+([A-Za-z]+(?:\s*\([^)]*\))?(?:\s+unsigned)?)", re.I)


def parse_defs(body):
    cols = {}   # name -> dict(type, nullable, default, auto, raw)
    idx = {}    # name -> (kind, cols tuple, extra)
    checks = []
    for part in split_top_level(body):
        p = part.strip()
        up = p.upper()
        if up.startswith("PRIMARY KEY"):
            cols_ = tuple(re.findall(r"`([A-Za-z0-9_]+)`", p))
            idx["PRIMARY"] = ("PRIMARY", cols_, "")
            continue
        if up.startswith("UNIQUE KEY") or up.startswith("UNIQUE INDEX"):
            m = re.match(r"UNIQUE\s+(?:KEY|INDEX)\s+`([A-Za-z0-9_]+)`\s*\(([^)]*)\)", p, re.I)
            if m:
                idx[m.group(1)] = ("UNIQUE", tuple(re.findall(r"`([A-Za-z0-9_]+)`", m.group(2))), "")
                continue
        if up.startswith("FULLTEXT KEY") or up.startswith("FULLTEXT INDEX"):
            m = re.match(r"FULLTEXT\s+(?:KEY|INDEX)\s+`([A-Za-z0-9_]+)`\s*\(([^)]*)\)(.*)", p, re.I | re.S)
            if m:
                extra = re.sub(r"\s+", " ", m.group(3)).strip()
                idx[m.group(1)] = ("FULLTEXT", tuple(re.findall(r"`([A-Za-z0-9_]+)`", m.group(2))), extra)
                continue
        if up.startswith("KEY ") or up.startswith("INDEX "):
            m = re.match(r"(?:KEY|INDEX)\s+`([A-Za-z0-9_]+)`\s*\(([^)]*)\)", p, re.I)
            if m:
                idx[m.group(1)] = ("KEY", tuple(re.findall(r"`([A-Za-z0-9_]+)`", m.group(2))), "")
                continue
        if up.startswith("CONSTRAINT") or up.startswith("CHECK"):
            checks.append(re.sub(r"\s+", " ", p))
            continue
        m = COL_RE.match(p)
        if m:
            name = m.group(1)
            typ = norm_type(m.group(2))
            rest = p[m.end():]
            nullable = "not null" not in rest.lower()
            dm = re.search(r"DEFAULT\s+('(?:[^']|'')*'|[^\s,]+)", rest, re.I)
            default = norm_default(dm.group(1)) if dm else None
            auto = "auto_increment" in rest.lower()
            gen = "generated always" in rest.lower()
            cols[name] = {
                "type": typ,
                "nullable": nullable,
                "default": default,
                "auto": auto,
                "generated": gen,
            }
    return cols, idx, checks


def main():
    ref_t = split_tables(read(REF))
    act_t = split_tables(read(ACT))
    report = {
        "ref_tables": sorted(ref_t),
        "act_tables": sorted(act_t),
        "missing_tables": sorted(set(ref_t) - set(act_t)),
        "extra_tables": sorted(set(act_t) - set(ref_t)),
        "ref_count": len(ref_t),
        "act_count": len(act_t),
        "tables": {},
    }
    only_ref = only_act = 0
    for name in sorted(set(ref_t) & set(act_t)):
        rc, ri, rch = parse_defs(ref_t[name])
        ac, ai, ach = parse_defs(act_t[name])
        d = {"missing_cols": [], "extra_cols": [], "col_diffs": [],
             "missing_idx": [], "extra_idx": [], "idx_diffs": [],
             "ref_checks": rch, "act_checks": ach}
        for c in sorted(set(rc) - set(ac)):
            d["missing_cols"].append(c)
        for c in sorted(set(ac) - set(rc)):
            d["extra_cols"].append(c)
        for c in sorted(set(rc) & set(ac)):
            a, b = rc[c], ac[c]
            for k in ("type", "nullable", "default", "auto"):
                if a[k] != b[k]:
                    d["col_diffs"].append({"col": c, "field": k, "ref": a[k], "act": b[k]})
        for i in sorted(set(ri) - set(ai)):
            d["missing_idx"].append(i)
        for i in sorted(set(ai) - set(ri)):
            d["extra_idx"].append(i)
        for i in sorted(set(ri) & set(ai)):
            if ri[i] != ai[i]:
                d["idx_diffs"].append({"idx": i, "ref": list(ri[i]), "act": list(ai[i])})
        if rch != ach:
            d["checks_diff"] = True
        else:
            d.pop("checks_diff", None)
        d["ref_col_count"] = len(rc)
        d["act_col_count"] = len(ac)
        d["ref_idx_count"] = len(ri)
        d["act_idx_count"] = len(ai)
        if (d["missing_cols"] or d["extra_cols"] or d["col_diffs"] or d["missing_idx"]
                or d["extra_idx"] or d["idx_diffs"] or d.get("checks_diff")):
            report["tables"][name] = d

    with io.open(OUT, "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)

    print("ref tables :", report["ref_count"])
    print("act tables :", report["act_count"])
    print("missing in DB :", report["missing_tables"])
    print("extra in DB   :", report["extra_tables"])
    print("tables with diffs :", len(report["tables"]))
    for t, d in report["tables"].items():
        print("\n== %s ==" % t)
        for k in ("missing_cols", "extra_cols", "col_diffs", "missing_idx", "extra_idx", "idx_diffs"):
            if d[k]:
                print("  %s: %s" % (k, json.dumps(d[k], ensure_ascii=False)))
        if d.get("checks_diff"):
            print("  ref_checks:", d["ref_checks"])
            print("  act_checks:", d["act_checks"])


if __name__ == "__main__":
    main()