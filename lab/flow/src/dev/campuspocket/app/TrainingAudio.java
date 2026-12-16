package dev.campuspocket.app;
import android.content.Context;
import android.os.Handler;

final class TrainingAudio {
    interface Listener {
        void ready(int durationMs);
        default void playbackStarted(String device) {}
        default void playbackRecovery(String detail) {}
        void done();
        void error(String message);
    }
    private final CampusService service;
    private final Handler ui;
    private final Listener listener;
    private int generation;
    private boolean ready;
    private String speech;
    static boolean dropCompletion;
    static java.util.function.Consumer<CampusService> beforeReady = service -> {};

    TrainingAudio(Context context, Handler ui, float speed, Store.Voice voice, Listener listener) {
        service = (CampusService) context;
        this.ui = ui;
        this.listener = listener;
    }
    void warmUp() {}
    void prepare(String speech, boolean dialogue) {
        this.speech = speech;
        int ticket = ++generation;
        ui.postDelayed(() -> {
            if (ticket != generation) return;
            ready = true;
            beforeReady.accept(service);
            listener.ready(4000);
        }, 300);
    }
    String voiceDescription() { return "模拟语音"; }
    boolean usingPersonalVoice() { return false; }
    void switchToPresetVoice() {}
    void switchToSystemVoice() {}
    int preparedDurationMs() { return ready ? 4000 : 0; }
    void stop() { generation++; ready = false; }
    void play(boolean preferSpeaker) {
        int ticket = generation;
        if (!service.mic) throw new AssertionError("Audio started before recording");
        service.played++;
        service.spoken.add(speech);
        listener.playbackStarted("模拟音频输出");
        if (!dropCompletion) ui.postDelayed(() -> { if (ticket == generation) listener.done(); }, 4000);
    }
}
