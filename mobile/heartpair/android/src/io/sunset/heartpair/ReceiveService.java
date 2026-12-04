package io.sunset.heartpair;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import javax.net.ssl.HttpsURLConnection;

public final class ReceiveService extends Service {
    static final String STOP = "io.sunset.heartpair.STOP";
    static volatile boolean running;
    private volatile boolean live;
    private volatile HttpsURLConnection current;
    private Thread listener;
    private Device device;
    private final ExecutorService replies = Executors.newSingleThreadExecutor();

    @Override public void onCreate() {
        super.onCreate();
        device = Device.get(this);
        Notices.create(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            device.disable();
            stopSelf();
            return START_NOT_STICKY;
        }
        // Promote promptly even if consent was withdrawn just after startForegroundService().
        try {
            startForeground(Notices.SERVICE_ID, Notices.service(this));
        } catch (RuntimeException unavailable) {
            device.disable();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!device.enabled() || !device.paired() || !Notices.canListen(this)) {
            device.disable();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!live) {
            live = true;
            running = true;
            listener = new Thread(this::listen, "heartpair-receiver");
            listener.start();
        }
        return START_STICKY;
    }

    private void listen() {
        Protocol.Session session;
        try { session = device.session(); }
        catch (Exception failure) {
            device.disable();
            stopSelf();
            return;
        }
        int delaySeconds = 1;
        while (live && device.active(session)) {
            if (!Notices.canListen(this)) {
                device.disable();
                stopSelf();
                break;
            }
            long started = SystemClock.elapsedRealtime();
            HttpsURLConnection conn = null;
            try {
                device.link(session, "正在连接");
                conn = Relay.connection(session.receiveTopic, "/json?since=15m");
                current = conn;
                if (!live || !device.active(session)) break;
                Relay.stream(conn, new Relay.Events() {
                    public boolean live() { return ReceiveService.this.live && device.active(session); }
                    public void connected() { if (live()) device.link(session, "已连接"); }
                    public void message(String body, long published) throws Exception {
                        if (!live()) return;
                        Protocol.Message message = session.verify(body, Device.now());
                        if (message != null && device.deliver(ReceiveService.this, session, message, published) && live()) {
                            replies.execute(() -> acknowledge(session, message.id));
                        }
                    }
                });
            } catch (Exception disconnected) {
                // Connectivity changes and read timeouts are handled by the reconnect loop.
            } finally {
                if (conn != null) conn.disconnect();
                current = null;
            }
            if (!live || !device.active(session)) break;
            if (SystemClock.elapsedRealtime() - started >= 60000L) delaySeconds = 1;
            device.link(session, "连接中断，正在重试");
            try { Thread.sleep(delaySeconds * 1000L + ThreadLocalRandom.current().nextInt(800)); }
            catch (InterruptedException stop) { break; }
            delaySeconds = Math.min(60, delaySeconds * 2);
        }
    }

    private void acknowledge(Protocol.Session session, String id) {
        long timestamp = Device.now();
        for (int attempt = 0; attempt < 2 && live && device.active(session); attempt++) {
            try {
                Relay.publish(session.sendTopic, session.encode("A", id, timestamp));
                return;
            } catch (IOException transientFailure) {
                if (attempt == 0) {
                    try { Thread.sleep(1200); } catch (InterruptedException stop) { return; }
                }
            } catch (Exception failure) { return; }
        }
    }

    @Override public void onDestroy() {
        live = false;
        running = false;
        if (listener != null) listener.interrupt();
        HttpsURLConnection conn = current;
        if (conn != null) new Thread(conn::disconnect, "heartpair-close").start();
        replies.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
