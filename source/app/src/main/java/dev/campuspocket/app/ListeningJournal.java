package dev.campuspocket.app;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 本机听力复盘日志：按轮保存报告、原文、作答、错题与停止原因。
 * 纯 Java 实现，不依赖 Android API，便于离线回归。
 * 存储格式为每行一条：v1|时间|报告|评价|原文|作答|错题|停止原因，字段用 Base64URL 编码。
 */
final class ListeningJournal {
    static final String KEY = "listening_journal_v1";
    static final int LIMIT = 30;
    private static final String VERSION = "v1";
    private static final int TRANSCRIPT_LIMIT = 20000;
    private static final int TEXT_LIMIT = 6000;
    private static final int REPORT_LIMIT = 2000;
    private static final int NOTE_LIMIT = 1000;

    static final class Entry {
        final long time;
        final String report;
        final String quality;
        final String material;
        final String answers;
        final String errors;
        final String stopReason;

        Entry(long time, String report, String quality, String material,
              String answers, String errors, String stopReason) {
            this.time = time;
            this.report = cut(report, REPORT_LIMIT);
            this.quality = cut(quality, NOTE_LIMIT);
            this.material = cut(material, TRANSCRIPT_LIMIT);
            this.answers = cut(answers, TEXT_LIMIT);
            this.errors = cut(errors, TEXT_LIMIT);
            this.stopReason = cut(stopReason, NOTE_LIMIT);
        }

        boolean hasDetail() {
            return !material.isEmpty() || !answers.isEmpty() || !errors.isEmpty();
        }

        boolean hasReport() {
            return !report.isEmpty();
        }
    }

    private ListeningJournal() {}

    static String append(String stored, Entry entry) {
        if (entry == null) return stored == null ? "" : stored;
        List<Entry> entries = parse(stored);
        List<Entry> next = new ArrayList<>();
        next.add(entry);
        for (Entry item : entries) {
            if (next.size() >= LIMIT) break;
            next.add(item);
        }
        return serialize(next);
    }

    static List<Entry> parse(String stored) {
        List<Entry> entries = new ArrayList<>();
        if (stored == null || stored.isEmpty()) return entries;
        for (String line : stored.split("\n")) {
            if (entries.size() >= LIMIT) break;
            Entry entry = decodeLine(line);
            if (entry != null) entries.add(entry);
        }
        return entries;
    }

    static String serialize(List<Entry> entries) {
        StringBuilder out = new StringBuilder();
        if (entries == null) return "";
        int count = 0;
        for (Entry entry : entries) {
            if (entry == null || count >= LIMIT) continue;
            if (out.length() > 0) out.append('\n');
            out.append(encodeLine(entry));
            count++;
        }
        return out.toString();
    }

    private static String encodeLine(Entry entry) {
        return VERSION
                + '|' + encode(Long.toString(entry.time))
                + '|' + encode(entry.report)
                + '|' + encode(entry.quality)
                + '|' + encode(entry.material)
                + '|' + encode(entry.answers)
                + '|' + encode(entry.errors)
                + '|' + encode(entry.stopReason);
    }

    private static Entry decodeLine(String line) {
        if (line == null) return null;
        String[] parts = line.split("\\|", -1);
        if (parts.length != 8 || !VERSION.equals(parts[0])) return null;
        try {
            long time = Long.parseLong(decode(parts[1]));
            return new Entry(time, decode(parts[2]), decode(parts[3]), decode(parts[4]),
                    decode(parts[5]), decode(parts[6]), decode(parts[7]));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        if (value == null || value.isEmpty()) return "";
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static String cut(String value, int max) {
        if (value == null) return "";
        String text = value.trim();
        return text.length() <= max ? text : text.substring(0, max);
    }

    static String formatTime(long time) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(time));
    }

    static String summary(Entry entry) {
        if (entry == null) return "";
        if (entry.hasReport()) {
            String report = entry.report.replaceAll("\\s+", " ").trim();
            if (report.length() > 120) report = report.substring(0, 120) + "…";
            return report;
        }
        return entry.stopReason.isEmpty() ? "未完成" : "未完成 · " + entry.stopReason;
    }

    static String exportText(String stored, long now) {
        return exportText(parse(stored), now);
    }

    static String exportText(List<Entry> entries, long now) {
        StringBuilder out = new StringBuilder();
        out.append("校园随练 · 听力复盘\n");
        out.append("导出时间：").append(formatTime(now)).append('\n');
        out.append("共 ").append(entries == null ? 0 : entries.size()).append(" 轮（新→旧）\n");
        if (entries == null || entries.isEmpty()) return out.toString();
        int index = 1;
        for (Entry entry : entries) {
            out.append("\n════════ 第 ").append(index++).append(" 条 ").append(formatTime(entry.time)).append('\n');
            if (!entry.report.isEmpty()) out.append("报告：").append(entry.report).append('\n');
            if (!entry.quality.isEmpty()) out.append("评价：").append(entry.quality).append('\n');
            if (!entry.stopReason.isEmpty()) out.append("停止：").append(entry.stopReason).append('\n');
            appendSection(out, "原文", entry.material);
            appendSection(out, "作答", entry.answers);
            appendSection(out, "错题 / 讲解", entry.errors);
        }
        return out.toString().trim() + "\n";
    }

    private static void appendSection(StringBuilder out, String title, String value) {
        if (value == null || value.trim().isEmpty()) return;
        out.append(title).append("：\n").append(value.trim()).append('\n');
    }
}
