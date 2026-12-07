# -*- coding: utf-8 -*-
import yaml
p=r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d=yaml.safe_load(open(p,encoding="utf-8"))
methods={"get","post","put","patch","delete"}
print("%-6s %-50s %s"%("METH","PATH","EXPECTED STATUS CODES"))
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        codes=[c for c in (op.get("responses") or {}).keys() if c!="default"]
        print("%-6s %-50s %s"%(m.upper(),path,",".join(codes)))
