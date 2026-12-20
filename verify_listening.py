from pathlib import Path
import tempfile,subprocess,json
s=(Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app/ListeningTraining.java').read_text('utf8')
def method(name):
 a=s.index(name)
 return s[a:s.index('\n    }',a)+6]
tmp=tempfile.TemporaryDirectory()
w=Path(tmp.name)
sample='While-listening 74:37 第1题 A B C D 0 0 : 0 0 / 0 2 : 0 1'
code='''import java.util.*; import java.util.regex.*;
class Check {
 Map<Integer,Map<String,String>> whileQuestions=Map.of(1,Map.of("A","a","B","b"),2,Map.of("B","b"));
 Map<Integer,String> whileAnswers=new HashMap<>();
 static class ListeningPage {static class Option {}}
'''+method('static int elapsedSeconds')+method('static int pausedSecond')+method('static boolean partialAudio')+method('static boolean sameWatchMaterial')+method('static String gapWords')+method('static String[] englishTokens')+method('private void parseWhileAnswers')+method('private static String pickLetter')+'''
 public static void main(String[] args){
 assert elapsedSeconds('''+json.dumps(sample,ensure_ascii=False)+''')==0;
 assert elapsedSeconds("04:35 0 0 : 3 2 / 0 2 : 4 2")==32;
 assert elapsedSeconds("04:35")==-1;
 assert pickLetter("",null).isEmpty();
 assert pickLetter("A or B",null).isEmpty();
 assert pickLetter("答案：B",null).equals("B");
 Check c=new Check();
 c.parseWhileAnswers("1.A 2.B"); assert c.whileAnswers.size()==2;
 c.parseWhileAnswers("1.A 1.B 2.B"); assert c.whileAnswers.isEmpty();
 c.parseWhileAnswers("1.A 2.D"); assert c.whileAnswers.isEmpty();
 assert !partialAudio(0,false,true);
 assert !partialAudio(0,false,false);
 assert partialAudio(32,false,false);
 assert partialAudio(-1,false,true);
 assert partialAudio(0,true,true);
 assert sameWatchMaterial("This sends the wrong signal, so we miss the opportunities to fill knowledge gaps.", "This sends the wrong [空6] so we miss the opportunities to fill knowledge gaps.");
 assert !sameWatchMaterial("Extreme sports are fun.", "This sends the wrong signal.");
 assert gapWords("His heart must have been broken. I hope he'll find his son soon.","His heart must have been","I hope he'll find his son soon").equals("broken");
 assert gapWords("Mark: By the way, do you know where the Wheeler Hall is?", "Mark:", ", do you know where the Wheeler Hall is?").equals("by the way");
 assert gapWords("Joan: It's over there by the library. Mark: Thanks.", "Joan: It's over there", "Mark: Thanks.").equals("by the library");
 assert gapWords("I am leaning toward psychology.","I am","psychology.").equals("leaning toward");
 assert pausedSecond("03:01 0 0 : 5 4 / 0 2 : 4 6")==54;
 assert pausedSecond("00:55/02:46")==55;
 assert pausedSecond("00:00/02:46")==-1;
 assert pausedSecond("02:46/02:46")==-1;
 assert pausedSecond("00:54")==-1;
 System.out.println("PASS 25");
 }
}'''
(w/'Check.java').write_text(code,'utf8')
subprocess.run(['javac','-encoding','UTF-8',str(w/'Check.java')],check=True)
subprocess.run(['java','-ea','-cp',str(w),'Check'],check=True)
