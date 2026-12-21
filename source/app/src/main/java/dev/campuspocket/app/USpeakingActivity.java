package dev.campuspocket.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.FrameLayout;
import android.view.Gravity;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class USpeakingActivity extends Activity {
    private static final int EXPORT_REQUEST = 81;
    private Store store;
    private TextView status, feedback;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            String value = TrainingEdition.status(USpeakingActivity.this);
            if (!value.contentEquals(status.getText())) status.setText(value);
            ui.postDelayed(this, 750);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        KeepAliveService.start(this);
        store = new Store(this);
        show();
    }

    @Override protected void onResume() {
        super.onResume();
        refresh.run();
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    private void show() {
        LinearLayout root = Ui.column(this);
        // 全屏柔和渐变：顶部淡蓝紫 → 白色，卡片浮在上面（Now in Android 风格）
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xffe9ecff, 0xfff7f8fc, 0xffffffff}));

        ScrollView screen = new ScrollView(this);
        screen.setFillViewport(true);
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 20, 50, 28);
        screen.addView(body);
        root.addView(screen, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        // 顶部：标题 + 陪伴小猫
        LinearLayout topRow = Ui.row(this);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.text(this, "校园随练", 30, Ui.INK, true));
        Ui.gap(titles, 6);
        titles.addView(Ui.text(this, "U听说 · 逐句练习 6.1.1 测试版", 13, Ui.SUB, false));
        topRow.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        topRow.addView(new Ui.Cat(this),
                new LinearLayout.LayoutParams(Ui.dp(this, 86), Ui.dp(this, 86)));
        body.addView(topRow);
        Ui.gap(body, 16);

        body.addView(Ui.text(this, "离线英文转写已内置，只需配置文本模型。打开 U听力首页或当前题，点深色浮窗 → 开始听力训练。默认连续运行，点「连续」可选 1–5 轮。需要退出时点浮窗 → 停止听力训练。系统授权有效期间复用，无法确认题目时暂停。口语跟读请进入范例学习 Step 2。", 14, Ui.SUB, false));
        Ui.gap(body, 14);
        body.addView(Ui.button(this, "API 与语音", true, () -> startActivity(new Intent(this, TrainingSettingsActivity.class))));
        Ui.gap(body, 18);
        body.addView(Ui.button(this, "听力复盘", false, () -> {
            String material = store.prefs.getString("review_material", "");
            boolean matched=ReviewScope.matches(store.prefs.getString("review_report",""),material,
                    store.prefs.getBoolean("review_linked",true));
            String answers=matched ? store.prefs.getString("review_answers","暂无") : "本轮未取得匹配的原文与作答记录。";
            if(!matched) material="";
            new android.app.AlertDialog.Builder(this).setTitle("听力复盘")
                    .setMessage(store.prefs.getString("review_stop", "") + "\n最近五轮（新到旧）\n"
                    + store.prefs.getString("review_history", store.prefs.getString("review_report", "暂无"))
                    + "\n最新纠错记录\n" + store.prefs.getString("review_recovery", "") + "\nPost 讲解\n" + store.prefs.getString("review_errors", "")
                    + "\n本轮答题记录\n" + answers
                    + "\n\n" + material).setPositiveButton("关闭", null).show();
        }));
        Ui.gap(body, 14);
        LinearLayout monitor = Ui.card(this);
        monitor.addView(Ui.sectionTitle(this, "wave", "实时监测"));
        Ui.gap(monitor, 9);
        status = Ui.text(this, CampusService.observedPage(), 14, Ui.INK, false);
        monitor.addView(status);
        Ui.gap(monitor, 14);
        monitor.addView(Ui.button(this, "打开 U校园", true, this::openCampus));
        Ui.gap(monitor, 8);
        monitor.addView(Ui.button(this, "打开无障碍设置", false, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (ActivityNotFoundException error) {
                feedback.setText("请在手机系统设置搜索「无障碍」。");
            }
        }));
        body.addView(monitor);
        Ui.gap(body, 14);
        LinearLayout capture = Ui.card(this);
        capture.addView(Ui.sectionTitle(this, "list", "真机诊断"));
        Ui.gap(capture, 9);
        capture.addView(Ui.text(this, "遇到卡住或点错时，请先停止训练，再保存诊断包。训练日志包含阶段、句序、动作结果与评分，不记录朗读原文。", 14, Ui.SUB, false));
        Ui.gap(capture, 12);
        capture.addView(Ui.button(this, "保存最近的诊断包", false, this::chooseDestination));
        Ui.gap(capture, 10);
        feedback = Ui.text(this, "", 13, Ui.GREEN, false);
        feedback.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        capture.addView(feedback);
        body.addView(capture);
        Ui.gap(body, 14);

        LinearLayout policy = Ui.card(this);
        policy.addView(Ui.sectionTitle(this, "tune", "逐句练习"));
        Ui.gap(policy, 8);
        String[] items = {
                "只练 Step 2 可使用系统英语语音，无需文本模型密钥。练完留在当前页。",
                "已达标的句子自动跳过。每句本轮最多录三次，目标分可在「API 与语音」调整。",
                "没确认开麦或新评分时，保留当前页。通过浮窗可查看原因或停止。",
                "完整训练会按当前配置生成语音并操作录音、提交和翻页。请只在允许辅助的练习中使用。",
                "训练会播放声音。音量过低时临时提高到约 35%，结束后恢复。"
        };
        for (String item : items) {
            policy.addView(Ui.text(this, "• " + item, 13, Ui.SUB, false));
            Ui.gap(policy, 5);
        }
        body.addView(policy);

        Ui.gap(body, 18);
    }

    private void openCampus() {
        String target = CampusApp.preferred(this, store.lastCampus());
        if (target == null || !CampusApp.launch(this, target)) {
            feedback.setText("无法从这里打开 U校园，可从手机桌面打开已安装的官方 U校园。");
        }
    }

    private void chooseDestination() {
        if (!USpeakingDiagnostics.hasSession(this)) {
            feedback.setText("先展开浮窗，记录一页 U听说。");
            return;
        }
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "U听说-真机诊断.zip");
        try {
            startActivityForResult(picker, EXPORT_REQUEST);
        } catch (ActivityNotFoundException error) {
            feedback.setText("当前手机无法打开文件保存界面。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT_REQUEST || result != RESULT_OK || data == null || data.getData() == null) return;
        feedback.setText("正在整理诊断包…");
        USpeakingDiagnostics.export(this, data.getData(), success -> {
            if (!isDestroyed()) feedback.setText(success ? "诊断包已保存。" : "未能保存诊断包，请重试。");
        });
    }
}
