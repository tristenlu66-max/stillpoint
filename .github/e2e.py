import subprocess, time, re
def adb(*a): return subprocess.run(['adb','shell',*a],capture_output=True,text=True).stdout
def dump():
    adb('uiautomator','dump','/sdcard/u.xml'); return adb('cat','/sdcard/u.xml')
def tap(text,last=False):
    for _ in range(8):
        m=re.findall(r'<node[^>]*text="[^"]*'+re.escape(text)+r'[^"]*"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',dump())
        if m: a,b,c,d=map(int,m[-1 if last else 0]); adb('input','tap',str((a+c)//2),str((b+d)//2)); time.sleep(1.5); return
        time.sleep(1)
    print('NOT FOUND',text); raise SystemExit(1)
def say(*a): print('STEP',round(time.time()),*a,flush=True)
def use(pkg,secs): say('use',pkg,secs); adb('monkey','-p',pkg,'-c','android.intent.category.LAUNCHER','1'); time.sleep(secs)
def job(): say('job'); adb('cmd','jobscheduler','run','-f','dev.tristen.tunnel','77'); time.sleep(4)
S,C='com.android.settings','com.google.android.deskclock'
adb('appops','set','dev.tristen.tunnel','GET_USAGE_STATS','allow')
adb('pm','grant','dev.tristen.tunnel','android.permission.POST_NOTIFICATIONS')
use('dev.tristen.tunnel',4); tap('使用时长'); tap('配对码'); adb('input','text','TEST'); adb('input','keyevent','111'); time.sleep(1); tap('配对',True); time.sleep(5)
use(C,15); say('floating window over clock'); adb('am','start','--windowingMode','5','-n',S+'/.Settings'); time.sleep(12)
say('close floating'); adb('am','force-stop',S); time.sleep(20)
job(); say('stay in clock across the send'); time.sleep(15)
say('screen blink'); adb('input','keyevent','223'); time.sleep(6); adb('input','keyevent','224'); adb('wm','dismiss-keyguard'); time.sleep(12)
say('home'); adb('input','keyevent','3'); time.sleep(8); job()
print(open('mock.log').read())
d=adb('dumpsys','usagestats')
print('\n'.join('EV '+l.strip() for l in d.splitlines() if re.search(r'type=(ACTIVITY|SCREEN|KEYGUARD)',l) and re.search('deskclock|settings|SCREEN|KEYGUARD|launcher',l))[-9000:])
