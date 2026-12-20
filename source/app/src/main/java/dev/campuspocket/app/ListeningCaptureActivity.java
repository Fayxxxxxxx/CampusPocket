package dev.campuspocket.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

/**
 * U听力 音频内录授权窗口：
 * 1) 录音权限（AudioPlaybackCapture 需要）；
 * 2) 系统 MediaProjection「开始录制/共享屏幕」同意（Android 每次都要用户点）。
 * 授权完成后启动 PlaybackCapture 服务，回到 U校园 后由 ListeningTraining 接管播放。
 */
public final class ListeningCaptureActivity extends Activity {
    private static final int REQUEST_AUDIO_PERMISSION = 101;
    private static final int REQUEST_PROJECTION = 102;
    private Store store;
    private String targetPackage;
    private boolean automatic;
    private boolean courseAudio;
    private boolean noSilenceStop;
    private int duration;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Intent pendingService;
    private final Runnable launchCapture = this::launchCaptureNow;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        Intent intent = getIntent();
        targetPackage = intent == null ? null : intent.getStringExtra(CampusApp.EXTRA_PACKAGE);
        automatic = intent == null || intent.getBooleanExtra("automatic", true);
        courseAudio = intent == null || intent.getBooleanExtra("course_audio", true);
        noSilenceStop = intent != null && intent.getBooleanExtra("no_silence_stop", false);
        duration = intent == null ? -1 : intent.getIntExtra("duration", -1);
        if (Build.VERSION.SDK_INT < 29) {
            fail("系统音频采集需要 Android 10 或更新版本。");
            return;
        }
        if (targetPackage == null || !CampusApp.supports(targetPackage)) {
            targetPackage = CampusApp.preferred(this, store.lastCampus());
        }
        if (targetPackage == null) {
            fail("没有找到 U校园，请先安装并打开 U校园。");
            return;
        }
        TextView text = new TextView(this);
        text.setText("正在准备听力内录授权…\n\n请在弹出的系统窗口里允许「录音」权限，并选择开始录制 / 共享屏幕。");
        text.setGravity(Gravity.CENTER);
        text.setPadding(48, 48, 48, 48);
        setContentView(text);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_AUDIO_PERMISSION);
            return;
        }
        askProjection();
    }

    private void askProjection() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+ 支持直接指定“默认显示器/整个屏幕”，省掉每次在系统弹窗里
            // 手动把“共享一个应用”改成“共享整个屏幕”的步骤。
            try {
                startActivityForResult(manager.createScreenCaptureIntent(
                        MediaProjectionConfig.createConfigForDefaultDisplay()), REQUEST_PROJECTION);
                return;
            } catch (RuntimeException ignored) {
            }
        }
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_PROJECTION);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != REQUEST_AUDIO_PERMISSION) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) askProjection();
        else fail("需要录音权限才能采集 U校园播放的声音。");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != REQUEST_PROJECTION) return;
        if (result != RESULT_OK || data == null) {
            fail("已取消系统音频采集授权。");
            return;
        }
        if (!store.config().speechReady()) {
            fail("转写模型未配置，请先在「API 与语音」设置转写接口。");
            return;
        }
        pendingService = new Intent(this, PlaybackCapture.class)
                .putExtra("grant", data)
                .putExtra("prepare_only", getIntent()!=null && getIntent().getBooleanExtra("prepare_only",false))
                .putExtra("automatic", automatic)
                .putExtra("course_audio", courseAudio)
                .putExtra("no_silence_stop", noSilenceStop)
                .putExtra("duration", duration)
                .putExtra(CampusApp.EXTRA_PACKAGE, targetPackage);
        Log.i("CPB-L", "ListeningCaptureActivity: projection granted, waiting for resume");
        // onActivityResult 发生时本 Activity 还没真正回到前台；此时直接
        // startForegroundService 会被 MIUI 当成后台启动 FGS 拒绝。
        // 等 onPostResume / 重新获得窗口焦点时立刻启动，尽量在 App 还处于前台时
        // 调用 startForegroundService，避免后来被记为后台启动而失去麦克风访问权。
        main.removeCallbacks(launchCapture);
        main.postDelayed(launchCapture, 100);
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        if (pendingService != null) {
            Log.i("CPB-L", "ListeningCaptureActivity: onPostResume, starting capture now");
            main.removeCallbacks(launchCapture);
            launchCaptureNow();
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pendingService != null) {
            Log.i("CPB-L", "ListeningCaptureActivity: window focused, starting capture now");
            main.removeCallbacks(launchCapture);
            launchCaptureNow();
        }
    }

    @Override protected void onDestroy() {
        main.removeCallbacks(launchCapture);
        super.onDestroy();
    }

    private void launchCaptureNow() {
        Intent service = pendingService;
        if (service == null) return;
        pendingService = null;
        try {
            startForegroundService(service);
            Log.i("CPB-L", "ListeningCaptureActivity: startForegroundService(PlaybackCapture)");
        } catch (RuntimeException error) {
            Log.w("CPB-L", "ListeningCaptureActivity: startForegroundService failed", error);
            fail("无法启动音频采集：" + ModelClient.message(error));
            return;
        }
        store.prefs.edit().putString("listening_capture_result", "ok").apply();
        bringTargetToFront();
        finish();
    }

    /**
     * 授权页结束后主动把 U校园 任务切回前台。
     * 之前如果本应用的 USpeakingActivity 还在任务栈里，finish() 会把我们自己的界面露出来，
     * 训练就会误以为已经离开 U校园；这里明确用 U校园 的 launcher 把它的原任务顶回来。
     */
    private void bringTargetToFront() {
        if (targetPackage == null || targetPackage.isEmpty()) return;
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(targetPackage);
            if (launch == null) return;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(launch);
        } catch (RuntimeException ignored) {
        }
    }

    private void fail(String message) {
        pendingService = null;
        Log.i("CPB-L", "ListeningCaptureActivity fail: " + message);
        store.prefs.edit().putString("listening_capture_result", "cancel")
                .putString("capture_status", message)
                .putString("capture_signal", "cancel").apply();
        bringTargetToFront();
        finish();
    }
}
