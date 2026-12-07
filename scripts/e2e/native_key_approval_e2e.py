import json, os, smtplib, subprocess, time, pathlib
from email.message import EmailMessage
import requests

B=os.environ.get('CORE_BASE','http://127.0.0.1:8080/api/v1'); S=os.environ.get('SERVER_BASE','http://127.0.0.1:8090'); ST=os.environ.get('SERVER_TOKEN','e2e-server-token')
M=os.environ.get('MYSQL_CMD','/opt/homebrew/opt/mysql/bin/mysql -uroot -N -B smartmail'); LOCAL=os.environ.get('E2E_LOCAL_PREFIX','full-'+str(int(time.time()))[-6:]); ADDR=LOCAL+'@'+os.environ.get('MAIL_DOMAIN','smail.local')
E={}
def sql(q): return subprocess.check_output(M.split()+['-e',q],text=True).strip()
def login():
    p={'email':'full@smartmail.local','password':'Password123!','username':'Full E2E'}
    r=requests.post(B+'/auth/login',json={'email':p['email'],'password':p['password']})
    if r.status_code==401:
        requests.post(B+'/auth/register',json=p).raise_for_status()
        r=requests.post(B+'/auth/login',json={'email':p['email'],'password':p['password']})
    r.raise_for_status(); return r.json()['data']['token']
def H(t): return {'Authorization':'Bearer '+t}
def inbound(to,subject,body):
    m=EmailMessage(); m['From']='Alice <alice@gmail.test>'; m['To']=to; m['Subject']=subject; m.set_content(body)
    with smtplib.SMTP(os.environ.get('SMTP_HOST','127.0.0.1'),int(os.environ.get('SMTP_PORT','2525')),timeout=10) as s: s.send_message(m)

t=login(); H1=H(t)
c=requests.post(B+'/native-mailboxes',headers=H1,json={'localPart':LOCAL,'displayName':'Full Agent'}); assert c.status_code==200,c.text
mb=c.json()['data']; mid=mb['id']
server_id=sql(f"SELECT server_mailbox_id FROM native_mailbox WHERE id={mid}")
E['create']={'id':mid,'address':mb['address'],'generation':mb['generation'],'serverId':server_id}

inbound(ADDR,'Initial inbox','hello'); time.sleep(0.5)
r=requests.post(B+f'/native-mailboxes/{mid}/sync',headers=H1); assert r.status_code==200,r.text
assert r.json()['data']['imported']>=1

def issue(mailbox_id, name, read, policy):
    r=requests.post(B+f'/mailboxes/ACCOUNT/{mailbox_id}/agent-keys',headers=H1,
                    json={'name':name,'readAllowed':read,'sendPolicy':policy})
    assert r.status_code==200,r.text
    return r.json()['data']
kr=issue(mid,'read-only',True,'FORBIDDEN'); ka=issue(mid,'approval',True,'APPROVAL_REQUIRED'); kd=issue(mid,'direct',True,'ALLOWED')
E['keys']={'read':{'id':kr['agentKey']['keyId']},'approval':{'id':ka['agentKey']['keyId']},'direct':{'id':kd['agentKey']['keyId']}}
read_key=kr['key']; appr_key=ka['key']; direct_key=kd['key']

def agent_get(key,path,params=None):
    return requests.get(B+path,headers={'X-SMail-Key':key},params=params or {})
def agent_send(key,payload):
    return requests.post(B+'/agent/mail/send',headers={'X-SMail-Key':key},json=payload)

r=agent_get(read_key,f'/agent-api/mailboxes/ACCOUNT/{mid}/messages'); assert r.status_code==200,r.text
items=r.json()['data']['records']; assert items and items[0]['subject']=='Initial inbox',items
E['agent_read']={'http':200,'total':r.json()['data']['total']}

r=agent_send(read_key,{'to':['blocked@example.test'],'subject':'blocked','contentText':'x'})
assert r.status_code==403,(r.status_code,r.text); E['forbidden_send']={'http':403}

r=agent_send(appr_key,{'to':['approve@example.test'],'subject':'Need approval','contentText':'approval body'})
assert r.status_code==202,(r.status_code,r.text)
req=r.json()['data']['requestId']; assert r.json()['data']['status']=='PENDING'
E['approval_send']={'requestId':req,'status':'PENDING'}
r=requests.get(B+f'/agent/approvals/{req}',headers=H1); assert r.status_code==200,r.text
assert r.json()['data']['status']=='PENDING'
r=requests.post(B+f'/agent/approvals/{req}/approve',headers=H1); assert r.status_code==200,r.text
detail=None
for _ in range(30):
    d=requests.get(B+f'/agent/approvals/{req}',headers=H1).json()['data']
    if d['status'] in ('SUBMITTED','FAILED','UNKNOWN'): detail=d; break
    time.sleep(0.5)
assert detail and detail['status']=='SUBMITTED',detail
result_mail=detail['result']['mailId']; assert result_mail
d=requests.get(B+f'/native-mailboxes/{mid}/messages/{result_mail}/delivery',headers=H1)
for _ in range(30):
    if d.status_code==200 and d.json()['data']['status']=='DELIVERED': break
    time.sleep(0.5); d=requests.get(B+f'/native-mailboxes/{mid}/messages/{result_mail}/delivery',headers=H1)
assert d.status_code==200 and d.json()['data']['status']=='DELIVERED',d.text
E['approval_delivered']={'mailId':result_mail,'status':'DELIVERED'}

r=agent_send(direct_key,{'to':['direct@example.test'],'subject':'Direct send','contentText':'direct body'})
assert r.status_code==200,(r.status_code,r.text)
direct=r.json()['data']; assert direct['status']=='SUBMITTED',direct
for _ in range(30):
    d=requests.get(B+f"/native-mailboxes/{mid}/messages/{direct['result']['mailId']}/delivery",headers=H1)
    if d.status_code==200 and d.json()['data']['status']=='DELIVERED': break
    time.sleep(0.5)
assert d.status_code==200 and d.json()['data']['status']=='DELIVERED',d.text
E['direct_delivered']={'mailId':direct['result']['mailId'],'status':'DELIVERED'}

# 撤销 read-only Key，其余 Key 仍可用于自检
r=requests.delete(B+f"/mailboxes/ACCOUNT/{mid}/agent-keys/{kr['agentKey']['keyId']}",headers=H1); assert r.status_code==200,r.text
assert agent_get(read_key,f'/agent-api/mailboxes/ACCOUNT/{mid}/messages').status_code==401
for key in (appr_key,direct_key):
    assert requests.get(B+'/agent-api/key',headers={'X-SMail-Key':key}).status_code==200
E['independent_revoke']={'revokedReadKey':401,'otherKeys':200}

# 再建一个待审批请求，删除时一并取消
r=agent_send(appr_key,{'to':['pending@example.test'],'subject':'Pending delete','contentText':'pending'})
assert r.status_code==202,r.text
pending_req=r.json()['data']['requestId']

wrong=requests.delete(B+f'/native-mailboxes/{mid}',headers=H1,json={'confirmAddress':'wrong@smail.local'})
assert wrong.status_code==400,wrong.text
deleted=requests.delete(B+f'/native-mailboxes/{mid}',headers=H1,json={'confirmAddress':ADDR})
assert deleted.status_code==200,deleted.text
dd=deleted.json()['data']; assert dd['status']=='DELETED'
assert dd['revokedKeyCount']>=2,dd
assert dd['cancelledApprovalCount']>=1,dd
E['delete']=dd
assert requests.get(S+f'/internal/v1/native/mailboxes/{server_id}',headers={'X-SMail-Server-Token':ST}).status_code==410
d=requests.get(B+f'/agent/approvals/{pending_req}',headers=H1)
assert d.status_code==200 and d.json()['data']['status']=='CANCELLED',d.text
assert agent_get(appr_key,f'/agent-api/mailboxes/ACCOUNT/{mid}/messages').status_code==401
with smtplib.SMTP(os.environ.get('SMTP_HOST','127.0.0.1'),int(os.environ.get('SMTP_PORT','2525')),timeout=10) as smtp:
    smtp.ehlo(); smtp.mail('alice@gmail.test'); smtp.putcmd(f'RCPT TO:<{ADDR}>'); code,msg=smtp.getreply()
assert code==550 and b'5.1.1' in msg,(code,msg)
E['post_delete']={'server410':True,'approvalCancelled':True,'oldKey401':True,'smtp':f'{code} {msg.decode()}'}

re=requests.post(B+'/native-mailboxes',headers=H1,json={'localPart':LOCAL,'displayName':'Rebuilt'})
assert re.status_code==200,re.text
rebuilt=re.json()['data']; assert rebuilt['id']!=mid and rebuilt['generation']==2,rebuilt
assert requests.get(B+f'/native-mailboxes/{mid}',headers=H1).status_code==410
inbound(ADDR,'After rebuild','new mailbox'); time.sleep(0.5)
requests.post(B+f"/native-mailboxes/{rebuilt['id']}/sync",headers=H1).raise_for_status()
nk=issue(rebuilt['id'],'new-key',True,'FORBIDDEN')
r=agent_get(nk['key'],f"/agent-api/mailboxes/ACCOUNT/{rebuilt['id']}/messages")
assert r.status_code==200 and r.json()['data']['records'][0]['subject']=='After rebuild',r.text
E['rebuild']={'oldId':mid,'newId':rebuilt['id'],'generation':rebuilt['generation'],'oldId410':True,'newKeyRead':200}

print(json.dumps(E,ensure_ascii=False,indent=2))
pathlib.Path(os.environ.get('EVIDENCE_PATH','/tmp/smail-e2e/full-evidence.json')).write_text(json.dumps(E,ensure_ascii=False,indent=2))
