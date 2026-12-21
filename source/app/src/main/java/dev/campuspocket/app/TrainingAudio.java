package dev.campuspocket.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

final class TrainingAudio {
    interface Listener {
        void ready(int durationMs);
        default void playbackStarted(String device) {}
        default void playbackRecovery(String detail) {}
        void done();
        void error(String message);
    }

    private final Context context;
    private final Handler ui;
    private final float speed;
    private final Store.Voice voice;
    private final Listener listener;
    private File file;
    private TextToSpeech tts;
    private Boolean englishReady;
    private boolean retriedSilent, pendingInteractive;
    private int ttsSession;
    private MediaPlayer player;
    private int generation;
    private int preparedDuration;
    private float appliedRate = 1f;
    private String preparedText = "";
    private boolean playing, useSystemVoice, startDelayReported;
    /** 朗读语音自身响度太低：在 MediaPlayer 上开系统响度增强，不改系统媒体音量档位。 */
    private LoudnessEnhancer loudness;
    private static final int TTS_LOUDNESS_GAIN_MB = 600;
    private long playbackStartedAt, inactiveAt;
    private boolean outputReported;
    private final Runnable timeout = () -> fail(voiceDescription() + "准备超时。");
    private final Runnable pollPlayback = this::checkPlayback;

    TrainingAudio(Context context, Handler ui, float speed, Store.Voice voice, Listener listener) {
        this.context = context;
        this.ui = ui;
        this.speed = speed;
        this.voice = voice;
        this.listener = listener;
    }

    // 个人音色 ID 丢失（例如重装）时，用 SiliconFlow 预置音色兜底，
    // 避免退回到"系统 TTS"——部分手机的系统 TTS 初始化失败会完全没声音。
    // 女声在 U校园 评测中准确率更高（男声低频多、识别率低）。
    private static final String PRESET_VOICE = "FunAudioLLM/CosyVoice2-0.5B:anna";

    boolean usingPersonalVoice() { return !useSystemVoice && !voice.key.isEmpty(); }

    boolean isPlaying() { return playing; }

    private boolean presetFallback;

    /** 个人音色生成失败时改用预置音色重试（系统 TTS 在部分手机初始化失败，不能作为回退）。 */
    void switchToPresetVoice() {
        stop();
        presetFallback = true;
    }

    private Store.Voice renderVoice() {
        return (presetFallback || voice.id.isEmpty())
                ? new Store.Voice(PRESET_VOICE, voice.key) : voice;
    }

    void switchToSystemVoice() {
        stop();
        useSystemVoice = true;
    }

    String voiceDescription() { return usingPersonalVoice() ? "个人音色" : "系统英语语音"; }

    /** 已准备音频的时长（毫秒），用于计算一次性长按的时长。 */
    int preparedDurationMs() { return preparedDuration; }

    void warmUp() {
        if (usingPersonalVoice() || tts != null || englishReady != null) return;
        int session = ++ttsSession;
        try {
            tts = new TextToSpeech(context, result -> ui.post(() -> {
                if (session != ttsSession || tts == null) return;
                try {
                    englishReady = result == TextToSpeech.SUCCESS
                            && ((retriedSilent && tts.setLanguage(Locale.UK) >= 0) || tts.setLanguage(Locale.US) >= 0);
                } catch (RuntimeException unavailable) {
                    englishReady = false;
                }
                if (file != null) synthesize(generation, preparedText);
            }));
        } catch (RuntimeException e) {
            englishReady = false;
        }
    }

    void prepare(String text, boolean interactive) {
        prepare(text,interactive,false);
    }

    private void prepare(String text,boolean interactive,boolean retry) {
        retriedSilent=retry;
        pendingInteractive=interactive;
        if (player != null && preparedDuration > 0 && !playing && text.equals(preparedText)) {
            try {
                int ticket = generation;
                ui.postDelayed(timeout, 3500);
                player.setOnSeekCompleteListener(p -> {
                    if (ticket != generation) return;
                    ui.removeCallbacks(timeout);
                    p.setOnSeekCompleteListener(null);
                    listener.ready(preparedDuration);
                });
                player.seekTo(0);
                return;
            } catch (RuntimeException ignored) {
                // A player that cannot be rewound is rebuilt.
            }
        }
        resetPlayback();
        preparedText = text;
        int ticket = generation;
        // 个人音色：VoiceClient 连接 6s + 读取 15s，再加静音检测与 MediaPlayer 准备，interactive 需留出余量（原 22s 偏紧）。
        ui.postDelayed(timeout, usingPersonalVoice() ? (interactive ? 30000 : 90000) : (interactive ? 10000 : 18000));
        try {
            file = File.createTempFile("training-voice-", ".wav", context.getCacheDir());
            if (usingPersonalVoice()) {
                File output = file;
                ModelClient.WORK.execute(() -> {
                    try {
                        VoiceClient.render(renderVoice(), text, output, interactive);
                        verifyAudio(output, ticket);
                    } catch (Exception error) {
                        output.delete();
                        ui.post(() -> { if (ticket == generation) fail("个人音色生成失败：" + ModelClient.message(error)); });
                    }
                });
                return;
            }
            warmUp();
            if (englishReady != null) synthesize(ticket, text);
        } catch (Exception error) {
            fail("无法准备朗读音频。");
        }
    }

    private void synthesize(int ticket, String text) {
        if (ticket != generation) return;
        if (!Boolean.TRUE.equals(englishReady)) {
            fail("请在 Android 文字转语音设置中安装英语语音。");
            return;
        }
        tts.setSpeechRate(retriedSilent ? 1f : speed);
        // 一些引擎对孤立短词返回静音。仅补句末标点，不额外朗读提示语。
        if(retriedSilent && text.matches("(?s).*[a-zA-Z0-9]$")) text+=".";
        String utterance = "training-" + ticket;
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) {
                if (utterance.equals(id)) ui.post(() -> {
                    if (ticket == generation && file != null) {
                        File output = file;
                        ModelClient.WORK.execute(() -> verifyAudio(output, ticket));
                    }
                });
            }
            @Override public void onError(String id) {
                if (utterance.equals(id)) ui.post(() -> { if (ticket == generation) fail("系统未能生成英语语音。"); });
            }
        });
        if (tts.synthesizeToFile(text, new Bundle(), file, utterance) != TextToSpeech.SUCCESS) {
            fail("系统未能生成英语语音。");
        }
    }

    private void verifyAudio(File output, int ticket) {
        try {
            boolean silent = output.length() <= 44 || TrainingWave.silent16Bit(output);
            ui.post(() -> {
                if (ticket != generation) {
                    output.delete();
                } else if (silent && !usingPersonalVoice() && !retriedSilent) {
                    String phrase=preparedText;
                    boolean interactive=pendingInteractive;
                    // 建立新会话，旧回调不再能触发本次录音。只在本机重试一次。
                    stop();
                    listener.playbackRecovery("系统朗读无声，正在重新生成英语语音…");
                    prepare(phrase,interactive,true);
                } else if (silent && !usingPersonalVoice()) {
                    fail("系统英语连续两次无声，未启动录音。请在「API 与语音」试听系统英语，或配置「我的音色」。");
                } else if (silent) fail("个人音色返回静音，未启动录音，请检查语音服务。");
                else preparePlayer(ticket);
            });
        } catch (IOException error) {
            ui.post(() -> { if (ticket == generation) fail("无法读取生成的语音文件。"); });
        }
    }

    private void preparePlayer(int ticket) {
        if (ticket != generation) return;
        try {
            player = new MediaPlayer();
            try {
                LoudnessEnhancer effect = new LoudnessEnhancer(player.getAudioSessionId());
                try {
                    effect.setTargetGain(TTS_LOUDNESS_GAIN_MB);
                    effect.setEnabled(true);
                    loudness = effect;
                    Log.i("CPB-L", "朗读语音响度增强已启用（+" + (TTS_LOUDNESS_GAIN_MB / 100) + "dB）");
                } catch (RuntimeException unavailable) {
                    try { effect.release(); } catch (RuntimeException ignored) {}
                    loudness = null;
                }
            } catch (RuntimeException unavailable) {
                loudness = null;
            }
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            player.setDataSource(file.getAbsolutePath());
            player.setOnPreparedListener(p -> {
                if (ticket != generation) return;
                ui.removeCallbacks(timeout);
                int duration = 0;
                try {
                    duration = TrainingWave.wavDurationMs(file);
                } catch (IOException ignored) {
                }
                if (duration <= 0) duration = p.getDuration();
                // 时长明显异常（部分机型对合成 WAV 返回超大值）时不采用播放器数值。
                if (duration > 600000) duration = 0;
                if (duration > 0) {
                    duration = Math.round(duration / (usingPersonalVoice() ? speed : 1f));
                    preparedDuration = duration;
                    listener.ready(duration);
                }
                else fail("语音文件没有可用的时长。");
            });
            player.setOnCompletionListener(p -> {
                if (ticket == generation && playing) completePlayback();
            });
            player.setOnErrorListener((p, what, extra) -> {
                if (ticket == generation) fail("语音播放失败。");
                return true;
            });
            player.prepareAsync();
        } catch (IOException | RuntimeException e) {
            fail("无法打开生成的语音文件。");
        }
    }

    void play(boolean preferSpeaker) {
        try {
            AudioManager manager = context.getSystemService(AudioManager.class);
            if (manager != null && manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                fail("媒体音量为 0。");
                return;
            }
            if (preferSpeaker && manager != null && Build.VERSION.SDK_INT >= 28) {
                for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                    if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        try { player.setPreferredDevice(device); }
                        catch (RuntimeException unavailable) { /* Keep Android's default route. */ }
                        break;
                    }
                }
            }
            if (player == null || preparedDuration <= 0) {
                fail("音频没有准备完成，无法开始播放。");
                return;
            }
            startDelayReported = outputReported = false;
            inactiveAt = 0;
            playbackStartedAt = SystemClock.uptimeMillis();
            playing = true;
            player.start();
            float rate = usingPersonalVoice() ? speed : 1f;
            if (rate != appliedRate) {
                player.setPlaybackParams(player.getPlaybackParams().setSpeed(rate));
                appliedRate = rate;
            }
            if (playing) ui.post(pollPlayback);
        } catch (RuntimeException error) {
            fail("手机未能播放英语语音。");
        }
    }

    private void checkPlayback() {
        if (!playing || player == null) return;
        long now = SystemClock.uptimeMillis();
        try {
            int position = player.getCurrentPosition();
            if (position > 0 && !outputReported) {
                outputReported = true;
                listener.playbackStarted(outputDevice());
            }
            if (player.isPlaying()) {
                inactiveAt = 0;
            } else {
                if (inactiveAt == 0) inactiveAt = now;
                if (now - inactiveAt >= 1200) {
                    int duration = player.getDuration();
                    if (duration > 0 && position > 0 && duration - position <= 120) completePlayback();
                    else fail("播放器已停止且未播完，正在恢复本轮语音。");
                    return;
                }
            }
        } catch (RuntimeException unavailable) {
            // A failed observation doesn't imply playback stopped.
            inactiveAt = 0;
        }
        if (!outputReported && !startDelayReported && now - playbackStartedAt >= 3200) {
            startDelayReported = true;
            listener.playbackRecovery("正在等待播放器回报出声。");
        }
        if (playing) ui.postDelayed(pollPlayback, 350);
    }

    private String outputDevice() {
        AudioDeviceInfo device = Build.VERSION.SDK_INT >= 28 ? player.getRoutedDevice() : null;
        if (device == null) return "输出设备未确认";
        return device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ? "手机扬声器"
                : "其他音频设备（类型 " + device.getType() + "）";
    }

    private void completePlayback() {
        if (!playing) return;
        playing = false;
        ui.removeCallbacks(pollPlayback);
        listener.done();
    }

    private void fail(String text) {
        stop();
        listener.error(text);
    }

    void stop() {
        resetPlayback();
        ttsSession++;
        englishReady = null;
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
    }

    private void resetPlayback() {
        generation++;
        playing = false;
        preparedDuration = 0;
        appliedRate = 1f;
        preparedText = "";
        startDelayReported = false;


        ui.removeCallbacks(timeout);
        ui.removeCallbacks(pollPlayback);
        if (player != null) {
            player.release();
            player = null;
        }
        if (tts != null && Boolean.TRUE.equals(englishReady)) tts.stop();
        if (file != null) {
            file.delete();
            file = null;
        }
    }
}
