package dev.campuspocket.app;

/** 每个训练实例独立计数。课程入口、页面标题、相同的分数都不能证明是否为新一轮。 */
final class ListeningRoundGate {
    static final int ACCEPT=1, BACK=2, WAIT=3, STOP=4;
    private boolean practiced, opened, returning, saved;
    private long stableSince=-1, returnAt;
    private int stale;
    private String entry="";

    void activity() { if(!returning && !saved) practiced=true; }

    boolean ready(String label,long now,boolean continuation) {
        if(returning) {
            returning=false;
            stableSince=-1;
        }
        if(label.isEmpty()) { stableSince=-1; entry=""; return false; }
        if(stableSince<0 || !entry.equals(label)) { stableSince=now; entry=label; }
        long settling=stale>0 ? 3500L*stale : continuation ? 2600L : 600L;
        return now-stableSince>=settling;
    }

    void entered() {
        opened=true;
        practiced=false;
        stableSince=-1;
    }

    int report(long now) {
        if(saved) return STOP;
        if(returning) return now-returnAt<12000 ? WAIT : STOP;
        if(practiced) return ACCEPT;
        return opened && stale<2 ? BACK : STOP;
    }

    void back(long now) {
        stale++;
        returning=true;
        returnAt=now;
    }

    /** 只在同一窗口连续识别到已保存的报告时重试，不使用全局返回。 */
    static final class ReportExit {
        private final int window;
        private final String pkg, summary;
        private long next;
        private int attempts, stable;

        ReportExit(String pkg,int window,String summary,long now) {
            this.pkg=pkg;
            this.window=window;
            this.summary=summary;
            next=now+2500;
        }

        int retry(String currentPkg,int currentWindow,String currentSummary,long now) {
            if(currentWindow!=window || !pkg.equals(currentPkg) || !summary.equals(currentSummary)) {
                stable=0;
                return 0;
            }
            if(++stable<2 || now<next || attempts>=2) return 0;
            next=now+3500;
            stable=0;
            return ++attempts;
        }
    }

    boolean canSave() { return practiced && !returning && !saved; }
    void saved() { saved=true; }
}
