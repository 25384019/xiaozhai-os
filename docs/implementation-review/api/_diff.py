# -*- coding: utf-8 -*-
import json
base=r"E:\java-training\workspace\docs\implementation-review\api"
ops=json.load(open(base+r"\_ops.json",encoding="utf-8"))
code=json.load(open(base+r"\_codeops.json",encoding="utf-8"))
os_set={(o["method"],o["path"]) for o in ops}
cs_set={(o["method"],o["path"]) for o in code}
print("OpenAPI ops:",len(os_set)," Code mappings:",len(cs_set))
print("\n=== In OpenAPI but NOT in code ===")
for k in sorted(os_set-cs_set): print(" ",k)
print("\n=== In code but NOT in OpenAPI ===")
for k in sorted(cs_set-os_set): print(" ",k)
print("\n=== Duplicates in code ===")
from collections import Counter
c=Counter((o["method"],o["path"]) for o in code)
for k,v in c.items():
    if v>1: print("  DUP:",k,v)
