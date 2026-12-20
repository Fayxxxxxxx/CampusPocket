from pathlib import Path
import subprocess,tempfile,wave,re
j=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
s=(j/'PlaybackCapture.java').read_text('utf8')
a=s.index('    static int sampleRate')
b=s.index('    static volatile boolean running;')
c=s.index('    private static void header')
d=s.index('\n    }',c)+6
code='''import java.io.*;
class LongAudio {
'''+s[a:b]+s[c:d]+'''
public static void main(String[] args) throws Exception {
 for(boolean longAudio : new boolean[]{true,false}){
  int rate=sampleRate(longAudio);
  for(int sec:new int[]{maxSeconds(true,longAudio),longAudio?300:8}){
   try(RandomAccessFile f=new RandomAccessFile(sec+".wav","rw")){
    int bytes=sec*rate*2;
    header(f,bytes,rate);
    f.setLength(bytes+44);
   }
  }
 }
}
}'''
with tempfile.TemporaryDirectory() as tmp:
 t=Path(tmp)
 (t/'LongAudio.java').write_text(code,'utf8')
 subprocess.run(['javac','-encoding','utf8','LongAudio.java'],cwd=t,check=True)
 subprocess.run(['java','LongAudio'],cwd=t,check=True)
 for n in (8,245,300,600):
  f=t/f'{n}.wav'
  assert f.stat().st_size<24*1024**2
  with wave.open(str(f),'rb') as x:
   assert x.getframerate()==(16000 if n>=300 else 44100)
   assert x.getnframes()==n*x.getframerate() and x.getnchannels()==1 and x.getsampwidth()==2
   x.setpos(x.getnframes()-1)
   assert len(x.readframes(1))==2
   print('PASS WAV',n,x.getframerate(),f.stat().st_size)
