package dev.campuspocket.app;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class SpeakingCards {
    private static final Pattern POINTS = Pattern.compile("\\d{1,3}(?:\\.\\d+)?\\s*分");
    final List<PageModel.Line> sentences = new ArrayList<>();
    final List<PageModel.Line> next = new ArrayList<>();
    final List<PageModel.Line> start = new ArrayList<>();
    final List<PageModel.Line> stop = new ArrayList<>();
    final List<PageModel.Line> redo = new ArrayList<>();
    private final Map<String, Integer> positions = new HashMap<>();
    private final Map<String, String> visibleScores = new HashMap<>();
    private final Map<String, String> cardPoints = new HashMap<>();
    PageModel.Line current;
    boolean saved;
    private boolean inconsistent;
    int expected;
    private final List<PageModel.Line> suspicious = new ArrayList<>();
    private final List<String> auditNotes = new ArrayList<>();

    boolean unresolved(PageModel.Bounds view) {
        if (inconsistent) return true;
        for (PageModel.Line line : suspicious)
            if (line.bounds == null || line.bounds.bottom > view.top && line.bounds.top < view.bottom) return true;
        return false;
    }

    // 诊断用：说明 unresolved 的具体来源（inconsistent / 哪条可疑节点在视口内）。
    String unresolvedDetail(PageModel.Bounds view) {
        StringBuilder sb = new StringBuilder("inconsistent=").append(inconsistent);
        for (PageModel.Line line : suspicious) {
            boolean hit = line.bounds == null || line.bounds.bottom > view.top && line.bounds.top < view.bottom;
            if (!hit) continue;
            sb.append("|sus=").append(line.text.replace('\n', ' ')).append('@')
                    .append(line.bounds == null ? "null" : line.bounds.left + "," + line.bounds.top + "," + line.bounds.right + "," + line.bounds.bottom)
                    .append(line.click ? "|click" : "|noclick");
        }
        for (String note : auditNotes) sb.append("|note=").append(note);
        return sb.toString();
    }

    /** 诊断：列出当前识别出的句子行（文本/边界/动作 id/父节点），用于排查错误归属。 */
    String rowsDetail() {
        StringBuilder sb = new StringBuilder();
        for (PageModel.Line row : sentences) {
            sb.append("|row=").append(row.text.replace('\n', ' ')).append('@')
                    .append(row.bounds == null ? "null" : row.bounds.left + "," + row.bounds.top + ","
                            + row.bounds.right + "," + row.bounds.bottom)
                    .append("|id=").append(row.id).append("|par=").append(row.parent);
        }
        return sb.toString();
    }

    Step2Traversal.Boundary staticEdge(List<PageModel.Line> lines, PageModel.Bounds view, int direction) {
        if (sentences.isEmpty() || unresolved(view)) return Step2Traversal.Boundary.UNKNOWN;
        int first = sentences.get(0).bounds.top, last = sentences.get(sentences.size()-1).bounds.bottom;
        boolean heading = lines.stream().anyMatch(l -> l.bounds != null && l.bounds.bottom <= first
                && ReadAloudPage.followDirection(l.text));
        boolean end = lines.stream().anyMatch(l -> l.bounds != null && l.bounds.top >= last
                && l.text.matches("^(?:已到底|没有更多了|全部加载完毕|列表结束)$"));
        boolean footer = next.stream().anyMatch(l -> l.bounds.top >= last);
        boolean whole = heading && first >= view.top && last <= view.bottom
                && (expected > 0 ? sentences.size() == expected : footer || end);
        return whole || direction > 0 && end ? Step2Traversal.Boundary.EDGE : Step2Traversal.Boundary.UNKNOWN;
    }

    static SpeakingCards read(List<PageModel.Line> lines) {
        return read(lines, false);
    }

    static SpeakingCards read(List<PageModel.Line> lines, boolean confirmedFollow) {
        boolean sample = false;
        boolean direction = confirmedFollow;
        SpeakingCards result = new SpeakingCards();
        List<PageModel.Line> replay = new ArrayList<>();
        List<PageModel.Line> marks = new ArrayList<>();
        List<PageModel.Line> phaseLabels = new ArrayList<>();
        List<PageModel.Line> grades = new ArrayList<>();
        for (PageModel.Line line : lines) {
            if (line.edit) continue;
            String label = line.text.toLowerCase(Locale.ROOT).replaceFirst("[。.!！：:]+$", "");
            sample |= label.equals("范例学习") || label.equals("示例学习")
                    || label.equals("example study") || label.equals("model learning");
            direction |= ReadAloudPage.followDirection(line.text);
            if (line.bounds == null) continue;
            if (POINTS.matcher(label).matches()) grades.add(line);
            else if (label.matches("\\d{1,3}(?:\\.\\d+)?") && hasGradeUnit(line, lines)) {
                grades.add(new PageModel.Line(line.id, label + "分", false, false, false,
                        false, false, line.enabled, line.bounds, line.parent, false));
            }
            if (label.equals("下一步") || label.equals("next step")) add(result.next, line);
            else if (ReadAloudPage.startControl(label)) add(result.start, line);
            else if (ReadAloudPage.stopControl(label)) add(result.stop, line);
            else if (ReadAloudPage.replayControl(label)) replay.add(line);
            else if (redoControl(label)) {
                add(result.redo, line);
                marks.add(line);
            } else if (ReadAloudPage.savedLabel(line.text)) marks.add(line);
            else if (label.matches("^(?:准备录音|准备中|录音中[，,\\s]*点击提交|正在录音|已提交[，,\\s]*等待评分|等待评分|正在评分)[…]*$")) {
                phaseLabels.add(line);
            }
            else if (ReadAloudPage.sentence(line.text) && result.sentences.stream().noneMatch(
                    item -> item.text.equals(line.text) && Math.abs(item.bounds.x() - line.bounds.x()) <= 2
                    && Math.abs(item.bounds.y() - line.bounds.y()) <= 2)) {
                result.sentences.add(line);
            } else if (line.text.matches("[,.!?;:'’‘“”\"\\-\\s]*[A-Za-z][A-Za-z .,!?'’‘“”\"\\-]{0,40}")
                    // 句子里被字色/斜体拆出来的片段可能恰好是 "Back" 这种界面词；
                    // 只有它确实是独立按钮（没有同一卡片的相邻文本片段）时才过滤。
                    && (!label.matches("^(?:step(?:\\s*\\d+)?|next(?: step| question)?|submit(?: answer)?|record"
                            + "|play(?: audio)?|pause|replay|example(?: study)?|model learning|ok|vip|back|cancel|stop)$")
                        || hasSentenceSibling(line, lines))
                    && !ReadAloudPage.followDirection(line.text)
                    && result.sentences.stream().noneMatch(
                    item -> item.text.equals(line.text) && Math.abs(item.bounds.x() - line.bounds.x()) <= 2
                    && Math.abs(item.bounds.y() - line.bounds.y()) <= 2)) {
                // 短对话框兜底：真机上 "Yes." "I see." 这类只有一两个词的句子
                // 过不了严格长度校验，会被漏检导致"读完却进不去下一步"。
                result.sentences.add(line);
            } else if (line.bounds != null && line.text.matches("^[,.;:!?]{1,3}$")
                    && result.sentences.stream().noneMatch(
                    item -> item.bounds != null && item.text.equals(line.text)
                            && Math.abs(item.bounds.x() - line.bounds.x()) <= 2
                            && Math.abs(item.bounds.y() - line.bounds.y()) <= 2)) {
                // 生词/斜体 span 可能把逗号等标点拆成独立节点（如 "...Phoenix , performers"），
                // 先收进候选，再靠相邻合并拼回原句，避免丢标点导致同一句在不同状态下文本不一致。
                result.sentences.add(line);
            }
        }
        if (!sample || !direction) return null;
        result.normalizeSentenceKeys();
        result.sentences.sort(Comparator.comparingInt(line -> line.bounds.y()));
        result.index(grades);
        result.audit(lines,grades);
        // Several nodes can describe one expanded card (e.g. a start button and
        // a stale redo caption). Resolve ownership by card, not by global node count.
        List<List<PageModel.Line>> evidence = java.util.Arrays.asList(
                result.stop, phaseLabels, result.start, result.redo, replay, marks);
        for (List<PageModel.Line> group : evidence) {
            PageModel.Line owner = null;
            boolean ambiguousOwner = false;
            for (PageModel.Line control : group) {
                if (!control.enabled) continue;
                PageModel.Line candidate = result.ownerOf(control);
                if (candidate == null) continue;
                if (owner != null && owner != candidate) { ambiguousOwner = true; break; }
                owner = candidate;
            }
            if (ambiguousOwner) { result.inconsistent = true; return result; }
            if (owner != null) { result.current = owner; break; }
        }
        if (result.current == null || result.ambiguous(result.current.text)) return result;
        for (PageModel.Line line : replay) {
            if (line.enabled && line.click && result.ownerOf(line) == result.current) result.saved = true;
        }
        for (PageModel.Line line : marks) {
            if (result.ownerOf(line) == result.current) result.saved = true;
        }
        return result;
    }

    // Unattached grade, orphan control, malformed row, or missing collection
    // position is a reason to rescan. Never silently shrink the denominator.
    private void audit(List<PageModel.Line> lines, List<PageModel.Line> grades) {
        for (PageModel.Line grade : grades) {
            int owners = 0;
            for (PageModel.Line row : sentences)
                if (row.bounds.top <= grade.bounds.y() && grade.bounds.y() <= row.bounds.bottom
                    && grade.bounds.x() >= row.bounds.left+(row.bounds.right-row.bounds.left)*4/5) owners++;
            if (owners != 1) { suspicious.add(grade); auditNotes.add("grade=" + grade.text + " owners=" + owners); }
        }
        for (List<PageModel.Line> group : java.util.Arrays.asList(start,stop,redo))
            for (PageModel.Line control : group) if (ownerOf(control)==null) { suspicious.add(control); auditNotes.add("orphan=" + control.text); }
        for (PageModel.Line l : lines) {
            String t = l.text.trim();
            java.util.regex.Matcher n = Pattern.compile("^(?:共|总计) *([0-9]{1,5}) *句[。]?$").matcher(t);
            if (n.matches()) {
                int count = Integer.parseInt(n.group(1));
                if (count == 0 || expected > 0 && expected != count) { inconsistent=true; auditNotes.add("badCount=" + count); }
                expected=count;
                continue;
            }
            if (l.edit || t.isEmpty() || t.matches("(?i)^(?:范例学习|示例学习|step *[123]|下一步|next step|分|确定|取消|确认|已到底|没有更多了|全部加载完毕|列表结束)$")
                    || ReadAloudPage.followDirection(t) || ReadAloudPage.recordingControl(t)
                    || ReadAloudPage.replayControl(t) || redoControl(t) || ReadAloudPage.savedLabel(t)
                    || POINTS.matcher(t).matches() || t.matches(".*(?:录音|评分|提交|准备中|重录|播放).*")
                    || l.bounds!=null && t.matches("[0-9]{1,3}(?:\\.[0-9]+)?") && hasGradeUnit(l,lines)) continue;
            if (l.bounds==null) { if (ReadAloudPage.sentence(t) || l.click) { suspicious.add(l); auditNotes.add("nullBounds=" + t + (l.click ? "|click" : "")); } continue; }
            boolean represented=false;
            for (PageModel.Line row : sentences)
                if (l.bounds.y()>=row.bounds.top && l.bounds.y()<=row.bounds.bottom
                        && (row.id==l.id || row.text.equals(t))) { represented=true; break; }
            if (!represented && (l.click || t.matches(".*[A-Za-z一-龥�].*") || t.matches("[?？…_.-]+"))) {
                suspicious.add(l);
                auditNotes.add("unrep=" + t + "@" + l.bounds.left + "," + l.bounds.top + "," + l.bounds.right + "," + l.bounds.bottom + (l.click ? "|click" : "|noclick"));
            }
        }
    }

    private void normalizeSentenceKeys() {
        List<PageModel.Line> normalized = new ArrayList<>();
        for (PageModel.Line line : sentences) {
            String key = line.text.replaceAll("[\\s\\u00a0\\u3000]+", " ").trim();
            normalized.add(new PageModel.Line(line.id, key, line.click, line.edit, line.filled,
                    line.checked, line.checkbox, line.enabled, line.bounds, line.parent, line.localControl, line.node));
        }
        // WebView can expose both the complete sentence and its nested italic/text span.
        // Only drop a child if the same action owns it and a complete enclosing text exists.
        // 真机节点带 DOM 父节点信息（node/parent）时，还要求是真正的父子关系：
        // 斜体标题 span 的跨行外框可能恰好罩住上一行单词（例如单词 "the"），
        // 但它们其实是同级节点，不能当成嵌套重复丢弃。
        List<PageModel.Line> unique = new ArrayList<>();
        for (PageModel.Line line : normalized) {
            boolean nested = line.bounds != null && normalized.stream().anyMatch(other -> other != line && line.id > 0
                    && line.id == other.id && other.text.length() > line.text.length()
                    && other.text.contains(line.text)
                    && other.bounds != null
                    && (line.node < 0 || other.node < 0 || line.parent == other.node)
                    && line.bounds.left >= other.bounds.left && line.bounds.right <= other.bounds.right
                    && line.bounds.top >= other.bounds.top && line.bounds.bottom <= other.bounds.bottom);
            if (!nested && unique.stream().noneMatch(other -> other.text.equals(line.text)
                    && Math.abs(other.bounds.x() - line.bounds.x()) <= 2
                    && Math.abs(other.bounds.y() - line.bounds.y()) <= 2)) unique.add(line);
        }
        sentences.clear();
        // 字色或斜体可能把一句拆成多个同级节点。只有同一点击区域内紧挨的片段才可拼接。
        for (int i = 0; i < unique.size(); i++) {
            PageModel.Line first = unique.get(i), last = first;
            StringBuilder text = new StringBuilder(first.text);
            PageModel.Bounds box = first.bounds;
            while (i + 1 < unique.size() && adjacentSpan(first, last, unique.get(i+1))) {
                PageModel.Line part = unique.get(++i);
                if (!last.text.endsWith("-") && !last.text.endsWith("’") && !last.text.endsWith("'")
                        && !part.text.matches("^[,.;:!?，。；：！？].*")) text.append(' ');
                text.append(part.text);
                box = new PageModel.Bounds(Math.min(box.left, part.bounds.left), Math.min(box.top, part.bounds.top),
                        Math.max(box.right, part.bounds.right), Math.max(box.bottom, part.bounds.bottom));
                last = part;
            }
            sentences.add(last == first ? first : new PageModel.Line(first.id, text.toString(), first.click,
                    false, false, first.checked, false, first.enabled, box, first.parent, first.localControl));
        }
    }

    private static boolean adjacentSpan(PageModel.Line first, PageModel.Line previous, PageModel.Line next) {
        if (first.id <= 0 || first.id != next.id || first.parent < 0 || first.parent != next.parent
                || first.enabled != next.enabled || previous.text.matches("(?s).*[.!?][’”'\"]?$")) return false;
        PageModel.Bounds a = previous.bounds, b = next.bounds;
        // 卡片部分滚出屏幕时，WebView 会把屏外片段的坐标压扁成零高度（或丢失坐标）。
        // 同一张卡（同一点击区域/父节点）的连续片段仍应拼成完整句子，
        // 否则同一张卡在不同滚动位置上会解析出不同的截断文本，破坏列表对齐。
        if (a == null || b == null) return true;
        int h = Math.min(a.bottom - a.top, b.bottom - b.top);
        if (h <= 0) return true;
        // 跨行折行的文本节点外框会横跨多行，与紧挨着的同一行片段在纵向上重叠
        // （例如句子中间夹着高亮生词 span）。同一点击区域 + 外框重叠即视为同一句的片段。
        if (b.top <= a.bottom && b.bottom >= a.top) return true;
        if (Math.abs(a.y() - b.y()) <= h / 3)
            return b.left >= a.right - h / 5 && b.left <= a.right + h;
        return b.top >= a.bottom - h / 6 && b.top <= a.bottom + h / 2
                && Math.abs(b.left - first.bounds.left) <= h;
    }

    /** 该节点是否与同一点击区域/父节点的其他文本片段相邻（说明它是句子的一部分而不是独立按钮）。 */
    private static boolean hasSentenceSibling(PageModel.Line line, List<PageModel.Line> lines) {
        if (line.id <= 0 || line.parent < 0 || line.bounds == null) return false;
        for (PageModel.Line other : lines) {
            if (other == line || other.edit || other.bounds == null) continue;
            String text = other.text == null ? "" : other.text.trim();
            if (text.isEmpty() || text.equals(line.text.trim())) continue;
            if (other.id != line.id || other.parent != line.parent || other.enabled != line.enabled) continue;
            int h = Math.min(line.bounds.bottom - line.bounds.top, other.bounds.bottom - other.bounds.top);
            if (h <= 0) return true;
            if (other.bounds.top <= line.bounds.bottom + h / 2
                    && other.bounds.bottom >= line.bounds.top - h / 2
                    && Math.abs(other.bounds.left - line.bounds.left) <= Math.max(h * 3,
                    line.bounds.right - line.bounds.left)) return true;
        }
        return false;
    }

    static boolean redoControl(String text) {
        return text != null && text.trim().toLowerCase(Locale.ROOT)
                .matches("^(?:重录|重新录音|重新录制|再次录音|点击重录|点击重新录音|record again|re-record|rerecord)[。！.!]?$");
    }

    private PageModel.Line ownerOf(PageModel.Line control) {
        if (control == null || control.bounds == null) return null;
        PageModel.Line owner = null;
        for (PageModel.Line sentence : sentences) {
            if (sentence.bounds.bottom > control.bounds.y()) break;
            owner = sentence;
        }
        return owner;
    }

    PageModel.Line currentControl(List<PageModel.Line> group) {
        if (current == null || ambiguous(current.text)) return null;
        PageModel.Line hit = null;
        for (PageModel.Line line : group) {
            if (!line.enabled || ownerOf(line) != current) continue;
            if (hit != null) return null;
            hit = line;
        }
        return hit;
    }

    PageModel.Line currentStart() { return currentControl(start); }
    PageModel.Line currentRedo() { return currentControl(redo); }

    PageModel.Line after(String previous) {
        int position = positions.getOrDefault(previous, -1);
        return position >= 0 && position + 1 < sentences.size() ? sentences.get(position + 1) : null;
    }

    boolean ambiguous(String sentence) {
        return positions.getOrDefault(sentence, -2) == -1;
    }

    boolean hasScoredRow() { return !visibleScores.isEmpty(); }

    String visibleScore(String sentence) { return visibleScores.getOrDefault(sentence, ""); }

    String currentResultScore() {
        return current != null && !ambiguous(current.text) && currentRedo() != null
                && currentStart() == null ? cardPoints.getOrDefault(current.text, "") : "";
    }

    // 分值与单位有时是两个独立节点，只拼合同一行、右侧紧邻的单位。
    private static boolean hasGradeUnit(PageModel.Line number, List<PageModel.Line> lines) {
        PageModel.Bounds a = number.bounds;
        int h = Math.max(1, a.bottom - a.top);
        for (PageModel.Line unit : lines) {
            if (unit.edit || unit.bounds == null || !unit.text.trim().equals("分")) continue;
            PageModel.Bounds b = unit.bounds;
            if (b.x() > a.x() && b.left >= a.right - h / 3 && b.left - a.right <= h
                    && Math.abs(a.y() - b.y()) <= h / 2) return true;
        }
        return false;
    }

    private void index(List<PageModel.Line> grades) {
        grades.sort(Comparator.comparingInt(line -> line.bounds.y()));
        int grade = 0;
        for (int i = 0; i < sentences.size(); i++) {
            PageModel.Line card = sentences.get(i);
            positions.merge(card.text, i, (a, b) -> -1);
            while (grade < grades.size() && grades.get(grade).bounds.y() < card.bounds.top) grade++;
            int compatible = 0;
            String points = "";
            for (int j = grade; j < grades.size() && grades.get(j).bounds.y() <= card.bounds.bottom; j++) {
                PageModel.Line candidate = grades.get(j);
                // 多行卡片的文本框可能横跨整个卡片。分数必须在文本右侧或靠近文本框最右端。
                int rightBand = card.bounds.left + (card.bounds.right - card.bounds.left) * 4 / 5;
                if (candidate.bounds.left < card.bounds.right && candidate.bounds.x() < rightBand) continue;
                compatible++;
                points = candidate.text.replaceFirst("\\s*分$", "");
            }
            if (compatible > 1 || compatible == 1 && TrainingScore.percentage(points)<0) {
                inconsistent = true;
                auditNotes.add("badGrade=" + card.text + "|compatible=" + compatible + "|points=" + points);
            }
            if (compatible == 1) {
                cardPoints.put(card.text, points);
                if (!points.matches("0+(?:\\.0+)?")) visibleScores.put(card.text, points);
            }
        }
    }

    private static boolean inCard(PageModel.Line line, PageModel.Line sentence, int end) {
        return line.bounds.y() >= sentence.bounds.bottom && line.bounds.y() < end;
    }

    private static void add(List<PageModel.Line> lines, PageModel.Line candidate) {
        if (!candidate.enabled) return;
        for (PageModel.Line current : lines) {
            if (Math.abs(current.bounds.y() - candidate.bounds.y()) <= 2
                    && Math.abs(current.bounds.x() - candidate.bounds.x()) <= 2) return;
        }
        lines.add(candidate);
    }
}
