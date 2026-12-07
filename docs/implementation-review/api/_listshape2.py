# -*- coding: utf-8 -*-
import yaml
p=r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d=yaml.safe_load(open(p,encoding="utf-8")); comps=d["components"]["schemas"]
def desc(s):
    if "$ref" in s:
        nm=s["$ref"].split("/")[-1]; c=comps.get(nm,{})
        return "REF %s(addl=%s)"%(nm,c.get("additionalProperties","unset"))
    if s.get("type")=="array": return "array<"+desc(s.get("items",{}))+">"
    if s.get("type")=="object": return "obj(props=%s,addl=%s,req=%s)"%(list((s.get("properties") or {}).keys()),s.get("additionalProperties","unset"),s.get("required"))
    return str(s.get("type"))
methods={"get","post","put","patch","delete"}
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        for code,rv in (op.get("responses") or {}).items():
            if code!="200": continue
            for ct,cv in (rv.get("content") or {}).items():
                s=cv.get("schema",{})
                if s.get("type")=="object" and "items" in (s.get("properties") or {}):
                    print("%-6s %-44s env=%s"%(m.upper(),path,list(s["properties"].keys())))
                    print("%-6s %-44s item=%s"%("","",desc(s["properties"]["items"])))
