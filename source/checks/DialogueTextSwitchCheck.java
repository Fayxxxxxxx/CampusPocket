package dev.campuspocket.app;

final class DialogueTextSwitchCheck {
    private static void check(boolean actual, String message) {
        if (!actual) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        int width = 1000, height = 2000, y = 1000;
        // 实测 1280 宽屏幕上，开关开时轨道为蓝 (62,99,241)，关时为灰 (217,217,217)。
        Boolean on = TrainingVisualControls.dialogueTextSwitchOn(
                (x, py) -> x >= 690 && x <= 760 && py >= 985 && py <= 1015 ? 0x3E63F1 : 0xFFFFFF,
                width, height, y);
        check(Boolean.TRUE.equals(on), "Blue track must read as text display ON");
        Boolean off = TrainingVisualControls.dialogueTextSwitchOn(
                (x, py) -> x >= 790 && x <= 860 && py >= 985 && py <= 1015 ? 0xD9D9D9 : 0xFFFFFF,
                width, height, y);
        check(Boolean.FALSE.equals(off), "Gray track must read as text display OFF");
        Boolean unknown = TrainingVisualControls.dialogueTextSwitchOn(
                (x, py) -> 0xFFFFFF, width, height, y);
        check(unknown == null, "Unrecognizable pixels must stay unknown (do not toggle blindly)");
        check(TrainingPage.semanticDescription("操作引导"),
                "Overlay image content description must be surfaced to the page model");
        System.out.println("Passed 4 dialogue text switch and overlay description checks");
    }
}
