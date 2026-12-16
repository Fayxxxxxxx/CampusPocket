package dev.campuspocket.app;

public final class TrainingWaveDurationCheck {
    public static void main(String[] args) {
        check(TrainingWave.implausiblyShort("We could meet after class.", 790), "truncated sentence");
        check(!TrainingWave.implausiblyShort("We could meet after class.", 1650), "normal sentence");
        check(!TrainingWave.implausiblyShort("Tomorrow.", 790), "single word");
        check(!TrainingWave.implausiblyShort("I can’t come today.", 760), "contraction and short phrase");
        check(TrainingWave.implausiblyShort("I'd like to go with you.", 790), "truncated sentence with contraction");
        check(TrainingWave.implausiblyLong("smartwatch earbuds", 30000), "spelled-out words are too long");
        check(!TrainingWave.implausiblyLong("smartwatch earbuds", 2500), "normal short phrase");
        check(!TrainingWave.implausiblyLong("One", 5000), "single word is not rejected by length");
        System.out.println("TrainingWaveDurationCheck PASS (8 checks)");
    }

    private static void check(boolean condition, String scenario) {
        if (!condition) throw new AssertionError(scenario);
    }
}
