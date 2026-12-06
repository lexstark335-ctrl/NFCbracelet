package io.sunset.heartpair;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import org.json.JSONException;

final class AppUpdates {
    private static final long INTERVAL = 15 * 60 * 1000L;
    private static final Executor NETWORK = Executors.newSingleThreadExecutor();
    private final Activity activity;
    private final Button banner, checkButton;
    private final SharedPreferences cache;
    private final String installed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timer = this::autoCheck;
    private ReleaseInfo latest;
    private boolean active, loading, showResult;

    AppUpdates(Activity activity) {
        this.activity = activity;
        try {
            installed = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException impossible) {
            throw new IllegalStateException(impossible);
        }
        cache = activity.getSharedPreferences("app_updates", Context.MODE_PRIVATE);
        String saved = cache.getString("version", "");
        if (ReleaseInfo.validVersion(saved)) latest = new ReleaseInfo(saved, cache.getString("notes", ""));
        banner = activity.findViewById(R.id.update_banner);
        checkButton = activity.findViewById(R.id.check_update);
        banner.setOnClickListener(v -> showUpdate());
        checkButton.setOnClickListener(v -> request(true));
    }

    void start() {
        active = true;
        renderBanner();
        autoCheck();
    }

    void stop() {
        active = false;
        showResult = false;
        resetButton();
        main.removeCallbacks(timer);
    }

    private void autoCheck() {
        if (!active) return;
        long age = System.currentTimeMillis() - cache.getLong("checked_at", 0);
        long delay = INTERVAL;
        if (age < 0 || age >= INTERVAL) request(false);
        else delay = INTERVAL - age;
        main.removeCallbacks(timer);
        main.postDelayed(timer, delay);
    }

    private void request(boolean manual) {
        if (manual) {
            showResult = true;
            checkButton.setEnabled(false);
            checkButton.setText("正在检查…");
        }
        if (loading) return;
        loading = true;
        NETWORK.execute(() -> {
            try {
                ReleaseInfo found = ReleaseInfo.fetch();
                main.post(() -> finish(found));
            } catch (IOException | JSONException problem) {
                main.post(() -> finish(null));
            }
        });
    }

    private void finish(ReleaseInfo found) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        loading = false;
        if (found != null) {
            latest = found;
            cache.edit().putString("version", found.version).putString("notes", found.notes)
                    .putLong("checked_at", System.currentTimeMillis()).apply();
            renderBanner();
        }
        boolean requested = showResult && active;
        showResult = false;
        resetButton();
        if (!requested) return;
        if (found == null) {
            new AlertDialog.Builder(activity).setTitle("暂时无法检查更新")
                    .setMessage("请检查网络后再试，也可以打开 GitHub 发布页查看。")
                    .setPositiveButton("重试", (d, i) -> request(true))
                    .setNeutralButton("发布页", (d, i) -> open(ReleaseInfo.RELEASES + "/latest"))
                    .setNegativeButton("关闭", null).show();
        } else if (isNewer()) {
            showUpdate();
        } else {
            boolean same = ReleaseInfo.compareVersions(found.version, installed) == 0;
            new AlertDialog.Builder(activity).setTitle(same ? "已是最新版本" : "当前版本已领先")
                    .setMessage(same ? "你正在使用 " + installed + "。" :
                            "当前安装 " + installed + "，最新公开版本为 " + found.version + "。")
                    .setPositiveButton("知道了", null).show();
        }
    }

    private void resetButton() {
        checkButton.setText("检查更新");
        checkButton.setEnabled(true);
    }

    private boolean isNewer() {
        return latest != null && ReleaseInfo.compareVersions(latest.version, installed) > 0;
    }

    private void renderBanner() {
        if (isNewer()) {
            banner.setText("发现新版本 " + latest.version + " · 查看更新");
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
    }

    private void showUpdate() {
        if (!isNewer()) return;
        ReleaseInfo release = latest;
        String message = "当前版本 " + installed;
        if (!release.notes.isEmpty()) message += "\n\n" + release.notes;
        new AlertDialog.Builder(activity).setTitle("发现新版本 " + release.version).setMessage(message)
                .setPositiveButton("下载更新", (d, i) -> open(release.downloadUrl()))
                .setNegativeButton("稍后", null).show();
    }

    private void open(String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException missing) {
            Toast.makeText(activity, "请安装浏览器后再打开下载链接。", Toast.LENGTH_LONG).show();
        }
    }
}
