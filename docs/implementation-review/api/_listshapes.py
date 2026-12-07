# -*- coding: utf-8 -*-
import yaml,json
p=r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d=yaml.safe_load(open(p,encoding="utf-8"))
# For each op, describe list response shape precisely
methods={"get","post","put","patch","delete"}
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        for code,rv in (op.get("responses") or {}).items():
            for ct,cv in (rv.get("content") or {}).items():
                sch=cv.get("schema",{})
                if sch.get("type")=="object" and "items" in (sch.get("properties") or {}):
                    props=list(sch["properties"].keys())
                    ap=sch.get("additionalProperties","unset")
                    req=sch.get("required")
                    print("%-6s %-45s %s props=%s addlProps=%s required=%s"%(m.upper(),path,code,props,ap,req))
