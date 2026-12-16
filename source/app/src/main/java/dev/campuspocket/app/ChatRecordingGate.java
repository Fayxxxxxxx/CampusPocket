package dev.campuspocket.app;

/** Require a recording signal from the current page or the target's microphone. */
final class ChatRecordingGate {
    enum Decision { WAIT, UI_CONFIRMED, MIC_CONFIRMED }

    private ChatRecordingGate() {}

    static Decision check(TrainingPage page, TrainingHold hold, boolean targetRecording) {
        if (page == null || page.kind != TrainingPage.Kind.CHAT
                || page.state.issue != USpeakingEngine.Issue.NONE || page.state.protectedPage) return Decision.WAIT;
        if (page.chatHolding()) return Decision.UI_CONFIRMED;
        if (targetRecording && !page.state.loading
                && hold != null && hold.isHolding()) return Decision.MIC_CONFIRMED;
        return Decision.WAIT;
    }
}
