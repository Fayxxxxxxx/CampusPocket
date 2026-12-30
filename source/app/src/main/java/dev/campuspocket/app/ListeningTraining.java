package dev.campuspocket.app;

import android.content.Intent;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * U听力 自适应训练状态机：U听力首页 → 导学 → Pre-listening → While-listening
 * → Post-listening（错题讲解/口头填空/整句跟读）→ 定位精听 → 训练报告 → 返回首页。
 *
 * 复用已有执行层：
 *  - CampusService：无障碍节点抓取、坐标点击、滚动、浮窗避让
 *  - TrainingAudio：系统英语语音 / 个人音色朗读（自动“读”，不是静音点麦克风）
 *  - ModelClient：词汇释义题、听句子选词、While 听力选择题的答案判断
 *  - PlaybackCapture + ModelClient.transcribe：Android 系统内录 U校园 音频（一次性 MediaProjection 授权）
 *  - USpeakingMonitor：浮窗入口、状态显示
 */
final class ListeningTraining implements TrainingAudio.Listener {
    private static final Pattern LETTER = Pattern.compile("(?<![A-Z])([A-H])(?![A-Z])");
    private static final Pattern QUESTION = Pattern.compile("^第\\s*(\\d+)\\s*题$");

    /** 视听训练选择题：题干、题干 key 和 A-D 选项。 */
    private static final class WatchChoice {
        final String key;
        final String question;
        final List<WatchOption> options = new ArrayList<>();

        WatchChoice(String key, String question) {
            this.key = key;
            this.question = question;
        }
    }

    /** 视频选择题选项：字母、文本和可点击的文本行。 */
    private static final class WatchOption {
        final String letter, text;
        final PageModel.Line line;

        WatchOption(String letter, String text, PageModel.Line line) {
            this.letter = letter;
            this.text = text;
            this.line = line;
        }
    }

    private final CampusService service;
    private final Handler ui;
    private final USpeakingMonitor monitor;
    private final Store store;
    private final Store.Config config;
    private final TrainingAudio audio;
    private final Runnable cycle = this::tick;

    private boolean active;
    /** 使用已保存的 listening 原文字段续答当前 While 页，不重新录音。 */
    private boolean resumeSaved;
    private String status = "";
    private long enterPostAt;
    private int postAdvanceAttempts;
    private int answerRechecks;
    private int verifiedRetaps;
    private String firstFeedback = "";
    private final Set<Integer> uncheckedChoices = new LinkedHashSet<>();

    private void recovery(String message) {
        String previous = store.prefs.getString("review_recovery", "");
        String text = previous + message + "\n";
        store.prefs.edit().putString("review_recovery", text.substring(Math.max(0,text.length()-1200))).apply();
        Log.i("CPB-L", "纠错 " + message);
    }
    private long cooldownUntil;
    private String finishReason = "";
    private long finishAt;
    private ListeningRoundGate.ReportExit reportExit;
    private long missingSince;
    private int beforeGapWindow = -1;
    private int pendingWindow = -1;
    private String beforeGapPackage = "";

    /** 跟读：目标词 → 语音准备 → 点麦克风 → 播放 → 等评分。 */
    private String preparedKey = "";
    private boolean prepared;
    private long preparedAt;
    private String spokenKey = "";
    private long spokenAt;
    private int followRetries;
    private boolean pendingPlay;
    private final ListeningMicGate micGate = new ListeningMicGate();
    private int micRetries, micScrolls;
    private String micRetryKey = "";

    private void waitForMic() {
        if (!preparedKey.equals(micRetryKey)) { micRetries=0; micRetryKey=preparedKey; }
        pendingPlay=true;
        lastSpeechDoneAt=0;
        micGate.begin(clock());
        notice("正在确认录音已启动…");
    }
    private long lastSpeechDoneAt;
    private String postSummaryKey = "";
    private String recordingSubmitKey = "";
    private int recordingSubmitTries;
    private long recordingSubmitAt;

    /** 释义：给模型的选择题异步请求。 */
    private String chatIdentity = "";
    private Future<String> chatFuture;
    private long chatAt;
    private String doneIdentity = "";
    private long doneAt;
    private String meaningKey = "";
    private int meaningAttempts;

    /** 未识别页面的稳定计时。 */
    private String unsupportedIdentity = "";
    private long unsupportedAt;

    /** While-listening 音频内录阶段的子状态：AUTH_WAIT → TAP_PLAY → WAIT_TRANSCRIBE。 */
    private String whilePhase = "";
    private long whileAuthAt;
    private boolean whileHeard;
    private boolean whileStopping;
    private long whileTapAt;
    private ListeningPlaybackEnd playbackEnd = new ListeningPlaybackEnd();
    private long whileScanAfter, whileStopTime, whileReadyTime;
    private boolean preScanDone;
    private int replayAttempts;
    private boolean audioInterrupted;
    private String audioProbe = "";
    private int whileTapTries;
    private String whileTranscript = "";
    private final Map<Integer, Map<String, String>> whileQuestions = new LinkedHashMap<>();
    private final Map<Integer, String> whileAnswers = new LinkedHashMap<>();
    private int verifyNumber, verifyAttempts;
    private long verifyStarted;
    private final Set<Integer> whileSelected = new LinkedHashSet<>();
    private int whileScrolls, choiceAdjustments;
    private int expectedWhile, scanRepairs, railVisits, lastRailNumber;
    private String whileScanPrev = "";
    private Future<String> whileAnswerFuture;
    private long whileAskAt;
    private int whileBack, whileAnswerScrolls, whileRetryUps, whileRetryPasses;
    private int resumeTopScrolls;
    /** Pre-listening 听句子选词：内录重播 → 转写 → 按原文匹配/模型确认选项。 */
    private String wordPhase = "";
    private long wordAuthAt;
    private boolean wordHeard;
    private boolean wordStopping;
    private String wordDoneKey = "";
    private long wordDoneAt;
    private String wordTranscript = "";
    private Future<String> wordChatFuture;
    private long wordChatAt;
    /** 视听训练 Pre-watching 单词清单跟读。 */
    private String drillTarget = "";
    private String drillPhase = "";
    private long drillTapAt;
    private int drillTries;
    /** 视听训练 While-watching：看视频要点、视频选择题、视频填空。 */
    /** 视听视频原音频内录：空 → AUTH_WAIT → TAP_VIDEO → WAIT_END → TRANSCRIBE → DONE。 */
    private String watchCapturePhase = "";
    private long watchCaptureAt;
    private WatchPlayback watchGuard = new WatchPlayback();
    private String watchReplayQuestion="";
    private String watchTranscript = "";
    private final Set<String> watchKeyPoints = new LinkedHashSet<>();
    private final Map<String, String> watchQuizLetters = new LinkedHashMap<>();
    private String watchClozePassage = "";
    private int watchClozeTotal;
    private final List<String> watchClozeWords = new ArrayList<>();
    private int watchClozeFilled;
    private int watchClozeFillFails;
    private boolean watchClozeFillEmptyOnly;
    private int watchClozeExtraRemaining;
    private int watchClozeExtraTries;
    private int watchClozeProbeScrolls;
    private final List<String> watchClozeHistory = new ArrayList<>();
    private int watchClozeRetries;
    private boolean watchClozeRetrySolve;
    private int watchClozeRetryScrolls;
    private Future<String> watchModelFuture;
    private long watchModelAskAt;
    private String watchModelKind = "";
    private String watchModelKey = "";
    private long watchQuizSince;
    private int watchQuizDownScrolls;
    private int watchQuizUpScrolls;
    private int watchQuizPass;
    private final Set<String> watchQuizTapped = new LinkedHashSet<>();
    /** 视听训练 Post-watching：逐句精听后的配音。 */
    private String dubSentence = "";
    private String dubPhase = "";
    private String dubAttemptSentence = "";
    private long dubTapAt;
    private int dubTries;
    private int dubCountBefore;
    private final Set<String> dubDone = new LinkedHashSet<>();
    /** 语音不可用时禁止开始新的录音。 */
    private boolean skipPlay;
    /** 授权 Activity 期间暂停页面抓取与浮窗刷新，只轮询 capture_signal。 */
    private boolean awaitingCaptureActivity;
    private long awaitingCaptureAt;
    /** Post-listening 任务页录音与等待状态。 */
    private String postRecordKey = "";
    private String postRecordStage = "";
    private long postRecordAt;
    private String postRecordIdentity = "";
    private int postRecordRetries;
    private String postWaitIdentity = "";
    private long postWaitAt;

    ListeningTraining(CampusService service, Handler ui, USpeakingMonitor monitor, Store store) {
        this.service = service;
        this.ui = ui;
        this.monitor = monitor;
        this.store = store;
        this.config = store.config();
        this.audio = new TrainingAudio(service, ui, store.trainingSpeed(), store.voice(), this);
    }

    void start() {
        active = true;
        if (!resumeSaved) store.prefs.edit().remove("review_recovery").apply();
        unsupportedIdentity = "";
        unsupportedAt = 0;
        Log.i("CPB-L", "ListeningTraining start");
        if (!config.ready()) { finish("请先填写文本模型的地址、密钥和模型 ID。"); return; }
        if (!config.captureReady()) {
            finish("云端转写配置不完整，请补齐或清空转写三栏启用离线识别。"); return;
        }
        audio.warmUp();
        notice("正在识别听力页面…");
        schedule(0);
    }


    void finish(String reason) {
        if (!active) return;
        active = false;
        Log.i("CPB-L", "ListeningTraining finish: " + reason);
        if (!returnedHome) store.prefs.edit().putString("review_stop", reason).apply();
        else store.prefs.edit().remove("review_stop").apply();
        if (!returnedHome && !journalSaved && enteredTask) recordJournalStop(reason);
        ui.removeCallbacks(cycle);
        if (awaitingCaptureActivity) {
            awaitingCaptureActivity = false;
            monitor.resumeAfterPermission();
        }
        if (chatFuture != null) {
            chatFuture.cancel(true);
            chatFuture = null;
        }
        if (wordChatFuture != null) {
            wordChatFuture.cancel(true);
            wordChatFuture = null;
        }
        if (whileAnswerFuture != null) {
            whileAnswerFuture.cancel(true);
            whileAnswerFuture = null;
        }
        if (watchModelFuture != null) {
            watchModelFuture.cancel(true);
            watchModelFuture = null;
        }
        audio.stop();
        monitor.listeningFinished(this, reason == null ? "" : reason);
    }

    private static long clock() { return SystemClock.uptimeMillis(); }

    private void schedule(long delay) {
        if (!active) return;
        ui.removeCallbacks(cycle);
        ui.postDelayed(cycle, Math.max(150, delay));
    }

    private void notice(String value) {
        if (value == null || value.equals(status)) return;
        status = value;
        Log.i("CPB-L", "ListeningTraining: " + value);
        monitor.listeningProgress(value);
    }

    private void cooldown(long ms) { cooldownUntil = clock() + ms; }

    private void resetTask() {
        unsupportedIdentity = "";
        unsupportedAt = 0;
        preparedKey = "";
        prepared = false;
        spokenKey = "";
        pendingPlay = false;
        followRetries = 0;
        doneIdentity = "";
        meaningKey = "";
        meaningAttempts = 0;
        chatIdentity = "";
        if (chatFuture != null) {
            chatFuture.cancel(true);
            chatFuture = null;
        }
        if (wordChatFuture != null) {
            wordChatFuture.cancel(true);
            wordChatFuture = null;
        }
        wordPhase = "";
        wordDoneKey = "";
        wordTranscript = "";
        watchCapturePhase = "";
        watchCaptureAt = 0;
        watchTranscript = "";
        watchKeyPoints.clear();
        clearWatchAnswers();
    }

    private void tick() {
        if (!active) return;
        long now = clock();
        if (finishAt > 0) {
            CampusService.Capture current = service.capture(true);
            ListeningPage visible = current == null ? null : ListeningPage.read(current.lines);
            if (visible != null && visible.kind == ListeningPage.Kind.HOME) {
                returnedHome = reportComplete;
                finish(reportComplete ? finishReason : "已回首页，报告分项不全，本轮不计入连续训练。");
            } else if (now - finishAt > 12000) {
                finish("已记录报告，未检测到听力首页，暂停续跑。");
            } else {
                boolean eligible = reportComplete && visible != null && visible.kind == ListeningPage.Kind.REPORT
                        && !current.page.blocked && visible.back != null && visible.back.enabled;
                int attempt = reportExit.retry(eligible ? current.packageName : null, eligible ? current.window : -1,
                        eligible ? reportSummary(current) : "", now);
                if (attempt > 0) {
                    boolean sent = attempt == 1 ? service.trainingClick(current, visible.back) : tap(current, visible.back);
                    recovery("仍在同一训练报告，重试返回首页 " + attempt + "/2，已发送=" + sent);
                }
                schedule(500);
            }
            return;
        }
        if (awaitingCaptureActivity) {
            String signal = store.prefs.getString("capture_signal", "");
            long waited = clock() - awaitingCaptureAt;
            if (waitingGrant && ("authorized".equals(signal) || "error".equals(signal)
                    || "cancel".equals(signal) || waited>180000)) {
                waitingGrant=false;
                awaitingCaptureActivity=false;
                monitor.resumeAfterPermission();
                if (!"authorized".equals(signal)) {
                    String reason=store.prefs.getString("capture_status","");
                    finish(waited>180000 ? "等待录制授权超时。" : (reason.isEmpty()?"未取得内录授权。":reason));
                    return;
                }
                notice("录音授权完成，准备连续训练…");
                schedule(1100);
                return;
            }
            if ("play".equals(signal) || "cancel".equals(signal) || "error".equals(signal)
                    || waited > 180000) {
                awaitingCaptureActivity = false;
                monitor.resumeAfterPermission();
                Log.i("CPB-L", "ListeningTraining: capture signal=" + signal + " after " + waited + "ms");
                schedule("play".equals(signal) ? 700 : 250);
            } else {
                schedule(400);
            }
            return;
        }
        if (now < cooldownUntil) {
            schedule(cooldownUntil - now);
            return;
        }
        CampusService.Capture cap = service.capture(true);
        if (cap == null) {
            if (missingSince==0) missingSince=now;
            pendingWindow=-1;
            // 只在指定应用的听力采集仍有效时延长等待，其他模式维持原超时。
            boolean capturing="WAIT_TRANSCRIBE".equals(whilePhase) && PlaybackCapture.running && !whileStopping;
            if (capturing) audioInterrupted=true;
            if (now-missingSince>=(capturing ? 90000 : 30000)) {
                finish("离开 U校园时间过长，已暂停。中途断录可从 U听力首页继续训练。");
                return;
            }
            notice("暂时离开 U校园，等待返回…");
            schedule(500);
            return;
        }
        if (missingSince!=0) {
            if (beforeGapWindow!=-1 && (!beforeGapPackage.equals(cap.packageName)
                    || (beforeGapWindow!=cap.window && (pendingPlay || audioInterrupted || "ANSWER".equals(whilePhase)
                    || "VERIFY".equals(whilePhase) || watchModelFuture!=null || wordChatFuture!=null)))) {
                finish("练习窗口变化，已暂停，避免将旧答案填入新页面。");
                return;
            }
            if (pendingWindow!=cap.window) { pendingWindow=cap.window; schedule(550); return; }
            if (pendingPlay) micGate.ready=-1;
            stableSince=now;
            missingSince=0;
            recovery("已返回 U校园，重新识别当前步骤");
        }
        beforeGapWindow=cap.window;
        beforeGapPackage=cap.packageName;
        if (pendingPlay) {
            boolean label = containsLine(cap.lines,"录音中") || containsLine(cap.lines,"点击提交")
                    || containsLine(cap.lines,"正在录音") || containsLine(cap.lines,"正在朗读")
                    || containsLine(cap.lines,"配音中") || containsLine(cap.lines,"正在配音")
                    || containsLine(cap.lines,"跟读中") || containsLine(cap.lines,"正在跟读")
                    || containsLine(cap.lines,"正在录制") || containsLine(cap.lines,"录制中");
            boolean mic=service.campusRecordingActive();
            int decision=micGate.check(now,label,mic);
            if (decision==ListeningMicGate.WAIT) { schedule(170); return; }
            pendingPlay=false;
            if (decision==ListeningMicGate.RETRY) {
                if (++micRetries>2) {finish("未确认麦克风启动，已停止，未播放空录音。");return;}
                recovery("未检测到录音，重新定位麦克风 "+micRetries);
                if ("WAIT".equals(dubPhase)) dubPhase="PREP";
                else if ("WAIT".equals(postRecordStage)) postRecordStage="TAP";
                else if ("WAIT".equals(drillPhase)) drillPhase="PREP";
                spokenKey="";
                schedule(450);
                return;
            }
            if (!prepared || skipPlay) { finish("语音未就绪，已暂停录音。");return; }
            Log.i("CPB-L","录音确认后播放，点击后="+(now-micGate.start)+"ms 就绪后="+(now-micGate.ready)+"ms 录音源="+mic+" 页面="+label);
            micRetries=0;
            lastSpeechDoneAt=0;
            audio.play(true);
            roundGate.activity();
            notice("正在朗读…");
            schedule(380);
            return;
        }
        ListeningPage page = ListeningPage.read(cap.lines);
        String identity = page.identity;
        // WebView 可能同时暴露加载遮罩与底层按钮。报告生成时绝不穿透重复提交。
        if (containsLine(cap.lines, "报告生成中")) {
            if (generatingSince == 0) generatingSince = now;
            if (now-generatingSince > 180000) {
                finish("平台报告生成超过 3 分钟，已暂停。请等报告出现后再继续，不要重复提交。");
                return;
            }
            notice("平台正在生成报告，等待分项成绩…");
            schedule(950);
            return;
        }
        generatingSince = 0;
        if (completedTapAt != 0 && page.kind != ListeningPage.Kind.REPORT && now-completedTapAt < 6500) {
            schedule(700);
            return;
        }
        // 录音和模型有独立的超时，普通页面按去除时钟后的内容检查。
        String stateKey = identity.replaceAll("\\d{1,2}:\\d{2}", "");
        if (!stateKey.equals(stablePage) || watchCapturePending() || "WAIT_TRANSCRIBE".equals(whilePhase)
                || audio.isPlaying() || watchModelFuture != null || whileAnswerFuture != null) {
            stableSince = now;
            stablePage = stateKey;
        } else if (stableSince > 0 && now - stableSince > 95000) {
            finish("页面超过 95 秒没有进展，已暂停：" + status);
            return;
        }
        if (watchCapturePending()) {
            handleWatchVideo(cap, page);
            return;
        }

        if ((page.kind == ListeningPage.Kind.HOME || (!enteredTask && page.kind != ListeningPage.Kind.OTHER))
                && monitor.hasNextListeningRound() && !PlaybackCapture.courseAuthorized(cap.packageName)) {
            if (PlaybackCapture.running || PlaybackCapture.finishing) { finish("上一段仍在处理，未开始训练。"); return; }
            store.prefs.edit().remove("capture_signal").remove("capture_status").apply();
            awaitingCaptureAt=clock();
            waitingGrant=awaitingCaptureActivity=true;
            try {
                service.startActivity(new Intent(service, ListeningCaptureActivity.class)
                        .putExtra(CampusApp.EXTRA_PACKAGE,cap.packageName)
                        .putExtra("automatic",true).putExtra("course_audio",true).putExtra("prepare_only",true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (RuntimeException e) { finish("无法启动连续训练授权。"); return; }
            ui.postDelayed(() -> { if (active && waitingGrant) monitor.suspendForPermission(); },450);
            notice("连续训练开始前请确认系统内录授权…");
            schedule(550);
            return;
        }
        if (page.kind != ListeningPage.Kind.HOME && page.kind != ListeningPage.Kind.OTHER) enteredTask = true;
        if (page.enterPost != null && ("VERIFY".equals(whilePhase) || "VERIFY_WAIT".equals(whilePhase)
                || "ANSWER".equals(whilePhase))) {
            handleWhile(cap, page);
            return;
        }
        if (page.kind == ListeningPage.Kind.GUIDE && page.guide != null) {
            if (tap(cap, page.guide)) {
                notice("正在进入 Pre-listening…");
                cooldown(1200);
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        if (page.enterWhile != null) {
            if (tap(cap, page.enterWhile)) {
                resetTask();
                notice("Pre-listening 已完成，正在进入 While-listening…");
                cooldown(1500);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        if (page.enterPost != null && "POST_WAIT".equals(whilePhase) && clock()-enterPostAt<5000) {
            schedule(450);
            return;
        }
        if (page.enterPost != null && (whilePhase.isEmpty() || "POST_WAIT".equals(whilePhase))) {
            if (++postAdvanceAttempts>2) { finish("平台未进入 Post，已保存当前进度。"); return; }
            enterPostAt=clock();
            if (tap(cap, page.enterPost)) {
                resetTask();
                notice("正在进入 Post 阶段…");
                cooldown(1500);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        if (page.next != null) {
            if (tap(cap, page.next)) {
                resetTask();
                notice("正在进入下一题…");
                cooldown(1100);
                schedule(600);
            } else {
                schedule(500);
            }
            return;
        }

        switch (page.kind) {
            case PRE:
                handlePre(cap, page);
                return;
            case WHILE:
                handleWhile(cap, page);
                return;
            case POST:
                handlePost(cap, page);
                return;
            case SPOT:
                handleSpot(cap, page);
                return;
            case REPORT:
                handleReport(cap, page);
                return;
            case HOME:
                handleHome(cap, page);
                return;
            default:
                if (!whilePhase.isEmpty() || !wordPhase.isEmpty() || watchCapturePending()) {
                    notice("正在等待内录授权流程…");
                    schedule(600);
                    return;
                }
                PageModel.Line forward = nextForwardButton(cap.lines);
                if (forward != null) {
                    if (tap(cap, forward)) {
                        unsupportedIdentity = "";
                        unsupportedAt = 0;
                        notice("正在继续下一步…");
                        cooldown(1500);
                        schedule(700);
                    } else {
                        schedule(500);
                    }
                    return;
                }
                if (!identity.equals(unsupportedIdentity) || unsupportedAt == 0) {
                    unsupportedIdentity = identity;
                    unsupportedAt = clock();
                }
                notice("等待识别听力页面…");
                if (clock() - unsupportedAt > 15000) {
                    finish("当前页面未识别，听力训练已暂停。");
                } else {
                    schedule(700);
                }
        }
    }

    /**
     * 视听训练 Pre-watching：一页单词清单，高亮当前词，跟读后自动切到下一词。
     * 逐个朗读当前词、点麦克风、等切词；全部读完由通用逻辑处理「进入While-watching」。
     */
    private void handleDrill(CampusService.Capture cap, ListeningPage page) {
        String target = page.target == null ? "" : page.target.trim();
        if (target.isEmpty()) {
            notice("等待当前跟读单词…");
            schedule(600);
            return;
        }
        String key = "drill|" + target;
        if (!target.equals(drillTarget)) {
            drillTarget = target;
            drillPhase = "PREP";
            drillTries = 0;
            preparedKey = key;
            prepared = false;
            skipPlay = false;
            preparedAt = clock();
            pendingPlay = false;
            notice("正在跟读单词：" + target);
            audio.prepare(target, false);
            schedule(500);
            return;
        }
        if ("PREP".equals(drillPhase)) {
            if (!prepared) {
                if (clock() - preparedAt > 30000) {
                    finish("单词跟读语音准备超时，已停止听力训练。");
                    return;
                }
                schedule(500);
                return;
            }
            if (skipPlay) {
                finish("单词朗读语音生成失败，已停止听力训练。");
                return;
            }
            if (page.follow == null) {
                notice("等待跟读按钮…");
                schedule(500);
                return;
            }
            if (tapFollow(cap, page.follow)) {
                drillPhase = "WAIT";
                waitForMic();
                drillTapAt = clock();
                drillTries++;
                Log.i("CPB-L", "单词跟读点击 #" + drillTries);
                notice("已点麦克风，等待录音就绪…");
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        if (pendingPlay) {
            schedule(500);
            return;
        }
        boolean busy = containsLine(cap.lines, "录音中") || containsLine(cap.lines, "点击提交")
                || containsLine(cap.lines, "正在朗读") || containsLine(cap.lines, "评分中")
                || containsLine(cap.lines, "正在识别");
        if (clock() - drillTapAt < 20000 || busy) {
            notice("正在朗读单词并等待下一词…");
            schedule(700);
            return;
        }
        if (drillTries < 2 && page.follow != null) {
            if (tapFollow(cap, page.follow)) {
                drillPhase = "WAIT";
                waitForMic();
                drillTapAt = clock();
                drillTries++;
                Log.i("CPB-L", "单词跟读重试点击 #" + drillTries);
                notice("还没切到下一词，重试朗读单词…");
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        finish("单词跟读后页面没有切到下一词，已停止听力训练。");
    }

    /**
     * U校园录音页会显示「录音中，点击提交」。朗读/跟读结束后必须主动点它对应的录音键或提示，
     * 不能把这个状态当纯等待，否则就会一直拖到平台自动超时。这里复刻口语训练的收尾动作。
     * @return true 表示该提示已被本方法接管（等待朗读结束或已经发起提交）。
     */
    private boolean finishReadingRecording(CampusService.Capture cap, ListeningPage page) {
        if (cap == null || cap.lines == null) return false;
        PageModel.Line hint = findLineContaining(cap.lines, "点击提交");
        if (hint == null) hint = findLineContaining(cap.lines, "录音中");
        if (hint == null) hint = findLineContaining(cap.lines, "正在录音");
        if (hint == null) hint = findLineContaining(cap.lines, "录制中");
        if (hint == null) hint = findLineContaining(cap.lines, "正在录制");
        if (hint == null) hint = findLineContaining(cap.lines, "跟读中");
        if (hint == null) hint = findLineContaining(cap.lines, "正在跟读");
        if (hint == null) return false;
        boolean ownSpeechJustEnded = lastSpeechDoneAt > 0 && clock() - lastSpeechDoneAt < 5000;
        boolean reading = pendingPlay || audio.isPlaying()
                || ((containsLine(cap.lines, "正在朗读") || containsLine(cap.lines, "正在跟读")
                        || containsLine(cap.lines, "跟读中")) && !ownSpeechJustEnded)
                || containsLine(cap.lines, "正在识别")
                || containsLine(cap.lines, "评分中") || containsLine(cap.lines, "正在评分")
                || containsLine(cap.lines, "正在生成") || containsLine(cap.lines, "提交中");
        if (reading) {
            notice("正在朗读，播完自动点击提交…");
            schedule(500);
            return true;
        }
        String key = page == null ? "" : page.identity;
        if (!key.equals(recordingSubmitKey)) {
            recordingSubmitKey = key;
            recordingSubmitTries = 0;
            recordingSubmitAt = 0;
        }
        if (recordingSubmitTries >= 2) {
            schedule(700);
            return true;
        }
        if (recordingSubmitAt > 0 && clock() - recordingSubmitAt < 1500) {
            schedule(500);
            return true;
        }
        boolean clicked;
        if (recordingSubmitTries == 0) {
            // 口语里是点录音按钮/对应图标来收尾；先点图标，点不到再点文字。
            clicked = tapFollow(cap, hint);
            notice(clicked ? "朗读结束，正在点击提交键…" : "朗读结束，提交键没点到，准备重试…");
        } else {
            clicked = tap(cap, hint);
            notice(clicked ? "正在点击『点击提交』…" : "『点击提交』未响应，等待页面反馈…");
        }
        if (clicked) {
            recordingSubmitTries++;
            recordingSubmitAt = clock();
        }
        schedule(700);
        return true;
    }

    private void handlePre(CampusService.Capture cap, ListeningPage page) {
        if (finishReadingRecording(cap, page)) return;
        if ("DRILL".equals(page.task)) {
            handleDrill(cap, page);
            return;
        }
        if ("FOLLOW".equals(page.task) && page.follow != null) {
            handleFollow(cap, page);
            return;
        }
        if ("MEANING".equals(page.task)) {
            handleMeaning(cap, page);
            return;
        }
        if ("WORD".equals(page.task)) {
            handleWord(cap, page);
            return;
        }
        // 录音中/评分中/题型待加载等中间态：安静等待页面变化，不点任何东西。
        notice("等待当前 Pre-listening 步骤完成…");
        schedule(600);
    }

    /** 音频/转写失败时停止并提示，不自动猜答案。 */
    private void whileFallback(String reason) {
        finish((reason == null || reason.isEmpty() ? "" : reason + "，") + "已停止听力训练，不自动猜答案。");
    }

    /** 找安全的“继续/重试/重做”按钮，仅用于未识别页面或结果页兜底。 */
    private PageModel.Line nextForwardButton(List<PageModel.Line> lines) {
        String[] labels = {
                "进入Post-watching", "进入Post-listening", "进入While-watching", "进入While-listening",
                "进入Pre-watching", "进入Pre-listening", "下一个Task", "下一步", "下一题",
                "下一个错题", "完成本次训练", "查看配音作品", "开始配音", "查看报告", "训练报告",
                "进入定位精听", "进一步练习", "查看解析", "继续学习", "继续"
        };
        for (String label : labels) {
            PageModel.Line line = findLine(lines, label);
            if (line != null && line.enabled && line.bounds != null) return line;
        }
        return null;
    }

    /** 视听训练 While-watching：看视频要点、视频选择题、视频填空。 */
    private void handleWatching(CampusService.Capture cap, ListeningPage page) {
        List<PageModel.Line> lines = cap.lines;
        boolean videoStage = containsLine(lines, "根据要点") || containsLine(lines, "还需观看");
        if (videoStage && !"DONE".equals(watchCapturePhase)) {
            handleWatchVideo(cap, page);
            return;
        }
        PageModel.Line nextTask = findLine(lines, "下一个Task");
        if (nextTask != null) {
            if (tap(cap, nextTask)) {
                clearSpeech();
                clearWatchAnswers();
                notice("正在进入下一个 Task…");
                cooldown(1500);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        PageModel.Line watchRetry = findLine(lines, "再试一次");
        if (watchRetry != null && containsLine(lines, "有错题")
                && (containsLine(lines, "个空答错") || containsLine(lines, "空答错"))) {
            handleWatchWrongRetry(cap, lines, watchRetry);
            return;
        }
        PageModel.Line resubmit = findLine(lines, "再次提交");
        if(resubmit!=null && !correctionVerified && !watchClozeRetrySolve
                && (containsLine(lines,"每空限填一词") || containsLine(lines,"处填空") || hasWatchFields(cap))) {
            resetCorrection();
            watchClozeRetrySolve=true;
        }
        if(watchClozeRetrySolve) {
            if(watchModelFuture!=null) handleWatchBlanks(cap,page);
            else correctWatchBlanks(cap);
            return;
        }
        if(resubmit!=null && watchModelFuture==null) {
            if(correctionVerified && !correction.verified(service.watchCorrections(cap,-1,"",""),watchClozeWords)) {
                finish("订正内容未通过复核，未提交。");return;
            }
            if (tap(cap, resubmit)) {
                notice("正在再次提交视听填空…");
                cooldown(1500);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        PageModel.Line submit = findLine(lines, "提交");
        if (submit != null) {
            if (tap(cap, submit)) {
                notice("正在提交当前练习…");
                cooldown(1500);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        if (containsLine(lines, "选出正确答案") || containsLine(lines, "小题")) {
            handleWatchQuiz(cap, page);
            return;
        }
        if (containsLine(lines, "每空限填一词") || containsLine(lines, "处填空")) {
            handleWatchBlanks(cap, page);
            return;
        }
        if (containsLine(lines, "还需观看") || containsLine(lines, "根据要点")) {
            handleWatchVideo(cap, page);
            return;
        }
        PageModel.Line forward = nextForwardButton(lines);
        if (forward != null) {
            if (tap(cap, forward)) {
                clearSpeech();
                notice("正在继续视听练习…");
                cooldown(1500);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        notice("等待视听练习页面…");
        schedule(700);
    }

    /** 视频填空最多订正两次，无法确认时保留现场。 */
    private void handleWatchWrongRetry(CampusService.Capture cap, List<PageModel.Line> lines,
                                       PageModel.Line retry) {
        if (watchClozeRetries >= 2) {
            finish("两次订正仍有误，已暂停，保留题目供复核。");
            return;
        }
        if (!tap(cap, retry)) {
            schedule(500);
            return;
        }
        watchClozeRetries++;
        recovery("视频填空第 " + watchClozeRetries + " 次订正，保留原答案 " + watchClozeHistory);
        watchClozeRetrySolve = true;
        watchClozeRetryScrolls = 0;
        watchClozeFillEmptyOnly = false;
        watchClozeWords.clear();
        watchClozeFilled = 0;
        watchClozeFillFails = 0;
        watchClozeExtraTries = 0;
        watchClozeProbeScrolls = 0;
        resetCorrection();
        notice("视听填空有错，已点再试一次，正在重新核对…");
        cooldown(1500);
        schedule(900);
    }

    private static boolean hasWatchFields(CampusService.Capture cap) {
        if(cap.tree!=null) for(int i=0;i<cap.tree.length();i++) {
            JSONObject node=cap.tree.optJSONObject(i);
            if(node!=null && "android.widget.EditText".equals(node.optString("class"))) return true;
        }
        return false;
    }

    private WatchCorrections correction;
    private boolean correctionVerified;
    private int correctionWrites;

    private void resetCorrection() {
        correction=null;
        correctionVerified=false;
        correctionWrites=0;
        watchClozeRetryScrolls=0;
    }

    private void correctWatchBlanks(CampusService.Capture cap) {
        WatchCorrections now=service.watchCorrections(cap,-1,"","");
        if(now==null) {
            if(++watchClozeProbeScrolls<=4) { schedule(500); return; }
            finish("未确认可订正的空，保留现场，未再次提交。");
            return;
        }
        if(correction==null) {
            String passage=buildWatchClozePassage(cap.lines,new int[1]);
            if(watchTranscript.isEmpty()) {
                String saved=store.prefs.getString("listening_watch_transcript","");
                if(!sameWatchMaterial(saved,passage)) {
                    finish("订正页与保留原文不匹配，未提交旧答案。");
                    return;
                }
                watchTranscript=saved;
                if(!reviewLinked) linkReview("视听原文\n"+saved,"中断后续答\n");
            }
            correction=now;
            watchClozeWords.clear();
            watchClozeFilled=watchClozeFillFails=0;
            String prompt=watchContext()+"\n当前题文（可能只显示一部分）：\n"+passage+
                    "\n按原空号排列的当前单词："+now.values+"\n只订正原空号 "+now.numbers()+
                    "。其他空已经判对。转写可能有同音词错误，结合上下文语法、发音和固定搭配复核。"+
                    "不得把题文中紧邻空位的印刷词重复填入。";
            startWatchModel("cloze-retry",now.numbers(),
                    "按指定空号顺序只返回 "+now.targets.size()+" 行，每行一个英文单词，无编号。",prompt,
                    "只订正原空号 "+now.numbers()+"，保留已答对的词…");
            return;
        }
        if(!correction.sameLayout(now)) { finish("订正框顺序发生变化，未提交。"); return; }
        if(correction.verified(now,watchClozeWords)) {
            if(correction.values.equals(now.values)) { finish("订正未得到新答案，未重复提交。"); return; }
            watchClozeHistory.clear();
            watchClozeHistory.addAll(now.values);
            watchClozeFilled=watchClozeWords.size();
            watchClozeRetrySolve=false;
            correctionVerified=true;
            notice("已核对改动，准备再次提交…");
            schedule(300);
            return;
        }
        for(int i=0;i<now.targets.size();i++) {
            int idx=now.targets.get(i);
            String old=now.values.get(idx), word=watchClozeWords.get(i);
            if(word.equalsIgnoreCase(old)) continue;
            if(!now.visible.get(idx)) {
                if(++watchClozeRetryScrolls>8) { finish("未找到第 "+(idx+1)+" 空，保留现场。");return; }
                boolean down=now.visible.indexOf(true)<idx;
                service.listeningScroll(cap,down);
                schedule(700);
                return;
            }
            if(++correctionWrites>2*now.targets.size()+1 || !old.equals(correction.values.get(idx))) {
                finish("订正内容已变化，未覆盖当前输入。");return;
            }
            service.watchCorrections(cap,idx,old,word);
            notice("正在核对第 "+(idx+1)+" 空是否写入…");
            schedule(600);
            return;
        }
        finish("未能确认订正结果，未提交。");
    }

    private long watchSilence() {
        long last=PlaybackCapture.lastVoiceAt;
        return last>0 ? clock()-last : -1;
    }

    private void finishWatchRecording() {
        if(PlaybackCapture.running) service.finishCourseAudio();
        watchCapturePhase="TRANSCRIBE";
        watchCaptureAt=clock();
        notice("视频播放结束，正在转写视频原文…");
        schedule(400);
    }

    /** 采集期间仅根据目标采样、视频计时和任务进度推进，转写完成前不离开页面。 */
    private void handleWatchVideo(CampusService.Capture cap, ListeningPage page) {
        if (watchCapturePhase.isEmpty()) {
            if (!config.captureReady()) {
                finish("转写模型未配置，无法内录视频原音频，已停止听力训练。");
                return;
            }
            if (!config.ready()) {
                finish("文本模型未配置，无法判断视听训练答案，已停止听力训练。");
                return;
            }
            clearWatchAnswers();
            watchTranscript = "";
            watchKeyPoints.clear();
            collectWatchKeyPoints(cap.lines);
            String points = store.prefs.getString("active_watch_points","");
            String saved = store.prefs.getString("listening_watch_transcript","");
            if (watchReplayQuestion.isEmpty() && !saved.isEmpty() && findLine(cap.lines,"下一个Task")!=null && !watchKeyPoints.isEmpty()
                    && java.util.Arrays.asList(points.split("\n")).containsAll(watchKeyPoints)) {
                watchTranscript=saved;
                if(!reviewLinked) linkReview("视听原文\n"+saved,"中断后续答\n");
                watchCapturePhase="DONE";
                recovery("视频要点吻合，已恢复转写");
                schedule(350);
                return;
            }
            startWatchCapture(cap);
            return;
        }
        collectWatchKeyPoints(cap.lines);
        if ("AUTH_WAIT".equals(watchCapturePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("play".equals(signal)) {
                if (!isWatchVideoPage(cap.lines)) {
                    finish("视频页已离开，停止视频采集。");
                    return;
                }
                watchCapturePhase = "TAP_VIDEO";
                watchCaptureAt = clock();
                schedule(350);
                return;
            }
            if ("cancel".equals(signal) || "error".equals(signal)) {
                finish("视频内录授权未完成：" + store.prefs.getString("capture_status", "")
                        + "，不自动猜答案。");
                return;
            }
            if (clock() - watchCaptureAt > 120000) {
                finish("等待视频内录授权超时，已停止听力训练。");
                return;
            }
            schedule(500);
            return;
        }
        if ("TAP_VIDEO".equals(watchCapturePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("error".equals(signal)) {
                finish("视频原音频采集失败：" + store.prefs.getString("capture_status", "")
                        + "，不自动猜答案。");
                return;
            }
            if (!isWatchVideoPage(cap.lines)) {
                finish("视频要点页面已变化，停止视频采集。");
                return;
            }
            watchCapturePhase="WAIT_END";
            watchCaptureAt=clock();
            watchGuard=new WatchPlayback(!watchReplayQuestion.isEmpty());
            notice("内录已就绪，正在确认视频播放…");
            schedule(300);
            return;
        }
        if ("WAIT_END".equals(watchCapturePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("error".equals(signal)) {
                finish("视频原音频采集失败：" + store.prefs.getString("capture_status", "")
                        + "，不自动猜答案。");
                return;
            }
            if ("ready".equals(signal)) {
                watchCapturePhase = "TRANSCRIBE";
                watchCaptureAt = clock();
                schedule(250);
                return;
            }
            if (PlaybackCapture.finishing) {
                watchCapturePhase="TRANSCRIBE";
                watchCaptureAt=clock();
                schedule(400);
                return;
            }
            if(!watchReplayQuestion.isEmpty() && !isWatchVideoPage(cap.lines)) {
                finish("视频题干已变化，已暂停以免串题。");
                return;
            }
            StringBuilder label=new StringBuilder();
            for(PageModel.Line line:cap.lines) if(line.text!=null) label.append(line.text).append(' ');
            PageModel.Line next=findLine(cap.lines,"下一个Task");
            boolean complete=next!=null && next.enabled && !containsLine(cap.lines,"还需观看");
            long silent=watchSilence();
            int state=watchGuard.observe(label.toString(),complete,page.playing,clock()-watchCaptureAt,silent);
            if(state==WatchPlayback.PLAY) {
                PageModel.Bounds center=watchVideoCenter(cap);
                if(!isWatchVideoPage(cap.lines) || center==null || !service.trainingTap(cap,center)) {
                    finish("未定位到视频播放区，请检查页面后继续。");
                    return;
                }
                watchCaptureAt=clock();
                Log.i("CPB-L","已点击视频播放键，等待目标声音");
            } else if(state==WatchPlayback.END) {
                Log.i("CPB-L","视频已完成，目标静音毫秒="+silent);
                finishWatchRecording();
                return;
            } else if(state==WatchPlayback.NO_AUDIO || state==WatchPlayback.UNCERTAIN) {
                finish(state==WatchPlayback.NO_AUDIO ? "未采集到视频声音，请检查播放器后继续。" :
                        "视频长时间没有声音，无法确认是否完整，已暂停作答。");
                return;
            }
            notice(silent<0 ? "等待视频开始出声…" : "正在播放视频并采集原音频…");
            schedule(silent<0 ? 350 : 800);
            return;
        }
        if ("TRANSCRIBE".equals(watchCapturePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("ready".equals(signal)) {
                String text = store.transcript();
                if (text == null || text.trim().isEmpty()) {
                    finish("视频原音频转写结果为空，已停止视听训练，不自动猜答案。");
                    return;
                }
                if(!watchReplayQuestion.isEmpty() && !isWatchVideoPage(cap.lines)) {
                    finish("视频题干已变化，未使用本段转写。");
                    return;
                }
                if(watchReplayQuestion.startsWith("cloze:") &&
                        !sameWatchMaterial(text,buildWatchClozePassage(cap.lines,new int[1]))) {
                    finish("重录视频与填空段落不匹配，未填入答案。");
                    return;
                }
                store.prefs.edit().putString("listening_watch_transcript", text).apply();
                if (!monitor.hasNextListeningRound() && PlaybackCapture.courseActive()) PlaybackCapture.closeCourse();
                watchTranscript = text;
                store.prefs.edit().putString("active_watch_points",String.join("\n",watchKeyPoints))
                        .remove("active_video_keys").apply();
                linkReview("视听原文\n"+text,"");
                watchCapturePhase = "DONE";
                if(!watchReplayQuestion.isEmpty()) {
                    watchQuizSince=0;
                    watchReplayQuestion="";
                    Log.i("CPB-L","视频题页重新采集成功，已复核题干");
                }
                Log.i("CPB-L", "视听视频原文已转写（" + text.length() + " 字）");
                notice("视频原文已转写（" + text.length() + " 字），准备继续…");
                schedule(400);
                return;
            }
            if ("error".equals(signal)) {
                finish("视频原音频转写失败：" + store.prefs.getString("capture_status", "")
                        + "，不自动猜答案。");
                return;
            }
            if (clock() - watchCaptureAt > 120000) {
                finish("等待视频原音频转写超时，已停止视听训练，不自动猜答案。");
                return;
            }
            schedule(700);
            return;
        }
        if ("DONE".equals(watchCapturePhase)) {
            notice("视频原文已取得，等待下一个Task…");
            schedule(700);
            return;
        }
        watchCapturePhase = "";
        schedule(300);
    }

    /** 视频原音频采集是否还在必须优先推进的阶段。 */
    private boolean watchCapturePending() {
        return "AUTH_WAIT".equals(watchCapturePhase) || "TAP_VIDEO".equals(watchCapturePhase)
                || "WAIT_END".equals(watchCapturePhase) || "TRANSCRIBE".equals(watchCapturePhase);
    }

    private static String firstVideoQuestion(List<PageModel.Line> lines) {
        for(PageModel.Line row:lines) {
            String q=compact(row.text);
            if(q.length()>=10 && q.endsWith("?")) return q;
        }
        return "";
    }

    private static String clozeReplayKey(List<PageModel.Line> lines) {
        String passage=buildWatchClozePassage(lines,new int[1]).replaceAll("[^a-zA-Z ]"," ");
        String[] words=passage.toLowerCase(Locale.ROOT).trim().split(" +");
        return words.length<6 ? "" : "cloze:"+String.join(" ",java.util.Arrays.copyOf(words,6));
    }

    private boolean isWatchVideoPage(List<PageModel.Line> lines) {
        if(watchReplayQuestion.startsWith("cloze:")) return watchReplayQuestion.equals(clozeReplayKey(lines));
        if(!watchReplayQuestion.isEmpty()) return watchReplayQuestion.equals(firstVideoQuestion(lines));
        return containsLine(lines, "根据要点") || containsLine(lines, "还需观看");
    }

    /** 清空视听选择题/填空题的本次作答状态，但保留视频原文和要点。 */
    private void clearWatchAnswers() {
        resetCorrection();
        if (watchModelFuture != null) {
            watchModelFuture.cancel(true);
            watchModelFuture = null;
        }
        watchModelKind = "";
        watchModelKey = "";
        watchQuizSince = 0;
        watchQuizDownScrolls = 0;
        watchQuizUpScrolls = 0;
        watchQuizPass = 0;
        watchQuizTapped.clear();
        watchQuizLetters.clear();
        watchClozePassage = "";
        watchClozeTotal = 0;
        watchClozeWords.clear();
        watchClozeFilled = 0;
        watchClozeFillFails = 0;
        watchClozeFillEmptyOnly = false;
        watchClozeExtraRemaining = 0;
        watchClozeExtraTries = 0;
        watchClozeProbeScrolls = 0;
        watchClozeHistory.clear();
        watchClozeRetries = 0;
        watchClozeRetrySolve = false;
        watchClozeRetryScrolls = 0;
    }

    /** 调起或复用系统内录，准备采集视频原音频。 */
    private void startWatchCapture(CampusService.Capture cap) {
        if (PlaybackCapture.running || PlaybackCapture.finishing) {
            notice("等待上一段音频任务结束…");
            schedule(600);
            return;
        }
        watchCaptureAt = clock();
        store.prefs.edit().remove("capture_signal").remove("listening_capture_result").apply();
        if (PlaybackCapture.courseAuthorized(cap.packageName)) {
            watchCapturePhase = "AUTH_WAIT";
            service.startService(new Intent(service, PlaybackCapture.class).setAction("course_next")
                    .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName).putExtra("duration", -1)
                    .putExtra("no_silence_stop", true));
            notice("准备内录视频原音频（沿用已授权内录）…");
            schedule(400);
            return;
        }
        Intent intent = new Intent(service, ListeningCaptureActivity.class)
                .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName)
                .putExtra("automatic", true)
                .putExtra("course_audio", true)
                .putExtra("no_silence_stop", true)
                .putExtra("duration", -1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        awaitingCaptureActivity = true;
        awaitingCaptureAt = clock();
        try {
            service.startActivity(intent);
        } catch (RuntimeException error) {
            awaitingCaptureActivity = false;
            monitor.resumeAfterPermission();
            finish("无法打开视频内录授权窗口：" + ModelClient.message(error) + "，不自动猜答案。");
            return;
        }
        watchCapturePhase = "AUTH_WAIT";
        ui.postDelayed(() -> {
            if (awaitingCaptureActivity) monitor.suspendForPermission();
        }, 450);
        notice("请在弹窗里允许录音权限和「开始录制/共享」以内录视频原音频…");
        schedule(600);
    }

    /** 视频要点页：每个“要点N”后面最近的英文要点句。 */
    private void collectWatchKeyPoints(List<PageModel.Line> lines) {
        if (lines == null) return;
        for (int i = 0; i < lines.size(); i++) {
            PageModel.Line label = lines.get(i);
            if (label == null || label.text == null) continue;
            if (!label.text.trim().matches("要点\\s*\\d+")) continue;
            for (int j = i + 1; j < Math.min(lines.size(), i + 8); j++) {
                PageModel.Line body = lines.get(j);
                if (body == null || body.text == null) continue;
                String text = body.text.trim();
                if (text.isEmpty() || text.matches(".*[\\u4e00-\\u9fff].*")) continue;
                if (!text.matches(".*[A-Za-z].*") || text.length() < 12) continue;
                watchKeyPoints.add(text);
                break;
            }
        }
    }

    /** 模型答题共用的视听上下文。 */
    // 视听题跨多个 Task，按实际作答顺序保存，保留填空重试记录。
    private void appendWatchReview(String item) {
        String previous = store.prefs.getString("review_answers", "");
        store.prefs.edit().putString("review_answers", previous + item + "\n").apply();
    }

    private String watchContext() {
        StringBuilder sb = new StringBuilder();
        sb.append("视频原文：\n").append(watchTranscript == null ? "" : watchTranscript).append('\n');
        if (!watchKeyPoints.isEmpty()) {
            sb.append("\n视频要点：\n");
            for (String point : watchKeyPoints) sb.append("- ").append(point).append('\n');
        }
        return sb.toString();
    }

    /**
     * 视频选择题：把题干、A-D 选项和视频原文交给模型逐题选择；模型没给答案时停止，不默认猜。
     * 选错时 U校园可能进入订正/重做分支；页面出现“提交/下一个Task”等由 handleWatching 处理。
     */
    private void handleWatchQuiz(CampusService.Capture cap, ListeningPage page) {
        List<PageModel.Line> lines = cap.lines;
        if (watchQuizSince == 0) watchQuizSince = clock();
        if (clock() - watchQuizSince > 420000) {
            finish("视频选择题作答超时，已停止听力训练。");
            return;
        }
        StringBuilder quiz = new StringBuilder();
        for (PageModel.Line row:lines) if (row.text!=null) quiz.append(row.text).append(' ');
        String visible = compact(quiz.toString());
        if (watchTranscript.isEmpty()) {
            String saved = store.prefs.getString("listening_watch_transcript","");
            String keys = store.prefs.getString("active_video_keys","");
            boolean matched = sameWatchMaterial(saved,quiz.toString());
            for (String key:keys.split("\n")) if (key.length()>=10 && visible.contains(key)) matched=true;
            if (matched && !saved.isEmpty()) {
                watchTranscript=saved;
                if(!reviewLinked) linkReview("视听原文\n"+saved,"中断后续答\n");
                watchCapturePhase="DONE";
                recovery("视听题干吻合，恢复本轮原文");
            }
        }
        if (!watchTranscript.isEmpty()) {
            String keys=store.prefs.getString("active_video_keys","");
            StringBuilder add=new StringBuilder(keys);
            for (PageModel.Line row:lines) {
                String question=compact(row.text);
                if (question.length()>=10 && question.endsWith("?") && !keys.contains(question)) add.append(question).append('\n');
            }
            if (add.length()!=keys.length()) store.prefs.edit().putString("active_video_keys",add.toString()).apply();
        }
        if (watchTranscript == null || watchTranscript.trim().isEmpty()) {
            String question=firstVideoQuestion(lines);
            if(watchReplayQuestion.isEmpty() && !question.isEmpty() && containsLine(lines,"看视频")
                    && containsLine(lines,"选出正确答案") && WatchPlayback.atStart(quiz.toString())
                    && watchVideoCenter(cap)!=null && !page.playing) {
                watchReplayQuestion=question;
                watchCapturePhase="";
                recovery("原文缺失，正在从选择题页重新采集本题视频");
                handleWatchVideo(cap,page);
                return;
            }
            finish("没有取得本题视频原文，请将本页视频归零并露出第一题后选「仅续答本轮」。");
            return;
        }
        if (watchModelFuture != null) {
            if (!watchModelFuture.isDone()) {
                if (clock() - watchModelAskAt > 90000) {
                    watchModelFuture.cancel(true);
                    watchModelFuture = null;
                    finish("视听选择题模型作答超时，已停止听力训练。");
                    return;
                }
                schedule(400);
                return;
            }
            String kind = watchModelKind;
            String askedKey = watchModelKey;
            String reply = "";
            try {
                reply = watchModelFuture.get();
            } catch (Exception ignored) {
            }
            watchModelFuture = null;
            watchModelKind = "";
            watchModelKey = "";
            if (!"quiz".equals(kind)) {
                schedule(400);
                return;
            }
            Log.i("CPB-L", "视听选择题原始回复：" + reply.replace('\n', ' ').replace('\r', ' '));
            String letter = parseWatchQuizAnswer(reply);
            if (letter.isEmpty()) {
                finish("模型没有给出视听选择题答案，已停止听力训练，不自动猜答案。");
                return;
            }
            watchQuizLetters.put(askedKey, letter);
            Log.i("CPB-L", "已获取视听选择题答案");
            schedule(300);
            return;
        }
        WatchChoice next = nextWatchQuizChoice(cap, watchQuizTapped);
        if (next != null) {
            String letter = watchQuizLetters.get(next.key);
            if (letter == null) {
                if (!config.ready()) {
                    finish("文本模型未配置，无法判断视听选择题，已停止听力训练。");
                    return;
                }
                String system = "你是英语视听答题助手。必须依据视频原文推理选项，可以写简短分析，"
                        + "但最后一行必须严格写成“答案：A/B/C/D”，只填一个字母。";
                startWatchModel("quiz", next.key, system, watchQuizPrompt(next),
                        "正在让模型对照视频原文回答视频题…");
                return;
            }
            WatchOption chosen = null;
            for (WatchOption option : next.options) {
                if (letter.equals(option.letter)) {
                    chosen = option;
                    break;
                }
            }
            if (chosen == null) {
                finish("模型给出的视听选择题答案 " + letter + " 不在选项里，已停止听力训练。");
                return;
            }
            if (chosen.line == null || chosen.line.bounds == null) {
                schedule(500);
                return;
            }
            int screenH = service.getResources().getDisplayMetrics().heightPixels;
            int cy = chosen.line.bounds.y();
            boolean tappable = chosen.line.bounds.bottom > chosen.line.bounds.top
                    && cy >= screenH * 0.06 && cy <= screenH * 0.94;
            if (!tappable) {
                boolean down = cy > screenH / 2;
                service.listeningScroll(cap, down);
                notice("正在滚动到可点击的视频题选项…");
                schedule(800);
                return;
            }
            if (tap(cap, chosen.line)) {
                watchQuizTapped.add(next.key);
                roundGate.activity();
                appendWatchReview(next.question + "\n" + letter + ". " + chosen.text);
                watchQuizDownScrolls = 0;
                Log.i("CPB-L", "已点击视听选项");
                notice("视听选择题已选择 " + letter + "…");
                cooldown(1000);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        if (!containsLine(lines, "还需完成")) {
            PageModel.Line forward = nextForwardButton(lines);
            if (forward != null) {
                if (tap(cap, forward)) {
                    notice("检测到选择题结果/订正页面，正在继续…");
                    cooldown(1500);
                    schedule(800);
                } else {
                    schedule(500);
                }
                return;
            }
            notice("等待视频题结果…");
            schedule(700);
            return;
        }
        if (watchQuizUpScrolls > 0) {
            if (service.listeningScroll(cap, false)) {
                watchQuizUpScrolls--;
                if (watchQuizUpScrolls == 0) {
                    watchQuizTapped.clear();
                    watchQuizDownScrolls = 0;
                    watchQuizPass++;
                    notice("还有题没选上，滚回顶部重试…");
                }
                schedule(900);
                return;
            }
            watchQuizUpScrolls--;
            schedule(800);
            return;
        }
        watchQuizDownScrolls++;
        if (watchQuizDownScrolls > 6) {
            if (watchQuizPass < 4) {
                watchQuizUpScrolls = 6;
                watchQuizDownScrolls = 0;
                notice("还有题没选上，滚回顶部重试…");
                schedule(900);
                return;
            }
            finish("视频选择题选项未能全部选中，已停止听力训练。");
            return;
        }
        if (service.listeningScroll(cap, true)) {
            notice("向下查看尚未作答的视频题…");
            schedule(1000);
        } else {
            schedule(700);
        }
    }

    /** 启动一个视听训练用的模型请求。 */
    /** 推理型听力题优先开 deepseek-flash 的 thinking；不支持/空返回时回退快速模型，避免整题失败。 */
    private static String reasoningChat(Store.Config cfg, String system, String prompt, int tokens) throws Exception {
        try {
            String reply = ModelClient.chatThinking(cfg, system, prompt, tokens);
            if (reply != null && !reply.trim().isEmpty()) return reply;
            Log.i("CPB-L", "思考模型返回空内容，回退快速模型");
        } catch (Exception failure) {
            Log.i("CPB-L", "思考模型调用失败，回退快速模型：" + failure.getClass().getSimpleName());
        }
        return ModelClient.chat(cfg, system, prompt, Math.min(tokens, 1000));
    }

    private void startWatchModel(String kind, String key, String system, String prompt, String waitingText) {
        final Store.Config cfg = config;
        watchModelKind = kind;
        watchModelKey = key;
        watchModelAskAt = clock();
        final boolean reasoning = "quiz".equals(kind);
        final boolean check=store.prefs.getBoolean("last_percent_watching_check",false);
        if (check) recovery("上次视听未满分，追加语境核对");
        watchModelFuture = ModelClient.WORK.submit(() -> {
            String initial=reasoning ? reasoningChat(cfg,system,prompt,1600) : ModelClient.chat(cfg,system,prompt,1000);
            if (!check || Thread.currentThread().isInterrupted()) return initial;
            try {
                String audit=reasoningChat(cfg,system,prompt+"\n复核初选："+initial
                        +"\n逐项检查原文依据与上下文，排除与已印单词重复的填法；有明确证据才改选。仍按原输出格式。",2200);
                return audit==null || audit.trim().isEmpty()?initial:audit;
            } catch (Exception unavailable) { return initial; }
        });
        notice(waitingText);
        schedule(400);
    }

    private static String parseWatchLetter(String reply) {
        if (reply == null) return "";
        Matcher matcher = Pattern.compile("(?<![A-Za-z])([A-Da-d])(?![A-Za-z])").matcher(reply);
        if (matcher.find()) return matcher.group(1).toUpperCase(Locale.ROOT);
        return "";
    }

    /** 视频选择题只认最后一行/显式“答案：X”，不能被分析过程中的 A/B/C/D 干扰。 */
    private static String parseWatchQuizAnswer(String reply) {
        if (reply == null) return "";
        String text = reply.trim();
        if (text.isEmpty()) return "";
        String[] lines = text.split("\\r?\\n");
        Pattern linePattern = Pattern.compile("(?i)^(?:答案|answer)?\\s*[：:]?\\s*([A-D])\\s*[。.、)]?$");
        for (int i = lines.length - 1; i >= 0; i--) {
            Matcher matcher = linePattern.matcher(lines[i].trim());
            if (matcher.matches()) return matcher.group(1).toUpperCase(Locale.ROOT);
        }
        Matcher labelled = Pattern.compile("(?i)(?:最终答案|答案|answer)\\s*[：:]\\s*([A-D])(?![A-Za-z])")
                .matcher(text);
        String found = "";
        while (labelled.find()) found = labelled.group(1).toUpperCase(Locale.ROOT);
        return found;
    }

    private String watchQuizPrompt(WatchChoice choice) {
        StringBuilder sb = new StringBuilder();
        sb.append(watchContext());
        sb.append("\n题目：").append(choice.question).append('\n');
        for (WatchOption option : choice.options) {
            sb.append(option.letter).append(". ").append(option.text).append('\n');
        }
        sb.append("\n请严格按以下要求作答：\n")
                .append("1. 先定位与题干相关的视频原句，特别注意专家/说话者的观点、态度和转折词；\n")
                .append("2. 逐个核对选项与原文，原文没有依据的不要凭常识或标题补；\n")
                .append("3. 前面可以写简短分析，但最后一行必须严格写成：答案：A（只填一个字母 A/B/C/D）。");
        return sb.toString();
    }

    /**
     * 视频填空题：根据视频原文让模型按空号给出单词，再逐空填入输入框；不再使用占位词。
     */
    private void handleWatchBlanks(CampusService.Capture cap, ListeningPage page) {
        List<PageModel.Line> lines = cap.lines;
        if ((watchTranscript == null || watchTranscript.isEmpty()) && watchFillRemaining(lines) > 0) {
            String saved = store.prefs.getString("listening_watch_transcript", "");
            if (sameWatchMaterial(saved, buildWatchClozePassage(lines, new int[1]))) {
                watchTranscript = saved;
                watchCapturePhase = "DONE";
                linkReview("视听原文\n"+saved,"中断后续答\n");
                Log.i("CPB-L", "视听续答：题文匹配，只补空白项");
            }
        }
        if (watchTranscript == null || watchTranscript.trim().isEmpty()) {
            StringBuilder label=new StringBuilder();
            for(PageModel.Line row:lines) if(row.text!=null) label.append(row.text).append(' ');
            String key=clozeReplayKey(lines);
            if(watchReplayQuestion.isEmpty() && !key.isEmpty() && containsLine(lines,"看视频")
                    && WatchPlayback.atStart(label.toString()) && watchVideoCenter(cap)!=null && !page.playing) {
                watchReplayQuestion=key;
                watchCapturePhase="";
                recovery("原文缺失，正在从填空页重新采集本题视频");
                handleWatchVideo(cap,page);
                return;
            }
            finish("没有取得本题视频原文，请将填空页顶部视频归零后选「仅续答本轮」。");
            return;
        }
        if (watchModelFuture != null) {
            if (!watchModelFuture.isDone()) {
                if (clock() - watchModelAskAt > 90000) {
                    watchModelFuture.cancel(true);
                    watchModelFuture = null;
                    finish("视听填空模型作答超时，已停止听力训练。");
                    return;
                }
                schedule(400);
                return;
            }
            String kind = watchModelKind;
            String reply = "";
            try {
                reply = watchModelFuture.get();
            } catch (Exception ignored) {
            }
            watchModelFuture = null;
            watchModelKind = "";
            watchModelKey = "";
            boolean extra = "cloze-extra".equals(kind);
            boolean retry = "cloze-retry".equals(kind);
            if (!"cloze".equals(kind) && !extra && !retry) {
                schedule(400);
                return;
            }
            int expected = extra ? watchClozeExtraRemaining
                    : retry ? correction.targets.size() : watchClozeTotal;
            List<String> words = parseWatchWords(reply, expected);
            if (words.size() < expected) {
                finish("模型没有给出完整的视听填空答案，已停止听力训练，不自动猜答案。");
                return;
            }
            watchClozeWords.clear();
            for (int i = 0; i < expected; i++) watchClozeWords.add(words.get(i));
            if (retry) {
                notice("已得到订正词，正在按原空号核对…");
                schedule(300);
                return;
            } else if (extra) {
                watchClozeHistory.addAll(watchClozeWords);
            } else {
                watchClozeHistory.clear();
                watchClozeHistory.addAll(watchClozeWords);
            }
            watchClozeFillEmptyOnly = !retry;
            watchClozeTotal = expected;
            watchClozeFilled = 0;
            watchClozeFillFails = 0;
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < watchClozeWords.size(); i++) {
                if (i > 0) joined.append(", ");
                joined.append(watchClozeWords.get(i));
            }
            appendWatchReview("填空 " + joined);
            Log.i("CPB-L", "已获取填空答案，空数=" + expected);
            notice("已得到 " + expected + " 个填空答案，开始写入…");
            schedule(300);
            return;
        }
        if (!watchClozeWords.isEmpty() && watchClozeFilled < watchClozeWords.size()) {
            String word = watchClozeWords.get(watchClozeFilled);
            boolean filled = watchClozeFillEmptyOnly
                    ? service.fillEmptyEditableAt(cap, 0, word) > 0
                    : service.fillEditableAt(cap, watchClozeFilled, word) > 0;
            if (filled) {
                watchClozeFilled++;
                roundGate.activity();
                watchClozeFillFails = 0;
                Log.i("CPB-L", "视听填空已填第 " + watchClozeFilled + " 空");
                notice("正在填写视频填空（" + watchClozeFilled + "/" + watchClozeWords.size() + "）…");
                cooldown(300);
                schedule(600);
                return;
            }
            if (++watchClozeFillFails == 3 && !watchClozeRetrySolve) {
                service.listeningScroll(cap, true);
                notice("正在定位未填写的输入框…");
                schedule(800);
                return;
            }
            if (watchClozeFillFails > 12) {
                finish("填写视听填空第 " + (watchClozeFilled + 1) + " 空失败，已停止听力训练。");
                return;
            }
            schedule(500);
            return;
        }
        int remaining = watchFillRemaining(lines);
        int[] lastNumber = {0};
        String passage = buildWatchClozePassage(lines, lastNumber);
        Matcher markers = Pattern.compile("\\[空(\\d+)\\]").matcher(passage);
        Set<String> visible = new LinkedHashSet<>();
        while (markers.find()) visible.add(markers.group(1));
        if (visible.isEmpty()) {
            if (++watchClozeProbeScrolls > 6) {
                finish("没有找到可见的空位，已保留进度，可滚动到空位后继续。");
                return;
            }
            service.listeningScroll(cap, watchClozeProbeScrolls <= 4);
            notice("正在查找剩余视频填空…");
            schedule(750);
            return;
        }
        if (!config.ready() || ++watchClozeExtraTries > 12) {
            finish("填空模型未配置或补题次数超限，已保留进度。");
            return;
        }
        watchClozeProbeScrolls = 0;
        int count = visible.size();
        if (remaining > 0 && count > remaining) {
            finish("页面空号与剩余数量不一致，暂停以免覆盖已答项。");
            return;
        }
        watchClozePassage = passage;
        watchClozeExtraRemaining = count;
        String system = "根据视频原文和完整题干语法还原标记处的单词。每空一个英文单词，不能重复紧邻空位的印刷词。"
                + "转写可能有近音错误，优先核对空前后词、固定搭配和语义，特别检查短动词。"
                + "只返回可见空号 " + visible + " 的答案，按出现顺序输出 " + count + " 行，每行一个词，无编号。";
        Log.i("CPB-L", "视听填空可见空号 " + visible + "，剩余 " + remaining);
        startWatchModel("cloze-extra", compact(passage), system,
                watchContext() + "\n当前填空段落：\n" + passage, "正在核对可见填空 " + visible);
    }

    // 至少两个不同的连续四词片段吻合才允许使用已存视频转写。
    static boolean sameWatchMaterial(String saved, String passage) {
        String corpus = " " + saved.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim() + " ";
        String[] words = passage.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim().split(" ");
        Set<String> hits = new LinkedHashSet<>();
        for (int i = 3; i < words.length; i++) {
            String group = " " + words[i-3] + " " + words[i-2] + " " + words[i-1] + " " + words[i] + " ";
            if (corpus.contains(group) && hits.add(group)) i += 3;
        }
        return hits.size() >= 2;
    }

    /** 页面底部「还需完成N处填空」的剩余空数；看不到时返回 0。 */
    private static int watchFillRemaining(List<PageModel.Line> lines) {
        if (lines == null) return 0;
        Pattern pattern = Pattern.compile("还需完成\\s*(\\d+)\\s*处填空");
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null) continue;
            Matcher matcher = pattern.matcher(line.text);
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private static String buildWatchClozePassage(List<PageModel.Line> lines, int[] blanksOut) {
        StringBuilder passage = new StringBuilder();
        int max = 0;
        String prior = "";
        if (lines != null) {
            for (PageModel.Line line : lines) {
                if (line == null || line.text == null) continue;
                String text = line.text.trim();
                if (text.isEmpty()) continue;
                if (text.matches("\\d{1,2}")) {
                    int number;
                    try {
                        number = Integer.parseInt(text);
                    } catch (NumberFormatException failure) {
                        continue;
                    }
                    if (number >= 1 && number <= 30) {
                        passage.append(" [空").append(number).append("] ");
                        if (number > max) max = number;
                    }
                    continue;
                }
                if (text.matches(".*[\\u4e00-\\u9fff].*")) continue;
                if (text.matches("\\d{1,2}:\\d{2}") || text.matches("\\d+(\\.\\d+)?x")) continue;
                if ("While-watching".equals(text) || "Pre".equals(text)
                        || "While".equals(text) || "Post".equals(text)) continue;
                if (!text.equals(prior)) passage.append(text).append(' ');
                prior = text;
            }
        }
        blanksOut[0] = max;
        return passage.toString().trim();
    }

    /** 从模型回复按行取填空单词（最多 expected 个），容忍编号。 */
    private static List<String> parseWatchWords(String reply, int expected) {
        List<String> words = new ArrayList<>();
        if (reply == null || expected <= 0) return words;
        String[] replyLines = reply.split("\\r?\\n");
        for (String raw : replyLines) {
            if (words.size() >= expected) break;
            String line = raw.trim();
            if (line.isEmpty()) continue;
            line = line.replaceFirst("(?i)^\\s*(?:blank|空)\\s*\\d+\\s*[:：.、)\\-]?\\s*", "");
            line = line.replaceFirst("^\\s*\\d+\\s*[:：.、)\\-]?\\s*", "");
            line = line.replaceAll("^[\"'`\\(\\[]+", "").replaceAll("[\"'`\\)\\],.;:]+$", "").trim();
            if (line.isEmpty()) continue;
            String[] tokens = line.split("[^A-Za-z'\\-]+");
            String picked = "";
            for (String token : tokens) {
                if (!token.isEmpty()) {
                    picked = token;
                    break;
                }
            }
            if (picked.isEmpty()) continue;
            words.add(picked.toLowerCase(Locale.ROOT));
        }
        if (words.size() < expected) {
            Matcher matcher = Pattern.compile("[A-Za-z][A-Za-z'\\-]*").matcher(reply);
            while (matcher.find() && words.size() < expected) {
                String word = matcher.group().toLowerCase(Locale.ROOT);
                if (!words.contains(word)) words.add(word);
            }
        }
        return words;
    }

    /** Post-watching：逐句精听页直接下一个Task，配音页进入配音循环。 */
    private void handlePostWatching(CampusService.Capture cap, ListeningPage page) {
        List<PageModel.Line> lines = cap.lines;
        boolean dubbing = containsLine(lines, "点击配音") || containsLine(lines, "配音失败")
                || containsLine(lines, "待配音") || containsLine(lines, "配音中")
                || containsLine(lines, "正在配音")
                || (containsLine(lines, "还需完成") && containsLine(lines, "句配音"));
        if (dubbing) {
            handleDubbing(cap, page);
            return;
        }
        PageModel.Line nextTask = findLine(lines, "下一个Task");
        if (nextTask != null) {
            if (tap(cap, nextTask)) {
                resetDubbing();
                clearSpeech();
                notice("正在进入下一个 Task…");
                cooldown(1600);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        PageModel.Line submit = findLine(lines, "提交");
        if (submit != null) {
            if (tap(cap, submit)) {
                resetDubbing();
                clearSpeech();
                notice("正在提交 Post-watching…");
                cooldown(1800);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        if (containsLine(lines, "逐句精听") || containsLine(lines, "点击句子")) {
            notice("Post-watching 逐句精听页，等待下一步…");
            schedule(700);
            return;
        }
        PageModel.Line forward = nextForwardButton(lines);
        if (forward != null) {
            if (tap(cap, forward)) {
                clearSpeech();
                notice("正在继续 Post-watching…");
                cooldown(1500);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        notice("等待 Post-watching 页面…");
        schedule(700);
    }

    /**
     * 配音实战：每个句子点麦克风后约 4 秒自动结束，点后立刻播放该句 TTS。
     * 成功以底部“还需完成N句配音”减少为准；页面出现“配音失败/未检测到有效语音”时重录。
     */
    private void handleDubbing(CampusService.Capture cap, ListeningPage page) {
        List<PageModel.Line> lines = cap.lines;
        int remaining = dubbingRemaining(lines);
        PageModel.Line submit = findLine(lines, "提交");
        if (submit != null && (remaining < 0 || remaining == 0)) {
            if (tap(cap, submit)) {
                resetDubbing();
                clearSpeech();
                notice("正在提交配音作品…");
                cooldown(1800);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        PageModel.Line nextTask = findLine(lines, "下一个Task");
        if (nextTask != null && remaining <= 0) {
            if (tap(cap, nextTask)) {
                resetDubbing();
                clearSpeech();
                notice("正在进入下一个 Task…");
                cooldown(1600);
                schedule(900);
            } else {
                schedule(500);
            }
            return;
        }
        long now = clock();
        if ("WAIT".equals(dubPhase)) {
            if (remaining >= 0 && remaining < dubCountBefore) {
                Log.i("CPB-L", "配音成功：remaining " + dubCountBefore + "→" + remaining);
                if (!dubAttemptSentence.isEmpty()) dubDone.add(dubAttemptSentence);
                dubPhase = "";
                dubAttemptSentence = "";
                schedule(450);
                return;
            }
            long elapsed = now - dubTapAt;
            boolean busy = containsLine(lines, "配音中") || containsLine(lines, "正在配音")
                    || containsLine(lines, "点击提交") || containsLine(lines, "录音中")
                    || containsLine(lines, "正在录音");
            boolean failed = containsLine(lines, "配音失败")
                    || containsLine(lines, "未检测到有效语音")
                    || containsLine(lines, "请重新录制");
            if (busy) {
                notice("U校园正在录音，等待配音提交…");
                schedule(700);
                return;
            }
            if (audio.isPlaying() || (elapsed < 30000 && !(failed && elapsed >= 2500))) {
                notice("正在朗读配音并等待结果…");
                schedule(700);
                return;
            }
            Log.i("CPB-L", "配音重录：failed=" + failed + " elapsed=" + elapsed
                    + " remaining=" + remaining);
            dubTries++;
            if (dubTries > 4) {
                finish("配音多次失败，已停止听力训练，请查看页面。");
                return;
            }
            dubPhase = "PREP";
            dubAttemptSentence = "";
            preparedKey = "dub|" + dubSentence;
            prepared = false;
            skipPlay = false;
            preparedAt = now;
            pendingPlay = false;
            audio.prepare(dubSentence, false);
            notice("配音未通过，重新朗读并重试…");
            schedule(600);
            return;
        }
        PageModel.Line label = findLine(lines, "点击配音");
        if (label == null) {
            if ("PREP".equals(dubPhase)) {
                notice("等待配音输入区…");
                schedule(600);
                return;
            }
            PageModel.Line row = unfinishedDubbingRow(lines);
            if (row != null && tap(cap, row)) {
                notice("正在展开下一句配音…");
                cooldown(900);
                schedule(850);
                return;
            }
            if (remaining == 0) {
                notice("等待配音提交按钮…");
            } else {
                notice("等待配音页面加载…");
            }
            schedule(700);
            return;
        }
        int height=service.getResources().getDisplayMetrics().heightPixels;
        if (label.bounds==null || !ListeningMicGate.visible(label.bounds.top,label.bounds.bottom,height)) {
            if (++micScrolls>5) { finish("配音麦克风仍被遮挡，已暂停。"); return; }
            boolean down=label.bounds==null || label.bounds.y()>height/2;
            service.listeningScroll(cap,down,true);
            recovery("配音麦克风被遮挡，滚动后重新识别");
            schedule(850);
            return;
        }
        micScrolls=0;
        String sentence = dubbingSentence(lines, label);
        if (sentence.isEmpty()) {
            notice("等待配音句子…");
            schedule(600);
            return;
        }
        if (dubDone.contains(sentence)) {
            PageModel.Line row = unfinishedDubbingRow(lines);
            if (row != null && tap(cap, row)) {
                notice("正在展开下一句配音…");
                cooldown(900);
                schedule(850);
                return;
            }
            notice("等待下一句配音…");
            schedule(700);
            return;
        }
        if (!sentence.equals(dubSentence) || "".equals(dubPhase)) {
            Log.i("CPB-L", "配音长度=" + sentence.length());
            dubSentence = sentence;
            dubTries = 0;
            dubAttemptSentence = "";
            dubPhase = "PREP";
            preparedKey = "dub|" + sentence;
            prepared = false;
            skipPlay = false;
            preparedAt = now;
            pendingPlay = false;
            audio.prepare(sentence, false);
            notice("正在准备配音语音…");
            schedule(600);
            return;
        }
        if (!prepared) {
            if (now - preparedAt > 60000) {
                finish("配音语音准备超时，已停止听力训练。");
                return;
            }
            schedule(700);
            return;
        }
        if (skipPlay) {
            finish("配音语音生成失败，已停止听力训练。");
            return;
        }
        if (tapFollow(cap, label)) {
            dubAttemptSentence = sentence;
            dubCountBefore = remaining;
            dubPhase = "WAIT";
            dubTapAt = clock();
            dubTries++;
            waitForMic();
            schedule(180);
        } else {
            schedule(500);
        }
    }

    private void resetDubbing() {
        dubSentence = "";
        dubPhase = "";
        dubAttemptSentence = "";
        dubTries = 0;
        dubCountBefore = 0;
        dubDone.clear();
    }

    /** 找视频页中央的大播放区域：视频控件常常没有文字，只能用尺寸/位置/比例从无障碍树里认。 */
    private PageModel.Bounds watchVideoCenter(CampusService.Capture cap) {
        if (cap == null || cap.tree == null) return null;
        int left = 0, top = 0, right = 0, bottom = 0;
        long rootArea = -1;
        for (int i = 0; i < cap.tree.length(); i++) {
            JSONObject node = cap.tree.optJSONObject(i);
            if (node == null || !node.optBoolean("visible")) continue;
            JSONArray rect = node.optJSONArray("bounds");
            if (rect == null || rect.length() < 4) continue;
            int l = rect.optInt(0), t = rect.optInt(1), r = rect.optInt(2), b = rect.optInt(3);
            long area = (long) (r - l) * (b - t);
            if (area > rootArea) {
                rootArea = area;
                left = l; top = t; right = r; bottom = b;
            }
        }
        if (rootArea <= 0) {
            android.util.DisplayMetrics metrics = service.getResources().getDisplayMetrics();
            left = 0; top = 0; right = metrics.widthPixels; bottom = metrics.heightPixels;
        }
        int rootW = right - left;
        int rootH = bottom - top;
        long bestArea = 0;
        PageModel.Bounds best = null;
        for (int i = 0; i < cap.tree.length(); i++) {
            JSONObject node = cap.tree.optJSONObject(i);
            if (node == null || !node.optBoolean("visible") || !node.optBoolean("enabled")
                    || !node.optBoolean("clickable")) continue;
            if (!node.optString("text").isEmpty() || !node.optString("contentDescription").isEmpty()) continue;
            JSONArray rect = node.optJSONArray("bounds");
            if (rect == null || rect.length() < 4) continue;
            int l = rect.optInt(0), t = rect.optInt(1), r = rect.optInt(2), b = rect.optInt(3);
            int w = r - l, h = b - t;
            if (w < rootW * 0.45 || h < rootH * 0.08 || h > rootH * 0.45) continue;
            if (w > rootW * 0.98 || w < h || w > h * 3) continue;
            if (t < top + rootH * 0.10) continue;
            int cx = (l + r) / 2;
            int cy = (t + b) / 2;
            if (cy > top + rootH * 0.65) continue;
            if (Math.abs(cx - (left + right) / 2) > rootW * 0.15) continue;
            long area = (long) w * h;
            if (area > bestArea) {
                bestArea = area;
                best = new PageModel.Bounds(cx - 8, cy - 8, cx + 8, cy + 8);
            }
        }
        if (best != null) return best;
        int cx = (left + right) / 2;
        int cy = top + Math.round(rootH * 0.34f);
        return new PageModel.Bounds(cx - 8, cy - 8, cx + 8, cy + 8);
    }

    /** 在视频选择题页找一道还没点击过的题，返回题干 key、题干和四个选项。 */
    private WatchChoice nextWatchQuizChoice(CampusService.Capture cap, Set<String> done) {
        List<PageModel.Line> lines = cap.lines;
        if (lines == null) return null;
        int screenH = service.getResources().getDisplayMetrics().heightPixels;
        int minY = Math.max(200, screenH / 8);
        int maxY = Math.round(screenH * 0.80f);
        for (int i = 0; i < lines.size(); i++) {
            PageModel.Line a = lines.get(i);
            if (a == null || a.bounds == null) continue;
            if (!"a".equals(compact(a.text))) continue;
            PageModel.Line firstOption = watchNextLine(lines, i);
            if (firstOption == null || firstOption.bounds == null) continue;
            int optionY = firstOption.bounds.y();
            if (optionY < minY || optionY > maxY) continue;
            WatchOption[] found = new WatchOption[4];
            for (int j = i; j < Math.min(lines.size(), i + 18); j++) {
                PageModel.Line label = lines.get(j);
                if (label == null || label.text == null) continue;
                String t = compact(label.text);
                int index;
                if ("a".equals(t)) index = 0;
                else if ("b".equals(t)) index = 1;
                else if ("c".equals(t)) index = 2;
                else if ("d".equals(t)) index = 3;
                else continue;
                if (found[index] != null) continue;
                PageModel.Line option = watchNextLine(lines, j);
                if (option == null || option.bounds == null) continue;
                found[index] = new WatchOption(String.valueOf((char) ('A' + index)),
                        option.text.trim(), option);
            }
            if (found[0] == null || found[1] == null || found[2] == null || found[3] == null) continue;
            PageModel.Line question = watchPrevLine(lines, i);
            if (question == null) continue;
            String qt = question.text == null ? "" : question.text.trim();
            if (qt.length() < 8 || !qt.contains("?") || qt.matches(".*[\\u4e00-\\u9fff].*")) continue;
            String key = compact(qt);
            if (done.contains(key)) continue;
            WatchChoice choice = new WatchChoice(key, qt);
            for (WatchOption option : found) choice.options.add(option);
            return choice;
        }
        return null;
    }

    private static PageModel.Line watchPrevLine(List<PageModel.Line> lines, int index) {
        for (int i = index - 1; i >= 0; i--) {
            PageModel.Line line = lines.get(i);
            if (line != null && line.text != null && !line.text.trim().isEmpty()) return line;
        }
        return null;
    }

    private static PageModel.Line watchNextLine(List<PageModel.Line> lines, int index) {
        for (int i = index + 1; i < lines.size(); i++) {
            PageModel.Line line = lines.get(i);
            if (line != null && line.text != null && !line.text.trim().isEmpty()) return line;
        }
        return null;
    }

    private static int dubbingRemaining(List<PageModel.Line> lines) {
        if (lines == null) return -1;
        Pattern pattern = Pattern.compile("还需完成(\\d+)句配音");
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null) continue;
            Matcher matcher = pattern.matcher(compact(line.text));
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return -1;
    }

    /** 配音卡片上“点击配音”上方最近的一行英文就是要朗读的句子。 */
    private static String dubbingSentence(List<PageModel.Line> lines, PageModel.Line label) {
        int index = lines.indexOf(label);
        if (index < 0) return "";
        for (int i = index - 1; i >= 0; i--) {
            PageModel.Line line = lines.get(i);
            if (line == null || line.text == null) continue;
            String text = line.text.trim();
            if (text.length() < 12 || text.length() > 600) continue;
            if (text.matches(".*[\\u4e00-\\u9fff].*") || !text.matches(".*[A-Za-z].*")) continue;
            String key = compact(text);
            if (key.equals("post-watching") || key.equals("pre") || key.equals("while")
                    || key.equals("post") || key.equals("1x") || key.equals("点击配音")
                    || key.equals("播放原音")) continue;
            return text;
        }
        return "";
    }

    /** 收起状态的“待配音”整句行，点它可展开下一句录音区。 */
    private static PageModel.Line unfinishedDubbingRow(List<PageModel.Line> lines) {
        if (lines == null) return null;
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null) continue;
            String text = line.text.trim();
            if (text.length() < 30 || !text.contains("待配音")) continue;
            if (text.contains("点击配音") || text.contains("提交后")) continue;
            return line;
        }
        return null;
    }

    /**
     * While-listening：先申请系统内录授权（一次），等 PlaybackCapture 开始收音后点 U校园 播放键，
     * 播放结束立刻停止采集并转写；然后扫描全部题目与选项、让模型对照原文作答、逐题点击并进入 Post。
     */
    // 播放器将时钟拆成单个字符。只认带总时长的时间对，避开顶部训练计时。
    static int elapsedSeconds(String display) {
        Matcher m = Pattern.compile("(\\d{2}):([0-5]\\d)/\\d{2}:[0-5]\\d")
                .matcher(display.replaceAll("[\\s\\u00a0]+", ""));
        return m.find() ? Integer.parseInt(m.group(1))*60 + Integer.parseInt(m.group(2)) : -1;
    }

    // 播完后有的播放器归零，有的停在总时长。只在中段停住时尝试续播。
    static int pausedSecond(String display) {
        Matcher m=Pattern.compile("(\\d{2}):([0-5]\\d)/(\\d{2}):([0-5]\\d)")
                .matcher(display.replaceAll("[\\s\\u00a0]+",""));
        if (!m.find()) return -1;
        int pos=Integer.parseInt(m.group(1))*60+Integer.parseInt(m.group(2));
        int total=Integer.parseInt(m.group(3))*60+Integer.parseInt(m.group(4));
        return pos>0 && pos+1<total ? pos : -1;
    }

    private String currentAudioProbe(CampusService.Capture cap) {
        whileQuestions.clear();
        mergeWhileQuestions(cap.lines);
        String probe=whileFingerprint();
        whileQuestions.clear();
        return probe;
    }

    private boolean alreadyPlaying(CampusService.Capture cap, ListeningPage page) {
        StringBuilder display = new StringBuilder();
        for (PageModel.Line line : cap.lines) if (line.text != null) display.append(line.text);
        int elapsed = elapsedSeconds(display.toString());
        boolean active = page.playing || service.campusAudioPlaying();
        Log.i("CPB-L", "While 起录检查，进度秒=" + elapsed + " 播放中=" + active);
        return partialAudio(elapsed, page.playing, active);
    }

    // 全局媒体活动可能是上一题的反馈音。实际进度为零且播放器未显示暂停时允许从头录制。
    static boolean partialAudio(int elapsed, boolean playerRunning, boolean mediaActive) {
        return elapsed > 0 || playerRunning || (elapsed < 0 && mediaActive);
    }

    static boolean matchingProbe(String saved, String probe) {
        if (saved.isEmpty() || probe.isEmpty()) return false;
        Set<String> full = new LinkedHashSet<>(java.util.Arrays.asList(saved.split("\n")));
        Set<String> current = new LinkedHashSet<>(java.util.Arrays.asList(probe.split("\n")));
        return current.size()>=2 && full.containsAll(current);
    }

    private void resetWhileScan() {
        whileQuestions.clear();
        whileAnswers.clear();
        whileSelected.clear();
        whileScrolls=whileBack=whileAnswerScrolls=expectedWhile=scanRepairs=0;
        whileScanPrev="";
        whileScanAfter=0;
        preScanDone=false;
    }

    boolean canStopWhileSegment() {
        return active && PlaybackCapture.running && (("WAIT_TRANSCRIBE".equals(whilePhase) && !whileStopping)
                || "WAIT_END".equals(watchCapturePhase));
    }

    void endWhileManually() {
        if(!canStopWhileSegment()) return;
        if("WAIT_END".equals(watchCapturePhase)) {
            if(watchGuard.manual(clock()-watchCaptureAt,watchSilence())) finishWatchRecording();
            else notice("视频未播完或尚未采到声音，继续等待…");
            return;
        }
        long now=clock();
        if(!playbackEnd.canFinishManually(now,now-whileTapAt,PlaybackCapture.lastVoiceAt)) {
            notice("音频未结束或尚未采到声音，继续等待…");
            return;
        }
        stopWhileSegment();
    }

    private void stopWhileSegment() {
        whileHeard=false;
        whileStopping=true;
        whileStopTime=whileAuthAt=clock();
        resetWhileScan();
        if(PlaybackCapture.running) service.finishCourseAudio();
        notice("播放结束，正在转写并扫描选项…");
        schedule(180);
    }

    private void handleWhile(CampusService.Capture cap, ListeningPage page) {
        if (containsLine(cap.lines, "While-watching") || containsLine(cap.lines, "看视频，")) {
            handleWatching(cap, page);
            return;
        }
        if (!resumeSaved && whilePhase.isEmpty()) {
            String saved = store.prefs.getString("while_resume_fingerprint", "");
            if (!saved.isEmpty()) {
                mergeWhileQuestions(cap.lines);
                String probe = whileFingerprint();
                whileQuestions.clear();
                resumeSaved = matchingProbe(saved,probe);
            }
        }
        if (resumeSaved && whilePhase.isEmpty()) {
            String saved = store.prefs.getString("while_resume_transcript", "");
            String savedFingerprint = store.prefs.getString("while_resume_fingerprint", "");
            if (saved.trim().isEmpty() || savedFingerprint.trim().isEmpty()) {
                finish("没有可安全续答的 While 原文与题目指纹，已停止续答，避免答错。");
                return;
            }
            Log.i("CPB-L", "While 续答：载入已保存原文 " + saved.length()
                    + " 字，题目指纹长度=" + savedFingerprint.length());
            whileTranscript = saved;
            whileQuestions.clear();
            whileAnswers.clear();
            whileSelected.clear();
            whileScrolls = 0;
            whileScanPrev = "";
            whileBack = 0;
            whileAnswerScrolls = 0;
            whileRetryUps = 0;
            whileRetryPasses = 0;
            whileStopping = false;
            whileHeard = false;
            whilePhase = "RESUME_UP";
            resumeTopScrolls = 12;
            notice("正在使用已保存的听力原文续答当前页…");
            schedule(400);
            return;
        }
        if (whilePhase.isEmpty()) {
            if (alreadyPlaying(cap, page)) {
                finish("缺少听力开头，未提交答案。请回 U听力首页点继续训练，等进度归零再开始。");
                return;
            }
            if (!config.captureReady()) {
                whileFallback("转写模型不可用");
                return;
            }
            whileHeard = false;
            whileStopping = false;
            if (PlaybackCapture.courseAuthorized(cap.packageName)) {
                if (PlaybackCapture.running || PlaybackCapture.finishing) {
                    notice("等待上一段音频任务结束…");
                    schedule(600);
                    return;
                }
                store.prefs.edit().remove("capture_signal").remove("listening_capture_result").apply();
                service.startService(new Intent(service, PlaybackCapture.class).setAction("course_next")
                        .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName).putExtra("duration", -1)
                        .putExtra("no_silence_stop", true));
                whilePhase = "AUTH_WAIT";
                whileAuthAt = clock();
                notice("准备内录 While 听力（沿用已授权的内录）…");
                schedule(400);
                return;
            }
            if (PlaybackCapture.running || PlaybackCapture.finishing) {
                finish("上一段音频任务还在进行，请稍后再试。");
                return;
            }
            store.prefs.edit().remove("capture_signal").remove("listening_capture_result").apply();
            Intent intent = new Intent(service, ListeningCaptureActivity.class)
                    .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName)
                    .putExtra("automatic", true)
                    .putExtra("course_audio", true)
                    .putExtra("no_silence_stop", true)
                    .putExtra("duration", -1)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            awaitingCaptureActivity = true;
            awaitingCaptureAt = clock();
            try {
                service.startActivity(intent);
            } catch (RuntimeException error) {
                awaitingCaptureActivity = false;
                monitor.resumeAfterPermission();
                whileFallback("无法打开内录授权窗口：" + ModelClient.message(error));
                return;
            }
            // 先保留浮窗可见再启动授权页：MIUI 会把“先收起浮窗再起 Activity”判成后台启动并拒绝。
            ui.postDelayed(() -> {
                if (awaitingCaptureActivity) monitor.suspendForPermission();
            }, 450);
            whilePhase = "AUTH_WAIT";
            whileAuthAt = clock();
            notice("请在弹窗里允许录音权限和「开始录制/共享」以内录听力音频…");
            schedule(600);
            return;
        }
        if ("RESUME_UP".equals(whilePhase)) {
            if (resumeTopScrolls <= 0) {
                whilePhase = "SCAN";
                notice("已回到顶部，开始扫描题目…");
                schedule(350);
                return;
            }
            if (service.listeningScroll(cap, false)) {
                resumeTopScrolls--;
                notice("正在回到 While 页面顶部…");
                schedule(500);
                return;
            }
            resumeTopScrolls = 0;
            schedule(300);
            return;
        }
        if ("AUTH_WAIT".equals(whilePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("play".equals(signal)) {
                whilePhase = "TAP_PLAY";
                whileAuthAt = clock();
                whileHeard = false;
                whileStopping = false;
                whileTapTries = 0;
                schedule(500);
                return;
            }
            if ("cancel".equals(signal) || "error".equals(signal)) {
                whileFallback("内录授权未完成：" + store.prefs.getString("capture_status", ""));
                return;
            }
            if (clock() - whileAuthAt > 120000) {
                whileFallback("等待内录授权超时");
                return;
            }
            schedule(500);
            return;
        }
        if ("TAP_PLAY".equals(whilePhase)) {
            if (clock() - whileAuthAt > 20000) {
                whileFallback("没有找到 While 的播放按钮");
                return;
            }
            if (alreadyPlaying(cap, page)) {
                finish("缺少听力开头，未提交答案。请回 U听力首页点继续训练，等进度归零再开始。");
                return;
            }
            {
                PageModel.Bounds play = whilePlayButton(cap);
                if (play == null) {
                    notice("正在等待 While 播放按钮…");
                    schedule(500);
                    return;
                }
                if (!service.trainingTap(cap, play)) {
                    schedule(500);
                    return;
                }
                whileTapTries++;
                Log.i("CPB-L", "While 播放键点击 #" + whileTapTries + " center=" + play.x() + "," + play.y());
            }
            audioProbe=currentAudioProbe(cap);
            whilePhase = "WAIT_TRANSCRIBE";
            whileAuthAt = clock();
            whileTapAt = clock();
            playbackEnd=new ListeningPlaybackEnd();
            notice("正在播放并采集听力…");
            schedule(700);
            return;
        }
        if ("WAIT_TRANSCRIBE".equals(whilePhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("ready".equals(signal)) {
                String text = store.transcript();
                if (text == null || text.trim().isEmpty()) {
                    whileFallback("转写结果为空");
                    return;
                }
                store.prefs.edit().putString("listening_transcript", text)
                        .putString("while_resume_transcript", text)
                        .remove("while_resume_fingerprint").apply();
                if (!monitor.hasNextListeningRound() && PlaybackCapture.courseActive()) PlaybackCapture.closeCourse();
                whileTranscript = text;
                whileReadyTime=clock();
                if(!whileStopping) resetWhileScan();
                whilePhase = "SCAN";
                Log.i("CPB-L","While 转写完成，结束后毫秒="+(whileStopTime==0?-1:whileReadyTime-whileStopTime)+" 已预扫题数="+whileQuestions.size());
                notice("转写完成，正在核对全部题目…");
                schedule(Math.max(150,whileScanAfter-clock()));
                return;
            }
            if ("error".equals(signal) || "cancel".equals(signal)) {
                whileFallback("听力采集失败：" + store.prefs.getString("capture_status", ""));
                return;
            }
            if(!whileStopping && PlaybackCapture.finishing) {
                whileStopping=true;
                whileStopTime=whileAuthAt=clock();
                resetWhileScan();
            }
            if (!whileStopping) {
                boolean media=service.campusAudioPlaying();
                long now=clock();
                StringBuilder player=new StringBuilder();
                for(PageModel.Line line:cap.lines) if(line.text!=null) player.append(line.text);
                int state=playbackEnd.observe(player.toString(),now,now-whileTapAt,
                        PlaybackCapture.lastVoiceAt,page.playing,media);
                if(state==ListeningPlaybackEnd.END) {
                    Log.i("CPB-L","While 判断结束，系统播放="+media+" 静音毫秒="+(now-PlaybackCapture.lastVoiceAt));
                    stopWhileSegment();
                    return;
                }
                if(state==ListeningPlaybackEnd.UNKNOWN) {
                    whileFallback("播放状态与已录时长不符，请从 U听力首页继续训练");
                    return;
                }
                if(state==ListeningPlaybackEnd.STALLED) {
                    int pos=pausedSecond(player.toString());
                    if(!PlaybackCapture.running || !audioInterrupted || replayAttempts>=1
                            || !matchingProbe(audioProbe,currentAudioProbe(cap))) {
                        whileFallback("播放中断于第"+pos+"秒。请从 U听力首页继续训练");
                        return;
                    }
                    PageModel.Bounds play=whilePlayButton(cap);
                    if(play==null || !service.trainingTap(cap,play)) { whileFallback("未定位到续播按钮");return; }
                    replayAttempts++;
                    playbackEnd.resumed(now);
                    recovery("录音未断，继续播放第"+pos+"秒后的听力");
                    schedule(1100);
                    return;
                }
                if(PlaybackCapture.voiceCaptured() || page.playing || elapsedSeconds(player.toString())>0) {
                    if(!whileHeard) Log.i("CPB-L","While 已检测到目标音频或播放进度");
                    whileHeard=true;
                } else if(!whileHeard) {
                    // 点播放后没有媒体信号：先确认采集还在，再安全重试一次播放键，仍不行就快速失败。
                    // 单次听力音频只能用一次，不能为了等它起来盲等几分钟，也不能在无采集时乱点播放。
                    if (!PlaybackCapture.running && !PlaybackCapture.finishing) {
                        whileFallback("播放采集服务已停止，已停止训练，不重复点播放键");
                        return;
                    }
                    if (PlaybackCapture.voiceCaptured()) {
                        // 媒体状态没识别到，但采集服务确实收到了声音：绝不能重复点播放键或提前退出。
                        notice("已采集到声音但媒体状态未确认，继续录音等待…");
                        schedule(800);
                        return;
                    }
                    long waited = now - whileTapAt;
                    if (waited >= 8000 && whileTapTries < 2) {
                        PageModel.Bounds play = whilePlayButton(cap);
                        if (play != null && service.trainingTap(cap, play)) {
                            whileTapTries++;
                            whileTapAt = now;
                            Log.i("CPB-L", "While 播放键点击 #" + whileTapTries
                                    + " center=" + play.x() + "," + play.y());
                            notice("播放还没启动，正在自动重试播放键…");
                            schedule(800);
                            return;
                        }
                    }
                    if (waited >= 15000) {
                        whileFallback("U校园没有开始播放（可能音频已用完或播放键无响应）");
                        return;
                    }
                }
                if (whileHeard) notice("正在播放并采集听力…");
                else notice("等待 U校园 开始播放…");
                schedule(800);
                return;
            }
            if (clock() - whileAuthAt > 120000) {
                whileFallback("等待听力转写超时");
                return;
            }
            // 转写与扫题并行，原文返回后仍须按题号和 A-D 完整性复核。
            if(!preScanDone && clock()>=whileScanAfter) {
                mergeWhileQuestions(cap.lines);
                android.util.DisplayMetrics dm=service.getResources().getDisplayMetrics();
                expectedWhile=Math.max(expectedWhile,ListeningQuestionCheck.expected(cap.lines,dm.widthPixels,dm.heightPixels,""));
                preScanDone=page.bottom || whileScrolls>=10
                        || (!whileScanPrev.isEmpty() && page.identity.equals(whileScanPrev));
                if(!preScanDone && service.listeningScroll(cap,true)) {
                    whileScanPrev=page.identity;
                    whileScrolls++;
                    whileScanAfter=clock()+670;
                } else preScanDone=true;
            }
            notice("正在转写，已读取 "+whileQuestions.size()+" 题…");
            schedule(250);
            return;
        }
        if ("SCAN".equals(whilePhase)) {
            mergeWhileQuestions(cap.lines);
            android.util.DisplayMetrics dm=service.getResources().getDisplayMetrics();
            expectedWhile=Math.max(expectedWhile,ListeningQuestionCheck.expected(cap.lines,
                    dm.widthPixels,dm.heightPixels,whileTranscript));
            int gap=ListeningQuestionCheck.missing(whileQuestions,expectedWhile);
            boolean stop = page.bottom || whileScrolls >= 12
                    || (!whileScanPrev.isEmpty() && page.identity.equals(whileScanPrev));
            whileScanPrev = page.identity;
            if (stop || !service.listeningScroll(cap, true)) {
                if (gap>0 || (expectedWhile==0 && !page.bottom && scanRepairs<2)) {
                    if (++scanRepairs>8) {
                        finish("第"+gap+"题选项未扫齐，已保留原文，未提交。");
                        return;
                    }
                    int target=gap>0 ? gap : whileQuestions.size()+1;
                    boolean jumped=scanRepairs%3==1 && jumpWhileQuestion(cap,target);
                    if (!jumped) service.listeningScroll(cap,scanRepairs%3!=2,true);
                    recovery("补扫第"+target+"题，第"+scanRepairs+"次");
                    whilePhase="SCAN_WAIT";
                    schedule(850);
                    return;
                }
                Log.i("CPB-L","完整题数="+whileQuestions.size()+" 导航与转写预期="+expectedWhile);
                whilePhase = "ASK";
                notice("题目扫描完成，正在让模型对照原文判断答案…");
                schedule(200);
                return;
            }
            whileScrolls++;
            whilePhase = "SCAN_WAIT";
            notice("正在扫描题目（已见 " + whileQuestions.size() + " 题）…");
            schedule(500);
            return;
        }
        if ("SCAN_WAIT".equals(whilePhase)) {
            whilePhase = "SCAN";
            schedule(150);
            return;
        }
        if ("ASK".equals(whilePhase)) {
            if (whileQuestions.isEmpty()) {
                finish("While 页面没有解析到题目和选项。");
                return;
            }
            whileAnswers.clear();
            whileSelected.clear();
            if (whileTranscript == null || whileTranscript.trim().isEmpty()) {
                finish("没有取得听力原文（音频未播放或采集失败），已停止听力训练，不自动猜答案。");
                return;
            }
            if (!config.ready()) {
                finish("文本模型未配置，无法判断听力答案，已停止听力训练。");
                return;
            }
            String fingerprint = whileFingerprint();
            if (resumeSaved) {
                String savedFingerprint = store.prefs.getString("while_resume_fingerprint", "");
                if (savedFingerprint.isEmpty() || !savedFingerprint.equals(fingerprint)) {
                    finish("已保存的听力原文与当前题目不一致，已停止续答，避免答错。");
                    return;
                }
            } else {
                store.prefs.edit()
                        .putString("while_resume_transcript", whileTranscript)
                        .putString("while_resume_fingerprint", fingerprint).apply();
            }
            final String system = "你是英语听力答题助手。只输出题号和答案字母，缺少依据时只输出 UNKNOWN。";
            final String prompt = whilePrompt() + (answerRechecks > 0
                    ? "\n上次答案未通过完整性检查。重新定位每道题的问句，逐题核对说话人和时间，再输出所有答案。缺少证据仍输出 UNKNOWN。" : "");
            linkReview(whileMaterial(),"");
            final Store.Config cfg = config;
            boolean check = store.prefs.getBoolean("last_percent_listening_check",false);
            whileAnswerFuture = ModelClient.WORK.submit(() -> {
                String initial=reasoningChat(cfg,system,prompt,2100);
                if (!check || Thread.currentThread().isInterrupted()) return initial;
                Log.i("CPB-L","上一轮同类题有失分，执行证据复核");
                try {
                    String audit=reasoningChat(cfg,system,prompt+"\n独立做题后复核初选 "+initial
                            +"。请核对每项与原文之间的逻辑主语、时间、否定、推断和实际结果。仅有明确相反证据时改选。",2400);
                    return audit==null || audit.trim().isEmpty()?initial:audit;
                } catch (Exception unavailable) { return initial; }
            });
            whileAskAt = clock();
            whilePhase = "ASK_WAIT";
            notice("正在让模型对照原文选答案…");
            schedule(300);
            return;
        }
        if ("ASK_WAIT".equals(whilePhase)) {
            if (whileAnswerFuture == null) {
                whilePhase = "ASK";
                schedule(150);
                return;
            }
            if (!whileAnswerFuture.isDone()) {
                if (clock() - whileAskAt > 90000) {
                    whileAnswerFuture.cancel(true);
                    whileAnswerFuture = null;
                    finish("模型判断听力答案超时，已停止听力训练。");
                    return;
                }
                schedule(250);
                return;
            }
            String reply = "";
            try {
                reply = whileAnswerFuture.get();
            } catch (Exception failure) {
                reply = "";
            }
            whileAnswerFuture = null;
            if (reply == null) reply = "";
            Log.i("CPB-L", "模型回复长度 " + reply.length());
            store.prefs.edit().putString("review_answers", reply).apply();
            parseWhileAnswers(reply != null && reply.toUpperCase(Locale.ROOT).contains("UNKNOWN") ? "" : reply);
            for (Integer number : whileQuestions.keySet()) {
                if (!whileAnswers.containsKey(number)) {
                    if (answerRechecks++ == 0) {
                        recovery("模型答案不完整，重新逐题核对一次");
                        whilePhase = "ASK";
                        schedule(600);
                        return;
                    }
                    finish("两次核对仍缺少可靠答案，已保留原文，请检查听力复盘。");
                    return;
                }
            }
            whileSelected.clear();
            if(whileStopTime>0) Log.i("CPB-L","While 耗时毫秒 停录至答案="+(clock()-whileStopTime)
                    +" 转写后="+(clock()-whileReadyTime)+" 模型="+(clock()-whileAskAt));
            whileBack = whileScrolls + 1;
            whileAnswerScrolls = 0;
            whileRetryUps = 0;
            whileRetryPasses = 0;
            whilePhase = "TOP_SCROLL";
            notice("已得到答案，正在回到顶部开始选择…");
            schedule(250);
            return;
        }
        if ("TOP_SCROLL".equals(whilePhase)) {
            if (whileBack > 0) {
                whileBack--;
                service.listeningScroll(cap, false);
                notice("正在回到页面顶部…");
                schedule(300);
                return;
            }
            whilePhase = "ANSWER";
            whileAnswerScrolls = 0;
            schedule(150);
            return;
        }
        if ("VERIFY_WAIT".equals(whilePhase)) {
            if (clock()-verifyStarted > 6500) { finish("选项核对超时，暂停提交。"); return; }
            schedule(400);
            return;
        }
        if ("VERIFY".equals(whilePhase)) {
            final int number = verifyNumber;
            String wanted = whileQuestions.get(number).get(whileAnswers.get(number));
            Map<String,PageModel.Line> group = visibleWhileOptions(cap.lines).get(number);
            PageModel.Line current = group == null ? readyWhileOptionByText(cap.lines, wanted)
                    : group.get(whileAnswers.get(number));
            if (current == null || current.bounds == null || !wanted.equals(current.text.trim())) {
                if (++verifyAttempts > 3) { finish("选项位置发生变化，无法确认第" + number + "题。"); return; }
                whilePhase = "ANSWER";
                schedule(500);
                return;
            }
            if (adjustWhileChoice(cap,current,number)) return;
            whilePhase = "VERIFY_WAIT";
            service.checkListeningChoice(cap, current.bounds, selected -> {
                if (!active || !"VERIFY_WAIT".equals(whilePhase)) return;
                Log.i("CPB-L", "选中核验 第" + number + "题 " + whileAnswers.get(number) + " 状态=" + selected);
                if (Boolean.FALSE.equals(selected)) {
                    recovery("第" + number + "题选项未高亮，重新定位");
                    verifiedRetaps++;
                    if (++verifyAttempts >= 3) { finish("第" + number + "题重复点击后仍未选中，已暂停。"); return; }
                } else {
                    if (selected == null) uncheckedChoices.add(number);
                    else uncheckedChoices.remove(number);
                    whileSelected.add(number);
                    roundGate.activity();
                    verifyAttempts = 0;
                }
                whilePhase = "ANSWER";
                schedule(350);
            });
            schedule(500);
            return;
        }
        if ("ANSWER".equals(whilePhase)) {
            if (whileRetryUps > 0) {
                if (service.listeningScroll(cap, false)) {
                    whileRetryUps--;
                    if (whileRetryUps == 0) {
                        whileAnswerScrolls = 0;
                        notice("已回到顶部，重新查找漏选题目…");
                    }
                } else {
                    whileRetryUps = 0;
                    whileAnswerScrolls = 0;
                    notice("已回到顶部，重新查找漏选题目…");
                }
                schedule(400);
                return;
            }
            LinkedHashMap<Integer, LinkedHashMap<String, PageModel.Line>> visible =
                    visibleWhileOptions(cap.lines);
            for (Integer number : whileQuestions.keySet()) {
                if (whileSelected.contains(number)) continue;
                String letter = whileAnswers.get(number);
                if (letter == null) {
                    finish("第" + number + "题没有模型给出的答案，已停止听力训练。");
                    return;
                }
                Map<String, String> known = whileQuestions.get(number);
                String wanted = known == null ? null : known.get(letter);
                Map<String, PageModel.Line> options = visible.get(number);
                PageModel.Line option = options == null ? null : options.get(letter);
                if (option != null && (!option.enabled || wanted == null || option.text == null || !wanted.equals(option.text.trim()))) option = null;
                // 题号滚出屏幕时，只有整套题中唯一的选项才可按文本定位。
                if (option == null && options == null && wanted != null) {
                    int matches = 0;
                    for (Map<String,String> group : whileQuestions.values())
                        for (String value : group.values()) if (wanted.equals(value)) matches++;
                    if (matches == 1) option = readyWhileOptionByText(cap.lines, wanted);
                }
                if (option == null) continue;
                if (!whileOptionReady(option)) continue;
                if (adjustWhileChoice(cap,option,number)) return;
                if (tap(cap, option)) {
                    int cx = (option.bounds.left + option.bounds.right) / 2;
                    int cy = (option.bounds.top + option.bounds.bottom) / 2;
                    Log.i("CPB-L", "第" + number + "题 " + letter + " 选项点击 center=" + cx + "," + cy);
                    verifyNumber = number;
                    verifyStarted = clock();
                    whilePhase = "VERIFY";
                    notice("正在核对第" + number + "题 " + letter);
                    cooldown(1200);
                    schedule(650);
                } else {
                    schedule(500);
                }
                return;
            }
            if (whileSelected.size() >= whileQuestions.size()) {
                if (page.enterPost != null) {
                    if (tap(cap, page.enterPost)) {
                        notice("While-listening 已作答，正在进入 Post-listening…");
                        whilePhase = "POST_WAIT";
                        enterPostAt=clock();
                        postAdvanceAttempts=1;
                        cooldown(1500);
                        schedule(700);
                    } else {
                        schedule(500);
                    }
                    return;
                }
                if (whileAnswerScrolls > 8) {
                    if (uncheckedChoices.isEmpty() || whileRetryPasses >= 2) {
                        finish("未出现进入 Post 按钮，保留已选答案，请检查页面。");
                        return;
                    }
                    whileRetryPasses++;
                    whileSelected.removeAll(uncheckedChoices);
                    whileRetryUps = Math.min(12, whileScrolls + 2);
                    whileAnswerScrolls = 0;
                    recovery("页面未通过，只复查未确认的题号 " + uncheckedChoices);
                    schedule(450);
                    return;
                }
                if (service.listeningScroll(cap, true)) {
                    whileAnswerScrolls++;
                    notice("正在查找『进入Post-listening』…");
                    cooldown(1300);
                    schedule(800);
                } else {
                    schedule(500);
                }
                return;
            }
            int nextMissing=0;
            for(int q:whileQuestions.keySet()) if(!whileSelected.contains(q)){ nextMissing=q; break; }
            if(nextMissing!=lastRailNumber) {lastRailNumber=nextMissing; railVisits=0;}
            if(nextMissing>0 && (page.bottom || whileAnswerScrolls>=2) && railVisits<2) {
                railVisits++;
                if(jumpWhileQuestion(cap,nextMissing)) {
                    recovery("按右侧题号定位第"+nextMissing+"题");
                    schedule(950);
                    return;
                }
            }
            if (whileAnswerScrolls > 12) {
                if (whileRetryPasses < 3) {
                    whileRetryPasses++;
                    whileRetryUps = 15;
                    whileAnswerScrolls = 0;
                    notice("还有题没选上，正在滚回顶部重试…");
                    schedule(400);
                    return;
                }
                finish("While 还有未选择的题目，已到页面底部。");
                return;
            }
            if (service.listeningScroll(cap, !page.bottom || whileAnswerScrolls%2==1, page.bottom)) {
                whileAnswerScrolls++;
                notice("正在向下查找未答题目…");
                cooldown(1300);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        if ("POST_WAIT".equals(whilePhase)) {
            notice("正在进入 Post-listening…");
            schedule(500);
            return;
        }
        finish("While-listening 处理结束。");
    }

    private boolean jumpWhileQuestion(CampusService.Capture cap, int number) {
        android.util.DisplayMetrics dm=service.getResources().getDisplayMetrics();
        for (PageModel.Line row:cap.lines) {
            if(row!=null && row.text!=null && String.valueOf(number).equals(row.text.trim())
                    && ListeningQuestionCheck.inView(row.bounds,dm.heightPixels)
                    && row.bounds.x()>=dm.widthPixels*.89 && service.trainingTap(cap,row.bounds)) return true;
        }
        return false;
    }

    private void mergeWhileQuestions(List<PageModel.Line> lines) {
        if (lines == null) return;
        int current = 0;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).text == null ? "" : lines.get(i).text.trim();
            Matcher q = QUESTION.matcher(t);
            if (q.matches()) {
                current = Integer.parseInt(q.group(1));
                whileQuestions.computeIfAbsent(current, key -> new LinkedHashMap<>());
                continue;
            }
            if (current > 0 && t.length() == 1) {
                char ch = t.charAt(0);
                if (ch >= 'A' && ch <= 'H' && i + 1 < lines.size()) {
                    String text = lines.get(i + 1).text;
                    if (ListeningQuestionCheck.valid(text)) {
                        whileQuestions.computeIfAbsent(current, key -> new LinkedHashMap<>())
                                .put(String.valueOf(ch), text.trim());
                        i++;
                    }
                }
            }
        }
    }

    // 核验时保留 VERIFY，滚动后重新读当前选项，不能把播放器的灰底当成未选中。
    private boolean adjustWhileChoice(CampusService.Capture cap,PageModel.Line option,int number) {
        android.util.DisplayMetrics dm=service.getResources().getDisplayMetrics();
        int direction=ListeningQuestionCheck.scrollForChoice(cap.lines,option.bounds,dm.widthPixels,dm.heightPixels);
        if(direction==0) {choiceAdjustments=0; return false;}
        if(++choiceAdjustments>4) {
            finish("第"+number+"题被遮挡，调整后仍无法核验，已暂停。");
            return true;
        }
        recovery("第"+number+"题被遮挡，微调后再核验 y="+option.bounds.y()+" 方向="+direction+" 阶段="+whilePhase);
        service.listeningScroll(cap,direction>0,true);
        cooldown(1000);
        schedule(1050);
        return true;
    }

    private boolean whileOptionReady(PageModel.Line option) {
        if (option == null || option.bounds == null) return false;
        int height = service.getResources().getDisplayMetrics().heightPixels;
        return ListeningQuestionCheck.inView(option.bounds,height);
    }

    /**
     * 画面里如果没露出“第N题”，visibleWhileOptions 会把一组选项认错题号。
     * 扫描阶段已保存每题正确答案的选项文本，这里按文本在可见选项里兜底找。
     */
    private PageModel.Line readyWhileOptionByText(List<PageModel.Line> lines, String wanted) {
        if (lines == null || wanted == null) return null;
        String key = wanted.trim();
        if (key.isEmpty()) return null;
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null || !line.enabled) continue;
            if (key.equals(line.text.trim()) && whileOptionReady(line)) return line;
        }
        return null;
    }

    private LinkedHashMap<Integer, LinkedHashMap<String, PageModel.Line>> visibleWhileOptions(
            List<PageModel.Line> lines) {
        LinkedHashMap<Integer, LinkedHashMap<String, PageModel.Line>> found = new LinkedHashMap<>();
        if (lines == null) return found;
        int current = 0;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).text == null ? "" : lines.get(i).text.trim();
            Matcher q = QUESTION.matcher(t);
            if (q.matches()) {
                current = Integer.parseInt(q.group(1));
                found.computeIfAbsent(current, key -> new LinkedHashMap<>());
                continue;
            }
            if (current > 0 && t.length() == 1) {
                char ch = t.charAt(0);
                if (ch >= 'A' && ch <= 'H' && i + 1 < lines.size()) {
                    String text = lines.get(i + 1).text;
                    if (ListeningQuestionCheck.valid(text)) {
                        found.computeIfAbsent(current, key -> new LinkedHashMap<>())
                                .put(String.valueOf(ch), lines.get(i + 1));
                        i++;
                    }
                }
            }
        }
        return found;
    }

    /** 当前 While 题目的指纹：题号 + 选项字母 + 归一化选项文本；只用于防串题续答，不参与判分。 */
    private String whileFingerprint() {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<Integer, Map<String, String>> question : whileQuestions.entrySet()) {
            Map<String, String> options = question.getValue();
            if (options == null) continue;
            for (Map.Entry<String, String> option : options.entrySet()) {
                String text = option.getValue() == null ? ""
                        : option.getValue().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                parts.add(question.getKey() + "|" + option.getKey() + "|" + text);
            }
        }
        java.util.Collections.sort(parts);
        StringBuilder sb = new StringBuilder();
        for (String part : parts) sb.append(part).append('\n');
        return sb.toString().trim();
    }

    private String whilePrompt() {
        StringBuilder sb = new StringBuilder();
        sb.append("材料可能是新闻、独白或对话。先按录音中的题号或提问顺序还原各题英文题干，题干可能穿插或集中在末尾。")
                .append("区分对话中的反问和旁白提问。逐题确认问的是谁、过去经历还是未来计划、本人还是同伴的行为，")
                .append("核对否定、转折、建议与最终决定。对每个候选项找原文证据，排除只复现关键词的干扰项。")
                .append("缺失关键题干或依据时输出 UNKNOWN，禁止猜测。\n");
        return sb.append(whileMaterial()).append("\n按实际题数输出一行，例如 1.B 2.C，无法确定则只输出 UNKNOWN。").toString();
    }

    private String whileMaterial() {
        StringBuilder sb = new StringBuilder();
        sb.append("听力材料：\n").append(whileTranscript).append("\n\n题目与选项：\n");
        for (Map.Entry<Integer, Map<String, String>> q : whileQuestions.entrySet()) {
            sb.append("第").append(q.getKey()).append("题：\n");
            for (Map.Entry<String, String> option : q.getValue().entrySet()) {
                sb.append(option.getKey()).append(". ").append(option.getValue()).append('\n');
            }
        }
        return sb.toString();
    }

    private void parseWhileAnswers(String reply) {
        whileAnswers.clear();
        if (reply != null) {
            Matcher matcher = Pattern.compile("(?<![0-9])(\\d{1,2})\\s*[.、:：\\-]?\\s*([A-H])(?![A-Z])")
                    .matcher(reply.toUpperCase(Locale.ROOT));
            while (matcher.find()) {
                int number;
                try {
                    number = Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException failure) {
                    continue;
                }
                if (!whileQuestions.containsKey(number) || whileAnswers.containsKey(number)
                        || !whileQuestions.get(number).containsKey(matcher.group(2))) {
                    whileAnswers.clear();
                    return;
                } else {
                    whileAnswers.put(number, matcher.group(2));
                }
            }
        }
    }

    private static boolean containsLine(List<PageModel.Line> lines, String needle) {
        if (lines == null || needle == null) return false;
        for (PageModel.Line line : lines) {
            if (line != null && line.text != null && line.text.contains(needle)) return true;
        }
        return false;
    }

    private void handlePost(CampusService.Capture cap, ListeningPage page) {
        beginPostReview();
        List<PageModel.Line> lines = cap.lines;
        for (int i = 0; i + 1 < lines.size(); i++) {
            String title = compact(lines.get(i).text);
            if (!QUESTION.matcher(title).matches()) continue;
            String question = lines.get(i+1).text;
            if (question == null || question.length() < 5) continue;
            String item = title + " " + question.trim();
            String old = store.prefs.getString("review_errors", "");
            if (!old.contains(item)) {
                store.prefs.edit().putString("review_errors", old + item + "\n").apply();
                Log.i("CPB-L", "Post 讲解 " + title);
            }
        }
        PageModel.Line postSummary = findLineContaining(lines, "错题");
        if (postSummary == null) postSummary = findLineContaining(lines, "答对");
        if (postSummary == null) postSummary = findLineContaining(lines, "答错");
        if (postSummary != null && !postSummary.text.equals(postSummaryKey)) {
            postSummaryKey = postSummary.text;
            if (firstFeedback.isEmpty()) {
                firstFeedback = postSummaryKey;
                recovery("平台首次反馈 " + firstFeedback);
            }
            Log.i("CPB-L", "已识别 Post 结果");
        }
        if (containsLine(lines, "Post-watching") || containsLine(lines, "逐句精听")
                || containsLine(lines, "点击配音") || containsLine(lines, "配音失败")
                || containsLine(lines, "待配音") || containsLine(lines, "配音中")) {
            handlePostWatching(cap, page);
            return;
        }
        // 1) Task 1 交卷后的“下一个Task”
        PageModel.Line nextTask = findLine(lines, "下一个Task");
        if (nextTask != null) {
            if (tap(cap, nextTask)) {
                clearSpeech();
                postRecordKey = "";
                postRecordStage = "";
                notice("正在进入下一个 Task…");
                cooldown(1200);
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        if (finishReadingRecording(cap, page)) return;
        // 2) 录音/评分/加载中的中间态：不重复点击
        if (containsLine(lines, "录音中") || containsLine(lines, "点击提交")
                || containsLine(lines, "正在朗读") || containsLine(lines, "提交中")
                || containsLine(lines, "正在加载") || containsLine(lines, "正在生成")
                || containsLine(lines, "跟读中") || containsLine(lines, "正在跟读")
                || containsLine(lines, "正在识别") || containsLine(lines, "评分中")
                || containsLine(lines, "正在评分")) {
            notice("Post-listening 正在进行…");
            schedule(700);
            return;
        }
        // 3) Task 2/2 整句跟读（该页不暴露底层 Post 标题）
        PageModel.Line follow = findLine(lines, "点击跟读");
        if (follow != null) {
            handlePostFollow(cap, page, follow, lines);
            return;
        }
        // 4) Task 1/2 口头填空：有“点击录音-填空N”就录下一个空
        PageModel.Line record = findLineContaining(lines, "点击录音-");
        if (record != null) {
            handlePostRecord(cap, page, record);
            return;
        }
        // 练习弹层打开了但按钮还没渲染：等待，别重复点底下的「进一步练习」
        if (containsLine(lines, "还需填写") || containsLine(lines, "请录音")
                || containsLine(lines, "填空")) {
            notice("Post-listening 页面加载中…");
            schedule(600);
            return;
        }
        postRecordKey = "";
        postRecordStage = "";
        // 5) 下一个错题 / 进入定位精听（disabled 时不点）
        PageModel.Line nextWrong = findLine(lines, "下一个错题");
        PageModel.Line enterSpot = findLine(lines, "进入定位精听");
        PageModel.Line next = null;
        if (nextWrong != null && nextWrong.enabled) next = nextWrong;
        else if (enterSpot != null && enterSpot.enabled) next = enterSpot;
        if (next != null) {
            if (tap(cap, next)) {
                clearSpeech();
                notice(compact(next.text).contains("定位") ? "正在进入定位精听…" : "正在进入下一个错题…");
                cooldown(1500);
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        // 6) 错题卡片 → 进一步练习
        PageModel.Line practice = findLine(lines, "进一步练习");
        if (practice != null) {
            if (tap(cap, practice)) {
                clearSpeech();
                notice("正在打开进一步练习…");
                cooldown(1200);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        // 7) 没有错题时可能直达的完成按钮
        PageModel.Line finishButton = findLine(lines, "完成本次训练");
        if (finishButton != null) {
            if (completedTaps >= 2) { finish("两次请求均未出现报告，暂停避免重复提交。"); return; }
            if (tap(cap, finishButton)) {
                completedTapAt = clock();
                roundGate.activity();
                completedTaps++;
                notice("正在完成本次训练…");
                cooldown(1800);
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        // 9) 兜底：可点的“定位精听/报告/下一步”按钮
        PageModel.Line fallback = findEnabledContaining(lines, "定位精听");
        if (fallback == null) fallback = findEnabledContaining(lines, "训练报告");
        if (fallback == null) fallback = findEnabledContaining(lines, "查看报告");
        if (fallback == null) fallback = findEnabledContaining(lines, "下一步");
        if (fallback != null) {
            if (tap(cap, fallback)) {
                clearSpeech();
                notice("正在继续…");
                cooldown(1500);
                schedule(700);
            } else {
                schedule(500);
            }
            return;
        }
        // 10) 页面无变化超时提示
        if (!page.identity.equals(postWaitIdentity)) {
            postWaitIdentity = page.identity;
            postWaitAt = clock();
        }
        notice("等待 Post-listening 页面加载…");
        if (clock() - postWaitAt > 20000) {
            finish("Post-listening 页面找不到继续的按钮，训练停在当前页。");
            return;
        }
        schedule(600);
    }

    private final ListeningRoundGate roundGate=new ListeningRoundGate();

    private void handleHome(CampusService.Capture cap, ListeningPage page) {
        if (!config.captureReady() || !config.ready()) { finish("请先在 API 与语音配置文本和转写服务。"); return; }
        PageModel.Line start = findLine(cap.lines, "继续训练");
        if (start == null) start = findLine(cap.lines, "开始训练");
        String label=start!=null && start.enabled ? start.text : "";
        if(!roundGate.ready(label,clock(),monitor.continuingRound())) {
            notice("等待首页训练入口刷新…");
            schedule(400);
            return;
        }
        if (start != null) {
            if (tap(cap, start)) {
                roundGate.entered();
                clearSpeech();
                postRecordKey = "";
                postRecordStage = "";
                notice("正在进入 U听力训练…");
                cooldown(1600);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        notice("等待 U听力首页的开始训练按钮…");
        schedule(600);
    }

    private void handlePostFollow(CampusService.Capture cap, ListeningPage page,
                                  PageModel.Line follow, List<PageModel.Line> lines) {
        String sentence = postTaskSentence(lines);
        String key = "post|" + page.identity + "|" + sentence;
        if (!key.equals(preparedKey)) {
            preparedKey = key;
            prepared = false;
            skipPlay = false;
            preparedAt = clock();
            spokenKey = "";
            pendingPlay = false;
            followRetries = 0;
            if (sentence == null || sentence.isEmpty()) {
                finish("未识别到跟读句子，已暂停，未启动录音。");
                return;
            }
            notice("正在生成语音：" + sentence);
            audio.prepare(sentence, false);
            schedule(500);
            return;
        }
        if (!prepared) {
            if (clock() - preparedAt > 30000) {
                finish("语音准备超时，已暂停，未启动录音。");
                return;
            }
            schedule(600);
            return;
        }
        if (spokenKey.equals(key)) {
            if (pendingPlay) {
                schedule(500);
                return;
            }
            if (clock() - spokenAt < 7000) {
                schedule(600);
                return;
            }
            if (followRetries >= 2) {
                notice("跟读未生效，等待页面结果…");
                schedule(1000);
                return;
            }
            followRetries++;
            spokenKey = "";
            notice("跟读未生效，重试…");
            schedule(500);
            return;
        }
        if (tapFollow(cap, follow)) {
            spokenKey = key;
            spokenAt = clock();
            waitForMic();
            notice("已点麦克风，等待录音就绪…");
            schedule(700);
        } else {
            schedule(500);
        }
    }

    static String gapWords(String source, String before, String after) {
        String[] corpus = englishTokens(source), left = englishTokens(before), right = englishTokens(after);
        int best=0;
        String answer="";
        for (int i=0; i<corpus.length; i++) {
            int l=0;
            while (l<Math.min(6,Math.min(i,left.length)) && corpus[i-1-l].equals(left[left.length-1-l])) l++;
            for (int j=i+1; j<=Math.min(i+12,corpus.length); j++) {
                int r=0;
                while (r<Math.min(6,Math.min(corpus.length-j,right.length)) && corpus[j+r].equals(right[r])) r++;
                if (l==0 && (left.length>0 || i!=0)) continue;
                if (r==0 && (right.length>0 || j!=corpus.length)) continue;
                int score=l+r;
                if (score<2 || score<best) continue;
                String phrase=String.join(" ",java.util.Arrays.copyOfRange(corpus,i,j));
                if (score>best) { best=score; answer=phrase; }
                else if (!phrase.equals(answer)) answer="";
            }
        }
        return answer;
    }

    static String[] englishTokens(String text) {
        String t=text.toLowerCase(Locale.ROOT).replace('’','\'').replaceAll("[^a-z']+"," ").trim();
        return t.isEmpty() ? new String[0] : t.split(" ");
    }

    private String spokenGap(List<PageModel.Line> lines) {
        StringBuilder raw=new StringBuilder(), before=new StringBuilder(), after=new StringBuilder();
        boolean source=false, task=false, gap=false;
        for (PageModel.Line line:lines) {
            String t=line.text==null?"":line.text.trim();
            if ("原文".equals(t)) { source=true; continue; }
            if ("讲解".equals(t)) source=false;
            if ("进一步练习".equals(t) || t.contains("口头填空")) {
                source=false; task=true; before.setLength(0); continue;
            }
            if (t.contains("点击录音-")) break;
            if (source) raw.append(t).append(' ');
            if (!task) continue;
            if (t.contains("请录音")) { gap=true; continue; }
            if (gap && t.contains("填空")) break;
            if (!gap && t.contains("填空")) { before.setLength(0); continue; }
            (gap?after:before).append(t).append(' ');
        }
        if (!gap) return "";
        String result=gapWords(raw.toString(),before.toString(),after.toString());
        return result.isEmpty()?gapWords(whileTranscript,before.toString(),after.toString()):result;
    }

    private void handlePostRecord(CampusService.Capture cap, ListeningPage page, PageModel.Line record) {
        String key = "post-record|" + compact(record.text);
        if (!key.equals(postRecordKey)) {
            String answer = spokenGap(cap.lines);
            if (answer.isEmpty()) { finish("无法从讲解原文确认口头填空，已暂停，未提交静音。"); return; }
            postRecordKey = key;
            clearSpeech();
            preparedKey=key;
            preparedAt = clock();
            audio.prepare(answer, false);
            Log.i("CPB-L", "口头填空已匹配");
            postRecordStage = "SCROLL";
            schedule(150);
            return;
        }
        if ("SCROLL".equals(postRecordStage)) {
            service.listeningScroll(cap, true);
            postRecordStage = "TAP";
            notice("正在打开填空录音入口…");
            schedule(550);
            return;
        }
        if ("TAP".equals(postRecordStage)) {
            if (!prepared) {
                if (clock()-preparedAt > 30000) { finish("填空语音准备超时，已暂停。"); return; }
                schedule(400);
                return;
            }
            if (skipPlay) { finish("填空语音不可用，未启动录音。"); return; }
            if (tapFollow(cap, record)) {
                waitForMic();
                lastSpeechDoneAt = 0;
                postRecordStage = "WAIT";
                postRecordAt = clock();
                postRecordIdentity = page.identity;
                notice("正在朗读填空…");
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        if (!page.identity.equals(postRecordIdentity)) {
            postRecordStage = "";
            postRecordKey = "";
            schedule(300);
            return;
        }
        if (clock() - postRecordAt > 25000) {
            postRecordStage = "";
            postRecordKey = "";
            notice("填空录音没有响应，重试…");
            schedule(700);
            return;
        }
        notice("正在朗读填空…");
        schedule(800);
    }

    private static String postTaskSentence(List<PageModel.Line> lines) {
        if (lines == null) return "";
        StringBuilder between = new StringBuilder();
        boolean afterPlay = false;
        String longest = "";
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null) continue;
            String t = line.text.trim();
            if (t.isEmpty()) continue;
            String c = compact(t);
            if (c.equals("点击播放") || c.equals("点击暂停")) {
                afterPlay = true;
                between.setLength(0);
                continue;
            }
            if (c.equals("点击跟读")) break;
            if (afterPlay && t.matches(".*[A-Za-z].*")) {
                between.append(t).append(' ');
            }
            if (t.length() >= 8 && t.length() <= 600 && t.matches(".*[A-Za-z]{2,}.*")
                    && !t.matches(".*[\\u4e00-\\u9fff].*")) {
                if (c.startsWith("点击") || c.contains("task") || c.contains("ai评分")
                        || c.equals("回放") || c.equals("重录") || c.contains("下一个")
                        || c.contains("post") || c.contains("while") || c.contains("pre")) continue;
                if (t.length() > longest.length()) longest = t;
            }
        }
        String s = between.toString().trim();
        return s.isEmpty() ? longest : s;
    }

    private void clearSpeech() {
        preparedKey = "";
        prepared = false;
        skipPlay = false;
        spokenKey = "";
        pendingPlay = false;
        followRetries = 0;
    }

    private static String compact(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static PageModel.Line findLine(List<PageModel.Line> lines, String label) {
        if (lines == null) return null;
        String key = compact(label);
        PageModel.Line fallback = null;
        for (PageModel.Line line : lines) {
            if (line == null || line.text == null) continue;
            if (!compact(line.text).equals(key)) continue;
            if (fallback == null) fallback = line;
            if (line.bounds != null) return line;
        }
        return fallback;
    }

    private static PageModel.Line findLineContaining(List<PageModel.Line> lines, String part) {
        if (lines == null) return null;
        String key = compact(part);
        for (PageModel.Line line : lines) {
            if (line != null && line.text != null && compact(line.text).contains(key)) return line;
        }
        return null;
    }

    private static PageModel.Line findEnabledContaining(List<PageModel.Line> lines, String part) {
        if (lines == null) return null;
        String key = compact(part);
        for (PageModel.Line line : lines) {
            if (line != null && line.enabled && line.text != null && compact(line.text).contains(key)) return line;
        }
        return null;
    }

    private void handleSpot(CampusService.Capture cap, ListeningPage page) {
        if (page.done != null) {
            if (completedTaps >= 2) { finish("两次请求均未出现报告，暂停避免重复提交。"); return; }
            if (tap(cap, page.done)) {
                completedTapAt = clock();
                roundGate.activity();
                completedTaps++;
                notice("正在完成本次训练…");
                cooldown(2000);
                schedule(800);
            } else {
                schedule(500);
            }
            return;
        }
        notice("定位精听页面，准备完成训练…");
        schedule(600);
    }

    private boolean waitingGrant, enteredTask;
    private boolean reviewLinked, postReviewStarted;

    // 续答时可能直接进入 Post，不能把前一轮答案挂在本次错题下。
    private void linkReview(String material,String answers) {
        reviewLinked=true;
        store.prefs.edit().putBoolean("review_linked",true)
                .putString("review_material",material).putString("review_answers",answers)
                .putString("review_report","").putString("review_errors","").apply();
    }

    private void beginPostReview() {
        if(postReviewStarted) return;
        postReviewStarted=true;
        if(!reviewLinked) store.prefs.edit().putBoolean("review_linked",false)
                .putString("review_report","").putString("review_errors","").apply();
    }
    boolean pauseForQuality;
    private long reportSeenAt, generatingSince, completedTapAt, lastViewReport;
    private int reportOpens;
    private int completedTaps;
    private boolean journalSaved;
    boolean returnedHome;
    boolean reportComplete;
    String qualityNote = "";
    private long stableSince;
    private String stablePage = "";

    // 题型间计分方式不同，只比较同类 While 的得分率。
    private void saveReport(String result) {
        if(!roundGate.canSave()) return;
        roundGate.saved();
        beginPostReview();
        Matcher mark = Pattern.compile("While-(watching|listening)\\s+(\\d+(?:\\.\\d+)?)\\s*/\\s*(\\d+(?:\\.\\d+)?)").matcher(result);
        if (mark.find() && result.contains("Post-") && result.contains("Pre-")) {
            double full = Double.parseDouble(mark.group(3)), earned = Double.parseDouble(mark.group(2));
            if (full > 0 && earned >= 0 && earned <= full) {
                String key = "last_percent_" + mark.group(1);
                int percent = (int)Math.round(100 * earned / full);
                int last = store.prefs.getInt(key, -1);
                if (last > percent) qualityNote = "同类 While 得分率从 " + last + "% 降至 " + percent + "%";
                int drops=last>percent ? store.prefs.getInt(key+"_drops",0)+1 : 0;
                pauseForQuality=drops>=2;
                if (pauseForQuality) qualityNote+="，连续下降，后续加强复核";
                store.prefs.edit().putInt(key, percent).putInt(key+"_drops",drops)
                        .putBoolean(key+"_check",percent<100).apply();
                reportComplete = true;
            }
        }
        if (!reportComplete) qualityNote = "报告分项不全，暂停连续训练";
        String old = store.prefs.getString("review_history", "");
        StringBuilder history = new StringBuilder(result).append(" ").append(qualityNote);
        if (watchClozeRetries>0) history.append(" 填空订正").append(watchClozeRetries).append("次");
        if (verifiedRetaps>0) history.append(" 重定位").append(verifiedRetaps).append("次");
        if (!uncheckedChoices.isEmpty()) history.append(" 未能验证高亮").append(uncheckedChoices);
        String[] rows = old.split("\n");
        for (int i=0; i<rows.length && i<4; i++) if (!rows[i].isEmpty()) history.append('\n').append(rows[i]);
        store.prefs.edit().putString("review_history", history.toString()).putString("review_report", result).apply();
        recordJournal(result);
        if (reportComplete) store.prefs.edit().remove("while_resume_fingerprint").remove("active_video_keys").remove("active_watch_points").apply();
        Log.i("CPB-L", "报告分项 " + result + " " + qualityNote);
    }

    private void recordJournal(String result) {
        String material = store.prefs.getString("review_material", "");
        boolean linked = store.prefs.getBoolean("review_linked", false);
        if (!ReviewScope.matches(result, material, linked)) material = "";
        String answers = material.isEmpty() ? "" : store.prefs.getString("review_answers", "");
        String errors = store.prefs.getString("review_errors", "");
        ListeningJournal.Entry entry = new ListeningJournal.Entry(System.currentTimeMillis(), result,
                qualityNote, material, answers, errors, "");
        store.prefs.edit().putString(ListeningJournal.KEY,
                ListeningJournal.append(store.prefs.getString(ListeningJournal.KEY, ""), entry)).apply();
        journalSaved = true;
    }

    private void recordJournalStop(String reason) {
        String material = reviewLinked ? store.prefs.getString("review_material", "") : "";
        String answers = material.isEmpty() ? "" : store.prefs.getString("review_answers", "");
        String errors = postReviewStarted ? store.prefs.getString("review_errors", "") : "";
        ListeningJournal.Entry entry = new ListeningJournal.Entry(System.currentTimeMillis(), "",
                "", material, answers, errors, reason == null ? "" : reason);
        store.prefs.edit().putString(ListeningJournal.KEY,
                ListeningJournal.append(store.prefs.getString(ListeningJournal.KEY, ""), entry)).apply();
    }
    private static String reportSummary(CampusService.Capture cap) {
        StringBuilder summary = new StringBuilder();
        for (PageModel.Line line : cap.lines) {
            String t = line.text == null ? "" : line.text.trim();
            if (t.matches("(?i)(Pre|While|Post)-(listening|watching)|[0-9./分题 ]+|AI评分")) summary.append(t).append(' ');
            if (t.contains("本次训练表现")) break;
        }
        return summary.toString().trim();
    }

    private void handleReport(CampusService.Capture cap, ListeningPage page) {
        if (reportSeenAt == 0) reportSeenAt = clock();
        String result = reportSummary(cap);
        boolean complete = result.contains("AI评分") && result.contains("Pre-")
                && result.contains("While-") && result.matches(".*Post-\\w+\\s+\\d+(?:\\.\\d+)?\\s*/\\s*\\d+.*");
        if(!complete) {
            PageModel.Line view=findLine(cap.lines,"查看训练报告");
            if(view==null) view=findLine(cap.lines,"查看报告");
            if(view!=null && view.enabled && reportOpens<2 && clock()-lastViewReport>6500 && tap(cap,view)) {
                reportOpens++;
                lastViewReport=clock();
                reportSeenAt=lastViewReport;
                notice("正在打开训练报告，核对分项成绩…");
                schedule(1000);
                return;
            }
            if(clock()-reportSeenAt>25000) {
                finish("未读齐训练报告，已停留在当前页，未重复提交。");
                return;
            }
            schedule(500);
            return;
        }
        int decision=roundGate.report(clock());
        if(decision!=ListeningRoundGate.ACCEPT) {
            if(decision==ListeningRoundGate.WAIT) { schedule(450); return; }
            if(decision==ListeningRoundGate.BACK && page.back!=null && tap(cap,page.back)) {
                roundGate.back(clock());
                reportSeenAt=lastViewReport=0;
                reportOpens=0;
                enteredTask=false;
                recovery("未做新题就打开了报告，不计轮次，返回首页等待刷新");
                cooldown(1000);
                schedule(1100);
                return;
            }
            finish("未检测到本轮练习，未计入旧报告，已暂停。");
            return;
        }
        // 先保存一次，再等首页出现。点击成功仅代表已发送，不能证明页面已切换。
        saveReport(result);
        finishReason = "一轮训练已完成，已返回 U听力首页。";
        long now = clock();
        reportExit = new ListeningRoundGate.ReportExit(cap.packageName, cap.window, result, now);
        finishAt = now + 2500;
        boolean sent = page.back != null && page.back.enabled && tap(cap, page.back);
        notice(sent ? "训练报告已完成，正在返回 U听力首页…" : "成绩已记录，等待报告页返回按钮就绪…");
        schedule(700);
    }

    /** 找 While 页面底部的播放按钮：优先可点击的空控件，也接受不可点击的圆形图像节点，最后才按屏幕 90% 高度兜底。 */
    private PageModel.Bounds whilePlayButton(CampusService.Capture cap) {
        if (cap == null || cap.tree == null) return null;
        int left = 0, top = 0, right = 0, bottom = 0;
        long rootArea = -1;
        for (int i = 0; i < cap.tree.length(); i++) {
            JSONObject node = cap.tree.optJSONObject(i);
            if (node == null || !node.optBoolean("visible")) continue;
            JSONArray rect = node.optJSONArray("bounds");
            if (rect == null || rect.length() < 4) continue;
            int l = rect.optInt(0), t = rect.optInt(1), r = rect.optInt(2), b = rect.optInt(3);
            long area = (long) (r - l) * (b - t);
            if (area > rootArea) {
                rootArea = area;
                left = l; top = t; right = r; bottom = b;
            }
        }
        if (rootArea <= 0) {
            android.util.DisplayMetrics metrics = service.getResources().getDisplayMetrics();
            left = 0; top = 0; right = metrics.widthPixels; bottom = metrics.heightPixels;
        }
        int centerX = (left + right) / 2;
        int limitTop = top + (bottom - top) * 3 / 4;
        long clickableArea = Long.MAX_VALUE;
        PageModel.Bounds clickableBest = null;
        long imageArea = Long.MAX_VALUE;
        PageModel.Bounds imageBest = null;
        for (int i = 0; i < cap.tree.length(); i++) {
            JSONObject node = cap.tree.optJSONObject(i);
            if (node == null || !node.optBoolean("visible") || !node.optBoolean("enabled")) continue;
            if (!node.optString("text").isEmpty() || !node.optString("contentDescription").isEmpty()) continue;
            JSONArray rect = node.optJSONArray("bounds");
            if (rect == null || rect.length() < 4) continue;
            int l = rect.optInt(0), t = rect.optInt(1), r = rect.optInt(2), b = rect.optInt(3);
            int w = r - l, h = b - t;
            if (w < 120 || h < 120 || w > 420 || h > 420) continue;
            int cx = (l + r) / 2, cy = (t + b) / 2;
            if (Math.abs(cx - centerX) > 160) continue;
            if (t < limitTop || b > bottom + 40) continue;
            long area = (long) w * h;
            if (node.optBoolean("clickable")) {
                if (area < clickableArea) {
                    clickableArea = area;
                    clickableBest = new PageModel.Bounds(cx - 8, cy - 8, cx + 8, cy + 8);
                }
            } else if (area < imageArea) {
                imageArea = area;
                imageBest = new PageModel.Bounds(cx - 8, cy - 8, cx + 8, cy + 8);
            }
        }
        if (clickableBest != null) return clickableBest;
        if (imageBest != null) {
            Log.i("CPB-L", "While 播放键定位到不可点击图标 center="
                    + imageBest.x() + "," + imageBest.y());
            return imageBest;
        }
        Log.i("CPB-L", "While 播放键未在无障碍树中定位，使用布局兜底 root=" + left + "," + top + "," + right + "," + bottom);
        int fallbackX = centerX;
        int fallbackY = top + (int) ((bottom - top) * 0.90f);
        return new PageModel.Bounds(fallbackX - 8, fallbackY - 8, fallbackX + 8, fallbackY + 8);
    }

    /** 听句子选词：等自动播完后，内录重播一遍 → 转写 → 按原文匹配选项（匹配不到再问模型）。 */
    private void handleWord(CampusService.Capture cap, ListeningPage page) {
        String identity = page.identity;

        if (identity.equals(wordDoneKey)) {
            if (clock() - wordDoneAt < 3000) {
                schedule(500);
                return;
            }
            wordDoneKey = "";
        }
        if ("AUTH_WAIT".equals(wordPhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("play".equals(signal)) {
                wordPhase = "TAP_PLAY";
                wordAuthAt = clock();
                schedule(250);
                return;
            }
            if ("cancel".equals(signal) || "error".equals(signal)) {
                fallbackWord(cap, page, "内录授权未完成");
                return;
            }
            if (clock() - wordAuthAt > 120000) {
                fallbackWord(cap, page, "等待内录授权超时");
                return;
            }
            schedule(500);
            return;
        }
        if ("TAP_PLAY".equals(wordPhase)) {
            PageModel.Line play = page.play != null ? page.play : findLine(cap.lines, "点击播放");
            if (play == null) {
                if (clock() - wordAuthAt > 15000) {
                    fallbackWord(cap, page, "找不到播放按钮");
                } else {
                    schedule(500);
                }
                return;
            }
            if (!tap(cap, play)) {
                schedule(500);
                return;
            }
            wordPhase = "WAIT_TRANSCRIBE";
            wordAuthAt = clock();
            wordHeard = false;
            wordStopping = false;
            notice("正在重播并内录听词音频…");
            schedule(600);
            return;
        }
        if ("WAIT_TRANSCRIBE".equals(wordPhase)) {
            String signal = store.prefs.getString("capture_signal", "");
            if ("ready".equals(signal)) {
                String text = store.transcript();
                if (text == null || text.trim().isEmpty()) {
                    fallbackWord(cap, page, "听词转写为空");
                    return;
                }
                wordTranscript = text;
                store.prefs.edit().putString("listening_word_transcript", text).apply();
                wordPhase = "CHOOSE";
                schedule(200);
                return;
            }
            if ("error".equals(signal) || "cancel".equals(signal)) {
                fallbackWord(cap, page, "听词音频采集失败");
                return;
            }
            if (!wordStopping) {
                boolean playing = service.campusAudioPlaying();
                if (playing) wordHeard = true;
                else if (wordHeard) {
                    wordHeard = false;
                    wordStopping = true;
                    if (PlaybackCapture.running) service.finishCourseAudio();
                    notice("播放结束，正在停止并转写听词音频…");
                    schedule(700);
                    return;
                }
                if (wordHeard) notice("正在重播并内录听词音频…");
                else notice("等待 U校园 开始重播…");
                schedule(800);
                return;
            }
            if (clock() - wordAuthAt > 120000) {
                fallbackWord(cap, page, "等待听词转写超时");
                return;
            }
            notice("播放结束，正在转写听词音频…");
            schedule(700);
            return;
        }
        if ("CHOOSE".equals(wordPhase)) {
            ListeningPage.Option matched = matchOptionByTranscript(page.options, wordTranscript);
            if (matched != null) {
                selectWordOption(cap, page, matched, "按原文匹配");
                return;
            }
            if (!config.ready()) {
                fallbackWord(cap, page, "文本模型未配置");
                return;
            }
            final String prompt = wordPrompt(page);
            final Store.Config cfg = config;
            wordChatFuture = ModelClient.WORK.submit(() -> ModelClient.chat(cfg,
                    "你是英语听力答题助手，只输出一个选项字母，不要解释。", prompt, 80));
            wordChatAt = clock();
            wordPhase = "ASK_WAIT";
            notice("正在让模型核对听到的单词…");
            schedule(400);
            return;
        }
        if ("ASK_WAIT".equals(wordPhase)) {
            if (wordChatFuture == null) {
                wordPhase = "CHOOSE";
                schedule(200);
                return;
            }
            if (!wordChatFuture.isDone()) {
                if (clock() - wordChatAt > 30000) {
                    wordChatFuture.cancel(true);
                    wordChatFuture = null;
                    fallbackWord(cap, page, "模型超时");
                    return;
                }
                schedule(400);
                return;
            }
            String reply = "";
            try {
                reply = wordChatFuture.get();
            } catch (Exception failure) {
                reply = "";
            }
            wordChatFuture = null;
            String letter = pickLetter(reply, page.options);
            ListeningPage.Option chosen = pickOption(page.options, letter);
            if (chosen == null) { finish("模型未返回唯一有效选项，已停止，未代选。"); return; }
            selectWordOption(cap, page, chosen, "模型选择");
            return;
        }
        if (page.playing || page.play == null) {
            notice("听词题音频播放中，等待结束…");
            schedule(500);
            return;
        }
        if (page.options.isEmpty()) {
            notice("听词题没有找到选项，等待页面加载…");
            schedule(500);
            return;
        }
        if (!config.captureReady()) {
            fallbackWord(cap, page, "转写模型不可用");
            return;
        }
        if (PlaybackCapture.running || PlaybackCapture.finishing) {
            notice("等待上一段音频任务结束…");
            schedule(600);
            return;
        }
        store.prefs.edit().remove("capture_signal").remove("capture_status").apply();
        if (PlaybackCapture.courseAuthorized(cap.packageName)) {
            service.startService(new Intent(service, PlaybackCapture.class).setAction("course_next")
                    .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName).putExtra("duration", -1));
            wordPhase = "AUTH_WAIT";
            wordAuthAt = clock();
            wordHeard = false;
            wordStopping = false;
            notice("准备重播并内录听词音频…");
            schedule(500);
            return;
        }
        store.prefs.edit().remove("listening_capture_result").apply();
        Intent intent = new Intent(service, ListeningCaptureActivity.class)
                .putExtra(CampusApp.EXTRA_PACKAGE, cap.packageName)
                .putExtra("automatic", true)
                .putExtra("course_audio", true)
                .putExtra("duration", -1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        awaitingCaptureActivity = true;
        awaitingCaptureAt = clock();
        try {
            service.startActivity(intent);
        } catch (RuntimeException error) {
            awaitingCaptureActivity = false;
            monitor.resumeAfterPermission();
            fallbackWord(cap, page, "无法打开内录授权窗口");
            return;
        }
        // 同 While：启动授权 Activity 时浮窗必须还在，否则 MIUI 会拦截后台启动。
        ui.postDelayed(() -> {
            if (awaitingCaptureActivity) monitor.suspendForPermission();
        }, 450);
        wordPhase = "AUTH_WAIT";
        wordAuthAt = clock();
        wordHeard = false;
        wordStopping = false;
        notice("请允许录音权限和屏幕采集授权，以内录听词音频…");
        schedule(600);
    }

    private static ListeningPage.Option matchOptionByTranscript(List<ListeningPage.Option> options, String transcript) {
        if (options == null || transcript == null) return null;
        String hay = " " + transcript.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9']+", " ").trim() + " ";
        ListeningPage.Option found = null;
        for (ListeningPage.Option option : options) {
            String needle = option.text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9']+", " ").trim();
            if (needle.isEmpty()) continue;
            if (hay.contains(" " + needle + " ")) {
                if (found != null) return null;
                found = option;
            }
        }
        return found;
    }

    private String wordPrompt(ListeningPage page) {
        StringBuilder sb = new StringBuilder();
        sb.append("下面是一段英语句子的语音转写。题目要求听句子，选出听到的单词或短语。")
                .append("请根据转写内容，从选项中选出句子中出现的那个词或短语。\n");
        sb.append("转写：").append(wordTranscript).append('\n');
        sb.append("选项：");
        for (ListeningPage.Option option : page.options) {
            sb.append('\n').append(option.letter).append(". ").append(option.text);
        }
        sb.append("\n只输出一个选项字母（例如 A），不要输出其他内容。");
        return sb.toString();
    }

    private void selectWordOption(CampusService.Capture cap, ListeningPage page,
                                  ListeningPage.Option chosen, String how) {
        if (chosen == null) {
            wordPhase = "";
            notice("听词题没有可选项。");
            schedule(500);
            return;
        }
        tap(cap, chosen.line);
        wordPhase = "";
        wordDoneKey = page.identity;
        wordDoneAt = clock();
        notice("听词题已选 " + chosen.letter + "（" + how + "）");
        cooldown(1100);
        schedule(600);
    }

    private void fallbackWord(CampusService.Capture cap, ListeningPage page, String message) {
        finish(message + "，已停止听力训练，不自动猜答案。");
    }

    /** 选出加粗单词或短语的释义：文本模型直接判题并通过坐标点击选项。 */
    private void handleMeaning(CampusService.Capture cap, ListeningPage page) {
        if (page.options.isEmpty()) {
            notice("释义题没有找到选项，等待页面加载…");
            schedule(500);
            return;
        }
        String identity = page.identity;
        if (!identity.equals(meaningKey)) {
            meaningKey = identity;
            meaningAttempts = 0;
        }
        if (identity.equals(doneIdentity)) {
            if (clock() - doneAt < 3500) {
                schedule(500);
                return;
            }
            if (meaningAttempts >= 3) {
                finish("释义选项点击没有生效，请查看 U校园页面。");
                return;
            }
            doneIdentity = "";
            schedule(200);
            return;
        }
        if (chatIdentity.equals(identity)) {
            if (chatFuture == null) {
                chatIdentity = "";
                schedule(300);
                return;
            }
            if (!chatFuture.isDone()) {
                if (clock() - chatAt > 30000) {
                    chatFuture.cancel(true);
                    chatFuture = null;
                    chatIdentity = "";
                    finish("释义判断超时，未代选。");
                    return;
                }
                schedule(400);
                return;
            }
            String reply = "";
            try {
                reply = chatFuture.get();
            } catch (Exception failure) {
                reply = "";
            }
            chatFuture = null;
            chatIdentity = "";
            String letter = pickLetter(reply, page.options);
            ListeningPage.Option chosen = pickOption(page.options, letter);
            if (chosen == null) { finish("模型未返回唯一有效选项，已停止，未代选。"); return; }
            meaningAttempts++;
            if (tap(cap, chosen.line)) {
                notice("已选择 " + chosen.letter + (letter.isEmpty() ? "（模型未返回有效字母）" : ""));
                doneIdentity = identity;
                doneAt = clock();
                cooldown(1100);
                schedule(600);
            } else {
                schedule(500);
            }
            return;
        }
        if (!config.ready()) {
            finish("文本模型未配置，无法判断释义。");
            return;
        }
        if (chatFuture != null) {
            chatFuture.cancel(true);
            chatFuture = null;
        }
        chatIdentity = identity;
        chatAt = clock();
        final String prompt = meaningPrompt(page);
        final Store.Config cfg = config;
        chatFuture = ModelClient.WORK.submit(() -> ModelClient.chat(cfg,
                "你是英语词汇选择题助手，只输出一个选项字母，不要解释。", prompt, 120));
        notice("正在判断释义…");
        schedule(400);
    }

    /** 跟读：先让 TrainingAudio 生成朗读语音，再点麦克风图标并在录音确认后自动朗读。 */
    private void handleFollow(CampusService.Capture cap, ListeningPage page) {
        String key = page.identity + "|" + page.target;
        if (!key.equals(preparedKey)) {
            preparedKey = key;
            prepared = false;
            skipPlay = false;
            preparedAt = clock();
            spokenKey = "";
            pendingPlay = false;
            followRetries = 0;
            resetChat();
            if (page.target == null || page.target.isEmpty()) {
                finish("未识别到跟读目标，已暂停，未启动录音。");
                return;
            }
            notice("正在生成语音：" + page.target);
            audio.prepare(page.target, false);
            schedule(500);
            return;
        }
        if (!prepared) {
            if (clock() - preparedAt > 30000) {
                finish("语音准备超时，已暂停，未启动录音。");
                return;
            }
            schedule(600);
            return;
        }
        if (spokenKey.equals(key)) {
            if (pendingPlay) {
                schedule(500);
                return;
            }
            if (clock() - spokenAt < 7000) {
                schedule(600);
                return;
            }
            if (followRetries >= 2) {
                finish("跟读没有进入评分页，请查看 U校园页面。");
                return;
            }
            followRetries++;
            spokenKey = "";
            notice("跟读未生效，重试…");
            schedule(500);
            return;
        }
        if (tapFollow(cap, page.follow)) {
            spokenKey = key;
            spokenAt = clock();
            waitForMic();
            notice("已点麦克风，等待录音就绪…");
            schedule(700);
        } else {
            schedule(500);
        }
    }

    private void resetChat() {
        doneIdentity = "";
        meaningKey = "";
        meaningAttempts = 0;
        chatIdentity = "";
        if (chatFuture != null) {
            chatFuture.cancel(true);
            chatFuture = null;
        }
    }

    private String meaningPrompt(ListeningPage page) {
        StringBuilder sb = new StringBuilder();
        sb.append("下面是一道英语词汇选择题。请根据句子，判断加粗单词或短语在本句中的正确中文释义。\n");
        sb.append("句子：").append(page.sentence).append('\n');
        sb.append("选项：");
        for (ListeningPage.Option option : page.options) {
            sb.append('\n').append(option.letter).append(". ").append(option.text);
        }
        sb.append("\n只输出一个选项字母（例如 A），不要输出其他内容。");
        return sb.toString();
    }

    private static String pickLetter(String reply, List<ListeningPage.Option> options) {
        if (reply == null) return "";
        Matcher matcher = Pattern.compile("(?i)^(?:答案\\s*[:：]?\\s*)?([A-H])[.。]?$").matcher(reply.trim());
        return matcher.matches() ? matcher.group(1).toUpperCase(Locale.ROOT) : "";
    }

    private static ListeningPage.Option pickOption(List<ListeningPage.Option> options, String letter) {
        if (letter == null || letter.isEmpty()) return null;
        for (ListeningPage.Option option : options) {
            if (option.letter.equals(letter)) return option;
        }
        return null;
    }

    private boolean tap(CampusService.Capture cap, PageModel.Line line) {
        if (line == null) return false;
        if (line.bounds != null && service.trainingTap(cap, line.bounds)) return true;
        return service.trainingClick(cap, line);
    }

    /** 跟读按钮：优先找同一页树里麦克风圆圈（文字本身点不动），找不到再按“图标在文字上方”的布局兜底。 */
    private boolean tapFollow(CampusService.Capture cap, PageModel.Line label) {
        PageModel.Bounds icon = microphoneIcon(cap, label);
        if (icon == null && label.bounds != null) {
            int h = Math.max(24, label.bounds.bottom - label.bounds.top);
            int x = label.bounds.x();
            int y = label.bounds.top - h * 5 / 2;
            icon = new PageModel.Bounds(x - 8, y - 8, x + 8, y + 8);
        }
        if (icon != null && service.trainingTap(cap, icon)) return true;
        return tap(cap, label);
    }

    private PageModel.Bounds microphoneIcon(CampusService.Capture cap, PageModel.Line label) {
        if (cap == null || cap.tree == null || label == null || label.bounds == null) return null;
        PageModel.Bounds best = null;
        int bestGap = Integer.MAX_VALUE;
        for (int i = 0; i < cap.tree.length(); i++) {
            JSONObject node = cap.tree.optJSONObject(i);
            if (node == null || !node.optBoolean("visible") || !node.optBoolean("enabled")) continue;
            if (!node.optString("text").isEmpty() || !node.optString("contentDescription").isEmpty()) continue;
            String cls = node.optString("class");
            if (!"android.view.View".equals(cls) && !"android.widget.ImageView".equals(cls)
                    && !"android.widget.Image".equals(cls)) continue;
            JSONArray rect = node.optJSONArray("bounds");
            if (rect == null || rect.length() < 4) continue;
            int l = rect.optInt(0), t = rect.optInt(1), r = rect.optInt(2), b = rect.optInt(3);
            int w = r - l, h = b - t;
            if (w < 60 || h < 60 || w > 600 || h > 600) continue;
            if (w > h * 2 || h > w * 2) continue;
            int cx = (l + r) / 2;
            int cy = (t + b) / 2;
            if (Math.abs(cx - label.bounds.x()) > 100) continue;
            if (b > label.bounds.top + 15) continue;
            int gap = label.bounds.top - b;
            if (gap < 0 || gap > 650) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = new PageModel.Bounds(cx - 8, cy - 8, cx + 8, cy + 8);
            }
        }
        return best;
    }

    @Override public void playbackRecovery(String detail) {
        if(active) notice(detail);
    }

    @Override public void ready(int durationMs) {
        if (!active) return;
        prepared = true;
        preparedAt = clock();
        schedule(0);
    }

    @Override public void done() {
        lastSpeechDoneAt = clock();
        schedule(0);
    }

    @Override public void error(String message) {
        if (!active) return;
        finish("语音不可用，已停止自动操作，请检查当前录音：" + message);
    }
}
