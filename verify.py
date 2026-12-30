"""离线回归。只用 JDK 和 Python，不访问手机、账号或模型。"""
from pathlib import Path
from tempfile import TemporaryDirectory
import os, subprocess, sys
os.chdir(Path(__file__).resolve().parent)
app = Path('source/app/src/main/java/dev/campuspocket/app')
checks = Path('source/checks')
package = 'dev.campuspocket.app.'
common = 'TrainingPage TrainingSafety TrainingStallGuard TrainingWave TrainingRestartPolicy Step2OpenGate Step2RetryGuard TrainingScore TrainingMarkers TrainingVisualControls PageModel CoursePage ReadAloudPage SpeakingCards USpeakingReadout USpeakingEngine'.split()
extra = [p.stem for p in app.glob('Step2*.java') if p.stem not in common]
def run(*cmd):
    subprocess.run(list(map(str,cmd)),check=True)
def suite(name, files, tests):
    if len(sys.argv)>1 and name not in sys.argv[1:]: return
    print('== '+name+' ==',flush=True)
    with TemporaryDirectory(prefix='campus-') as tmp:
        run('javac','-J-Duser.language=en','-encoding','UTF-8','--release','17','-proc:none','-d',tmp,*files)
        for t in tests:
            run('java','-Dfile.encoding=UTF-8','-Dstdout.encoding=UTF-8','-Dstderr.encoding=UTF-8','-Djava.io.tmpdir='+tmp,'-cp',tmp,package+t)
def prod(units):
    return [app/(s+'.java') for s in units]
names=[f for f in sorted(checks.glob('*Check.java')) if 'Photo' not in f.name]
suite('core',prod(common+extra+['USpeakingFollowPage'])+names,[f.stem for f in names])
lab=Path('lab/flow/src')
suite('flow',prod(common+extra+'USpeakingTraining TrainingHold DialogueProgress ChatRecordingGate'.split())+sorted(lab.rglob('*.java')),[f.stem for f in sorted(lab.rglob('*Check.java'))])
suite('audio',prod(['TrainingAudio','TrainingWave'])+sorted(Path('lab/audio').rglob('*.java')),['NaturalPlaybackRegression'])
# 听力检查各自在临时目录中编译，避免污染工作区。
import sys, subprocess
for check in ('mic','q4','transitions','listening','wav','offline','guard','journal'):
    subprocess.run([sys.executable,'-X','utf8',f'verify_{check}.py'],check=True)
print('PASS',flush=True)