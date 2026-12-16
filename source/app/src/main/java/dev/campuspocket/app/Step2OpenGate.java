package dev.campuspocket.app;

/** A card header is a toggle, not an idempotent "open" command. */
final class Step2OpenGate {
    enum Move { TAP_ONCE, WAIT, READY, TIMEOUT }
    private String target = "";
    private long startedAt;
    private boolean attempted;
    private long readyAt = -1;
    private static final long STABLE_MS = 350;
    private static final long TIMEOUT_MS = 8000;

    void begin(String sentence, long now) {
        if (sentence == null || sentence.isEmpty()) throw new IllegalArgumentException("empty card");
        target = sentence;
        startedAt = now;
        attempted = false;
        readyAt = -1;
    }
    Move inspect(long now, boolean targetVisible, boolean currentMatches, boolean ready) {
        if (target.isEmpty() || now - startedAt >= TIMEOUT_MS) return Move.TIMEOUT;
        if (currentMatches && ready) {
            attempted = true; // A single positive observation forbids a later header toggle.
            if (readyAt < 0) readyAt = now;
            return now - readyAt >= STABLE_MS ? Move.READY : Move.WAIT;
        }
        readyAt = -1;
        if (currentMatches) {
            // Already expanded but disabled/loading: never touch its header.
            attempted = true;
            return Move.WAIT;
        }
        if (targetVisible && !attempted) return Move.TAP_ONCE;
        return Move.WAIT;
    }
    void markAttempted() { attempted = true; }
    boolean attempted() { return attempted; }
    void clear() { target = ""; attempted = false; readyAt = -1; }
}
