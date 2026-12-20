from pathlib import Path
import tempfile,subprocess
j=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
tests="""package dev.campuspocket.app;
class GuardTest{
    static String timer(String s){ return s+" / 02:56"; }
    public static void main(String[] args){
        ListeningPlaybackEnd g=new ListeningPlaybackEnd();
        assert g.observe(timer("00:00"),500,500,0,false,true)==0;
        assert g.observe(timer("00:54"),54000,54000,53999,true,true)==0;
        assert g.observe(timer("02:55"),175000,175000,170000,true,true)==0;
        assert g.observe(timer("00:00"),176100,176100,170000,false,true)==0;
        assert g.observe(timer("00:00"),176900,176900,170000,false,true)==1;
        assert g.canFinishManually(176900,176900,170000);
        g=new ListeningPlaybackEnd();
        assert g.observe(timer("00:54"),54000,54000,53500,false,true)==0;
        assert !g.canFinishManually(70000,70000,53500);
        assert g.observe(timer("00:54"),65000,65000,53500,false,true)==2;
        assert g.observe(timer("00:55"),65900,65900,65800,true,true)==0;
        assert g.observe(timer("00:00"),70000,70000,65800,false,true)==0;
        assert g.observe(timer("00:00"),182000,182000,65800,false,true)==0;
        g=new ListeningPlaybackEnd();
        assert g.observe(timer("02:56"),176000,176000,175900,false,true)==0;
        assert g.observe(timer("02:56"),177000,177000,176900,false,true)==0;
        assert g.observe(timer("02:56"),178500,178500,176900,false,true)==0;
        assert g.observe(timer("02:56"),179300,179300,176900,false,true)==1;
        g=new ListeningPlaybackEnd();
        assert g.observe(timer("00:00"),183000,183000,169900,false,true)==1;
        assert g.observe(timer("00:00"),183000,183000,0,false,true)==0;
        assert !g.canFinishManually(183000,183000,0);
        WatchPlayback v=new WatchPlayback();
        String idle="00:00 00:00 00:00要点1 00:19要点2";
        assert v.observe(idle,false,false,400,-1)==0;
        assert v.observe(idle,false,false,1300,-1)==1;
        assert v.observe(idle,false,false,5000,-1)==0;
        assert v.observe("00:0203:3300:00要点1",false,false,2000,50)==0;
        assert v.observe("02:2903:33",true,false,149000,3000)==0;
        assert v.observe("要点1",true,false,165000,19000)==0;
        assert !v.manual(166000,19000);
        assert v.observe("03:3203:33",true,false,212000,10)==0;
        assert v.observe("00:0003:33",true,false,215000,2000)==0;
        assert v.observe("00:0003:33",true,false,216000,3000)==2;
        assert v.manual(216000,3000);
        v=new WatchPlayback();
        assert v.observe(idle,false,false,1300,25)==0;
        assert v.observe(idle,false,false,31000,-1)==3;
        v=new WatchPlayback();
        assert v.observe("",false,false,2000,5)==0;
        assert v.observe("",false,false,30000,15000)==0;
        assert v.observe("",true,false,77000,2500)==0;
        assert v.observe("",true,false,87000,12500)==2;
        assert v.observe("",false,false,130000,46000)==4;
        assert WatchPlayback.atStart("看视频 00:00 00:00");
        assert !WatchPlayback.atStart("看视频 00:02 03:33");
        assert !WatchPlayback.atStart("看视频");
        v=new WatchPlayback(true);
        assert v.observe("00:00 00:00",false,false,1250,-1)==1;
        assert v.observe("00:0203:33",false,false,2000,10)==0;
        assert v.observe("00:5903:33",true,false,213000,20000)==0;
        assert v.observe("03:3303:33",false,false,215000,1900)==0;
        assert v.observe("03:3303:33",false,false,216000,2900)==2;
        WatchCorrections before=new WatchCorrections(), after=new WatchCorrections();
        String[] orig={"miss","two","three","four","error"};
        String[] fixed={"one","two","three","four","five"};
        for(int i=0;i<5;i++){
            before.add(orig[i],i==0 || i==4,i<4);
            after.add(fixed[i],i==0 || i==4,i>0);
        }
        java.util.List<String> answers=java.util.Arrays.asList("one","five");
        assert before.valid();
        assert before.numbers().equals("[1, 5]");
        assert before.sameLayout(after);
        assert !before.verified(before,answers);
        assert before.verified(after,answers);
        assert !before.verified(after,java.util.Arrays.asList("one","two"));
        assert !before.verified(after,java.util.Arrays.asList("one"));
        assert !before.verified(null,answers);
        after.values.set(2,"changed");
        assert !before.sameLayout(after);
        after.values.set(2,"three");
        after.targets.remove(1);
        assert !before.sameLayout(after);
        assert !new WatchCorrections().valid();
        System.out.println("PASS 45 playback guard / 11 correction");
    }
}"""
with tempfile.TemporaryDirectory() as d:
 p=Path(d)/'GuardTest.java'
 p.write_text(tests,'utf8')
 subprocess.run(['javac','-encoding','utf8','-d',d,str(j/'ListeningPlaybackEnd.java'),str(j/'WatchPlayback.java'),str(j/'WatchCorrections.java'),str(p)],check=True)
 subprocess.run(['java','-ea','-cp',d,'dev.campuspocket.app.GuardTest'],check=True)
