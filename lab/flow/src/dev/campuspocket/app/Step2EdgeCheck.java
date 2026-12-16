package dev.campuspocket.app;

import java.util.*;
import java.util.function.Consumer;
import static dev.campuspocket.app.Step2FlowCheck.*;

/** Extra adversarial fixtures. Keep the original thirty cases and their assertions intact. */
public final class Step2EdgeCheck {
    static void stopped(Screen s) {
        s.start(); s.until(55000); s.healthy();
        check(s.monitor.finished && s.nextCount==0 && s.micOpens==0, s.summary());
    }
    static Screen withRow(String text,int x,int y) {
        return new Screen(91,93) {
            @Override void render() {
                super.render();
                List<PageModel.Line> copy = new ArrayList<>(current.lines);
                copy.add(line(79,text,x,y,160,45));
                current = new Capture(copy);
            }
        };
    }
    static void repeat(int first, int last) {
        String old=TEXT[4];
        try {
            TEXT[4]=TEXT[0];
            Screen s=new Screen(first,91,94,91,last);
            s.complete(59000);
            check(s.takes[0]==(first<80?1:0) && s.takes[4]==(last<80?1:0),s.summary());
            for (String speech:s.spoken) check(speech.equals(TEXT[0]),"序号被读出");
        } finally { TEXT[4]=old; }
    }
    public static void main(String[] args) {
        scenario("跨屏重复句：前句达标，末句未录",()->repeat(90,-1));
        scenario("跨屏重复句：两句都未录",()->repeat(-1,-1));
        scenario("跨屏重复句：仅前句未录",()->repeat(-1,97));
        scenario("滑动成功但仍可继续向下，不能报告到底",()->{
            Screen s = new Screen(90,91,92,-1) {
                @Override boolean swipeTrainingCards(Capture c,PageModel.Bounds b,int d,boolean alt,Consumer<Boolean> cb) {
                    swipeCount++; cb.accept(true); return true;
                }
            };
            stopped(s);check(s.swipeCount==4,s.summary());
        });
        scenario("未知边界与固定标题，不认定起点",()->{
            Screen s = new Screen(90,91) {
                @Override Step2Traversal.Boundary trainingBoundary(Capture c, SpeakingCards a,PageModel.Bounds b,int d) {
                    return Step2Traversal.Boundary.UNKNOWN;
                }
            };
            stopped(s);check(s.swipeCount==2,s.summary());
        });
        scenario("整页跳跃且没有重叠锚点",()->{
            Screen s = new Screen(91,92,-1,94,95) {
                @Override boolean swipeTrainingCards(Capture c,PageModel.Bounds b,int d,boolean alt,Consumer<Boolean> cb) {
                    if (d<0) return super.swipeTrainingCards(c,b,d,alt,cb);
                    top=3;render();cb.accept(true);return true;
                }
            };
            s.pageSize=2;stopped(s);
        });
        scenario("孤立成绩阻断完成",()->stopped(withRow("97分",680,650)));
        scenario("中文未识别卡片阻断完成",()->stopped(withRow("未能识别的句子",30,650)));
        scenario("同一行两个冲突分数",()->stopped(withRow("61分",720,105)));
        scenario("可见总句数大于实识别句数",()->stopped(withRow("共 4 句",35,640)));
        scenario("错窗与已消费的评分票据",()->{
            Step2Result r=new Step2Result();
            Screen s=new Screen(92);s.state="停止录音";s.render();
            TrainingPage recording=new TrainingPage(s.current.coursePage(),s.current.lines,true);
            long old=r.begin("1|X",12,"68"), id=r.begin("5|X",12,"68");
            check(!r.sent(old)&&r.sent(id)&&!r.sent(id)&&r.recording(id),"派发与开麦必须唯一");
            r.observe(recording);
            check(!r.stopped(old,500)&&r.stopped(id,500),"旧停止回调");
            s.state="";s.render();
            TrainingPage scored=new TrainingPage(s.current.coursePage(),s.current.lines,true);
            check(!r.accept(id,"5|X",12,scored,"",600),"单帧分数");
            check(!r.accept(id,"5|X",99,scored,"",1600),"错窗口");
            check(!r.accept(id,"1|X",12,scored,"",1600),"串卡");
            check(!r.accept(old,"5|X",12,scored,"",1600),"旧票据");
            check(r.accept(id,"5|X",12,scored,"",1700),"合法结果");
            check(!r.accept(id,"5|X",12,scored,"",2700),"重复消费");
        });
        scenario("仅系统麦克风信号，分数变化也不认领",()->{
            Step2Result r=new Step2Result();
            long id=r.begin("A",1,"63");
            check(r.sent(id)&&r.recording(id)&&r.stopped(id,100),"录音顺序");
            check(!r.accept(id,"A",1,null,"90",300)&&!r.accept(id,"A",1,null,"90",3200),"外部评分");
        });
        scenario("重启后未决录音按已用一次自动恢复并继续",()->{
            Store store=new Store();
            Screen one=new Screen(store,-1,91);one.noScore=true;one.start();one.until(44000);
            check(one.monitor.finished&&one.takes[0]==1&&one.nextCount==0,one.summary());
            check(store.budget.containsValue(-1),one.summary());
            Screen two=new Screen(store,-1,91);two.complete(40000);
            check(two.takes[0]==1&&two.nextCount==1,two.summary());
            check(two.monitor.events.stream().anyMatch(e->e.contains("step2_pending_resolved")),two.summary());
            check(store.budget.isEmpty(),two.summary());
        });
        scenario("持久满三次的低分句按封顶继续，不终止整轮",()->{
            Store store=new Store();
            String prefix=Step2Checkpoint.digest("|1|"+TEXT[0]);
            store.budget.put(Step2Checkpoint.digest("cn.unipus.cloud\n"+prefix),-Step2RetryGuard.MAX_RECORD_ATTEMPTS);
            Screen s=new Screen(store,77,90,95);
            s.complete(60000);
            check(s.micOpens==0,s.summary());
            check(s.monitor.events.stream().anyMatch(e->e.contains("step2_low_limit")),s.summary());
        });
        scenario("断点续练沿用低分次数，不能额外再录三次",()->{
            Store store=new Store();
            Screen one=new Screen(store,61,94);one.sequence=new int[]{66};one.start();
            for(int i=50;i<=20000&&!store.budget.containsValue(1);i+=50) one.until(i);
            check(store.budget.containsValue(1),one.summary());
            one.run.finish("暂停");one.until(30000);
            Screen two=new Screen(store,66,94);two.sequence=new int[]{66};two.complete(40000);
            check(two.takes[0]==2 && two.monitor.status.contains("仍低于目标"),two.summary());
        });
        scenario("断点保存失败不开麦",()->{
            Store store=new Store(){@Override public boolean writeBudget(String k,int n){return false;}};
            stopped(new Screen(store,-1,98));
        });
        scenario("已派发开麦但无确认，拒绝连点",()->{
            Screen s=new Screen(-1,92) {
                @Override boolean pressStep2Recording(Capture c,PageModel.Line l,boolean retry) {micOpens++;return true;}
            };
            s.start();s.until(40000);
            check(s.monitor.finished&&s.micOpens==1&&s.nextCount==0&&s.played==0,s.summary());
        });
        scenario("未知页面不点击下一步或确认",()->{
            Screen s=new Screen(90);
            s.current=new CampusService.Capture(List.of(line(1,"未知内容",20,140,290,80),
                line(2,"确定",60,430,145,40),line(3,"下一步",60,540,145,40)));
            s.run.start();s.until(36000);
            check(s.monitor.finished && s.cardTaps+s.cardClicks+s.micOpens==0,s.summary());
        });
        scenario("Step 3 不接管已有录音",()->{
            Screen s=new Screen(90);
            List<PageModel.Line> v=new ArrayList<>();
            for(String t:List.of("范例学习","Step 3","第1/1题","听音频，将中文译成英文，朗读完整句子并录音。",
                    "I wish to become more ____（自信）.","停止录音","下一题"))
                v.add(line(v.size()+1,t,25,20+v.size()*70,520,50));
            s.current=new CampusService.Capture(v);s.mic=true;
            check(new TrainingPage(s.current.coursePage(),v).kind==TrainingPage.Kind.STEP_3,"题型");
            s.run.start();s.until(35000);
            check(s.monitor.finished && s.micStops+s.cardClicks+s.cardTaps+s.micOpens==0,s.summary());
        });
        if(!failures.isEmpty()) throw new AssertionError(failures.toString());
        System.out.println("PASS Step 2 and routing edges: "+count+" scenarios");
    }
}
