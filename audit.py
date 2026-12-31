"""PR 19. Run on a clean disposable Android TV emulator only."""
import os, re, statistics, subprocess, time, xml.etree.ElementTree as ET
from pathlib import Path
from zipfile import ZipFile

pkg = 'app.secondmoon.tv'
component = pkg + '/.MainActivity'
def run(*args, check=True):
    return subprocess.run(args, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=60, check=check).stdout.strip()
def adb(*args, **kw):
    return run('adb', *args, **kw)
def shell(*args, **kw):
    return adb('shell', *args, **kw)
def status(label):
    focus = next((line for line in shell('dumpsys','window','windows').splitlines() if 'mCurrentFocus=' in line), '')
    if not focus:
        focus = next((line for line in shell('dumpsys','window').splitlines() if 'mCurrentFocus=' in line), '')
    print(label,focus.strip())
    assert pkg in focus and 'MainActivity' in focus, focus
def key(*keys):
    shell('input','keyevent',*keys)
def tree(label):
    shell('uiautomator','dump','/data/local/tmp/audit.xml')
    data = shell('cat','/data/local/tmp/audit.xml')
    Path(label+'.xml').write_text(data)
    focus = [(v.get('content-desc'),v.get('text')) for v in ET.fromstring(data).iter('node') if v.get('focused')=='true']
    print(label, 'focus',focus)
    return data
def mem(label):
    data = shell('dumpsys','meminfo',pkg)
    Path(label+'.mem').write_text(data)
    print(label,' '.join(' '.join(t.strip().split()) for t in data.splitlines() if any(k in t for k in ['TOTAL PSS:', 'Views:', 'Activities:', 'Native Heap:', 'Java Heap:'])))
def reset():
    shell('dumpsys','gfxinfo',pkg,'reset')
def frames(label):
    data = shell('dumpsys','gfxinfo',pkg,'framestats')
    Path(label+'.gfx').write_text(data)
    print(label,' '.join(t.strip() for t in data.splitlines() if any(k in t for k in ['Total frames rendered:', 'Janky frames:', '50th percentile:', '90th percentile:', '95th percentile:', '99th percentile:'])))
def start():
    return shell('am','start','-W','-n',component)
def fixtures():
    sdk = Path(os.environ['ANDROID_HOME'])
    tools = sdk/'build-tools/36.0.0'
    key = Path('.build/dev-key').absolute()
    aliases = ''.join(f'<activity-alias android:name=".App{i:02}" android:targetActivity="android.app.Activity" android:label="000 Test {i:02}" android:exported="true"><intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LEANBACK_LAUNCHER"/></intent-filter></activity-alias>' for i in range(48))
    Path('AndroidManifest.xml').write_text(f'<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.secondmoon.audit"><uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36"/><application android:hasCode="false"><activity android:name="android.app.Activity" android:exported="false"/>{aliases}</application></manifest>')
    run(tools/'aapt2','link','-I',sdk/'platforms/android-36/android.jar','--manifest','AndroidManifest.xml','-o','fixtures.apk')
    run(tools/'apksigner','sign','--ks',key/'secondmoon.p12','--ks-pass','file:'+str(key/'password'),'fixtures.apk')
    print(adb('install','fixtures.apk'))
def measure(variant, epoch):
    tag = str(epoch)+'-'+variant
    print(tag,adb('install',variant+'.apk'))
    print(shell('pm','clear',pkg))
    print(tag,'warmup',start())
    time.sleep(5.5)
    if variant == 'pr':
        if 'Welcome to Second Moon' in tree(tag+'-welcome'):
            key('BACK')
            time.sleep(.6)
    status(tag)
    for i in range(3):
        shell('am','force-stop',pkg)
        time.sleep(1)
        out = start()
        print(tag,'cold',i,' '.join(out.splitlines()))
        time.sleep(5.5)
        status(tag)
        mem(tag+"-cold"+str(i))
    data = tree(tag+'-dock')
    if '000 Test 00' not in data:
        print('WARNING missing fixture')
    mem(tag+'-dock')
    reset()
    time.sleep(5)
    frames(tag+'-active')
    reset()
    # Six rapid sweeps between first and fifth favorite, same keys in both versions.
    t = time.monotonic()
    shell('for i in 1 2 3 4 5 6; do input keyevent 22 22 22 22; sleep 0.25; input keyevent 21 21 21 21; sleep 0.25; done')
    time.sleep(.45)
    print(tag,'sweep elapsed',round(time.monotonic()-t,3))
    frames(tag+'-sweep')
    tree(tag+'-after-sweep')
    key('21','23')
    time.sleep(.8)
    data = tree(tag+'-grid')
    print(tag,'fixture count in UI',len(set(re.findall(r'000 Test [0-9]+', data))))
    mem(tag+'-grid')
    reset()
    time.sleep(5)
    frames(tag+'-still-grid')
    key('BACK')
    time.sleep(.6)
    reset()
    shell('for i in 1 2 3 4 5 6; do input keyevent 23; sleep 0.5; input keyevent 4; sleep 0.5; done')
    time.sleep(.5)
    frames(tag+'-toggle')
    mem(tag+'-post')
    time.sleep(8)
    status(tag+'-settled')
    tree(tag+'-return')
    mem(tag+'-settled')
    key('HOME')
    time.sleep(1)
    reset()
    time.sleep(5)
    frames(tag+'-background')
    # Repeat rapid D-pad input without motion to separate UI activity from wind.
    shell('settings','put','global','animator_duration_scale','0')
    try:
        start()
        time.sleep(2)
        status(tag+'-reopen')
        reset()
        time.sleep(5)
        frames(tag+'-static')
        reset()
        shell('for i in 1 2 3 4 5 6; do input keyevent 22 22 22 22; sleep 0.25; input keyevent 21 21 21 21; sleep 0.25; done')
        time.sleep(.45)
        frames(tag+'-no-animation-sweep')
    finally:
        shell('settings','put','global','animator_duration_scale','1')
    shell('am','force-stop',pkg)
    print(tag,adb('uninstall',pkg))
assert adb('get-serialno').startswith('emulator-')
assert 'package:'+pkg not in shell('pm','list','packages')
print(shell('wm','size'), shell('wm','density'),shell('getprop','ro.build.version.sdk'), shell('head','-1','/proc/meminfo'))
for v in ['base','pr']:
    path = Path(v+'.apk')
    with ZipFile(path) as a:
        print(v,'apk bytes',path.stat().st_size,'dex',sum(z.file_size for z in a.infolist() if z.filename.endswith('.dex')),'resources',a.getinfo('resources.arsc').file_size)
fixtures()
for i, v in enumerate(['base','pr','pr','base']):
    measure(v,i)
print('Crashes',adb('logcat','-b','crash','-d')[-1500:])
