import yaml, json
p = r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d = yaml.safe_load(open(p, encoding="utf-8"))
ops = []
methods = {"get","post","put","patch","delete"}
for path, item in d["paths"].items():
    for m, op in item.items():
        if m.lower() not in methods: continue
        req = op.get("requestBody", {})
        reqschema = None
        try:
            c = req.get("content", {})
            for ct, v in c.items():
                reqschema = v.get("schema", {}).get("$ref") or v.get("schema", {}).get("type")
                break
        except Exception: pass
        resp = {}
        for code, rv in op.get("responses", {}).items():
            ref = None
            try:
                for ct, v in rv.get("content", {}).items():
                    ref = v.get("schema", {}).get("$ref") or v.get("schema", {}).get("type")
                    break
            except Exception: pass
            resp[code] = ref
        ops.append({"path": path, "method": m.upper(), "summary": op.get("summary",""),
                    "tags": op.get("tags", []), "operationId": op.get("operationId",""),
                    "req": reqschema, "reqRequired": req.get("required", False),
                    "resp": resp, "params": [ (pp.get("name"), pp.get("in"), pp.get("required")) for pp in op.get("parameters",[]) ]})
print("TOTAL OPS:", len(ops))
json.dump(ops, open(r"E:\java-training\workspace\docs\implementation-review\api\_ops.json","w",encoding="utf-8"), ensure_ascii=False, indent=1)
for o in ops:
    print(f"{o['method']:6} {o['path']:55} | {o['summary'][:45]}")
