import re,subprocess,sys,time,json
import xml.etree.ElementTree as ET
OUT,ID=sys.argv[1:3]; PKG='com.mohammed.shorts'; D='/data/data/'+PKG; n=0
def adb(*a): return subprocess.run(['adb',*a],capture_output=True).stdout
def sh(c): return adb('shell',c).decode(errors='replace')
def shot(name):
    global n; n+=1; time.sleep(1)
    open(f'{OUT}/{n:02d}-{name}.png','wb').write(adb('exec-out','screencap','-p')); print('shot',name,flush=True)
def nodes():
    for _ in range(4):
        sh('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml')
        try: root=ET.fromstring(adb('exec-out','cat','/sdcard/ui.xml')); break
        except ET.ParseError: time.sleep(1)
    else: return []
    o=[]
    for x in root.iter('node'):
        b=list(map(int,re.findall(r'-?\d+',x.get('bounds',''))))
        if len(b)==4: o.append((x.get('text') or x.get('content-desc') or '',b))
    return o
def tap(t,exact=True,low=False,last=False):
    t=t
    for _ in range(8):
        f=[b for s,b in nodes() if (s==t if exact else t in s) and b[3]>b[1] and (not low or b[1]>2000)]
        if f:
            b=f[-1 if last else 0]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return True
        time.sleep(1)
    print('NOT FOUND',t,flush=True); return False
def top():
    for _ in range(4): sh('input swipe 540 1600 540 2000 200')
    time.sleep(1)
def up(): sh('input swipe 540 1950 540 1500 400'); time.sleep(1)
def tool(t): tap(t,low=True)
def launch():
    sh(f'am start -a android.intent.action.VIEW -d content://media/external/video/media/{ID} -t video/mp4 -n {PKG}/.EditorActivity'); time.sleep(9)
launch(); shot('editor'); tool('الصوت'); tap('1.5×'); time.sleep(2); sh('input keyevent KEYCODE_HOME'); time.sleep(3); sh(f'am force-stop {PKG}')

own=sh(f'stat -c %u {D}').strip()
BASE=sh(f'cat {D}/shared_prefs/style.xml')
C=[(200,1800,"And so my fellow",[200,600,960,1280]),(3380,4530,"ask not",[3380,3920]),(5220,6700,"what your country can",[5220,5620,5980,6380]),(12100,13270,"أريد كوب ماء",[12100,12500,12900])]
CAP=[dict(id='c',type=4,y=.71,scale=.062,stroke=.12,boxWidth=.8,source=f'content://media/external/video/media/{ID}',cues=[dict(s=a,e=b,t=t,w=w) for a,b,t,w in C])]
def export(tag,speed,music,caps):
    sh(f'am force-stop {PKG}'); sh(f'mkdir -p {D}/files/music'); adb('push','/tmp/m1',f'{D}/files/music/m1')
    x=re.sub(r'<string name="music(Name)?">[^<]*</string>|<string name="music(Name)?" */>|<float name="speed"[^>]*>','',BASE)
    x=x.replace('</map>',f'<float name="speed" value="{speed}" />'+(f'<string name="music">/data/user/0/{PKG}/files/music/m1</string><string name="musicName">test</string>' if music else '')+'</map>')
    open('/tmp/style.xml','w').write(x); adb('push','/tmp/style.xml',f'{D}/shared_prefs/style.xml')
    json.dump(CAP if caps else [],open('/tmp/layers.json','w'),ensure_ascii=False); adb('push','/tmp/layers.json',f'{D}/files/layers.json')
    sh(f'chown -R {own}:{own} {D}/files {D}/shared_prefs; chmod 660 {D}/shared_prefs/*; restorecon -R {D}')
    n0=len(sh('ls /sdcard/Movies/ShortsMaker').split()); e0=sh(f'cat {D}/files/errors.log').count('Export clip')
    launch(); tap('تصدير'); tap('720p'); tap('صدّر الحين'); t0=time.time(); end='?'
    while time.time()-t0<150:
        time.sleep(3)
        if sh(f'cat {D}/files/errors.log').count('Export clip')>e0: end='FAIL'; break
        if len(sh('ls /sdcard/Movies/ShortsMaker').split())>n0 and 'pending' not in sh('ls -a /sdcard/Movies/ShortsMaker'): end='ok'; break
    print('RESULT',tag,round(time.time()-t0),end,flush=True)
for k in range(5):
    export(f'speedcaps{k}',1.5,False,True); export(f'speed{k}',1.5,False,False); export(f'caps{k}',1.0,False,True)
for f in sh('ls /data/anr').split(): open(f'{OUT}/{f}.trace','wb').write(adb('exec-out','cat',f'/data/anr/{f}'))
