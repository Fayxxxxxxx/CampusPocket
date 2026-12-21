from pathlib import Path
import tempfile,subprocess
j=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
tests="""package dev.campuspocket.app;
class GuardTest{
    static String timer(String s){ return s+" / 02:56"; }
    public static void main(String[] args){
        ListeningRoundGate a=new ListeningRoundGate();
        assert a.report(0)==4;
        assert !a.ready("继续训练",0,true);
        assert !a.ready("继续训练",250,true);
        assert !a.ready("开始训练",2000,true);
        assert a.ready("开始训练",4600,true);
        a.entered();
        assert !a.canSave() && a.report(7150)==2;
        a.back(7200);
        assert a.report(7600)==3;
        assert !a.ready("",8000,true);
        assert !a.ready("开始训练",8100,true);
        assert a.ready("开始训练",11600,true);
        a.entered();
        a.activity();
        assert a.canSave() && a.report(12000)==1;
        a.saved();
        assert !a.canSave() && a.report(12100)==4;
        ListeningRoundGate b=new ListeningRoundGate();
        b.activity();
        assert b.report(12900)==1 && b.canSave();
        ListeningRoundGate c=new ListeningRoundGate();
        for(int n=0;n<2;n++){
            c.entered();
            assert c.report(13000)==2;
            c.back(13010);
            c.ready("开始训练",13060,true);
        }
        c.entered();
        assert c.report(25000)==4 && !c.canSave();
        ListeningRoundGate e=new ListeningRoundGate();
        e.entered();
        e.back(100);
        assert e.report(12100)==4;
        System.out.println("PASS consecutive rounds / stale reports / return timeout");
        ListeningRoundGate.ReportExit exit=new ListeningRoundGate.ReportExit("u",3,"98",1000);
        assert exit.retry("u",3,"98",1700)==0;
        assert exit.retry("u",3,"98",3499)==0;
        assert exit.retry("u",3,"98",3500)==1;
        assert exit.retry("u",3,"98",4000)==0;
        assert exit.retry("u",3,"98",6999)==0;
        assert exit.retry("other",3,"98",7000)==0;
        assert exit.retry("u",4,"98",7500)==0;
        assert exit.retry("u",3,"99",8000)==0;
        assert exit.retry(null,-1,"",8500)==0;
        assert exit.retry("u",3,"98",9000)==0;
        assert exit.retry("u",3,"98",9500)==2;
        assert exit.retry("u",3,"98",13000)==0;
        assert exit.retry("u",3,"98",13500)==0;
        assert !a.canSave();
        System.out.println("PASS report exit / stable page / bounded retries / single save");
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
        assert !ReviewScope.matches("While-listening 15 / 60","视听原文 ABC",true);
        assert !ReviewScope.matches("While-watching 60 / 60","听力材料 XYZ",true);
        assert !ReviewScope.matches("While-listening 15 / 60","听力材料 ABC",false);
        assert !ReviewScope.matches("","",true);
        assert ReviewScope.matches("While-listening 60 / 60","听力材料 ABC",true);
        assert ReviewScope.matches("While-watching 60 / 60","视听原文 ABC",true);
        System.out.println("PASS 45 playback guard / 11 correction / 6 review");
    }
}"""
with tempfile.TemporaryDirectory() as d:
 p=Path(d)/'GuardTest.java'
 p.write_text(tests,'utf8')
 subprocess.run(['javac','-encoding','utf8','-d',d,str(j/'ListeningPlaybackEnd.java'),str(j/'WatchPlayback.java'),str(j/'WatchCorrections.java'),str(j/'ReviewScope.java'),str(j/'ListeningRoundGate.java'),str(p)],check=True)
 subprocess.run(['java','-ea','-cp',d,'dev.campuspocket.app.GuardTest'],check=True)
