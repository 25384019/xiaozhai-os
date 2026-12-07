# -*- coding: utf-8 -*-
import yaml
p = r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d = yaml.safe_load(open(p, encoding="utf-8"))
comps=d["components"]["schemas"]
print("=== Component schemas (%d) ===" % len(comps))
for k,v in comps.items():
    ap = v.get("additionalProperties", "unset")
    props=list((v.get("properties") or {}).keys())
    print("%-30s type=%s additionalProperties=%s props=%s" % (k, v.get("type"), ap, props))
