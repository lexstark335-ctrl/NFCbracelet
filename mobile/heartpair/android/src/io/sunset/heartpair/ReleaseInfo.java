package io.sunset.heartpair;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ReleaseInfo {
    private static final String PROJECT = "lexstark335-ctrl/NFCbracelet";
    private static final String TAG_PREFIX = "heartpair-v";
    static final String RELEASES = "https://github.com/" + PROJECT + "/releases";
    private static final int MAX_RESPONSE = 128 * 1024;
    final String version;
    final String notes;

    ReleaseInfo(String version, String notes) {
        this.version = version;
        this.notes = notes;
    }

    static boolean validVersion(String value) {
        return value != null && value.length() <= 64 && value.matches("[0-9]+(?:\\.[0-9]+)*");
    }

    // The release workflow names each tag after the APK's dotted numeric versionName.
    static int compareVersions(String left, String right) {
        String[] a = left.split("\\.");
        String[] b = right.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            BigInteger x = i < a.length ? new BigInteger(a[i]) : BigInteger.ZERO;
            BigInteger y = i < b.length ? new BigInteger(b[i]) : BigInteger.ZERO;
            int difference = x.compareTo(y);
            if (difference != 0) return difference;
        }
        return 0;
    }

    String downloadUrl() {
        return RELEASES + "/download/" + TAG_PREFIX + version + "/HeartPair.apk";
    }

    static ReleaseInfo parse(String text) throws JSONException {
        JSONObject data = new JSONObject(text);
        String tag = data.getString("tag_name");
        if (data.getBoolean("draft") || data.getBoolean("prerelease") || !tag.startsWith(TAG_PREFIX))
            throw new JSONException("Expected a stable HeartPair release");
        String version = tag.substring(TAG_PREFIX.length());
        if (!validVersion(version)) throw new JSONException("Invalid release version");
        String notes = data.isNull("body") ? "" : data.getString("body").trim();
        if (notes.length() > 2200) notes = notes.substring(0, 2200) + "…";
        ReleaseInfo release = new ReleaseInfo(version, notes);
        JSONArray assets = data.getJSONArray("assets");
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.getJSONObject(i);
            if ("HeartPair.apk".equals(asset.optString("name"))
                    && "uploaded".equals(asset.optString("state"))
                    && asset.optLong("size") > 0
                    && release.downloadUrl().equals(asset.optString("browser_download_url"))) return release;
        }
        throw new JSONException("The versioned APK is unavailable");
    }

    static ReleaseInfo fetch() throws IOException, JSONException {
        URL url = new URL("https://api.github.com/repos/" + PROJECT + "/releases/latest");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setConnectTimeout(6500);
            connection.setReadTimeout(6500);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "HeartPair-Android");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                throw new IOException("Release lookup unavailable");
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (body.size() + n > MAX_RESPONSE) throw new IOException("Release response too large");
                    body.write(buffer, 0, n);
                }
                return parse(new String(body.toByteArray(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }
}
