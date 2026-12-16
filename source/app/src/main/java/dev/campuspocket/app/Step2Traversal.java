package dev.campuspocket.app;

import java.util.*;

/** One top-anchored traversal. Accessibility action IDs are regenerated on every capture. */
final class Step2Traversal {
    enum Boundary { EDGE, MORE, UNKNOWN }
    enum Move { RETRY, CONTINUE, TOP, BOTTOM, STOP }
    private final List<String> rows = new ArrayList<>();
    private final List<String> fingerprints = new ArrayList<>();
    private List<String> frame = Collections.emptyList();
    private int offset, stationary, failures, direction, total, window = -1;
    private boolean moving, anchored;
    private boolean progressed;
    private long unresolvedAt = -1;

    void reset() {
        rows.clear();
        fingerprints.clear();
        frame = Collections.emptyList();
        offset = total = stationary = failures = direction = 0;
        moving = anchored = progressed = false;
        window = -1;
        unresolvedAt = -1;
    }

    // Do not lose a previous count on a page where the heading has scrolled away.
    boolean count(int expected) {
        if (expected < 0 || expected > 0 && total > 0 && total != expected) return false;
        if (expected > 0) total = expected;
        return total == 0 || rows.size() <= total;
    }

    boolean retrying() { return stationary + failures > 0; }

    Move scroll(int dir, Step2Scroll.Result result, Boundary edge) {
        return scroll(dir, result, edge, false);
    }

    Move scroll(int dir, Step2Scroll.Result result, Boundary edge, boolean atTopEvidence) {
        if (direction != dir) { direction = dir; failures = stationary = 0; }
        if (result == Step2Scroll.Result.MOVED) {
            failures = stationary = 0;
            progressed = true;
            moving = dir > 0;
            if (dir < 0) anchored = false;
            return Move.CONTINUE;
        }
        if (result != Step2Scroll.Result.STILL) {
            // 手势回调未送达等失败情况不算到底，有限重试后停止。
            stationary = 0;
            return ++failures >= 2 ? Move.STOP : Move.RETRY;
        }
        // 手势已送达且位置纹丝不动：累计“不动”次数再判定到达边界。
        // U校园 WebView 的滚动动作列表不可靠（恒报 down=true / up=false），不能只看 EDGE：
        // - 节点报 EDGE：连续 2 次不动即到边界；
        // - 节点报 MORE/UNKNOWN：本轮出现过真实位移（说明手势有效）时，连续 3 次不动判边界；
        // - 向上滚且列表标题就在首句卡片正上方（atTopEvidence）：页面本来就在顶部，
        //   WebView 偶发把 up 也报成 true 时仍可安全认定起点，2 次不动判 TOP；
        //   从未位移过且无顶部证据则无法区分到底还是手势被吞，按失败处理两次后停止。
        int needed;
        if (edge == Boundary.EDGE) needed = 2;
        else if (progressed) needed = 3;
        else if (dir < 0 && atTopEvidence) needed = 2;
        else {
            stationary = 0;
            return ++failures >= 2 ? Move.STOP : Move.RETRY;
        }
        stationary++;
        failures = 0;
        if (stationary < needed) return Move.RETRY;
        stationary = failures = 0;
        if (dir > 0) return Move.BOTTOM;
        anchored = moving = false;
        return Move.TOP;
    }

    static List<String> visible(SpeakingCards cards, PageModel.Bounds view) {
        List<String> lines = new ArrayList<>();
        for (PageModel.Line l : cards.sentences)
            if (fullyVisible(l, view)) lines.add(l.text);
        return lines;
    }

    /**
     * 完整可见才算可见：被视口边缘裁切的展开卡片只能读到屏内片段，
     * 会把句子解析成截断文本；等滚到完整可见时再纳入行列表，避免跨屏文本不一致。
     */
    static boolean fullyVisible(PageModel.Bounds b, PageModel.Bounds view) {
        return b != null && b.bottom > b.top && b.top >= view.top && b.bottom <= view.bottom - 1;
    }

    /**
     * 视口底边把卡片/文字裁掉时，WebView 有时只暴露截断的半句（例如
     * "Also, putting on hanfu is like stepping"），但节点外框仍落在视口内。
     * 这种半句若被纳入帧，下一页变成完整句后 bind 会因文本不一致永久失败。
     * 因此没有句末标点的行，只有离视口底边足够远时才按完整可见处理。
     */
    static boolean fullyVisible(PageModel.Line line, PageModel.Bounds view) {
        if (line == null || !fullyVisible(line.bounds, view)) return false;
        String text = line.text == null ? "" : line.text.trim();
        boolean terminal = text.matches("(?s).*[.!?…。！？][’'\"”]?$");
        return terminal || line.bounds.bottom <= view.bottom - 48;
    }

    // Exactly one possible alignment with the previous viewport is required.
    // A jump with no overlap, backward drift or two possible offsets is unsafe.
    boolean bind(List<String> next, int currentWindow) {
        if (next.isEmpty() || new HashSet<>(next).size() != next.size()
                || window != -1 && window != currentWindow) return false;
        int base = 0;
        if (anchored) {
            int matches = 0;
            for (int shift = 0; shift < (moving ? frame.size() : 1); shift++) {
                int n = Math.min(frame.size() - shift, next.size());
                if (!frame.subList(shift, shift + n).equals(next.subList(0, n))) continue;
                base = offset + shift;
                matches++;
            }
            if (matches != 1) return false;
        }
        if (total > 0 && base + next.size() > total) return false;
        for (int i=0; i<next.size() && base+i<rows.size(); i++)
            if (!rows.get(base+i).equals(next.get(i))) return false;
        // Hash each prefix once. Memory and hashing cost stay linear in the list length.
        while (rows.size() < base+next.size()) {
            String text = next.get(rows.size()-base);
            String previous = rows.isEmpty() ? "" : fingerprints.get(rows.size()-1);
            fingerprints.add(Step2Checkpoint.digest(previous+"|"+(rows.size()+1)+"|"+text));
            rows.add(text);
        }
        frame = new ArrayList<>(next);
        offset = base;
        window = currentWindow;
        anchored = true;
        moving = false;
        unresolvedAt = -1;
        return true;
    }

    boolean canRescan(long now) {
        if (unresolvedAt < 0) unresolvedAt = now;
        // 给 WebView 卡片渲染、分数加载留足时间（原来 2.2 秒太短，真机稍慢就暂停）。
        return now - unresolvedAt < 15000;
    }

    String key(String text) {
        int i = frame.indexOf(text);
        return i < 0 ? "" : (offset+i+1) + "|" + text;
    }

    boolean sameFrame(SpeakingCards cards, PageModel.Bounds view) {
        if (!anchored || cards == null || view == null) return false;
        List<String> live = visible(cards,view);
        if (live.isEmpty() || live.size()!=new HashSet<>(live).size()) return false;
        // Expansion can push a suffix below the viewport. Require the original
        // top anchor and an identical sequence through the last common row.
        int n = Math.min(frame.size(),live.size());
        return frame.subList(0,n).equals(live.subList(0,n));
    }

    boolean covered(Set<String> verified) {
        if (!anchored || moving || rows.isEmpty() || offset + frame.size() != rows.size()
                || total > 0 && total != rows.size()) return false;
        for (int i=0; i<rows.size(); i++)
            if (!verified.contains((i+1)+"|"+rows.get(i))) return false;
        return true;
    }

    List<String> prefixes() { return Collections.unmodifiableList(fingerprints); }

    String prefix(String key) {
        int index = Integer.parseInt(key.substring(0,key.indexOf('|')));
        return fingerprints.get(index-1);
    }
}
