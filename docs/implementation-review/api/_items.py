# -*- coding: utf-8 -*-
import yaml,json
p=r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d=yaml.safe_load(open(p,encoding="utf-8"))
comps=d["components"]["schemas"]
methods={"get","post","put","patch","delete"}
def desc(sch,indent="    "):
    if not isinstance(sch,dict): return str(sch)
    if "$ref" in sch:
        nm=sch["$ref"].split("/")[-1]; c=comps.get(nm,{})
        return "REF %s (addlProps=%s, props=%s)"%(nm,c.get("additionalProperties","unset"),list((c.get("properties") or {}).keys()))
    if sch.get("type")=="array":
        return "array<"+desc(sch.get("items",{}))+" >"
    if sch.get("type")=="object":
        return "inline obj props=%s addlProps=%s"%(list((sch.get("properties") or {}).keys()),sch.get("additionalProperties","unset"))
    return str(sch.get("type"))
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        for code,rv in (op.get("responses") or {}).items():
            if code!="200": continue
            for ct,cv in (rv.get("content") or {}).items():
                sch=cv.get("schema",{})
                if sch.get("type")=="object" and "items" in (sch.get("properties") or {}):
                    its=sch["properties"]["items"]
                    print("%-6s %-42s"%("",path))
                    print("       ITEM ->", desc(its))
