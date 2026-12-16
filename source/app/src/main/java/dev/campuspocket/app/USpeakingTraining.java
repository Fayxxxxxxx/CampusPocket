package dev.campuspocket.app;

import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.os.Handler;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class USpeakingTraining implements TrainingAudio.Listener {
    static final long MIC_RETRY_MS = 1750;
    static final int MIC_ATTEMPTS = 3;
    private enum Phase { ROUTE, NAVIGATING, OPENING_CARD, SCROLLING, WAIT_NETWORK, GENERATING_REPLY, PREPARING_AUDIO, AUDIO_READY,
        WAIT_RECORD, SPEAKING, RECOVER_AUDIO, WAIT_STOP, WAIT_RESULT }

    private final CampusService service;
    private final Handler ui;
    private final USpeakingMonitor monitor;
    private final Store.Config config;
    private final TrainingAudio audio;
    private final DialogueProgress dialogueProgress = new DialogueProgress();
    private final String packageName;
    private final Set<String> timedOutScores = new LinkedHashSet<>();
    private final Set<String> unavailableRetests = new LinkedHashSet<>();
    private final TrainingScore scores;
    private final int minimumScore;
    private final boolean[] verifiedSections = new boolean[TrainingPage.SECTIONS.length];
    private final boolean[] reportRetested = new boolean[TrainingPage.SECTIONS.length];
    /** 录音没开时的自动重试轮次（不让用户手动处理）。 */
    private int recordRetryRounds;
    private final Runnable cycle = this::tick;
    private final TrainingStallGuard stallGuard = new TrainingStallGuard();
    private final TrainingSafety safety = new TrainingSafety();
    private String observedScope = "";
    private long unknownSince = -1;
    private boolean micFallbackPending;
    private long micFallbackUntil;

    private Phase phase = Phase.ROUTE;
    private Phase tracedPhase;
    private TrainingPage.Kind itemKind;
    private int chapter, itemWindow, itemTurn;
    private int completedSection = -1, reviewingSection = -1, retestNavigation = -1,
            itemQuestion, itemTotal, stopAttempts, startAttempts;
    private long deadline, recordAt, stableAt, routeSince, nextStopAttempt, navRetryAt, nextStartAttempt;
    private long scoreReadyAt, submitRetryAt, scheduledAt, nextCardCaptureAt, tracedAt;
    private boolean platformTimedOut, timeoutDismissed;
    private String cardTarget = "", targetText = "";
    private final Step2Traversal traversal = new Step2Traversal();
    private final Step2Checkpoint checkpoint;
    private long takeTicket;
    private String boundaryFrame = "";
    private final Set<String> resultRetries = new LinkedHashSet<>();
    private final Step2RetryGuard step2Retry = new Step2RetryGuard();
    private final Step2OpenGate step2Open = new Step2OpenGate();
    private final Step2Result step2Result = new Step2Result();
    private int cardWindow;
    private long openRetryAt;
    private long scoreSettleAt;
    private boolean sawTargetOpen, redoRequested;
    private long lostCardAt = -1;
    private String formerOwner = "", foldedLayout = "";
    private final Step2Scroll scroll = new Step2Scroll();
    private final Step2Sweep sweep = new Step2Sweep();
    private Predicate<TrainingPage> arrived;
    private Future<?> answerRequest;
    private Answer pendingAnswer;
    private Reply resolvedReply;
    private boolean networkRetried;
    private TrainingHold hold;
    private String item = "", previousScore = "", example = "", activeReply = "", lastAi = "";
    private String currentSpeech = "", lastState = "", navigationError = "", navLabel = "", navOrigin = "";
    private TrainingPage.Kind navKind;
    private int navWindow, navAttempts, followWindow = -1;
    /** 正在从报告/目录页连续点「返回」回 U听说 主页面。 */
    private boolean navHome;
    private boolean active = true, sawScoring, navConfirmed, ratingConfirmed, homeStarted, stopConfirmed, navCanBack;
    /** 一轮完成后返回主页面，自动点「开始训练/继续训练」进入下一轮。 */
    private boolean nextRoundPending;
    /** 本轮是否真的练过某个板块（不是只在目录里打勾）。 */
    private boolean roundPracticed;
    /** 自动开启的下一轮：尚未真正进入练习页，主页卡片可能还是上一轮话题的缓存。 */
    private boolean autoNextRound;
    /** 回到主页后发现卡片未刷新，正在等待 U校园 刷新出新话题后再点开始训练。 */
    private boolean awaitHomeRefresh;
    /** 上次点击主页开始训练按钮时，自适应训练卡片的文字签名。 */
    private String clickedHomeCardKey = "";
    private long homeRefreshDeadline;
    private int nextRoundEmptyHits;
    private String homeFinishMessage = "";
    private int submitAttempts;
    private CampusService.Capture lastCapture;
    private TrainingPage lastPage;
    private boolean seekingFirst = true, foundBottom;
    private int scrollDirection, scrollTicket;
    private Boolean scrollDelivered;
    /** Step 1 直接跳过：0=未尝试，1=已横滑（下一题方向），2=已试反向，3=改用「下一步」。 */
    private int step1SkipAttempt;
    private long step1SkipUntil;
    /** 本轮已自动恢复过的句序；同一句只自动恢复一次，防止反复中断后无限续录。 */
    private final Set<String> pendingRecovered = new LinkedHashSet<>();
    /** 本轮 Step2 读过的课文句子：Step3 英文提示词复述题用它还原完整句子。 */
    private final Set<String> passageSentences = new LinkedHashSet<>();
    private String scrollBefore = "";
    private String markerKey = "";
    private boolean awaitingMarkers;
    private long markerDeadline, markersRequestedAt;
    private TrainingMarkers.Status[] observedMarkers;
    private int markerRetries;
    private int aiCountAtSend, outgoingBeforeSend, lastSentAiCount, markerEpoch, replyGeneration;
    private String conversationTask = "", lastExchange = "";
    private boolean findingHold, findingTaskNext;
    private String taskCardFallbackKey = "", tutorialProbeKey = "", tutorialFallbackKey = "";
    private long tutorialQuietUntil;
    private boolean findingTutorial;
    private long tutorialRequestUntil, taskNextRequestUntil, holdRequestUntil;
    private boolean audioRetried;
    private boolean modelReplyFailed;
    /** 本轮是否产生了已验证进展，供自动续跑熔断使用。 */
    private boolean verifiedProgress;
    /** 本轮结束是否禁止自动重启。 */
    private boolean restartForbidden;
    private long chatSentAt = -1, holdBeganAt;
    private boolean chatSendRetried, outgoingObserved, dialogueInterrupted;
    private boolean recoveryHasAudio;
    private String chatRecoveryPrompt = "";
    private long nextDialogueRecovery;
    private int dialogueRecoveryMoves;
    /** AI 对话「文本显示」开关自动处理：0=未处理，1=已点齿轮等弹窗，2=查初始开关，3=拖开开关，4=复查开关，5=待关闭弹窗，6=等弹窗落定。 */
    private int dialogueTextFixStep;
    private boolean dialogueTextFixTried, dialogueTextFixBusy, dialogueTextFixConfirm;
    private long dialogueTextFixAt, dialogueTextFixDeadline;
    private int dialogueTextFixCloseTries;

    USpeakingTraining(CampusService service, Handler ui, USpeakingMonitor monitor, Store store, String packageName) {
        this.service = service;
        this.ui = ui;
        this.monitor = monitor;
        this.packageName = packageName;
        config = store.config();
        checkpoint = new Step2Checkpoint(store, packageName);
        minimumScore = store.trainingMinimum();
        scores = new TrainingScore(minimumScore, store.step2Minimum());
        audio = new TrainingAudio(service, ui, store.trainingSpeed(), store.voice(), this);
    }

    private boolean step2Only;
    private boolean onlyFollowDone;

    void start() { start(false); }

    void start(boolean onlyFollow) {
        start(onlyFollow, false);
    }

    /** autoContinue：监督器自动重启的续跑实例（主页卡片可能还是上一轮话题的缓存）。 */
    void start(boolean onlyFollow, boolean autoContinue) {
        step2Only = onlyFollow;
        if (autoContinue) autoNextRound = true;
        if (!step2Only && !config.ready()) {
            restartForbidden = true;
            finish("请先在「API 与语音」保存接口地址、密钥和模型 ID。");
            return;
        }
        AudioManager sound = service.getSystemService(AudioManager.class);
        if (sound != null) {
            try {
                int max = sound.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int current = sound.getStreamVolume(AudioManager.STREAM_MUSIC);
                // 音量太小会导致英语播放进不了 U校园 录音（表现为"没有说话"），
                // 训练期间只提到约 35%（小声，手机扬声器与麦克风距离近即可收录），
                // 结束后恢复原音量，避免打扰他人。
                int target = Math.max(1, max * 35 / 100);
                if (current < target) {
                    savedVolume = current;
                    sound.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
                }
                if (sound.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                    restartForbidden = true;
                    finish("媒体音量为 0，请调高后再开始。");
                    return;
                }
            } catch (RuntimeException ignored) {
            }
        }
        routeSince = now();
        safety.start(routeSince, phase.name());
        notice("训练开始，正在读取当前练习。");
        schedule(0);
    }

    /** 「只练 Step 2」正常核对完成：停在跟读页，不自动续跑成完整流程。 */
    boolean onlyFollowCompleted() { return onlyFollowDone; }
    /** 本轮是否产生了已验证进展。 */
    boolean verifiedProgress() { return verifiedProgress; }
    /** 本轮结束是否禁止自动重启。 */
    boolean restartForbidden() { return restartForbidden; }
    /** 由监督器在“离开前台/无障碍中断”等外部原因结束时显式禁止自动重启。 */
    void forbidRestart() { restartForbidden = true; }

    private int savedVolume = -1;

    private long lastMicClickAt;
    private long turnStartedAt;
    private long lastSubmitAt;
    private boolean targetAdvancedWhileSpeaking;
    private int tickErrors;

    private void tick() {
        scheduledAt = 0;
        if (!active) return;
        try {
            String expired = safety.expired(now());
            // 播放期间也保留独立的超时检查，防止播放器丢回调后永远占用触摸。
            if (expired != null) {
                trace("safety_stop", expired + "|" + safety.summary());
                restartForbidden = true;
                if (phase == Phase.SPEAKING) {
                    finish("播放超时，已停止语音。请检查 U校园 是否仍在录音。");
                } else finish("已达到安全运行上限（" + expired + "），请检查当前页面后重新开始。");
                return;
            }
            runTick();
            tickErrors = 0;
        } catch (RuntimeException failure) {
            // 一次异常不能让定时器链断掉，否则浮窗还在、状态机已经死亡。
            tickErrors++;
            trace("tick_failure", failure.getClass().getSimpleName() + ":" + failure.getMessage());
            if (tickErrors >= 5) {
                restartForbidden = true;
                finish("训练遇到连续异常，已停止：" + failure.getClass().getSimpleName() + "。");
            } else if (active && scheduledAt == 0) {
                schedule(600);
            }
        }
    }

    private void runTick() {
        // 录音/播放/等待停止期间浮窗必须不挡触摸，否则会抢走"按住说话"或挡住停止按钮。
        // 仅对话的连续长按需要独占触摸。逐句练习保留可用的浮窗停止入口。
        // 注意：浮窗穿透切换会触发 WindowManager 更新窗口，紧挨着注入手势会让系统把手势取消
        // （表现为长按刚按下就被取消、按住不放一直录到 60 秒），所以提前到准备音频阶段就切换，
        // 并在松手手势还没完成前保持穿透，避免中途再改窗口。
        service.setOverlayPassthrough(itemKind == TrainingPage.Kind.CHAT
                && (phase == Phase.PREPARING_AUDIO || phase == Phase.AUDIO_READY
                || phase == Phase.WAIT_RECORD || phase == Phase.SPEAKING || phase == Phase.WAIT_STOP
                || phase == Phase.WAIT_RESULT && hold != null && !hold.finished()));
        CampusService.Capture cap = monitor.trainingCapture();
        if (cap == null && monitor.trainingCapturePending()) {
            step2Result.observe(null);
            schedule(150);
            return;
        }
        if (cap == null || !packageName.equals(cap.packageName) || cap.page.blocked) {
            restartForbidden = true;
            finish("U校园已离开前台或打开了受保护页面，已暂停。");
            return;
        }
        TrainingPage page = trainingPage(cap);
        if (page.state.protectedPage) {
            restartForbidden = true;
            finish("当前是受保护页面，口语训练已暂停。");
            return;
        }
        if (page.kind == TrainingPage.Kind.UNKNOWN) step2Result.observe(null);
        if (step2Only && page.kind != TrainingPage.Kind.STEP_2) {
            if (page.kind == TrainingPage.Kind.UNKNOWN) {
                if (unknownSince < 0) unknownSince = now();
                long grace = phase == Phase.SPEAKING ? 1500 : 3500;
                if (now() - unknownSince < grace) { schedule(200); return; }
            }
            restartForbidden = true;
            finish("当前页面已离开 Step 2 或无法识别，逐句练习已停止。请检查录音状态。");
            return;
        }
        observeScope(cap, page);
        observeBusinessProgress(cap, page);
        if (page.kind == TrainingPage.Kind.CHAT && phase == Phase.ROUTE)
            dialogueProgress.updateCounter(page.state.turns, page.state.turnLimit);
        if (itemKind == TrainingPage.Kind.STEP_2 && step2Retry.inFlight(item)
                && page.kind != TrainingPage.Kind.UNKNOWN && page.kind != TrainingPage.Kind.STEP_2) {
            finish("逐句练习尚未核实，页面已切换，请接管。");
            return;
        }
        if (itemKind == TrainingPage.Kind.STEP_2 && step2Retry.inFlight(item)
                && (phase == Phase.PREPARING_AUDIO || phase == Phase.AUDIO_READY)) {
            // 等待 WebView 的重绘结束。不能把临时缺失的按钮当成新题，也不能把旧音频带到另一句。
            if (!sameItem(cap, page)) {
                if (lostCardAt < 0) lostCardAt = now();
                if (itemWindow == cap.window && now() - lostCardAt < 2200) {
                    schedule(190);
                    return;
                }
                finish("准备语音时跟读卡片发生变化，已取消本句播放。");
                return;
            }
            lostCardAt = -1;
            if (accepted(page)) {
                step2Retry.withdrawBeforeRecording(item);
                audio.stop();
                sweep.confirm(item);
                foundBottom = false;
                currentSpeech = "";
                trace("step2_late_pass", "index=" + cardOrdinal(item));
                verifiedProgress = true;
                resumeRoute();
                return;
            }
        }
        if (itemKind == TrainingPage.Kind.STEP_2 && step2Retry.inFlight(item)
                && (phase == Phase.WAIT_RECORD || phase == Phase.SPEAKING
                    || phase == Phase.WAIT_STOP || phase == Phase.WAIT_RESULT)) {
            boolean same = sameItem(cap, page);
            if (cap.window != itemWindow || page.kind == TrainingPage.Kind.STEP_2
                    && !page.identity().isEmpty() && !same) {
                trace("step2_card_changed", phase.name() + "|same=" + same
                        + "|bound=" + bound(cap, page)
                        + "|win=" + (cap.window == itemWindow)
                        + "|item=" + item + "|identity=" + page.identity());
                finish("录音期间跟读卡片或窗口已切换，请检查本次录音与成绩。");
                return;
            }
            if (same && (!service.campusRecordingActive() || page.recording())) step2Result.observe(page);
            else if (phase != Phase.WAIT_RESULT || foldedScore(cap, page).isEmpty()) step2Result.observe(null);
            if (phase == Phase.SPEAKING && !same) {
                if (lostCardAt < 0) lostCardAt = now();
                if (now() - lostCardAt >= 1500) {
                    trace("step2_card_changed", "during_playback");
                    finish("播放期间跟读卡片已切换。已停止朗读，请检查刚才的录音。");
                    return;
                }
            } else lostCardAt = -1;
        }
        if (page.endDialoguePrompt() && !expectedEndPrompt(cap, page)) {
            trace("dialogue_end_blocked", "unrequested|nav=" + phase.name() + "|kind=" + navKind
                    + "|win=" + (navWindow == cap.window) + "|section=" + completedSection
                    + "|done=" + dialogueProgress.complete() + "|turns=" + page.state.turns + "/" + page.state.turnLimit);
            finish("出现结束对话确认框，本轮没有请求结束，已暂停，请检查当前话轮。");
            return;
        }
        if (page.kind == TrainingPage.Kind.UNKNOWN && phase == Phase.SPEAKING) {
            if (unknownSince < 0) unknownSince = now();
            if (now()-unknownSince >= 1500) { finish("播放时页面无法识别，请人工检查录音。"); return; }
            schedule(180);
            return;
        }
        if (page.kind == TrainingPage.Kind.UNKNOWN) {
            recoverUnknownPage(cap, page);
            return;
        }
        unknownSince = -1;
        if (micFallbackPending && now() >= micFallbackUntil) micFallbackPending = false;
        if (page.kind != TrainingPage.Kind.MENU && !markerKey.isEmpty()) {
            markerEpoch++;
            markerKey = "";
            observedMarkers = null;
            awaitingMarkers = false;
        }
        if (page.kind == TrainingPage.Kind.STEP_2) followWindow = cap.window;
        else if (page.kind != TrainingPage.Kind.UNKNOWN) followWindow = -1;
        if (page.state.recordingTimedOut()) {
            observeOfficialTimeout(cap, page);
        } else if (page.state.issue != USpeakingEngine.Issue.NONE && phase != Phase.SPEAKING
                && !page.recoverableOverlay()) {
            if (page.kind == TrainingPage.Kind.CHAT && page.state.issue != USpeakingEngine.Issue.PERMISSION) {
                resumeDialogueProblem(cap, page, "U校园报告" + page.state.issue.label, phase == Phase.WAIT_RESULT);
            } else finish(page.state.issueText.isEmpty() ? page.state.issue.label : page.state.issueText);
            return;
        }
        if (!active) return;
        if (attemptSafeStallRecovery(cap, page)) return;
        // Routine in-app instruction cards can appear between the AI prompt and the microphone.
        // Re-enter routing instead of timing out on the old, obscured recording control.
        if (page.kind == TrainingPage.Kind.INSTRUCTIONS && phase != Phase.ROUTE && phase != Phase.SPEAKING
                && phase != Phase.NAVIGATING && phase != Phase.OPENING_CARD && phase != Phase.SCROLLING) {
            trace("instruction_interruption", phase.name());
            cancelAnswer();
            audio.stop();
            if (hold != null) hold.cancel();
            hold = null;
            resumeRoute();
            return;
        }
        switch (phase) {
            case ROUTE:
                route(cap, page);
                break;
            case NAVIGATING:
                if (arrived.test(page)) {
                    reviewingSection = retestNavigation = -1;
                    navHome = false;
                    resumeRoute();
                }
                else if (navHome) {
                    // 回合结束后回 U听说 主页面：沿途可能是评价报告/目录页，连续点页面「返回」直到 HOME，
                    // 不能在这里按目录重试逻辑误点菜单项。
                    if (now() >= navRetryAt) {
                        if (navAttempts > 10) {
                            navHome = false;
                            finish(navigationError.isEmpty() ? "未能返回 U听说 主页面。" : navigationError);
                        } else {
                            PageModel.Line confirm = page.confirmsTrainingAction() ? page.confirmButton() : null;
                            boolean acted = confirm != null && confirm.enabled && actTrainingClick(cap, confirm);
                            if (acted) trace("return_home_confirm", confirm.text);
                            PageModel.Line back = null;
                            if (!acted) {
                                back = page.action("返回", "返回目录", "返回主页", "返回上一级", "关闭");
                                acted = back != null && back.enabled && actTrainingNavigate(cap, back, navAttempts > 1);
                            }
                            if (!acted) acted = actTrainingBack(cap);
                            trace("return_home_step", page.kind.name() + "|attempt=" + navAttempts + "|acted=" + acted);
                            navAttempts++;
                            navRetryAt = now() + 1600;
                            deadline = now() + 14000;
                        }
                    }
                }
                else if (!navConfirmed && retestNavigation >= 0 && page.retestConfirmation() != null
                        && actTrainingClick(cap, page.retestConfirmation())) {
                    navConfirmed = true;
                    navRetryAt = Long.MAX_VALUE;
                    deadline = now() + 20000;
                }
                else if (!ratingConfirmed && navKind == TrainingPage.Kind.CHAT && cap.window == navWindow
                        && page.dialogueRatingControl() != null
                        && actTrainingClick(cap, page.dialogueRatingControl())) {
                    // 结束对话后 U校园 弹“你认为 AI 表现如何”，选“还不错”才返回口语训练目录。
                    ratingConfirmed = true;
                    trace("dialogue_rating", page.dialogueRatingControl().text);
                    deadline = now() + 20000;
                }
                else if (!navConfirmed && cap.window == navWindow && page.confirmsTrainingAction()
                        && (page.endDialoguePrompt() ? expectedEndPrompt(cap, page)
                            : navKind == TrainingPage.Kind.STEP_3 || navKind == TrainingPage.Kind.FREE)
                        && actTrainingClick(cap, page.confirmButton())) {
                    navConfirmed = true;
                    navRetryAt = Long.MAX_VALUE;
                    deadline = now() + 20000;
                }
                else if (now() > deadline) recoverReviewNavigation(page);
                else if (navCanBack && now() >= navRetryAt && cap.window == navWindow
                        && page.kind == TrainingPage.Kind.REPORT && navAttempts >= 3) {
                    navCanBack = false;
                    actTrainingBack(cap);
                }
                else if (now() >= navRetryAt && navAttempts < 3 && cap.window == navWindow && page.kind == navKind
                        && page.identity().equals(navOrigin)) {
                    if (page.kind == TrainingPage.Kind.INSTRUCTIONS && page.taskCard && navAttempts == 2) {
                        locateTaskNext(cap, page, true);
                    }
                    PageModel.Line control = page.kind == TrainingPage.Kind.HOME ? adaptiveButton(cap, page)
                            : page.kind == TrainingPage.Kind.MENU ? menuNavigationControl(page)
                            : page.kind == TrainingPage.Kind.INSTRUCTIONS ? page.instructionButton() : page.action(navLabel);
                    if (control != null) {
                        actTrainingNavigate(cap, control, navAttempts > 1);
                    }
                    navAttempts++;
                    navRetryAt = now() + 2000;
                }
                break;
            case OPENING_CARD: waitForCard(cap, page); break;
            case SCROLLING: waitForCardScroll(cap, page); break;
            case WAIT_NETWORK: waitForNetwork(cap, page); break;
            case GENERATING_REPLY: waitForReply(cap, page); break;
            case PREPARING_AUDIO:
                if (checkReplyPage(cap, page)) {
                    if (itemKind == TrainingPage.Kind.CHAT && page.kind == itemKind) waitForDialoguePlayback(page);
                    if (now() > deadline) error(audio.voiceDescription() + "准备超时。");
                }
                break;
            case AUDIO_READY: waitForAudioReady(cap, page); break;
            case WAIT_RECORD: waitForRecording(cap, page); break;
            case SPEAKING:
                // Record a new destination while letting the local audio finish.
                observeTargetDuringPlayback(page);
                if (active && phase == Phase.SPEAKING) schedule(390);
                return;
            case RECOVER_AUDIO: recoverAudio(cap, page); break;
            case WAIT_STOP: waitForStop(cap, page); break;
            case WAIT_RESULT: result(cap, page); break;
        }
        if (active && phase != Phase.SPEAKING) schedule(phase == Phase.WAIT_NETWORK ? 1000
                : phase == Phase.PREPARING_AUDIO || phase == Phase.GENERATING_REPLY ? 720
                : phase == Phase.WAIT_RECORD || phase == Phase.WAIT_STOP || phase == Phase.WAIT_RESULT ? 225
                : page.kind == TrainingPage.Kind.CHAT ? 250 : 375);
    }

    /**
     * Stuck page recovery happens only in navigation or result-wait states.
     * Never dispatch a new gesture while a long press or playback is active.
     * No blind screen coordinates, submits, or cancellation gestures.
     */
    private boolean attemptSafeStallRecovery(CampusService.Capture cap, TrainingPage page) {
        boolean safeState = phase == Phase.ROUTE || phase == Phase.NAVIGATING
                || phase == Phase.SCROLLING; // OPENING_CARD owns its one-shot transaction.
        // AUDIO_READY / WAIT_RECORD / SPEAKING / WAIT_STOP 是正常等待阶段，
        // 页面静止是预期行为，绝不能判卡死（否则会反复 RESYNC 形成死循环）。
        if (!safeState || hold != null && !hold.finished() || page.recording()
                || page.state.protectedPage) {
            stallGuard.reset();
            return false;
        }
        String screenKey = page.kind == TrainingPage.Kind.INSTRUCTIONS
                ? page.instructionsKey() : page.kind == TrainingPage.Kind.MENU
                ? page.menuKey() : page.identity();
        // Exclude countdowns, latency estimates and per-tick timestamps.
        String signature = cap.window + "|" + phase.name() + "|" + page.kind.name()
                + "|" + screenKey + "|" + page.state.issue.name();
        PageModel.Line action = page.safeOverlayAction();
        TrainingStallGuard.Move move = stallGuard.inspect(signature, now(),
                page.recoverableOverlay(), action != null, true);
        switch (move) {
            case RESYNC:
                trace("stall_resync", phase.name() + "|" + page.kind.name());
                service.capture(true);
                schedule(80);
                return true;
            case DISMISS_SAFE_OVERLAY:
                // Guard revalidation keeps screenshot-only and stale-node clicks safe.
                CampusService.Capture fresh = service.capture(true);
                if (fresh == null || fresh.window != cap.window
                        || !packageName.equals(fresh.packageName)) return false;
                TrainingPage current = trainingPage(fresh);
                PageModel.Line button = current.safeOverlayAction();
                if (button == null || current.state.protectedPage) return false;
                if (actTrainingClick(fresh, button) || actTrainingTap(fresh, button.bounds)) {
                    trace("stall_safe_overlay", button.text);
                    notice("检测到页面提示未关闭，已自动处理「" + button.text + "」并同步页面…");
                    schedule(350);
                    return true;
                }
                return false;
            case EXHAUSTED:
                trace("stall_exhausted", phase.name() + "|" + page.kind.name());
                // The active stage owns recovery. Its timer keeps running even after resync is exhausted.
                return false;
            default:
                return false;
        }
    }

    private void observeTargetDuringPlayback(TrainingPage page) {
        boolean advanced = page.kind == TrainingPage.Kind.REPORT || page.kind == TrainingPage.Kind.MENU
                || itemKind == TrainingPage.Kind.CHAT && (page.kind == TrainingPage.Kind.FREE
                    || page.kind == TrainingPage.Kind.CHAT_INTRO
                    || page.kind == TrainingPage.Kind.CHAT && page.state.turns > itemTurn)
                || itemKind == TrainingPage.Kind.STEP_2 && page.kind == TrainingPage.Kind.STEP_3
                || itemKind == TrainingPage.Kind.STEP_3 && page.kind == TrainingPage.Kind.STEP_3
                    && itemQuestion > 0 && page.state.question > itemQuestion;
        if (advanced && !targetAdvancedWhileSpeaking) {
            targetAdvancedWhileSpeaking = true;
            trace("target_advanced_while_playing", page.kind.name());
        }
    }

    private void waitForRecording(CampusService.Capture cap, TrainingPage page) {
        boolean dialogue = itemKind == TrainingPage.Kind.CHAT;
        boolean current = sameItem(cap, page);
        if (dialogue && !current && page.kind == TrainingPage.Kind.CHAT) {
            if (hold != null && !hold.finished()) {
                hold.cancel();
                schedule(225);
            } else resumeRoute();
            return;
        }
        boolean systemMic = current && service.campusRecordingActive();
        ChatRecordingGate.Decision decision = dialogue && current
                ? ChatRecordingGate.check(page, hold, systemMic) : ChatRecordingGate.Decision.WAIT;
        // 拒绝把开麦之前已存在的全局麦克风信号当作本句录音。
        boolean micActive = !dialogue && (page.recording() || systemMic)
                && (itemKind != TrainingPage.Kind.STEP_2 || lastMicClickAt > 0);
        if (current && (dialogue ? decision != ChatRecordingGate.Decision.WAIT : micActive)) {
            if (dialogue) {
                trace("recording_gate", decision.name() + "|attempt=" + startAttempts);
            }
            transitionTo(Phase.SPEAKING);
            recordAt = now();
            if (itemKind == TrainingPage.Kind.STEP_2) {
                if (!step2Result.recording(takeTicket)) { finish("录音与本次操作不匹配。"); return; }
                step2Result.observe(page);
                step2Retry.recording(item);
                trace("step2_record_confirmed", "new_take");
            }
            notice(dialogue ? "AI 对话 " + dialogueProgress.label() + " · 正在读本轮回答…"
                    : "录音已确认，正在播放本轮语音。");
            // 所有题型都强制走扬声器：跟读/填空走听筒或蓝牙时用户听不到，评分自然全错。
            audio.play(true);
            if (active && phase == Phase.SPEAKING) schedule(390);
            return;
        }
        if (itemKind == TrainingPage.Kind.STEP_2 && current && redoRequested && !micActive) {
            PageModel.Line confirm = page.redoConfirmation();
            if (confirm != null && now() <= deadline) {
                if (!stopConfirmed && actTrainingClick(cap, confirm)) {
                    stopConfirmed = true;
                    trace("step2_redo_confirm", "index=" + cardOrdinal(item));
                    nextStartAttempt = now() + MIC_RETRY_MS;
                }
                return;
            }
        }
        if (advanceAfterOfficialTimeout(cap, page)) return;
        // 注意：STEP_2 页面本身就有“下一题”按钮，不能单凭它判定“录音已保存”，
        // 否则会在录音尚未开启时直接跳到结果，形成点录音→误判已保存的死循环。
        // STEP_2 句子页的“已保存/下一题”常来自其它句子，不能据此跳过录音。
        if (!dialogue && page.kind != TrainingPage.Kind.STEP_2
                && (page.scored() && !previousScore.equals(page.state.score)
                || page.state.recording == USpeakingEngine.Media.SAVED && recordAt > 0
                || page.state.completed && recordAt > 0)) {
            trace("recording_already_saved", "question=" + page.state.question);
            transitionTo(Phase.WAIT_RESULT);
            deadline = now() + 6000;
            schedule(0);
            return;
        }
        if (now() > deadline) {
            if (dialogue) {
                if (hold != null && !hold.finished()) {
                    hold.cancel();
                    schedule(180);
                    return;
                }
                resumeDialogueProblem(cap, page, "未能确认本轮录音", false);
                return;
            }
            trace("recording_gate_failed", "attempts=" + startAttempts + "|page=" + page.kind.name());
            if (itemKind == TrainingPage.Kind.STEP_2) {
                trace("step2_record_not_started", "attempts=" + startAttempts
                        + "|same_card=" + current + "|score=" + page.state.score);
                sweep.unavailable.add(item);
                finish("第 " + cardOrdinal(item) + " 句未确认开启录音，请检查录音按钮或麦克风权限。");
                return;
            }
            if (!dialogue) {
                TrainingPage latest = trainingPage(cap);
                if (latest.scored() || latest.state.recording == USpeakingEngine.Media.SAVED
                        || latest.state.completed) {
                    trace("recording_saved_despite_timeout", "score=" + latest.state.score);
                    transitionTo(Phase.WAIT_RESULT);
                    deadline = now() + 6000;
                    schedule(0);
                    return;
                }
            }
            if (!dialogue) {
                if (current && recordRetryRounds++ == 0) {
                    trace("record_retry_round", "reacquire_same_item");
                    CampusService.Capture fresh = service.capture(true);
                    TrainingPage latest = fresh == null || fresh.page.blocked ? null : trainingPage(fresh);
                    if (latest != null && sameItem(fresh, latest) && !latest.state.protectedPage) {
                        startRecording(fresh, latest);
                        return;
                    }
                }
                finish("U校园未确认录音。已尝试重定位，请接管当前题。");
                return;
            }
            return;
        }
        if (!current || now() < nextStartAttempt) return;
        if (dialogue) retryChatHold(cap, page);
        else if (!dialogue && startAttempts < MIC_ATTEMPTS) tryMicrophone(cap, page);
    }

    private void observeOfficialTimeout(CampusService.Capture cap, TrainingPage page) {
        if (platformTimedOut || cap.window != itemWindow
                || phase != Phase.WAIT_RECORD && phase != Phase.SPEAKING && phase != Phase.WAIT_STOP && phase != Phase.WAIT_RESULT) return;
        if (sameItem(cap, page) || page.kind == TrainingPage.Kind.UNKNOWN) {
            platformTimedOut = true;
            trace("official_record_timeout", itemKind.name());
        }
    }

    /** Detect the screenshot-only Step 1 swipe tutorial before it can hide Next. */
    private boolean probeTutorialOverlay(CampusService.Capture cap, TrainingPage page) {
        if (findingTutorial && now() >= tutorialRequestUntil) findingTutorial = false;
        if (now() < tutorialQuietUntil || findingTutorial) return true;
        if (page.kind != TrainingPage.Kind.STEP_1
                && !page.tutorialVisible()) return false;
        String key = cap.window + "|" + page.kind + "|" + page.tutorialVisible();
        if (key.equals(tutorialProbeKey)) return false;
        tutorialProbeKey = key;
        findingTutorial = true;
        tutorialRequestUntil = now() + 2500;
        final TrainingSafety.Ticket ticket = scopeTicket(cap, 2500);
        service.captureTrainingTutorialOkay(cap, found -> ui.post(() -> {
            if (!safety.current(ticket, now())) return;
            findingTutorial = false;
            if (phase != Phase.ROUTE || found == null) return;
            CampusService.Capture fresh = freshFor(ticket);
            if (fresh == null || fresh.window != cap.window || !packageName.equals(fresh.packageName)
                    || fresh.page.blocked) return;
            TrainingPage current = trainingPage(fresh);
            if (current.state.protectedPage || current.kind == TrainingPage.Kind.UNKNOWN) return;
            if (actTrainingTap(fresh, found)) {
                trace("tutorial_dismissed", "detected_cyan_rim_ok");
                tutorialQuietUntil = now() + 950;
                notice("已处理屏幕滑动教学提示，继续当前练习…");
            }
        }));
        return true;
    }

    private void recoverUnknownPage(CampusService.Capture cap, TrainingPage page) {
        if (unknownSince < 0) {
            unknownSince = now();
            service.capture(true);
        }
        // Unknown screens permit observation only.
        if (now() - unknownSince >= 20000) {
            trace("unknown_page_unresolved", "no_valid_control");
            finish("页面仍未识别，没找到可确认的继续按钮。已记录页面诊断。");
            return;
        }
        schedule(300);
    }

    private boolean recoverTrainingPrompt(CampusService.Capture cap, TrainingPage page) {
        if (!page.recoverableOverlay() || service.campusRecordingActive()) return false;
        PageModel.Line control = page.safeOverlayAction();
        if (control == null || !control.enabled) {
            if (!page.taskCard) return false;
            locateTaskNext(cap, page, false);
            return true;
        }
        if (page.taskCard && !page.task.isEmpty()) conversationTask = page.task;
        trace("instruction_recovery", control.text);
        openInstructions(cap, page, control);
        return true;
    }

    private void route(CampusService.Capture cap, TrainingPage page) {
        if (page.kind != TrainingPage.Kind.STEP_1) step1SkipAttempt = 0;
        if (page.kind == TrainingPage.Kind.INSTRUCTIONS && recoverTrainingPrompt(cap, page)) return;
        if (probeTutorialOverlay(cap, page)) return;
        if (page.kind == TrainingPage.Kind.STEP_1 || page.kind == TrainingPage.Kind.STEP_2
                || page.kind == TrainingPage.Kind.STEP_3 || page.kind == TrainingPage.Kind.CHAT
                || page.kind == TrainingPage.Kind.CHAT_INTRO || page.kind == TrainingPage.Kind.FREE) {
            roundPracticed = true;
            autoNextRound = false;
        }
        switch (page.kind) {
            case HOME:
                if (nextRoundPending) {
                    nextRoundPending = false;
                    resetForNextRound();
                    autoNextRound = true;
                    nextRoundEmptyHits = 0;
                    awaitHomeRefresh = true;
                    homeRefreshDeadline = now() + 28000;
                    trace("next_round", "home_ready");
                    notice("已回到主页面，正在自动开始下一轮口语训练…");
                }
                if (awaitHomeRefresh) {
                    String topic = homeTopicKey(page);
                    if (topic.isEmpty() || topic.equals(clickedHomeCardKey)) {
                        // 刚做完一轮时 U校园 主页卡片仍是旧话题缓存：直接点会进已完成目录并误判结束。
                        // 先等卡片刷新成下一话题再点，单次最多等 28 秒（阶段安全预算 35 秒内）；
                        // 超时后仍按原按钮尝试一次，撞上已完成目录会回主页继续等。
                        if (now() < homeRefreshDeadline) {
                            notice("正在等待主页刷新新的训练话题…");
                            return;
                        }
                        trace("next_round", "refresh_timeout");
                    } else {
                        trace("next_round", "card_refreshed|" + topic);
                    }
                    awaitHomeRefresh = false;
                    // 28 秒刷新等待不计入路由阶段超时基线，否则等待结束后当帧找不到按钮会瞬间判超时。
                    routeSince = now();
                } else if (!homeFinishMessage.isEmpty()) {
                    finish(homeFinishMessage);
                    return;
                } else if (homeStarted || chapter != 0 || !sweep.verified.isEmpty()) {
                    finish("已返回 U口语首页，本次训练已停止。");
                    return;
                }
                PageModel.Line start = adaptiveButton(cap, page);
                if (start == null) {
                    waitRoute("正在等待自适应训练卡片上的开始训练按钮…", 8500);
                    return;
                }
                clickedHomeCardKey = homeTopicKey(page);
                notice("正在打开自适应训练…");
                open(cap, start, next -> next.kind == TrainingPage.Kind.MENU || next.kind == TrainingPage.Kind.STEP_1
                        || next.kind == TrainingPage.Kind.STEP_2 || next.kind == TrainingPage.Kind.STEP_3
                        || next.kind == TrainingPage.Kind.CHAT_INTRO || next.kind == TrainingPage.Kind.CHAT
                        || next.kind == TrainingPage.Kind.FREE || next.kind == TrainingPage.Kind.INSTRUCTIONS,
                        "U口语没有确认进入当前训练。");
                return;
            case MENU: selectMenuTask(cap, page); return;
            case INSTRUCTIONS: advanceInstructions(cap, page); return;
            case STEP_1:
                skipStepOne(cap, page);
                return;
            case STEP_2: followCards(cap, page); return;
            case STEP_3: cloze(cap, page); return;
            case CHAT_INTRO:
                chapter = 1;
                open(cap, page.action("开始对话练习"), next -> next.kind == TrainingPage.Kind.CHAT
                                || next.kind == TrainingPage.Kind.INSTRUCTIONS,
                        "未进入 AI 口语对话。");
                return;
            case CHAT: dialogue(cap, page); return;
            case FREE:
                chapter = 2;
                observeExistingScore(page);
                if (page.state.completed || page.scored()) {
                    if (scores.meets(page.state.score)) finishToHome(cap, page, "自由表达成绩已达标，口语训练结束。");
                    else finish("自由表达成绩未达标或无法核验，已暂停。");
                    return;
                }
                if (page.microphone() == null || page.task.isEmpty()) {
                    waitRoute("正在等待自由表达主题和录音入口…", 10000);
                    return;
                }
                prepare(cap, page, retry -> TrainingModel.speak(config, false, page.task, TrainingModel.FREE_WORDS, retry));
                return;
            case REPORT: report(cap, page); return;
            default: waitRoute("正在等待可识别的口语训练页面…", 12000);
        }
    }

    /** Step 1 视频直接跳过：先横滑到 Step 2，方向不对再试反向，最后才点「下一步」兜底。 */
    private void skipStepOne(CampusService.Capture cap, TrainingPage page) {
        if (!page.task.isEmpty()) example = page.task;
        if (step1SkipAttempt > 0 && now() < step1SkipUntil) return;
        if (step1SkipAttempt == 0) {
            if (actTrainingStepOneSwipe(cap, true)) {
                step1SkipAttempt = 1;
                step1SkipUntil = now() + 1800;
                trace("step1_skip", "swipe_next|sent");
                return;
            }
            step1SkipAttempt = 3;
        } else if (step1SkipAttempt == 1) {
            if (actTrainingStepOneSwipe(cap, false)) {
                step1SkipAttempt = 2;
                step1SkipUntil = now() + 1800;
                trace("step1_skip", "swipe_prev|sent");
                return;
            }
            step1SkipAttempt = 3;
        } else if (step1SkipAttempt == 2) {
            step1SkipAttempt = 3;
        }
        PageModel.Line next = page.action("下一步");
        if (next != null) {
            trace("step1_skip", "fallback_next");
            open(cap, next, p -> p.kind == TrainingPage.Kind.STEP_2 || p.kind == TrainingPage.Kind.INSTRUCTIONS,
                    "未切换到 Step 2。");
        } else waitRoute("正在从 Step 1 切换到 Step 2…", 9000);
    }

    private boolean actTrainingStepOneSwipe(CampusService.Capture cap, boolean next) {
        CampusService.Capture fresh = arbitrate(cap, "step1_swipe:" + next, 500);
        if (fresh == null) return false;
        TrainingPage current = trainingPage(fresh);
        if (current.kind != TrainingPage.Kind.STEP_1 || current.state.loading) return false;
        return service.trainingStepOneSwipe(fresh, next);
    }

    private String sectionName() { return TrainingPage.SECTIONS[chapter]; }

    private void selectMenuTask(CampusService.Capture cap, TrainingPage page) {
        String key = cap.window + "|" + page.menuKey();
        if (!key.equals(markerKey)) {
            markerKey = key;
            markerRetries = 0;
            markerDeadline = now() + 1700;
            requestMenuMarkers(cap, page);
        }
        if (awaitingMarkers && now() < markerDeadline) return;
        for (int i = 0; i < TrainingPage.SECTIONS.length; i++) {
            TrainingMarkers.Status text = page.menuTextStatus(i);
            TrainingMarkers.Status marker = observedMarkers == null ? TrainingMarkers.Status.UNKNOWN : observedMarkers[i];
            if (verifiedSections[i] || i == 1 && dialogueInterrupted) continue;
            if (completedSection == i) {
                // 刚做完这一项（例如 Step3 最后一题确认提交后回到目录）：直接记为已完成，进入下一项。
                verifiedSections[i] = true;
                completedSection = -1;
                continue;
            }
            chapter = i;
            boolean completed = marker == TrainingMarkers.Status.DONE
                    || marker == TrainingMarkers.Status.UNKNOWN && text == TrainingMarkers.Status.DONE;
            if (completed) {
                String score = page.menuScore(i);
                if (scores.meets(score)) {
                    verifiedSections[i] = true;
                    continue;
                }
                PageModel.Line report = page.reportEntry(i);
                if (report == null && scores.below(score)) report = page.menuEntry(sectionName());
                if (report == null || !report.enabled) {
                    if (scores.below(score)) unavailableRetests.add(sectionName());
                    verifiedSections[i] = true;
                    trace("directory_report_unavailable", String.valueOf(i));
                    continue;
                }
                completedSection = -1;
                reviewingSection = i;
                notice("正在核对" + sectionName() + "的已有成绩…");
                open(cap, report, this::enteredSection, "未能打开" + sectionName() + "的成绩入口。");
                return;
            }
            if (marker == TrainingMarkers.Status.LOCKED || text == TrainingMarkers.Status.LOCKED) {
                waitRoute(sectionName() + "还未解锁，正在等待目录更新…", 11000);
                if (active && now() - markersRequestedAt >= 1350) markerKey = "";
                return;
            }
            PageModel.Line entry = page.menuEntry(sectionName());
            if (entry == null || !entry.enabled) {
                waitRoute("正在确认" + sectionName() + "的入口…", 9000);
                return;
            }
            completedSection = -1;
            open(cap, entry, this::enteredSection, "未进入" + sectionName() + "。");
            return;
        }
        finishToHome(cap, page, "目录中三项训练均已完成。");
    }

    /** 一轮全部完成：点页面上的「返回」回到 U听说主页面，到达后自动点主页面「开始/继续训练」进入下一轮。 */
    private void finishToHome(CampusService.Capture cap, TrainingPage page, String message) {
        PageModel.Line back = cap == null || page == null ? null : page.action("返回");
        boolean left = back != null && back.enabled && actTrainingNavigate(cap, back, false);
        if (!left && cap != null) left = actTrainingBack(cap);
        trace("return_home", (left ? "dispatched|" : "failed|") + (page == null ? "null" : page.kind.name()));
        if (left && cap != null && page != null) {
            if (autoNextRound && !roundPracticed && nextRoundEmptyHits < 4) {
                // 自动开启的下一轮撞进了上一轮的已完成目录（主页卡片还没刷新）：
                // 不算结束，回主页等卡片刷新后重试，最多 4 次，避免死循环。
                nextRoundEmptyHits++;
                resetDirectoryAttempt();
                awaitHomeRefresh = true;
                homeRefreshDeadline = now() + 28000;
                trace("next_round", "stale_directory|retry=" + nextRoundEmptyHits);
                notice("训练目录还是上一轮的内容，正在返回主页等待刷新…");
                awaitNavigation(cap, page, back != null ? back.text : "", next -> next.kind == TrainingPage.Kind.HOME, message);
                navHome = true;
                return;
            }
            homeFinishMessage = message;
            // 本轮真的练过内容才自动进入下一轮；只是把已完成的目录翻一遍（没有可练的内容）就到主页结束，避免死循环。
            if (roundPracticed) nextRoundPending = true;
            notice(roundPracticed ? "本轮口语训练已完成，正在返回主页面并自动开始下一轮…"
                    : "口语训练已完成，正在返回主页面…");
            awaitNavigation(cap, page, back != null ? back.text : "", next -> next.kind == TrainingPage.Kind.HOME, message);
                navHome = true;
            return;
        }
        finish(message);
    }

    /** 下一轮开始前清掉上一轮遗留的进度/话轮状态（不动配置和密钥；安全预算按新一轮重算）。 */
    private void resetForNextRound() {
        chapter = 0;
        roundPracticed = false;
        homeFinishMessage = "";
        completedSection = reviewingSection = retestNavigation = -1;
        Arrays.fill(verifiedSections, false);
        Arrays.fill(reportRetested, false);
        unavailableRetests.clear();
        timedOutScores.clear();
        resultRetries.clear();
        scores.clearAll();
        dialogueInterrupted = false;
        homeStarted = false;
        sweep.reset();
        traversal.reset();
        scroll.reset();
        step2Retry.reset();
        step2Open.clear();
        seekingFirst = true;
        foundBottom = false;
        scrollDirection = 0;
        step1SkipAttempt = 0;
        pendingRecovered.clear();
        passageSentences.clear();
        boundaryFrame = "";
        cardTarget = targetText = "";
        markerKey = "";
        awaitingMarkers = false;
        observedMarkers = null;
        itemKind = null;
        item = ""; previousScore = ""; example = ""; activeReply = "";
        lastAi = lastState = lastExchange = "";
        lastSentAiCount = 0; aiCountAtSend = 0; outgoingBeforeSend = 0;
        nextDialogueRecovery = 0; dialogueRecoveryMoves = 0;
        chatRecoveryPrompt = ""; recoveryHasAudio = false;
        chatSentAt = -1; chatSendRetried = false; outgoingObserved = false;
        dialogueProgress.reset();
        clearDialogueTextFix();
        conversationTask = "";
        sawScoring = false;
        stopAttempts = startAttempts = 0;
        resetTurn();
        // 连续循环模式：每轮重新计算安全预算。单轮的动作/模型/时长上限仍生效，
        // 但不会因为跨轮累计而在一小时后或几轮后中途停掉，直到用户手动停止。
        safety.stop();
        safety.start(now(), phase.name());
        routeSince = now();
        trace("next_round", "safety_budget_reset");
    }

    /**
     * 撞进上一轮的已完成目录后清掉目录核对状态：
     * 否则旧目录核出的 verifiedSections（三项已完成）会被新话题目录沿用，导致新目录被整轮跳过又判“已完成”。
     */
    private void resetDirectoryAttempt() {
        Arrays.fill(verifiedSections, false);
        Arrays.fill(reportRetested, false);
        unavailableRetests.clear();
        completedSection = reviewingSection = retestNavigation = -1;
        markerKey = "";
        awaitingMarkers = false;
        observedMarkers = null;
        markerRetries = 0;
        homeStarted = false;
    }

    private void recoverReviewNavigation(TrainingPage page) {
        if (reviewingSection >= 0 && page.kind == TrainingPage.Kind.MENU) {
            if (scores.below(page.menuScore(reviewingSection))) unavailableRetests.add(TrainingPage.SECTIONS[reviewingSection]);
            verifiedSections[reviewingSection] = true;
            reviewingSection = -1;
            resumeRoute();
        } else if (retestNavigation >= 0 && page.kind == TrainingPage.Kind.REPORT) {
            unavailableRetests.add(TrainingPage.SECTIONS[retestNavigation]);
            retestNavigation = -1;
            resumeRoute();
        } else if (chapter == 1 && page.kind == TrainingPage.Kind.CHAT && navCanBack) {
            CampusService.Capture current = monitor.trainingCapture();
            if (current != null && actTrainingBack(current)) {
                awaitNavigation(current, page, "", p -> p.kind == TrainingPage.Kind.MENU
                        || p.kind == TrainingPage.Kind.REPORT || p.kind == TrainingPage.Kind.FREE,
                        "未确认返回口语训练目录。");
                navRetryAt = Long.MAX_VALUE;
            } else finish(navigationError);
        } else finish(navigationError);
    }

    private PageModel.Line menuNavigationControl(TrainingPage page) {
        PageModel.Line report = reviewingSection < 0 ? null : page.reportEntry(reviewingSection);
        return report != null ? report : page.menuEntry(sectionName());
    }

    private void advanceInstructions(CampusService.Capture cap, TrainingPage page) {
        if (page.taskCard && !page.task.isEmpty()) conversationTask = page.task;
        PageModel.Line button = page.instructionButton();
        if (button == null && page.taskCard) {
            locateTaskNext(cap, page, false);
            return;
        }
        if (button == null && page.tutorialVisible()) {
            String key = cap.window + "|" + page.instructionsKey();
            if (!key.equals(tutorialFallbackKey)) {
                tutorialFallbackKey = key;
                if (actTrainingTutorialOkayFallback(cap)) {
                    tutorialQuietUntil = now() + 950;
                    trace("tutorial_dismissed", "accessible_text_geometry_once");
                    notice("已关闭屏幕滑动引导，继续练习…");
                    return;
                }
            }
            waitRoute("正在等待教学引导退出并同步当前页面…", 8500);
            return;
        }
        openInstructions(cap, page, button);
    }

    private void openInstructions(CampusService.Capture cap, TrainingPage page, PageModel.Line button) {
        String key = page.instructionsKey();
        open(cap, button, next -> next.kind == TrainingPage.Kind.INSTRUCTIONS
                        ? !key.equals(next.instructionsKey()) : next.kind == TrainingPage.Kind.MENU || enteredSection(next)
                                || page.taskCard && (next.kind == TrainingPage.Kind.CHAT_INTRO || next.kind == TrainingPage.Kind.CHAT),
                "训练提示仍在当前页面。");
    }

    private void locateTaskNext(CampusService.Capture cap, TrainingPage page, boolean retry) {
        if (!retry && now() - routeSince > 8500) { finish("已识别阅读任务卡，未能确认卡片上的下一步。"); return; }
        if (findingTaskNext && now() >= taskNextRequestUntil) findingTaskNext = false;
        if (findingTaskNext || now() < nextCardCaptureAt) return;
        nextCardCaptureAt = now() + 650;
        findingTaskNext = true;
        taskNextRequestUntil = now() + 2500;
        String key = page.instructionsKey();
        final TrainingSafety.Ticket ticket = scopeTicket(cap, 2500);
        service.captureTrainingControl(cap, true, bounds -> ui.post(() -> {
            if (!safety.current(ticket, now())) return;
            findingTaskNext = false;
            if (retry ? phase != Phase.NAVIGATING : phase != Phase.ROUTE) return;
            CampusService.Capture fresh = freshFor(ticket);
            if (fresh == null || fresh.window != cap.window || !fresh.packageName.equals(cap.packageName)) return;
            TrainingPage current = trainingPage(fresh);
            if (!current.taskCard || current.state.protectedPage || !key.equals(current.instructionsKey())) return;
            if (bounds == null) {
                // Android 13 and some WebViews do not expose either a Next node or
                // an API-34 window screenshot. Try the known task-card layout once.
                String fallbackKey = fresh.window + "|" + key;
                if (!retry && now() - routeSince >= 1800 && !fallbackKey.equals(taskCardFallbackKey)) {
                    taskCardFallbackKey = fallbackKey;
                    if (actTrainingTaskCardNextFallback(fresh)) {
                        trace("instruction_fallback", "task_card_next_geometry_once");
                        String prior = current.instructionsKey();
                        awaitNavigation(fresh, current, "", next -> next.kind == TrainingPage.Kind.INSTRUCTIONS
                                ? !prior.equals(next.instructionsKey()) : enteredSection(next),
                                "已尝试任务卡下一步，页面仍未切换。");
                    }
                }
                return;
            }
            if (retry) actTrainingTap(fresh, bounds);
            else {
                PageModel.Line button = new PageModel.Line(0, "下一步", false, false, false, false, false, true, bounds);
                openInstructions(fresh, current, button);
            }
        }));
    }

    private boolean enteredSection(TrainingPage next) {
        if (next.kind == TrainingPage.Kind.REPORT || next.kind == TrainingPage.Kind.INSTRUCTIONS) return true;
        if (chapter == 0) return next.kind == TrainingPage.Kind.STEP_1 || next.kind == TrainingPage.Kind.STEP_2
                || next.kind == TrainingPage.Kind.STEP_3;
        if (chapter == 1) return next.kind == TrainingPage.Kind.CHAT || next.kind == TrainingPage.Kind.CHAT_INTRO;
        return next.kind == TrainingPage.Kind.FREE;
    }

    /** 目录页完成勾靠截图识别；截图偶发失败时重试，避免把“已完成”误当未完成去点。 */
    private void requestMenuMarkers(CampusService.Capture cap, TrainingPage page) {
        awaitingMarkers = true;
        observedMarkers = null;
        markersRequestedAt = now();
        int request = ++markerEpoch;
        final TrainingSafety.Ticket ticket = scopeTicket(cap, 2200);
        service.captureTrainingMarkers(cap, page, result -> ui.post(() -> {
            if (markerEpoch != request || freshFor(ticket) == null) return;
            boolean unknown = result == null;
            if (result != null) {
                unknown = true;
                for (TrainingMarkers.Status status : result) {
                    if (status != TrainingMarkers.Status.UNKNOWN) { unknown = false; break; }
                }
            }
            if (unknown && markerRetries < 2 && now() < markerDeadline) {
                markerRetries++;
                requestMenuMarkers(cap, page);
                return;
            }
            awaitingMarkers = false;
            observedMarkers = result;
            schedule(45);
        }));
    }

    private PageModel.Line adaptiveButton(CampusService.Capture cap, TrainingPage page) {
        PageModel.Line start = page.homeStart();
        if (start != null) return start;
        CampusService.Capture fresh = service.capture(true);
        if (fresh == null || fresh.window != cap.window || !fresh.packageName.equals(cap.packageName)) return null;
        return service.adaptiveTrainingButton(fresh, new TrainingPage(fresh.coursePage(), fresh.lines));
    }

    /** 主页“自适应训练”卡片里的话题标题（用于判断卡片是否已刷新成新话题）。 */
    private String homeTopicKey(TrainingPage page) {
        if (page == null || page.kind != TrainingPage.Kind.HOME) return "";
        PageModel.Line top = page.adaptiveHeading();
        PageModel.Line bottom = page.historyHeading();
        int y0 = top != null && top.bounds != null ? top.bounds.bottom : 0;
        int y1 = bottom != null && bottom.bounds != null ? bottom.bounds.top : Integer.MAX_VALUE;
        for (PageModel.Line line : page.lines) {
            if (line.edit || line.bounds == null) continue;
            if (line.bounds.y() < y0 || line.bounds.y() >= y1) continue;
            String t = line.text.trim();
            if (t.length() < 6 || !t.matches(".*[\\u4e00-\\u9fa5].*")) continue;
            if (t.matches("^本周.*|^自适应训练.*|^历史训练.*|.*完成当前训练任务.*|.*达成.*目标.*"
                    + "|.*解锁下一.*|^S\\d+.*")) continue;
            return t;
        }
        return "";
    }

    private TrainingPage trainingPage(CampusService.Capture cap) {
        if (cap != lastCapture) {
            lastCapture = cap;
            lastPage = new TrainingPage(cap.coursePage(), cap.lines, followWindow == cap.window);
        }
        return lastPage;
    }

    private void followCards(CampusService.Capture cap, TrainingPage page) {
        if (page.cards == null || page.cards.sentences.isEmpty()) {
            waitRoute("正在等待 Step 2 句子卡片…", 8000);
            return;
        }
        SpeakingCards cards = page.cards;
        for (PageModel.Line sentence : cards.sentences) {
            String text = sentence.text == null ? "" : sentence.text.trim();
            if (text.length() >= 8 && text.length() <= 600 && text.matches("(?s).*[A-Za-z]{2,}.*"))
                passageSentences.add(text);
        }
        PageModel.Bounds viewport = service.trainingCardViewport(cap, cards);
        if (viewport == null) { waitRoute("正在确认跟读列表的范围…", 8000); return; }
        if (page.recording() || service.campusRecordingActive()
                || page.state.recording == USpeakingEngine.Media.SCORING
                || page.state.recording == USpeakingEngine.Media.SAVING) {
            trace("follow_cards_hold", "rec=" + page.recording() + "|sysMic=" + service.campusRecordingActive()
                    + "|prepared=" + audio.preparedDurationMs() + "|itemKind=" + itemKind
                    + "|media=" + page.state.recording + "|phase=" + phase);
            if (page.recording() && itemKind == TrainingPage.Kind.STEP_2) {
                if (audio.preparedDurationMs() > 0) {
                    // 音频已就绪且页面正在录音：直接接管播放，不要干等录音结束（否则开着麦不读）。
                    transitionTo(Phase.SPEAKING);
                    recordAt = now();
                    trace("step2_takeover_play", "prepared=" + audio.preparedDurationMs());
                    notice("录音已确认，正在播放本轮语音。");
                    audio.play(true);
                    schedule(390);
                    return;
                }
                // 音频还没准备好（麦克风被提前打开）：先停掉这次录音，回到正常流程重新准备音频。
                PageModel.Line stop = page.stopRecording();
                if (stop != null && actTrainingClick(cap, stop)) {
                    trace("step2_stop_unprepared", "stop_clicked");
                } else {
                    resumeRoute();
                }
                return;
            }
            waitRoute("正在等当前录音或评分结束…", 18000);
            return;
        }
        if (cards.unresolved(viewport) || page.state.loading || !traversal.count(cards.expected)) {
            trace("step2_unresolved", "unresolved=" + cards.unresolved(viewport)
                    + "|loading=" + page.state.loading + "|count=" + traversal.count(cards.expected)
                    + "|expected=" + cards.expected + "|sentences=" + cards.sentences.size()
                    + "|view=" + viewport.top + "-" + viewport.bottom + "|" + cards.unresolvedDetail(viewport)
                    + cards.rowsDetail());
            rescanCards();
            return;
        }
        if (seekingFirst) {
            scrollCards(cap, cards, viewport, -(viewport.bottom - viewport.top) / 2);
            return;
        }
        if (!traversal.bind(Step2Traversal.visible(cards,viewport),cap.window)) {
            trace("step2_bind_failed", "vis=" + Step2Traversal.visible(cards,viewport)
                    + "|key=" + scrollKey(cards,viewport));
            rescanCards();
            return;
        }
        PageModel.Line current = cards.current;
        if (!sweep.observe(page,viewport,traversal,scores)) {
            finish("卡片归属或分数已变化，请接管检查。");
            return;
        }
        PageModel.Line pending = sweep.pending(cards,viewport,traversal);
        if (pending != null) {
            int height = viewport.bottom - viewport.top;
            int bottomRoom = Math.max(10, height / 4);
            // 先把贴底的目标移到可用区域，给展开动画和下方的录音按钮留空间。
            if (!foundBottom && pending.bounds.bottom > viewport.bottom - bottomRoom
                    && pending.bounds.top > viewport.top + height / 4) {
                scrollCards(cap, cards, viewport, Math.min(height / 3, pending.bounds.top - viewport.top - height / 5));
                return;
            }
            if (pending.bounds.y() <= viewport.top || pending.bounds.y() >= viewport.bottom) {
                deferCard(traversal.key(pending.text), "clipped");
                return;
            }
            if (pending == current) {
                targetText = current.text;
                cardTarget = traversal.key(targetText);
                trace("step2_pick", "current|index=" + cardOrdinal(cardTarget)
                        + "|score=" + page.state.score + "|visible=" + cards.visibleScore(current.text)
                        + "|redo=" + (cards.currentRedo() != null) + "|start=" + (cards.currentStart() != null)
                        + "|scored=" + page.scored() + "|media=" + page.state.recording);
                cardWindow = cap.window;
                scoreSettleAt = 0;
                step2Open.begin(cardTarget, now());
                step2Open.markAttempted();
                sawTargetOpen = true;
                formerOwner = foldedLayout = "";
                openRetryAt = 0;
                transitionTo(Phase.OPENING_CARD);
                notice("第 " + cardOrdinal(cardTarget) + " 句已展开，正在核对录音按钮…");
                schedule(250);
            } else {
                expandCard(cap, page, pending);
            }
            return;
        }
        if (!foundBottom) {
            scrollCards(cap, cards, viewport, (viewport.bottom - viewport.top) / 3);
            return;
        }
        switch (sweep.atBottom(traversal)) {
            case REWIND:
                trace("step2_sweep", "round=" + sweep.rounds);
                seekingFirst = true;
                foundBottom = false;
                scroll.reset();
                scrollCards(cap, cards, viewport, -(viewport.bottom - viewport.top) / 2);
                return;
            case TAKE_OVER:
                trace("step2_incomplete", "seen=" + sweep.seen.size() + "|verified=" + sweep.verified.size());
                finish("Step 2 列表覆盖或成绩未核实，未进入下一步。");
                return;
            default: break;
        }
        // 底部是由「手势送达但连续多轮位置不动」确认的；WebView 的滚动动作列表
        // 不可靠（U校园恒报可继续滚动），这里只核对底帧没有变化。
        if (!boundaryFrame.equals(scrollKey(cards,viewport))) {
            finish("跟读列表末尾已变化，请接管检查。");
            return;
        }
        if (!checkpoint.clear(traversal.prefixes())) { finish("无法清除逐句断点，请检查本机存储。"); return; }
        if (step2Only) {
            onlyFollowDone = true;
            finish("Step 2 已核对 " + sweep.verified.size() + " 句，已停在跟读页。");
            return;
        }
        open(cap, page.action("下一步"), p -> p.kind == TrainingPage.Kind.STEP_3, "未切换到 Step 3。");
    }

    private void rescanCards() {
        if (!traversal.canRescan(now())) {
            finish("Step 2 存在未识别的句子、分数或列表断层，已暂停，请接管核对。");
            return;
        }
        // 重扫是正常等待页面渲染，不让卡死守卫当成无进展而结束。
        stallGuard.reset();
        service.capture(true);
        notice("正在重新核对卡片顺序与分数归属…");
        schedule(260);
    }

    private boolean bound(CampusService.Capture cap, TrainingPage page) {
        if (page.kind != TrainingPage.Kind.STEP_2 || page.cards == null || cap.window != cardWindow) return false;
        PageModel.Bounds view = service.trainingCardViewport(cap,page.cards);
        return view != null && !page.cards.unresolved(view) && traversal.count(page.cards.expected)
                && traversal.sameFrame(page.cards,view);
    }

    private int cardOrdinal(String key) {
        return Integer.parseInt(key.substring(0,key.indexOf('|')));
    }

    private void scrollCards(CampusService.Capture cap, SpeakingCards cards, PageModel.Bounds viewport, int distance) {
        int direction = Integer.signum(distance);
        scrollDirection = direction;
        cardWindow = cap.window;
        scroll.start(cards, viewport, now(), direction);
        scrollBefore = scrollKey(cards, viewport);
        scrollDelivered = null;
        deadline = now() + 5000;
        transitionTo(Phase.SCROLLING);
        int ticket = ++scrollTicket;
        notice(seekingFirst ? "正在回到跟读列表开头…" : "已确认 " + sweep.verified.size() + " 句，正在向下查看下一张卡片…");
        if (!actSwipeTrainingCards(cap, viewport, distance, traversal.retrying(), ok -> {
            if (active && phase == Phase.SCROLLING && ticket == scrollTicket) {
                scrollDelivered = ok;
                schedule(130);
            }
        })) scrollDelivered = false;
    }

    private void waitForCardScroll(CampusService.Capture cap, TrainingPage page) {
        if (now() >= deadline) { finish("滚动后未能确认跟读列表，已暂停。"); return; }
        if (page.kind != TrainingPage.Kind.STEP_2 || page.cards == null || page.cards.sentences.isEmpty()) return;
        PageModel.Bounds viewport = service.trainingCardViewport(cap, page.cards);
        if (viewport == null) return;
        if (cap.window != cardWindow) { finish("跟读窗口已切换，已取消这次翻页。"); return; }
        Step2Scroll.Result result = scroll.inspect(page.cards, viewport, now(), scrollDelivered);
        if (result == Step2Scroll.Result.WAIT) return;
        if (result == Step2Scroll.Result.UNSAFE) {
            finish("滚动方向异常或当前屏重复句无法区分，已暂停。");
            return;
        }
        trace("step2_scroll", result.name() + "|callback=" + scrollDelivered + "|dir=" + scrollDirection);
        if (page.cards.unresolved(viewport) || page.state.loading || !traversal.count(page.cards.expected)) {
            trace("step2_scroll_wait", "unresolved=" + page.cards.unresolved(viewport)
                    + "|loading=" + page.state.loading
                    + "|count=" + traversal.count(page.cards.expected)
                    + "|" + page.cards.unresolvedDetail(viewport));
            return;
        }
        Step2Traversal.Boundary edge = service.trainingBoundary(cap,page.cards,viewport,scrollDirection);
        boolean topEvidence = scrollDirection < 0 && edge == Step2Traversal.Boundary.MORE
                && topHeadingVisible(page, page.cards, viewport);
        Step2Traversal.Move move = traversal.scroll(scrollDirection,result,edge,topEvidence);
        trace("step2_boundary", edge.name()+"|"+move.name());
        trace("step2_boundary_nodes", CampusService.boundaryDetail(cap));
        switch (move) {
            case STOP:
                finish("滑动未确认或缺少独立边界证据，已暂停，未判定全部完成。");
                return;
            case TOP: seekingFirst=false; break;
            case BOTTOM:
                foundBottom=true;
                boundaryFrame=scrollKey(page.cards,viewport);
                break;
            case CONTINUE: foundBottom=false; break;
            default: break;
        }
        resumeRoute();
    }

    private String scrollKey(SpeakingCards cards, PageModel.Bounds viewport) {
        StringBuilder key = new StringBuilder();
        for (PageModel.Line line : cards.sentences) {
            if (line.bounds.bottom <= viewport.top || line.bounds.top >= viewport.bottom) continue;
            key.append(line.text).append('@').append(line.bounds.y() / 16).append('\n');
        }
        return key.toString();
    }

    /** 列表顶部独立证据：跟读标题仍可见且正好在首句卡片上方（上方没有隐藏的句子）。 */
    private boolean topHeadingVisible(TrainingPage page, SpeakingCards cards, PageModel.Bounds view) {
        if (page == null || cards == null || cards.sentences.isEmpty()) return false;
        PageModel.Line first = null;
        for (PageModel.Line s : cards.sentences) {
            if (s.bounds == null || s.bounds.bottom <= view.top || s.bounds.top >= view.bottom) continue;
            if (first == null || s.bounds.top < first.bounds.top) first = s;
        }
        if (first == null || first.bounds.top < view.top
                || first.bounds.top > view.top + (view.bottom - view.top) / 2) return false;
        for (PageModel.Line line : page.lines) {
            if (line.edit || line.bounds == null) continue;
            if (!ReadAloudPage.followDirection(line.text)) continue;
            // 视口 top 通常正好切在跟读标题下方（trainingCardViewport 把标题底部当视口上沿），
            // 所以标题允许贴着/略高于视口上沿，只要没被滚出屏幕顶部且确实在首句上方。
            if (line.bounds.bottom > first.bounds.top) continue;
            if (line.bounds.bottom < view.top - Math.max(160, (view.bottom - view.top) / 6)) continue;
            return true;
        }
        return false;
    }

    // 折叠列表必须同时有本行和紧邻的下一行，不能据“没找到麦克风”单独判定折叠。
    private String foldedRows(SpeakingCards cards, PageModel.Line title) {
        if (cards == null || title == null || cards.current != null
                || !cards.start.isEmpty() || !cards.redo.isEmpty() || !cards.stop.isEmpty()) return "";
        PageModel.Line next = cards.after(title.text);
        if (next == null || cards.ambiguous(next.text)) return "";
        int gap = next.bounds.top - title.bounds.bottom;
        int h = Math.min(next.bounds.bottom - next.bounds.top, title.bounds.bottom - title.bounds.top);
        if (gap < 0 || gap > Math.min(h * 2, Math.max(1, title.bounds.right - title.bounds.left) / 5)) return "";
        return boundsKey(title.bounds) + "|" + next.text + "|" + boundsKey(next.bounds);
    }

    private void expandCard(CampusService.Capture cap, TrainingPage page, PageModel.Line sentence) {
        if (!step2Retry.mayOpen(traversal.key(sentence.text))) {
            trace("step2_open_exhausted", "bounded_card_open");
            finish("Step 2 当前句无法确认展开状态，已暂停。请手动展开当前句后重新开始。");
            return;
        }
        targetText = sentence.text;
        cardTarget = traversal.key(targetText);
        trace("step2_pick", "collapsed|index=" + cardOrdinal(cardTarget)
                + "|visible=" + page.cards.visibleScore(sentence.text)
                + "|score=" + page.state.score + "|media=" + page.state.recording);
        cardWindow = cap.window;
        formerOwner = page.cards.current == null ? "" : page.cards.current.text;
        foldedLayout = foldedRows(page.cards, sentence);
        sawTargetOpen = false;
        openRetryAt = 0;
        scoreSettleAt = 0;
        step2Open.begin(cardTarget, now());
        transitionTo(Phase.OPENING_CARD);
        notice("正在展开目标句（只点击一次，等待录音控件）…");
        waitForCard(cap, page);
    }

    private void waitForCard(CampusService.Capture cap, TrainingPage page) {
        // Use a fresh tree, not a cached pre-tap page, to acknowledge the toggle.
        CampusService.Capture fresh = service.capture(true);
        if (fresh != null && fresh.window == cardWindow && packageName.equals(fresh.packageName)) {
            cap = fresh;
            page = trainingPage(fresh);
        }
        boolean valid = fresh != null && fresh == cap && cap.window == cardWindow
                && packageName.equals(cap.packageName) && !cap.page.blocked
                && page.kind == TrainingPage.Kind.STEP_2
                && page.cards != null && !page.state.protectedPage && bound(cap,page);
        SpeakingCards cards = valid ? page.cards : null;
        PageModel.Line target = null;
        if (cards != null && !cards.ambiguous(targetText)) {
            PageModel.Bounds viewport = service.trainingCardViewport(cap, cards);
            if (viewport != null) {
                for (PageModel.Line line : cards.sentences) {
                    if (line.text.equals(targetText) && line.bounds.y() >= viewport.top
                            && line.bounds.y() < viewport.bottom) { target = line; break; }
                }
            }
        }
        boolean matches = cards != null && cards.current != null
                && targetText.equals(cards.current.text) && !cards.ambiguous(targetText);
        if (matches) sawTargetOpen = true;
        if (step2Open.attempted() && !foldedLayout.isEmpty() && valid
                && !foldedLayout.equals(foldedRows(cards, target))) foldedLayout = "";
        boolean resultPassed = matches && accepted(page);
        boolean ready = matches && (resultPassed || page.microphone() != null);
        Step2OpenGate.Move move = step2Open.inspect(now(), target != null, matches, ready);
        if (move == Step2OpenGate.Move.TAP_ONCE) {
            if (now() < openRetryAt || page.state.loading || page.recording() || service.campusRecordingActive()) return;
            if (!step2Retry.opening(cardTarget)) {
                finish("第 " + cardOrdinal(cardTarget) + " 句无法展开，点击没有送达，已停止重试。");
                return;
            }
            boolean dispatched = actTrainingTap(cap, target.bounds);
            // 系统拒绝派发时可以重新定位。已派发就锁住标题，防止第二次点按收起卡片。
            if (dispatched) step2Open.markAttempted();
            openRetryAt = now() + 550;
            trace("step2_open_once", "index=" + cardOrdinal(cardTarget) + "|dispatched=" + dispatched);
            notice(dispatched ? "正在等第 " + cardOrdinal(cardTarget) + " 句展开…" : "触摸未送达，正在重新定位这句…");
            schedule(400);
            return;
        }
        if (move == Step2OpenGate.Move.READY) {
            // 已展开卡片带"重录"按钮、分数为空或是 0（U校园 分数环初始占位/动画中）：
            // 先等一会儿分数稳定，别把已经达标的卡片当成未评分重录一遍。
            boolean placeholderScore = page.state.score.isEmpty()
                    || page.state.score.matches("0+(?:\\.0+)?");
            if (!resultPassed && cards != null && cards.current != null && cards.currentRedo() != null
                    && placeholderScore && !page.recording()
                    && page.state.recording != USpeakingEngine.Media.SCORING
                    && page.state.recording != USpeakingEngine.Media.SAVING) {
                if (scoreSettleAt == 0) {
                    scoreSettleAt = now();
                    trace("step2_score_settle", "wait index=" + cardOrdinal(cardTarget));
                }
                if (now() - scoreSettleAt < 3000) { schedule(300); return; }
            }
            scoreSettleAt = 0;
            trace("step2_open_confirmed", "ready=" + ready + "|score=" + page.state.score);
            sweep.deferred.remove(cardTarget);
            step2Open.clear();
            if (resultPassed) {
                foundBottom = false;
                sweep.confirm(cardTarget);
                resumeRoute();
                return;
            }
            observeExistingScore(page);
            // 次数上限交给持久断点在 prepare() 里处理；进程内 scores 在重启后会清零，不能据此终止整轮。
            // 继续处理刚确认的句子，不再二次选择卡片。
            final String selected = targetText;
            prepare(cap, page, ignored -> selected);
            return;
        }
        if (move == Step2OpenGate.Move.TIMEOUT) {
            // 页面已在录音中（可能已点开）：有音频就接管播放；没有就等它结束再重试，别直接结束。
            if (page.recording() || service.campusRecordingActive()) {
                if (audio.preparedDurationMs() > 0) {
                    transitionTo(Phase.SPEAKING);
                    recordAt = now();
                    trace("step2_takeover_play_open", "prepared=" + audio.preparedDurationMs());
                    notice("录音已确认，正在播放本轮语音。");
                    audio.play(true);
                    schedule(390);
                    return;
                }
                resumeRoute();
                return;
            }
            trace("step2_open_unconfirmed", "attempted=" + step2Open.attempted()
                    + "|target_visible=" + (target != null) + "|matches=" + matches
                    + "|mic=" + (page.microphone() != null)
                    + "|start_nodes=" + (cards == null ? -1 : cards.start.size())
                    + "|redo_nodes=" + (cards == null ? -1 : cards.redo.size()));
            step2Open.clear();
            boolean oldOpen = valid && !formerOwner.isEmpty() && cards.current != null
                    && formerOwner.equals(cards.current.text) && !cards.ambiguous(formerOwner)
                    && page.microphone() != null;
            boolean folded = !foldedLayout.isEmpty() && foldedLayout.equals(foldedRows(cards, target));
            if (valid && target != null && !sawTargetOpen && (oldOpen || folded)
                    && !page.recording() && !page.state.loading && !service.campusRecordingActive()
                    && step2Retry.mayOpen(cardTarget)) {
                trace("step2_relocate", (oldOpen ? "prior_still_open" : "folded_rows") + "|index=" + cardOrdinal(cardTarget));
                // 回到路由重新采集页面，独立计算下一次展开的时限。每句仍共享三次总预算。
                resumeRoute();
                return;
            }
            if (valid && (target == null || matches && page.microphone() == null)
                    && !foundBottom && !page.recording() && !service.campusRecordingActive()) {
                deferCard(cardTarget, "controls_out_of_view");
                return;
            }
            finish("第 " + cardOrdinal(cardTarget) + " 句尚未确认展开或录音按钮，已停止，避免误点收起。");
            return;
        }
        // Even if the visual expansion was not exposed by accessibility, never toggle again.
        schedule(400);
    }

    private void deferCard(String sentence, String reason) {
        sweep.deferred.add(sentence);
        trace("follow_card_deferred", reason);
        notice("暂时未能展开这句，先处理其他卡片…");
        resumeRoute();
    }

    private void cloze(CampusService.Capture cap, TrainingPage page) {
        trace("cloze_enter", "question=" + page.state.question + "|mic=" + (page.microphone() != null)
                + "|step=" + page.state.step + "|screen=" + page.state.screen + "|issue=" + page.state.issue
                + "|kind=" + page.kind);
        observeExistingScore(page);
        // ROUTE does not own a recording. Only WAIT_STOP may stop our own take.
        if (page.recording() || page.recordingHint() != null || service.campusRecordingActive()) {
            waitRoute("当前录音并非本轮发起，请接管或等其结束…", 20000);
            return;
        }
        if (page.state.question <= 0 || page.state.questions < page.state.question) {
            waitRoute("正在核实填空题序号与总题数…", 10000);
            return;
        }
        if (accepted(page)) {
            int number = page.state.question;
            if (number > 0 && number == page.state.questions) {
                completedSection = 0;
                chapter = 1;
                PageModel.Line submit = page.submitExample();
                if (submit == null && now() - routeSince < 2500) {
                    // 刚出分时“提交”按钮可能还没渲染出来，稍等再点，别提前返回导致范例学习未提交、对话未解锁。
                    notice("正在等待提交按钮出现…");
                    return;
                }
                leaveSection(cap, submit == null ? page.action("返回训练", "返回目录", "返回") : submit,
                        next -> next.kind == TrainingPage.Kind.REPORT || next.kind == TrainingPage.Kind.MENU
                                || next.kind == TrainingPage.Kind.CHAT || next.kind == TrainingPage.Kind.CHAT_INTRO
                                || next.kind == TrainingPage.Kind.INSTRUCTIONS,
                        "已完成最后一题，U校园没有显示报告或训练目录。");
            } else {
                open(cap, page.action("下一题"), next -> next.kind == TrainingPage.Kind.STEP_3
                        && next.state.question == number + 1, "没有确认已切换到下一道填空。");
            }
            return;
        }
        if (page.scored() && page.microphone() == null) {
            // A low score without an exposed retake button is not a dead end.
            // The screenshot's last question has an actionable "提交" button.
            PageModel.Line continueButton = page.state.question == page.state.questions
                    ? page.submitExample() : page.action("下一题", "下一步");
            if (continueButton != null) {
                trace("score_no_retake_control", "score=" + page.state.score + "|question=" + page.state.question);
                if (page.state.question == page.state.questions) {
                    completedSection = 0;
                    chapter = 1;
                    leaveSection(cap, continueButton, next -> next.kind == TrainingPage.Kind.REPORT
                                    || next.kind == TrainingPage.Kind.MENU || next.kind == TrainingPage.Kind.CHAT
                                    || next.kind == TrainingPage.Kind.CHAT_INTRO || next.kind == TrainingPage.Kind.INSTRUCTIONS,
                            "已尝试提交最后一题，但 U校园没有切换到报告或下一项。");
                } else {
                    int number = page.state.question;
                    open(cap, continueButton, next -> next.kind == TrainingPage.Kind.STEP_3
                            && next.state.question > number, "未能进入下一道填空题。");
                }
                return;
            }
        }
        if (page.repeatSentence) {
            if (page.repeatHints) {
                // 新题型变体：只有英文提示词，没有中文翻译链接。用提示词 + Step2 读过的同篇文章句子还原整句。
                if (!page.scored() && lastSubmitAt > 0 && now() - lastSubmitAt < 20000) {
                    notice("正在等待 U校园 评分…");
                    return;
                }
                String passage = String.join("\n", passageSentences);
                if (passage.length() > 2500) passage = passage.substring(passage.length() - 2500);
                List<String> candidates = TrainingPage.hintCandidates(passage, page.hintWords);
                trace("cloze_hints", "question=" + page.state.question + "|hints=" + page.hintWords.replace('\n', '|')
                        + "|passage=" + passageSentences.size() + "|matches=" + candidates.size());
                if (candidates.isEmpty()) {
                    // 不能造句：找不到原句时直接报错并停止自动续跑，避免用编造的句子录出低分。
                    restartForbidden = true;
                    finish("复述题没有在 Step2 课文中找到包含提示词的原句，无法确认要复述的句子。"
                            + (passageSentences.isEmpty() ? "本轮还未读过 Step2 的句子。" : ""));
                    return;
                }
                String context = passage;
                prepare(cap, page, retry -> TrainingModel.repeatSentenceHints(config, page, context, retry));
                return;
            }
            // Step 3 新题型「听录音复述句子」：中文提示默认折叠在「（点击查看中文翻译）」里，
            // 先点开提示，再让模型把中文还原成英文补全整句。
            if (!page.translationShown()) {
                PageModel.Line link = page.translationLink();
                if (link == null) {
                    waitRoute("正在等待复述句子的中文翻译提示…", 9000);
                    return;
                }
                trace("cloze_translation", "question=" + page.state.question + "|click");
                open(cap, link, next -> next.kind == TrainingPage.Kind.STEP_3
                                && next.state.question == page.state.question && next.translationShown(),
                        "未能展开中文翻译提示。");
                return;
            }
            if (page.task.isEmpty()) {
                waitRoute("正在等待复述句子的中文提示…", 9000);
                return;
            }
            if (!page.scored() && lastSubmitAt > 0 && now() - lastSubmitAt < 20000) {
                notice("正在等待 U校园 评分…");
                return;
            }
            prepare(cap, page, retry -> TrainingModel.repeatSentence(config, page, retry));
            return;
        }
        if (page.state.question <= 0 || page.task.isEmpty() || !page.hasClozeContext()) {
            waitRoute("正在等待填空题干、中文提示或词库…", 10000);
            return;
        }
        // 评分等待门：刚提交的录音可能还没出分，这期间不要点录音（会打断评分）。
        if (!page.scored() && lastSubmitAt > 0 && now() - lastSubmitAt < 20000) {
            notice("正在等待 U校园 评分…");
            return;
        }
        // 纯生成式流程：从页面句子 + 中文提示翻译出完整英文，本地朗读后录音。
        // 不再依赖点开喇叭（真机上截图识别不到那个按钮）。
        prepare(cap, page, retry -> TrainingModel.cloze(config, page, example, retry));
    }

    private void dialogue(CampusService.Capture cap, TrainingPage page) {
        chapter = 1;
        dialogueProgress.updateCounter(page.state.turns, page.state.turnLimit);
        if (page.dialogueSettingsVisible() && dialogueTextFixStep == 0) {
            // 不是本流程打开的设置弹窗（可能是用户自己开的）：不猜也不改开关，点「取消」关闭后继续。
            PageModel.Line cancel = page.dialogueSettingsCancel();
            if (cancel != null && actTrainingClick(cap, cancel)) {
                trace("dialogue_text_setting", "unexpected_cancel");
                schedule(200);
            } else {
                notice("请先关闭 U校园 的对话设置弹窗…");
                if (now() - routeSince > 12000) finish("U校园 对话设置弹窗一直未关闭。");
            }
            return;
        }
        if (dialogueTextFixStep > 0) {
            continueDialogueTextFix(cap, page);
            return;
        }
        if (dialogueProgress.complete()) {
            if (leaveDialogue(cap, page)) return;
            if (now() - routeSince > 18000) {
                finish("AI 对话已确认 " + dialogueProgress.label() + "，U校园还未显示对话报告。");
                return;
            }
            notice("AI 对话 " + dialogueProgress.label() + " · 正在等 U校园显示报告…");
            return;
        }
        String reply = page.latestReply.trim();
        if (!DialogueProgress.newCaption(lastAi, lastSentAiCount, reply, page.replyCount)) {
            if (tryDialogueTextSetting(cap, page, reply)) return;
            if (now() - routeSince < 13000) {
                notice(reply.isEmpty() ? "正在等 AI 发言显示…" : "已确认上一轮，正在等下一条 AI 发言…");
                return;
            }
            resumeDialogueProblem(cap, page, reply.isEmpty() ? "AI 发言未显示" : "AI 没有发出下一句", false);
            return;
        }
        String key = page.identity();
        if (!lastState.equals(key)) {
            lastState = key;
            stableAt = now();
        }
        if (!reply.equals(chatRecoveryPrompt)) {
            chatRecoveryPrompt = reply;
            dialogueRecoveryMoves = 0;
            nextDialogueRecovery = 0;
            recoveryHasAudio = false;
            dialogueProgress.newPrompt(now());
        }
        waitForDialoguePlayback(page);
        long delay = stableAt + 350 - now();
        if (delay > 0) {
            notice("已读取 AI 发言，正在确认文字…");
            schedule(delay);
            return;
        }
        final String input = (conversationTask.isEmpty() ? "" : "本次对话任务\n" + conversationTask + "\n")
                + (lastExchange.isEmpty() ? "" : "上一轮对话\n" + lastExchange + "\n")
                + "AI 的最新发言\n" + reply;
        trace("chat_prompt", dialogueProgress.label() + "|clip=" + page.clipDuration
                + "|chars=" + reply.length() + "|hold=" + (page.holdControl() != null));
        prepare(cap, page, retry -> TrainingModel.speak(config, true, input, TrainingModel.DIALOGUE_WORDS, retry));
    }

    /**
     * U校园「对话设置 → 文本显示」开关关闭时，AI 消息只剩语音气泡、没有文字。
     * 检测到语音气泡无文字后自动打开文本显示；开关状态用截图判断，避免误把已开的关掉。
     */
    private boolean tryDialogueTextSetting(CampusService.Capture cap, TrainingPage page, String reply) {
        if (dialogueTextFixTried || page.kind != TrainingPage.Kind.CHAT || !reply.isEmpty() || !page.aiVoiceOnly
                || now() - routeSince < 2600) return false;
        PageModel.Bounds gear = page.dialogueSettingsGear(service.trainingWindowWidth(cap));
        if (gear == null) return false;
        if (!actTrainingTap(cap, gear)) return false;
        dialogueTextFixTried = true;
        dialogueTextFixBusy = false;
        dialogueTextFixConfirm = false;
        dialogueTextFixCloseTries = 0;
        dialogueTextFixStep = 1;
        dialogueTextFixAt = now() + 1100;
        dialogueTextFixDeadline = now() + 12000;
        trace("dialogue_text_setting", "open|gear=" + boundsKey(gear));
        schedule(150);
        return true;
    }

    private void continueDialogueTextFix(CampusService.Capture cap, TrainingPage page) {
        if (dialogueTextFixBusy) {
            if (now() <= dialogueTextFixDeadline) { schedule(150); return; }
            trace("dialogue_text_setting", "check_timeout|step=" + dialogueTextFixStep);
            dialogueTextFixBusy = false;
            dialogueTextFixConfirm = false;
            dialogueTextFixStep = 5;
            dialogueTextFixAt = 0;
        }
        boolean open = page.dialogueSettingsVisible();
        if (dialogueTextFixStep < 5 && now() > dialogueTextFixDeadline) {
            trace("dialogue_text_setting", "timeout|step=" + dialogueTextFixStep);
            if (!open) { finishDialogueTextFix(); return; }
            dialogueTextFixConfirm = false;
            dialogueTextFixStep = 5;
            dialogueTextFixAt = 0;
        }
        switch (dialogueTextFixStep) {
            case 1:
                if (!open) {
                    if (now() >= dialogueTextFixAt) {
                        trace("dialogue_text_setting", "open_failed");
                        finishDialogueTextFix();
                    } else schedule(150);
                    return;
                }
                if (now() < dialogueTextFixAt) { schedule(150); return; }
                dialogueTextFixStep = 2;
                dialogueTextFixAt = 0;
                schedule(80);
                return;
            case 2:
            case 4:
                if (!open) { finishDialogueTextFix(); return; }
                if (now() < dialogueTextFixAt) { schedule(100); return; }
                PageModel.Line row = page.dialogueTextRow();
                if (row == null) {
                    trace("dialogue_text_setting", "row_missing");
                    dialogueTextFixConfirm = false;
                    dialogueTextFixStep = 5;
                    dialogueTextFixAt = 0;
                    schedule(80);
                    return;
                }
                final int step = dialogueTextFixStep;
                dialogueTextFixBusy = true;
                trace("dialogue_text_setting", (step == 2 ? "check_initial" : "check_after_toggle") + "|y=" + row.bounds.y());
                service.captureDialogueTextDisplay(cap, row.bounds.y(), enabled -> dialogueTextChecked(step, enabled));
                schedule(160);
                return;
            case 3:
                if (!open) { finishDialogueTextFix(); return; }
                if (now() < dialogueTextFixAt) { schedule(100); return; }
                PageModel.Bounds drag = page.dialogueTextSwitchDrag(service.trainingWindowWidth(cap));
                if (drag == null || !service.trainingDialogueSwipe(cap, drag.left, drag.y(), drag.right, drag.y())) {
                    if (now() > dialogueTextFixDeadline) {
                        trace("dialogue_text_setting", "toggle_failed");
                        dialogueTextFixConfirm = false;
                        dialogueTextFixStep = 5;
                        dialogueTextFixAt = 0;
                    }
                    schedule(120);
                    return;
                }
                trace("dialogue_text_setting", "toggle|drag=" + boundsKey(drag));
                dialogueTextFixStep = 4;
                dialogueTextFixAt = now() + 650;
                schedule(120);
                return;
            case 5:
                if (!open) {
                    dialogueTextFixStep = 6;
                    dialogueTextFixAt = now() + 450;
                    schedule(120);
                    return;
                }
                if (now() < dialogueTextFixAt) { schedule(120); return; }
                PageModel.Line button = dialogueTextFixConfirm ? page.dialogueSettingsConfirm()
                        : page.dialogueSettingsCancel();
                if (button != null && actTrainingClick(cap, button)) {
                    dialogueTextFixCloseTries++;
                    trace("dialogue_text_setting", dialogueTextFixConfirm ? "confirm_click" : "cancel_click");
                    dialogueTextFixStep = 6;
                    dialogueTextFixAt = now() + 600;
                    schedule(120);
                    return;
                }
                if (++dialogueTextFixCloseTries > 8 || now() > dialogueTextFixDeadline + 5000) {
                    trace("dialogue_text_setting", "close_failed");
                    finishDialogueTextFix();
                    return;
                }
                schedule(180);
                return;
            case 6:
                if (open) {
                    if (now() > dialogueTextFixAt + 800 && dialogueTextFixCloseTries < 8) {
                        dialogueTextFixStep = 5;
                        schedule(100);
                    } else if (now() > dialogueTextFixDeadline + 6000) {
                        trace("dialogue_text_setting", "close_timeout");
                        finishDialogueTextFix();
                    } else schedule(150);
                    return;
                }
                if (now() < dialogueTextFixAt) { schedule(120); return; }
                trace("dialogue_text_setting", "done|confirm=" + dialogueTextFixConfirm);
                finishDialogueTextFix();
                return;
            default:
                finishDialogueTextFix();
        }
    }

    private void dialogueTextChecked(int step, Boolean enabled) {
        dialogueTextFixBusy = false;
        if (!active || step != dialogueTextFixStep) return;
        if (step == 2) {
            if (enabled == null) {
                trace("dialogue_text_setting", "check_unknown");
                dialogueTextFixConfirm = false;
                dialogueTextFixStep = 5;
            } else if (enabled) {
                trace("dialogue_text_setting", "already_on");
                dialogueTextFixConfirm = false;
                dialogueTextFixStep = 5;
            } else {
                trace("dialogue_text_setting", "off");
                dialogueTextFixStep = 3;
            }
        } else if (step == 4) {
            if (enabled != null && enabled) {
                trace("dialogue_text_setting", "on_verified");
                dialogueTextFixConfirm = true;
            } else {
                trace("dialogue_text_setting", enabled == null ? "toggle_unknown" : "still_off");
                dialogueTextFixConfirm = false;
            }
            dialogueTextFixStep = 5;
        }
        dialogueTextFixAt = 0;
        schedule(100);
    }

    private void finishDialogueTextFix() {
        dialogueTextFixStep = 0;
        dialogueTextFixBusy = false;
        dialogueTextFixConfirm = false;
        dialogueTextFixCloseTries = 0;
        dialogueTextFixAt = 0;
        dialogueTextFixDeadline = 0;
        // dialogueTextFixTried 保留：同一轮对话里只自动处理一次，失败交给原有超时恢复。
        resumeRoute();
    }

    private void clearDialogueTextFix() {
        dialogueTextFixStep = 0;
        dialogueTextFixBusy = false;
        dialogueTextFixConfirm = false;
        dialogueTextFixCloseTries = 0;
        dialogueTextFixAt = 0;
        dialogueTextFixDeadline = 0;
        dialogueTextFixTried = false;
    }

    private boolean checkReplyPage(CampusService.Capture cap, TrainingPage page) {
        if (cap.window == itemWindow && page.kind == TrainingPage.Kind.UNKNOWN) return true;
        if (sameItem(cap, page)) return true;
        cancelAnswer();
        audio.stop();
        currentSpeech = "";
        trace("reply_route_changed", page.kind.name());
        resumeRoute();
        return false;
    }

    private boolean waitForDialoguePlayback(TrainingPage page) {
        return dialogueProgress.waitBeforeRecording(now(),
                page.state.playback == USpeakingEngine.Media.PLAYING,
                page.state.playback == USpeakingEngine.Media.ENDED, service.campusAudioPlaying(),
                page.holdControl() != null, page.clipDuration);
    }

    private void waitForAudioReady(CampusService.Capture cap, TrainingPage page) {
        if (!checkReplyPage(cap, page)) return;
        if (!sameItem(cap, page)) {
            if (now() > deadline) resumeRoute();
            return;
        }
        if (itemKind == TrainingPage.Kind.CHAT && waitForDialoguePlayback(page)) {
            if (now() > deadline) resumeDialogueProblem(cap, page, "AI 音频播放状态未恢复", false);
            else notice("AI 对话 " + dialogueProgress.label() + " · 回答已备好，正在等对方播完…");
            return;
        }
        startRecording(cap, page);
    }

    private boolean expectedEndPrompt(CampusService.Capture cap, TrainingPage page) {
        // 我们自己刚点了「结束对话」正在导航（NAVIGATING/CHAT）：随后出现的“确认结束对话吗？”确认框、
        // “你认为 AI 表现如何”评价框都是预期内的，允许自动确认。
        return phase == Phase.NAVIGATING && navKind == TrainingPage.Kind.CHAT
                && navWindow == cap.window;
    }

    private boolean leaveDialogue(CampusService.Capture cap, TrainingPage page) {
        if (!dialogueProgress.complete() || page.state.loading || recording(page)) return false;
        PageModel.Line end = page.action("结束对话", "结束对话按钮", "结束本次对话",
                "结束练习", "完成对话", "查看对话报告", "end");
        boolean clicked = end != null && end.enabled && actTrainingNavigate(cap, end, false);
        if (!clicked) {
            // 真机新版对话页左上角结束图标只有无障碍描述 end、整条父链都不可点击，
            // 无障碍节点找不出来；按标题行和屏幕宽度点电源图标兜底。
            PageModel.Bounds icon = page.dialogueEndButton(service.trainingWindowWidth(cap));
            if (icon == null || !actTrainingTap(cap, icon)) return false;
            trace("dialogue_end_fallback", "icon|" + boundsKey(icon));
        }
        completedSection = 1;
        awaitNavigation(cap, page, end != null ? end.text : "end",
                p -> p.kind == TrainingPage.Kind.REPORT || p.kind == TrainingPage.Kind.MENU
                || p.kind == TrainingPage.Kind.FREE, "未打开 AI 对话报告。");
        navCanBack = true;
        return true;
    }

    private void resumeDialogueProblem(CampusService.Capture cap, TrainingPage page, String reason, boolean sending) {
        if (cap == null || cap.page.blocked || page.state.protectedPage || !packageName.equals(cap.packageName)) {
            finish("当前页面不能继续训练。");
            return;
        }
        if (page.kind != TrainingPage.Kind.CHAT) {
            resumeRoute();
            return;
        }
        if (now() < nextDialogueRecovery || hold != null && !hold.finished()) {
            schedule(225);
            return;
        }
        if (!sending && !recoveryHasAudio && phase == Phase.WAIT_RECORD
                && audio.preparedDurationMs() > 0 && !recording(page) && !waitForDialoguePlayback(page)) {
            recoveryHasAudio = true;
            hold = null;
            findingHold = false;
            trace("chat_recovery", "reacquire_same_turn");
            startRecording(cap, page);
            schedule(225);
            return;
        }
        if (dialogueRecoveryMoves == 0) {
            dialogueRecoveryMoves++;
            nextDialogueRecovery = now() + 1800;
            service.capture(true);
            notice(reason + "，正在重新读取本轮…");
            trace("chat_recovery", "refresh");
            schedule(250);
            return;
        }
        if (dialogueRecoveryMoves == 1 && !recording(page)) {
            dialogueRecoveryMoves++;
            String[] labels = sending && page.state.issue == USpeakingEngine.Issue.UPLOAD
                    ? new String[]{"重试上传", "重新发送", "重试"}
                    : new String[]{"显示字幕", "查看文本", "查看文字", "显示原文", "重试加载", "重新加载", "重试"};
            PageModel.Line control = page.action(labels);
            if (control != null && actTrainingClick(cap, control)) {
                nextDialogueRecovery = now() + 6500;
                trace("chat_recovery", "explicit_retry_or_caption");
                notice("已尝试恢复对话，正在等页面更新…");
                schedule(250);
                return;
            }
        }
        if (page.state.loading || recording(page)) {
            if (dialogueRecoveryMoves++ < 4) {
                nextDialogueRecovery = now() + 3500;
                schedule(300);
                return;
            }
            finish(reason + "，U校园仍显示忙碌。已记录当前话轮。");
            return;
        }
        trace("chat_recovery", "remain_on_current_turn");
        finish("AI 对话 " + dialogueProgress.label() + " · " + reason + "。已保留当前话轮。");
    }

    private void report(CampusService.Capture cap, TrainingPage page) {
        int section = completedSection >= 0 ? completedSection : page.isFreeReport() ? 2
                : page.isDialogueReport() ? 1 : chapter;
        if (retryLowReport(cap, page, section)) return;
        if (scores.below(page.reportScore())) {
            trace("report_low_continued", TrainingPage.SECTIONS[section] + "|score=" + page.reportScore());
        } else if (!scores.meets(page.reportScore()) && completedSection < 0) {
            finish("报告未显示可核验的成绩，也没有观察到本轮完成。");
            return;
        }
        if (scores.meets(page.reportScore())) verifiedProgress = true;
        verifiedSections[section] = true;
        if (section == 2) {
            roundPracticed = true;
            finishToHome(cap, page, "已看到自由表达结果，口语训练结束。");
            return;
        }
        chapter = section + 1;
        completedSection = -1;
        leaveSection(cap, page.leaveReport(),
                next -> next.kind == TrainingPage.Kind.MENU || next.kind == TrainingPage.Kind.CHAT
                        || next.kind == TrainingPage.Kind.CHAT_INTRO || next.kind == TrainingPage.Kind.FREE
                        || next.kind == TrainingPage.Kind.INSTRUCTIONS,
                "已看到评价报告，未确认进入下一项。");
    }

    private boolean retryLowReport(CampusService.Capture cap, TrainingPage page, int section) {
        String grade = page.reportScore();
        int previousSection = itemKind == TrainingPage.Kind.CHAT ? 1 : itemKind == TrainingPage.Kind.FREE ? 2 : 0;
        if (platformTimedOut && section == previousSection || section == 1 && dialogueInterrupted) return false;
        if (reportRetested[section] || !scores.below(grade)) return false;
        PageModel.Line retry = page.retestButton();
        if (retry == null) {
            unavailableRetests.add(TrainingPage.SECTIONS[section]);
            return false;
        }
        reportRetested[section] = true;
        retestNavigation = section;
        chapter = section;
        completedSection = -1;
        if (section == 0) {
            step2Retry.reset();
            scores.clearSection("STEP_2|");
            scores.clearSection("STEP_3|");
            pendingRecovered.clear();
            seekingFirst = true;
            foundBottom = false;
            step2Open.clear();
            scroll.reset();
            sweep.reset();
            traversal.reset();
        } else if (section == 1) {
            lastAi = lastState = lastExchange = "";
            lastSentAiCount = 0;
            chatRecoveryPrompt = "";
            dialogueRecoveryMoves = 0;
            nextDialogueRecovery = 0;
            dialogueInterrupted = false;
            dialogueProgress.reset();
            clearDialogueTextFix();
        }
        notice(TrainingPage.SECTIONS[section] + "得分 " + grade + "，正在自动复测…");
        open(cap, retry, next -> next.kind != TrainingPage.Kind.REPORT && enteredSection(next), "未能进入复测。");
        return true;
    }

    private interface Answer { String get(Consumer<String> retrying) throws Exception; }

    private static final class Reply {
        final String text, failure;
        Reply(String text, String failure) { this.text = text; this.failure = failure; }
    }

    /** 新题的单一重置入口：防止上一题的标志绊住下一题（审查确认的结构性问题）。 */
    private void resetTurn() {
        recordRetryRounds = 0;
        lastMicClickAt = 0;
        targetAdvancedWhileSpeaking = false;
        lastSubmitAt = 0;
        stopConfirmed = false;
        platformTimedOut = false;
        timeoutDismissed = false;
        recordAt = 0;
    }

    /** 未决录音自动恢复只能在页面静止且没有麦克风活动时进行。 */
    private boolean step2PageIdle(TrainingPage page) {
        USpeakingEngine.Media media = page.state.recording;
        return !page.recording() && !page.state.loading
                && media != USpeakingEngine.Media.PREPARING
                && media != USpeakingEngine.Media.RECORDING
                && media != USpeakingEngine.Media.SCORING
                && media != USpeakingEngine.Media.SAVING
                && !service.campusRecordingActive();
    }

    private void prepare(CampusService.Capture cap, TrainingPage page, Answer content) {
        if (page.kind == TrainingPage.Kind.STEP_2) {
            boolean boundOk = bound(cap, page) && cardTarget.equals(traversal.key(page.identity()));
            boolean selected = boundOk && checkpoint.select(traversal.prefix(cardTarget));
            if (!selected && boundOk) {
                // 上次录音已派发但未结算：页面静止时按“已用一次”自动恢复一次，
                // 但不能越过三次上限；页面仍在录音/评分或本轮已经恢复过则保留暂停。
                if (checkpoint.pending() && checkpoint.used() < Step2RetryGuard.MAX_RECORD_ATTEMPTS
                        && !pendingRecovered.contains(cardTarget) && step2PageIdle(page)) {
                    boolean resolved = checkpoint.resolvePending();
                    if (resolved) {
                        pendingRecovered.add(cardTarget);
                        selected = checkpoint.select(traversal.prefix(cardTarget));
                    }
                    trace(resolved ? "step2_pending_resolved" : "step2_pending_blocked",
                            "index=" + cardOrdinal(cardTarget) + "|used=" + checkpoint.used());
                } else if (checkpoint.pending()) {
                    trace("step2_pending_blocked", "index=" + cardOrdinal(cardTarget)
                            + "|used=" + checkpoint.used()
                            + (checkpoint.used() >= Step2RetryGuard.MAX_RECORD_ATTEMPTS ? "|limit" : "|busy_or_recovered"));
                }
            }
            // 已录满三次且页面已经给出分数：按封顶低分继续，不能因为 pending/次数上限终止整轮。
            if (!selected && boundOk && checkpoint.used() >= Step2RetryGuard.MAX_RECORD_ATTEMPTS
                    && page.scored()) {
                sweep.confirm(cardTarget);
                if (scores.belowStep2(page.state.score)) {
                    sweep.low.add(cardTarget);
                    trace("step2_low_limit", "index=" + cardOrdinal(cardTarget)
                            + "|attempts=" + checkpoint.used() + "|persisted|score=" + page.state.score);
                    notice("第 " + cardOrdinal(cardTarget) + " 句已录三次，保留实际分数并继续。");
                } else {
                    trace("step2_cap_pass", "index=" + cardOrdinal(cardTarget)
                            + "|used=" + checkpoint.used() + "|score=" + page.state.score);
                }
                foundBottom = false;
                resumeRoute();
                return;
            }
            if (!selected) {
                finish("当前句上次录音结果待核实或已用完次数。请人工检查，必要时在「API 与语音」重置本机次数。");
                return;
            }
            if (!step2Retry.begin(cardTarget)) {
                trace("step2_take_blocked", "already_in_flight_or_exhausted");
                finish("Step 2 当前句已有录音事务或已达重试上限，已停止重复展开/录音。");
                return;
            }
            // New take even on the same sentence. Never inherit recordAt or scoring evidence.
            recordAt = 0;
            targetAdvancedWhileSpeaking = false;
            recordRetryRounds = 0;
            micFallbackPending = false;
            takeTicket = step2Result.begin(cardTarget,cap.window,page.state.score);
            redoRequested = false;
            lostCardAt = -1;
            lastMicClickAt = 0;
            trace("step2_take_begin", "index=" + cardOrdinal(cardTarget) + "|prior_score=" + page.state.score);
        }
        String selectedId = page.kind == TrainingPage.Kind.STEP_2 ? cardTarget : page.identity();
        boolean retry = itemKind == page.kind && item.equals(selectedId) && !currentSpeech.isEmpty();
        if (!retry) resetTurn();
        item = selectedId;
        itemWindow = cap.window;
        itemKind = page.kind;
        itemTurn = page.state.turns;
        itemQuestion = page.state.question;
        itemTotal = page.state.questions;
        platformTimedOut = timeoutDismissed = false;
        activeReply = page.latestReply;
        aiCountAtSend = page.replyCount;
        outgoingBeforeSend = page.sentVoiceCount;
        outgoingObserved = false;
        previousScore = page.state.score;
        sawScoring = false;
        scoreReadyAt = 0;
        audioRetried = false;
        networkRetried = false;
        chatSentAt = -1;
        chatSendRetried = false;
        audio.warmUp();
        if (retry) {
            prepareSpeech(currentSpeech);
            return;
        }
        if (itemKind == TrainingPage.Kind.STEP_2) {
            prepareSpeech(targetText);
            return;
        }
        currentSpeech = "";
        requestReply(content);
    }

    private void requestReply(Answer content) {
        // 覆盖模型内部自动重试的总时长：CHAT 2×18s=36s，FREE 2×28s，留出余量，避免到点误判超时后又自动重启白烧额度。
        long timeout = itemKind == TrainingPage.Kind.CHAT ? 45000 : itemKind == TrainingPage.Kind.FREE ? 75000 : 150000;
        pendingAnswer = content;
        if (networkIsDown()) {
            if (networkRetried) failReply("网络再次断开，当前任务已暂停。");
            else waitForConnection();
            return;
        }
        transitionTo(Phase.GENERATING_REPLY);
        deadline = now() + timeout;
        notice(itemKind == TrainingPage.Kind.CHAT ? "AI 对话 " + dialogueProgress.label() + " · 正在准备本轮回答…"
                : "正在根据当前题目生成英文回答…");
        if (!safety.takeModel(now())) { finish("文本模型请求预算已耗尽。"); return; }
        int request = ++replyGeneration;
        answerRequest = ModelClient.WORK.submit(() -> {
            try {
                String answer = content.get(reason -> ui.post(() -> {
                    if (active && phase == Phase.GENERATING_REPLY && request == replyGeneration) {
                        trace("model_retry", reason);
                        notice("文本模型正在自动重试当前任务…");
                    }
                }));
                ui.post(() -> receiveReply(request, new Reply(answer, null)));
            } catch (Exception e) {
                String failure = "文本模型：" + ModelClient.message(e);
                ui.post(() -> receiveReply(request, new Reply(null, failure)));
            }
        });
    }

    private void receiveReply(int generation, Reply reply) {
        if (!active || phase != Phase.GENERATING_REPLY || generation != replyGeneration) return;
        answerRequest = null;
        resolvedReply = reply;
        schedule(0);
    }

    private void waitForReply(CampusService.Capture cap, TrainingPage page) {
        if (!checkReplyPage(cap, page)) return;
        if (itemKind == TrainingPage.Kind.CHAT && page.kind == itemKind) waitForDialoguePlayback(page);
        if (resolvedReply != null && sameItem(cap, page)) {
            Reply reply = resolvedReply;
            resolvedReply = null;
            if (reply.failure != null) replyFailure(reply.failure);
            else {
                pendingAnswer = null;
                prepareSpeech(reply.text);
            }
            return;
        }
        if (now() > deadline) replyFailure("文本模型生成回答超时，请检查 API 或网络。");
    }

    private void replyFailure(String message) {
        cancelAnswer();
        if (!networkRetried && networkIsDown()) {
            waitForConnection();
            return;
        }
        failReply(message);
    }

    private boolean networkIsDown() {
        ConnectivityManager manager = service.getSystemService(ConnectivityManager.class);
        return manager != null && manager.getActiveNetwork() == null;
    }

    private void waitForConnection() {
        networkRetried = true;
        transitionTo(Phase.WAIT_NETWORK);
        deadline = now() + 40000;
        notice("网络已断开，等待恢复后继续当前题…");
        schedule(0);
    }

    private void waitForNetwork(CampusService.Capture cap, TrainingPage page) {
        if (!checkReplyPage(cap, page)) return;
        if (!networkIsDown() && page.kind != TrainingPage.Kind.UNKNOWN) {
            requestReply(pendingAnswer);
        } else if (now() >= deadline) failReply("网络长时间未恢复，当前任务已暂停。");
    }

    private void failReply(String message) {
        modelReplyFailed = true;
        trace("model_error", message);
        CampusService.Capture fresh = monitor.trainingCapture();
        if (itemKind == TrainingPage.Kind.CHAT && fresh != null && !fresh.page.blocked) {
            TrainingPage current = trainingPage(fresh);
            if (current.state.protectedPage) { finish(message); return; }
            if (phase != Phase.ROUTE) {
                transitionTo(Phase.ROUTE);
                routeSince = now() - 10000;
            }
            lastAi = activeReply;
            lastSentAiCount = aiCountAtSend;
            resumeDialogueProblem(fresh, current, "未能生成本轮回答", false);
            return;
        }
        finish(message);
    }

    boolean stoppedOnModelReply() { return modelReplyFailed; }

    private void cancelAnswer() {
        replyGeneration++;
        resolvedReply = null;
        if (answerRequest != null) {
            answerRequest.cancel(true);
            answerRequest = null;
        }
    }

    private void prepareSpeech(String speech) {
        currentSpeech = speech;
        transitionTo(Phase.PREPARING_AUDIO);
        boolean interactive = itemKind == TrainingPage.Kind.CHAT || itemKind == TrainingPage.Kind.FREE;
        // 个人音色 interactive 超时为 30s（TrainingAudio），这里留 3s 余量。
        deadline = now() + (interactive ? 33000 : 150000);
        notice("正在准备" + audio.voiceDescription() + "…");
        audio.prepare(speech, interactive);
    }

    @Override public void ready(int durationMs) {
        if (!active || phase != Phase.PREPARING_AUDIO) return;
        // The scheduler validates the current question before starting recording.
        // A transient WebView frame must not discard a completed synthesis callback.
        android.util.Log.i("CPB-T", "speech_ready kind=" + itemKind.name()
                + " words=" + TrainingWave.wordCount(currentSpeech) + " duration_ms=" + durationMs);
        if (TrainingWave.implausiblyShort(currentSpeech, durationMs)) {
            if (audioRetried) {
                finish("生成的朗读明显过短，已暂停。麦克风尚未开启。");
                return;
            }
            audioRetried = true;
            if (audio.usingPersonalVoice()) audio.switchToPresetVoice();
            else audio.stop();
            prepareSpeech(currentSpeech);
            notice("朗读音频过短，正在重新生成…");
            return;
        }
        if (TrainingWave.implausiblyLong(currentSpeech, durationMs)) {
            if (audioRetried) {
                finish("生成的朗读异常过长（可能是逐字母朗读），已暂停。麦克风尚未开启。");
                return;
            }
            audioRetried = true;
            if (audio.usingPersonalVoice()) audio.switchToPresetVoice();
            else audio.stop();
            prepareSpeech(currentSpeech);
            notice("朗读音频异常过长，正在重新生成…");
            return;
        }
        trace("audio_prepared", audio.voiceDescription() + "|" + durationMs + "ms");
        transitionTo(Phase.AUDIO_READY);
        deadline = now() + 45000;
        notice("语音已备好，正在确认录音入口…");
        schedule(0);
    }

    private void startRecording(CampusService.Capture cap, TrainingPage page) {
        // 填空/自由表达：语音没准备好就绝不开录，否则录进去的是静音，平台会判超时/无声音。
        if ((itemKind == TrainingPage.Kind.STEP_3 || itemKind == TrainingPage.Kind.FREE)
                && audio.preparedDurationMs() <= 0) {
            notice("正在准备语音，准备好后再开始录音…");
            transitionTo(Phase.PREPARING_AUDIO);
            deadline = now() + 30000;
            schedule(600);
            return;
        }
        transitionTo(Phase.WAIT_RECORD);
        turnStartedAt = now();
        deadline = now() + (itemKind == TrainingPage.Kind.CHAT ? 14000 : 12000);
        startAttempts = 0;
        stopConfirmed = false;
        nextStartAttempt = now();
        targetAdvancedWhileSpeaking = false;
        notice(itemKind == TrainingPage.Kind.CHAT ? "语音已备好，正在定位「按住说话」…"
                : "正在打开麦克风，等待 U校园显示录音中…");
        if (itemKind == TrainingPage.Kind.CHAT) {
            service.setOverlayPassthrough(true);
            startChatHold(cap, page);
        } else tryMicrophone(cap, page);
    }

    private void retryChatHold(CampusService.Capture cap, TrainingPage page) {
        if (findingHold && now() >= holdRequestUntil) findingHold = false;
        if (findingHold || waitForDialoguePlayback(page)) return;
        if (hold != null && !hold.finished()) {
            if (now() - holdBeganAt >= 3000 && hold.isHolding() && !recording(page)) {
                trace("chat_hold_unconfirmed", String.valueOf(startAttempts));
                hold.cancel();
            }
            return;
        }
        if (startAttempts >= MIC_ATTEMPTS) { deadline = now() - 1; return; }
        CampusService.Capture fresh = service.capture();
        if (fresh != null && fresh.window == cap.window) startChatHold(fresh, trainingPage(fresh));
    }

    private void startChatHold(CampusService.Capture cap, TrainingPage page) {
        if (!sameItem(cap, page) || page.chatHolding()) return;
        PageModel.Bounds touch = service.trainingHoldBounds(cap, page.holdControl());
        if (touch != null && startAttempts == 0 && !recoveryHasAudio) {
            beginChatTouch(cap, touch);
            return;
        }
        findingHold = true;
        holdRequestUntil = now() + 2500;
        final TrainingSafety.Ticket ticket = scopeTicket(cap, 2500);
        service.captureTrainingControl(cap, false, discovered -> ui.post(() -> {
            if (!safety.current(ticket, now())) return;
            findingHold = false;
            if (phase != Phase.WAIT_RECORD) return;
            CampusService.Capture fresh = freshFor(ticket);
            if (fresh == null) return;
            TrainingPage current = trainingPage(fresh);
            if (!sameItem(fresh, current) || current.chatHolding()) return;
            PageModel.Bounds target = discovered == null ? touch : discovered;
            if (target != null) beginChatTouch(fresh, target);
            else nextStartAttempt = now() + MIC_RETRY_MS;
        }));
    }

    private void beginChatTouch(CampusService.Capture cap, PageModel.Bounds target) {
        if (phase != Phase.WAIT_RECORD || startAttempts >= MIC_ATTEMPTS) return;
        CampusService.Capture checked = arbitrate(cap, "start_chat_hold", 250);
        if (checked == null) return;
        TrainingPage ready = trainingPage(checked);
        if (!sameItem(checked, ready) || recording(ready) || waitForDialoguePlayback(ready)) return;
        final int holdSessionWindow = checked.window;
        final String holdItem = item;
        final int holdTurn = itemTurn;
        final TrainingHold[] owner = new TrainingHold[1];
        int index = startAttempts++;
        int x = target.left + (target.right - target.left) * (index == 0 ? 50 : index == 1 ? 62 : 38) / 100;
        nextStartAttempt = now() + 1600;
        if (!service.trainingPoint(cap, x, target.y())) {
            trace("record_press", "point_unavailable|" + startAttempts);
            return;
        }
        notice(index == 0 ? "正在按住说话，等待录音提示…" : "还未确认录音，正在重新按住说话…");
        // Android 16 会取消注入的续段手势（长按刚按下就被取消），改为一次性整段按住：
        // 时长 = 英语音频时长 + 3 秒缓冲（5~55 秒），播完自然抬手即"松开发送"。
        long audioMs = audio.preparedDurationMs();
        // 兜底：个别机型会把合成 WAV 的时长报成超大值（真机见过 89478480ms），
        // 若超出按词数估算的合理上限，就按估算值计算长按时长，避免一直按住不松手。
        int spokenWords = TrainingWave.wordCount(currentSpeech);
        long plausibleCap = Math.max(15000L, spokenWords * 1200L + 5000L);
        if (audioMs > plausibleCap) {
            trace("hold_duration_capped", "audio_ms=" + audioMs + "|cap=" + plausibleCap);
            audioMs = plausibleCap;
        }
        long holdMs = audioMs > 0 ? Math.min(Math.max(audioMs + 3000L, 5000L), 55000L) : 0;
        hold = new TrainingHold(service, ui, holdSessionWindow, target, x, () -> {
            if (!active || hold != owner[0] || itemWindow != holdSessionWindow
                    || itemTurn != holdTurn || !item.equals(holdItem)) return;
            if (phase == Phase.WAIT_RECORD) {
                trace("record_gesture_cancelled", "reacquire");
                hold = null;
                nextStartAttempt = now();
                schedule(150);
            } else if (phase == Phase.SPEAKING) {
                trace("record_gesture_interrupted", "wait_for_audio_completion");
            } else if (phase == Phase.WAIT_RESULT) {
                trace("record_release_interrupted", "send_was_not_acknowledged");
                schedule(0);
            } else if (!platformTimedOut) error("AI 对话的按住录音中断。");
        }, holdMs);
        owner[0] = hold;
        boolean dispatched = hold.start();
        holdBeganAt = now();
        trace("record_press", (dispatched ? "dispatched|" : "rejected|") + startAttempts);
        if (!dispatched) nextStartAttempt = now() + 400;
    }

    private void tryMicrophone(CampusService.Capture cap, TrainingPage page) {
        if (phase != Phase.WAIT_RECORD || !sameItem(cap, page) || recording(page)
                || startAttempts >= MIC_ATTEMPTS) return;
        if (micFallbackPending && now() < micFallbackUntil) return;
        micFallbackPending = false;
        PageModel.Line mic = page.microphone();
        if (mic == null && itemKind == TrainingPage.Kind.STEP_2) return;
        boolean follow = itemKind == TrainingPage.Kind.STEP_2;
        if (follow && lastMicClickAt > 0) return;
        if (follow && !checkpoint.reserve()) { finish("逐句断点未能保存，已停止开麦。"); return; }
        int attempt = ++startAttempts;
        boolean pressed = mic != null && actPressFollowMicrophone(cap, mic, attempt > 1);
        trace("mic_click", "n=" + attempt + "|pressed=" + pressed);
        if (pressed) lastMicClickAt = now();
        if (itemKind == TrainingPage.Kind.STEP_2) {
            if (!(pressed ? step2Result.sent(takeTicket) : checkpoint.settle(false))) {
                finish("开麦事务异常，请接管核对。"); return;
            }
            if (pressed) redoRequested = SpeakingCards.redoControl(mic.text);
            trace("step2_record_entry", (SpeakingCards.redoControl(mic.text) ? "redo" : "start")
                    + "|attempt=" + attempt + "|dispatched=" + pressed);
            // The current-card exact control is safer than a whole-screen detector.
            // If the card collapses, wait for it to stabilize; do not toggle its header.
            nextStartAttempt = now() + MIC_RETRY_MS;
            return;
        }
        // One screenshot fallback per attempt, only after the prior action has settled.
        micFallbackPending = true;
        micFallbackUntil = now() + 3500;
        nextStartAttempt = micFallbackUntil;
        final TrainingSafety.Ticket ticket = scopeTicket(cap, 3500);
        ui.postDelayed(() -> {
            CampusService.Capture fresh = freshFor(ticket);
            if (!canAcquireMic(fresh)) {
                if (safety.current(ticket, now())) micFallbackPending = false;
                return;
            }
            service.captureTrainingRecord(fresh, box -> ui.post(() -> {
                if (!safety.current(ticket, now())) return;
                micFallbackPending = false;
                CampusService.Capture current = freshFor(ticket);
                if (box != null && canAcquireMic(current) && actTrainingTap(current, box)) {
                    lastMicClickAt = now();
                    trace("mic_visual_click", "validated|attempt=" + attempt);
                }
                nextStartAttempt = now() + MIC_RETRY_MS;
                schedule(150);
            }));
        }, pressed ? 1200 : 250);
    }

    private boolean canAcquireMic(CampusService.Capture fresh) {
        if (fresh == null || phase != Phase.WAIT_RECORD
                || hold != null && !hold.finished()) return false;
        TrainingPage current = trainingPage(fresh);
        return sameItem(fresh, current) && !recording(current)
                && (!current.scored() || previousScore.equals(current.state.score))
                && !service.campusRecordingActive() && !current.state.protectedPage;
    }

    @Override public void done() {
        if (!active || phase != Phase.SPEAKING) return;
        safety.progress("audio_complete|" + itemKind + "|" + item + "|" + recordAt, now());
        // 播完关闭当前触点，后续用实际结果决定是否切换。
        if (itemKind == TrainingPage.Kind.CHAT) {
            boolean released = hold != null && hold.releaseToSend();
            chatSentAt = now();
            if (targetAdvancedWhileSpeaking || platformTimedOut) chatSendRetried = true;
            transitionTo(Phase.WAIT_RESULT);
            stopConfirmed = false;
            deadline = now() + 33000;
            notice(released ? "已播完，正在原地松开发送，等待 AI 确认…" : "已播完，正在读取 U校园的对话结果…");
        } else if (targetAdvancedWhileSpeaking) {
            transitionTo(Phase.WAIT_RESULT);
            stopConfirmed = false;
            deadline = now() + 40000;
        } else {
            transitionTo(Phase.WAIT_STOP);
            stopAttempts = submitAttempts = 0;
            stopConfirmed = false;
            nextStopAttempt = now();
            submitRetryAt = 0;
            deadline = now() + 11500;
            notice("已播完，正在结束本次录音…");
        }
        schedule(0);
    }

    @Override public void playbackRecovery(String detail) {
        if (!active || phase != Phase.SPEAKING) return;
        trace("playback_recovery", detail);
        notice(detail);
    }

    @Override public void playbackStarted(String device) {
        if (!active || phase != Phase.SPEAKING) return;
        trace("playback_progress", device);
        notice("正在朗读 · " + device);
    }

    @Override public void error(String message) {
        if (!active) return;
        trace("audio_error", phase.name() + "|" + message);
        boolean personal = audio.usingPersonalVoice();
        boolean sectionAudio = (itemKind == TrainingPage.Kind.STEP_2 || itemKind == TrainingPage.Kind.STEP_3)
                && phase == Phase.PREPARING_AUDIO;
        boolean canRetry = !audioRetried && (sectionAudio || itemKind == TrainingPage.Kind.CHAT
                && (phase == Phase.PREPARING_AUDIO || phase == Phase.SPEAKING)
                || itemKind == TrainingPage.Kind.FREE && phase == Phase.PREPARING_AUDIO && personal);
        if (!canRetry) {
            CampusService.Capture fresh = monitor.trainingCapture();
            if (itemKind == TrainingPage.Kind.CHAT && fresh != null && !fresh.page.blocked) {
                if (hold != null && !hold.finished()) hold.cancel();
                transitionTo(Phase.ROUTE);
                routeSince = now() - 10000;
                lastAi = activeReply;
                lastSentAiCount = aiCountAtSend;
                resumeDialogueProblem(fresh, trainingPage(fresh), "本轮语音播放失败", false);
            } else finish(message);
            return;
        }
        audioRetried = true;
        // 系统 TTS 在部分手机（含本机）初始化直接失败，回退过去必然无声。
        // 改为预置音色重试，仍然是云端语音，成功率更高。
        if (personal) audio.switchToPresetVoice();
        else audio.stop();
        if (phase == Phase.SPEAKING && hold != null) hold.cancel();
        transitionTo(Phase.RECOVER_AUDIO);
        deadline = now() + 6500;
        notice(personal ? "个人音色生成失败，改用预置音色重试…"
                : "语音失败，正在恢复本轮并重试…");
        schedule(0);
    }

    private void recoverAudio(CampusService.Capture cap, TrainingPage page) {
        if (!checkReplyPage(cap, page)) return;
        boolean ready = page.kind == TrainingPage.Kind.FREE && itemKind == TrainingPage.Kind.FREE && page.microphone() != null
                || page.kind == TrainingPage.Kind.CHAT && sameItem(cap, page) && !page.chatHolding()
                    && (hold == null || hold.finished())
                || (itemKind == TrainingPage.Kind.STEP_2 || itemKind == TrainingPage.Kind.STEP_3)
                    && page.kind == itemKind && sameItem(cap, page) && page.microphone() != null
                    && !page.recording() && (hold == null || hold.finished());
        if (ready) {
            hold = null;
            prepareSpeech(currentSpeech);
        } else if (now() > deadline) {
            finish("U校园未恢复到待录音状态，已暂停本轮重试。");
        }
    }

    private String foldedScore(CampusService.Capture cap, TrainingPage page) {
        if (itemKind != TrainingPage.Kind.STEP_2 || page.kind != itemKind || itemWindow != cap.window
                || stopAttempts == 0 || recordAt <= 0 || platformTimedOut || page.state.loading
                || page.state.issue != USpeakingEngine.Issue.NONE || page.cards == null
                || !bound(cap,page) || page.cards.current != null || !item.equals(traversal.key(targetText)) || page.recording()
                || page.state.recording == USpeakingEngine.Media.SCORING
                || page.state.recording == USpeakingEngine.Media.SAVING || service.campusRecordingActive()) return "";
        return page.cards.visibleScore(targetText);
    }

    private boolean stopAcknowledged(CampusService.Capture cap, TrainingPage page) {
        if (!foldedScore(cap, page).isEmpty()) return true;
        if (page.kind == TrainingPage.Kind.REPORT) return true;
        if (itemKind == TrainingPage.Kind.STEP_2 && page.kind == TrainingPage.Kind.STEP_3) return true;
        if (page.kind == TrainingPage.Kind.MENU) {
            return itemKind == TrainingPage.Kind.FREE && page.hasReportFor("自由表达")
                    || itemKind == TrainingPage.Kind.STEP_3 && itemQuestion > 0 && itemQuestion == itemTotal
                    && page.hasReportFor("范例学习");
        }
        return sameItem(cap, page) && !page.recording() && (page.recordingEnded()
                || stopAttempts > 0 && page.action("提交录音", "提交作答", "保存并提交") != null);
    }

    private void waitForStop(CampusService.Capture cap, TrainingPage page) {
        if (stopAcknowledged(cap, page)) {
            if (itemKind == TrainingPage.Kind.STEP_2 &&
                    (service.campusRecordingActive() || !step2Result.stopped(takeTicket,now()))) return;
            trace("stop_ack", page.kind + "|rec=" + page.recording());
            transitionTo(Phase.WAIT_RESULT);
            deadline = now() + (itemKind == TrainingPage.Kind.STEP_2 ? Step2Result.LIMIT_MS : 90000);
            notice("录音已结束，正在等提交或评分确认…");
            result(cap, page);
            return;
        }
        if (advanceAfterOfficialTimeout(cap, page)) return;
        if (now() >= deadline) {
            finish("语音已播完，但 U校园未确认停止录音，流程暂停在当前题。");
            return;
        }
        if (now() < nextStopAttempt || !sameItem(cap, page) || !page.recording()) return;
        if (stopAttempts >= 3) {
            // 停止键三次都没生效：立即结束并释放，不再空等到 deadline（否则像卡死）。
            trace("stop_exhausted", "rec=true|kind=" + page.kind);
            finish("页面仍在录音，已停止重试并释放触摸。");
            return;
        }
        CampusService.Capture fresh = service.capture(true);
        if (fresh == null) return;
        TrainingPage current = trainingPage(fresh);
        if (!sameItem(fresh, current) || !current.recording()) return;
        trace("stop_attempt", "n=" + stopAttempts + "|rec=" + current.recording() + "|kind=" + current.kind);
        actTrainingStop(fresh, current, stopAttempts++ > 0);
        if (stopAttempts == 2) notice("页面仍在录音，已改用触摸停止键…");
        nextStopAttempt = now() + 1500;
    }

    /**
     * Only a stable, ready-to-record UI on the same dialogue turn permits a bounded replay.
     * Never resend during loading/scoring/recording, or after the turn has advanced.
     */
    private boolean replayChatIfNoSend(CampusService.Capture cap, TrainingPage page) {
        if (chatSendRetried || hold == null || !hold.finished()
                || outgoingObserved || hold.sendAcknowledged() || platformTimedOut
                || !sameItem(cap, page) || page.state.loading
                || page.state.issue != USpeakingEngine.Issue.NONE || page.chatHolding()
                || page.holdControl() == null || chatSentAt < 0) return false;
        if (now() - chatSentAt < 1700) return false;
        chatSendRetried = true;
        trace("chat_send_retry", "release_unconfirmed");
        hold = null;
        chatSentAt = -1;
        transitionTo(Phase.PREPARING_AUDIO);
        notice("当前话轮没有收到发送结果，正在自动重试最后一次…");
        prepareSpeech(currentSpeech);
        return true;
    }

    private void result(CampusService.Capture cap, TrainingPage page) {
        if (itemKind == TrainingPage.Kind.STEP_2 && (cap.window != itemWindow || page.kind != itemKind)) {
            finish("本句评分尚未核对，页面已变化，请接管。");
            return;
        }
        if (itemKind == TrainingPage.Kind.CHAT) {
            if (hold != null && !hold.finished()) {
                hold.releaseToSend();
                return;
            }
            if (page.kind == TrainingPage.Kind.CHAT && cap.window == itemWindow) {
                outgoingObserved |= page.sentVoiceCount > outgoingBeforeSend;
                boolean advancedCounter = itemTurn >= 0 && page.state.turns > itemTurn;
                boolean nextCaption = DialogueProgress.newCaption(activeReply, aiCountAtSend, page.latestReply, page.replyCount);
                if (advancedCounter || nextCaption || page.state.turnLimit > 0 && page.state.turns >= page.state.turnLimit) {
                    markDialogueSent(page.state.turns, page.state.turnLimit);
                    return;
                }
                if (replayChatIfNoSend(cap, page)) return;
                if (now() > deadline && !platformTimedOut) {
                    resumeDialogueProblem(cap, page, "本轮发送后未观察到 AI 的下一条发言", true);
                    return;
                }
            } else if (page.kind == TrainingPage.Kind.FREE || page.kind == TrainingPage.Kind.MENU) {
                if (dialogueProgress.complete()) verifiedSections[1] = true;
                else if (page.kind == TrainingPage.Kind.FREE || page.hasReportFor("AI口语对话")) dialogueInterrupted = true;
                hold = null;
                resumeRoute();
                return;
            } else if (page.kind == TrainingPage.Kind.CHAT_INTRO) {
                hold = null;
                resumeRoute();
                return;
            }
        }
        if (!stopConfirmed && submitAttempts > 0 && itemKind != TrainingPage.Kind.CHAT
                && cap.window == itemWindow && !page.endDialoguePrompt() && page.confirmsTrainingAction()
                && actTrainingClick(cap, page.confirmButton())) {
            stopConfirmed = true;
            deadline = now() + 40000;
            return;
        }
        if (targetAdvancedWhileSpeaking && itemKind == TrainingPage.Kind.STEP_3 && page.kind == itemKind
                && page.state.question > itemQuestion) {
            resumeRoute();
            return;
        }
        if (page.kind == TrainingPage.Kind.REPORT) {
            if (itemKind == TrainingPage.Kind.FREE && TrainingScore.percentage(page.reportScore()) >= 0) {
                int attempt = scores.record(scoreKey(itemKind, item));
                if (attempt >= 2) reportRetested[2] = true;
                if (retryLowReport(cap, page, 2)) return;
            }
            if (itemKind == TrainingPage.Kind.CHAT && !dialogueProgress.complete()) dialogueInterrupted = true;
            completedSection = itemKind == TrainingPage.Kind.FREE ? 2 : itemKind == TrainingPage.Kind.CHAT ? 1 : 0;
            resumeRoute();
            return;
        }
        if (itemKind == TrainingPage.Kind.STEP_3 && itemQuestion > 0 && itemQuestion == itemTotal
                && page.kind == TrainingPage.Kind.MENU && page.hasReportFor("范例学习")) {
            chapter = 1;
            resumeRoute();
            return;
        }
        String folded = foldedScore(cap, page);
        if (!folded.isEmpty() && step2Retry.inFlight(item) && step2Result.accept(takeTicket,item,cap.window,page,folded,now())) {
            trace("step2_folded_result", "index=" + cardOrdinal(item));
            markScore(folded);
            return;
        }
        if (itemKind != TrainingPage.Kind.CHAT && sameItem(cap, page)) {
            boolean scoring = page.state.recording == USpeakingEngine.Media.SCORING
                    || page.state.recording == USpeakingEngine.Media.SAVING;
            if (scoring) sawScoring = true;
            if (!scoring && page.scored() && !recording(page)) {
                if (scoreReadyAt == 0) scoreReadyAt = now();
                if (itemKind == TrainingPage.Kind.STEP_2) {
                    if (recordAt > 0 && !platformTimedOut && step2Retry.inFlight(item)
                            && step2Result.accept(takeTicket,item,cap.window,page,"",now())) markScore(page.state.score);
                } else if (sawScoring || !previousScore.equals(page.state.score)
                        || !platformTimedOut && recordAt > 0 && now() - scoreReadyAt >= 600) markScore(page.state.score);
            } else if (page.submitRecording() != null && submitAttempts < 3 && now() >= submitRetryAt
                    && (!scoring || itemKind == TrainingPage.Kind.FREE)) {
                // 自由表达录完会一直停在“评分中”，需要点「提交」→「确认提交」才会出分，不能干等。
                PageModel.Line submit = page.submitRecording();
                if (submitAttempts++ == 0) actTrainingClick(cap, submit);
                else actTrainingTap(cap, submit.bounds);
                lastSubmitAt = now();
                submitRetryAt = now() + 1450;
                notice("正在提交本题录音，等待 U口语确认…");
            } else if (!scoring && itemKind == TrainingPage.Kind.FREE && page.state.completed) {
                PageModel.Line report = page.action("查看报告", "查看结果", "查看评价");
                if (report != null) {
                    completedSection = 2;
                    open(cap, report, next -> next.kind == TrainingPage.Kind.REPORT || next.kind == TrainingPage.Kind.MENU,
                            "自由表达已提交，未确认打开报告。");
                } else finishToHome(cap, page, "U校园已确认自由表达完成，当前页未显示分数。");
            }
        } else if (itemKind == TrainingPage.Kind.FREE && page.kind == TrainingPage.Kind.MENU) {
            // 确认提交后 U校园 回到口语训练目录（三项都已完成，自由表达显示“报告生成中…”/“查看报告”），
            // 无需等报告出分，直接点返回跳回 U听说 主页面。
            chapter = 2;
            verifiedSections[2] = true;
            verifiedProgress = true;
            finishToHome(cap, page, "口语训练全部完成，已返回 U听说 主页面。");
        }
        if (active && phase == Phase.WAIT_RESULT && advanceAfterOfficialTimeout(cap, page)) return;
        if (active && phase == Phase.WAIT_RESULT && now() > deadline) {
            if (itemKind == TrainingPage.Kind.STEP_2) {
                trace("step2_result_timeout", "same_card=" + sameItem(cap, page)
                        + "|evidence=" + step2Result.evidence());
                sweep.unavailable.add(item);
                finish("第 " + cardOrdinal(item) + " 句录音后未确认新评分。已保留页面，不重发、不跳题。");
                return;
            }
            if (itemKind != TrainingPage.Kind.CHAT && sameItem(cap,page) && resultRetries.add(scoreKey(itemKind,item))) {
                // 评分可能来得慢：先回到路由重新处理本题（cloze 会重新等待/重录），不直接终止。
                trace("result_timeout_retry", itemKind.name());
                notice("没有看到评分，正在重新处理本题…");
                resumeRoute();
                return;
            }
            if (itemKind == TrainingPage.Kind.CHAT) {
                resumeDialogueProblem(cap, page, "U校园未确认本轮结果", true);
            } else finish("未看到本题的新评分，已暂停在这一题。");
        }
    }

    private void markDialogueSent(int reported, int limit) {
        dialogueProgress.updateCounter(-1, limit);
        dialogueProgress.acknowledge(itemTurn, reported);
        lastAi = activeReply;
        lastSentAiCount = aiCountAtSend;
        lastExchange = "AI: " + activeReply + "\nStudent: " + currentSpeech;
        chatRecoveryPrompt = "";
        hold = null;
        verifiedProgress = true;
        trace("chat_advanced", dialogueProgress.label() + "|" + (outgoingObserved ? "outgoing_visible" : "next_reply"));
        resumeRoute();
    }

    private boolean advanceAfterOfficialTimeout(CampusService.Capture cap, TrainingPage page) {
        if (!platformTimedOut || cap.window != itemWindow) return false;
        if (itemKind == TrainingPage.Kind.STEP_3 && page.kind == itemKind
                && itemQuestion > 0 && page.state.question > itemQuestion) {
            resumeRoute();
            return true;
        }
        boolean oldScore = page.scored() && previousScore.equals(page.state.score) && !sawScoring;
        if (recording(page) || page.kind == TrainingPage.Kind.REPORT
                || page.recordingEnded() && !oldScore || page.submitRecording() != null) return false;
        if (!timeoutDismissed && page.state.recordingTimedOut()) {
            PageModel.Line dismiss = page.action("我知道了", "确定", "知道了");
            if (dismiss != null && actTrainingClick(cap, dismiss)) {
                timeoutDismissed = true;
                return true;
            }
        }
        if (!sameItem(cap, page)) return false;
        if (itemKind == TrainingPage.Kind.STEP_2) {
            sweep.timeouts.add(item);
            finish("U校园报告录音超时，请核实本句实际评分。");
            return true;
        }
        if (itemKind == TrainingPage.Kind.STEP_3) {
            PageModel.Line next = page.action("下一题", "下一步");
            if (next == null) return false;
            open(cap, next, p -> p.kind == TrainingPage.Kind.REPORT || p.kind == TrainingPage.Kind.MENU
                    || p.kind == TrainingPage.Kind.STEP_3 && !p.identity().equals(item), "U校园未打开下一项。");
            return true;
        }
        if (itemKind == TrainingPage.Kind.CHAT) {
            resumeDialogueProblem(cap, page, "U校园报告本轮录音超时", true);
            return true;
        }
        finish("U校园已结束本题录音，当前没有新的评分结果。");
        return true;
    }

    private void markScore(String value) {
        if (itemKind == TrainingPage.Kind.STEP_2) {
            if (recordAt <= 0 || !step2Retry.confirmsResult(item) || !checkpoint.settle(true)) {
                trace("step2_score_rejected", "no_confirmed_new_recording");
                finish("Step 2 未确认本轮真实录音，不能把旧评分记成新结果。");
                return;
            }
            trace("step2_new_score", "index=" + cardOrdinal(item) + "|score=" + value
                    + "|evidence=" + step2Result.evidence());
        }
        String key = scoreKey(itemKind, item);
        int attempt = scores.record(key);
        if (itemKind == TrainingPage.Kind.STEP_2) attempt = checkpoint.used();
        if (platformTimedOut) {
            timedOutScores.add(key);
            resumeRoute();
            return;
        }
        verifiedProgress = true;
        if (itemKind == TrainingPage.Kind.STEP_2 && scores.belowStep2(value)) {
            if (attempt >= Step2RetryGuard.MAX_RECORD_ATTEMPTS) {
                sweep.confirm(item);
                sweep.low.add(item);
                foundBottom = false;
                trace("step2_low_limit", "index=" + cardOrdinal(item) + "|attempts=" + attempt);
                notice("第 " + cardOrdinal(item) + " 句已录三次，保留实际分数并继续。");
                resumeRoute();
                return;
            }
            notice("当前句 " + value + " 分，保留当前卡片并准备重录。");
        } else if (itemKind == TrainingPage.Kind.STEP_2) {
            sweep.confirm(item);
            foundBottom = false;
            notice("第 " + cardOrdinal(item) + " 句得到 " + value + " 分，已达标。");
        } else if (!scores.meets(value)) {
            notice("本次 " + value + " 分，低于 " + minimumScore + " 分，"
                    + (attempt == 1 ? "准备重录一次。" : "已记录本次评分，继续检查。"));
        }
        resumeRoute();
    }

    private boolean accepted(TrainingPage page) {
        String key = scoreKey(page.kind, page.identity());
        if (page.kind == TrainingPage.Kind.STEP_2)
            return page.scored() && scores.step2Pass(page.state.score);
        return page.scored() && (timedOutScores.contains(key) || scores.complete(key, page.state.score));
    }

    private void observeExistingScore(TrainingPage page) {
        if (page.kind != TrainingPage.Kind.STEP_2 && page.scored() && !page.identity().isEmpty()) scores.observeExisting(scoreKey(page.kind, page.identity()), page.state.score);
    }

    private static String scoreKey(TrainingPage.Kind kind, String id) { return kind.name() + "|" + id; }

    private boolean sameItem(CampusService.Capture cap, TrainingPage page) {
        return cap.window == itemWindow && packageName.equals(cap.packageName) && page.kind == itemKind
                && (itemKind == TrainingPage.Kind.CHAT
                    ? (page.state.turns < 0 || itemTurn < 0 || page.state.turns == itemTurn)
                      && (!DialogueProgress.newCaption(activeReply, aiCountAtSend, page.latestReply, page.replyCount)
                          || page.chatHolding() || phase == Phase.WAIT_RESULT)
                    : itemKind == TrainingPage.Kind.STEP_2
                        ? bound(cap,page) && item.equals(traversal.key(page.identity()))
                        : item.equals(page.identity()));
    }

    private boolean recording(TrainingPage page) {
        if (page.kind == TrainingPage.Kind.CHAT) {
            return page.chatHolding() || hold != null && !hold.finished() && service.campusRecordingActive();
        }
        return page.recording() || service.campusRecordingActive();
    }

    /** 录音是否已结束（页面文字 + 系统麦克风同时判断）。 */
    private boolean recordingEnded(TrainingPage page) {
        return !service.campusRecordingActive() && !recording(page);
    }

    private void open(CampusService.Capture cap, PageModel.Line control, Predicate<TrainingPage> check, String error) {
        if (control == null || !control.enabled) {
            if (now() - routeSince > 9000) finish(error);
            else { notice("正在重新定位当前页的继续按钮…"); schedule(250); }
            return;
        }
        TrainingPage origin = trainingPage(cap);
        boolean preferTouch = origin.kind == TrainingPage.Kind.HOME || origin.kind == TrainingPage.Kind.MENU
                || origin.kind == TrainingPage.Kind.INSTRUCTIONS;
        boolean dispatched = actTrainingNavigate(cap, control, preferTouch);
        if (!dispatched) {
            if (now() - routeSince > 9500) finish(error);
            else schedule(350);
            return;
        }
        if (origin.kind == TrainingPage.Kind.HOME) homeStarted = true;
        awaitNavigation(cap, origin, control.text, check, error);
    }

    private void leaveSection(CampusService.Capture cap, PageModel.Line control, Predicate<TrainingPage> check, String error) {
        if (control != null) {
            open(cap, control, check, error);
            navCanBack = true;
        } else if (actTrainingBack(cap)) {
            awaitNavigation(cap, trainingPage(cap), "", check, error);
            navRetryAt = Long.MAX_VALUE;
        } else {
            if (now() - routeSince > 9500) finish(error);
            else schedule(350);
        }
    }

    private void awaitNavigation(CampusService.Capture cap, TrainingPage origin, String label,
                                 Predicate<TrainingPage> check, String error) {
        transitionTo(Phase.NAVIGATING);
        navConfirmed = false;
        ratingConfirmed = false;
        navCanBack = false;
        navHome = false;
        navAttempts = 1;
        navKind = origin.kind;
        navOrigin = origin.identity();
        navWindow = cap.window;
        navLabel = label;
        navRetryAt = now() + 2400;
        arrived = check;
        navigationError = error;
        deadline = now() + 14000;
        schedule(225);
    }

    private String semanticPageKey(CampusService.Capture cap, TrainingPage page) {
        String id = page.identity();
        if (page.kind == TrainingPage.Kind.STEP_2) id = traversal.key(id);
        if (page.kind == TrainingPage.Kind.MENU) id = page.menuKey();
        if (page.kind == TrainingPage.Kind.INSTRUCTIONS) id = page.instructionsKey();
        if (page.kind == TrainingPage.Kind.REPORT) id = page.reportScore();
        return cap.packageName + "|" + cap.window + "|" + page.kind.name() + "|" + id;
    }

    private String pageScopeKey(CampusService.Capture cap, TrainingPage page) {
        StringBuilder key = new StringBuilder(semanticPageKey(cap, page))
                .append("|rec=").append(page.recording()).append("|protected=").append(page.state.protectedPage);
        // Geometry fingerprint: do not reuse screenshot coordinates on a changed layout.
        for (PageModel.Line line : page.lines) {
            if (!line.click || line.edit || line.bounds == null) continue;
            PageModel.Bounds b = line.bounds;
            key.append('|').append(line.text.replaceAll("[0-9]+", "#"))
                    .append(':').append(line.enabled).append(':').append(b.left).append(',')
                    .append(b.top).append(',').append(b.right).append(',').append(b.bottom);
        }
        return key.toString();
    }

    private void clearPendingLocators() {
        findingTutorial = false;
        findingTaskNext = false;
        findingHold = false;
        micFallbackPending = false;
    }

    private void observeScope(CampusService.Capture cap, TrainingPage page) {
        String key = pageScopeKey(cap, page);
        if (!key.equals(observedScope)) {
            observedScope = key;
            safety.observe(key);
            clearPendingLocators();
        }
    }

    private void observeBusinessProgress(CampusService.Capture cap, TrainingPage page) {
        // Ignore countdown, coordinates, loading flag and transient page text.
        String milestone = page.kind.name();
        if (page.kind == TrainingPage.Kind.STEP_2)
            milestone += "|confirmed=" + sweep.verified.size() + "|timeout=" + sweep.timeouts.size();
        else if (page.kind == TrainingPage.Kind.STEP_3)
            milestone += "|question=" + page.state.question;
        else if (page.kind == TrainingPage.Kind.CHAT)
            milestone += "|turn=" + page.state.turns;
        else if (page.kind == TrainingPage.Kind.REPORT)
            milestone += "|section=" + completedSection;
        if (page.kind == TrainingPage.Kind.UNKNOWN) return;
        if (sameItem(cap, page) && recording(page)) milestone += "|recording";
        if (sameItem(cap, page) && page.scored()) milestone += "|scored";
        safety.progress(milestone, now());
    }

    private void transitionTo(Phase next) {
        if (phase == next) return;
        Phase prior = phase;
        phase = next;
        safety.enter(next.name(), now());
        clearPendingLocators();
        trace("phase_transition", prior.name() + "->" + next.name() + "|" + safety.summary());
    }

    private TrainingSafety.Ticket scopeTicket(CampusService.Capture cap, long ttl) {
        if (!active || cap == null || !pageScopeKey(cap, trainingPage(cap)).equals(observedScope)) return null;
        return safety.ticket(now(), ttl);
    }

    private CampusService.Capture freshFor(TrainingSafety.Ticket ticket) {
        if (!active || !safety.current(ticket, now())) return null;
        CampusService.Capture fresh = service.capture();
        if (fresh == null || fresh.page.blocked || !packageName.equals(fresh.packageName)) return null;
        TrainingPage page = trainingPage(fresh);
        if (page.state.protectedPage) return null;
        observeScope(fresh, page);
        return safety.current(ticket, now()) ? fresh : null;
    }

    private CampusService.Capture arbitrate(CampusService.Capture cap, String action, long quietMs) {
        if (!active || cap == null || cap.page.blocked) return null;
        // A hold (including an outstanding release) owns the gesture channel.
        boolean owned = (hold != null && !hold.finished()) || phase == Phase.SPEAKING;
        if (owned) { trace("action_rejected", "gesture_owned|" + action); return null; }
        TrainingPage origin = trainingPage(cap);
        boolean needTree = action.equals("stop_record")
                || action.equals("start_record") && itemKind == TrainingPage.Kind.STEP_2;
        CampusService.Capture fresh = needTree ? service.capture(true) : service.capture();
        if (fresh == null || fresh.page.blocked || !packageName.equals(fresh.packageName)) return null;
        TrainingPage current = trainingPage(fresh);
        if (current.kind == TrainingPage.Kind.UNKNOWN || current.state.protectedPage || !pageScopeKey(cap, origin).equals(pageScopeKey(fresh, current))) {
            observeScope(fresh, current);
            trace("action_rejected", "stale_page|" + action);
            return null;
        }
        observeScope(fresh, current);
        if (!safety.takeAction(semanticPageKey(fresh, current) + "|" + phase.name() + "|" + action,
                now(), quietMs, false)) {
            trace("action_rejected", "budget_or_busy|" + action);
            return null;
        }
        trace("action_request", action + "|" + safety.summary());
        return fresh;
    }

    private String boundsKey(PageModel.Bounds b) {
        return b == null ? "none" : b.left + "," + b.top + "," + b.right + "," + b.bottom;
    }

    private PageModel.Line freshLine(CampusService.Capture fresh, PageModel.Line old) {
        if (old == null) return null;
        for (PageModel.Line line : fresh.lines) {
            if (line.text.equals(old.text) && boundsKey(line.bounds).equals(boundsKey(old.bounds))) return line;
        }
        // Synthetic controls may have been found via a screenshot on an unchanged window.
        return old.id == 0 ? old : null;
    }

    private boolean actTrainingNavigate(CampusService.Capture cap, PageModel.Line label, boolean preferTouch) {
        CampusService.Capture fresh = arbitrate(cap, "navigate:" + boundsKey(label.bounds), 250);
        PageModel.Line current = fresh == null ? null : freshLine(fresh, label);
        if (current == null || !current.enabled) return false;
        if (trainingPage(fresh).kind == TrainingPage.Kind.STEP_2) {
            TrainingPage p = trainingPage(fresh);
            PageModel.Bounds visible = p.cards == null ? null : service.trainingCardViewport(fresh,p.cards);
            if (visible == null || !bound(fresh,p) || !foundBottom || !traversal.covered(sweep.verified)
                    || !boundaryFrame.equals(scrollKey(p.cards,visible)) || p.recording() || p.state.loading
                    || service.campusRecordingActive()) return false;
        }
        if (preferTouch && current.bounds != null && service.trainingTap(fresh, current.bounds)) return true;
        return service.trainingClick(fresh, current)
                || !preferTouch && current.bounds != null && service.trainingTap(fresh, current.bounds);
    }

    private boolean actTrainingClick(CampusService.Capture cap, PageModel.Line label) {
        if (label == null) return false;
        CampusService.Capture fresh = arbitrate(cap, "click:" + label.text + "|" + boundsKey(label.bounds), 250);
        PageModel.Line current = fresh == null ? null : freshLine(fresh, label);
        return current != null && service.trainingClick(fresh, current);
    }

    private boolean actTrainingTap(CampusService.Capture cap, PageModel.Bounds bounds) {
        if (bounds == null) return false;
        CampusService.Capture fresh = arbitrate(cap, "tap:" + boundsKey(bounds), 250);
        if (fresh == null) return false;
        if (phase == Phase.OPENING_CARD) {
            TrainingPage latest = trainingPage(fresh);
            if (latest.kind != TrainingPage.Kind.STEP_2 || latest.cards == null
                    || latest.cards.ambiguous(targetText) || latest.recording() || latest.state.loading
                    || latest.identity().equals(targetText) || !bound(fresh,latest) || service.campusRecordingActive()) return false;
            // 句子常被 WebView 标为不可点击，通用布局指纹可能漏掉它。再核对一次文字和位置。
            for (PageModel.Line sentence : latest.cards.sentences) {
                if (sentence.text.equals(targetText) && boundsKey(sentence.bounds).equals(boundsKey(bounds)))
                    return service.trainingTap(fresh, sentence.bounds);
            }
            return false;
        }
        return service.trainingTap(fresh, bounds);
    }

    private boolean actTrainingBack(CampusService.Capture cap) {
        CampusService.Capture fresh = arbitrate(cap, "back", 350);
        return fresh != null && service.trainingBack(fresh);
    }

    private boolean actTrainingStop(CampusService.Capture cap, TrainingPage page, boolean byTouch) {
        CampusService.Capture fresh = arbitrate(cap, "stop_record", 250);
        if (fresh == null) return false;
        TrainingPage current = trainingPage(fresh);
        return sameItem(fresh, current) && recording(current) && service.trainingStop(fresh, current, byTouch);
    }

    private boolean actPressFollowMicrophone(CampusService.Capture cap, PageModel.Line mic, boolean retry) {
        CampusService.Capture fresh = arbitrate(cap, "start_record", 250);
        if (!canAcquireMic(fresh)) return false;
        if (itemKind == TrainingPage.Kind.STEP_2) {
            PageModel.Line current = trainingPage(fresh).microphone();
            return current != null && mic != null && current.text.equals(mic.text)
                    && service.pressStep2Recording(fresh, current, retry);
        }
        PageModel.Line current = trainingPage(fresh).microphone();
        return current != null && service.pressFollowMicrophone(fresh, current, retry);
    }

    private boolean actTrainingTaskCardNextFallback(CampusService.Capture cap) {
        CampusService.Capture fresh = arbitrate(cap, "task_card_next", 350);
        return fresh != null && trainingPage(fresh).taskCard && service.trainingTaskCardNextFallback(fresh);
    }

    private boolean actTrainingTutorialOkayFallback(CampusService.Capture cap) {
        CampusService.Capture fresh = arbitrate(cap, "tutorial_okay", 350);
        return fresh != null && trainingPage(fresh).tutorialVisible() && service.trainingTutorialOkayFallback(fresh);
    }

    private boolean actSwipeTrainingCards(CampusService.Capture cap, PageModel.Bounds viewport,
                                           int distance, boolean alternate, Consumer<Boolean> done) {
        CampusService.Capture fresh = arbitrate(cap, "scroll:" + scrollBefore + "|" + distance, 700);
        if (fresh == null) return false;
        TrainingPage p=trainingPage(fresh);
        if (p.kind != TrainingPage.Kind.STEP_2 || p.cards == null || p.cards.unresolved(viewport)
                || p.state.loading || p.recording() || service.campusRecordingActive()
                || !scrollBefore.equals(scrollKey(p.cards,viewport))) return false;
        return service.swipeTrainingCards(fresh, viewport, distance, alternate, done);
    }

    private void waitRoute(String text, long timeout) {
        if (now() - routeSince > timeout) finish(text.replace("…", "超时，已暂停。"));
        else notice(text);
    }

    private void resumeRoute() {
        transitionTo(Phase.ROUTE);
        routeSince = now();
        schedule(40);
    }

    private void schedule(long delay) {
        if (!active) return;
        long due = now() + delay;
        if (scheduledAt != 0 && scheduledAt <= due) return;
        scheduledAt = due;
        ui.removeCallbacks(cycle);
        ui.postDelayed(cycle, delay);
    }

    void pageChanged() {
        if (active && (phase == Phase.ROUTE || phase == Phase.NAVIGATING || phase == Phase.OPENING_CARD || phase == Phase.AUDIO_READY
                || phase == Phase.WAIT_RECORD || phase == Phase.WAIT_STOP || phase == Phase.WAIT_RESULT
                || phase == Phase.RECOVER_AUDIO || phase == Phase.SCROLLING || phase == Phase.SPEAKING)) schedule(90);
    }

    private void trace(String event, String detail) {
        android.util.Log.i("CPB-T", event + "|" + detail);
        monitor.trainingEvent(event, detail);
    }

    private void notice(String message) {
        if (phase != tracedPhase) {
            long time = now();
            trace("training_stage", phase.name() + "|turn=" + itemTurn
                    + (tracedPhase == null ? "" : "|prior_ms=" + (time - tracedAt)));
            tracedPhase = phase;
            tracedAt = time;
        }
        monitor.trainingProgress(message);
    }

    void finish(String message) {
        if (!active) return;
        active = false;
        safety.stop();
        service.setOverlayPassthrough(false);
        scrollTicket++;
        if (savedVolume >= 0) {
            try {
                AudioManager sound = service.getSystemService(AudioManager.class);
                if (sound != null) sound.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0);
            } catch (RuntimeException ignored) {
            }
            savedVolume = -1;
        }
        trace("training_finished", phase.name() + (tracedPhase == null ? "" : "|stage_ms=" + (now() - tracedAt))
                + "|" + (message == null ? "" : message));
        ui.removeCallbacks(cycle);
        cancelAnswer();
        audio.stop();
        if (hold != null) hold.cancel();
        String details = sweep.deferred.isEmpty() ? "" : " 本次仍有 " + sweep.deferred.size() + " 句跟读未展开确认。";
        if (!sweep.low.isEmpty()) details += " 有 " + sweep.low.size() + " 句已录三次仍低于目标。";
        if (!sweep.unavailable.isEmpty()) details += " 有 " + sweep.unavailable.size() + " 句未确认结果。";
        if (!sweep.timeouts.isEmpty()) details += " U校园有 " + sweep.timeouts.size() + " 句录音超时。";
        if (dialogueInterrupted) details += " AI 对话有未确认的话轮。";
        if (!unavailableRetests.isEmpty()) details += " 以下未达标项没有可用的复测入口：" + String.join("、", unavailableRetests) + "。";
        monitor.trainingFinished(this, message + details);
    }

    private static long now() { return SystemClock.uptimeMillis(); }
}
