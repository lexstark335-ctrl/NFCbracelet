package io.sunset.heartpair;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Switch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final int ASK_NOTIFICATIONS = 31;
    private static final ExecutorService SENDER = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::render;
    private Device device;
    private TextView note, status, receive, problem;
    private Button listen, send;
    private EditText peer;
    private boolean visible;
    private WebView gallery;
    private View pairing;
    private AlbumPage album;
    private AppUpdates updates;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.home);
        View screen = findViewById(R.id.root);
        if (Build.VERSION.SDK_INT >= 35) {
            screen.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
            screen.requestApplyInsets();
        }
        device = Device.get(this);
        Notices.create(this);
        note = findViewById(R.id.pair_note);
        status = findViewById(R.id.status);
        receive = findViewById(R.id.receive_state);
        problem = findViewById(R.id.problem);
        listen = findViewById(R.id.listen);
        send = findViewById(R.id.send);
        peer = findViewById(R.id.peer);
        gallery = findViewById(R.id.gallery);
        pairing = findViewById(R.id.screen);
        updates = new AppUpdates(this);
        album = new AlbumPage(this, gallery);
        findViewById(R.id.back_home).setOnClickListener(v -> showPairing(false));
        showPairing(saved != null && saved.getBoolean("pairing"));
        findViewById(R.id.copy).setOnClickListener(v -> copy());
        findViewById(R.id.connect).setOnClickListener(v -> confirmPair());
        send.setOnClickListener(v -> sendHeart());
        listen.setOnClickListener(v -> toggle());
        findViewById(R.id.settings).setOnClickListener(v -> openSettings());
        Switch vibrationMode = findViewById(R.id.compat_vibration);
        vibrationMode.setChecked(HeartVibration.compatibility(this));
        vibrationMode.setOnCheckedChangeListener((button, enabled) -> HeartVibration.setCompatibility(this, enabled));
        TextView vibrationResult = findViewById(R.id.vibration_result);
        findViewById(R.id.test_vibration).setOnClickListener(v -> {
            String reason = HeartVibration.request(this);
            vibrationResult.setText(reason == null
                    ? "已请求本机轻振一次。如果没有感觉，请检查系统的通知振动强度。" : reason);
        });
        findViewById(R.id.unpair).setOnClickListener(v -> unpair());
    }

    void showPairing(boolean show) {
        pairing.setVisibility(show ? View.VISIBLE : View.GONE);
        gallery.setVisibility(show ? View.GONE : View.VISIBLE);
        if (!show) {
            View focus = getCurrentFocus();
            if (focus != null) getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(focus.getWindowToken(), 0);
            gallery.requestFocus();
        }
    }

    void albumHeart() {
        if (device.paired()) sendHeart();
        else {
            showPairing(true);
            problem.setText("先和对方交换配对码，配对后就能发送心动。");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_VIEW.equals(intent.getAction()) ||
                android.nfc.NfcAdapter.ACTION_NDEF_DISCOVERED.equals(intent.getAction())) showPairing(false);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("pairing", pairing.getVisibility() == View.VISIBLE);
    }

    @Override public void onBackPressed() {
        if (pairing.getVisibility() == View.VISIBLE) showPairing(false);
        else super.onBackPressed();
    }

    @Override public void onStart() {
        super.onStart();
        visible = true;
        updates.start();
        device.prefs.registerOnSharedPreferenceChangeListener(this);
        render();
    }

    @Override public void onResume() {
        super.onResume();
        album.resume();
        if (device.enabled() && !Notices.canListen(this)) pauseListening();
        render();
    }

    @Override protected void onPause() {
        album.pause();
        super.onPause();
    }

    @Override public void onStop() {
        visible = false;
        updates.stop();
        device.prefs.unregisterOnSharedPreferenceChangeListener(this);
        handler.removeCallbacks(tick);
        super.onStop();
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (visible) render();
    }

    private void copy() {
        try {
            String code = device.ownCode();
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("心动配对码", code));
            problem.setText("已复制。请通过你信任的私聊发给对方。");
        } catch (Exception failure) { problem.setText("无法读取本机配对码，请再试一次。"); }
    }

    private void confirmPair() {
        final String code = peer.getText().toString().trim();
        if (code.isEmpty()) { peer.setError("请先粘贴对方的配对码"); return; }
        new AlertDialog.Builder(this).setTitle("与这位联系人配对？")
                .setMessage("请确认配对码来自对方本人。对方也要粘贴你的配对码，并在自己的手机上开启接收。")
                .setNegativeButton("取消", null).setPositiveButton("同意配对", (dialog, which) -> {
                    try {
                        device.pair(code);
                        peer.setText("");
                        problem.setText("");
                        render();
                    } catch (Exception invalid) {
                        problem.setText("配对失败。请粘贴对方完整的 HP1- 配对码，并确认没有使用自己的配对码。");
                    }
                }).show();
    }

    private void unpair() {
        new AlertDialog.Builder(this).setTitle("解除配对？")
                .setMessage("将关闭接收并更换本机配对码。再次配对时，两人都需要解除原配对并重新交换配对码。")
                .setNegativeButton("保留配对", null).setPositiveButton("解除配对", (dialog, which) -> {
                    try {
                        device.rotate();
                        stopService(new Intent(this, ReceiveService.class));
                        Notices.clearHeart(this);
                        problem.setText("已解除配对，本机配对码已更换。");
                        render();
                    } catch (Exception failure) { problem.setText("未能更换本机配对码，请再试一次。"); }
                }).show();
    }

    private void toggle() {
        if (device.enabled() && ReceiveService.running) { pauseListening(); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFICATIONS);
            return;
        }
        beginListening();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == ASK_NOTIFICATIONS && grants.length != 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
            beginListening();
        else if (request == ASK_NOTIFICATIONS)
            problem.setText("未开启接收。允许本应用显示通知后，再点「开启接收」。");
    }

    private void beginListening() {
        if (!device.paired()) return;
        if (!Notices.canListen(this)) {
            problem.setText("请在系统设置中允许本应用显示「心动提醒」和「后台接收状态」通知。");
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            return;
        }
        try {
            if (!device.enable()) throw new IllegalStateException();
            startForegroundService(new Intent(this, ReceiveService.class));
            problem.setText("");
            render();
        } catch (RuntimeException failure) {
            device.disable();
            problem.setText("后台接收未能启动，请回到此页面重试。");
        }
    }

    private void pauseListening() {
        device.disable();
        stopService(new Intent(this, ReceiveService.class));
        problem.setText("");
        render();
    }

    private void openSettings() {
        Intent intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()).putExtra(Settings.EXTRA_CHANNEL_ID, Notices.HEART);
        try { startActivity(intent); }
        catch (RuntimeException unavailable) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    private void sendHeart() {
        if (!send.isEnabled()) return;
        try {
            final Protocol.Session session = device.session();
            final String id = device.beginSend(session);
            if (id == null) return;
            final long time = Device.now();
            problem.setText("");
            try {
                SENDER.execute(() -> publishHeart(session, id, time));
            } catch (RejectedExecutionException unavailable) {
                device.sendResult(session, id, false);
                throw unavailable;
            }
            if (pairing.getVisibility() == View.VISIBLE) showPairing(false);
            album.playHeartEffect(ThreadLocalRandom.current().nextInt(3));
            render();
        } catch (Exception failure) {
            problem.setText("未能发送，请再试一次。");
            album.showStatus("未能发送，请再试一次。", true);
        }
    }

    private void publishHeart(Protocol.Session session, String id, long time) {
        boolean accepted = false;
        try {
            if (device.currentPair(session) && Device.now() <= time + Protocol.TTL_SECONDS) {
                Relay.publish(session.sendTopic, session.encode("H", id, time));
                accepted = true;
            }
        } catch (Exception unavailable) { /* UI reports the relay result below. */ }
        device.sendResult(session, id, accepted);
    }

    void render() {
        handler.removeCallbacks(tick);
        boolean paired = device.paired();
        findViewById(R.id.setup).setVisibility(paired ? View.GONE : View.VISIBLE);
        findViewById(R.id.paired).setVisibility(paired ? View.VISIBLE : View.GONE);
        note.setText(paired ? "已在本机配对。对方也需要你的配对码，你仍可在这里复制。"
                : "把你的配对码发给对方，再粘贴对方发来的码。请通过你们信任的私聊交换。");
        if (!paired) {
            album.showStatus("首次使用，请先与对方配对。", true);
            return;
        }
        boolean enabled = device.enabled();
        receive.setText(enabled ? (ReceiveService.running
                ? "后台接收：" + device.prefs.getString("link", "正在连接") : "后台接收：等待服务启动，可点按重新开启")
                : "后台接收：已暂停");
        listen.setText(enabled && ReceiveService.running ? "暂停接收" : "开启接收");
        long age = Device.now() - device.prefs.getLong("sentAt", 0);
        String state = device.prefs.getString("sentState", "");
        boolean busy = "sending".equals(state) && age >= 0 && age < 35;
        send.setEnabled(!busy && (age < 0 || age >= 3));
        String text = "";
        if ("ack".equals(state)) text = "上一份心动：对方应用已收到";
        else if ("error".equals(state)) text = "未能确认中转服务收到，请检查网络后重试。";
        else if ("posted".equals(state) || "sending".equals(state)) {
            if (age > Protocol.TTL_SECONDS) text = "上一份心动未收到对方回执。";
            else if ("sending".equals(state)) text = busy ? "正在发送…" : "上次发送未能确认，可再次点按心动。";
            else text = enabled ? "已提交，等待对方应用回执…" : "已提交。开启本机接收可查看对方回执。";
        }
        status.setText(text);
        album.showStatus(text, send.isEnabled());
        if (visible && (enabled || (!state.isEmpty() && age <= Protocol.TTL_SECONDS)))
            handler.postDelayed(tick, 1500);
    }
}
