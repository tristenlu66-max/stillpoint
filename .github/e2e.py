import subprocess, time, re, os
os.makedirs('shots', exist_ok=True)
def adb(*a): return subprocess.run(['adb','shell',*a],capture_output=True,text=True).stdout
n=0
def shot(name):
    global n; n+=1
    open(f'shots/{n:02d}-{name}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout)
def dump():
    adb('uiautomator','dump','/sdcard/u.xml'); return adb('cat','/sdcard/u.xml')
def find(text):
    for _ in range(8):
        x=dump()
        m=re.search(r'<node[^>]*text="[^"]*'+re.escape(text)+r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x)
        if m: a,b,c,d=map(int,m.groups()); return (a+c)//2,(b+d)//2
        time.sleep(1)
    print('NOT FOUND',text); print(re.findall(r'text="([^"]+)"',x)); shot('missing'); logs(); raise SystemExit(1)
def logs():
    print(open('mock.log').read())
    print(subprocess.run('adb logcat -d | grep -A20 "FATAL EXCEPTION" | tail -40',shell=True,capture_output=True,text=True).stdout)
def tap(text):
    x,y=find(text); adb('input','tap',str(x),str(y)); time.sleep(1.5)
def use(pkg,secs):
    print('USE',time.time(),pkg,secs,flush=True); adb('monkey','-p',pkg,'-c','android.intent.category.LAUNCHER','1'); time.sleep(secs)
def ours(): use('dev.tristen.tunnel',4)
def pairbtn():
    m=re.findall(r'text="配对"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',dump()); a,b,c,d=map(int,m[-1])
    adb('input','tap',str((a+c)//2),str((b+d)//2)); time.sleep(6)
adb('appops','set','dev.tristen.tunnel','GET_USAGE_STATS','allow')
adb('pm','grant','dev.tristen.tunnel','android.permission.POST_NOTIFICATIONS')
ours(); shot('home'); tap('使用时长')
use('com.android.settings',20); use('com.google.android.deskclock',15)
adb('input','keyevent','223'); time.sleep(8); adb('input','keyevent','224'); adb('wm','dismiss-keyguard'); time.sleep(3)
use('com.android.settings',12); ours()
tap('配对码'); adb('input','text','WRONG'); adb('input','keyevent','111'); time.sleep(1); pairbtn(); shot('wrong-code')
tap('WRONG'); adb('input','keyevent','123')
for _ in range(5): adb('input','keyevent','67')
adb('input','text','TEST-CODE'); adb('input','keyevent','111'); time.sleep(1); shot('pairing'); pairbtn(); shot('paired')
tap('搜索应用'); adb('input','text','clock'); time.sleep(1); adb('input','keyevent','111'); time.sleep(1)
x,y=find('Clock'); w=int(re.search(r'(\d+)x',adb('wm','size')).group(1)); adb('input','tap',str(w-110),str(y)); time.sleep(1); shot('clock-hidden')
print('HIDDEN from',time.time())
use('com.google.android.deskclock',20); use('com.android.settings',10)
print(adb('cmd','jobscheduler','run','-f','dev.tristen.tunnel','77')); time.sleep(8)
ours(); shot('after-job'); adb('input','keyevent','4'); time.sleep(1); shot('home-paired')
logs()

import base64,glob
for f in sorted(glob.glob('shots/*.png')):
    j=f[:-3]+'jpg'; subprocess.run(['convert',f,'-resize','40%','-quality','70',j],check=True)
    b=base64.b64encode(open(j,'rb').read()).decode()
    for i in range(0,len(b),4000): print('IMG',os.path.basename(j),b[i:i+4000])
