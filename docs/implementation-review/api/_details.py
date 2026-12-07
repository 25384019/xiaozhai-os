# -*- coding: utf-8 -*-
import yaml, json
p = r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml"
d = yaml.safe_load(open(p, encoding="utf-8"))
comps = d.get("components",{}).get("schemas",{})

def resolve(ref):
    if not ref: return None
    name = ref.split("/")[-1]
    return name

def flatten(schema, depth=0):
    """return dict of prop->type/enum/required info, recursing one level into refs"""
    if schema is None: return {}
    if "$ref" in schema:
        nm = resolve(schema["$ref"])
        return flatten(comps.get(nm,{}), depth)
    props = {}
    for k,v in (schema.get("properties") or {}).items():
        t = v.get("type")
        if not t and "$ref" in v: t = "ref:"+resolve(v["$ref"])
        if t == "array":
            it = v.get("items",{})
            t = "array<" + (it.get("type") or ("ref:"+resolve(it["$ref"]) if "$ref" in it else "?")) + ">"
        props[k] = {"type":t, "enum":v.get("enum"), "required": k in (schema.get("required") or []),
                    "nullable": v.get("nullable", False)}
    return props

rows=[]
methods={"get","post","put","patch","delete"}
for path,item in d["paths"].items():
    for m,op in item.items():
        if m.lower() not in methods: continue
        # request
        req_props={}; req_required=[]; req_ct=None
        rb = op.get("requestBody")
        if rb:
            for ct,cv in (rb.get("content") or {}).items():
                req_ct=ct
                sch=cv.get("schema",{})
                if "$ref" in sch:
                    sch=comps.get(resolve(sch["$ref"]),{})
                for k,v in (sch.get("properties") or {}).items():
                    t=v.get("type")
                    if t=="array":
                        it=v.get("items",{}); t="array<"+(it.get("type") or ("ref:"+resolve(it["$ref"]) if "$ref" in it else "?"))+">"
                    if not t and "$ref" in v: t="ref:"+resolve(v["$ref"])
                    req_props[k]={"type":t,"enum":v.get("enum"),"required":k in (sch.get("required") or []),"nullable":v.get("nullable",False),"format":v.get("format")}
                req_required=[x for x in (sch.get("required") or [])]
                break
        # params
        params=[{"name":pp.get("name"),"in":pp.get("in"),"required":pp.get("required",False),"schema":pp.get("schema")} for pp in op.get("parameters",[])]
        # responses
        resps={}
        for code,rv in (op.get("responses") or {}).items():
            ct=None; sch={}
            for c2,cv2 in (rv.get("content") or {}).items():
                ct=c2; sch=cv2.get("schema",{}); break
            resps[code]={"ct":ct,"schema":sch}
        rows.append({"path":path,"method":m.upper(),"req_props":req_props,"req_required":req_required,
                     "req_content_type":req_ct,"params":params,"responses":resps})
outp=r"E:\java-training\workspace\docs\implementation-review\api\_details.json"
json.dump({"ops":rows,"schemas":{k:flatten(v) for k,v in comps.items()}}, open(outp,"w",encoding="utf-8"), ensure_ascii=False, indent=1)
print("wrote", outp, "ops", len(rows), "schemas", len(comps))
