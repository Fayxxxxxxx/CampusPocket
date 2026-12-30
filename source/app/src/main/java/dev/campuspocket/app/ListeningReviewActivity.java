package dev.campuspocket.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 本机听力复盘：按轮查看报告、原文、作答与错题，支持复制和导出 TXT。 */
public final class ListeningReviewActivity extends Activity {
    private static final int EXPORT_REQUEST = 91;
    private Store store;
    private LinearLayout list;
    private TextView feedback;
    private final Set<Integer> expanded = new HashSet<>();
    private String pendingExport = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        LinearLayout root = Ui.column(this);
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xffe9ecff, 0xfff7f8fc, 0xffffffff}));
        ScrollView screen = new ScrollView(this);
        screen.setFillViewport(true);
        LinearLayout body = Ui.column(this);
        Ui.pad(body, 20, 42, 28);
        screen.addView(body);
        root.addView(screen, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        body.addView(Ui.button(this, "返回校园随练", false, this::finish));
        Ui.gap(body, 18);
        body.addView(Ui.text(this, "听力复盘", 29, Ui.INK, true));
        Ui.gap(body, 7);
        body.addView(Ui.text(this, "本机保存最近 " + ListeningJournal.LIMIT
                + " 轮报告、原文、作答和停止原因，按时间从新到旧排列。", 13, Ui.SUB, false));
        Ui.gap(body, 14);

        LinearLayout actions = Ui.row(this);
        Ui.stretch(actions, Ui.button(this, "复制全部", false, this::copyAll));
        Ui.spaceX(actions, 8);
        Ui.stretch(actions, Ui.button(this, "导出 TXT", false, this::exportAll));
        body.addView(actions);
        Ui.gap(body, 9);
        LinearLayout manage = Ui.row(this);
        Ui.stretch(manage, Ui.button(this, "清空记录", false, this::confirmClear));
        body.addView(manage);
        Ui.gap(body, 9);
        feedback = Ui.text(this, "", 13, Ui.SUB, false);
        body.addView(feedback);
        Ui.gap(body, 14);

        list = Ui.column(this);
        body.addView(list);
        refresh();
    }

    private void refresh() {
        list.removeAllViews();
        String stored = store.prefs.getString(ListeningJournal.KEY, "");
        List<ListeningJournal.Entry> entries = ListeningJournal.parse(stored);
        if (entries.isEmpty()) {
            String legacy = legacyText();
            if (legacy.isEmpty()) {
                LinearLayout card = Ui.card(this);
                card.addView(Ui.text(this, "暂无复盘记录", 17, Ui.INK, true));
                Ui.gap(card, 8);
                card.addView(Ui.text(this, "完成一轮听力训练或停止训练后，会在这里生成记录。", 13, Ui.SUB, false));
                list.addView(card);
            } else {
                LinearLayout card = Ui.card(this);
                card.addView(Ui.text(this, "旧版复盘记录", 17, Ui.INK, true));
                Ui.gap(card, 8);
                addSelectable(card, legacy);
                list.addView(card);
                feedback.setText("仅检测到旧版复盘记录");
                return;
            }
            feedback.setText("暂无复盘记录");
            return;
        }
        feedback.setText("共 " + entries.size() + " 条记录");
        for (int i = 0; i < entries.size(); i++) addEntryCard(entries.get(i), i);
    }

    private void addEntryCard(ListeningJournal.Entry entry, int index) {
        LinearLayout card = Ui.card(this);
        boolean open = expanded.contains(index);
        card.addView(Ui.text(this, "记录 " + (index + 1) + " · "
                + ListeningJournal.formatTime(entry.time), 15, Ui.INK, true));
        Ui.gap(card, 7);
        if (!entry.quality.isEmpty()) {
            card.addView(Ui.text(this, entry.quality, 13, Ui.AMBER, false));
            Ui.gap(card, 5);
        }
        if (!entry.stopReason.isEmpty()) {
            card.addView(Ui.text(this, "停止原因：" + entry.stopReason, 13, Ui.RED_DARK, false));
            Ui.gap(card, 5);
        }
        if (open) {
            if (!entry.report.isEmpty()) addSection(card, "报告", entry.report);
            if (!entry.material.isEmpty()) addSection(card, "原文", entry.material);
            if (!entry.answers.isEmpty()) addSection(card, "作答", entry.answers);
            if (!entry.errors.isEmpty()) addSection(card, "错题 / 讲解", entry.errors);
        } else {
            addSelectable(card, ListeningJournal.summary(entry));
        }
        if (entry.hasDetail() || entry.hasReport()) {
            Ui.gap(card, 9);
            card.addView(Ui.button(this, open ? "收起" : "查看本轮", false, () -> {
                if (open) expanded.remove(index);
                else expanded.add(index);
                refresh();
            }));
        }
        Ui.gap(list, 12);
        list.addView(card);
    }

    private void addSection(LinearLayout card, String title, String value) {
        Ui.gap(card, 8);
        card.addView(Ui.text(this, title, 13, Ui.INK, true));
        Ui.gap(card, 4);
        addSelectable(card, value.trim());
    }

    private void addSelectable(LinearLayout card, String value) {
        TextView body = Ui.text(this, value, 13, Ui.SUB, false);
        body.setTextIsSelectable(true);
        card.addView(body);
    }

    private String legacyText() {
        String report = store.prefs.getString("review_report", "");
        String material = store.prefs.getString("review_material", "");
        boolean linked = store.prefs.getBoolean("review_linked", true);
        boolean matched = ReviewScope.matches(report, material, linked);
        String answers = matched ? store.prefs.getString("review_answers", "暂无")
                : "本轮未取得匹配的原文与作答记录。";
        if (!matched) material = "";
        String stop = store.prefs.getString("review_stop", "");
        String history = store.prefs.getString("review_history", "");
        String recovery = store.prefs.getString("review_recovery", "");
        String errors = store.prefs.getString("review_errors", "");
        if (stop.isEmpty() && history.isEmpty() && report.isEmpty() && recovery.isEmpty()
                && errors.isEmpty() && material.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        if (!stop.isEmpty()) out.append(stop).append('\n');
        out.append("最近五轮（新到旧）\n").append(history.isEmpty() ? (report.isEmpty() ? "暂无" : report) : history);
        out.append("\n最新纠错记录\n").append(recovery.isEmpty() ? "暂无" : recovery);
        out.append("\nPost 讲解\n").append(errors.isEmpty() ? "暂无" : errors);
        out.append("\n本轮答题记录\n").append(answers);
        if (!material.isEmpty()) out.append("\n\n").append(material);
        return out.toString().trim();
    }

    private String allText() {
        String stored = store.prefs.getString(ListeningJournal.KEY, "");
        if (!ListeningJournal.parse(stored).isEmpty()) {
            return ListeningJournal.exportText(stored, System.currentTimeMillis());
        }
        return legacyText();
    }

    private void copyAll() {
        String text = allText();
        if (text.isEmpty()) {
            feedback.setText("没有可复制的复盘记录。");
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            feedback.setText("当前系统不支持剪贴板。");
            return;
        }
        clipboard.setPrimaryClip(ClipData.newPlainText("听力复盘", text));
        feedback.setText("已复制全部复盘记录。");
    }

    private void exportAll() {
        String text = allText();
        if (text.isEmpty()) {
            feedback.setText("没有可导出的复盘记录。");
            return;
        }
        pendingExport = text;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType("text/plain")
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_TITLE, "听力复盘.txt");
        try {
            startActivityForResult(picker, EXPORT_REQUEST);
        } catch (ActivityNotFoundException error) {
            feedback.setText("当前手机无法打开文件保存界面。");
        }
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空听力复盘？")
                .setMessage("将删除本机保存的全部听力复盘记录与旧版复盘缓存，不影响 U校园 数据。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    store.prefs.edit()
                            .remove(ListeningJournal.KEY)
                            .remove("review_history").remove("review_report")
                            .remove("review_material").remove("review_answers")
                            .remove("review_errors").remove("review_recovery")
                            .remove("review_stop").remove("review_linked")
                            .apply();
                    expanded.clear();
                    refresh();
                    feedback.setText("已清空听力复盘记录。");
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != EXPORT_REQUEST) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            pendingExport = "";
            feedback.setText("已取消导出。");
            return;
        }
        Uri uri = data.getData();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "w")) {
            if (out == null) throw new java.io.IOException("无法打开目标文件。");
            out.write(pendingExport.getBytes(StandardCharsets.UTF_8));
            out.flush();
            feedback.setText("听力复盘已导出。");
            Toast.makeText(this, "听力复盘已导出。", Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            feedback.setText("未能保存复盘文件，请重试。");
        } finally {
            pendingExport = "";
        }
    }
}
