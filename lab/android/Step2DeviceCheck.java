package dev.campuspocket.app;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;

/** Runs against the installed base.apk on ART with constructed Android accessibility nodes. */
public final class Step2DeviceCheck {
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        System.out.println("PASS " + message);
    }
    static PageModel.Line row(int y,String text) {
        return new PageModel.Line(y,text,true,false,false,false,false,true,
                new PageModel.Bounds(15,y,420,y+40));
    }
    public static void main(String[] args) {
        System.out.println("Android API " + android.os.Build.VERSION.SDK_INT);
        List<PageModel.Line> lines=Arrays.asList(row(10,"范例学习"),row(55,"跟读以下句子。"),
            row(120,"Where do you come from?"),row(200,"We like to play tennis."));
        PageModel.Bounds bounds=new PageModel.Bounds(0,98,480,800);
        SpeakingCards cards=SpeakingCards.read(lines);
        check(cards!=null && cards.sentences.size()==2 && !cards.unresolved(bounds),"Android sentence parser");
        AccessibilityNodeInfo node=AccessibilityNodeInfo.obtain();
        node.setBoundsInScreen(new Rect(0,98,480,800));
        node.setScrollable(true);
        CampusService.Capture capture=new CampusService.Capture(PageModel.read(lines,false),
                new HashMap<Integer,AccessibilityNodeInfo>(),lines,Collections.singletonList(node),null,1,"fixture");
        check(CampusService.trainingBoundary(capture,cards,bounds,1)==Step2Traversal.Boundary.UNKNOWN,"no action: unknown");
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        check(CampusService.trainingBoundary(capture,cards,bounds,1)==Step2Traversal.Boundary.MORE,"forward enabled: not bottom");
        check(CampusService.trainingBoundary(capture,cards,bounds,-1)==Step2Traversal.Boundary.EDGE,"only forward: top");
        node.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        check(CampusService.trainingBoundary(capture,cards,bounds,-1)==Step2Traversal.Boundary.MORE,"both actions: middle");
        node.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        check(CampusService.trainingBoundary(capture,cards,bounds,1)==Step2Traversal.Boundary.EDGE,"only backward: bottom");
        Step2Traversal path=new Step2Traversal();
        check(path.bind(Arrays.asList("A","B","C"),1),"initial viewport");
        String first=path.key("A");
        path.scroll(1,Step2Scroll.Result.MOVED,Step2Traversal.Boundary.MORE);
        check(path.bind(Arrays.asList("B","C","A"),1) && !first.equals(path.key("A")),"cross-page equal text has independent key");
        check(!path.covered(new HashSet<String>(Arrays.asList(first,path.key("B"),path.key("C")))),"ungraded duplicate prevents completion");
        Step2Result take=new Step2Result();
        long before=take.begin(first,1,"77");
        long after=take.begin(path.key("A"),1,"77");
        check(!take.sent(before) && take.sent(after) && !take.sent(after),"stale and duplicate tickets rejected");
        node.recycle();
        System.out.println("PASS ART 10 checks");
    }
}
