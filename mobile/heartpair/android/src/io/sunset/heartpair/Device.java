package io.sunset.heartpair;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.security.KeyPair;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Serializes pairing, replay records and send/ack state across the activity and service. */
final class Device {
    private static final String WRAP_KEY = "heartpair.identity.wrap.v1";
    private static Device single;
    final SharedPreferences prefs;
    private Protocol.Session cached;

    static synchronized Device get(Context context) {
        if (single == null) single = new Device(context.getApplicationContext());
        return single;
    }

    private Device(Context context) {
        prefs = context.getSharedPreferences("heartpair_v1", Context.MODE_PRIVATE);
    }

    static long now() { return System.currentTimeMillis() / 1000L; }

    private SecretKey wrapKey() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(WRAP_KEY)) return (SecretKey) store.getKey(WRAP_KEY, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(WRAP_KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }

    synchronized String ownCode() throws Exception {
        String code = prefs.getString("mine", null);
        if (code == null) {
            rotate();
            code = prefs.getString("mine", null);
        }
        return code;
    }

    synchronized void rotate() throws Exception {
        KeyPair identity = Protocol.newIdentity();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey());
        byte[] plain = identity.getPrivate().getEncoded();
        byte[] sealed;
        try { sealed = cipher.doFinal(plain); }
        finally { Arrays.fill(plain, (byte) 0); }
        SharedPreferences.Editor edit = prefs.edit().clear().putString("mine", Protocol.code(identity))
                .putString("sealed", Protocol.b64(sealed)).putString("iv", Protocol.b64(cipher.getIV()));
        if (!edit.commit()) throw new IllegalStateException("Storage unavailable");
        cached = null;
    }

    synchronized boolean paired() { return prefs.contains("peer"); }

    synchronized Protocol.Session session() throws Exception {
        if (!paired()) throw new IllegalStateException("Not paired");
        if (cached == null) cached = derive(prefs.getString("peer", ""));
        return cached;
    }

    private Protocol.Session derive(String peer) throws Exception {
        String mine = ownCode();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(),
                new GCMParameterSpec(128, Protocol.unb64(prefs.getString("iv", ""))));
        byte[] encoded = cipher.doFinal(Protocol.unb64(prefs.getString("sealed", "")));
        try { return Protocol.pair(mine, Protocol.privateKey(encoded), peer); }
        finally { Arrays.fill(encoded, (byte) 0); }
    }

    synchronized void pair(String peer) throws Exception {
        if (paired()) throw new IllegalStateException("Already paired");
        Protocol.Session next = derive(peer);
        if (!prefs.edit().putString("peer", peer).commit()) throw new IllegalStateException("Storage unavailable");
        cached = next;
    }

    boolean enabled() { return prefs.getBoolean("enabled", false); }

    synchronized boolean enable() {
        if (!paired()) return false;
        return prefs.edit().putBoolean("enabled", true).putLong("enabledAt", now())
                .putString("link", "正在连接").commit();
    }

    synchronized void disable() {
        prefs.edit().putBoolean("enabled", false).remove("link").commit();
    }

    synchronized void link(Protocol.Session s, String text) {
        if (enabled() && cached == s && !text.equals(prefs.getString("link", "")))
            prefs.edit().putString("link", text).apply();
    }

    synchronized boolean active(Protocol.Session s) { return enabled() && cached == s; }

    synchronized String beginSend(Protocol.Session s) {
        long time = now();
        long previous = prefs.getLong("sentAt", 0);
        if (cached != s || (time >= previous && time - previous < 3)) return null;
        String id = Protocol.newId();
        return prefs.edit().putString("sentId", id).putLong("sentAt", time)
                .putString("sentState", "sending").commit() ? id : null;
    }

    synchronized boolean currentPair(Protocol.Session s) { return cached == s && paired(); }

    synchronized void sendResult(Protocol.Session s, String id, boolean ok) {
        if (cached == s && id.equals(prefs.getString("sentId", "")) &&
                !"ack".equals(prefs.getString("sentState", "")))
            prefs.edit().putString("sentState", ok ? "posted" : "error").apply();
    }

    synchronized boolean deliver(Context context, Protocol.Session s, Protocol.Message message, long brokerTime) {
        long now = now();
        if (!active(s) || message.expires() < now) return false;
        boolean heart = "H".equals(message.kind);
        // Explicitly resuming listening may recover a receipt for our latest send, but never buzz for a pause.
        if (heart && brokerTime < prefs.getLong("enabledAt", now)) return false;
        long previous = prefs.getLong(message.replayKey(), 0);
        if (!Protocol.firstDelivery(previous, now)) return false;
        if (heart && !Notices.canReceive(context)) return false;
        if (!heart && !message.id.equals(prefs.getString("sentId", ""))) return false;
        SharedPreferences.Editor edit = prefs.edit();
        for (Map.Entry<String, ?> item : prefs.getAll().entrySet()) {
            if (item.getKey().startsWith("seen.") && ((Long) item.getValue()) < now)
                edit.remove(item.getKey());
        }
        edit.putLong(message.replayKey(), message.expires());
        if (!heart) edit.putString("sentState", "ack");
        if (!edit.commit() || !heart) return false;
        Notices.heart(context);
        return true;
    }
}
