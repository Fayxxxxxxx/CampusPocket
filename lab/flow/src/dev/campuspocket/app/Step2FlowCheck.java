package dev.campuspocket.app;

import android.os.Handler;
import android.os.SystemClock;
import java.util.*;
import java.util.function.Consumer;

/** 走实际训练状态机。只替代系统、音频和目标 WebView，不在测试里复制调度算法。 */
public final class Step2FlowCheck {
    static final String[] TEXT = {
            "So it’s my turn.",
            "Since I study cross-border e-commerce, I hope to learn from real business cases, not just textbooks.",
            "And this city is full of opportunities.",
            "Students often work together in small teams.",
            "We can learn from each other."
    };
    static final List<String> failures = new ArrayList<>();
    static int count;
    static void check(boolean value, String why) { if (!value) throw new AssertionError(why); }
    static PageModel.Line line(int id, String s, int x, int y, int width, int height) {
        return new PageModel.Line(id, s, id>0, false, false, false, false, true,
                new PageModel.Bounds(x,y,x+width,y+height),id+20,id>0);
    }

    static class Screen extends CampusService {
        final Handler handler = new Handler();
        final USpeakingMonitor monitor = new USpeakingMonitor(this);
        final USpeakingTraining run;
        final int target;
        final int[] scores, takes = new int[TEXT.length];
        final List<Integer> taps = new ArrayList<>();
        int expanded, top, pageSize=3, reject, swallowed, swipeCount, nextCount, lateMs=680;
        boolean passthrough, loseMove, dropAll, failMic, frozen, noScore, flashOld, aborted;
        boolean collapseOnStop, sticky, splitScore, askRedo, duringConfirm, duplicate, lateSwitch;
        int confirmations;
        int[] sequence = {92};
        String state="";
        Screen(int ... scores) { this(new Store(), scores); }
        Screen(Store options, int ... scores) {
            SystemClock.clock=10000;
            this.scores=scores;target=options.threshold;
            ModelClient.ui=handler;
            TrainingAudio.beforeReady=s->{};
            TrainingAudio.dropCompletion=false;
            run=new USpeakingTraining(this,handler,monitor,options,"cn.unipus.cloud");
            targets = s -> {
                check(!aborted && !monitor.finished, "停止后仍执行动作");
                if (s.equals("确定") && duringConfirm) {
                    confirmations++;
                    duringConfirm=false;askRedo=false;
                    pressStep2Recording(current, new TrainingPage(current.coursePage(),current.lines,true).microphone(),true);
                    return;
                }
                if (s.equals("下一步")) { nextCount++; run.finish("进入下一步"); }
                else throw new AssertionError("意外操作 "+s);
            };
        }
        void render() {
            List<PageModel.Line> v = new ArrayList<>();
            v.add(line(0,"范例学习",300,1,150,24));
            v.add(line(8,"下一步",770,1,100,24));
            for(int i=0;i<3;i++) v.add(line(0,"Step "+(i+1),i*290,27,170,18));
            if (top==0 || sticky) v.add(line(0,"跟读以下句子。",10,48,400,35));
            int y=100;
            for(int i=top;i<Math.min(scores.length,top+pageSize);i++) {
                int id=i+20;
                v.add(line(id,duplicate ? TEXT[0] : TEXT[i],25,y,565,60));
                if (scores[i]>=0 && splitScore) {
                    v.add(line(0,""+scores[i],680,y+4,55,40));
                    v.add(line(0,"分",735,y+4,40,40));
                } else if (scores[i]>=0) v.add(line(0,scores[i]+"分",680,y+4,100,40));
                y+=83;
                if (i==expanded) {
                    String label = state.isEmpty() ? (scores[i]<0?"点击录音":"重录") : state;
                    v.add(line(id,label,380,y+20,154,41));
                    y+=137;
                }
            }
            if (duringConfirm) {
                v.add(line(0,"确定要重新录音吗？",110,280,580,56));
                v.add(line(32,"确定",510,360,160,53));
                v.add(line(33,"取消",170,360,160,53));
            }
            current=new Capture(v);
        }
        @Override boolean trainingTap(Capture c,PageModel.Bounds b) {
            for (int i=top;i<Math.min(scores.length,top+pageSize);i++) {
                final int which=i;
                for (PageModel.Line l:c.lines) if(l.text.equals(TEXT[i]) && l.bounds.x()==b.x() && l.bounds.y()==b.y()) {
                    check(!aborted && !monitor.finished && !mic, "非法卡片点击");
                    check(expanded!=which,"重复点已展开句 "+which);
                    taps.add(i);
                    if(reject-->0) return false;
                    if(swallowed-->0) return true;
                    handler.postDelayed(()->{ expanded=which; state=""; render(); },lateMs);
                    return true;
                }
            }
            return super.trainingTap(c,b);
        }
        // Emulate the accessibility list's directional actions separately from gesture delivery.
        @Override Step2Traversal.Boundary trainingBoundary(Capture c, SpeakingCards cards, PageModel.Bounds view, int dir) {
            boolean end = dir < 0 ? top == 0 : top + pageSize >= scores.length;
            return end ? Step2Traversal.Boundary.EDGE : Step2Traversal.Boundary.MORE;
        }
        @Override boolean swipeTrainingCards(Capture c,PageModel.Bounds area,int distance,boolean alt,Consumer<Boolean> done) {
            check(!aborted && !monitor.finished && !mic,"录音中或停止后翻页");
            check(++swipeCount<30,"滚动死循环");
            int dest = Math.max(0,Math.min(Math.max(0,scores.length-pageSize),top+Integer.signum(distance)));
            boolean changed=dest!=top;
            handler.postDelayed(()->{top=dest;render();},350);
            if(!dropAll && (!changed || !loseMove)) handler.postDelayed(()->done.accept(true),540);
            return true;
        }
        @Override boolean pressStep2Recording(Capture c,PageModel.Line l,boolean retry) {
            check(!aborted && !monitor.finished && !mic, "重复开麦");
            check(expanded>=0 && l.id==expanded+20, "串卡");
            check(scores[expanded]<target,"误录达标句 "+expanded);
            if (askRedo) {
                check(!duringConfirm, "弹窗仍打开时重复点麦克风");
                duringConfirm=true;render();return true;
            }
            micOpens++;
            if (failMic) return false;
            mic=true;
            takes[expanded]++;
            if (lateSwitch) handler.postDelayed(()->{ expanded=1;state="";render(); },1000);
            if(!frozen) { state="停止录音"; render(); }
            else handler.postDelayed(()->mic=false,4100);
            return true;
        }
        @Override boolean trainingStop(Capture cap,TrainingPage p,boolean retry) {
            check(mic && p.identity().equals(TEXT[expanded]),"停错录音");
            mic=false;
            micStops++;
            int which=expanded, value=sequence[Math.min(sequence.length-1,takes[which]-1)];
            state=noScore?"正在评分":"";
            if (!noScore && !flashOld) scores[which]=value;
            if (collapseOnStop) expanded=-1;
            if (flashOld) handler.postDelayed(()->{scores[which]=value;render();},480);
            render();
            return true;
        }
        @Override void setOverlayPassthrough(boolean pass) {passthrough=pass;}
        void start() { render(); run.start(); }
        void until(int elapsed) { handler.until(10000L+elapsed); }
        void complete(int elapsed) {
            start(); until(elapsed);
            check(monitor.finished && nextCount==1,"未正确进入下一步 "+summary());
            healthy();
        }
        String summary(){return monitor.status+"；点击="+taps+"，录音="+Arrays.toString(takes)+"，滑动="+swipeCount;}
        void healthy() {
            check(!passthrough,"停止后浮窗无法操作");
            check(monitor.events.stream().noneMatch(e->e.contains("tick_failure")),"状态机抛异常");
        }
    }
    static void scenario(String label,Runnable test) {
        count++;
        try {test.run();System.out.println("PASS "+label);}
        catch(Throwable ex) {failures.add(label+" / "+ex);System.out.println("FAIL "+label+" / "+ex);}
    }
    public static void main(String[] args) {
        scenario("录屏布局已有分数",()->{
            Screen s=new Screen(86,91,93,93);
            s.complete(15000);
            check(s.micOpens==0 && s.taps.isEmpty(),"达标句不应重录");
        });
        scenario("点击被系统拒绝后重新定位",()->{
            Screen s=new Screen(86,-1,93);s.reject=1;
            s.complete(28000);check(s.taps.equals(List.of(1,1))&&s.takes[1]==1,s.summary());
        });
        scenario("点击已派发但仍是另一张卡",()->{
            Screen s=new Screen(86,-1,93);s.swallowed=1;
            s.complete(35000);check(s.taps.equals(List.of(1,1))&&s.takes[1]==1,s.summary());
        });
        scenario("展开动画延迟，不得连点",()->{
            Screen s=new Screen(86,-1,93);s.lateMs=3100;
            s.complete(30000);check(s.taps.equals(List.of(1))&&s.spoken.equals(List.of(TEXT[1])),s.summary());
        });
        scenario("同分重录且没有评分中帧",()->{
            Screen s=new Screen(71,91,93);s.sequence=new int[]{71,92};
            s.complete(30000);check(s.takes[0]==2&&s.micStops==2,s.summary());
        });
        scenario("评分先闪旧分，再给新分",()->{
            Screen s=new Screen(60,91);s.flashOld=true;
            s.complete(23000);check(s.takes[0]==1&&s.scores[0]==92,s.summary());
        });
        scenario("分数一直低，三次封顶继续",()->{
            Screen s=new Screen(66,90);s.sequence=new int[]{66};
            s.complete(40000);check(s.takes[0]==3,s.summary());
        });
        scenario("丢失滑动回调但画面已移动",()->{
            Screen s=new Screen(86,91,93,93,-1);s.loseMove=true;
            s.complete(35000);check(s.takes[4]==1,s.summary());
        });
        scenario("未确认开麦不得跳过",()->{
            Screen s=new Screen(64,91);s.failMic=true;s.start();s.until(45000);
            check(s.monitor.finished&&s.nextCount==0&&s.played==0&&s.micOpens<=3,s.summary());s.healthy();
        });
        scenario("残留麦克风信号和旧分不得当新结果",()->{
            Screen s=new Screen(63,92);s.frozen=true;s.start();s.until(45000);
            check(s.monitor.finished&&s.nextCount==0&&s.takes[0]==1
                  &&s.monitor.events.stream().noneMatch(e->e.contains("step2_new_score")),s.summary());s.healthy();
        });
        scenario("持续评分中有上限，不静默越过",()->{
            Screen s=new Screen(-1,94);s.noScore=true;s.start();s.until(45000);
            check(s.monitor.finished&&s.nextCount==0&&s.takes[0]==1,s.summary());s.healthy();
        });
        scenario("播放途中停止与迟到回调",()->{
            Screen s=new Screen(-1,91);s.start();
            for (int ms=100; s.played==0 && ms<=6000; ms+=100) s.until(ms);
            check(s.played==1,"尚未播放");
            s.aborted=true;s.run.finish("停止");s.until(50000);
            check(s.micStops==0 && s.nextCount==0,s.summary());s.healthy();
        });
        scenario("单练无文本密钥、85 分阈值、结束不翻步",()->{
            Store opts=new Store();opts.configured=false;opts.threshold=85;
            Screen s=new Screen(opts,83,86,99);
            s.render();s.run.start(true);s.until(24000);
            check(s.monitor.finished && s.nextCount==0 && s.monitor.status.contains("已核对 3 句")
                    && s.takes[0]==1 && s.played==1,s.summary());s.healthy();
        });
        scenario("无滑动回调也无位移不能判定到底",()->{
            Screen s=new Screen(92,90);s.dropAll=true;s.start();s.until(12000);
            check(s.monitor.finished && s.nextCount==0 && s.swipeCount==2,s.summary());s.healthy();
        });
        scenario("全部折叠时可依次展开",()->{
            Screen s=new Screen(-1,-1,-1);s.expanded=-1;s.complete(44000);
            check(s.taps.equals(List.of(0,1,2))&&s.played==3,s.summary());
        });
        scenario("系统连续拒绝点击有次数上限",()->{
            Screen s=new Screen(86,-1,93);s.reject=12;s.start();s.until(16000);
            check(s.monitor.finished && s.nextCount==0 && s.taps.size()==3 && s.micOpens==0,s.summary());s.healthy();
        });
        scenario("从列表中部开始会回顶查漏",()->{
            Screen s=new Screen(-1,91,93,-1,97);s.top=2;s.expanded=3;
            s.complete(44000);check(s.played==2 && s.takes[0]==1 && s.takes[3]==1,s.summary());
        });
        scenario("中途出现 2/10 结束对话确认框不点击",()->{
            Screen s=new Screen(90);
            s.current=new CampusService.Capture(List.of(line(0,"AI口语对话",10,5,230,40),
                line(0,"话轮数：2/10",20,60,230,40),line(0,"确认结束对话吗？",30,150,560,70),
                line(0,"结束对话后不可重新作答，是否确定结束对话？",30,225,650,60),
                line(1,"取消",120,400,120,50),line(2,"确认",480,400,120,50),line(3,"按住说话",20,640,780,90)));
            s.run.start();s.until(2500);
            check(s.monitor.finished && s.micOpens==0 && s.cardClicks==0 && s.cardTaps==0
                  && s.monitor.status.contains("结束对话"),s.summary());
        });
        scenario("固定标题不会把列表中间当开头",()->{
            Screen s=new Screen(-1,92,93,94,95);s.sticky=true;s.expanded=2;s.top=2;
            s.complete(35000);check(s.takes[0]==1,s.summary());
        });
        scenario("分值和分字拆成两个组件",()->{
            Screen s=new Screen(86,91,93);s.splitScore=true;
            s.complete(17000);check(s.micOpens==0 && s.taps.isEmpty(),s.summary());
        });
        scenario("本句点重录后出现二次确认",()->{
            Screen s=new Screen(71,90,95);s.askRedo=true;
            s.complete(24000);check(s.takes[0]==1 && s.confirmations==1,s.summary());
        });
        scenario("相同句子同时可见时不猜操作对象",()->{
            Screen s=new Screen(-1,-1);s.duplicate=true;s.start();s.until(14000);
            check(s.monitor.finished && s.nextCount==0 && s.micOpens==0 && s.taps.isEmpty(),s.summary());s.healthy();
        });
        scenario("播放时切卡不能操作新句",()->{
            Screen s=new Screen(-1,91);s.lateSwitch=true;s.start();s.until(9000);
            check(s.monitor.finished && s.nextCount==0 && s.takes[0]==1 && s.micStops==0 && s.taps.isEmpty(),s.summary());
            s.healthy();
        });
        scenario("所有 32 种五句达标组合逐句核对",()->{
            for(int mask=0;mask<32;mask++) {
                int[] grades=new int[5];
                for (int i=0;i<5;i++) grades[i]=((mask>>i)&1)==0?-1:89;
                Screen s=new Screen(grades);
                s.lateMs=250+mask*43;s.loseMove=mask%2==0;
                s.expanded=mask%4-1;
                s.complete(92000);
                for(int i=0;i<5;i++) check(s.takes[i]==1-((mask>>i)&1),"mask="+mask+" "+s.summary());
            }
        });
        scenario("停录后页面自动收起原句",()->{
            Screen s=new Screen(65,91,93);s.collapseOnStop=true;s.sequence=new int[]{67,92};
            s.complete(34000);check(s.takes[0]==2 && s.taps.equals(List.of(0)),s.summary());
        });
        scenario("初始全折叠，触摸无效后有证据才再展开",()->{
            Screen s=new Screen(-1,91,93);s.expanded=-1;s.swallowed=1;
            s.complete(34000);check(s.takes[0]==1 && s.taps.equals(List.of(0,0)),s.summary());
        });
        scenario("末行没有展开证据时拒绝重复切换",()->{
            Screen s=new Screen(92,-1);s.expanded=-1;s.swallowed=4;s.start();s.until(25000);
            check(s.monitor.finished && s.nextCount==0 && s.taps.equals(List.of(1)) && s.micOpens==0,s.summary());
        });
        scenario("合成语音后 WebView 短暂重绘",()->{
            Screen s=new Screen(-1,91);
            TrainingAudio.beforeReady=service->{
                s.expanded=-1;s.render();
                s.handler.postDelayed(()->{s.expanded=0;s.render();},950);
            };
            s.complete(22000);check(s.takes[0]==1 && s.taps.isEmpty(),s.summary());
        });
        scenario("准备期间旧成绩被新达标分替代",()->{
            Screen s=new Screen(71,91);
            TrainingAudio.beforeReady=service->{s.scores[0]=98;s.render();};
            s.complete(18000);check(s.played==0 && s.micOpens==0,s.summary());
        });
        scenario("播放结束回调完全丢失仍能退出",()->{
            Screen s=new Screen(-1,94);TrainingAudio.dropCompletion=true;
            s.start();s.until(195000);
            check(s.monitor.finished && s.nextCount==0 && s.played==1 && s.micStops==0
                    && s.monitor.events.stream().anyMatch(e->e.contains("phase_deadline:SPEAKING")),s.summary());
            s.healthy();TrainingAudio.dropCompletion=false;
        });
        if (!failures.isEmpty()) throw new AssertionError(failures.size()+"/"+count+" 个场景失败");
        System.out.println("PASS Step 2: "+count+" scenarios");
    }
}