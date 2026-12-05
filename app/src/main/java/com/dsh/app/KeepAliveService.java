package com.dsh.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 前台服务：只为了让 App 在退到桌面/后台后不被系统回收，
 * 这样 proot/dsh、3090 桥和系统悬浮条才能继续工作。
 *
 * 通知上带一个「重启」动作：dsh 卡住时不用切回 App 里找按钮。
 */
public class KeepAliveService extends Service {
    private static final String CHANNEL = "dsh-run";
    private static final int NOTIFICATION_ID = 0x4453;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "DSH 运行状态",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent restart = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_RESTART, true);
        PendingIntent restartPending = PendingIntent.getActivity(this, 1, restart,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setContentTitle("FNDSH 运行中")
                .setContentText("dsh 服务在线（点此打开，或用「重启」重开 dsh）")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setContentIntent(open)
                .setPriority(Notification.PRIORITY_MIN)
                .addAction(new Notification.Action.Builder(null, "打开", open).build())
                .addAction(new Notification.Action.Builder(null, "重启", restartPending).build());
        startForeground(NOTIFICATION_ID, builder.build());
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
