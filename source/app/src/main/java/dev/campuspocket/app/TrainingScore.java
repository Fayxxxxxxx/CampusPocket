package dev.campuspocket.app;

import java.util.HashMap;
import java.util.Map;

final class TrainingScore {
    static final int DEFAULT_MINIMUM = 85;
    static final int DEFAULT_STEP2 = 80;
    private final int minimum, step2;
    private final Map<String, Integer> attempts = new HashMap<>();

    TrainingScore(int minimum) { this(minimum, DEFAULT_STEP2); }

    TrainingScore(int minimum, int step2) {
        this.minimum = minimum;
        this.step2 = Math.max(0, Math.min(100, step2));
    }

    boolean meets(String score) { return percentage(score) >= minimum; }

    boolean below(String score) {
        double value = percentage(score);
        return value >= 0 && value < minimum;
    }

    void observeExisting(String key, String score) {
        if (percentage(score) >= 0) attempts.putIfAbsent(key, 1);
    }

    boolean complete(String key, String score) {
        return meets(score) || attempts.getOrDefault(key, 0) >= 2;
    }

    boolean step2Pass(String score) { return percentage(score) >= step2; }
    boolean belowStep2(String score) {
        double value = percentage(score);
        return value >= 0 && value < step2;
    }
    void clearSection(String prefix) { attempts.keySet().removeIf(k -> k.startsWith(prefix)); }
    /** 新一轮开始时清空全部尝试次数，避免上一轮同题尝试次数让新一轮直接通过。 */
    void clearAll() { attempts.clear(); }
    int attempts(String key) { return attempts.getOrDefault(key, 0); }

    int record(String key) { return attempts.merge(key, 1, Integer::sum); }

    static double percentage(String score) {
        if (score == null || !score.matches("\\d{1,3}(?:\\.\\d+)?(?:\\s*/\\s*\\d{1,3})?")) return -1;
        String[] parts = score.split("/");
        double points = Double.parseDouble(parts[0].trim());
        double total = parts.length == 1 ? 100 : Double.parseDouble(parts[1].trim());
        return total <= 0 || points > total ? -1 : 100 * points / total;
    }
}
