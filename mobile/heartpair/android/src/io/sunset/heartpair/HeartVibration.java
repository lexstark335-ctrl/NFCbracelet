package io.sunset.heartpair;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/** An opt-in, single motor pulse for devices that only show the heart notification. */
final class HeartVibration {
    private static final int DURATION_MS = 400;

    private static SharedPreferences settings(Context c) {
        return c.getSharedPreferences("heart_feedback", Context.MODE_PRIVATE);
    }

    static boolean compatibility(Context c) {
        return settings(c).getBoolean("direct_pulse", false);
    }

    static void setCompatibility(Context c, boolean enabled) {
        settings(c).edit().putBoolean("direct_pulse", enabled).apply();
    }

    // The local test and the actual paired receiver use the same policy and vibration usage.
    // A successful request does not tell us whether a physical motor moved.
    static String request(Context c) {
        try {
            NotificationManager notifications = c.getSystemService(NotificationManager.class);
            NotificationChannel channel = notifications.getNotificationChannel(Notices.HEART);
            if (!notifications.areNotificationsEnabled())
                return "请先允许本应用发送通知。";
            if (channel == null || channel.getImportance() < NotificationManager.IMPORTANCE_DEFAULT)
                return "请在「心动通知设置」把「心动提醒」设为提醒通知。";
            if (!channel.shouldVibrate())
                return "「心动提醒」的振动已关闭。请在「心动通知设置」打开振动。";
            if (notifications.getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL)
                return "请检查系统勿扰模式，关闭勿扰后再测试。";
            if (c.getSystemService(AudioManager.class).getRingerMode() == AudioManager.RINGER_MODE_SILENT)
                return "手机当前为静音。请切到振动或响铃模式后再试。";

            Vibrator motor = Build.VERSION.SDK_INT >= 31
                    ? c.getSystemService(VibratorManager.class).getDefaultVibrator()
                    : c.getSystemService(Vibrator.class);
            if (motor == null || !motor.hasVibrator())
                return "系统没有报告可用的振动马达。";
            VibrationEffect pulse = VibrationEffect.createOneShot(DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE);
            if (Build.VERSION.SDK_INT >= 33) {
                motor.vibrate(pulse, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION));
            } else {
                AudioAttributes usage = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                motor.vibrate(pulse, usage);
            }
            return null;
        } catch (RuntimeException unavailable) {
            return "系统未能接受这次振动请求，请检查系统的声音与振动设置。";
        }
    }

    private HeartVibration() {}
}
