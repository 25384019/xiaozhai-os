# -*- coding: utf-8 -*-
import re,os
root=r"E:\java-training\workspace\backend\src\main\java\com\xiaozhaios"
for dirpath,_,files in os.walk(root):
    for f in files:
        if not f.endswith("Controller.java"): continue
        p=os.path.join(dirpath,f); src=open(p,encoding="utf-8").read(); lines=src.split("\n")
        rel=p.replace(root+os.sep,"").replace("\\","/")
        base=""
        m=re.search(r'@RequestMapping\(\s*(?:value\s*=\s*)?"([^"]*)"',src)
        if m: base=m.group(1)
        cur_status=None
        for i,l in enumerate(lines):
            sm=re.search(r'@ResponseStatus\(\s*(?:value\s*=\s*)?(?:HttpStatus\.)?(\w+)',l)
            if sm: cur_status=sm.group(1)
            for ann in ["GetMapping","PostMapping","PutMapping","PatchMapping","DeleteMapping"]:
                mm=re.search(r'@'+ann+r'\b'+(r'(?:\(\s*(?:value\s*=\s*)?"([^"]*)")?'),l)
                if mm:
                    path=mm.group(1) or ""
                    full=(base.rstrip('/')+'/'+path.lstrip('/')) if path else base
                    full=re.sub(r'/+','/',full)
                    st=cur_status if cur_status else ("201" if ann=="PostMapping" else "204" if ann=="DeleteMapping" else "200")
                    print("%-6s %-50s status=%s (%s)"%(ann.replace('Mapping','').upper(),full,st,rel))
                    cur_status=None
