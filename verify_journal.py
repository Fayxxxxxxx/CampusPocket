from pathlib import Path
import subprocess, tempfile

root = Path(__file__).parent
app = root / 'source/app/src/main/java/dev/campuspocket/app'
code = '''package dev.campuspocket.app;

import java.util.*;

class JournalCheck {
    public static void main(String[] args) {
        // 往返：中文、换行、竖线和空字段
        String material = "听力材料\\n第一部分 | 原文 & 测试";
        String answers = "1. A\\n2. B";
        ListeningJournal.Entry first = new ListeningJournal.Entry(
                1000L, "Pre-listening 90/100 While-listening 80/100", "正常",
                material, answers, "第1题 讲解", "已停止听力训练。");
        String stored = ListeningJournal.append("", first);
        String singleStored = stored;
        List<ListeningJournal.Entry> parsed = ListeningJournal.parse(stored);
        assert parsed.size() == 1;
        ListeningJournal.Entry got = parsed.get(0);
        assert got.time == 1000L;
        assert got.report.equals(first.report);
        assert got.quality.equals("正常");
        assert got.material.equals(material);
        assert got.answers.equals(answers);
        assert got.errors.equals("第1题 讲解");
        assert got.stopReason.equals("已停止听力训练。");
        assert got.hasDetail() && got.hasReport();

        // 新记录在前，最多保留 30 条
        for (int i = 1; i <= 35; i++) {
            stored = ListeningJournal.append(stored, new ListeningJournal.Entry(
                    1000L + i, "报告 " + i, "", "", "", "", ""));
        }
        parsed = ListeningJournal.parse(stored);
        assert parsed.size() == ListeningJournal.LIMIT;
        assert parsed.get(0).time == 1035L;
        assert parsed.get(parsed.size() - 1).time == 1006L;
        assert ListeningJournal.parse(stored).size() == 30;

        // 损坏的行跳过，不影响其余记录
        String damaged = "bad-line\\n" + stored + "\\nv1|broken";
        assert ListeningJournal.parse(damaged).size() == 30;
        assert ListeningJournal.parse(null).isEmpty();
        assert ListeningJournal.parse("").isEmpty();
        assert ListeningJournal.append(null, first).equals(singleStored);

        // 单条过长内容截断，避免偏好设置无限膨胀
        char[] huge = new char[25000];
        Arrays.fill(huge, 'a');
        ListeningJournal.Entry longEntry = new ListeningJournal.Entry(
                7L, new String(huge), "", new String(huge), new String(huge), new String(huge), "");
        assert longEntry.material.length() == 20000;
        assert longEntry.report.length() == 2000;
        assert longEntry.answers.length() == 6000;

        // 仅停止的记录也能回放，摘要取停止原因
        ListeningJournal.Entry stopped = new ListeningJournal.Entry(
                2000L, "", "", "", "", "", "页面超过 95 秒没有进展");
        assert !stopped.hasReport() && !stopped.hasDetail();
        assert ListeningJournal.summary(stopped).contains("页面超过 95 秒没有进展");
        String summary = ListeningJournal.summary(new ListeningJournal.Entry(
                3000L, new String(huge), "", "", "", "", ""));
        assert summary.length() <= 121 && summary.endsWith("…");

        // 导出文本包含关键字段
        String export = ListeningJournal.exportText(stored, 5000L);
        assert export.contains("校园随练 · 听力复盘");
        assert export.contains("共 30 轮（新→旧）");
        assert export.contains("报告 35");
        ListeningJournal.Entry detail = new ListeningJournal.Entry(
                4000L, "报告A", "评价A", "原文A", "作答A", "错题A", "停止A");
        String single = ListeningJournal.exportText(ListeningJournal.append("", detail), 6000L);
        for (String part : new String[]{"报告A", "评价A", "原文A", "作答A", "错题A", "停止A"}) {
            assert single.contains(part);
        }
        assert ListeningJournal.exportText("", 1L).contains("共 0 轮");

        // 复盘作用域兼容
        assert ReviewScope.matches("While-listening 80/100", "听力材料\\n原文", true);
        assert !ReviewScope.matches("While-listening 80/100", "视听原文\\n原文", true);
        assert ReviewScope.matches("While-watching 80/100", "视听原文\\n原文", true);
        assert !ReviewScope.matches("While-listening 80/100", "听力材料\\n原文", false);
        assert !ReviewScope.matches("While-listening 80/100", "", true);
        System.out.println("PASS journal");
    }
}
'''

with tempfile.TemporaryDirectory() as tmp:
    folder = Path(tmp)
    (folder / 'JournalCheck.java').write_text(code, encoding='utf-8')
    subprocess.run(['javac', '-encoding', 'UTF-8', '-d', tmp,
                    str(app / 'ListeningJournal.java'), str(app / 'ReviewScope.java'),
                    str(folder / 'JournalCheck.java')], check=True)
    subprocess.run(['java', '-ea', '-cp', tmp, 'dev.campuspocket.app.JournalCheck'], check=True)
