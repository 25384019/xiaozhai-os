# -*- coding: utf-8 -*-
import json
p=r"E:\java-training\workspace\docs\implementation-review\api\_details.json"
d=json.load(open(p,encoding="utf-8"))
ops=d["ops"]
for o in ops:
    print("="*100)
    print(o["method"], o["path"])
    if o["params"]:
        print("  PARAMS:", [(x["name"],x["in"],"REQ" if x["required"] else "opt") for x in o["params"]])
    if o["req_props"]:
        print("  BODY CT:", o["req_content_type"], " required=",o["req_required"])
        for k,v in o["req_props"].items():
            print("    -",k, v["type"], "REQ" if v["required"] else "opt", "enum="+str(v["enum"]) if v["enum"] else "")
    for code,r in o["responses"].items():
        sch=r["schema"]
        if "$ref" in sch:
            desc="REF "+sch["$ref"].split("/")[-1]
        elif sch.get("type")=="array":
            it=sch.get("items",{}); desc="array<"+(it.get("type") or it.get("$ref","?"))+">"
        elif sch.get("type")=="object":
            desc="inline obj props="+str(list((sch.get("properties") or {}).keys()))
        elif sch.get("type"):
            desc=sch.get("type")
        else:
            desc=str(sch)
        print("   RESP",code,r["ct"],"->",desc)
