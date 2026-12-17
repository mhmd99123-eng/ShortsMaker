import re,subprocess,sys,time,json
from xml.sax.saxutils import escape
import xml.etree.ElementTree as ET
OUT,ID=sys.argv[1:3]; PKG='com.mohammed.shorts'; D='/data/data/'+PKG; n=0; U=f'content://media/external/video/media/{ID}'
def adb(*a): return subprocess.run(['adb',*a],capture_output=True).stdout
def sh(c): return adb('shell',c).decode(errors='replace')
def shot(name):
    global n; n+=1; time.sleep(1.2)
    open(f'{OUT}/{n:02d}-{name}.png','wb').write(adb('exec-out','screencap','-p')); print('shot',name,'ALIVE' if sh(f'pidof {PKG}').strip() else 'DEAD',flush=True)
def nodes():
    for _ in range(4):
        sh('rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml')
        try: root=ET.fromstring(adb('exec-out','cat','/sdcard/ui.xml')); break
        except ET.ParseError: time.sleep(1)
    else: return []
    o=[]
    for x in root.iter('node'):
        b=list(map(int,re.findall(r'-?[0-9]+',x.get('bounds',''))))
        if len(b)==4: o.append((x.get('text') or x.get('content-desc') or '',b))
    return o
def tap(t,exact=True,low=False,last=False):
    for _ in range(6):
        f=[b for s,b in nodes() if (s==t if exact else t in s) and b[3]>b[1] and (not low or b[1]>2000)]
        if f:
            b=f[-1 if last else 0]; sh(f'input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}'); time.sleep(1.5); return True
        time.sleep(1)
    print('NOT FOUND',t,flush=True); return False
def up(k=1):
    for _ in range(k): sh('input swipe 540 1950 540 1500 400'); time.sleep(.8)
def tool(t): tap(t,exact=False,low=True)
def launch(): sh(f'am start -a android.intent.action.VIEW -d {U} -t video/mp4 -n {PKG}/.EditorActivity'); time.sleep(10)
def drafts():
    x=sh(f'cat {D}/shared_prefs/drafts.xml'); r=ET.fromstring(x); return json.loads(r.find('string').text)['clips']
print(sh(f'dumpsys package {PKG} | grep versionName'))
launch(); shot('old-version'); sh(f'am force-stop {PKG}')
w=lambda *a:[list(x) for x in a]
words=[[200,1800,"And so my fellow",w((200,560,0,3),(600,920,4,6),(960,1240,7,9),(1280,1560,10,16))],[3380,4530,"ask not",w((3380,3740,0,3),(3920,4280,4,7))]]
base=dict(blur=.55,dim=.28,saturation=1.15,zoom=1,offsetY=0,offsetX=0,radius=0,shadow=.55,bgMode=0,bgColor=-15724520,markOn=True,markText='Mohammed',markSize=.042,markX=.2,markY=.075,markOpacity=.9)
a=dict(base,crt=True,crtCurve=.5,crtLines=.35,captions=dict(font='sys:sans-serif-black',size=.067,cues=words),layers=[dict(id='t1',type=0,text='عنوان قديم',x=.5,y=.2,scale=.07,stroke=.08)])
b=dict(base,zoom=1.2,crt=False,crtCurve=.5,crtLines=.35,captions=dict(font='sys:sans-serif-black',size=.067,cues=[]),layers=[])
dur=int(re.search('duration=([0-9]+)',sh(f'content query --uri {U} --projection duration')).group(1)); print('duration',dur)
js=json.dumps(dict(duration=dur,clips=[dict(id='A',originalStart=0,originalEnd=6000,start=0,end=6000,score=-1,style=a),dict(id='B',originalStart=5000,originalEnd=11000,start=5000,end=11000,score=-1,style=b)]),ensure_ascii=False)
open('/tmp/drafts.xml','w').write('<?xml version="1.0" encoding="utf-8" standalone="yes" ?>\n<map><string name="'+U+'">'+escape(js,{'"':'&quot;'})+'</string></map>')
own=sh(f'stat -c %u {D}').strip(); adb('push','/tmp/drafts.xml',f'{D}/shared_prefs/drafts.xml')
sh(f'chown {own}:{own} {D}/shared_prefs/*; chmod 660 {D}/shared_prefs/*; restorecon -R {D}')
launch(); shot('old-with-clips'); sh(f'am force-stop {PKG}')
r=subprocess.run(['adb','install','-r','app/build/outputs/apk/release/app-release.apk'],capture_output=True,text=True); print('UPDATE',r.stdout.strip(),r.stderr.strip()[-200:],flush=True)
print(sh(f'dumpsys package {PKG} | grep versionName'))
launch(); shot('new-same-clips')
print('AFTER',[(c['id'],c['start'],c['end'],c['style'].get('crt'),[(l['type'],len(l.get('cues',[]))) for l in c['style']['layers']]) for c in drafts()],flush=True)
sh('input tap 540 600'); time.sleep(1); shot('playing'); sh('input tap 540 600'); time.sleep(1)
tool('الكلام'); shot('speech'); tap('And so my fellow'); shot('edit-cue'); tap('إلغاء')
tool('الشكل'); shot('look'); up(1); shot('crt'); tool('الصوت'); tap('1.5×'); shot('speed')
tap('تراجع'); shot('undo'); tap('إعادة'); shot('redo')
tool('المقاطع'); shot('clips'); tap('عدّل',last=True); shot('second-clip')
tool('الكلام'); up(3); shot('speech-models'); tap('مدمج · بدون إنترنت'); up(3); tap('إنجليزي'); up(3); shot('before-speech'); tap('اكتب الكلام'); t0=time.time()
while time.time()-t0<240:
    time.sleep(4)
    c=[c for c in drafts() if c['id']=='B']
    if c and any(l.get('cues') for l in c[0]['style']['layers']): break
print('SPEECH',round(time.time()-t0),[[q['t'] for q in l['cues']] for l in c[0]['style']['layers'] if l.get('cues')],flush=True); shot('speech-done')
print('DRAFTS',[(c['id'],c['style'].get('speed'),len(c['style']['layers'])) for c in drafts()],flush=True)
def files(): return [x for x in sh('ls /sdcard/Movies/ShortsMaker').split() if x.endswith('.mp4')]
def export(q,btn,count,limit):
    k=len(files()); tap('تصدير'); tap(q); shot('sheet-'+q); tap(btn,exact=False); t0=time.time(); end='?'
    while time.time()-t0<limit:
        time.sleep(4)
        if len(files())>=k+count: end='ok'; time.sleep(5); break
        if not sh(f'pidof {PKG}').strip(): end='DIED'; break
        if count==1 and sh(f'cat {D}/files/errors.log').count('Encoding failed')>0: end='FAILED'; break
    print('EXPORT',q,round(time.time()-t0),end,flush=True); shot('after-'+q); tap('تم'); time.sleep(1)
export('720p','صدّر الكل',2,300)
shot('back'); export('4K','صدّر الحالي',1,300)
sh('input keyevent KEYCODE_HOME'); time.sleep(2); sh(f'am force-stop {PKG}'); sh(f'am start -n {PKG}/.MainActivity'); time.sleep(5); shot('home')
launch(); shot('reopened')
