package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Step2RetryCheck {
    private static final String FIRST = "Please tell me how you prepare for a presentation.";
    private static final String SECOND = "Please listen carefully to the message.";
    private static int checks;
    private static PageModel.Line line(int id, String text, int l, int t, int r, int b, boolean click) {
        return new PageModel.Line(id,text,click,false,false,false,false,true,
                new PageModel.Bounds(l,t,r,b),12,click);
    }
    private static List<PageModel.Line> frame(String status, String points, boolean staleCaption, boolean otherRedo) {
        List<PageModel.Line> lines = new ArrayList<>(Arrays.asList(
                line(0,"范例学习",100,0,280,35,false),
                line(0,"Step 1",10,35,90,64,false),
                line(0,"Step 2",100,35,190,64,false),
                line(0,"Step 3",220,35,290,64,false),
                line(0,"跟读以下句子。",20,80,190,120,false),
                line(1,FIRST,20,140,290,220,true),
                line(0,points,310,140,365,220,false),
                line(3,SECOND,20,420,290,465,true),
                line(0,"0分",310,420,365,465,false)));
        if (!status.isEmpty()) lines.add(line(1,status,130,315,240,350,false));
        if (staleCaption) lines.add(line(0,"录音得分：0",200,360,310,390,false));
        if (otherRedo) lines.add(line(3,"重录",130,520,240,550,false));
        return lines;
    }
    private static TrainingPage page(List<PageModel.Line> lines) {
        return new TrainingPage(CoursePage.read(PageModel.read(lines,false),lines),lines,true);
    }
    private static void expect(boolean value,String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
    public static void main(String[] args) {
        TrainingPage zero=page(frame("重录","0分",false,false));
        expect(zero.kind==TrainingPage.Kind.STEP_2,"actual training route");
        expect(FIRST.equals(zero.identity()),"correct expanded card");
        expect(zero.scored() && "0".equals(zero.state.score),"zero with redo is real score");
        expect(zero.microphone()!=null && SpeakingCards.redoControl(zero.microphone().text),"choose exact redo");
        TrainingPage ready=page(frame("点击录音","0分",true,false));
        expect(!ready.scored(),"old zero caption must not block new recording");
        expect(ready.microphone()!=null && ready.microphone().text.equals("点击录音"),"ready control wins");
        TrainingPage collapsed=page(frame("","0分",false,false));
        expect(collapsed.cards!=null && collapsed.cards.current==null,"collapsed zero is not active card");
        expect(!collapsed.scored() && collapsed.microphone()==null,"collapsed zero is not completed result");
        TrainingPage pending=page(frame("已提交 等待评分","0分",false,false));
        expect(!pending.scored() && pending.microphone()==null,"do not count old zero while uploading");
        TrainingPage multiple=page(frame("点击录音","0分",false,true));
        expect(FIRST.equals(multiple.identity()),"another card's redo cannot steal active start");
        expect(multiple.microphone()!=null && multiple.microphone().text.equals("点击录音"),"scope start to correct card");
        TrainingPage ambiguous=page(frame("重录","0分",false,true));
        expect(ambiguous.cards.current==null && ambiguous.microphone()==null,"ambiguous controls fail closed");
        TrainingPage alias=page(frame("点击重新录音","0分",false,false));
        expect(alias.microphone()!=null && alias.scored(),"redo alias");
        TrainingPage passing=page(frame("重录","82分",false,false));
        TrainingScore score=new TrainingScore(90);
        expect(score.step2Pass(passing.state.score) && score.belowStep2("0"),"preserve 80-point Step2 policy");
        expect(!score.step2Pass("0") && !score.step2Pass(""),"no pass from zero or missing score");
        String key="STEP_2|"+FIRST;
        score.observeExisting(key,"0");
        score.observeExisting(key,"0");
        expect(score.attempts(key)==1,"same old result only counted once");

        Step2RetryGuard gate=new Step2RetryGuard();
        expect(gate.opening(FIRST),"open initial card");
        expect(gate.begin(FIRST),"start retake");
        expect(!gate.begin(FIRST) && !gate.opening(FIRST),"no second open or retake while in flight");
        expect(!gate.confirmsResult(FIRST),"old zero without recording is not new score");
        gate.recording(FIRST);
        expect(gate.confirmsResult(FIRST),"actual recording may produce same zero");
        expect(!gate.confirmsResult(FIRST),"duplicate score callback rejected");
        expect(score.record(key)==2 && score.belowStep2("0"),"second zero remains low");
        expect(gate.begin(FIRST),"another bounded retake");
        gate.recording(FIRST);
        expect(gate.confirmsResult(FIRST),"third confirmed score");
        expect(score.record(key)==3 && !score.step2Pass("0"),"exhausted low score must not pass");
        Step2RetryGuard failed=new Step2RetryGuard();
        for(int i=0;i<3;i++) expect(failed.opening(FIRST),"open attempt "+i);
        expect(!failed.mayOpen(FIRST) && !failed.opening(FIRST),"collapse/open loop stops after three");
        expect(failed.mayOpen(SECOND),"different card has independent budget");
        System.out.println("Step2RetryCheck PASS ("+checks+" checks)");
    }
}
