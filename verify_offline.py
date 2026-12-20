from pathlib import Path
from tempfile import TemporaryDirectory
import subprocess
root=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
store=(root/'Store.java').read_text('utf8')
asr=(root/'OfflineEnglish.java').read_text('utf8')
def cut(s,begin,end):
    a=s.index(begin)
    return s[a:s.index(end,a)]
program='''public class OfflineCheck {
    static final int RATE=16000;
'''+cut(store,'    static final class Config','    Config config()')+cut(asr,'    static int split','    static synchronized String recognize')+cut(asr,'    static int errors','    static String check')+'''
    static Config cfg(String url,String key,String model) {
        return new Config("https://example.org","dummy","text",url,key,model,false,false);
    }
    public static void main(String[] args) {
        Config offline=cfg("","","");
        assert offline.ready() && offline.offlineEnglish() && offline.captureReady() && !offline.speechReady();
        assert cfg(" ", " ", " ").offlineEnglish();
        assert !cfg("https://different.example.org","","speech").captureReady();
        assert !cfg("","key","").captureReady();
        assert !cfg("https://different.example.org","key","").captureReady();
        assert cfg("","","speech").speechReady() && !cfg("","","speech").offlineEnglish();
        assert cfg("https://different.example.org","key","speech").captureReady();
        assert errors("a b c","a b c")==0;
        assert errors("a b c","a x b c")==1;
        assert errors("a b c","a c")==1;
        assert errors("a b c","a x c")==1;
        assert errors("a b c","")==3;
        float[] pcm=new float[20*RATE];
        java.util.Arrays.fill(pcm,0.1f);
        java.util.Arrays.fill(pcm,15*RATE,16*RATE,0f);
        assert split(pcm,pcm.length)>15*RATE && split(pcm,pcm.length)<16*RATE;
        assert split(pcm,6*RATE)==6*RATE;
        assert split(new float[20*RATE],20*RATE)>14*RATE;
        System.out.println("PASS 15 offline routing, segment, word edits");
    }
}'''
with TemporaryDirectory() as temp:
    java=Path(temp)/'OfflineCheck.java'
    java.write_text(program,'utf8')
    subprocess.run(['javac','-encoding','UTF-8','-d',temp,str(java)],check=True)
    subprocess.run(['java','-ea','-cp',temp,'OfflineCheck'],check=True)
