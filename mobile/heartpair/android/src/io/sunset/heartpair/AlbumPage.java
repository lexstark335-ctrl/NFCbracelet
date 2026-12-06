package io.sunset.heartpair;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import org.json.JSONObject;

/** Serves only the packaged album. Native actions require a tap on the local main frame. */
final class AlbumPage extends WebViewClient {
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/index.html";
    private static final String GAME = "https://lexstark335-ctrl.github.io/NFS-sunset-nextV2/";
    private final MainActivity activity;
    private final WebView view;
    private boolean ready;
    private int pendingEffect = -1;
    private String lastState;

    AlbumPage(MainActivity activity, WebView view) {
        this.activity = activity;
        this.view = view;
        view.getSettings().setAllowFileAccess(false);
        view.getSettings().setAllowContentAccess(false);
        view.getSettings().setJavaScriptEnabled(true);
        view.setWebViewClient(this);
        view.loadUrl(HOME);
    }

    private static boolean local(Uri uri) {
        return "https".equals(uri.getScheme()) && HOST.equals(uri.getEncodedAuthority());
    }

    @Override public WebResourceResponse shouldInterceptRequest(WebView source, WebResourceRequest request) {
        Uri uri = request.getUrl();
        if (local(uri) && "GET".equals(request.getMethod())) {
            String path = uri.getEncodedPath();
            String type = null;
            if ("/index.html".equals(path)) type = "text/html";
            else if ("/styles.css".equals(path)) type = "text/css";
            else if ("/app.js".equals(path)) type = "application/javascript";
            else if (path != null && path.matches("/assets/[a-zA-Z0-9_-]+\\.jpg")) type = "image/jpeg";
            if (type != null) {
                try {
                    return new WebResourceResponse(type, "image/jpeg".equals(type) ? null : "UTF-8",
                            activity.getAssets().open(path.substring(1)));
                } catch (IOException missing) { /* The gallery displays a placeholder. */ }
            }
        }
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not found",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    @Override public boolean shouldOverrideUrlLoading(WebView source, WebResourceRequest request) {
        if (!request.isForMainFrame() || !request.hasGesture() || !HOME.equals(source.getUrl())) return true;
        Uri uri = request.getUrl();
        if (local(uri) && "/heart".equals(uri.getEncodedPath())) activity.albumHeart();
        else if (local(uri) && "/pair".equals(uri.getEncodedPath())) activity.showPairing(true);
        else if (GAME.equals(uri.toString())) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
            } catch (ActivityNotFoundException unavailable) {
                Toast.makeText(activity, "请安装浏览器后打开赛车。", Toast.LENGTH_LONG).show();
            }
        }
        return true;
    }

    @Override public void onPageFinished(WebView source, String url) {
        ready = HOME.equals(url);
        lastState = null;
        if (ready) {
            activity.render();
            displayPendingEffect();
        }
    }

    void showStatus(String message, boolean enabled) {
        if (!ready) return;
        String args = JSONObject.quote(message) + "," + enabled;
        if (!args.equals(lastState)) {
            lastState = args;
            view.evaluateJavascript("window.updateHeartPairStatus && window.updateHeartPairStatus(" + args + ")", null);
        }
    }

    void playHeartEffect(int index) {
        pendingEffect = index;
        displayPendingEffect();
    }

    private void displayPendingEffect() {
        if (pendingEffect < 0 || !ready || !HOME.equals(view.getUrl())) return;
        int index = pendingEffect;
        pendingEffect = -1;
        view.evaluateJavascript("window.playHeartEffect && window.playHeartEffect(" + index + ")", null);
    }

    void pause() {
        pendingEffect = -1;
        view.onPause();
    }

    void resume() {
        view.onResume();
        if (ready) view.evaluateJavascript("window.dispatchEvent(new Event('pageshow'))", null);
    }
}
