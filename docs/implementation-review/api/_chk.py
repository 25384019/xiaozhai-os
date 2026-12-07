import yaml
d=yaml.safe_load(open(r"E:\java-training\docs\pre-development\05-interface-design\03-openapi-draft.yaml",encoding="utf-8"))
for nm in ["FileObject","AuthGrant","ApprovalTicket","MemoryEntry","UserProfile"]:
    s=d["components"]["schemas"][nm]
    print(nm,"additionalProperties=",s.get("additionalProperties","unset"),"props=",list(s.get("properties",{}).keys()))
