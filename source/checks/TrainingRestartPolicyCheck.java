package dev.campuspocket.app;

/** 自动续跑熔断计数和退避的离线检查。 */
public final class TrainingRestartPolicyCheck {
    private static int passed;

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        passed++;
    }

    public static void main(String[] args) {
        TrainingRestartPolicy p = new TrainingRestartPolicy();
        check(p.delayMs() == 4000L, "默认退避应为 4 秒");
        check(p.allowAutoRestart(false), "第 1 次无进展仍应允许");
        check(p.noProgressFailures() == 1, "第 1 次计数应为 1");
        check(p.delayMs() == 4000L, "第 1 次退避应为 4 秒");
        check(p.allowAutoRestart(false), "第 2 次无进展仍应允许");
        check(p.delayMs() == 8000L, "第 2 次退避应为 8 秒");
        check(p.allowAutoRestart(false), "第 3 次无进展仍应允许");
        check(p.delayMs() == 16000L, "第 3 次退避应为 16 秒");
        check(!p.allowAutoRestart(false), "第 4 次无进展应熔断");
        check(p.noProgressFailures() == 4 && p.exhausted(), "第 4 次后应标记熔断");

        p.reset();
        check(p.noProgressFailures() == 0, "重置应清空失败计数");
        check(p.allowAutoRestart(true), "有进展应允许自动续跑");
        p.allowAutoRestart(false);
        p.allowAutoRestart(false);
        check(p.allowAutoRestart(true), "出现进展后连续失败应重新计数");
        check(p.noProgressFailures() == 0 && !p.exhausted(), "进展后不应保留熔断");
        System.out.println("Passed " + passed + " restart policy checks");
    }
}
