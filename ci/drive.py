import asyncio,struct,json,hashlib,os,re,subprocess,sys,time,threading,base64
H=struct.Struct(">BIH"); FAILS=[]
def sh(*a,t=60):
    try: return subprocess.run(["adb",*a],capture_output=True,text=True,timeout=t,errors="replace").stdout
    except subprocess.TimeoutExpired: return ""
def s(c,t=60): return sh("shell",c,t=t)
def ok(n,c,x=""):
    print(("PASS " if c else "FAIL ")+n,x,flush=True)
    if not c: FAILS.append(n)
VER={"latest":0}
SITE={"down":False,"v":"VERSION ONE","hits":[]}
PAGE="""<!doctype html><meta name=viewport content="width=device-width"><body style="margin:0;font:18px sans-serif"><div style="background:#14202b;color:#fff;padding:14px">Grabix %s</div>
<p><button onclick="document.getElementById('a').click()">Pay link</button><p><button id=sv>Save file</button><p><a id=a href="/pay/1?go=1" target=_blank>Open payment page</a><p><a href="http://localhost:8081/other">Other site</a>
<p><input type=file onchange="var r=new FileReader();r.onload=function(){document.getElementById('o').textContent='READ '+r.result.length};r.readAsText(this.files[0])"><p id=o>nothing</p><p style="position:fixed;bottom:0;left:0;right:0;margin:0;background:#14202b;color:#fff;padding:14px">BOTTOM BAR</p>
<script>fetch('/uid?u='+(window.GrabixApp?GrabixApp.deviceUid():'none'));window.open('/pay/1','_blank','noopener');
document.getElementById('sv').onclick=function(){var x=document.createElement('a');x.href=URL.createObjectURL(new Blob(['hello bills'],{type:'text/plain'}));x.download='bills test.txt';x.click()}</script>"""
class Phone:
    gone=False; cur=None; n=0; reports=[]; upd=[]; loads={}; pend={}; got={}; ends={}; sid=0
P=Phone
async def bank(r,w):
    head=(await r.readuntil(b"\r\n\r\n")).decode("latin-1"); SITE["hits"].append(("BANK "+head.split(" ")[1],False)); b=b"<h1>BANK PAGE</h1>"
    w.write(b"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: %d\r\nConnection: close\r\n\r\n"%len(b)+b); await w.drain(); w.close()
async def client(r,w):
    try:
        head=(await r.readuntil(b"\r\n\r\n")).decode("latin-1"); m,u=head.split(" ")[:2]
        cl=int((re.search(r"content-length: (\d+)",head,re.I) or [0,0])[1]); body=await r.readexactly(cl) if cl else b""
        if u.startswith("/agent/link"):
            if "tok1" not in head or P.gone: w.write(b"HTTP/1.1 401 x\r\nX-NodeMax-Link: 1\r\n\r\n"); w.close(); return
            w.write(b"HTTP/1.1 101 Switching\r\nX-NodeMax-Link: 1\r\n\r\n"); P.cur=(r,w); P.n+=1; me=P.cur
            try:
                while True:
                    ty,sid,ln=H.unpack(await r.readexactly(7)); b=await r.readexactly(ln)
                    if ty==2:
                        P.got.setdefault(sid,bytearray()).extend(b); w.write(H.pack(4,sid,4)+struct.pack(">I",ln))
                    elif ty==7:
                        f=P.pend.pop(sid,None)
                        if f and not f.done(): f.set_result(b[0])
                    elif ty==3:
                        e=P.ends.get(sid); e and e.set()
                    elif ty==6 and b'"upd"' in b: P.upd.append(json.loads(b)["upd"]); print("phone says:",P.upd[-1],flush=True)
                    elif ty==6:
                        P.reports.append(json.loads(b)); j=json.dumps({"managed":True,"notices":[],"commands":[],"wake":"auto","hb_secs":45,"carried_today":12345678,"ip":"203.0.113.7"}).encode(); w.write(H.pack(6,0,len(j))+j)
            finally:
                if P.cur is me: P.cur=None
            return
        if u.split("?")[0] in ("/","/pay/1") or u.startswith("/uid"):
            SITE["hits"].append((u,"GrabixApp" in head))
            if SITE["down"]: w.write(b"HTTP/1.1 502 Bad Gateway\r\nContent-Length: 3\r\nConnection: close\r\n\r\nbad"); await w.drain(); w.close(); return
            if u.startswith("/pay/1"): w.write(b"HTTP/1.1 302 Found\r\nLocation: http://localhost:8081/bank\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"); await w.drain(); w.close(); return
            b=(PAGE%SITE["v"]).encode(); w.write(f"HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nCache-Control: no-store\r\nContent-Security-Policy: default-src 'self'; script-src 'unsafe-inline'; connect-src 'self'\r\nContent-Length: {len(b)}\r\nConnection: close\r\n\r\n".encode()+b); await w.drain(); w.close(); return
        if u.startswith("/v"): P.loads[u]=P.loads.get(u,0)+1; b=open(u[1:].split("?")[0],"rb").read(); ct="application/octet-stream"
        else:
            ct="application/json"
            j={"/app/api/config":{"rate_paise":1500,"signup":True},"/app/api/join":{"token":"m"},"/app/api/me":{"name":"Test","phone":"9999999999","notices":[]},"/app/api/connect":{"panel":"","token":"tok1"}}.get(u.split("?")[0],{})
            if u.startswith("/app/api/version"): j=VER
            b=json.dumps(j).encode()
        w.write(f"HTTP/1.1 200 OK\r\nContent-Type: {ct}\r\nContent-Length: {len(b)}\r\nConnection: close\r\n\r\n".encode()+b); await w.drain()
    except Exception: pass
    w.close()
async def fetch(n=3000000,t=25):
    """download n bytes through the phone from this machine"""
    if not P.cur: return "no link"
    w=P.cur[1]; P.sid+=1; sid=P.sid; f=asyncio.get_running_loop().create_future(); P.pend[sid]=f; P.ends[sid]=asyncio.Event(); P.got[sid]=bytearray()
    d=struct.pack(">H",9000)+b"10.0.2.2"; t0=time.time(); w.write(H.pack(1,sid,len(d))+d)
    try:
        c=await asyncio.wait_for(f,t)
        if c: return f"open code {c}"
        q=str(n).encode()+b"\n"; w.write(H.pack(2,sid,len(q))+q)
        await asyncio.wait_for(P.ends[sid].wait(),t)
    except Exception as e: return "no answer "+repr(e)
    return "ok %.2fs"%(time.time()-t0) if bytes(P.got[sid])==(b"abcdefghij"*(n//10+1))[:n] else f"wrong data {len(P.got[sid])}"
async def target(r,w):
    n=int(await r.readline()); w.write((b"abcdefghij"*(n//10+1))[:n]); await w.drain(); w.close()
async def th(f,*a): return await asyncio.to_thread(f,*a)
def dump():
    s("uiautomator dump /sdcard/u.xml"); return s("cat /sdcard/u.xml")
def tap(*texts,tries=10):
    for _ in range(tries):
        x=dump()
        if "isn't responding" in x or "isn&apos;t responding" in x:  # the emulator's own launcher, not this app
            m=re.search(r'text="Close app"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)
            print("launcher popup closed"); m and s(f"input tap {(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}"); time.sleep(4); s(f"am start -n {APP}"); time.sleep(3); continue
        for tx in texts:
            m=re.search(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(tx),x,re.I)
            if m:
                a,b,c,d=map(int,m.groups()); s(f"input tap {(a+c)//2} {(b+d)//2}"); return tx
        time.sleep(1.5)
    print("not found",texts,re.findall(r'text="([^"]+)"',x)[:30],flush=True); return None
def shot(n):
    s(f"screencap -p /sdcard/{n}.png"); sh("pull",f"/sdcard/{n}.png",f"shots/{n}.png")
    subprocess.run(["convert",f"shots/{n}.png","-resize","400x","-quality","60",f"shots/{n}.jpg"])
    if not os.path.exists(f"shots/{n}.jpg"): return
    print("SHOT",n,base64.b64encode(open(f"shots/{n}.jpg","rb").read()).decode(),flush=True)
def recent(): return [l.strip() for l in s("dumpsys activity recents").splitlines() if re.search(r"\* Recent #\d+: .*nodemax",l)]
def field(i,v):
    x=dump(); m=list(re.finditer(r'class="android.widget.EditText"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x))
    a,b,c,d=map(int,m[i].groups()); s(f"input tap {(a+c)//2} {(b+d)//2}"); time.sleep(1); s(f"input text {v}"); time.sleep(.5)
async def until(f,t):
    e=time.time()+t
    while time.time()<e:
        if f(): return True
        await asyncio.sleep(.5)
    return False
PK="com.grabix.app"; APP=PK+"/com.nodemax.app.WebActivity"
def top(): return s("dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity|ResumedActivity'")
def has(t):
    for _ in range(5):          # the first look at a web page is often empty: Android builds its text only when asked
        if t in dump(): return True
        time.sleep(1.5)
    return False
async def main():
    os.makedirs("shots",exist_ok=True)
    await asyncio.start_server(client,"0.0.0.0",8080); await asyncio.start_server(target,"0.0.0.0",9000); await asyncio.start_server(bank,"0.0.0.0",8081)
    await th(sh,"root"); await asyncio.sleep(3); await th(sh,"wait-for-device"); await th(sh,"reverse","tcp:8081","tcp:8081")
    print(await th(sh,"install","-g","v1.apk")); await th(s,"svc power stayon true"); await asyncio.sleep(25)
    await th(s,f"am start -n {APP}"); await asyncio.sleep(8); await th(shot,"1-first")
    print("battery question:",await th(lambda:tap("Allow","ALLOW",tries=4))); await asyncio.sleep(3); await th(s,f"am start -n {APP}"); await asyncio.sleep(3)      # the emulator's own launcher may have hung
    ok("website shows",await th(has,"VERSION ONE")); await th(shot,"2-site")
    uid=next((u.split("u=")[1] for u,_ in SITE["hits"] if u.startswith("/uid")),""); ok("website gets the phone id",bool(re.fullmatch("[a-f0-9]{32}",uid)),uid)
    ok("website can see it is the app",any(a for _,a in SITE["hits"])); ok("nothing opens by itself",not any("BANK" in u for u,_ in SITE["hits"]))
    ok("node connects by itself",await until(lambda:P.cur,30)); await asyncio.sleep(3); ok("traffic goes through the phone",(r:=await fetch()).startswith("ok"),r)
    n=await th(s,"dumpsys notification --noredact"); ok("notice says the internet is shared","Sharing this phone" in n)
    # payment page
    await th(tap,"Open payment page"); await asyncio.sleep(5); ok("payment page opens in the app","PaymentActivity" in await th(top) and any("BANK /bank" in u for u,_ in SITE["hits"]),await th(top)); await th(shot,"3-pay")
    await th(tap,"Close"); await asyncio.sleep(2); ok("Close goes back to Grabix","WebActivity" in await th(top) and await th(has,"VERSION ONE"))
    await th(tap,"Other site"); await asyncio.sleep(4); ok("other sites never replace Grabix","PaymentActivity" in await th(top)); await th(s,"input keyevent 4"); await asyncio.sleep(2); ok("Back returns to Grabix",await th(has,"VERSION ONE"))
    # files
    await th(tap,"Save file"); await asyncio.sleep(4); f=await th(s,"cat '/sdcard/Download/bills test.txt'"); ok("file saved in Downloads","hello bills" in f,f[:60])
    x=await th(dump); m=re.search(r'text="(?:Choose File|CHOOSE FILE)[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)
    if m: a,b,c,d=map(int,m.groups()); await th(s,f"input tap {(a+c)//2} {(b+d)//2}"); await asyncio.sleep(4)
    ok("file picker opens",bool(m) and "documentsui" in await th(top),await th(top)); await th(shot,"4-picker"); await th(s,"input keyevent 4"); await asyncio.sleep(2)
    if "WebActivity" not in await th(top): await th(s,"input keyevent 4"); await asyncio.sleep(2)
    # the website changes: no new APK
    SITE["v"]="VERSION TWO"; await th(s,f"am force-stop {PK}"); await asyncio.sleep(1); await th(s,f"am start -n {APP}"); await asyncio.sleep(7); ok("website change shows without a new APK",await th(has,"VERSION TWO"))
    SITE["down"]=True; await th(s,f"am force-stop {PK}"); await asyncio.sleep(1); await th(s,f"am start -n {APP}"); await asyncio.sleep(7); ok("server away: message and not a broken page",await th(has,"Try again")); await th(shot,"5-offline")
    SITE["down"]=False; await asyncio.sleep(9); x=await th(dump); ok("opens by itself when the server is back","VERSION TWO" in x and "Try again" not in x)
    # off switch
    # the notice stays cleared: a keep-alive nudge to the running node must not post it again, nor crash
    await th(s,"input keyevent 3"); await asyncio.sleep(2)           # go to the home screen (app in background)
    before=(await th(s,'dumpsys notification --noredact')).count("Sharing this phone")
    await th(s,"cmd jobscheduler run -f com.grabix.app 78"); await asyncio.sleep(2)     # fires KeepAlive.Job -> nudge
    await th(s,f"am broadcast -n {PK}/com.nodemax.app.KeepAlive$Alarm"); await asyncio.sleep(3)
    ok("node stays up after a background nudge",P.cur is not None)
    after=(await th(s,'dumpsys notification --noredact')).count("Sharing this phone")
    ok("the nudge does not add another notice",after<=max(before,1),f"{before}->{after}")
    cr2=await th(s,"logcat -d -b crash"); ok("no crash on the nudge","com.grabix" not in cr2 and "com.nodemax" not in cr2,cr2[-800:])
    await th(s,f"am start -n {APP}"); await asyncio.sleep(5)
    ok("node back after restart of the app",await until(lambda:P.cur,40)); await th(s,"cmd statusbar expand-notifications"); await asyncio.sleep(3); await th(shot,"6-notice")
    await th(lambda:tap("Sharing this phone's internet with NodeMax","Sharing this phone&apos;s internet with NodeMax",tries=5)); await asyncio.sleep(4); print("after notice tap:",await th(top)); await th(shot,"7-status")
    await th(tap,"Disconnect"); ok("Disconnect works",await until(lambda:P.cur is None,12)); await th(s,"input keyevent 4"); await asyncio.sleep(1); await th(s,f"am force-stop {PK}"); await th(s,f"am start -n {APP}"); await asyncio.sleep(12); ok("stays off after Disconnect",P.cur is None)
    cr=await th(s,"logcat -d -b crash"); ok("no crash","com.grabix" not in cr and "com.nodemax" not in cr,cr[:1500])
    print("RESULT",("FAILED "+str(FAILS)) if FAILS else "ALL PASSED",flush=True); os._exit(1 if FAILS else 0)
asyncio.run(asyncio.wait_for(main(),1500))
