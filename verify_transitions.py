from pathlib import Path
import subprocess,tempfile
j=Path(__file__).parent/'source/app/src/main/java/dev/campuspocket/app'
code="""package dev.campuspocket.app;
import java.util.*;
class CheckPhases {
    static ListeningPage parse(String... labels) {
        List<PageModel.Line> lines=new ArrayList<>();
        for(String text:labels) lines.add(new PageModel.Line(lines.size(),text,true,false,false,false,false));
        return ListeningPage.read(lines);
    }
    public static void main(String[] args) {
        // 来自真机最后一题选完后的页面，标题是 While，按钮中有 Post。
        ListeningPage stalled=parse("While-listening", "While", "Post", "第3题", "进入Post-listening");
        assert stalled.kind==ListeningPage.Kind.WHILE && stalled.enterPost!=null;
        assert parse("While-watching","进入Post-watching").kind==ListeningPage.Kind.WHILE;
        assert parse("Pre-listening","进入While-listening").kind==ListeningPage.Kind.PRE;
        assert parse("Post-listening","错题").kind==ListeningPage.Kind.POST;
        assert parse("训练报告","Pre-listening","While-listening","Post-listening").kind==ListeningPage.Kind.REPORT;
        assert parse("第3题","进入 Post-listening").kind==ListeningPage.Kind.WHILE;
        System.out.println("PASS 6 phase transitions");
    }
}"""
with tempfile.TemporaryDirectory() as d:
 f=Path(d)/'CheckPhases.java'
 f.write_text(code,'utf8')
 subprocess.run(['javac','-J-Duser.language=en','-sourcepath',str(j.parents[2]),'-encoding','utf8','-d',d,str(j/'PageModel.java'),str(j/'ListeningPage.java'),str(f)],check=True)
 subprocess.run(['java','-ea','-cp',d,'dev.campuspocket.app.CheckPhases'],check=True)
