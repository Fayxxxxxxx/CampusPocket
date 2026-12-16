package dev.campuspocket.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 前台常驻服务：让系统把 App 当成"正在运行"，减少 HyperOS/ColorOS 后台清理导致掉线。
 */
public final class KeepAliveService extends Service {
    private static final String CHANNEL = "campuspocket_alive";
    private static final int ID = 20261;

    static void start(Context context) {
        try {
            Intent intent = new Intent(context, KeepAliveService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (RuntimeException failure) {
            android.util.Log.w("CPB-T", "keepalive_start_failed", failure);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null && Build.VERSION.SDK_INT >= 26) {
                NotificationChannel channel = new NotificationChannel(CHANNEL, "校园随练运行中",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            builder.setContentTitle("校园随练")
                    .setContentText("口语训练助手运行中")
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setOngoing(true);
            startForeground(ID, builder.build());
        } catch (RuntimeException failure) {
            android.util.Log.e("CPB-T", "keepalive_foreground_failed", failure);
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
