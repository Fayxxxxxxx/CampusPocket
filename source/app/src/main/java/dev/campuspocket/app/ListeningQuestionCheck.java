package dev.campuspocket.app;

import java.util.*;
import java.util.regex.*;

/** 只用于 While 听录音选 A-D，题数来自导航、题干和转写，不写死四题。 */
final class ListeningQuestionCheck {
    private static final Pattern SPOKEN = Pattern.compile(
        "(?i)\\bquestion\\s*[.:#-]?\\s*([1-9]|one|two|three|four|five|six)(?![a-z0-9])");
    static int expected(List<PageModel.Line> lines,int width,int height,String transcript) {
        int count=0;
        Set<Integer> rail=new HashSet<>();
        for(PageModel.Line row:lines) {
            if(row==null || row.text==null || row.bounds==null) continue;
            PageModel.Bounds b=row.bounds;
            if(b.x()<width*0.89 || b.y()<height*0.14 || b.y()>height*0.83 || b.bottom<=b.top) continue;
            if(row.text.trim().matches("[1-9]")) rail.add(Integer.parseInt(row.text.trim()));
        }
        while(rail.contains(count+1)) count++;
        if(count<2) count=0;
        Matcher m=SPOKEN.matcher(transcript==null?"":transcript);
        List<String> words=Arrays.asList("zero","one","two","three","four","five","six");
        Set<Integer> questions=new HashSet<>();
        while(m.find()){
            String id=m.group(1).toLowerCase(Locale.ROOT);
            questions.add(id.length()==1 ? Integer.parseInt(id) : words.indexOf(id));
        }
        int spoken=0;
        while(questions.contains(spoken+1)) spoken++;
        if(questions.contains(4) && questions.size()>=2) spoken=Math.max(4,spoken);
        return Math.max(count,spoken);
    }
    static boolean valid(String answer) {
        if(answer==null) return false;
        String t=answer.trim();
        return !t.isEmpty() && !t.matches("[A-H]|第\\s*\\d+\\s*题|没有更多.*|进入.*|\\d|:|/|\\d+:\\d+");
    }
    static int missing(Map<Integer,Map<String,String>> items,int expected) {
        for(int i:items.keySet()) expected=Math.max(i,expected);
        if(expected<1) return 1;
        for(int i=1;i<=expected;i++) {
            Map<String,String> options=items.get(i);
            if(options==null) return i;
            for(String letter:Arrays.asList("A","B","C","D")) if(!valid(options.get(letter))) return i;
        }
        return 0;
    }
    // 无障碍树里还会列出被播放器遮住的选项。根据时间栏估算遮挡线，留出字母圆圈的半径。
    static int scrollForChoice(List<PageModel.Line> rows,PageModel.Bounds b,int width,int height) {
        // 选完最后一题后，进入 Post 按钮会把播放器从屏幕约 94% 高度顶到 83%。
        // 两种布局的最后一个 D 节点坐标相同，必须看本帧时间栏或按钮。
        int footer=(int)(height*.85);
        for(PageModel.Line row:rows) {
            if(row==null || row.text==null) continue;
            String text=row.text.trim();
            if(text.replace(" ","").startsWith("进入Post")) {
                footer=(int)(height*.74);
                if(row.bounds!=null && row.bounds.top>height*.7)
                    footer=Math.min(footer,row.bounds.top-width*30/100);
                continue;
            }
            if(row.bounds==null) continue;
            int y=row.bounds.y();
            if(y>height*.66 && y<=height && row.bounds.x()<width*.40
                    && (text.equals("/") || text.matches(".*[0-9]:[0-9]{2}\\s*/.*"))) {
                footer=Math.min(footer,y-width*17/100);
            }
        }
        if(b.y()+width/25>footer) return 1;
        if(b.y()-width/25<height*.15) return -1;
        return 0;
    }

    static boolean inView(PageModel.Bounds b,int height) {
        return b!=null && b.right>b.left && b.bottom>b.top && b.y()>=height*.16 && b.y()<=height*.84;
    }
}
