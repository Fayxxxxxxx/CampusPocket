package dev.campuspocket.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 全机媒体可能来自其他应用。核对播放器进度和按 U校园 UID 过滤后的实际采样。 */
final class ListeningPlaybackEnd {
    static final int WAIT=0, END=1, STALLED=2, UNKNOWN=3;
    private static final Pattern PAIR=Pattern.compile("(\\d{2}):([0-5]\\d)/(\\d{2}):([0-5]\\d)");
    private int duration=-1, last=-1, high;
    private long changed, candidate=-1, quietSince=-1;
    private boolean advanced;
    private boolean retried;

    void resumed(long now) { changed=now; retried=true; }
    boolean canFinishManually(long now,long elapsed,long lastVoice) {
        return lastVoice>0 && now-lastVoice>=1500
                && (duration<=0 || (elapsed+750>=duration*1000L && (last==0 || last>=duration-1)));
    }

    int observe(String display,long now,long elapsed,long lastVoice,boolean pagePlaying,boolean media) {
        Matcher m=PAIR.matcher(display.replaceAll("[\\s\\u00a0]+",""));
        int pos=-1, total=-1;
        if(m.find()){
            pos=Integer.parseInt(m.group(1))*60+Integer.parseInt(m.group(2));
            total=Integer.parseInt(m.group(3))*60+Integer.parseInt(m.group(4));
            if(total<1 || pos>total) { pos=-1; total=-1; }
        }
        if(total>0 && duration!=total) {
            duration=total;
            last=-1;
            high=0;
            advanced=false;
            candidate=quietSince=-1;
        }
        if(pos>=0 && pos!=last) {
            if(last>=0 && pos>last) advanced=true;
            high=Math.max(pos,high);
            last=pos;
            changed=now;
        }
        boolean quiet=lastVoice>0 && now-lastVoice>=1200;
        boolean atEnd=total>0 && (pos==total || (pos==0 && high>=total-3 && advanced));
        boolean longEnough=total>0 && elapsed>=1000L*total-750;
        boolean confirmed=quiet && longEnough && atEnd && !pagePlaying;
        if(confirmed) {
            if(candidate<0) candidate=now;
            if(now-candidate>=650) return END;
        } else candidate=-1;

        // 中途停止不能当作播完。其他应用仍在播放时也要能识别卡住的进度。
        if(pos>0 && pos<total-1 && now-changed>=10000 && quiet && now-lastVoice>=6500 && !pagePlaying)
            return STALLED;
        if(media || pagePlaying || (lastVoice>0 && !quiet)) quietSince=-1;
        else if(quietSince<0) quietSince=now;
        if(quietSince>=0 && now-quietSince>=10000 && quiet) {
            if(pos>0 && pos<total-1) return WAIT;
            if(duration>0 && (elapsed+1000<duration*1000L || (high>0 && high<duration-3))) return UNKNOWN;
            return END;
        }
        // 有些机型不暴露每一秒的进度。多等几秒再结合归零、时长及持续静音判定。
        if(!pagePlaying && total>0 && pos==0 && elapsed>=total*1000L+6000
                && quiet && now-lastVoice>=6000 && high==0 && !retried) return END;
        if(duration>0 && elapsed>=duration*1000L+35000 && quiet && now-lastVoice>=18000)
            return UNKNOWN;
        return WAIT;
    }
}
