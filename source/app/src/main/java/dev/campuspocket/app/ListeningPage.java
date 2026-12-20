package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * U听力（自适应训练）页面识别。
 * 只解析当前屏幕可见文字，不修改任何状态；由 ListeningTraining 决定下一步动作。
 */
final class ListeningPage {
    enum Kind { HOME, GUIDE, PRE, WHILE, POST, SPOT, REPORT, OTHER }

    static final class Option {
        final String letter, text;
        final PageModel.Line line;

        Option(String letter, String text, PageModel.Line line) {
            this.letter = letter;
            this.text = text;
            this.line = line;
        }
    }

    final Kind kind;
    /** 空串表示未识别；WORD / MEANING / FOLLOW 表示 Pre-listening 的三种题型。 */
    final String task;
    final String target;
    final String sentence;
    final List<Option> options = new ArrayList<>();
    final PageModel.Line next, enterWhile, enterPost, enterSpot, play, follow, guide, done, back;
    final boolean playing, bottom;
    final String identity;

    private ListeningPage(Kind kind, String task, String target, String sentence,
                          PageModel.Line next, PageModel.Line enterWhile, PageModel.Line enterPost,
                          PageModel.Line enterSpot, PageModel.Line play, PageModel.Line follow,
                          PageModel.Line guide, PageModel.Line done, PageModel.Line back,
                          boolean playing, boolean bottom, String identity) {
        this.kind = kind;
        this.task = task;
        this.target = target;
        this.sentence = sentence;
        this.next = next;
        this.enterWhile = enterWhile;
        this.enterPost = enterPost;
        this.enterSpot = enterSpot;
        this.play = play;
        this.follow = follow;
        this.guide = guide;
        this.done = done;
        this.back = back;
        this.playing = playing;
        this.bottom = bottom;
        this.identity = identity;
    }

    static ListeningPage read(List<PageModel.Line> raw) {
        List<PageModel.Line> lines = new ArrayList<>();
        if (raw != null) {
            for (PageModel.Line line : raw) {
                if (line != null && line.text != null && !line.text.trim().isEmpty()) lines.add(line);
            }
        }
        StringBuilder joined = new StringBuilder();
        for (PageModel.Line line : lines) joined.append(line.text).append('\n');
        String text = joined.toString();
        String compact = compact(text);

        Kind kind = Kind.OTHER;
        if (has(compact, "听力训练闯关开始啦") || has(compact, "视听训练闯关开始啦")
                || has(compact, "进入Pre-listening") || has(compact, "进入Pre-watching")) kind = Kind.GUIDE;
        else if (has(compact, "训练报告") || has(compact, "继续下轮训练")) kind = Kind.REPORT;
        else if (has(compact, "点击文中句子") || has(compact, "完成本次训练")) kind = Kind.SPOT;
        // 阶段标题与跳转按钮同时可见。先按完整标题识别，排除按钮中的目标阶段。
        else if (findExact(lines,"While-listening") != null || findExact(lines,"While-watching") != null) kind = Kind.WHILE;
        else if (findExact(lines,"Pre-listening") != null || findExact(lines,"Pre-watching") != null) kind = Kind.PRE;
        else if (findExact(lines,"Post-listening") != null || findExact(lines,"Post-watching") != null) kind = Kind.POST;
        else if (has(compact,"进入Post-listening") || has(compact,"进入Post-watching")) kind = Kind.WHILE;
        else if (has(compact,"进入While-listening") || has(compact,"进入While-watching")) kind = Kind.PRE;
        else if (has(compact, "Post-listening") || has(compact, "Post-watching")) kind = Kind.POST;
        else if (has(compact, "While-listening") || has(compact, "While-watching")) kind = Kind.WHILE;
        else if (has(compact, "Pre-listening") || has(compact, "Pre-watching")) kind = Kind.PRE;
        else if (has(compact, "进入定位精听") || has(compact, "下一个错题")) kind = Kind.POST;
        else if (has(compact, "听力技巧") && has(compact, "单词本") && has(compact, "自适应训练")) kind = Kind.HOME;

        String task = "";
        int titleIndex = -1;
        if (kind == Kind.PRE) {
            if (has(compact, "Pre-watching") && has(compact, "点击跟读")) {
                task = "DRILL";
            } else if (has(compact, "跟读单词或短语")) {
                task = "FOLLOW";
                titleIndex = indexContaining(lines, "跟读单词或短语");
            } else if (has(compact, "选出加粗单词或短语的释义")) {
                task = "MEANING";
                titleIndex = indexContaining(lines, "选出加粗单词或短语的释义");
            } else if (has(compact, "听句子，选出听到的单词或短语")) {
                task = "WORD";
                titleIndex = indexContaining(lines, "听句子，选出听到的单词或短语");
            }
        }

        List<Option> options = new ArrayList<>();
        int sentenceEnd = lines.size();
        if (titleIndex >= 0 && !task.isEmpty() && !"FOLLOW".equals(task)) {
            char expected = 'A';
            for (int i = titleIndex + 1; i < lines.size(); i++) {
                String t = lines.get(i).text.trim();
                if (t.length() == 1 && t.charAt(0) == expected && i + 1 < lines.size()) {
                    String optionText = lines.get(i + 1).text.trim();
                    options.add(new Option(String.valueOf(expected), optionText, lines.get(i + 1)));
                    if (sentenceEnd == lines.size()) sentenceEnd = i;
                    expected++;
                    i++;
                    if (expected > 'H') break;
                }
            }
        }

        String target = "";
        if ("DRILL".equals(task)) {
            int labelIndex = -1;
            for (int i = 0; i < lines.size(); i++) {
                if (compact(lines.get(i).text).equals(compact("点击跟读"))) {
                    labelIndex = i;
                    break;
                }
            }
            if (labelIndex >= 0) {
                for (int i = labelIndex - 1; i >= 0; i--) {
                    String t = lines.get(i).text.trim();
                    if (t.isEmpty() || t.length() > 80) continue;
                    if (!t.matches(".*[A-Za-z].*") || t.matches(".*[\\u4e00-\\u9fff].*")) continue;
                    String lower = t.toLowerCase(Locale.ROOT).replace(".", "").trim();
                    if (lower.length() < 3) continue;
                    if (lower.equals("adj") || lower.equals("adv") || lower.equals("prep")
                            || lower.equals("conj") || lower.equals("pron") || lower.equals("num")
                            || lower.equals("int") || lower.equals("pre") || lower.equals("while")
                            || lower.equals("post") || lower.equals("pre-watching")
                            || lower.equals("while-watching") || lower.equals("post-watching")) continue;
                    target = t;
                    break;
                }
            }
        } else if ("FOLLOW".equals(task) && titleIndex >= 0) {
            for (int i = titleIndex + 1; i < lines.size(); i++) {
                String t = lines.get(i).text.trim();
                if (t.isEmpty() || compact(t).equals("点击跟读")) continue;
                if (t.length() > 80) continue;
                if (t.matches(".*[A-Za-z].*") && !t.matches(".*[\\u4e00-\\u9fff].*")) {
                    target = t;
                    break;
                }
            }
        }

        String sentence = "";
        if ("MEANING".equals(task) && titleIndex >= 0) {
            StringBuilder sb = new StringBuilder();
            String previous = null;
            for (int i = titleIndex + 1; i < Math.min(sentenceEnd, lines.size()); i++) {
                String t = lines.get(i).text;
                if (t == null) continue;
                String clean = t.trim();
                if (clean.isEmpty() || clean.equals(previous)) continue;
                sb.append(t);
                previous = clean;
            }
            sentence = sb.toString().trim();
        }

        PageModel.Line next = findExact(lines, "下一题");
        PageModel.Line enterWhile = findExact(lines, "进入While-listening");
        if (enterWhile == null) enterWhile = findExact(lines, "进入While-watching");
        PageModel.Line enterPost = findExact(lines, "进入Post-listening");
        if (enterPost == null) enterPost = findExact(lines, "进入Post-watching");
        PageModel.Line enterSpot = findExact(lines, "进入定位精听");
        PageModel.Line play = findExact(lines, "点击播放");
        PageModel.Line follow = findExact(lines, "点击跟读");
        PageModel.Line guide = findExact(lines, "进入Pre-listening");
        if (guide == null) guide = findExact(lines, "进入Pre-watching");
        PageModel.Line done = findExact(lines, "完成本次训练");
        PageModel.Line back = findExact(lines, "返回");
        boolean playing = has(compact, "点击暂停");
        boolean bottom = has(compact, "没有更多了");

        ListeningPage page = new ListeningPage(kind, task, target, sentence,
                next, enterWhile, enterPost, enterSpot, play, follow, guide, done, back,
                playing, bottom, text);
        page.options.addAll(options);
        return page;
    }

    private static String compact(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static boolean has(String compact, String needle) {
        return compact.contains(compact(needle));
    }

    private static int indexContaining(List<PageModel.Line> lines, String needle) {
        String key = compact(needle);
        for (int i = 0; i < lines.size(); i++) {
            if (compact(lines.get(i).text).contains(key)) return i;
        }
        return -1;
    }

    private static PageModel.Line findExact(List<PageModel.Line> lines, String label) {
        String key = compact(label);
        PageModel.Line fallback = null;
        for (PageModel.Line line : lines) {
            if (!compact(line.text).equals(key)) continue;
            if (fallback == null) fallback = line;
            if (line.bounds != null) return line;
        }
        return fallback;
    }
}
