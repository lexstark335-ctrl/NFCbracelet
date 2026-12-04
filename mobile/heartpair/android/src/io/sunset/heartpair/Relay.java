package io.sunset.heartpair;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONException;
import org.json.JSONObject;

final class Relay {
    private Relay() {}

    static HttpsURLConnection connection(String topic, String suffix) throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL("https://ntfy.sh/" + topic + suffix).openConnection();
        conn.setInstanceFollowRedirects(false);
        conn.setUseCaches(false);
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "HeartPair-Android/1");
        return conn;
    }

    static void publish(String topic, String wire) throws IOException {
        HttpsURLConnection conn = connection(topic, "");
        try {
            byte[] data = wire.getBytes(StandardCharsets.US_ASCII);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            conn.setRequestProperty("X-Firebase", "no");
            conn.setFixedLengthStreamingMode(data.length);
            try (OutputStream output = conn.getOutputStream()) { output.write(data); }
            if (conn.getResponseCode() / 100 != 2) throw new IOException("Publish failed");
        } finally { conn.disconnect(); }
    }

    interface Events {
        void connected();
        void message(String body, long published) throws Exception;
        boolean live();
    }

    static void stream(HttpsURLConnection conn, Events events) throws Exception {
        conn.setReadTimeout(90000);
        conn.setRequestProperty("Accept", "application/x-ndjson");
        if (conn.getResponseCode() / 100 != 2) throw new IOException("Subscribe failed");
        events.connected();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (events.live() && (line = reader.readLine()) != null) {
                if (line.length() > 12000) continue;
                try {
                    JSONObject event = new JSONObject(line);
                    if ("message".equals(event.optString("event")))
                        events.message(event.optString("message"), event.optLong("time", 0));
                } catch (JSONException malformed) {
                    // Skip an unrelated or malformed relay event.
                }
            }
        }
    }
}
