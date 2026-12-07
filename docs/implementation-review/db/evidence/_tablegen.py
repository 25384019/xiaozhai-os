import json, io, re, subprocess, os
EVID = r"E:\java-training\workspace\docs\implementation-review\db\evidence"
d = json.load(io.open(os.path.join(EVID,"schema-diff.json"), encoding="utf-8"))
diffs = d["tables"]
# expected index/col counts from schema.sql parse
import sys
sys.path.insert(0, EVID)
from cmp_schema import split_tables, parse_defs, read, REF, ACT
ref = split_tables(read(REF)); act = split_tables(read(ACT))
rows = []
for name in sorted(ref):
    rc, ri, rch = parse_defs(ref[name])
    ac, ai, ach = parse_defs(act[name])
    col_ok = (set(rc)==set(ac)) and all(all(rc[c][k]==ac[c][k] for k in ("type","nullable","default")) for c in rc)
    idx_ok = (set(ri)==set(ai)) and all(ri[i][0]==ai[i][0] and ri[i][1]==ai[i][1] for i in ri)
    note = ""
    if name in diffs:
        dd = diffs[name]
        if dd.get("idx_diffs") or dd.get("missing_idx") or dd.get("extra_idx") or dd.get("missing_cols") or dd.get("extra_cols") or dd.get("col_diffs"):
            note = "见下"
        elif dd.get("checks_diff"):
            note = "CHECK 括号展开，语义一致"
    rows.append((name, len(rc), len(ac), len(ri), len(ai), "✅" if col_ok else "❌", "✅" if idx_ok else "❌", note))
print("| # | 表名 | schema.sql 列数 | 实际列数 | 期望索引数 | 实际索引数 | 字段完整 | 索引完整 | 备注 |")
print("|---|---|---|---|---|---|---|---|---|")
for i,r in enumerate(rows,1):
    print("| %d | `%s` | %d | %d | %d | %d | %s | %s | %s |" % (i, r[0], r[1], r[2], r[3], r[4], r[5], r[6], r[7]))
