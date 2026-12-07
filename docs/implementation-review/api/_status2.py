# -*- coding: utf-8 -*-
import re,os,json
root=r"E:\java-training\workspace\backend\src\main\java\com\xiaozhaios"
out=[]
for dirpath,_,files in os.walk(root):
    for f in files:
        if not f.endswith("Controller.java"): continue
        p=os.path.join(dirpath,f); lines=open(p,encoding="utf-8").read().split("\n")
        rel=p.replace(root+os.sep,"").replace("\\","/")
        base=""
        for l in lines:
            m=re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"',l)
            if m: base=m.group(1); break
        for i,l in enumerate(lines):
            for ann in ["GetMapping","PostMapping","PutMapping","PatchMapping","DeleteMapping"]:
                if not re.search(r'@'+ann+r'\b',l): continue
                mm=re.search(r'@'+ann+r'\b(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?',l)
                path=mm.group(1) or ""
                full=(base.rstrip('/')+'/'+path.lstrip('/')) if path else base
                full=re.sub(r'/+','/',full)
                # search @ResponseStatus within [i-4, i+6]
                status=None
                for j in range(max(0,i-4),min(len(lines),i+7)):
                    sm=re.search(r'@ResponseStatus\(\s*(?:value\s*=\s*)?(?:HttpStatus\.)?(\w+)',lines[j])
                    if sm: status=sm.group(1)
                out.append({"method":ann.replace("Mapping","").upper(),"path":full,"status":status,"file":rel,"line":i+1})
json.dump(out,open(r"E:\java-training\workspace\docs\implementation-review\api\_status2.json","w",encoding="utf-8"),ensure_ascii=False,indent=1)
for o in out:
    print("%-6s %-50s %-12s %s:%d"%(o["method"],o["path"],o["status"] or "(default)",o["file"],o["line"]))
