package dev.campuspocket.app;

import java.util.HashMap;
import java.util.Map;

/** Bounded lifecycle of a single follow-card take. No Android dependencies. */
final class Step2RetryGuard {
    static final int MAX_OPEN_ATTEMPTS = 3;
    static final int MAX_RECORD_ATTEMPTS = 3;
    private static final class Card {
        int opens, takes;
        boolean inFlight, recording;
    }
    private final Map<String, Card> cards = new HashMap<>();
    private Card card(String key) { return cards.computeIfAbsent(key, k -> new Card()); }

    boolean mayOpen(String key) {
        Card c = card(key);
        return !c.inFlight && c.opens < MAX_OPEN_ATTEMPTS;
    }
    boolean opening(String key) {
        if (!mayOpen(key)) return false;
        card(key).opens++;
        return true;
    }
    boolean begin(String key) {
        Card c = card(key);
        if (c.inFlight || c.takes >= MAX_RECORD_ATTEMPTS) return false;
        c.takes++;
        c.inFlight = true;
        c.recording = false;
        return true;
    }
    void recording(String key) {
        Card c = card(key);
        if (c.inFlight) c.recording = true;
    }
    boolean confirmsResult(String key) {
        Card c = card(key);
        if (!c.inFlight || !c.recording) return false;
        c.inFlight = false;
        c.recording = false;
        // Only a confirmed new take permits a new opening cycle.
        c.opens = 0;
        return true;
    }
    // 只在尚未开麦且页面已经给出达标分时撤销预留，不消耗一次真实录音。
    void withdrawBeforeRecording(String key) {
        Card c = card(key);
        if (!c.inFlight || c.recording) return;
        c.inFlight = false;
        c.takes--;
    }
    boolean inFlight(String key) { return card(key).inFlight; }
    boolean mayTake(String key) { return !card(key).inFlight && card(key).takes < MAX_RECORD_ATTEMPTS; }
    void reset() { cards.clear(); }
}
