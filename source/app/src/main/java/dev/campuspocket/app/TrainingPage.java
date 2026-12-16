package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TrainingPage {
    enum Kind { HOME, MENU, STEP_1, STEP_2, STEP_3, INSTRUCTIONS, CHAT_INTRO, CHAT, FREE, REPORT, UNKNOWN }

    static final String[] SECTIONS = {"范例学习", "AI口语对话", "自由表达"};
    private static final String HOLD = "^(?:按钮)?(?:按住|长按)(?:说话|发言|回答|录音|开始说话)(?:按钮)?$";
    private static final String HELD = "^松开(?:即|可|即可|后)?(?:发送|结束|完成|提交)(?:[，,、:：\\s]*(?:手指)?(?:向上滑动|上滑)取消)?[。…]*$";
    private static final Pattern INSTRUCTIONS = Pattern.compile("(?:^|\\n)(?:考前|题前|练习|训练|作答|录音|对话|口语练习|开始前)"
            + "(?:提示|须知|说明|准备)(?:$|[。！:：\\s])");

    static final String[] STOP_LABELS = {
            "停止录音", "结束录音", "停止录制", "结束录制", "完成录音", "点击停止录音",
            "点击结束录音", "停止并提交", "结束并提交"
    };
    private static final String RECORDING_HINT = "(?:录音中|正在录音|录制中|正在录制)(?:[，,：:\\s]*点击提交)?[….。]*";

    static final Pattern BLANK = Pattern.compile("_{2,}|[＿﹍]{2,}");
    // 只认明确的限时语境；"for 2 minutes" 这类句子里的时长不算录音限时。
    private static final Pattern LIMIT = Pattern.compile("(?i)(?:录音|作答|朗读|发言)[^\\n。]{0,8}(?:限时|时长|不超过|不得超过)\\s*(\\d{1,3})\\s*(分钟|秒|minutes?|seconds?)|(?:限时|请在)\\s*(\\d{1,3})\\s*秒");
    private static final Pattern RECORDING_LIMIT = Pattern.compile("(?i)(?:录音限时|作答限时|朗读限时|录音时限|最长录音(?:时长|时间)?|recording time limit|recording limit)\\s*[:：]?\\s*(\\d{1,3})\\s*(分钟|秒|minutes?|seconds?)");
    private static final String GRADE = "\\d{1,3}(?:\\.\\d+)?(?:\\s*/\\s*\\d{1,3})?";
    private static final Pattern GRADE_WITH_UNIT = Pattern.compile("^\\s*(" + GRADE + ")\\s*分\\s*$");
    private static final Pattern OVERALL_GRADE = Pattern.compile("(?i)(?:总分|总成绩|综合(?:得分|评分)|overall score|total score)\\s*[:：]?\\s*(" + GRADE + ")(?![\\d.])\\s*分?");
    private static final Pattern ROW_GRADE = Pattern.compile("(?i)(?:得分|评分|成绩)\\s*[:：]?\\s*(" + GRADE + ")(?![\\d.])|(" + GRADE + ")\\s*分");
    private static final Pattern CLIP = Pattern.compile("^(\\d{1,3})\\s*['′’″\"]$");
    private static final Pattern ENGLISH = Pattern.compile("^[A-Za-z].*[A-Za-z]{2,}.*", Pattern.DOTALL);
    private static final Pattern SINGLE_WORD_REPLY = Pattern.compile("^[A-Za-z]{2,20}[.!?…]$");
    private static final USpeakingEngine ENGINE = new USpeakingEngine();

    final List<PageModel.Line> lines;
    final USpeakingEngine.Snapshot state;
    final Kind kind;
    final String task, bank, latestReply;
    final int speechLimit, clipDuration, replyCount, sentVoiceCount;
    final SpeakingCards cards;
    final boolean taskCard;
    /** Step 3 新题型「听录音复述句子」：中文提示折叠在「（点击查看中文翻译）」里，需要先点开。 */
    final boolean repeatSentence;
    /** Step 3 新题型变体：没有中文翻译，只有英文提示词（听录音复述句子，可参考提示词作答）。 */
    final boolean repeatHints;
    final String hintWords;
    /** AI 对话末尾是一条只有时长、没有文字的语音气泡：U校园「文本显示」关闭时的典型页面。 */
    final boolean aiVoiceOnly;

    TrainingPage(CoursePage page, List<PageModel.Line> lines) {
        this(page, lines, false);
    }

    TrainingPage(CoursePage page, List<PageModel.Line> lines, boolean retainFollow) {
        this.lines = lines;
        state = ENGINE.read(page, lines, true, "", null, "", 0, false, retainFollow);
        // 任务卡识别不能只靠"阅读任务卡"标题：真机上标题常不在无障碍文本里，
        // 页面只剩英文题目 + 下一步按钮，导致"页面待识别"卡死在开局。
        taskCard = matches("(?s).*阅读[\\s\\u3000]*任务卡.*")
                || state.step < 0 && state.turns < 0 && holdControl() == null && nextButton() != null
                && lines.stream().anyMatch(line -> {
                    String text = line.text.toLowerCase(Locale.ROOT);
                    return text.contains("following points") || text.contains("talk with")
                            || text.contains("conversation") || text.contains("your friend")
                            || text.contains("hobby");
                });
        SpeakingCards parsed = page.page.reading == null ? null : page.page.reading.cards;
        cards = parsed == null && state.step == 2 && state.screen == USpeakingEngine.Screen.EXAMPLE
                ? SpeakingCards.read(lines, true) : parsed;
        if (state.protectedPage) kind = Kind.UNKNOWN;
        else if (taskCard || tutorialVisible() || instructionsVisible()) kind = Kind.INSTRUCTIONS;
        else if (adaptiveHeading() != null && (matches("(?i)^u\\s*口语(?:\\s*vip)?$")
                || historyHeading() != null && matches(".*(?:当前级别|训练计划|语音专项).*"))) kind = Kind.HOME;
        else if (state.step < 0 && state.turns < 0 && menuEntry("范例学习") != null
                && menuEntry("AI口语对话") != null && menuEntry("自由表达") != null) kind = Kind.MENU;
        else if (matches(".*(?:评价报告|评测报告|训练报告|测评报告|训练已完成|本次训练已完成).*")
                || matches("^(?:范例学习|自由表达|AI\\s*口语对话)(?:报告|结果)$")
                || has("作答分析") && has("继续下一节") || looksLikeFreeReport()) kind = Kind.REPORT;
        else if (state.screen == USpeakingEngine.Screen.EXAMPLE && state.step == 1) kind = Kind.STEP_1;
        else if (state.screen == USpeakingEngine.Screen.EXAMPLE && state.step == 2) kind = Kind.STEP_2;
        else if (state.screen == USpeakingEngine.Screen.EXAMPLE && state.step == 3) kind = Kind.STEP_3;
        else if (has("开始对话练习")) kind = Kind.CHAT_INTRO;
        else if ((state.screen == USpeakingEngine.Screen.DIALOGUE || hasVisible("AI口语对话") || state.turns >= 0)
                && (state.turns >= 0 || holdControl() != null || structuredLabel(HELD) != null)) kind = Kind.CHAT;
        else if (state.screen == USpeakingEngine.Screen.FREE_SPEECH) kind = Kind.FREE;
        // 兜底识别：真机 WebView 会把"第 1/3 题"拆成多个节点、并把录音按钮标成禁用，
        // 所以这里用"包含禁用节点"的方式判断：有录音按钮 + 范例学习/听音频 即视为填空页。
        else if ((hasVisible("点击录音") || hasVisible("开始录音") || hasVisible("点击按钮录音"))
                && (state.question > 0 || lines.stream().anyMatch(line -> BLANK.matcher(line.text).find())
                    || matches(".*(?:中文译成英文|中文翻译成英文|中文提示填空).*"))) {
            kind = Kind.STEP_3;
        }
        else if (dialogueSettingsVisible()) kind = Kind.CHAT;
        else kind = Kind.UNKNOWN;
        repeatSentence = kind == Kind.STEP_3
                && matches("(?s).*(?:复述句子|查看中文翻译|中文翻译提示).*");

        String foundTask = "", foundBank = "", reply = "";
        int seconds = 0, replies = 0, sentVoices = 0;
        PageModel.Line previousOutgoing = null;
        PageModel.Line clip = null;
        PageModel.Line holdLabel = kind == Kind.CHAT ? holdControl() : null;
        if (kind == Kind.CHAT && holdLabel == null) holdLabel = structuredLabel(HELD);
        PageModel.Line lastBubble = null;
        int visibleWidth = kind == Kind.CHAT ? lines.stream().filter(line -> line.bounds != null)
                .mapToInt(line -> line.bounds.right).max().orElse(0) : 0;
        int replyLeftLimit = holdLabel != null ? holdLabel.bounds.left + (int) ((holdLabel.bounds.right - holdLabel.bounds.left) * .40)
                : visibleWidth * 38 / 100;
        if (kind == Kind.STEP_3 || kind == Kind.FREE || kind == Kind.STEP_1 || kind == Kind.CHAT || taskCard) {
            for (PageModel.Line line : lines) {
                if (line.edit || line.bounds == null) continue;
                if (kind == Kind.CHAT) {
                    Matcher duration = CLIP.matcher(line.text.trim());
                    if (duration.matches()) {
                        if (visibleWidth > 0 && line.bounds.x() >= visibleWidth * 68 / 100) {
                            if (previousOutgoing == null || !sameControl(previousOutgoing, line)) sentVoices++;
                            previousOutgoing = line;
                            lastBubble = clip = null;
                        } else clip = line;
                        continue;
                    }
                    boolean afterVoice = clip != null && line.bounds.top >= clip.bounds.y()
                            && Math.abs(clip.bounds.left - line.bounds.left) <= Math.max(32, visibleWidth / 8);
                    boolean sentence = line.text.matches("(?s).*\\s.*") && ENGLISH.matcher(line.text).matches();
                    boolean shortReply = (afterVoice || sameBubble(lastBubble, line) || line.text.endsWith("?"))
                            && SINGLE_WORD_REPLY.matcher(line.text).matches();
                    if ((sentence || shortReply) && line.bounds.left < replyLeftLimit
                            && (holdLabel == null || line.bounds.y() < holdLabel.bounds.top)
                            && !(lastBubble != null && line.text.equals(lastBubble.text) && Math.abs(lastBubble.bounds.y() - line.bounds.y()) <= 3)) {
                        if (clip == null && sameBubble(lastBubble, line)) {
                            reply += " " + line.text;
                        } else {
                            reply = line.text;
                            replies++;
                            seconds = 0;
                        }
                        lastBubble = line;
                        if (afterVoice) {
                            Matcher measured = CLIP.matcher(clip.text.trim());
                            if (measured.matches()) seconds = Integer.parseInt(measured.group(1));
                        }
                        clip = null;
                    }
                    continue;
                }
                boolean repeatLine = repeatSentence && repeatSentenceTask(line.text);
                if ((!ENGLISH.matcher(line.text).matches() && !repeatLine) || line.text.length() > 3500
                        || line.text.matches("(?i)^step\\s*[123]$")) continue;
                if (kind == Kind.STEP_3) {
                    if (repeatLine && foundTask.isEmpty()) foundTask = line.text;
                    else if (BLANK.matcher(line.text).find()) foundTask = line.text;
                    else if (!repeatSentence && foundTask.isEmpty() && line.text.length() > foundBank.length()) foundBank = line.text;
                } else {
                    if (foundTask.length() < 3500) foundTask += (foundTask.isEmpty() ? "" : "\n") + line.text;
                }
            }
        }
        if (kind == Kind.STEP_3 && (foundTask.isEmpty() || !foundTask.matches("(?s).*[A-Za-z]{2,}.*"))) {
            // 选词填空等页面会把题干按片段拆开，下划线空格单独成节点（不以字母开头），
            // 被 ENGLISH 过滤跳过导致题干为空；按文档顺序把空格附近的片段拼回完整题干。
            String rebuilt = clozeTaskFragments(lines);
            if (!rebuilt.isEmpty()) foundTask = rebuilt;
        }
        task = foundTask;
        hintWords = kind == Kind.STEP_3 && repeatSentence && foundTask.isEmpty()
                ? sentenceHints(lines) : "";
        repeatHints = !hintWords.isEmpty();
        bank = foundBank;
        latestReply = reply;
        replyCount = replies;
        sentVoiceCount = sentVoices;
        clipDuration = seconds;
        aiVoiceOnly = kind == Kind.CHAT && clip != null;
        int explicitLimit = explicitRecordingLimit(lines);
        speechLimit = explicitLimit > 0 ? explicitLimit : kind == Kind.FREE ? timeLimit(task) : 0;
    }

    private static boolean sameBubble(PageModel.Line previous, PageModel.Line next) {
        if (previous == null || next.bounds.top < previous.bounds.y()) return false;
        int lineHeight = Math.min(previous.bounds.bottom - previous.bounds.top, next.bounds.bottom - next.bounds.top);
        boolean aligned = Math.abs(previous.bounds.left - next.bounds.left) <= Math.max(4, lineHeight / 5);
        int gap = next.bounds.top - previous.bounds.bottom;
        if (!aligned) return false;
        if (previous.parent >= 0 && previous.parent == next.parent) return gap <= lineHeight / 2;
        // The same caption can be exposed as several sibling runs, each with a separate parent.
        return gap <= lineHeight / 2 && !previous.text.matches("(?s).*[.!?][\"’”]?$");
    }

    private boolean has(String text) { return action(text) != null; }

    /** 包含"禁用/仅可见"节点在内的文本检查（真机 WebView 常用）。 */
    private boolean hasVisible(String text) {
        for (PageModel.Line line : lines) {
            if (line.text.equalsIgnoreCase(text)) return true;
        }
        return false;
    }
    private boolean matches(String re) { return lines.stream().anyMatch(line -> line.text.matches(re)); }

    private PageModel.Line structuredLabel(String pattern) {
        return structuredLabel(pattern, false);
    }

    private PageModel.Line structuredLabel(String pattern, boolean includeDisabled) {
        PageModel.Line chosen = null;
        Pattern label = Pattern.compile(pattern);
        for (PageModel.Line line : lines) {
            if (!line.edit && (line.enabled || includeDisabled) && line.bounds != null && label.matcher(compact(line.text)).matches()) {
                if (chosen != null && !sameControl(chosen, line)) return null;
                if (chosen == null || line.localControl) chosen = line;
            }
        }
        return chosen;
    }

    PageModel.Line adaptiveHeading() { return structuredLabel("自适应训练(?:本周进度.*)?"); }
    PageModel.Line historyHeading() { return structuredLabel("历史训练(?:话题.*)?"); }

    PageModel.Line menuEntry(String name) {
        return structuredLabel(Pattern.quote(compact(name))
                + "(?:(?:查看报告|开始练习|继续练习|开始训练|继续训练|已完成|未完成|未开始|待练习|待测评|未解锁|已锁定|按钮"
                + "|[（(]?(?:得分|评分|成绩)?[:：]?" + GRADE + "分[）)]?))*[›>»]?", true);
    }

    PageModel.Line holdControl() {
        PageModel.Line chosen = null;
        Pattern hold = Pattern.compile(HOLD);
        for (PageModel.Line line : lines) {
            if (line.edit || !line.enabled || line.bounds == null || !hold.matcher(compact(line.text)).matches()) continue;
            if (chosen != null && !sameControl(chosen, line) && !encloses(chosen.bounds, line.bounds)
                    && !encloses(line.bounds, chosen.bounds)) return null;
            if (chosen == null || encloses(line.bounds, chosen.bounds)) chosen = line;
        }
        return chosen;
    }

    private static boolean encloses(PageModel.Bounds outer, PageModel.Bounds inner) {
        return outer.left <= inner.left && outer.right >= inner.right
                && outer.top <= inner.top && outer.bottom >= inner.bottom;
    }

    boolean chatHolding() {
        return kind == Kind.CHAT && (state.recording == USpeakingEngine.Media.RECORDING || structuredLabel(HELD) != null);
    }

    boolean tutorialVisible() {
        return matches("(?s).*(?:操作引导|左右滑动可以切换题目|滑动可以切换题目|在屏幕中左右滑动|向右滑动可以切换题目|新手引导).*");
    }

    private boolean instructionsVisible() {
        return lines.stream().anyMatch(line -> !line.edit && INSTRUCTIONS.matcher(line.text).find()) && instructionButton() != null;
    }

    /** 只认「下一步」按钮，用于任务卡兜底识别，避免误把其它页面当成说明页。 */
    PageModel.Line nextButton() {
        PageModel.Line next = structuredLabel("(?:按钮)?下一步(?:按钮)?");
        if (next != null) return next;
        return action("下一步");
    }

    PageModel.Line instructionButton() {
        if (tutorialVisible()) return action("OK", "好的", "知道了", "我知道了", "确定", "跳过");
        if (taskCard) {
            PageModel.Line next = structuredLabel("(?:按钮)?下一步(?:按钮)?");
            if (next != null) return next;
            return action("继续", "开始对话练习");
        }
        return action("我知道了", "知道了", "我明白了", "下一步", "开始对话练习", "开始练习", "开始答题", "开始训练", "继续", "跳过");
    }

    /** 把空格附近的题干片段按文档顺序拼回完整句子（选词填空/翻译填空的拆分版式）。 */
    private static String clozeTaskFragments(List<PageModel.Line> lines) {
        List<PageModel.Line> blanks = new ArrayList<>();
        for (PageModel.Line line : lines) {
            if (!line.edit && line.bounds != null && BLANK.matcher(line.text).find()) blanks.add(line);
        }
        if (blanks.isEmpty()) return "";
        int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE, h = 0;
        for (PageModel.Line blank : blanks) {
            top = Math.min(top, blank.bounds.top);
            bottom = Math.max(bottom, blank.bounds.bottom);
            h = Math.max(h, blank.bounds.bottom - blank.bounds.top);
        }
        h = Math.max(h, 40);
        int from = top - 3 * h, to = bottom + 3 * h;
        StringBuilder text = new StringBuilder();
        for (PageModel.Line line : lines) {
            if (line.edit || line.bounds == null) continue;
            String t = line.text.trim();
            if (t.isEmpty() || line.bounds.top < from || line.bounds.bottom > to) continue;
            if (!t.matches(".*[A-Za-z].*") && !t.matches("_{2,}")) continue;
            if (t.matches("(?i)^step\\s*[123]$")) continue;
            if (text.length() > 0 && !text.toString().matches("(?s).*[-’']$")
                    && !t.matches("^[,.;:!?，。；：！？].*")) text.append(' ');
            text.append(t);
            if (text.length() > 1500) break;
        }
        return text.toString();
    }

    static boolean semanticDescription(String name) {
        return compact(name).matches(HOLD) || compact(name).matches(HELD)
                || compact(name).matches("(?:阅读任务卡|操作引导|下一步|已完成|打勾|完成图标|已测评|未解锁|已锁定|锁定|✓|✔)")
                // 范例学习评价报告等标题只放在图片的 contentDescription 里。
                || compact(name).matches(".*(?:评价报告|评测报告|训练报告|测评报告).*");
    }

    TrainingMarkers.Status menuTextStatus(int index) {
        PageModel.Line row = menuEntry(SECTIONS[index]);
        if (row == null) return TrainingMarkers.Status.UNKNOWN;
        if (hasReportFor(SECTIONS[index]) || compact(row.text).endsWith("已完成")) return TrainingMarkers.Status.DONE;
        if (!row.enabled || compact(row.text).matches(".*(?:未解锁|已锁定)$")) return TrainingMarkers.Status.LOCKED;
        for (PageModel.Line line : lines) {
            if (line.bounds == null || line.edit || Math.abs(line.bounds.y() - row.bounds.y()) > row.bounds.bottom - row.bounds.top) continue;
            String name = compact(line.text);
            if (name.matches("(?:已完成|打勾|完成图标|已测评|✓|✔)")) return TrainingMarkers.Status.DONE;
            if (name.matches("(?:未解锁|已锁定|锁定|请先完成上一项)")) return TrainingMarkers.Status.LOCKED;
            if (name.matches("(?:待练习|未完成|未开始|当前训练|开始练习|继续练习)")) return TrainingMarkers.Status.READY;
        }
        return TrainingMarkers.Status.UNKNOWN;
    }

    String menuKey() {
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < SECTIONS.length; i++) {
            PageModel.Line row = menuEntry(SECTIONS[i]);
            if (row != null) key.append(row.text).append('@').append(row.bounds.y() / 8).append('|').append(menuTextStatus(i));
        }
        // 不同话题的目录三行文字与坐标完全相同，必须把页面上其它文字（话题标题等）也纳入键，
        // 否则会沿用上一个话题目录缓存下来的勾选标记，把新话题误判成三项已完成。
        key.append('#').append(instructionsKey().hashCode());
        return key.toString();
    }

    String instructionsKey() {
        StringBuilder key = new StringBuilder();
        for (PageModel.Line line : lines) {
            if (!line.edit && !line.text.isEmpty() && line.text.length() < 300) key.append(line.text).append('\n');
            if (key.length() > 4000) break;
        }
        return key.toString();
    }

    static boolean launchControl(String text) {
        return compact(text).matches("(?:按钮)?(?:开始|继续)(?:训练|练习)(?:按钮)?[›>»]?");
    }

    private static String compact(String text) { return text.replaceAll("[\\s\\u00a0\\u3000]+", "").toLowerCase(Locale.ROOT); }

    private static boolean sameControl(PageModel.Line a, PageModel.Line b) {
        return a.id > 0 && a.id == b.id || a.bounds != null && b.bounds != null
                && Math.abs(a.bounds.x() - b.bounds.x()) <= 4 && Math.abs(a.bounds.y() - b.bounds.y()) <= 4;
    }

    PageModel.Line homeStart() {
        if (kind != Kind.HOME) return null;
        PageModel.Line section = adaptiveHeading();
        PageModel.Line history = historyHeading();
        if (section == null || section.bounds == null) return null;
        PageModel.Line chosen = null;
        for (PageModel.Line line : lines) {
            if (line.edit || !line.enabled || line.bounds == null
                    || !launchControl(line.text)
                    || line.bounds.y() < section.bounds.bottom
                    || history != null && history.bounds != null && line.bounds.y() >= history.bounds.top) continue;
            if (chosen != null && !sameControl(chosen, line)) return null;
            if (chosen == null || line.localControl) chosen = line;
        }
        return chosen;
    }

    /** Recognise a blocking guide/prompt without treating arbitrary task text as a dialog. */
    boolean recoverableOverlay() {
        if (state.protectedPage || state.issue == USpeakingEngine.Issue.PERMISSION
                || recording() || chatHolding()) return false;
        if (kind == Kind.INSTRUCTIONS || taskCard || tutorialVisible()) return true;
        return matches("(?is).*(?:^|\\n)(?:温馨提示|阅读任务卡|考前提示|题前提示|操作引导|新手引导|训练须知|练习须知|作答须知|提示信息|instruction notice)(?:$|[：:\\s。！]).*");
    }

    /** Only tap an unambiguous, labelled button belonging to a known overlay. */
    PageModel.Line safeOverlayAction() {
        if (!recoverableOverlay()) return null;
        PageModel.Line next = instructionButton();
        if (next == null) next = action("下一步", "跳过", "我知道了", "知道了", "好的", "OK",
                "确定", "继续", "开始练习", "开始对话练习");
        if (next != null) return next;
        PageModel.Line close = action("关闭弹窗", "关闭提示", "关闭", "✕", "×", "✖");
        if (close == null || close.bounds == null) return null;
        int width = lines.stream().filter(line -> line.bounds != null)
                .mapToInt(line -> line.bounds.right).max().orElse(0);
        int height = lines.stream().filter(line -> line.bounds != null)
                .mapToInt(line -> line.bounds.bottom).max().orElse(0);
        // Restrict unlabeled X icons to the upper-right of the dialog page.
        if (("×".equals(close.text) || "✕".equals(close.text) || "✖".equals(close.text))
                && (width <= 0 || height <= 0 || close.bounds.x() < width * 3 / 5
                    || close.bounds.y() > height * 3 / 5)) return null;
        return close;
    }

    PageModel.Line stopRecording() { return action(STOP_LABELS); }

    PageModel.Line recordingHint() {
        PageModel.Line hint = null;
        for (PageModel.Line line : lines) {
            if (line.edit || !line.enabled || line.bounds == null || !line.text.matches(RECORDING_HINT)) continue;
            if (hint != null && (hint.bounds.x() != line.bounds.x() || hint.bounds.y() != line.bounds.y())) return null;
            hint = line;
        }
        return hint;
    }

    boolean recording() {
        if (state.recording == USpeakingEngine.Media.RECORDING) return true;
        if (kind != Kind.STEP_2 && kind != Kind.STEP_3 && kind != Kind.FREE) return false;
        return (state.recording == USpeakingEngine.Media.UNKNOWN || state.recording == USpeakingEngine.Media.READY)
                && (stopRecording() != null || recordingHint() != null);
    }

    boolean recordingEnded() {
        USpeakingEngine.Media media = state.recording;
        return media == USpeakingEngine.Media.SAVING || media == USpeakingEngine.Media.SCORING
                || media == USpeakingEngine.Media.SCORED || media == USpeakingEngine.Media.SAVED
                || state.completed || confirmsTrainingAction();
    }

    boolean isDialogueReport() { return matches(".*AI\\s*口语对话.*报告.*") || has("继续下一节") && has("作答分析"); }
    boolean isFreeReport() { return looksLikeFreeReport(); }

    /**
     * 新版自由表达评价报告：标题是图片，无障碍里没有“报告”文字。
     * 用“本次得分 + 分项指标（语音语调/语法词汇/流利度）+ 查看AI润色/分享/解锁AI分项报告”识别。
     */
    private boolean looksLikeFreeReport() {
        if (matches(".*自由表达.*报告.*")) return true;
        boolean score = matches(".*本次得分.*");
        boolean metrics = matches(".*语音语调.*") || matches(".*语法词汇.*") || matches(".*流利度.*");
        boolean actions = hasVisible("查看AI润色") || hasVisible("解锁AI分项报告") || hasVisible("分享");
        return score && metrics && actions;
    }

    boolean endDialoguePrompt() {
        return matches("(?s).*(?:确认|确定|是否)\\s*(?:要|确定)?\\s*结束(?:本次)?对话.*")
                || matches("(?s).*结束对话后.*(?:不可|不能|无法).*") || action("确认结束对话") != null;
    }

    /** 结束对话时 U校园 会弹“你认为 AI 表现如何”评价框，选“还不错”才会返回口语训练目录。 */
    PageModel.Line dialogueRatingControl() {
        if (!matches("(?s).*你认为\\s*AI\\s*表现如何.*")) return null;
        return action("还不错", "有待改进", "满意", "不满意");
    }

    /** U校园 AI 对话右上角齿轮打开的「对话设置」弹窗（含文本显示开关）。 */
    boolean dialogueSettingsVisible() {
        boolean title = false, setting = false;
        for (PageModel.Line line : lines) {
            String t = compact(line.text);
            if (t.equals("对话设置")) title = true;
            if (t.startsWith("文本显示") || t.startsWith("开启后")) setting = true;
        }
        return title && setting;
    }

    /** 「文本显示」开关所在的说明行；它的纵坐标与开关轨道一致（开关本身没有无障碍节点）。 */
    PageModel.Line dialogueTextRow() {
        for (PageModel.Line line : lines) {
            if (!line.edit && line.bounds != null && compact(line.text).startsWith("开启后")) return line;
        }
        for (PageModel.Line line : lines) {
            if (!line.edit && line.bounds != null && compact(line.text).startsWith("文本显示")) return line;
        }
        return null;
    }

    /** 对话设置弹窗底部按钮；按钮文字里的不换行空格已被 PageModel.clean 归一。 */
    PageModel.Line dialogueSettingsConfirm() {
        return dialogueSettingsAction("确定");
    }

    PageModel.Line dialogueSettingsCancel() {
        return dialogueSettingsAction("取消");
    }

    private PageModel.Line dialogueSettingsAction(String label) {
        PageModel.Line row = dialogueTextRow();
        if (row == null) return null;
        PageModel.Line chosen = null;
        for (PageModel.Line line : lines) {
            if (line.edit || !line.enabled || line.bounds == null || line.bounds.y() <= row.bounds.bottom
                    || !compact(line.text).equals(label)) continue;
            if (chosen == null || line.click && !chosen.click
                    || line.click == chosen.click && line.bounds.y() > chosen.bounds.y()) chosen = line;
        }
        return chosen;
    }

    private PageModel.Line dialogueTitle() {
        for (PageModel.Line line : lines) {
            if (!line.edit && line.bounds != null && compact(line.text).equals("ai口语对话")) return line;
        }
        return null;
    }

    /** 右上角六边形齿轮坐标（无文字/无障碍描述，按标题中心与屏幕宽度定位）。 */
    PageModel.Bounds dialogueSettingsGear(int width) {
        if (kind != Kind.CHAT || width < 240) return null;
        PageModel.Line title = dialogueTitle();
        if (title == null) return null;
        int cx = width - Math.round(width * .075f);
        int cy = title.bounds.y();
        int radius = Math.max(18, Math.round(width * .025f));
        return new PageModel.Bounds(cx - radius, cy - radius, cx + radius, cy + radius);
    }

    /** 左上角电源形「结束对话」图标坐标：无障碍树里没有可点击父节点，只能按标题行和宽度定位。 */
    PageModel.Bounds dialogueEndButton(int width) {
        if (kind != Kind.CHAT || width < 240) return null;
        PageModel.Line title = dialogueTitle();
        if (title == null) return null;
        int cx = Math.round(width * .0695f);
        int cy = title.bounds.y();
        int radius = Math.max(18, Math.round(width * .025f));
        return new PageModel.Bounds(cx - radius, cy - radius, cx + radius, cy + radius);
    }

    /** 从左往右拖「文本显示」开关的起止点（同一行）。 */
    PageModel.Bounds dialogueTextSwitchDrag(int width) {
        PageModel.Line row = dialogueTextRow();
        if (row == null || width < 240) return null;
        int y = row.bounds.y();
        return new PageModel.Bounds(Math.round(width * .72f), y, Math.round(width * .83f), y);
    }

    boolean hasClozeContext() {
        return !bank.isEmpty() || task.matches("(?s).*[(（][^()（）]*[\\u4e00-\\u9fff][^()（）]*[)）].*");
    }

    /** 新题型：中文提示是否已经点开（仍显示「点击查看中文翻译」时为 false）。 */
    boolean translationShown() {
        return repeatSentence && !task.isEmpty() && !task.contains("点击查看中文翻译");
    }

    /** 新题型：「（点击查看中文翻译）」所在的可点击文本节点（真机上整句合并在一个 TextView 里）。 */
    PageModel.Line translationLink() {
        for (PageModel.Line line : lines) {
            if (line.edit || line.bounds == null || !line.enabled) continue;
            if (!line.text.contains("点击查看中文翻译")) continue;
            // 说明文字里也有“可点击查看中文翻译提示”，但只有题目句子里是带括号的「（点击查看中文翻译）」。
            if (line.text.matches("(?s).*[(（]\\s*点击查看中文翻译\\s*[)）].*")) return line;
        }
        return null;
    }

    /** 新题型题干：可能是"英文 +（中文提示）"，也可能是"（中文提示）+ 英文"（Q3 那种中文在句首的）。 */
    private static boolean repeatSentenceTask(String text) {
        if (!text.matches("(?s).*[(（][^()（）]*[\\u4e00-\\u9fff][^()（）]*[)）].*")) return false;
        String outside = text.replaceAll("[(（][^()（）]*[\\u4e00-\\u9fff][^()（）]*[)）]", " ");
        return outside.matches("(?s).*[A-Za-z]{2,}.*");
    }

    /** 新题型变体的英文提示词：页面上除 Step 标签外的纯英文短行（提示词通常 1~3 行）。 */
    private static String sentenceHints(List<PageModel.Line> lines) {
        StringBuilder hints = new StringBuilder();
        for (PageModel.Line line : lines) {
            if (line.edit || line.bounds == null) continue;
            String text = line.text.trim();
            if (text.isEmpty() || text.length() > 160) continue;
            if (!text.matches("[A-Za-z][A-Za-z0-9 ,.;:'’\\-!?]*")) continue;
            if (text.matches("(?i)^step\\s*[123]$")) continue;
            if (hints.length() > 0) hints.append('\n');
            hints.append(text);
            if (hints.length() > 600) break;
        }
        return hints.toString();
    }

    /**
     * 从同一篇课文（Step2 读过的原句）里找出同时包含全部英文提示词的句子。
     * 只允许原样返回原句，不做任何改写或造句。
     */
    static List<String> hintCandidates(String passage, String hints) {
        List<String> matches = new ArrayList<>();
        for (String line : passage.split("\\n")) {
            String sentence = line.trim();
            if (sentence.isEmpty()) continue;
            String normalized = normalizeWords(sentence);
            boolean all = true;
            for (String hint : hints.split("\\n")) {
                String need = normalizeWords(hint);
                if (!need.isEmpty() && !normalized.contains(need)) { all = false; break; }
            }
            if (all) matches.add(sentence);
        }
        return matches;
    }

    private static String normalizeWords(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    boolean confirmsTrainingAction() {
        return !matches(".*(?:丢失|放弃|作废|不保存).*") && (
                matches(".*(?:是否|确定要?|确认要?|您确认)[：:，,\\s]*(?:结束(?:本次)?对话|提交(?:本次)?(?:录音|练习|训练|答案|范例学习)).*")
                || action("确认提交", "确定提交", "确认结束") != null
                || matches(".*提交后.*(?:无法|不能|不可)(?:修改|重录|更改).*") && action("确定", "提交") != null
                // Step 3 最后一题点提交也会弹确认框：文案“是否确定提交？”，按钮文字带空格“确 认”。
                || matches(".*(?:确认提交吗|是否确定提交|提交后将计入总成绩).*")
                    && action("确认提交", "确定提交", "确认结束", "确 认", "确认", "确定", "确 定") != null);
    }

    PageModel.Line confirmButton() {
        return action("确认提交", "确定提交", "确认结束", "确定", "确认", "确 认", "确 定", "提交");
    }

    PageModel.Line submitRecording() {
        return recording() ? null : action("提交录音", "提交作答", "保存并提交", "确认提交", "提交答案", "提交");
    }

    PageModel.Line submitExample() {
        return action("提交范例学习", "完成范例学习", "提交并完成", "提交练习", "完成练习",
                "提交答案", "提交", "完成", "查看报告", "继续下一节", "下一步");
    }

    PageModel.Line leaveReport() {
        return action("继续下一节", "下一节", "继续训练", "返回训练", "返回目录", "返回", "关闭");
    }

    boolean hasReportFor(String section) {
        PageModel.Line title = menuEntry(section);
        return title != null && (title.text.contains("查看报告") || lines.stream().anyMatch(line -> line.bounds != null
                && line.text.equals("查看报告")
                && Math.abs(line.bounds.y() - title.bounds.y()) < title.bounds.bottom - title.bounds.top));
    }

    PageModel.Line reportEntry(int section) {
        PageModel.Line row = menuEntry(SECTIONS[section]);
        if (row == null || !row.enabled) return null;
        if (compact(row.text).contains("查看报告")) return row;
        PageModel.Bounds range = menuRowRange(section, row);
        return lines.stream().filter(line -> line.enabled && compact(line.text).equals("查看报告") && inMenuRow(range, line))
                .findFirst().orElse(null);
    }

    String menuScore(int section) {
        PageModel.Line row = menuEntry(SECTIONS[section]);
        if (row == null) return "";
        Matcher embedded = ROW_GRADE.matcher(row.text);
        if (embedded.find()) return embedded.group(1) == null ? embedded.group(2) : embedded.group(1);
        PageModel.Bounds range = menuRowRange(section, row);
        String value = "";
        for (PageModel.Line line : lines) {
            if (!inMenuRow(range, line)) continue;
            Matcher points = GRADE_WITH_UNIT.matcher(line.text);
            if (!points.matches()) continue;
            String candidate = points.group(1);
            if (!value.isEmpty() && !value.equals(candidate)) return "";
            value = candidate;
        }
        return value;
    }

    private PageModel.Bounds menuRowRange(int section, PageModel.Line row) {
        int center = row.bounds.y();
        int height = Math.max(12, row.bounds.bottom - row.bounds.top);
        int top = center - height, bottom = center + height;
        for (int i = 0; i < SECTIONS.length; i++) {
            if (i == section) continue;
            PageModel.Line other = menuEntry(SECTIONS[i]);
            if (other == null) continue;
            int otherCenter = other.bounds.y();
            if (otherCenter < center) top = Math.max(top, (otherCenter + center) / 2 + 1);
            else if (otherCenter > center) bottom = Math.min(bottom, (otherCenter + center - 1) / 2);
            else return new PageModel.Bounds(0, 1, 0, 0);
        }
        return new PageModel.Bounds(0, top, 0, bottom);
    }

    private static boolean inMenuRow(PageModel.Bounds range, PageModel.Line line) {
        return line.bounds != null && !line.edit && line.bounds.y() >= range.top && line.bounds.y() <= range.bottom;
    }

    String reportScore() {
        for (PageModel.Line line : lines) {
            if (line.edit) continue;
            Matcher grade = OVERALL_GRADE.matcher(line.text);
            if (grade.find() && TrainingScore.percentage(grade.group(1)) >= 0) return grade.group(1);
        }
        // 范例学习评价报告：“98” 与 “分”“总分” 是分开的节点，按相邻关系拼接。
        for (PageModel.Line value : lines) {
            if (value.edit || value.bounds == null || !value.text.matches("\\d{1,3}(?:\\.\\d+)?")) continue;
            for (PageModel.Line unit : lines) {
                if (unit.edit || unit.bounds == null || !unit.text.trim().equals("分")) continue;
                PageModel.Bounds a = value.bounds, b = unit.bounds;
                int h = Math.max(30, a.bottom - a.top);
                if (b.left >= a.right - 8 && b.left - a.right <= h * 2 && Math.abs(a.y() - b.y()) <= h) {
                    if (TrainingScore.percentage(value.text) >= 0) return value.text;
                }
            }
        }
        return state.score;
    }

    PageModel.Line retestButton() {
        return action("重新测评", "再次测评", "再测一次", "重测", "重测一次", "重新练习", "再次练习", "再练一次",
                "重新训练", "再次训练", "重新录音", "重录");
    }

    PageModel.Line redoConfirmation() {
        PageModel.Line explicit = action("确认重录", "确认重新录音");
        if (explicit != null) return explicit;
        if (!matches(".*(?:是否|确定|确认).{0,5}(?:重新录音|重录).*")
                || matches(".*(?:结束对话|提交练习|放弃练习).*")) return null;
        PageModel.Line only = null;
        for (PageModel.Line line : lines) {
            if (line.edit || !line.enabled || line.bounds == null || !line.text.matches("确定|确认")) continue;
            if (only != null && !sameControl(only, line)) return null;
            only = line;
        }
        return only;
    }

    PageModel.Line retestConfirmation() {
        if (!matches(".*(?:是否|确定|确认|将要).*(?:重新(?:录音|练习|测评|训练)|覆盖(?:本次|上次)?(?:成绩|录音)).*")
                && action("确认重录", "确认重测", "确认重新练习") == null) return null;
        return action("确认重录", "确认重测", "确认重新练习", "确定", "确认");
    }

    PageModel.Line action(String... labels) {
        for (String label : labels) {
            PageModel.Line best = null;
            for (PageModel.Line line : lines) {
                if (line.edit || !line.enabled || line.bounds == null
                        || !line.text.equalsIgnoreCase(label)) continue;
                if (best == null) {
                    best = line;
                    continue;
                }
                // 同一位置重复上报的节点：保留更可点击的那个
                boolean sameSpot = Math.abs(best.bounds.x() - line.bounds.x()) <= 4
                        && Math.abs(best.bounds.y() - line.bounds.y()) <= 4;
                if (sameSpot) {
                    if (line.localControl && !best.localControl) best = line;
                    continue;
                }
                // 不同位置的同名控件（题干里的文字 vs 真正的按钮）：
                // 优先可点击的，其次位置更靠下的（底部按钮更可能是真按钮）。
                if (!best.click && line.click) best = line;
                else if (best.click == line.click && line.bounds.y() > best.bounds.y()) best = line;
            }
            if (best != null) return best;
        }
        return null;
    }

    PageModel.Line microphone() {
        if (state.issue != USpeakingEngine.Issue.NONE || recording()
                || state.recording == USpeakingEngine.Media.PREPARING
                || state.recording == USpeakingEngine.Media.SCORING
                || state.recording == USpeakingEngine.Media.SAVING) return null;
        if (kind == Kind.STEP_2 && cards != null && cards.current != null) {
            // 不同机型文字与图标的位置关系不同：先按文字原位置点（中午版本证明红米可用），
            // 点完没开麦由 tryMicrophone 用截图视觉定位补点。
            PageModel.Line start = cards.currentStart();
            PageModel.Line redo = cards.currentRedo();
            // Explicit ready/start wins over an old score displayed beside the card.
            if (start != null) return start;
            if (redo != null) return redo;
        } else if (kind == Kind.STEP_3 || kind == Kind.FREE) {
            PageModel.Line start = action("点击录音", "开始录音", "录音", "开始录制", "点击按钮录音",
                    "点击开始录音", "点击按钮开始录音", "点此录音", "立即录音");
            // 真机 WebView 常把录音按钮标成"仅可见/禁用"，但仍可点击：宽松兜底。
            if (!scored() && start == null) start = lenientAction("点击录音", "开始录音", "录音",
                    "点击按钮录音", "点击开始录音", "点击按钮开始录音", "点此录音", "立即录音");
            // 真机截图确认："点击录音"文字本身不可点，真正响应的是它上方的圆形图标。
            if (!scored() && start != null) return iconArea(start);
            if (scored() || state.recording == USpeakingEngine.Media.SAVED) return retestButton();
        }
        return null;
    }

    /** 忽略 enabled 的按钮查找：真机 WebView 常把可点击控件标成禁用。 */
    private PageModel.Line lenientAction(String... labels) {
        for (String label : labels) {
            for (PageModel.Line line : lines) {
                if (line.edit || line.bounds == null) continue;
                if (!line.text.equalsIgnoreCase(label)) continue;
                return new PageModel.Line(line.id, line.text, true, line.edit, line.filled,
                        line.checked, line.checkbox, true, line.bounds);
            }
        }
        return null;
    }

    /** 把"点击录音"文字的命中区域上移到图标（文字本身 clickable=false）。 */
    private PageModel.Line iconArea(PageModel.Line line) {
        if (line.bounds == null) return line;
        PageModel.Bounds b = line.bounds;
        int h = Math.max(20, b.bottom - b.top);
        // 命中区上移到“文字上方的圆形图标”：沿用中午可用版本的 2 倍字高，
        // 个别机型偏差由点击后的截图视觉补点兜底。
        return new PageModel.Line(line.id, line.text, line.click, line.edit, line.filled,
                line.checked, line.checkbox, true,
                new PageModel.Bounds(b.left, Math.max(0, b.top - h * 2), b.right, b.top));
    }

    boolean scored() { return TrainingScore.percentage(state.score) >= 0
            && (state.issue == USpeakingEngine.Issue.NONE || state.recordingTimedOut())
            && (state.recording == USpeakingEngine.Media.SCORED || state.screen == USpeakingEngine.Screen.RESULT); }

    String identity() {
        switch (kind) {
            case STEP_2: return cards == null || cards.current == null ? "" : cards.current.text;
            case STEP_3: return state.question + "/" + state.questions + "|" + task;
            case CHAT: return state.turns + "/" + state.turnLimit + "|" + latestReply;
            case FREE: return task;
            default: return "";
        }
    }

    private static int timeLimit(String task) {
        Matcher match = LIMIT.matcher(task);
        if (!match.find()) return 0;
        if (match.group(3) != null) return Integer.parseInt(match.group(3));
        return Integer.parseInt(match.group(1)) * (match.group(2).toLowerCase(Locale.ROOT).startsWith("m") ? 60 : 1);
    }

    private static int explicitRecordingLimit(List<PageModel.Line> lines) {
        for (PageModel.Line line : lines) {
            if (line.edit) continue;
            Matcher limit = RECORDING_LIMIT.matcher(line.text);
            if (limit.find()) {
                String unit = limit.group(2).toLowerCase(Locale.ROOT);
                return Integer.parseInt(limit.group(1)) * (unit.startsWith("min") || unit.equals("分钟") ? 60 : 1);
            }
        }
        return 0;
    }

    static String complete(String cloze, String bank, List<String> choices) {
        Matcher gaps = BLANK.matcher(cloze);
        StringBuffer spoken = new StringBuffer();
        int index = 0;
        while (gaps.find()) {
            if (index >= choices.size()) throw new IllegalArgumentException("填空数量与空格不一致。");
            String choice = choices.get(index++).trim().replaceAll("\\s+", " ");
            // 中文提示（如"（举手提问）"）翻译出的英文不一定在页面词库里，
            // 只校验格式，不再强制要求命中词库，否则填空题会直接失败。
            if (!choice.matches("[A-Za-z][A-Za-z '’\\-]{0,100}")) {
                throw new IllegalArgumentException("生成的填空不是英文表达。");
            }
            gaps.appendReplacement(spoken, Matcher.quoteReplacement(choice));
        }
        if (index == 0 || index != choices.size()) throw new IllegalArgumentException("填空数量与空格不一致。");
        String result = gaps.appendTail(spoken).toString()
                .replaceAll("\\s*[(（][^()（）]*[\\u4e00-\\u9fff][^()（）]*[)）]", "")
                .replaceAll("\\s+([,.!?])", "$1").replaceAll("\\s+", " ").trim();
        if (result.matches("(?s).*[\\u4e00-\\u9fff].*")) throw new IllegalArgumentException("题干仍有未处理的中文提示。");
        return result;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }
}
