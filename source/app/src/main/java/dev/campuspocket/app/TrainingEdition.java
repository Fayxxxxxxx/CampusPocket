package dev.campuspocket.app;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

/** 只比较本应用的两个安装版本，不记录其他应用的无障碍设置。 */
final class TrainingEdition {
    private static final String PERSONAL="dev.campuspocket.app.practice.local.r504";
    private static final String SHARED="dev.campuspocket.app.practice.share.r504";

    static String label(Context context) {
        return PERSONAL.equals(context.getPackageName()) ? "个人版" : "测试版";
    }

    static boolean otherConnected(Context context) {
        String other=PERSONAL.equals(context.getPackageName()) ? SHARED : PERSONAL;
        try {
            AccessibilityManager manager=(AccessibilityManager)context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if(manager!=null) for(AccessibilityServiceInfo info:manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                if(info.getResolveInfo()!=null && info.getResolveInfo().serviceInfo!=null
                        && other.equals(info.getResolveInfo().serviceInfo.packageName)
                        && CampusService.class.getName().equals(info.getResolveInfo().serviceInfo.name)) return true;
            }
        } catch(RuntimeException ignored) {}
        return false;
    }

    static String status(Context context) {
        String name=label(context);
        if(CampusService.connected()) {
            if(otherConnected(context)) return "两个版本的监测均已连接。使用"+name+"时，请先关闭另一版的监测。";
            return name+"监测已连接 · "+CampusService.observedPage();
        }
        try {
            String enabled=Settings.Secure.getString(context.getContentResolver(),Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            ComponentName own=new ComponentName(context,CampusService.class);
            if(enabled!=null) for(String id:enabled.split(":")) {
                if(own.equals(ComponentName.unflattenFromString(id)))
                    return name+"监测开关已开，服务尚未连接。若持续未连接，请在无障碍设置中关闭再开启本版监测。";
            }
        } catch(RuntimeException ignored) {}
        return "请在无障碍设置中启用"+name+"的 U听说监测。";
    }
}
