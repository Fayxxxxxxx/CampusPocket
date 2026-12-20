package dev.campuspocket.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 视频进度在控制条收起后可能消失，记住已看到的时长，忽略下面的要点时间戳。 */
final class WatchPlayback {
    static final int WAIT=0, PLAY=1, END=2, NO_AUDIO=3, UNCERTAIN=4;
    private static final Pattern TIME=Pattern.compile("(\\d{1,2}):([0-5]\\d)");
    private int duration, high;
    private long doneAt=-1;
    private boolean started;
    private final boolean quiz;
    WatchPlayback() { this(false); }
    WatchPlayback(boolean quiz) { this.quiz=quiz; }

    static boolean atStart(String label) {
        Matcher m=TIME.matcher(label);
        return m.find() && m.group().equals("00:00") && m.find();
    }

    private int progress(String label) {
        String bar=label.replaceAll("[\\s\\u00a0]+","");
        int mark=bar.indexOf("要点1");
        if(mark>=0) bar=bar.substring(0,mark).replaceFirst("\\d{2}:\\d{2}$","");
        Matcher m=TIME.matcher(bar);
        if(!m.find()) return -1;
        int pos=60*Integer.parseInt(m.group(1))+Integer.parseInt(m.group(2));
        if(!m.find()) return -1;
        int total=60*Integer.parseInt(m.group(1))+Integer.parseInt(m.group(2));
        if(total==0 || total<pos || (duration>0 && duration!=total)) return -1;
        duration=total;
        high=Math.max(high,pos);
        return pos;
    }

    boolean manual(long elapsed,long silence) {
        return silence>=1800 && elapsed>=3000 && (duration==0 || elapsed+750>=duration*1000L);
    }

    int observe(String label,boolean next,boolean playing,long elapsed,long silence) {
        int pos=progress(label);
        if(!started) {
            // 刚获得内录时容许自动播放先启动，绝不把其他应用的音轨当成已播放。
            if(silence>=0 || playing || pos>0) started=true;
            else if(elapsed>=1200) { started=true; return PLAY; }
            else return WAIT;
        }
        if(silence<0) return elapsed>=30000 ? NO_AUDIO : WAIT;
        // 重播选择题时没有下一步按钮，必须确认视频已到结尾，不能用答题状态推断。
        if(quiz) next=duration>0 && (pos==duration || (high>=duration-3 && (pos==0 || pos<0)));
        if(!next || playing || silence<1500) doneAt=-1;
        else if(doneAt<0) doneAt=elapsed;
        boolean enough=duration==0 || elapsed+750>=1000L*duration;
        boolean complete=duration>0 && (pos==duration || (pos==0 && high>0 && high>=duration-3));
        if(doneAt>=0 && elapsed-doneAt>=800 && enough && (complete || silence>=12000)) return END;
        if(silence>=45000 && (duration==0 || elapsed>=duration*1000L+25000)) return UNCERTAIN;
        return WAIT;
    }
}
