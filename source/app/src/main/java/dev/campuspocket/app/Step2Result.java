package dev.campuspocket.app;

/** Local transaction, bound to one window and ordinal. No server-side take ID is exposed. */
final class Step2Result {
    static final long LIMIT_MS = 24000;
    private enum State { PREPARED, SENT, RECORDING, STOPPED, CONSUMED }
    private State state = State.CONSUMED;
    private String prior = "", candidate = "", key = "";
    private long serial, stableAt = -1, stoppedAt;
    private int window;
    private boolean recordingUi, processing, foldedCandidate;

    long begin(String id, int win, String score) {
        state = State.PREPARED;
        key = id;
        window = win;
        prior = score;
        recordingUi = processing = false;
        clearCandidate();
        return ++serial;
    }

    boolean sent(long ticket) {
        if (ticket != serial || state != State.PREPARED) return false;
        state = State.SENT;
        return true;
    }

    boolean recording(long ticket) {
        if (ticket != serial || state != State.SENT) return false;
        state = State.RECORDING;
        return true;
    }

    void observe(TrainingPage page) {
        if (page == null) { clearCandidate(); return; }
        if (state != State.RECORDING && state != State.STOPPED) return;
        if (state == State.RECORDING && page.recording() && page.cards != null
                && page.cards.currentRedo() == null) recordingUi = true;
        USpeakingEngine.Media media = page.state.recording;
        if (!page.state.loading && (media == USpeakingEngine.Media.SAVING || media == USpeakingEngine.Media.SCORING))
            processing = true;
        if (!showsResult(page) || !page.state.score.equals(candidate)) clearCandidate();
    }

    boolean stopped(long ticket, long now) {
        if (ticket != serial || state != State.RECORDING) return false;
        state = State.STOPPED;
        stoppedAt = now;
        return true;
    }

    private boolean showsResult(TrainingPage page) {
        return page.scored() && !page.recording() && !page.state.loading && page.cards != null
                && page.state.issue == USpeakingEngine.Issue.NONE
                && page.cards.currentRedo() != null && page.cards.currentStart() == null
                && page.state.score.equals(page.cards.currentResultScore());
    }

    boolean accept(long ticket, String id, int win, TrainingPage page, String folded, long now) {
        if (ticket != serial || state != State.STOPPED || window != win || !key.equals(id)
                || now < stoppedAt || now-stoppedAt >= LIMIT_MS) return false;
        boolean collapsed = !folded.isEmpty();
        if (!collapsed && !showsResult(page)) { clearCandidate(); return false; }
        String value = collapsed ? folded : page.state.score;
        if (TrainingScore.percentage(value) < 0) { clearCandidate(); return false; }
        boolean same = TrainingScore.percentage(prior) == TrainingScore.percentage(value);
        if (!recordingUi && !processing) return false;
        if (!value.equals(candidate) || stableAt < 0 || foldedCandidate != collapsed) {
            foldedCandidate = collapsed;
            candidate = value;
            stableAt = now;
            return false;
        }
        if (now - stableAt < (same ? 1600 : 700)) return false;
        state = State.CONSUMED;
        return true;
    }

    String evidence() {
        if (processing) return "processing";
        if (recordingUi) return "recording_ui";
        return candidate.isEmpty() ? "none" : "score_changed";
    }
    private void clearCandidate() { candidate = ""; stableAt = -1; }
}
