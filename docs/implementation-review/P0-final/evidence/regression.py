# -*- coding: utf-8 -*-
"""P0 验收回归基线脚本：可重复运行，合并前后对比用。"""
import json, urllib.request, urllib.error, time, uuid, struct, math, subprocess, sys, io
B='http://127.0.0.1:8080/api/v1'
def api(m,p,t=None,b=None,raw=None,ct=None,timeout=60):
    r=urllib.request.Request(B+p,method=m)
    if t: r.add_header('Authorization','Bearer '+t)
    d=None
    if b is not None:
        d=json.dumps(b,ensure_ascii=False).encode('utf-8'); r.add_header('Content-Type','application/json; charset=utf-8')
    if raw is not None: d=raw; r.add_header('Content-Type',ct)
    try:
        with urllib.request.urlopen(r,d,timeout=timeout) as x:
            s=x.read().decode('utf-8'); return x.status,(json.loads(s) if s.strip() else {}),dict(x.headers)
    except urllib.error.HTTPError as e:
        return e.code,e.read().decode('utf-8','replace')[:300],dict(e.headers)

res=[]
def chk(name,ok,extra=''):
    res.append({'name':name,'ok':bool(ok),'extra':extra})

_,a,_=api('POST','/auth/login',b={'username':'demo_alice','password':'Password123!'})
ta=a.get('accessToken','')
_,bb,_=api('POST','/auth/login',b={'username':'demo_bob','password':'Password123!'})
tb=bb.get('accessToken','')
chk('E2E-01 登录 alice', bool(ta))
chk('E2E-02 登录 bob', bool(tb))
_,me,_=api('GET','/auth/me',ta)
chk('E2E-03 /auth/me', me.get('username')=='demo_alice')

# 隔离
_,dir_,_=api('GET','/kb/documents?kbId=kbb_alice_default',ta)
docid=dir_['items'][0]['docId'] if dir_.get('items') else None
if docid:
    c,_,_=api('GET','/kb/documents/'+docid,tb)
    chk('E2E-04 越权文档404', c==404, 'code=%s'%c)

# 上传
tmp=r'E:\java-training\_rb.md'; io.open(tmp,'w',encoding='utf-8').write('# 回归基线\n\n回归测试正文：仙女座星系。')
content=open(tmp,'rb').read(); bd='----b'+uuid.uuid4().hex
body=(f'--{bd}\r\nContent-Disposition: form-data; name="file"; filename="rb.md"\r\nContent-Type: text/markdown\r\n\r\n').encode()+content+f'\r\n--{bd}--\r\n'.encode()
c,up,_=api('POST','/files/upload',ta,raw=body,ct=f'multipart/form-data; boundary={bd}')
chk('E2E-05 上传MD', c==201, 'ws=%s'%up.get('workspaceId'))

# 建一篇正文与查询词严格匹配的文档，保证检索用例不依赖历史残留数据
_md = "# 回归检索锚点\n\n回归锚点行星是天狼星，可用于回归检索验证。\n\n## 锚点小节\n\n回归锚点小节内容。"
_docid = None
c_doc,doc,_=api('POST','/kb/documents',ta,{'kbId':'kbb_alice_default','title':'回归检索锚点','contentMarkdown':_md})
chk('E2E-05b 建检索锚点文档', c_doc==201, 'doc=%s'%doc.get('docId'))
_kb = 'kbb_alice_default'

# 检索
_,sr,_=api('POST','/kb/search',ta,{'kbIds':['kbb_alice_default'],'query':'回归锚点行星','limit':5})
chk('E2E-06 ngram检索带出处', sr.get('indexStatus')=='HEALTHY' and len(sr.get('items',[]))>0, 'hits=%d'%len(sr.get('items',[])))

# 错误码
c,_,_=api('GET','/definitely-not-a-route',ta); chk('E2E-07 未匹配404', c==404, 'code=%s'%c)
c,_,_=api('GET','/tools/timers',ta); chk('E2E-08 方法405', c==405, 'code=%s'%c)
c,_,_=api('GET','/kb/documents',ta); chk('E2E-09 缺参400', c==400, 'code=%s'%c)

# 记忆
_,m,_=api('POST','/memories',ta,{'category':'FACT','topicKey':'rb.'+uuid.uuid4().hex[:6],'scope':'GLOBAL','contentText':'回归基线记忆','confirmed':True})
chk('E2E-10 记忆CONFIRMED', m.get('status')=='CONFIRMED')

# 计时
_,t1,_=api('POST','/tools/timers',ta,{'mode':'POMODORO','durationSec':60})
chk('E2E-11 番茄钟RUNNING', t1.get('status')=='RUNNING')

# Agent 全链路
_,g,_=api('GET','/auth/grants?status=ACTIVE',ta)
wr=[x['grantId'] for x in g.get('items',[]) if x.get('actionScope')=='WRITE' and x.get('resourceDomain') in ('KB','*')]
_,run,_=api('POST','/tasks/runs',ta,{'goal':'帮我写一篇笔记，回归基线验证','grantIds':wr})
rid=run.get('taskRunId'); ok=False; st=None
for i in range(30):
    _,tv,_=api('GET','/tasks/runs/'+rid,ta)
    st=tv.get('status')
    if tv.get('subStatus')=='WAITING_APPROVAL':
        _,ap,_=api('GET','/auth/approvals?status=PENDING',ta)
        mine=[x for x in ap.get('items',[]) if x.get('actionType')=='kb.create_note']
        if mine: api('POST','/auth/approvals/%s/decision'%mine[0]['approvalId'],ta,{'decision':'APPROVED','comment':'rb'})
    if st=='SUCCEEDED': ok=True; break
    if st in ('FAILED','CANCELLED','PARTIAL'): break
    time.sleep(2)
chk('E2E-12 Agent审批写笔记', ok, 'status=%s'%st)

# 流式
_,ses,_=api('POST','/chat/sessions',ta,{'title':'rb-sse','mode':'QA','kbIds':['kbb_alice_default']})
c_send,msg,_=api('POST','/chat/sessions/%s/messages'%ses.get('sessionId'),ta,{'content':'回归锚点行星'})
if not isinstance(msg,dict): msg={'streamUrl':''}
raw=subprocess.run(['C:\\Windows\\system32\\curl.exe','-sS','-N','--max-time','25','-H','Authorization: Bearer '+ta,'-H','Accept: text/event-stream','http://127.0.0.1:8080'+msg.get('streamUrl','')],capture_output=True,text=True,encoding='utf-8',errors='replace').stdout
evs=[b for b in raw.split('\n\n') if b.strip()]
has_cit='citation.attached' in raw; has_done='stream.completed' in raw
chk('E2E-13 SSE流式+引用', has_cit and has_done, 'events=%d'%len(evs))

failed=[r for r in res if not r['ok']]
print(json.dumps({'total':len(res),'passed':len(res)-len(failed),'failed':len(failed),'fails':failed},ensure_ascii=False,indent=1))
io.open(r'E:\java-training\workspace\docs\implementation-review\P0-final\evidence\regression-baseline.json','w',encoding='utf-8').write(json.dumps(res,ensure_ascii=False,indent=1))
