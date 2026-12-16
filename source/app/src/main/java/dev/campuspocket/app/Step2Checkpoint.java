package dev.campuspocket.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Only budgets, never grades or completion flags. Interrupted dispatches remain uncertain. */
final class Step2Checkpoint {
    interface Backend {
        int readBudget(String id);
        boolean writeBudget(String id, int value);
        boolean removeBudgets(java.util.List<String> ids);
    }
    private final Backend backend;
    private final String scope;
    private String id;
    private int used;
    private boolean pending;

    Step2Checkpoint(Backend backend, String scope) { this.backend=backend; this.scope=scope; }

    boolean select(String prefix) {
        id = digest(scope + "\n" + prefix);
        int saved = backend.readBudget(id);
        pending = saved < 0;
        used = Math.abs(saved);
        return !pending && used < Step2RetryGuard.MAX_RECORD_ATTEMPTS;
    }
    boolean reserve() {
        if (pending || id == null || used >= Step2RetryGuard.MAX_RECORD_ATTEMPTS
                || !backend.writeBudget(id,-(used+1))) return false;
        pending=true;
        return true;
    }
    boolean settle(boolean recorded) {
        if (!pending) return false;
        int value = used + (recorded ? 1 : 0);
        if (!backend.writeBudget(id,value)) return false;
        used=value;
        pending=false;
        return true;
    }
    int used() { return used; }
    /** 是否存在上次已派发但尚未结算的录音。 */
    boolean pending() { return pending; }
    /** 自动恢复：保留已用次数只清除未决标记；达到三次上限或写入失败时保持原状。 */
    boolean resolvePending() {
        if (!pending || id == null || used >= Step2RetryGuard.MAX_RECORD_ATTEMPTS) return false;
        if (!backend.writeBudget(id, used)) return false;
        pending = false;
        return true;
    }
    boolean clear(java.util.List<String> prefixes) {
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (String prefix : prefixes) ids.add(digest(scope + "\n" + prefix));
        return backend.removeBudgets(ids);
    }

    static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(Integer.toHexString(256+(b & 255)).substring(1));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
