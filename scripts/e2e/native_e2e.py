import json, os, smtplib, subprocess, sys, time, pathlib, email
from email.message import EmailMessage
import requests

BASE=os.environ.get('CORE_BASE','http://127.0.0.1:8080/api/v1')
SERVER=os.environ.get('SERVER_BASE','http://127.0.0.1:8090')
STOKEN=os.environ.get('SERVER_TOKEN','e2e-server-token')
MYSQL=os.environ.get('MYSQL_CMD','/opt/homebrew/opt/mysql/bin/mysql -uroot -N -B smartmail')
EVID={}
def sql(q):
    out=subprocess.check_output(MYSQL.split()+['-e',q], text=True)
    return [line.split('\t') for line in out.strip().splitlines() if line.strip()]
def login():
    payload={'email':os.environ.get('E2E_EMAIL','e2e@smartmail.local'),'password':'Password123!','username':'E2E'}
    r=requests.post(BASE+'/auth/login',json={'email':payload['email'],'password':payload['password']},timeout=10)
    if r.status_code==401:
        requests.post(BASE+'/auth/register',json=payload,timeout=10).raise_for_status()
        r=requests.post(BASE+'/auth/login',json={'email':payload['email'],'password':payload['password']},timeout=10)
    r.raise_for_status(); return r.json()['data']['token']
def H(t): return {'Authorization':'Bearer '+t}
def create(t,local,display=None):
    body={'localPart':local}
    if display: body['displayName']=display
    r=requests.post(BASE+'/native-mailboxes',headers=H(t),json=body,timeout=20)
    return r.status_code, r.json()
def sync(t,id):
    r=requests.post(BASE+f'/native-mailboxes/{id}/sync',headers=H(t),timeout=30)
    return r.status_code, r.json()
def inbound(to,subject,body,attach_name=None,attach_bytes=None):
    msg=EmailMessage(); msg['From']='Alice <alice@gmail.test>'; msg['To']=to; msg['Subject']=subject
    msg.set_content(body)
    if attach_name: msg.add_attachment(attach_bytes, maintype='application', subtype='octet-stream', filename=attach_name)
    with smtplib.SMTP('127.0.0.1',2525,timeout=10) as s:
        s.send_message(msg)
    return msg['Message-ID']
def rcpt(address):
    with smtplib.SMTP('127.0.0.1',2525,timeout=10) as s:
        s.ehlo(); s.mail('alice@gmail.test')
        s.putcmd('RCPT TO:<%s>'%address)
        return s.getreply()
def server_get(mid):
    r=requests.get(SERVER+f'/internal/v1/native/mailboxes/{mid}',headers={'X-SMail-Server-Token':STOKEN},timeout=10)
    return r.status_code, r.json()

t=login(); EVID['login']='ok'
local=os.environ.get('E2E_LOCAL_PREFIX','e2e-'+str(int(time.time()))[-6:])
st,created=create(t,local,'E2E Agent')
assert st==200 and created['data']['status']=='ACTIVE', (st,created)
first=created['data']; old_id=first['id']; address=first['address']
old_server=sql(f"SELECT server_mailbox_id FROM native_mailbox WHERE id={old_id}")[0][0]
EVID['create_first']={'id':old_id,'address':address,'serverId':old_server,'generation':first['generation']}

inbound(address,'First native message','Hello from external SMTP', 'in.txt', b'inbound-file-content')
st,sy=sync(t,old_id); assert st==200 and sy['data']['imported']>=1, (st,sy)
r=requests.get(BASE+'/workspace/mail-items',headers=H(t),params={'view':'inbox','accountId':old_id},timeout=10).json()
items=r['data']['records']; assert items, r
mail=items[0]; assert mail['subject']=='First native message', mail
detail=requests.get(BASE+f"/mails/{mail['mailId']}",headers=H(t),timeout=10).json()['data']
assert 'Hello from external SMTP' in (detail['contentText'] or ''), detail
atts=detail['attachments']; assert atts, detail
data=requests.get('http://127.0.0.1:8080'+atts[0]['downloadUrl'] if atts[0].get('downloadUrl') else BASE+f"/attachments/{atts[0]['id']}/download",headers=H(t),timeout=10).content
assert data==b'inbound-file-content', data
EVID['inbound_read']={'mailId':mail['mailId'],'subject':mail['subject'],'attachmentBytes':len(data)}

# A03/A04 hook tables (stand-ins; real services merge in integration branch)
sql("""CREATE TABLE IF NOT EXISTS agent_api_key (id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT NOT NULL, mailbox_type VARCHAR(20) NOT NULL, mailbox_id BIGINT NOT NULL, name VARCHAR(80), key_prefix VARCHAR(24), key_hash VARCHAR(64), read_allowed BOOLEAN DEFAULT TRUE, send_policy VARCHAR(24) DEFAULT 'FORBIDDEN', status VARCHAR(16) NOT NULL, created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, last_used_at TIMESTAMP NULL, revoked_at TIMESTAMP NULL, revoked_reason VARCHAR(255));""")
sql("""CREATE TABLE IF NOT EXISTS agent_send_request (request_id VARCHAR(64) PRIMARY KEY, user_id BIGINT NOT NULL, mailbox_id BIGINT NOT NULL, status VARCHAR(20) NOT NULL, version BIGINT DEFAULT 0, cancel_reason VARCHAR(500), cancelled_at TIMESTAMP NULL, updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP);""")
uid=sql("SELECT id FROM sys_user WHERE email='%s'" % os.environ.get('E2E_EMAIL','e2e@smartmail.local'))[0][0]
sql(f"INSERT INTO agent_api_key(user_id,mailbox_type,mailbox_id,name,key_prefix,key_hash,status) VALUES({uid},'ACCOUNT',{old_id},'e2e','smk_e2e','hash_e2e','ACTIVE')")
sql(f"INSERT INTO agent_send_request(request_id,user_id,mailbox_id,status) VALUES('e2e-req-{old_id}',{uid},{old_id},'PENDING')")

wrong=requests.delete(BASE+f'/native-mailboxes/{old_id}',headers=H(t),json={'confirmAddress':'wrong@smail.local'},timeout=10)
assert wrong.status_code==400, wrong.text
EVID['wrong_address_delete']={'http':wrong.status_code}
deleted=requests.delete(BASE+f'/native-mailboxes/{old_id}',headers=H(t),json={'confirmAddress':address},timeout=30)
assert deleted.status_code==200, deleted.text
dd=deleted.json()['data']; assert dd['status']=='DELETED'; EVID['delete']=dd
code,body=server_get(old_server); assert code==410, (code,body)
EVID['old_server_after_delete']={'http':code,'code':body.get('code')}
r=rcpt(address); assert r[0]==550 and '5.1.1' in r[1].decode(), r
EVID['smtp_after_delete']={'code':r[0],'message':r[1].decode()}
assert sql(f"SELECT status FROM agent_api_key WHERE mailbox_id={old_id}")[0][0]=='REVOKED'
assert sql(f"SELECT status FROM agent_send_request WHERE mailbox_id={old_id}")[0][0]=='CANCELLED'

rebuilt=create(t,local,'E2E Second'); assert rebuilt[0]==200, rebuilt
second=rebuilt[1]['data']; new_id=second['id']
assert new_id!=old_id and second['generation']==2, second
new_server=sql(f"SELECT server_mailbox_id FROM native_mailbox WHERE id={new_id}")[0][0]
assert new_server!=old_server
EVID['rebuild']={'oldId':old_id,'newId':new_id,'generation':second['generation'],'newServerId':new_server}
gone=requests.get(BASE+f'/native-mailboxes/{old_id}',headers=H(t),timeout=10); assert gone.status_code==410, gone.text
EVID['old_core_id_after_rebuild']={'http':gone.status_code}

inbound(address,'Second native message','Rebuilt mailbox works',None,None)
st,sy=sync(t,new_id); assert st==200 and sy['data']['imported']>=1, (st,sy)
r=requests.get(BASE+'/workspace/mail-items',headers=H(t),params={'view':'inbox','accountId':new_id},timeout=10).json()
subjects=[i['subject'] for i in r['data']['records']]; assert 'Second native message' in subjects, subjects
EVID['rebuild_read']={'subjects':subjects}

up=requests.post(BASE+'/compose/attachments',headers=H(t),files={'file':('outbound.txt',b'outbound-file-content','text/plain')},timeout=10)
assert up.status_code==200, up.text
pending=up.json()['data']['pendingAttachmentId']
send=requests.post(BASE+'/mails',headers=H(t),json={'accountId':new_id,'to':['sink@example.test'],'subject':'Outbound from native','contentText':'hello outbound','pendingAttachmentIds':[pending]},timeout=30)
assert send.status_code==200, send.text
sent=send.json()['data']; sent_mail=sent['mailId']
EVID['outbound_submit']={'mailId':sent_mail,'delivery':sent['delivery']}
status=None
for _ in range(30):
    d=requests.get(BASE+f'/native-mailboxes/{new_id}/messages/{sent_mail}/delivery',headers=H(t),timeout=10)
    if d.status_code==200:
        status=d.json()['data']['status']
        if status in ('DELIVERED','PARTIAL','FAILED'): break
    time.sleep(1)
assert status=='DELIVERED', status
EVID['outbound_delivered']={'status':status}
time.sleep(1)
sink_files=sorted(pathlib.Path(os.environ.get('SINK_DIR','/tmp/smail-e2e/inbound')).glob('*.eml'))
found=None
for f in sink_files:
    text=f.read_text(errors='replace')
    if 'Outbound from native' in text:
        found=f
        assert 'outbound-file-content' in text or 'b3V0Ym91bmQtZmlsZS1jb250ZW50' in text, 'attachment missing in sink mail'
        break
assert found, 'outbound mail not found in sink'
EVID['sink_outbound']={'file':str(found),'files':len(sink_files)}

print(json.dumps(EVID,ensure_ascii=False,indent=2))
pathlib.Path(os.environ.get('EVIDENCE_PATH','/tmp/smail-e2e/evidence.json')).write_text(json.dumps(EVID,ensure_ascii=False,indent=2))
