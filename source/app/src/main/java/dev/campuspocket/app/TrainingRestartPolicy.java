package dev.campuspocket.app;

/** 自动续跑熔断：只按是否产生已验证进展累计，不按单次运行时长清零。 */
final class TrainingRestartPolicy {
    static final int NO_PROGRESS_LIMIT = 4;
    private static final long BASE_DELAY_MS = 4000L;
    private static final long MAX_DELAY_MS = 60000L;
    private int noProgressFailures;

    void reset() { noProgressFailures = 0; }

    /** 返回 true 表示允许自动续跑；连续无进展达到上限时返回 false，请调用方暂停并展开面板。 */
    boolean allowAutoRestart(boolean progressed) {
        if (progressed) {
            noProgressFailures = 0;
            return true;
        }
        noProgressFailures++;
        return noProgressFailures < NO_PROGRESS_LIMIT;
    }

    /** 失败后的等待时间：无进展次数越多退避越长，上限 60 秒。 */
    long delayMs() {
        if (noProgressFailures <= 0) return BASE_DELAY_MS;
        int shift = Math.min(noProgressFailures - 1, 4);
        return Math.min(MAX_DELAY_MS, BASE_DELAY_MS << shift);
    }

    int noProgressFailures() { return noProgressFailures; }
    boolean exhausted() { return noProgressFailures >= NO_PROGRESS_LIMIT; }
}
