package dev.campuspocket.app;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.os.Handler;
import java.util.List;

class CampusService extends AccessibilityService {
    static final class Capture {
        final PageModel.Page page;
        final List<PageModel.Line> lines;
        final org.json.JSONArray tree = null;
        final String packageName = "cn.unipus.cloud";
        final int window = 12;
        Capture(List<PageModel.Line> lines) {
            this.lines = lines;
            page = PageModel.read(lines, false);
        }
        CoursePage coursePage() { return CoursePage.read(page, lines); }
    }
    boolean windowActive = true;
    boolean mic, media;
    int played, releaseCallbacks, cancelCallbacks, deepReads;
    Runnable afterMicStart = () -> {};
    Runnable afterMicStop = () -> {};
    Runnable afterRelease = () -> {};
    Runnable beforeHold = () -> {};
    long gapUntil;
    long currentTime() { return android.os.SystemClock.uptimeMillis(); }
    final java.util.List<String> spoken = new java.util.ArrayList<>();
    java.util.function.Consumer<String> targets = label -> {};
    GestureDescription gesture;
    GestureResultCallback callback;
    Capture current;
    int dispatches;
    int failInitialGestures;
    boolean dropTerminalCallback;
    Runnable blankTap;
    int dialogueTextChecks, dialogueTextToggles;
    Boolean dialogueTextSwitch;
    int stepOneSwipes;
    java.util.function.Predicate<Boolean> stepOneSwipe;
    int terminalWatchdogRecoveries;
    int terminalDispatches;
    int cardClicks, cardTaps;
    int micOpens, micStops;
    void captureTrainingMarkers(Capture cap, TrainingPage page, java.util.function.Consumer<TrainingMarkers.Status[]> done) { done.accept(null); }
    boolean pressFollowMicrophone(Capture cap, PageModel.Line mic, boolean retry) { micOpens++; this.mic = true; afterMicStart.run(); return true; }
    boolean trainingStop(Capture cap, TrainingPage page, boolean retry) { micStops++; mic = false; afterMicStop.run(); return true; }
    PageModel.Bounds trainingCardViewport(Capture cap, SpeakingCards cards) { return new PageModel.Bounds(0, 40, 900, 800); }
    boolean trainingClick(Capture cap, PageModel.Line line) { cardClicks++; targets.accept(line.text); return true; }
    boolean trainingTap(Capture cap, PageModel.Bounds box) {
        cardTaps++;
        for (PageModel.Line line: cap.lines) if (line.bounds == box) { targets.accept(line.text); return true; }
        if (blankTap != null) blankTap.run();
        return true;
    }
    int trainingWindowWidth(Capture cap) { return 900; }
    void captureDialogueTextDisplay(Capture cap, int rowCenterY, java.util.function.Consumer<Boolean> done) {
        dialogueTextChecks++;
        done.accept(dialogueTextSwitch);
    }
    boolean trainingDialogueSwipe(Capture cap, int x1, int y1, int x2, int y2) {
        dialogueTextToggles++;
        if (dialogueTextSwitch != null) dialogueTextSwitch = !dialogueTextSwitch;
        return true;
    }
    boolean trainingStepOneSwipe(Capture cap, boolean next) {
        stepOneSwipes++;
        return stepOneSwipe != null && stepOneSwipe.test(next);
    }
    public <T> T getSystemService(Class<T> type) { return type == android.net.ConnectivityManager.class ? type.cast(new android.net.ConnectivityManager()) : null; }
    Capture capture() { return currentTime() < gapUntil ? null : current; }
    Capture capture(boolean includeTree) { deepReads++; return current; }
    PageModel.Bounds trainingHoldBounds(Capture cap, PageModel.Line label) { return label == null ? null : label.bounds; }
    boolean trainingBack(Capture cap) { targets.accept("BACK"); return true; }
    boolean campusRecordingActive() { return mic; }
    boolean campusAudioPlaying() { return media; }
    void setOverlayPassthrough(boolean pass) {}
    void captureTrainingTutorialOkay(Capture cap, java.util.function.Consumer<PageModel.Bounds> result) { result.accept(null); }
    void captureTrainingRecord(Capture cap, java.util.function.Consumer<PageModel.Bounds> result) { result.accept(null); }
    boolean trainingTaskCardNextFallback(Capture cap) { return false; }
    boolean trainingTutorialOkayFallback(Capture cap) { return false; }
    boolean pressStep2Recording(Capture cap, PageModel.Line line, boolean touch) { return pressFollowMicrophone(cap,line,touch); }
    void captureTrainingControl(Capture cap, boolean next, java.util.function.Consumer<PageModel.Bounds> result) { result.accept(null); }
    PageModel.Line adaptiveTrainingButton(Capture cap, TrainingPage page) { return page.action("开始训练", "继续训练"); }
    Step2Traversal.Boundary trainingBoundary(Capture c, SpeakingCards cards, PageModel.Bounds view, int direction) {
        return cards.staticEdge(c.lines,view,direction);
    }
    static String boundaryDetail(Capture c) { return "nodes=0"; }
    boolean swipeTrainingCards(Capture cap, PageModel.Bounds viewport, int distance, boolean retry, java.util.function.Consumer<Boolean> delivered) {
        delivered.accept(true);
        return true;
    }
    boolean trainingPoint(Capture cap, int x, int y) { return true; }
    boolean trainingWindowActive(int window) { return windowActive; }
    boolean dispatchGesture(GestureDescription gesture, GestureResultCallback callback, Handler ui) {
        this.gesture = gesture;
        this.callback = callback;
        dispatches++;
        var stroke = gesture.stroke;
        if (stroke.previous == null) beforeHold.run();
        if (stroke.previous == null && failInitialGestures > 0) {
            failInitialGestures--;
            ui.postDelayed(() -> callback.onCancelled(gesture), 100);
            return true;
        }
        if (stroke.willContinue) {
            mic = true;
            if (!dropTerminalCallback) ui.postDelayed(() -> callback.onCompleted(gesture), 560);
            return true;
        }
        // 一次性整段长按（时长 ≥ 500ms）：按住到时长结束，自然抬手即"松开发送"。
        if (stroke.duration >= 500) {
            mic = true;
            ui.postDelayed(() -> {
                terminalDispatches++;
                mic = false;
                if (Math.abs(stroke.path.startY - stroke.path.endY) > 10) cancelCallbacks++;
                else {
                    releaseCallbacks++;
                    afterRelease.run();
                }
                callback.onCompleted(gesture);
            }, stroke.duration);
            return true;
        }
        terminalDispatches++;
        mic = false;
        if (Math.abs(stroke.path.startY - stroke.path.endY) > 10) {
            cancelCallbacks++;
        } else {
            releaseCallbacks++;
            afterRelease.run();
        }
        ui.postDelayed(() -> callback.onCompleted(gesture), 70);
        return true;
    }

    void complete() { callback.onCompleted(gesture); }
}
