from pathlib import Path
import subprocess,tempfile
j=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
s=(j/'ListeningTraining.java').read_text('utf8')
a=s.index('    static boolean matchingProbe')
b=s.index('\n    }',a)+6
code='''package dev.campuspocket.app;
import java.util.*;
class CheckQ4 {
'''+s[a:b]+'''
    static PageModel.Line at(int n,int x,int y) {
        return new PageModel.Line(n,""+n,false,false,false,false,false,true,new PageModel.Bounds(x,y,x+70,y+74));
    }
    public static void main(String[] args) {
        // 真机 1280x2772，播放器时间中也有数字 4。
        List<PageModel.Line> nav=List.of(at(1,1183,1042),at(2,1183,1180),at(3,1183,1318),at(4,263,2518));
        assert ListeningQuestionCheck.expected(nav,1280,2772,"")==3;
        List<PageModel.Line> four=new ArrayList<>(nav);
        four.add(at(4,1183,1456));
        assert ListeningQuestionCheck.expected(four,1280,2772,"")==4;
        assert ListeningQuestionCheck.expected(nav,1280,2772,"Question1. Hello? Question two. Question three. Question four.")==4;
        Map<Integer,Map<String,String>> items=new LinkedHashMap<>();
        for(int i=1;i<=3;i++) items.put(i,Map.of("A","Alpha","B","Bravo","C","Charlie","D","Delta"));
        assert ListeningQuestionCheck.missing(items,3)==0;
        assert ListeningQuestionCheck.missing(items,4)==4;
        items.put(4,new HashMap<>(items.get(1)));
        items.get(4).remove("D");
        assert ListeningQuestionCheck.missing(items,4)==4;
        items.get(4).put("D","没有更多了~");
        assert ListeningQuestionCheck.missing(items,4)==4;
        items.get(4).put("D","Where to go.");
        assert ListeningQuestionCheck.missing(items,4)==0;
        assert !ListeningQuestionCheck.inView(new PageModel.Bounds(188,2720,234,2720),2772);
        assert ListeningQuestionCheck.inView(new PageModel.Bounds(188,2024,234,2099),2772);
        assert !ListeningQuestionCheck.inView(new PageModel.Bounds(188,2457,234,2554),2772);
        assert matchingProbe("1|A|alpha\\n1|B|bravo\\n1|C|charlie","1|A|alpha\\n1|B|bravo");
        assert !matchingProbe("1|A|alpha\\n1|B|bravo","1|A|alpha\\n1|B|wrong");
        assert !matchingProbe("1|A|alpha\\n1|B|bravo","1|B|bravo");
        PageModel.Line bar=new PageModel.Line(0,"/",false,false,false,false,false,true,new PageModel.Bounds(175,2216,195,2275));
        var player=List.of(bar);
        assert ListeningQuestionCheck.scrollForChoice(player,new PageModel.Bounds(289,2057,965,2135),1280,2720)==1;
        assert ListeningQuestionCheck.scrollForChoice(player,new PageModel.Bounds(289,1719,965,1797),1280,2720)==0;
        assert ListeningQuestionCheck.scrollForChoice(player,new PageModel.Bounds(289,385,965,455),1280,2720)==-1;
        PageModel.Line next=new PageModel.Line(0,"进入Post-listening",false,false,false,false,false,true,new PageModel.Bounds(48,2418,1231,2613));
        PageModel.Line low=new PageModel.Line(0,"/",false,false,false,false,false,true,new PageModel.Bounds(175,2518,195,2577));
        PageModel.Bounds d=new PageModel.Bounds(289,2057,1007,2135);
        assert ListeningQuestionCheck.scrollForChoice(List.of(next),d,1280,2720)==1;
        assert ListeningQuestionCheck.scrollForChoice(List.of(low),d,1280,2700)==0;
        assert ListeningQuestionCheck.scrollForChoice(List.of(low,next),d,1280,2700)==1;
        assert ListeningQuestionCheck.scrollForChoice(List.of(next,low),d,1280,2700)==1;
        assert ListeningQuestionCheck.scrollForChoice(four,d,1280,2700)==0;
        assert ListeningQuestionCheck.scrollForChoice(List.of(low),new PageModel.Bounds(289,2320,1007,2398),1280,2700)==1;
        assert ListeningQuestionCheck.scrollForChoice(player,new PageModel.Bounds(289,1906,965,1986),1280,2720)==0;
        System.out.println("PASS 24 Q4 / resume");
    }
}'''
with tempfile.TemporaryDirectory() as tmp:
 f=Path(tmp)/'CheckQ4.java'
 f.write_text(code,'utf8')
 subprocess.run(['javac','-encoding','utf8','-sourcepath',str(j.parents[2]),'-d',tmp,str(f)],check=True)
 subprocess.run(['java','-ea','-cp',tmp,'dev.campuspocket.app.CheckQ4'],check=True)
