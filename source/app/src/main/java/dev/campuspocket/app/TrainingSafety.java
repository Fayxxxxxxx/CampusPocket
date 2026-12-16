package dev.campuspocket.app;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Main-thread confined safety gate. Clock is injected by the caller for replay tests. */
final class TrainingSafety {
    static final long SESSION_LIMIT_MS = 60 * 60 * 1000L;
    static final long NO_PROGRESS_MS = 360_000L;
    static final int ACTION_LIMIT = 600, MODEL_LIMIT = 120, VISION_LIMIT = 48;
    private static final int REPEAT_LIMIT = 8;
    private long session = 1, pageEpoch, phaseEpoch, actionEpoch;
    private long startedAt, phaseAt, progressAt, busyUntil;
    private boolean running;
    private String page = "", phase = "";
    private int actions, models, visions;
    private final Map<String,Integer> attempts = new HashMap<>();
    private final Set<String> progress = new HashSet<>();

    static final class Ticket {
        final long session, page, phase, action, expiresAt;
        Ticket(long s, long p, long f, long a, long expires) {
            session=s; page=p; phase=f; action=a; expiresAt=expires;
        }
    }

    void start(long now, String initialPhase) {
        if (running) throw new IllegalStateException("already running");
        session++;
        pageEpoch++; phaseEpoch++; actionEpoch++;
        page = ""; phase = initialPhase;
        startedAt = phaseAt = progressAt = now;
        actions = models = visions = 0;
        busyUntil = 0;
        attempts.clear(); progress.clear();
        running = true;
    }
    void stop() { running=false; session++; actionEpoch++; }
    void enter(String next, long now) {
        if (!running || phase.equals(next)) return;
        phase = next; phaseAt = now; phaseEpoch++;
    }
    void observe(String key) {
        if (!running || key.equals(page)) return;
        page = key; pageEpoch++;
    }
    /** Record a previously unseen business milestone; A/B oscillation cannot renew the timer. */
    void progress(String key, long now) {
        if (running && key != null && !key.isEmpty() && progress.add(key)) progressAt=now;
    }
    long phaseAge(long now) { return Math.max(0, now-phaseAt); }
    static long phaseLimit(String name) {
        switch(name) {
            case "ROUTE": return 35_000;
            case "NAVIGATING": return 35_000;
            case "OPENING_CARD": case "SCROLLING": return 9_000;
            case "WAIT_NETWORK": return 45_000;
            case "GENERATING_REPLY": case "PREPARING_AUDIO": return 155_000;
            case "AUDIO_READY": return 50_000;
            case "WAIT_RECORD": return 125_000;
            case "SPEAKING": return 180_000;
            case "RECOVER_AUDIO": return 9_000;
            case "WAIT_STOP": return 15_000;
            case "WAIT_RESULT": return 95_000;
            default: return 35_000;
        }
    }
    String expired(long now) {
        if (!running) return "terminal";
        if (now-startedAt >= SESSION_LIMIT_MS) return "session_deadline";
        if (now-progressAt >= NO_PROGRESS_MS) return "no_verified_progress";
        if (phaseAge(now) >= phaseLimit(phase)) return "phase_deadline:" + phase;
        if (actions >= ACTION_LIMIT) return "action_budget";
        return null;
    }
    Ticket ticket(long now, long ttl) {
        return new Ticket(session, pageEpoch, phaseEpoch, actionEpoch, now+ttl);
    }
    boolean current(Ticket t, long now) {
        return running && t != null && t.session==session && t.page==pageEpoch
                && t.phase==phaseEpoch && t.action==actionEpoch && now<=t.expiresAt
                && expired(now)==null;
    }
    boolean takeAction(String semanticKey, long now, long quietMs, boolean owned) {
        if (expired(now)!=null || owned || now<busyUntil) return false;
        int count=attempts.getOrDefault(semanticKey,0);
        if (count>=REPEAT_LIMIT) return false;
        attempts.put(semanticKey,count+1);
        actions++; actionEpoch++;
        busyUntil=now+Math.max(0,quietMs);
        return true;
    }
    boolean takeModel(long now) {
        if (expired(now)!=null || models>=MODEL_LIMIT) return false;
        models++; return true;
    }
    boolean takeVision(long now) {
        if (expired(now)!=null || visions>=VISION_LIMIT) return false;
        visions++; return true;
    }
    String summary() {
        return "session="+session+"|pageEpoch="+pageEpoch+"|phaseEpoch="+phaseEpoch
                +"|actionEpoch="+actionEpoch+"|actions="+actions+"|model="+models+"|vision="+visions;
    }
}
