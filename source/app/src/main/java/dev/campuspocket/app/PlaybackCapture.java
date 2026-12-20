package dev.campuspocket.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

public final class PlaybackCapture extends Service {
    // 长听力和视频直接录为语音采样率。600 秒 PCM16 单声道约 19.2 MB，留足上传余量。
    static int sampleRate(boolean longAudio) { return longAudio ? 16000 : 44100; }
    static int maxSeconds(boolean course, boolean longAudio) {
        return course ? (longAudio ? 600 : 245) : LIMIT_SECONDS;
    }
    private static final int LIMIT_SECONDS = 120;
    static volatile boolean running;
    static volatile boolean finishing;
    /** 当前采集段最近一次采到声音的上电时间；媒体状态没识别到时用来避免误杀真实音频。 */
    static volatile long lastVoiceAt;
    private static PlaybackCapture instance;
    private volatile boolean shouldStop;
    private volatile boolean aborted;
    private boolean automatic;
    private boolean course;
    /** While 长对话可能自带十来秒的答题停顿，不能按静音自动结束，等训练层判断真正播完再停。 */
    private volatile boolean noSilenceStop;
    private String target;
    private int duration;
    private MediaProjection projection;
    private AudioPlaybackCaptureConfiguration audioConfig;
    private Store store;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public IBinder onBind(Intent intent) { return null; }

    static boolean courseActive() { return instance != null && instance.course; }

    static boolean voiceCaptured() { return lastVoiceAt > 0; }

    static boolean courseAuthorized(String pkg) {
        return courseActive() && pkg != null && pkg.equals(instance.target) && instance.projection != null;
    }

    static void closeCourse() {
        if (courseActive()) instance.cancelAuthorization();
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if ("stop".equals(intent.getAction())) {
            shouldStop = true;
            return START_NOT_STICKY;
        }
        if ("course_close".equals(intent.getAction())) {
            closeCourse();
            return START_NOT_STICKY;
        }
        if ("course_next".equals(intent.getAction())) {
            if (courseAuthorized(intent.getStringExtra(CampusApp.EXTRA_PACKAGE)) && !running && !finishing) {
                noSilenceStop = intent.getBooleanExtra("no_silence_stop", false);
                Log.i("CPB-Audio", "course_next noSilenceStop=" + noSilenceStop);
                beginSegment(intent.getIntExtra("duration", -1));
            } else if (course) {
                status("听力采集授权已结束，或上一段仍在转写。");
                signal("error");
            }
            return START_NOT_STICKY;
        }
        if (running || finishing) return START_NOT_STICKY;
        instance = this;
        store = new Store(this);
        automatic = intent.getBooleanExtra("automatic", false);
        course = automatic && intent.getBooleanExtra("course_audio", false);
        noSilenceStop = intent.getBooleanExtra("no_silence_stop", false);
        Log.i("CPB-Audio", "start automatic=" + automatic + " course=" + course
                + " noSilenceStop=" + noSilenceStop + " duration=" + intent.getIntExtra("duration", -1));
        if (Build.VERSION.SDK_INT < 29 || !store.config().captureReady()) {
            status("播放采集需 Android 10 及转写服务。");
            signal("error");
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Intent grant = Build.VERSION.SDK_INT >= 33
                    ? intent.getParcelableExtra("grant", Intent.class) : intent.getParcelableExtra("grant");
            target = intent.getStringExtra(CampusApp.EXTRA_PACKAGE);
            if (!CampusApp.supports(target)) throw new IOException("无法确定要采集的 U校园版本。");
            int uid = getPackageManager().getApplicationInfo(target, 0).uid;
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel("campus_audio", "听力采集",
                    NotificationManager.IMPORTANCE_LOW));
            Intent stop = new Intent(this, PlaybackCapture.class).setAction("stop");
            PendingIntent end = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(this, "campus_audio")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("正在采集 U校园播放声音")
                    .setContentText("听力播放结束后，点「停止并转写」。")
                    .setOngoing(true)
                    .addAction(new Notification.Action.Builder(null, "停止并转写", end).build())
                    .build();
            startForeground(8, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(Activity.RESULT_OK, grant);
            if (projection == null) throw new IOException("没有获得系统采集授权。");
            MediaProjection current = projection;
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    if (projection == current) {
                        projection = null;
                        signal("cancel");
                        cancelAuthorization();
                    }
                }
            }, main);
            audioConfig = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUid(uid)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            if (course && intent.getBooleanExtra("prepare_only",false)) {
                Log.i("CPB-Audio", "连续训练授权就绪，未开始采集");
                signal("authorized");
            } else beginSegment(intent.getIntExtra("duration", -1));
        } catch (Exception e) {
            status("无法启动播放采集。可改用导入音频。");
            signal("error");
            cancelAuthorization();
        }
        return START_NOT_STICKY;
    }

    private void beginSegment(int seconds) {
        final Store.Config config=store.config();
        final int rate=sampleRate(config.offlineEnglish() || (course && noSilenceStop));
        try {
            AudioFormat format = new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
            int buffer = Math.max(AudioRecord.getMinBufferSize(rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2, 16384);
            AudioRecord recorder = new AudioRecord.Builder().setAudioFormat(format)
                    .setBufferSizeInBytes(buffer).setAudioPlaybackCaptureConfig(audioConfig).build();
            shouldStop = false;
            aborted = false;
            duration = seconds;
            lastVoiceAt = 0;
            running = true;
            Log.i("CPB-Audio", "beginSegment rate="+rate+" duration=" + seconds + " automatic=" + automatic
                    + " course=" + course + " noSilenceStop=" + noSilenceStop);
            if (automatic) {
                status("正在等待 U校园播放。也可以手动点播放或从浮窗结束采集。");
            } else status("已授权。请在 U校园播放听力，结束后从浮窗停止并转写。");
            new Thread(() -> record(recorder,rate,config), "campus-audio").start();
        } catch (Exception e) {
            status("无法启动播放采集。可改用导入音频。");
            signal("error");
            cancelAuthorization();
        }
    }

    private void record(AudioRecord recorder,int rate,Store.Config config) {
        File temp = null;
        String signal = "error";
        try {
            temp = File.createTempFile("capture", ".wav", getCacheDir());
            int written = 0, peak = 0, voiced = 0, lastSound = 0;
            recorder.startRecording();
            signal("play");
            try (RandomAccessFile wav = new RandomAccessFile(temp, "rw")) {
                wav.setLength(44);
                wav.seek(44);
                byte[] bytes = new byte[8192];
                int limit = maxSeconds(course,noSilenceStop);
                String stopReason = "limit";
                while (!shouldStop && written < limit * rate * 2) {
                    int count = recorder.read(bytes, 0, bytes.length);
                    if (count < 0) {
                        stopReason = "read_error";
                        break;
                    }
                    int blockPeak = 0;
                    for (int i = 0; i + 1 < count; i += 2) {
                        int sample = (short) (((bytes[i + 1] & 255) << 8) | (bytes[i] & 255));
                        blockPeak = Math.max(blockPeak, Math.abs(sample));
                    }
                    wav.write(bytes, 0, count);
                    written += count;
                    peak = Math.max(peak, blockPeak);
                    if (blockPeak >= 64) {
                        lastSound = written;
                        voiced += count;
                        lastVoiceAt = SystemClock.uptimeMillis();
                    }
                    boolean autoStop = automatic && !noSilenceStop
                            && (((!course || duration <= 0) && voiced >= rate * 4
                                    && written - lastSound > rate * 14)
                                || (lastSound == 0 && written > rate * 40));
                    if (autoStop) {
                        stopReason = "silence";
                        break;
                    }
                }
                if (shouldStop && !"read_error".equals(stopReason)) stopReason = "manual";
                Log.i("CPB-Audio", "record end reason=" + stopReason + " automatic=" + automatic
                        + " course=" + course + " noSilenceStop=" + noSilenceStop
                        + " duration=" + duration + " writtenSec=" + (written / (rate * 2))
                        + " voicedSec=" + (voiced / (rate * 2))
                        + " silentSec=" + ((written - lastSound) / (rate * 2)));
                if (course && noSilenceStop && !"manual".equals(stopReason))
                    throw new IOException("音频采集中断或达到时长上限，未使用不完整录音");
                header(wav, written,rate);
            } finally {
                if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) recorder.stop();
                recorder.release();
            }
            finishing = true;
            running = false;
            if (!course) main.post(this::stopProjection);
            if (aborted) return;
            if (written < rate || peak < 24) throw new IOException("没有采集到 U校园声音。请确认已播放，或改用导入音频。");
            status(config.offlineEnglish()?"正在本机识别英文听力…":"正在转写 U校园听力…");
            String text = config.offlineEnglish()
                    ? OfflineEnglish.recognize(this,temp,()->aborted)
                    : ModelClient.transcribe(config, temp, "wav", "audio/wav");
            if (aborted) return;
            store.transcript(text);
            store.prefs.edit().putBoolean("attach_once", !course).apply();
            store.event("听力", "已转写 U校园播放声音并备好下一题原文");
            status("听力已转写，下次在浮窗处理题目时会自动附上原文。");
            signal = "ready";
        } catch (Exception e) {
            status(ModelClient.message(e));
        } finally {
            if (temp != null) temp.delete();
            final String result = signal;
            main.post(() -> {
                running = false;
                finishing = false;
                if (!aborted) signal(result);
                if (!course || aborted || !"ready".equals(result)) {
                    stopProjection();
                    stopSelf();
                }
            });
        }
    }

    static void header(RandomAccessFile file, int size,int rate) throws IOException {
        file.seek(0);
        file.writeBytes("RIFF");
        file.writeInt(Integer.reverseBytes(size + 36));
        file.writeBytes("WAVEfmt ");
        file.writeInt(Integer.reverseBytes(16));
        file.writeShort(Short.reverseBytes((short) 1));
        file.writeShort(Short.reverseBytes((short) 1));
        file.writeInt(Integer.reverseBytes(rate));
        file.writeInt(Integer.reverseBytes(rate * 2));
        file.writeShort(Short.reverseBytes((short) 2));
        file.writeShort(Short.reverseBytes((short) 16));
        file.writeBytes("data");
        file.writeInt(Integer.reverseBytes(size));
    }

    private void status(String message) {
        store.prefs.edit().putString("capture_status", message).apply();
    }

    private void signal(String event) {
        if (automatic) store.prefs.edit().putString("capture_signal", event).apply();
    }

    private void stopProjection() {
        if (projection != null) {
            MediaProjection old = projection;
            projection = null;
            old.stop();
        }
    }

    private void cancelAuthorization() {
        aborted = true;
        shouldStop = true;
        stopProjection();
        if (!running && !finishing) stopSelf();
    }

    @Override public void onDestroy() {
        shouldStop = true;
        aborted = true;
        stopProjection();
        if (instance == this) instance = null;
        super.onDestroy();
    }
}
