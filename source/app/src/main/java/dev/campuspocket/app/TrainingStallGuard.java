package dev.campuspocket.app;

/**
 * Bounded no-progress detector. Only the caller can perform gestures and only
 * for an explicitly recognised, non-destructive overlay control.
 *
 * A task-duration countdown does not participate in this policy.
 */
final class TrainingStallGuard {
    enum Move { NONE, RESYNC, DISMISS_SAFE_OVERLAY, EXHAUSTED }
    static final long FIRST_CHECK_MS = 2400L;
    static final long RETRY_WAIT_MS = 2100L;

    private String fingerprint = "";
    private long since = -1L, nextEligible = -1L;
    private int attempts;
    private boolean reported;

    Move inspect(String current, long at, boolean overlayPresent, boolean canTap, boolean safeToRecover) {
        if (current == null) current = "";
        if (!current.equals(fingerprint) || since < 0L || at < since) {
            fingerprint = current;
            since = at;
            nextEligible = at + FIRST_CHECK_MS;
            attempts = 0;
            reported = false;
            return Move.NONE;
        }
        if (!safeToRecover || at < nextEligible) return Move.NONE;
        nextEligible = at + RETRY_WAIT_MS;
        if (attempts == 0) {
            attempts++;
            return Move.RESYNC;
        }
        if (attempts == 1 && overlayPresent && canTap) {
            attempts++;
            return Move.DISMISS_SAFE_OVERLAY;
        }
        if (attempts < 3) {
            attempts++;
            return Move.RESYNC;
        }
        if (!reported) {
            reported = true;
            return Move.EXHAUSTED;
        }
        return Move.NONE;
    }

    int attempts() { return attempts; }

    void reset() {
        fingerprint = "";
        since = -1L;
        nextEligible = -1L;
        attempts = 0;
        reported = false;
    }
}
