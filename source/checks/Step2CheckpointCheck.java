package dev.campuspocket.app;

/** Step2 未决录音自动恢复的预算规则：在途一次按已用一次计，不越过三次上限。 */
public final class Step2CheckpointCheck {
    private static int passed;

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        passed++;
    }

    public static void main(String[] args) {
        java.util.Map<String, Integer> data = new java.util.HashMap<>();
        final boolean[] failWrite = {false};
        Step2Checkpoint.Backend backend = new Step2Checkpoint.Backend() {
            @Override public int readBudget(String id) { return data.getOrDefault(id, 0); }
            @Override public boolean writeBudget(String id, int value) {
                if (failWrite[0]) return false;
                data.put(id, value);
                return true;
            }
            @Override public boolean removeBudgets(java.util.List<String> ids) {
                for (String id : ids) data.remove(id);
                return true;
            }
        };

        Step2Checkpoint first = new Step2Checkpoint(backend, "scope");
        check(first.select("5|A"), "首次选择必须成功");
        check(!first.pending(), "没有在途录音时不应未决");
        check(first.reserve(), "空闲且未达上限时应能占用一次录音");

        Step2Checkpoint restarted = new Step2Checkpoint(backend, "scope");
        check(!restarted.select("5|A"), "未结算的在途录音应阻止直接续录");
        check(restarted.pending(), "应读到未决标记");
        check(restarted.used() == 1, "在途一次应计为已用一次");
        check(!restarted.reserve(), "未决时不得再次占用");
        failWrite[0] = true;
        check(!restarted.resolvePending(), "写回失败时不能清除未决标记");
        check(restarted.pending() && !restarted.select("5|A"), "写回失败后仍应保持未决");
        failWrite[0] = false;
        check(restarted.resolvePending(), "页面静止且未到上限时应能自动恢复");
        check(!restarted.pending(), "自动恢复后应清除未决标记");
        check(restarted.select("5|A"), "自动恢复后应能重新选择当前句");
        check(restarted.used() == 1, "自动恢复不得重置已用次数");
        check(restarted.reserve(), "已用一次时仍可新增一次录音");
        check(restarted.settle(true), "正常结算当前录音");
        check(restarted.used() == 2, "结算后在途一次应计入已用");
        check(restarted.select("5|A") && restarted.reserve(), "第三次录音仍可占用");

        Step2Checkpoint capped = new Step2Checkpoint(backend, "scope");
        check(!capped.select("5|A"), "第三次在途录音未结算时不得继续");
        check(capped.pending() && capped.used() == Step2RetryGuard.MAX_RECORD_ATTEMPTS,
                "第三次在途录音也应计入上限");
        check(!capped.resolvePending(), "达到三次上限后不得自动恢复");
        check(!capped.select("5|A"), "达到上限后应继续阻断");
        check(!capped.reserve(), "达到上限后不得再占用录音");
        System.out.println("Passed " + passed + " Step2 checkpoint checks");
    }
}
