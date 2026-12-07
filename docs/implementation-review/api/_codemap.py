# -*- coding: utf-8 -*-
import re, os, json
root = r"E:\java-training\workspace\backend\src\main\java\com\xiaozhaios"
out=[]
ARGS = r'(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?'
anon_pattern = lambda ann: re.compile(r'@' + ann + r'\b' + ARGS)
for dirpath,_,files in os.walk(root):
    for f in files:
        if not f.endswith("Controller.java"): continue
        p=os.path.join(dirpath,f)
        src=open(p,encoding="utf-8").read()
        base=""
        m=anon_pattern("RequestMapping").search(src)
        if m and m.group(1): base=m.group(1)
        rel=p.replace(root+os.sep,"").replace("\\","/")
        lines=src.split("\n")
        for i,l in enumerate(lines):
            for ann in ["GetMapping","PostMapping","PutMapping","PatchMapping","DeleteMapping"]:
                mm=anon_pattern(ann).search(l)
                if mm:
                    path=mm.group(1) or ""
                    full=(base.rstrip("/")+"/"+path.lstrip("/")) if path else base
                    full=re.sub(r'/+','/',full)
                    method=ann.replace("Mapping","").upper()
                    sig=""
                    for j in range(i,min(i+9,len(lines))):
                        if re.search(r'(public|private|protected)\s', lines[j]):
                            sig=lines[j].strip(); break
                    out.append({"file":rel,"line":i+1,"method":method,"path":full,"sig":sig})
open(r"E:\java-training\workspace\docs\implementation-review\api\_codeops.json","w",encoding="utf-8").write(json.dumps(out,ensure_ascii=False,indent=1))
print("controller mappings:",len(out))
for o in out:
    print('%-7s %-58s %s:%d' % (o["method"], o["path"], o["file"], o["line"]))
