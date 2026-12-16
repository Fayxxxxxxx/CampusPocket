package dev.campuspocket.app;

import java.util.*;

/** 题型边界由录屏中可见文字重建，不作为真实设备采样。 */
final class Step2RoutingCheck {
    private static PageModel.Line row(int y, String s) {
        return new PageModel.Line(y, s, true, false, false, false, false, true,
                new PageModel.Bounds(20,y,650,y+34),y,true);
    }
    private static TrainingPage page(String... text) {
        List<PageModel.Line> v=new ArrayList<>();
        int y=10;
        for(String s:text) {v.add(row(y,s));y+=65;}
        return new TrainingPage(CoursePage.read(PageModel.read(v,false),v),v,false);
    }
    private static PageModel.Line span(int id,String s,int left,int top,int right) {
        return new PageModel.Line(id,s,true,false,false,false,false,true,
                new PageModel.Bounds(left,top,right,top+35),40,true);
    }
    private static PageModel.Line frag(int id,int parent,String s,int left,int top,int right,int bottom) {
        return new PageModel.Line(id,s,true,false,false,false,false,true,
                new PageModel.Bounds(left,top,right,bottom),parent);
    }
    private static void check(boolean passed,String label) {
        if(!passed) throw new AssertionError(label);
    }
    public static void main(String[] args) {
        TrainingPage cards=page("范例学习","Step 1","Step 2","Step 3","下一步","跟读以下句子。",
                "My hobby is having a conversation with your friend.","点击录音","She likes running.");
        check(cards.kind==TrainingPage.Kind.STEP_2 && !cards.taskCard,"跟读中的日常单词不能被当作任务卡");
        TrainingPage task=page("阅读任务卡","Talk with your friend about school.","下一步");
        check(task.kind==TrainingPage.Kind.INSTRUCTIONS&&task.taskCard,"真实任务卡可以打开");
        String phrase="Teachers may bring more real cases into class and ________ (推荐合适的实习) or practical projects.";
        TrainingPage cloze=page("范例学习","Step 1","Step 2","Step 3","听音频，将中文译成英文，朗读完整句子并录音。",
                "第 1 / 3 题",phrase,"点击录音");
        check(cloze.kind==TrainingPage.Kind.STEP_3&&cloze.state.question==1,"翻译题识别");
        check(cloze.hasClozeContext(),"题干含中文提示");
        String spoken=TrainingPage.complete(phrase,"",Collections.singletonList("recommend suitable internships"));
        check(spoken.equals("Teachers may bring more real cases into class and recommend suitable internships or practical projects."),"不朗读中文释义");
        TrainingPage last=page("范例学习","Step 3","第 3 / 3 题","I wish to become more ________（自信、善于交际、思想开放）.","AI评分","78分","重录");
        check(last.scored()&&last.state.score.equals("78")&&last.microphone()!=null,"末题识别重录和 78 分");
        check(new TrainingScore(90,85).step2Pass("85") && !new TrainingScore(90,85).step2Pass("84.9"),"独立目标分");
        List<PageModel.Line> split = new ArrayList<>(Arrays.asList(row(5,"范例学习"),row(50,"跟读以下句子。"),
                span(12,"So",20,115,57),span(12,"it’s my",66,115,185),span(12,"turn.",196,115,284),
                row(224,"重录"),span(19,"This is a new card.",20,290,450)));
        TrainingPage composite = new TrainingPage(CoursePage.read(PageModel.read(split,false),split),split,false);
        check(composite.kind==TrainingPage.Kind.STEP_2, "没有步骤条时用明确跟读要求识别");
        check(composite.cards.sentences.size()==2 && composite.identity().equals("So it’s my turn."),"按字色拆分的英文");
        List<PageModel.Line> different=List.of(row(5,"范例学习"),row(50,"跟读以下句子。"),
                span(12,"First example",20,100,205),span(13,"Second example",20,145,305));
        check(SpeakingCards.read(different).sentences.size()==2,"不同卡片禁止合并");
        List<PageModel.Line> wrapped=List.of(row(5,"范例学习"),row(50,"跟读以下句子。"),
                span(12,"I study cross-border e-",20,100,370),span(12,"commerce in college.",20,145,305));
        check(SpeakingCards.read(wrapped).sentences.get(0).text.equals("I study cross-border e-commerce in college."),
                "换行不应拆开带连字符的单词");
        List<PageModel.Line> words=List.of(row(5,"范例学习"),row(48,"跟读以下句子。"),
                span(12,"I play",20,100,140),span(12,"tennis.",147,100,260),row(170,"Play"),row(240,"Next step"));
        SpeakingCards parsed = SpeakingCards.read(words);
        check(parsed.sentences.size()==1 && parsed.sentences.get(0).text.equals("I play tennis."),"按钮名必须精确匹配");
        TrainingPage hints=page("范例学习","Step 1","Step 2","Step 3",
                "听录音，完整、准确地复述句子并录音。可参考提示词作答。","第 1 / 3 题",
                "correcting errors","further improvement","点击录音","下一题");
        check(hints.kind==TrainingPage.Kind.STEP_3&&hints.repeatSentence&&hints.repeatHints,"英文提示词复述题识别");
        check(hints.hintWords.equals("correcting errors\nfurther improvement"),"提示词提取");
        List<String> found=TrainingPage.hintCandidates(
                "Teachers are not just correcting errors; they are helping us see where further improvement is possible.\nAnother sentence here.",
                "correcting errors\nfurther improvement");
        check(found.size()==1&&found.get(0).startsWith("Teachers are not just correcting errors"),"提示词唯一匹配原句");
        check(TrainingPage.hintCandidates("Some other sentence.","correcting errors").isEmpty(),"找不到原句时不得造句");
        check(TrainingPage.hintCandidates("Teachers correcting errors now.\nAnother correcting errors line.",
                "correcting errors").size()==2,"多句匹配留给模型选择");
        List<PageModel.Line> backLine=new ArrayList<>(Arrays.asList(row(5,"范例学习"),row(50,"跟读以下句子。"),
                frag(7,9,"Back",120,497,234,562),frag(7,9,"at school, our club held a",243,497,828,562),
                frag(7,9,"hanfu",825,497,975,562),frag(7,9,"fashion",120,572,292,637),frag(7,9,"show.",299,572,435,637)));
        SpeakingCards backCards=SpeakingCards.read(backLine);
        check(backCards.sentences.size()==1&&backCards.sentences.get(0).text.equals(
                "Back at school, our club held a hanfu fashion show."),"句首 Back 是句子片段时不能被当界面按钮过滤");
        PageModel.Bounds view=new PageModel.Bounds(0,40,900,800);
        check(!Step2Traversal.fullyVisible(frag(7,9,"Also, putting on hanfu is like stepping",120,730,900,798),view),
                "视口底边截断的半句不算完整可见");
        check(Step2Traversal.fullyVisible(frag(7,9,"Also, putting on hanfu is like stepping into a new world.",120,730,900,798),view),
                "完整句子正常可见");
        System.out.println("PASS Step2RoutingCheck (20 checks)");
    }
}
