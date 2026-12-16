package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class Step2OpenGateCheck {
    private static final String FIRST = "You know, every Dragon Boat Festival, my family makes zongzi together, and that's definitely the best part of the holiday.";
    private static final String SECOND = "Grandma always soaks the leaves and rice ahead of time, and Dad teaches me how to wrap them tight so that the rice doesn't leak out.";
    private static final String THIRD = "I always mess up the corners, so he sits next to me to help, and we laugh at my ugly ones.";
    private static int checks;
    private static void expect(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
    private static PageModel.Line line(int id, String text, int left, int top, int right, int bottom, boolean clickable) {
        return new PageModel.Line(id,text,clickable,false,false,false,false,true,
                new PageModel.Bounds(left,top,right,bottom),12,clickable);
    }
    private static TrainingPage frame(boolean expanded, boolean duplicateSpan, boolean reflow) {
        int shift=expanded?210:0;
        String first=reflow?FIRST.replace("Festival, my","Festival,\nmy"):FIRST;
        List<PageModel.Line> lines=new ArrayList<>(Arrays.asList(
                line(0,"范例学习",380,130,565,190,false),
                line(0,"Step 1",34,255,294,291,false),
                line(0,"Step 2",336,255,596,291,false),
                line(0,"Step 3",638,255,899,291,false),
                line(0,"跟读以下句子。",170,360,395,410,false),
                line(1,first,88,524,686,727,true),
                line(0,"0分",760,535,840,605,false),
                line(2,SECOND,88,870+shift,704,1070+shift,true),
                line(3,THIRD,88,1212+shift,715,1370+shift,true),
                line(0,"99分",760,1230+shift,840,1300+shift,false)));
        if (duplicateSpan) lines.add(line(1,"zongzi",530,570,639,600,false));
        if (expanded) lines.add(line(4,"重录",420,756,540,805,true));
        return new TrainingPage(CoursePage.read(PageModel.read(lines,false),lines),lines,true);
    }
    public static void main(String[] args) {
        TrainingPage folded=frame(false,true,false);
        expect(folded.kind==TrainingPage.Kind.STEP_2,"screenshot page kind");
        expect(folded.cards.sentences.size()==3,"nested italic node is not a fourth card");
        expect(folded.cards.current==null,"folded list");
        expect(folded.cards.visibleScore(THIRD).equals("99"),"other completed card keeps own score");
        expect(!folded.scored(),"collapsed 0 is not active score");
        TrainingPage expanded=frame(true,true,true);
        expect(expanded.cards.current!=null && FIRST.equals(expanded.identity()),"same card survives wrapping and nested span");
        expect(expanded.scored() && expanded.state.score.equals("0"),"actual zero with redo");
        expect(expanded.microphone()!=null && expanded.microphone().text.equals("重录"),"ready redo for same card");

        Step2OpenGate gate=new Step2OpenGate();
        gate.begin(FIRST,1000);
        expect(gate.inspect(1000,true,false,false)==Step2OpenGate.Move.TAP_ONCE,"initial header tap");
        gate.markAttempted();
        for (long at=1400;at<9000;at+=400) {
            expect(gate.inspect(at,true,false,false)==Step2OpenGate.Move.WAIT,"missing evidence cannot cause another tap");
        }
        expect(gate.inspect(9000,true,false,false)==Step2OpenGate.Move.TIMEOUT,"unobserved expansion times out");
        gate.begin(FIRST,10000);
        gate.markAttempted();
        expect(gate.inspect(11000,true,true,false)==Step2OpenGate.Move.WAIT,"expanded without mic");
        expect(gate.inspect(11400,true,false,false)==Step2OpenGate.Move.WAIT,"transient missing current cannot toggle");
        expect(gate.inspect(11800,true,true,true)==Step2OpenGate.Move.WAIT,"first ready sample");
        expect(gate.inspect(12200,true,true,true)==Step2OpenGate.Move.READY,"stable ready locks handoff");
        gate.begin(SECOND,20000);
        expect(gate.inspect(20000,true,true,true)==Step2OpenGate.Move.WAIT,"already expanded card not tapped");
        expect(gate.inspect(20200,true,false,false)==Step2OpenGate.Move.WAIT,"repaint must not collapse existing card");
        expect(gate.inspect(20600,true,true,true)==Step2OpenGate.Move.WAIT,"stability resets on repaint");
        expect(gate.inspect(21000,true,true,true)==Step2OpenGate.Move.READY,"recovered control");
        gate.clear();
        expect(gate.inspect(22000,true,false,false)==Step2OpenGate.Move.TIMEOUT,"cleared transaction cannot tap");
        System.out.println("Step2OpenGateCheck PASS ("+checks+" checks)");
    }
}
