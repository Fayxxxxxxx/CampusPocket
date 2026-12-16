package dev.campuspocket.app;

import java.util.LinkedHashMap;
import java.util.Map;

/** 手势回调说明系统是否接收滑动。句子与位置的稳定变化才说明列表已经移动。 */
final class Step2Scroll {
    enum Result { WAIT, MOVED, STILL, FAILED, UNSAFE }

    private Map<String,Integer> before, last;
    private long start, quiet;
    private int tolerance, direction;

    void reset() { before = last = null; }

    void start(SpeakingCards cards, PageModel.Bounds view, long now, int dir) {
        direction = dir;
        tolerance = Math.max(8, (view.bottom - view.top) / 100);
        before = last = positions(cards, view);
        start = quiet = now;
    }

    Result inspect(SpeakingCards cards, PageModel.Bounds view, long now, Boolean delivered) {
        Map<String,Integer> frame = positions(cards, view);
        if (before == null || frame.isEmpty() || before.isEmpty()) return Result.WAIT;
        if (!same(last, frame)) { last = frame; quiet = now; }
        if (now - start < 800 || now - quiet < 320) return Result.WAIT;
        if (frame.size() != Step2Traversal.visible(cards,view).size()) return Result.UNSAFE;
        if (!same(before, frame)) {
            // Anchors must not travel against the requested gesture. A missing
            // callback is harmless when an actual displacement can be verified.
            for (Map.Entry<String,Integer> anchor : before.entrySet()) {
                Integer y = frame.get(anchor.getKey());
                if (y != null && direction * (y-anchor.getValue()) > tolerance) return Result.UNSAFE;
            }
            return Result.MOVED;
        }
        // 没有位置变化时绝不能用回调丢失推断到底。允许换一个起点重试。
        if (delivered == null && now - start < 1900) return Result.WAIT;
        return Boolean.TRUE.equals(delivered) ? Result.STILL : Result.FAILED;
    }

    private Map<String,Integer> positions(SpeakingCards cards, PageModel.Bounds view) {
        Map<String,Integer> result = new LinkedHashMap<>();
        for (PageModel.Line line : cards.sentences) {
            if (!Step2Traversal.fullyVisible(line.bounds, view)) continue;
            result.put(line.text, line.bounds.y() - view.top);
        }
        return result;
    }

    private boolean same(Map<String,Integer> a, Map<String,Integer> b) {
        if (!a.keySet().equals(b.keySet())) return false;
        for (String key : a.keySet()) if (Math.abs(a.get(key) - b.get(key)) > tolerance) return false;
        return true;
    }
}