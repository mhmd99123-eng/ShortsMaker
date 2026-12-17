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
launch(); shot('editor')
tool('الكلام'); shot('speech-start'); up(); shot('speech-start2')
tap('تلقائي'); tap('واكتب الكلام',exact=False); time.sleep(4); shot('speech-download')
t0=time.time()
while time.time()-t0<700:
    s=sh(f'ls {D}/files'); 
    if 'cues-' in s: break
    time.sleep(6)
print('speech took',time.time()-t0,flush=True); shot('speech-done')
print(sh(f'cat {D}/files/cues-*'),flush=True)
up(); up(); shot('speech-lines')
top(); tap('الشكل والخط'); shot('caption-style')
tool('الشكل'); shot('look'); tap('إظهار'); shot('safezone')
tap('+ احفظ الشكل الحالي'); shot('template-dialog'); tap('حفظ'); time.sleep(1); shot('template-saved')
tool('الاسم'); shot('name'); tap('احذف الاسم'); shot('name-removed')
tool('إضافة'); tap('ملصق'); tap('🔥'); time.sleep(1); shot('sticker')
for _ in range(7): up()
shot('timing'); 
tool('الصوت'); shot('sound'); tap('1.5×'); shot('speed')
time.sleep(2); sh('input keyevent KEYCODE_HOME'); time.sleep(3); sh(f'am force-stop {PKG}')
# music + a timed sticker, as if chosen in the app
own=sh(f'stat -c %u {D}').strip()
sh(f'mkdir -p {D}/files/music'); adb('push','/tmp/m1',f'{D}/files/music/m1')
x=sh(f'cat {D}/shared_prefs/style.xml'); print(x,flush=True)
x=re.sub(r'<string name="music(Name)?">[^<]*</string>|<string name="music(Name)?" */>','',x).replace('</map>',f'<string name="music">{D}/files/music/m1</string><string name="musicName">test</string></map>')
open('/tmp/style.xml','w').write(x); adb('push','/tmp/style.xml',f'{D}/shared_prefs/style.xml')
L=json.loads(sh(f'cat {D}/files/layers.json'))
for l in L:
    if l['type']==0: l['from']=3000; l['to']=6000; l['y']=.3
json.dump(L,open('/tmp/layers.json','w'),ensure_ascii=False); adb('push','/tmp/layers.json',f'{D}/files/layers.json')
sh(f'chown -R {own}:{own} {D}/files {D}/shared_prefs; chmod 660 {D}/shared_prefs/*; restorecon -R {D}')
launch(); tool('الصوت'); shot('music')
tap('شغّل',exact=False); sh('input tap 540 700'); time.sleep(4); shot('playing'); sh('input tap 540 700'); time.sleep(1)
tap('تصدير'); shot('export-sheet'); tap('720p'); tap('صدّر الحين'); t0=time.time()
while time.time()-t0<420:
    if '_short' in sh('ls /sdcard/Movies/ShortsMaker') and any(s=='تم' for s,_ in nodes()): break
    if not sh(f'pidof {PKG}').strip(): print('APP DIED',flush=True); break
    if any('تعذّر' in s for s,_ in nodes()): break
    time.sleep(5)
shot('exported'); print('export took',time.time()-t0)
