"""Run from source root after build_local.py. Use a test device with the matching APK installed."""
import os, subprocess, tempfile, pathlib, sys
from pathlib import Path
root=Path(__file__).resolve().parents[2]
os.chdir(root)
sdk=Path(os.environ['ANDROID_HOME'])
plat=sdk/'platforms/android-34/android.jar'
d8=sdk/'build-tools/34.0.0/lib/d8.jar'
package='dev.campuspocket.app.practice.local.r504'
def run(*args):
    subprocess.run([str(v) for v in args],check=True)
with tempfile.TemporaryDirectory() as tmp:
    classes=Path(tmp)/'compiled'
    target=Path(tmp)/'device-check.jar'
    run('javac','--release','8','-encoding','UTF-8','-proc:none','-classpath',plat,
        '-sourcepath','source/app/src/main/java','-d',classes,'lab/android/Step2DeviceCheck.java')
    run('java','-cp',d8,'com.android.tools.r8.D8','--min-api','26','--lib',plat,'--output',target,
        classes/'dev/campuspocket/app/Step2DeviceCheck.class')
    if '--compile-only' in sys.argv:
        import shutil
        shutil.copyfile(target,'build/device-check.jar')
        sys.exit()
    apk=subprocess.check_output(['adb','shell','pm','path',package],text=True).strip().splitlines()[0].split(':',1)[1]
    remote='/data/local/tmp/step2-check-'+os.urandom(6).hex()+'.jar'
    run('adb','push',target,remote)
    try:
        run('adb','shell','chmod','444',remote)
        run('adb','shell','CLASSPATH='+apk+':'+remote,'app_process','/system/bin','dev.campuspocket.app.Step2DeviceCheck')
    finally:
        run('adb','shell','rm','-f',remote)
