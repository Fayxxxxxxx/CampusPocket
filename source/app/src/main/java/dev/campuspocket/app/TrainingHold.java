package dev.campuspocket.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Handler;

final class TrainingHold {
    private static final int SEGMENT_MS = 560;
    private static final int RELEASE_MS = 70;
    private static final int CALLBACK_GRACE_MS = 700;

    private final CampusService service;
    private final Handler ui;
    private final int window, x, y, cancelY;
    private final Runnable failed;
    private final long singleMs;
    private final Runnable watchdog = this::recoverMissingCallback;
    private GestureDescription.StrokeDescription stroke;
    private int dispatchId;
    private boolean sendRequested, cancelRequested, terminalPending, finished, acknowledged;

    TrainingHold(CampusService service, Handler ui, int window, PageModel.Bounds bounds, int x, Runnable failed) {
        this(service, ui, window, bounds, x, failed, 0);
    }

    /** singleMs > 0 时用一次性整段按住（单一 stroke），避免 Android 16 取消续段手势。 */
    TrainingHold(CampusService service, Handler ui, int window, PageModel.Bounds bounds, int x,
                 Runnable failed, long singleMs) {
        this.service = service;
        this.ui = ui;
        this.window = window;
        this.x = x;
        this.singleMs = Math.max(0, singleMs);
        y = bounds.y();
        cancelY = Math.max(0, y - Math.max(2 * (bounds.bottom - bounds.top), (bounds.right - bounds.left) / 4));
        this.failed = failed;
    }

    boolean start() {
        if (singleMs > 0) {
            if (startSingle()) return true;
            finished = true;
            return false;
        }
        if (dispatch(false, false)) return true;
        finished = true;
        return false;
    }

    /** 一次性按住整段（时长 = 英语音频时长 + 缓冲），不分段续接。 */
    private boolean startSingle() {
        if (!service.trainingWindowActive(window)) return false;
        Path path = new Path();
        path.moveTo(x, y);
        // 2 像素下移：让 WebView 持续收到"手指在移动"，避免静止长按被当成菜单/取消；
        // 方向向下，避开 U校园 的"上滑取消"。
        path.lineTo(x, y + 2);
        GestureDescription.StrokeDescription next =
                new GestureDescription.StrokeDescription(path, 0, singleMs, false);
        int id = ++dispatchId;
        boolean accepted;
        try {
            accepted = service.dispatchGesture(new GestureDescription.Builder().addStroke(next).build(),
                    new AccessibilityService.GestureResultCallback() {
                        @Override public void onCompleted(GestureDescription gesture) {
                            if (id != dispatchId || finished) return;
                            ui.removeCallbacks(watchdog);
                            finished = true;
                            acknowledged = sendRequested;
                        }

                        @Override public void onCancelled(GestureDescription gesture) {
                            if (id == dispatchId && !finished) fail();
                        }
                    }, ui);
        } catch (RuntimeException gestureRejected) {
            return false;
        }
        if (!accepted) return false;
        stroke = next;
        ui.removeCallbacks(watchdog);
        ui.postDelayed(watchdog, singleMs + CALLBACK_GRACE_MS);
        return true;
    }

    boolean releaseToSend() {
        if (!isHolding()) return false;
        sendRequested = true;
        // 单段模式无法中途改手势：自然结束（音频时长+缓冲）即为松开发送。
        return true;
    }

    void cancel() {
        if (!finished && !sendRequested) cancelRequested = true;
    }

    boolean isHolding() {
        return stroke != null && !finished && !sendRequested && !cancelRequested;
    }

    boolean finished() { return finished; }
    boolean sendAcknowledged() { return acknowledged; }

    private boolean dispatch(boolean terminal, boolean discard) {
        if (!terminal && !service.trainingWindowActive(window)) return false;
        Path path = new Path();
        path.moveTo(x, y);
        if (discard) path.lineTo(x, cancelY);
        int duration = terminal ? RELEASE_MS : SEGMENT_MS;
        GestureDescription.StrokeDescription next;
        boolean accepted;
        try {
            next = stroke == null
                    ? new GestureDescription.StrokeDescription(path, 0, duration, true)
                    : stroke.continueStroke(path, 0, duration, !terminal);
            int id = ++dispatchId;
            terminalPending = terminal;
            accepted = service.dispatchGesture(new GestureDescription.Builder().addStroke(next).build(),
                    new AccessibilityService.GestureResultCallback() {
                        @Override public void onCompleted(GestureDescription gesture) {
                            if (id != dispatchId || finished) return;
                            ui.removeCallbacks(watchdog);
                            if (terminal) {
                                finished = true;
                                acknowledged = sendRequested && !discard;
                            } else if (sendRequested || cancelRequested) {
                                if (!dispatch(true, cancelRequested)) fail();
                            } else if (!dispatch(false, false) && !dispatch(true, true)) {
                                fail();
                            }
                        }

                        @Override public void onCancelled(GestureDescription gesture) {
                            if (id == dispatchId && !finished) fail();
                        }
                    }, ui);
        } catch (RuntimeException gestureRejected) {
            return false;
        }
        if (!accepted) return false;
        stroke = next;
        ui.removeCallbacks(watchdog);
        ui.postDelayed(watchdog, duration + CALLBACK_GRACE_MS);
        return true;
    }

    private void recoverMissingCallback() {
        if (finished) return;
        if (singleMs > 0) { fail(); return; }
        if (!terminalPending && dispatch(true, !sendRequested)) return;
        fail();
    }

    private void fail() {
        finished = true;
        ui.removeCallbacks(watchdog);
        if (!cancelRequested) failed.run();
    }
}
