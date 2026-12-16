package dev.campuspocket.app;

import java.util.LinkedHashSet;
import java.util.Set;

/** Pure scheduling decisions, separate from Android gestures and audio callbacks. */
final class Step2Sweep {
    enum Decision { COMPLETE, REWIND, TAKE_OVER }
    final Set<String> seen = new LinkedHashSet<>(), verified = new LinkedHashSet<>(),
            deferred = new LinkedHashSet<>(), timeouts = new LinkedHashSet<>(),
            unavailable = new LinkedHashSet<>(), low = new LinkedHashSet<>();
    int rounds;

    void reset() {
        seen.clear(); verified.clear(); deferred.clear();
        timeouts.clear(); unavailable.clear(); low.clear(); rounds=0;
    }

    void confirm(String key) {
        verified.add(key);
        deferred.remove(key);
    }

    boolean observe(TrainingPage page, PageModel.Bounds view, Step2Traversal path, TrainingScore scores) {
        SpeakingCards cards=page.cards;
        for (PageModel.Line row : cards.sentences) {
            if (!Step2Traversal.fullyVisible(row.bounds, view)) continue;
            String id=path.key(row.text);
            if (id.isEmpty() || cards.ambiguous(row.text)) return false;
            seen.add(id);
            boolean current=row==cards.current;
            String value=current ? page.state.score : cards.visibleScore(row.text);
            if (verified.contains(id) && !low.contains(id) && scores.belowStep2(value)) return false;
            if ((!current || page.scored()) && scores.step2Pass(value)) confirm(id);
        }
        return true;
    }

    private boolean needs(String key) {
        return !key.isEmpty() && !verified.contains(key) && !deferred.contains(key)
                && !timeouts.contains(key) && !unavailable.contains(key);
    }

    PageModel.Line pending(SpeakingCards cards, PageModel.Bounds view, Step2Traversal path) {
        if (cards.current!=null && needs(path.key(cards.current.text))) return cards.current;
        for (PageModel.Line row : cards.sentences)
            if (row.bounds.y()>view.top && row.bounds.y()<view.bottom && needs(path.key(row.text))) return row;
        return null;
    }

    Decision atBottom(Step2Traversal path) {
        if (!timeouts.isEmpty() || !unavailable.isEmpty()) return Decision.TAKE_OVER;
        if (verified.containsAll(seen) && path.covered(verified)) return Decision.COMPLETE;
        if (rounds>=2) return Decision.TAKE_OVER;
        rounds++;
        deferred.clear();
        return Decision.REWIND;
    }
}
