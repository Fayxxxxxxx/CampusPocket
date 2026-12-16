package dev.campuspocket.app;
class TrainingModel {
    static final int DIALOGUE_WORDS = 18, FREE_WORDS = 60;
    static String input;
    static java.util.function.Function<String, String> dialogueAnswer = text -> null;
    static String speak(Store.Config config, boolean dialogue, String input, int words, java.util.function.Consumer<String> retry) { return speak(config, dialogue, input, words); }
    static String speak(Store.Config config, boolean dialogue, String input, int words) {
        TrainingModel.input = input;
        String planned = dialogue ? dialogueAnswer.apply(input) : null;
        if (planned != null) return planned;
        return "I think we should go to the science museum because we can learn together and try the exhibits.";
    }
    static String cloze(Store.Config config, TrainingPage page, String example) { return "Example"; }
    static String cloze(Store.Config config, TrainingPage page, String example, java.util.function.Consumer<String> retry) { return cloze(config, page, example); }
    static String repeatSentenceInput;
    static String repeatSentence(Store.Config config, TrainingPage page) {
        repeatSentenceInput = page.task;
        String prefix = page.task.replaceAll("\\s*[(（][^()（）]*[\\u4e00-\\u9fff][^()（）]*[)）].*$", "").trim();
        return prefix.isEmpty() ? "This is a complete repeat sentence." : prefix + " the conversation usually gets worse.";
    }
    static String repeatSentence(Store.Config config, TrainingPage page, java.util.function.Consumer<String> retry) {
        return repeatSentence(config, page);
    }
    static String repeatSentenceHintsInput, repeatSentenceHintsPassage;
    static String repeatSentenceHints(Store.Config config, TrainingPage page, String passage, java.util.function.Consumer<String> retry) {
        repeatSentenceHintsInput = page.hintWords;
        repeatSentenceHintsPassage = passage;
        for (String line : passage.split("\\n")) {
            if (!line.trim().isEmpty()) return line.trim();
        }
        return "This is a complete repeat sentence.";
    }
}
