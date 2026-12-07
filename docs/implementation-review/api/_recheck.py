# -*- coding: utf-8 -*-
import yaml, json
p = r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d = yaml.safe_load(open(p, encoding="utf-8"))
methods={"get","post","put","patch","delete"}
ops=[]
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        ops.append((m.upper(),path))
print("TOTAL OPS NOW:",len(ops))
code=json.load(open(r"E:\java-training\workspace\docs\implementation-review\api\_codeops.json",encoding="utf-8"))
cs={(o["method"],o["path"]) for o in code}
os_=set(ops)
print("in OAS not in code:",sorted(os_-cs))
print("in code not in OAS:",sorted(cs-os_))
json.dump([{"method":m,"path":p_} for m,p_ in ops], open(r"E:\java-training\workspace\docs\implementation-review\api\_ops2.json","w",encoding="utf-8"), ensure_ascii=False, indent=1)
