package io.sunset.heartpair;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

final class Notices {
    static final String HEART = "heart_v1", SERVICE = "receive_v1";
    static final int SERVICE_ID = 1;
    private static final int HEART_ID = 2;

    private Notices() {}

    static void create(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        NotificationChannel listening = new NotificationChannel(SERVICE, "后台接收状态", NotificationManager.IMPORTANCE_LOW);
        listening.setSound(null, null);
        listening.enableVibration(false);
        listening.setShowBadge(false);
        NotificationChannel heart = new NotificationChannel(HEART, "心动提醒", NotificationManager.IMPORTANCE_DEFAULT);
        heart.setSound(null, null);
        heart.setVibrationPattern(new long[] {0, 240});
        heart.enableVibration(true);
        manager.createNotificationChannel(listening);
        manager.createNotificationChannel(heart);
    }

    static boolean canReceive(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        NotificationChannel heart = manager.getNotificationChannel(HEART);
        return manager.areNotificationsEnabled() && heart != null &&
                heart.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean canListen(Context c) {
        NotificationChannel status = c.getSystemService(NotificationManager.class).getNotificationChannel(SERVICE);
        return canReceive(c) && status != null && status.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static PendingIntent open(Context c) {
        return PendingIntent.getActivity(c, 1, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Notification service(Context c) {
        Intent action = new Intent(c, ReceiveService.class).setAction(ReceiveService.STOP);
        PendingIntent stop = PendingIntent.getService(c, 2, action, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, SERVICE)
                .setSmallIcon(R.drawable.ic_heart).setContentTitle("两个人的心动")
                .setContentText("已开启后台接收 · 点此打开应用")
                .setContentIntent(open(c)).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "暂停接收", stop).build()).build();
    }

    static void heart(Context c) {
        Notification.Builder note = new Notification.Builder(c, HEART).setSmallIcon(R.drawable.ic_heart)
                .setContentTitle("收到一份心动").setContentText("对方轻轻点了你一下。")
                .setContentIntent(open(c)).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setWhen(System.currentTimeMillis()).setShowWhen(true);
        boolean direct = HeartVibration.compatibility(c);
        if (direct) {
            // Silence this child only. The explicit notification-usage pulse supplies the feedback once.
            note.setGroup("heart_compat").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
        }
        c.getSystemService(NotificationManager.class).notify(HEART_ID, note.build());
        if (direct) HeartVibration.request(c);
    }

    static void clearHeart(Context c) {
        c.getSystemService(NotificationManager.class).cancel(HEART_ID);
    }
}
