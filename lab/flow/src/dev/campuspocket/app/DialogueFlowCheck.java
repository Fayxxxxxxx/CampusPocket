package dev.campuspocket.app;

import android.os.Handler;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

public final class DialogueFlowCheck {
    private static final String PACKAGE = "cn.unipus.cloud";
    private static final String FIRST = "Where should our class go for the trip?";
    private static final String SECOND = "Why?";
    private static final String THIRD = "What should we take with us?";

    public static void main(String[] args) {
        ticklessNavigationAndThreeTurns();
        stepOneVideoSkipsBySwipe();
        watchdogReleasesAtOriginalPoint();
        absentCaptionPreservesTurn();
        voiceOnlyOpeningEnablesTextDisplay();
        voiceOnlyAlreadyOnDoesNotToggle();
        completeDialogueUsesEndIconFallback();
        freeReportAndTutorialOverlayRecognized();
        screenshotDialogueCompletesTenTurns();
        System.out.println("PASS: all offline dialogue scenarios completed");
    }

    private static void ticklessNavigationAndThreeTurns() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = capture("U口语", "自适应训练", "开始训练");
        int[] nextAttempts = {0};
        boolean[] freeReached = {false};
        service.failInitialGestures = 1;
        service.targets = label -> {
            switch (label) {
                case "开始训练":
                    service.current = capture("范例学习 待练习", "AI口语对话 未解锁", "自由表达 未解锁");
                    break;
                case "范例学习 待练习":
                    service.current = stepOne();
                    break;
                case "下一步":
                    switch (page(service).kind) {
                        case STEP_1: service.current = stepTwo("点击录音", ""); return;
                        case STEP_2: service.current = stepThree("点击录音", ""); return;
                        default: break;
                    }
                    if (++nextAttempts[0] < 2) return;
                    service.current = chat(-1, FIRST, false, true);
                    service.media = true; // A different app or sticky WebView signal.
                    break;
                case "结束对话":
                    service.current = report("AI口语对话报告", true);
                    break;
                case "继续下一节":
                    if (service.current.lines.get(0).text.equals("范例学习报告")) {
                        service.current = instructions();
                        return;
                    }
                    freeReached[0] = true;
                    service.current = free(false);
                    service.media = false;
                    break;
                case "提交范例学习":
                    service.current = report("范例学习报告", true);
                    break;
                case "提交录音":
                    service.current = report("自由表达报告", false);
                    break;
                default:
                    break;
            }
        };
        List<Long> sendsAt = new ArrayList<>();
        service.afterRelease = () -> {
            sendsAt.add(SystemClock.clock);
            switch (service.releaseCallbacks) {
                case 1:
                    service.current = chat(-1, FIRST, true, true);
                    ui.postDelayed(() -> service.current = chat(-1, SECOND, true, false), 19000);
                    break;
                case 2:
                    service.current = chat(-1, SECOND, true, false);
                    ui.postDelayed(() -> service.current = chat(2, THIRD, false, false), 1200);
                    break;
                case 3:
                    ui.postDelayed(() -> service.current = chat(3, THIRD, true, false), 900);
                    break;
                default:
                    throw new AssertionError("Unexpected duplicate send");
            }
        };
        service.afterMicStart = () -> {
            service.current = switch (page(service).kind) {
                case STEP_2 -> stepTwo("停止录音", "");
                case STEP_3 -> stepThree("停止录音", "");
                default -> free(true);
            };
        };
        service.afterMicStop = () -> {
            service.current = switch (page(service).kind) {
                case STEP_2 -> stepTwo("重录", "96分");
                case STEP_3 -> stepThree("重录", "得分：96");
                default -> capture("自由表达", "Describe a plan for a class trip.", "本次已保存", "提交录音");
            };
        };
        run.start();
        ui.until(138_000);
        if (sendsAt.size() != 3 || !freeReached[0] || !monitor.finished) {
            System.out.println(String.join("\n", monitor.events));
            throw new AssertionError("Expected 3 sends and report-to-free, got " + sendsAt + " / " + monitor.status);
        }
        check(nextAttempts[0] == 2, "Navigation must retry even when no page event arrives");
        check(sendsAt.get(1) - sendsAt.get(0) >= 19000, "Do not respond before AI's next caption");
        check(service.cancelCallbacks == 0, "Successful sends must not swipe up");
        check(service.played == 6 && service.micStops == 3, "Expected follow, cloze, three dialogue and free-expression takes");
        check(monitor.events.stream().anyMatch(s -> s.contains("record_gesture_cancelled reacquire")),
                "Expected cancellation recovery");
        check(monitor.status.contains("自由表达结果"), "Expected final report");
        System.out.println("PASS: Home → menu → example Step 1/2/3 → report → task card → dialogue → free expression; no page events; "
                + "ignored click, sticky audio flag, rejected hold, 3 turns (2 with no count), slow AI reply");
        System.out.println("      Dialogue sends at virtual ms " + sendsAt);
    }

    private static void stepOneVideoSkipsBySwipe() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = capture("范例学习", "Step 1", "Step 2", "Step 3",
                "看视频，学习介绍你最喜欢的电子设备。", "下一步");
        service.stepOneSwipe = next -> {
            if (!next) return false;
            service.current = stepTwo("点击录音", "");
            return true;
        };
        try {
            run.start();
            ui.until(16_000);
            check(page(service).kind == TrainingPage.Kind.STEP_2,
                    "Expected video Step 1 to be skipped to STEP_2, got " + page(service).kind);
            check(service.stepOneSwipes == 1, "Expected one next-step swipe, got " + service.stepOneSwipes);
            check(monitor.events.stream().anyMatch(s -> s.contains("step1_skip swipe_next|sent")),
                    "Expected step1 swipe diagnostic");
            System.out.println("PASS: video Step 1 recognized; horizontal swipe skips it directly to Step 2");
        } finally {
            run.finish("test cleanup");
        }
    }

    private static void watchdogReleasesAtOriginalPoint() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        CampusService service = new CampusService();
        service.dropTerminalCallback = true;
        PageModel.Bounds button = new PageModel.Bounds(30, 900, 690, 990);
        TrainingHold hold = new TrainingHold(service, ui, 12, button, 350,
                () -> { throw new AssertionError("Watchdog should end original gesture"); });
        check(hold.start(), "Started hold");
        ui.postDelayed(() -> {
            check(hold.releaseToSend(), "Queued original-point release");
            hold.cancel();
            hold.releaseToSend();
        }, 100);
        ui.until(13_000);
        check(hold.sendAcknowledged() && service.terminalDispatches == 1
                && service.releaseCallbacks == 1 && service.cancelCallbacks == 0,
                "Missing callback must still release in place once after done");
        System.out.println("PASS: lost continuation callback and late cancellation still release at the original point once");
    }

    private static void absentCaptionPreservesTurn() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = chat(-1, "", false, false);
        service.targets = label -> {
            if (label.equals("结束对话") || label.equals("BACK"))
                throw new AssertionError("Cannot leave a dialogue before the required turns");
        };
        run.start();
        ui.until(70_000);
        if (service.played != 0 || !monitor.finished || !monitor.status.contains("已保留当前话轮")) {
            System.out.println(String.join("\n", monitor.events));
            throw new AssertionError("Expected current round to be preserved without fabricated spoken content: " + monitor.status);
        }
        check(monitor.events.stream().anyMatch(s -> s.contains("chat_recovery refresh")), "Expected refresh");
        System.out.println("PASS: no caption, local recovery is bounded and the current incomplete dialogue is preserved");
    }

    private static void voiceOnlyOpeningEnablesTextDisplay() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = chat(0, "", false, true);
        check(page(service).aiVoiceOnly && page(service).latestReply.isEmpty(),
                "Expected a voice-only opening without a caption");
        service.dialogueTextSwitch = Boolean.FALSE;
        int[] gearTaps = {0};
        String[] seen = {""};
        service.blankTap = () -> {
            if (gearTaps[0] == 0) {
                gearTaps[0]++;
                service.current = dialogueSettings();
            }
        };
        service.targets = label -> {
            String key = label.replace(" ", "").replace("\u00a0", "");
            if (key.equals("确定")) service.current = chat(0, FIRST, false, true);
            else if (key.equals("取消")) throw new AssertionError("The switch is off: must enable it, not cancel");
        };
        TrainingModel.dialogueAnswer = input -> {
            seen[0] = input;
            return "I have seen couples argue about being late.";
        };
        try {
            run.start();
            ui.until(30_000);
            check(gearTaps[0] == 1, "Expected the dialogue settings dialog to open once");
            check(service.dialogueTextChecks >= 2, "Expected initial and post-toggle switch checks");
            check(service.dialogueTextToggles == 1, "Expected one switch toggle");
            check(seen[0].endsWith(FIRST), "Expected the revealed caption to drive the reply: " + seen[0]);
            check(monitor.events.stream().anyMatch(s -> s.contains("dialogue_text_setting open")),
                    "Expected an open diagnostic");
            check(monitor.events.stream().anyMatch(s -> s.contains("dialogue_text_setting toggle")),
                    "Expected a toggle diagnostic");
            check(monitor.events.stream().anyMatch(s -> s.contains("dialogue_text_setting done|confirm=true")),
                    "Expected the dialog to be confirmed and closed");
            System.out.println("PASS: voice-only opening enables U校园 text display, verifies the switch and resumes the turn");
        } finally {
            TrainingModel.dialogueAnswer = text -> null;
            run.finish("test cleanup");
        }
    }

    private static void voiceOnlyAlreadyOnDoesNotToggle() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = chat(0, "", false, true);
        service.dialogueTextSwitch = Boolean.TRUE;
        int[] gearTaps = {0}, cancels = {0};
        service.blankTap = () -> {
            if (gearTaps[0] == 0) {
                gearTaps[0]++;
                service.current = dialogueSettings();
            }
        };
        service.targets = label -> {
            String key = label.replace(" ", "").replace("\u00a0", "");
            if (key.equals("确定")) throw new AssertionError("Already-on switch must not be confirmed or changed");
            if (key.equals("取消")) {
                cancels[0]++;
                service.current = chat(0, "", false, true);
            }
        };
        try {
            run.start();
            ui.until(70_000);
            check(gearTaps[0] == 1, "Expected one settings dialog");
            check(service.dialogueTextChecks == 1, "Already-on switch must be checked once");
            check(service.dialogueTextToggles == 0, "Already-on switch must not be dragged");
            check(cancels[0] == 1, "Expected cancel to close the unchanged dialog");
            check(monitor.finished && monitor.status.contains("已保留当前话轮"),
                    "Expected the original bounded recovery after verifying the switch is on");
            System.out.println("PASS: already-on text display is left untouched and the original recovery still bounds the turn");
        } finally {
            run.finish("test cleanup");
        }
    }

    private static void completeDialogueUsesEndIconFallback() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        service.current = chatWithoutEnd(10);
        int[] endTaps = {0}, ratings = {0};
        service.blankTap = () -> {
            if (endTaps[0] == 0) {
                endTaps[0]++;
                service.current = dialogueRatingPage();
            }
        };
        service.targets = label -> {
            if (label.equals("还不错")) {
                ratings[0]++;
                service.current = report("AI口语对话报告", true);
            } else if (label.equals("有待改进")) {
                throw new AssertionError("Expected the positive rating");
            } else if (label.equals("结束对话")) {
                throw new AssertionError("Must tap the unlabeled end icon, not a text button");
            }
        };
        try {
            run.start();
            ui.until(20_000);
            check(endTaps[0] == 1, "Expected one coordinate tap on the unlabeled end icon");
            check(ratings[0] == 1, "Expected the rating dialog after ending the dialogue");
            check(monitor.events.stream().anyMatch(s -> s.contains("dialogue_end_fallback icon")),
                    "Expected the end-icon fallback diagnostic");
            check(monitor.events.stream().anyMatch(s -> s.contains("dialogue_rating 还不错")),
                    "Expected the rating to be confirmed");
            check(!monitor.events.stream().anyMatch(s -> s.contains("U校园还未显示对话报告")),
                    "Must not wait for a clickable end node that does not exist");
            System.out.println("PASS: unlabeled end-dialogue icon is tapped by header geometry and the rating flow continues");
        } finally {
            TrainingModel.dialogueAnswer = text -> null;
            run.finish("test cleanup");
        }
    }

    private static void freeReportAndTutorialOverlayRecognized() {
        CampusService.Capture report = freeReport();
        TrainingPage parsed = new TrainingPage(report.coursePage(), report.lines, true);
        check(parsed.kind == TrainingPage.Kind.REPORT, "Image-titled free report must be REPORT");
        check(parsed.isFreeReport(), "Image-titled free report must count as a free report");
        check("88".equals(parsed.reportScore()), "Split 88 + 分 nodes must read as score 88");
        CampusService.Capture tutorial = capture("范例学习", "Step 1", "下一步", "操作引导");
        TrainingPage tut = new TrainingPage(tutorial.coursePage(), tutorial.lines, true);
        check(tut.tutorialVisible() && tut.kind == TrainingPage.Kind.INSTRUCTIONS,
                "Tutorial overlay image must be recognized as INSTRUCTIONS");
        System.out.println("PASS: image-titled free report (88分) and 操作引导 image overlay are recognized");
    }

    private static final String[] PROMPTS = {
        "Let’s talk about healthy romantic relationships. What do you think matters, such as trust, respect, or good communication?",
        "Why?",
        "How do you build trust over time?",
        "How can partners handle disagreements respectfully?",
        "Can you give an example of good listening?",
        "What is a healthy boundary in a relationship?",
        "What does being honest look like in everyday life?",
        "How can people support each other while staying independent?",
        "How would you repair a misunderstanding?",
        "Which habit matters most to you?"
    };

    private static final String[] ANSWERS = {
        "Trust matters because it helps people speak honestly and solve problems together.",
        "Because respect makes both people feel safe enough to share how they feel.",
        "Keep small promises and be honest when plans change.",
        "Take a pause, then explain your feelings without blaming the other person.",
        "Let your partner finish, then check that you understood what they meant.",
        "A healthy boundary is being able to ask for some time alone.",
        "You can admit a mistake instead of trying to hide it.",
        "Encourage each other to keep friendships and make time for personal interests.",
        "Describe what you heard, ask what they meant, and apologize if needed.",
        "Listening carefully matters most because it makes trust and respect easier."
    };

    private static void screenshotDialogueCompletesTenTurns() {
        SystemClock.clock = 10_000;
        Handler ui = new Handler();
        ModelClient.ui = ui;
        CampusService service = new CampusService();
        USpeakingMonitor monitor = new USpeakingMonitor(service);
        USpeakingTraining run = new USpeakingTraining(service, ui, monitor, new Store(), PACKAGE);
        long[] partnerFinished = new long[PROMPTS.length];
        int[] modelCalls = {0};
        boolean[] preparedDuringGap = {false};
        boolean[] reportReached = {false};
        service.failInitialGestures = 1;

        TrainingModel.dialogueAnswer = input -> {
            int prompt = modelCalls[0]++;
            check(prompt < PROMPTS.length && input.endsWith(PROMPTS[prompt]),
                    "Expected current AI transcript for " + prompt + ", got: " + input);
            if (prompt == 0) service.gapUntil = service.currentTime() + 350;
            return ANSWERS[prompt];
        };
        TrainingAudio.beforeReady = source -> {
            if (!preparedDuringGap[0]) {
                preparedDuringGap[0] = true;
                source.gapUntil = source.currentTime() + 400;
            }
        };

        java.util.function.IntConsumer showPrompt = index -> {
            service.current = screenshotChat(index, false, index == 1, index > 0);
            service.media = index == 1;
            long duration = index == 0 ? 9000 : index == 1 ? 12400 : 2000;
            partnerFinished[index] = service.currentTime() + duration;
            if (index == 1) ui.postDelayed(() -> {
                service.media = false;
                service.current = screenshotChat(index, false, false, true);
            }, duration);
        };
        service.beforeHold = () -> {
            int round = service.releaseCallbacks;
            check(round < partnerFinished.length, "An extra hold would create a round after 10/10");
            check(service.currentTime() >= partnerFinished[round],
                    "Round " + (round + 1) + " opened the microphone while the other AI was reading");
        };
        service.afterRelease = () -> {
            int sent = service.releaseCallbacks;
            check(sent <= PROMPTS.length, "No duplicate send after the tenth turn");
            check(service.spoken.size() == sent && service.spoken.get(sent - 1).equals(ANSWERS[sent - 1]),
                    "Round " + sent + " played text from another turn");
            service.current = screenshotChat(sent - 1, false, false, true);
            if (sent < PROMPTS.length) ui.postDelayed(() -> showPrompt.accept(sent), sent == 2 ? 19000 : 1200);
            else ui.postDelayed(() -> service.current = screenshotChat(sent, true, false, true), 1000);
        };
        service.targets = label -> {
            if (label.equals("结束对话按钮")) {
                check(service.releaseCallbacks == 10 && page(service).state.turns == 10,
                        "Report action requires ten sends confirmed by the course");
                reportReached[0] = true;
                service.current = report("AI口语对话报告", true);
            } else if (label.equals("继续下一节")) {
                service.current = report("自由表达报告", false);
            }
        };

        try {
            showPrompt.accept(0);
            check(page(service).state.turns == 0 && page(service).state.turnLimit == 10, "Read split counter 0/10");
            check(page(service).clipDuration == 9 && page(service).latestReply.equals(PROMPTS[0]),
                    "Read full four-line caption and 9-second clip");
            run.start();
            ui.until(260_000);
            if (!monitor.finished || !reportReached[0] || service.releaseCallbacks != 10) {
                System.out.println(String.join("\n", monitor.events));
                throw new AssertionError("Expected ten distinct replies and the report: " + monitor.status);
            }
            check(modelCalls[0] == 10, "Expect exactly one accepted reply generation per prompt");
            check(service.cancelCallbacks == 0, "All sends lift in place");
            System.out.println("PASS: screenshot-shaped 0/10, 9-second clip without playback flag, four caption fragments, "
                    + "brief missing windows, late AI playback, and ten distinct answers with the report at 10/10");
        } finally {
            TrainingModel.dialogueAnswer = text -> null;
            TrainingAudio.beforeReady = source -> {};
        }
    }

    private static CampusService.Capture screenshotChat(int index, boolean finalPage, boolean pagePlaying, boolean outgoing) {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "AI口语对话", 112, 142, 337, 203, 11));
        lines.add(line(2, "对话由AI生成，请甄别后使用 话轮数：", 184, 343, 701, 377, 12));
        lines.add(line(3, String.valueOf(index), 704, 343, 722, 377, 12));
        lines.add(line(4, "/", 724, 343, 733, 377, 12));
        lines.add(line(5, "10", 734, 343, 762, 377, 12));
        lines.add(line(6, index == 0 ? "9′" : index == 1 ? "7′" : "2′", 237, 475, 273, 517, 13));
        if (index == 0) {
            lines.add(line(7, "Let’s talk about healthy romantic", 186, 601, 735, 645, 14));
            lines.add(line(8, "relationships. What do you think", 184, 662, 730, 706, 15));
            lines.add(line(9, "matters, such as trust, respect, or", 185, 722, 730, 766, 16));
            lines.add(line(10, "good communication?", 184, 782, 640, 826, 17));
        } else if (!finalPage) lines.add(line(11, PROMPTS[index], 186, 601, 745, 687, 14));
        if (outgoing) lines.add(line(12, "4′", 747, 900, 838, 944, 18));
        if (pagePlaying) lines.add(line(13, "正在播放", 168, 450, 221, 480, 13));
        lines.add(line(14, "按住说话按钮", 40, 1787, 905, 1928, 20));
        lines.add(line(15, "按住说话", 358, 1834, 595, 1880, 20));
        lines.add(line(16, "结束对话按钮", 40, 143, 95, 196, 22));
        return new CampusService.Capture(lines);
    }

    private static TrainingPage page(CampusService service) {
        return new TrainingPage(service.current.coursePage(), service.current.lines, true);
    }

    private static CampusService.Capture stepOne() {
        return capture("范例学习", "Step 1", "听音频，学习范例", "播放音频", "下一步");
    }

    private static CampusService.Capture stepTwo(String control, String grade) {
        return new CampusService.Capture(List.of(line(1, "范例学习", 100, 0, 280, 35, 1),
                line(2, "Step 2", 100, 35, 190, 64, 1),
                line(3, "跟读以下句子。", 20, 80, 190, 120, 3),
                line(4, "Please tell me how you prepare for a presentation.", 20, 140, 290, 220, 4),
                line(5, grade, 310, 140, 365, 220, 4),
                line(6, control, 130, 315, 240, 350, 4),
                line(7, "下一步", 40, 940, 680, 1000, 7)));
    }

    private static CampusService.Capture stepThree(String control, String grade) {
        return capture("范例学习", "Step 3", "第1/1题", "从下列表达中选择合适表达填空，朗读完整句子并录音",
                "write the report or close the window", "Please ___ now.", control, grade, "提交范例学习");
    }

    private static CampusService.Capture instructions() {
        return capture("阅读任务卡", "Talk about where your class should go for a trip.", "下一步");
    }

    private static CampusService.Capture report(String title, boolean next) {
        return next ? capture(title, "综合得分：96", "继续下一节") : capture(title, "综合得分：96");
    }

    private static CampusService.Capture free(boolean recording) {
        return capture("自由表达", "Describe a plan for a class trip.",
                recording ? "正在录制" : "点击录音", recording ? "停止录音" : "录音");
    }

    private static CampusService.Capture dialogueSettings() {
        return capture("对话设置", "文本显示：", "开启后，AI对话内容将显示文本", "取 消", "确 定");
    }

    private static CampusService.Capture freeReport() {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "返回", 52, 169, 165, 282, 1));
        lines.add(line(2, "本次得分", 113, 627, 1166, 679, 2));
        lines.add(line(3, "88", 572, 786, 663, 874, 2));
        lines.add(line(4, "分", 663, 812, 705, 867, 2));
        lines.add(line(5, "总分", 604, 877, 676, 913, 2));
        lines.add(line(6, "语音语调", 113, 1118, 305, 1176, 2));
        lines.add(line(7, "语法词汇", 113, 1215, 305, 1274, 2));
        lines.add(line(8, "流利度", 113, 1316, 305, 1374, 2));
        lines.add(line(9, "分享", 52, 2434, 383, 2629, 2));
        lines.add(line(10, "查看AI润色", 448, 2434, 1228, 2629, 2));
        return new CampusService.Capture(lines);
    }

    private static CampusService.Capture chatWithoutEnd(int turn) {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "AI口语对话", 18, 35, 240, 80, 1));
        lines.add(line(2, "话轮数：" + turn + "/10", 290, 112, 600, 150, 1));
        lines.add(line(3, FIRST, 70, 285, 480, 365, 4));
        lines.add(line(4, "按住说话", 30, 900, 690, 990, 6));
        return new CampusService.Capture(lines);
    }

    private static CampusService.Capture dialogueRatingPage() {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "AI口语对话", 18, 35, 240, 80, 1));
        lines.add(line(2, "话轮数：10/10", 290, 112, 600, 150, 1));
        lines.add(line(3, "按住说话", 30, 900, 690, 990, 6));
        lines.add(line(4, "你认为 AI 表现如何", 100, 210, 500, 260, 7));
        lines.add(line(5, "还不错", 100, 320, 300, 380, 7));
        lines.add(line(6, "有待改进", 350, 320, 550, 380, 7));
        return new CampusService.Capture(lines);
    }

    private static CampusService.Capture chat(int turn, String reply, boolean own, boolean clip) {
        List<PageModel.Line> lines = new ArrayList<>();
        lines.add(line(1, "AI口语对话", 18, 35, 240, 80, 1));
        if (turn >= 0) lines.add(line(2, "话轮数：" + turn + "/3", 290, 112, 600, 150, 1));
        if (clip) lines.add(line(3, "6′", 75, 211, 180, 260, 3));
        if (!reply.isEmpty()) lines.add(line(4, reply, 70, 285, 480, 365, 4));
        if (own) lines.add(line(5, "4′", 570, 470, 690, 534, 5));
        lines.add(line(6, "按住说话", 30, 900, 690, 990, 6));
        lines.add(line(7, "结束对话", 530, 35, 690, 80, 7));
        return new CampusService.Capture(lines);
    }

    private static CampusService.Capture capture(String... labels) {
        List<PageModel.Line> lines = new ArrayList<>();
        for (int index = 0; index < labels.length; index++) {
            int top = index * 115 + 35;
            lines.add(line(index + 1, labels[index], 50, top, 700, top + 80, index));
        }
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
