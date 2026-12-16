package dev.campuspocket.app;

import android.os.Handler;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/** Step 3 新题型变体：听录音复述句子（只有英文提示词，没有中文翻译）离线流程检查。 */
public final class RepeatHintsCheck {
    private static final String PACKAGE = "cn.unipus.cloud";

    public static void main(String[] args) {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        String passageSentence = "Teachers are not just correcting errors; they are helping us see where further improvement is possible.";
        try {
            java.lang.reflect.Field passage = USpeakingTraining.class.getDeclaredField("passageSentences");
            passage.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Set<String> sentences = (java.util.Set<String>) passage.get(run);
            sentences.add(passageSentence);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("无法注入 Step2 课文句子", error);
        }
        service.current = page(1, false, false);
        service.afterMicStart = () -> service.current = page(1, true, false);
        service.afterMicStop = () -> service.current = page(1, false, true);
        int[] next = {0};
        service.targets = label -> {
            if (label.equals("下一题")) {
                next[0]++;
                if (next[0] == 1) service.current = page(2, false, false);
            }
        };
        try {
            run.start();
            ui.until(25_000);
            check(next[0] >= 1, "应点击下一题进入第 2 题");
            check(TrainingModel.repeatSentenceHintsInput != null
                    && TrainingModel.repeatSentenceHintsInput.equals("correcting errors\nfurther improvement"),
                    "提示词应传给模型：" + TrainingModel.repeatSentenceHintsInput);
            check(passageSentence.equals(TrainingModel.repeatSentenceHintsPassage),
                    "应把 Step2 原句上下文传给模型");
            check(!service.spoken.isEmpty() && service.spoken.get(0).equals(passageSentence),
                    "只朗读 Step2 的原句，不得造句：" + service.spoken);
            check(service.played >= 1, "应朗读生成的整句");
            check(service.micOpens >= 1, "应点击录音");
            System.out.println("PASS: Step3 英文提示词复述题识别、模型提示词、朗读、录音、出分并进入下一题");
        } finally {
            TrainingModel.repeatSentenceHintsInput = null;
            TrainingModel.repeatSentenceHintsPassage = null;
        }
    }

    private static CampusService.Capture page(int question, boolean recording, boolean scored) {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "范例学习", 50, 35, 700, 80, 0));
        lines.add(line(2, "Step 3", 50, 150, 200, 190, 1));
        lines.add(line(3, "听录音，完整、准确地复述句子并录音。可参考提示词作答。", 50, 200, 700, 280, 2));
        lines.add(line(4, "第 " + question + " / 3 题", 50, 300, 300, 360, 3));
        lines.add(line(5, "correcting errors", 50, 420, 500, 470, 4));
        lines.add(line(6, "further improvement", 50, 490, 600, 540, 4));
        lines.add(line(7, recording ? "停止录音" : "点击录音", 200, 700, 500, 760, 5));
        if (scored) lines.add(line(8, "得分：96", 50, 600, 300, 650, 5));
        lines.add(line(9, "下一题", 500, 300, 650, 360, 3));
        return new CampusService.Capture(lines);
    }

    private static PageModel.Line line(int id, String text, int left, int top, int right, int bottom, int parent) {
        return new PageModel.Line(id, text, true, false, false, false, false, true,
                new PageModel.Bounds(left, top, right, bottom), parent);
    }

    private static void check(boolean passed, String reason) {
        if (!passed) throw new AssertionError(reason);
    }
}
