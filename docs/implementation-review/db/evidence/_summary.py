import json, io
d = json.load(io.open(r"E:\java-training\workspace\docs\implementation-review\db\evidence\schema-diff.json", encoding="utf-8"))
print("ref", d["ref_count"], "act", d["act_count"], "missing", d["missing_tables"], "extra", d["extra_tables"])
print("diffs:", list(d["tables"].keys()))
