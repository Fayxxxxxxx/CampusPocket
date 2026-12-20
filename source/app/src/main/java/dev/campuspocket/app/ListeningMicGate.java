package dev.campuspocket.app;

/** 等录音状态稳定后再开口，避免 WebView 启动麦克风时截断词首。 */
final class ListeningMicGate {
    static final int WAIT=0, PLAY=1, RETRY=2;
    long start, ready;
    void begin(long now) { start=now; ready=-1; }
    int check(long now,boolean recordingText,boolean mic) {
        if (mic || recordingText) {
            if (ready<0) ready=now;
            if (now-start>=1500 && now-ready>=650) return PLAY;
        } else ready=-1;
        return now-start>=6000 ? RETRY : WAIT;
    }
    static boolean visible(int top,int bottom,int height) {
        return bottom>top && top>height*.40 && bottom<=height*.865;
    }
}
