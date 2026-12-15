import socket, threading, pathlib, time, sys

HOST='127.0.0.1'; PORT=int(sys.argv[1]) if len(sys.argv)>1 else 2526
OUT=pathlib.Path(sys.argv[2]) if len(sys.argv)>2 else pathlib.Path('/tmp/smail-e2e/inbound')
OUT.mkdir(parents=True, exist_ok=True)
count=0

def handle(conn):
    global count
    f=conn.makefile('rb')
    def send(line): conn.sendall((line+'\r\n').encode())
    send('220 sink.local ESMTP')
    data_mode=False; buf=[]; mail_from=''; rcpts=[]
    while True:
        line=f.readline()
        if not line: break
        text=line.decode('utf-8','replace').rstrip('\r\n')
        if data_mode:
            if text=='.':
                data_mode=False
                count+=1
                path=OUT/f'{count:04d}.eml'
                path.write_bytes(b'\n'.join(buf))
                (OUT/f'{count:04d}.meta').write_text(f'from={mail_from}\nto={",".join(rcpts)}\n')
                buf=[]
                send('250 2.0.0 Ok: queued')
            else:
                if text.startswith('..'): text=text[1:]
                buf.append(text.encode())
            continue
        upper=text.upper()
        if upper.startswith('EHLO') or upper.startswith('HELO'):
            send('250-sink.local'); send('250-8BITMIME'); send('250 SIZE 26214400')
        elif upper.startswith('MAIL FROM'):
            mail_from=text; send('250 2.1.0 Ok')
        elif upper.startswith('RCPT TO'):
            rcpts.append(text); send('250 2.1.5 Ok')
        elif upper=='DATA':
            data_mode=True; buf=[]; send('354 End data with <CR><LF>.<CR><LF>')
        elif upper=='QUIT':
            send('221 Bye'); break
        elif upper=='RSET':
            buf=[]; rcpts=[]; mail_from=''; send('250 2.0.0 Ok')
        else:
            send('250 2.0.0 Ok')
    conn.close()

s=socket.socket(); s.setsockopt(socket.SOL_SOCKET,socket.SO_REUSEADDR,1); s.bind((HOST,PORT)); s.listen(20)
print(f'sink listening {HOST}:{PORT} -> {OUT}', flush=True)
while True:
    c,_=s.accept(); threading.Thread(target=handle,args=(c,),daemon=True).start()
