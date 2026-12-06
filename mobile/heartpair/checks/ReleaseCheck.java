package io.sunset.heartpair;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Runs with Android's own JSON implementation on an emulator. */
public final class ReleaseCheck {
    private static void expect(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void rejected(JSONObject response) {
        try {
            ReleaseInfo.parse(response.toString());
            throw new AssertionError("Unexpected release was accepted");
        } catch (JSONException expected) { }
    }

    public static void main(String[] args) throws Exception {
        expect(ReleaseInfo.compareVersions("1.10", "1.9") > 0);
        expect(ReleaseInfo.compareVersions("1.3.0", "1.3") == 0);
        expect(ReleaseInfo.compareVersions("2.0", "2.0.1") < 0);
        JSONObject asset = new JSONObject().put("name", "HeartPair.apk").put("size", 42)
                .put("state", "uploaded").put("browser_download_url", ReleaseInfo.RELEASES + "/download/heartpair-v1.10/HeartPair.apk");
        JSONObject release = new JSONObject().put("tag_name", "heartpair-v1.10").put("draft", false)
                .put("prerelease", false).put("body", "更新说明").put("assets", new JSONArray().put(asset));
        ReleaseInfo parsed = ReleaseInfo.parse(release.toString());
        expect(parsed.version.equals("1.10") && parsed.notes.equals("更新说明"));
        expect(parsed.downloadUrl().equals(asset.getString("browser_download_url")));
        rejected(release.put("prerelease", true));
        rejected(release.put("prerelease", false).put("draft", true));
        release.put("draft", false);
        rejected(release.put("tag_name", "another-1.10"));
        release.put("tag_name", "heartpair-v1.10");
        asset.put("browser_download_url", "https://example.org/HeartPair.apk");
        rejected(release);
        rejected(release.put("assets", new JSONArray()));
        System.out.println("PASS numeric ordering, stable releases, notes and matching versioned APK");
    }
}
