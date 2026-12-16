package dev.campuspocket.app;

import java.util.Locale;

/** Current prompt playback and confirmed turns within a single dialogue attempt. */
final class DialogueProgress {
    private static final int REQUESTED_TURNS = 10;
    private static final long QUIET_MS = 450;

    private long promptSeenAt = -1;
    private long soundQuietAt = -1;
    private long soundFirstAt = -1;
    private int clipSeconds;
    private int confirmed;
    private int target = REQUESTED_TURNS;
    private boolean heardPlayback;

    void reset() {
        confirmed = 0;
        target = REQUESTED_TURNS;
        promptSeenAt = soundQuietAt = soundFirstAt = -1;
        clipSeconds = 0;
        heardPlayback = false;
    }

    void newPrompt(long now) {
        promptSeenAt = now;
        soundQuietAt = soundFirstAt = -1;
        clipSeconds = 0;
        heardPlayback = false;
    }

    void updateCounter(int reported, int cap) {
        if (cap > 0) target = Math.min(cap, REQUESTED_TURNS);
        if (reported >= 0) confirmed = Math.min(target, Math.max(confirmed, reported));
    }

    void acknowledge(int before, int reported) {
        int observed = before >= 0 && reported > before ? reported : confirmed + 1;
        updateCounter(observed, -1);
    }

    int count() { return confirmed; }
    boolean complete() { return confirmed >= target; }
    String label() { return confirmed + "/" + target; }

    boolean waitBeforeRecording(long now, boolean pagePlaying, boolean pageEnded,
                                boolean soundPlaying, boolean holdReady, int seconds) {
        if (promptSeenAt < 0) newPrompt(now);
        if (seconds > 0) clipSeconds = seconds;
        if (pageEnded && !pagePlaying) return false;
        if (pagePlaying || soundPlaying) {
            if (soundFirstAt < 0) soundFirstAt = now;
            soundQuietAt = -1;
            heardPlayback = true;
            if (pagePlaying) return true;
            // Android's device-wide media flag can linger. If the page exposes
            // an enabled hold button, ignore the ambiguous flag after the clip window.
            long allowance = clipSeconds > 0 ? clipSeconds * 1000L + 1800 : 7000;
            return !holdReady || now - soundFirstAt < allowance;
        }
        if (soundQuietAt < 0) soundQuietAt = now;
        long fromPrompt = clipSeconds > 0 ? clipSeconds * 1000L + QUIET_MS : 1000;
        // WebViews can omit playback callbacks while still displaying a voice clip.
        return now - promptSeenAt < fromPrompt || heardPlayback && now - soundQuietAt < QUIET_MS;
    }

    static boolean newCaption(String before, int previousCount, String after, int count) {
        String prior = words(before);
        String latest = words(after);
        if (latest.isEmpty()) return false;
        if (count > previousCount || prior.isEmpty()) return true;
        if (latest.equals(prior)) return false;
        return !latest.startsWith(prior + " ") && !prior.startsWith(latest + " ");
    }

    private static String words(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9']+", " ").trim();
    }
}
