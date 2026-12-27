package com.myaudio.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A thin shell: the whole interface lives in assets/ (index.html and backend.js). */
public class MainActivity extends Activity {
    private static final String HOME = "https://app.invalid/index.html";
    private static final int SEARCH_TIMEOUT_MS = 30000;
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private Dialog searchDialog;
    private int searchId = -1;
    private Runnable searchTimeoutRunnable; /* B4: ref so we can cancel on success */

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        setContentView(web);
        setup(web);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebChromeClient(new WebChromeClient()); // enables prompt() and confirm()
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!"app.invalid".equals(u.getHost())) return null;
                String name = u.getLastPathSegment();
                try {
                    String type = name.endsWith(".js") ? "text/javascript" : "text/html";
                    return new WebResourceResponse(type, "utf-8", getAssets().open(name));
                } catch (IOException e) {
                    return null;
                }
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if ("app.invalid".equals(r.getUrl().getHost())) return false;
                openOutside(r.getUrl().toString());
                return true;
            }
        });
        web.loadUrl(HOME);
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }

    private void setup(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        w.setBackgroundColor(0xFF121212);
    }

    private void openOutside(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
    }

    private void reply(int id, boolean ok, String data) {
        ui.post(() -> web.evaluateJavascript("__reply(" + id + "," + ok + "," + JSONObject.quote(data) + ")", null));
    }

    /* B8: use URI.create() instead of deprecated new URL() constructor */
    private static boolean isSoundgasm(URI u) {
        return "https".equals(u.getScheme())
                && ("soundgasm.net".equals(u.getHost()) || "www.soundgasm.net".equals(u.getHost()));
    }

    private static String download(String address) throws IOException {
        URI uri = URI.create(address);
        if (!isSoundgasm(uri)) throw new IOException("Only soundgasm.net pages can be loaded");
        URL url = uri.toURL();
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (personal player)");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP error " + c.getResponseCode());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /**
     * Runs the search in a real browser view. The dialog only appears if the search
     * engine asks for a human check, which you complete yourself.
     */
    private void search(int id, String query) {
        closeSearch("Replaced by a newer search");
        searchId = id;
        final WebView w = new WebView(this);
        setup(w); // no JavaScript bridge here: this view shows an outside site
        final Dialog d = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        d.setContentView(w);
        d.setOnCancelListener(x -> closeSearch("Search cancelled"));
        searchDialog = d;
        w.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                String js = "(function(){var r=[].map.call(document.querySelectorAll('.result'),function(e){"
                        + "var a=e.querySelector('a.result__a'),s=e.querySelector('.result__snippet');"
                        + "if(!a)return null;var h=a.href,m=h.match(/[?&]uddg=([^&]+)/);"
                        + "return{url:m?decodeURIComponent(m[1]):h,title:a.textContent,descr:s?s.textContent:''}}).filter(Boolean);"
                        + "var c=!!document.querySelector('#challenge-form,.anomaly-modal__modal,[class*=anomaly]');"
                        + "return JSON.stringify({check:c,results:r})})()";
                v.evaluateJavascript(js, value -> {
                    if (searchId != id) return;
                    try {
                        String json = (String) new org.json.JSONTokener(value).nextValue();
                        JSONObject o = new JSONObject(json);
                        if (o.getBoolean("check")) {
                            if (!d.isShowing() && !isFinishing()) d.show();
                        } else {
                            finishSearch(id, true, o.getJSONArray("results").toString());
                        }
                    } catch (Exception e) {
                        finishSearch(id, false, "Could not read the search page");
                    }
                });
            }
        });
        w.loadUrl("https://html.duckduckgo.com/html/?kp=-2&q=" + Uri.encode("site:soundgasm.net " + query));
        /* B4: store timeout runnable so we can cancel it in finishSearch */
        searchTimeoutRunnable = () -> {
            if (searchId == id && !d.isShowing()) finishSearch(id, false, "Search timed out");
        };
        ui.postDelayed(searchTimeoutRunnable, SEARCH_TIMEOUT_MS);
    }

    private void finishSearch(int id, boolean ok, String data) {
        if (searchId != id) return;
        searchId = -1;
        /* B4: cancel the pending timeout since we got a result */
        if (searchTimeoutRunnable != null) {
            ui.removeCallbacks(searchTimeoutRunnable);
            searchTimeoutRunnable = null;
        }
        if (searchDialog != null) searchDialog.dismiss();
        searchDialog = null;
        reply(id, ok, data);
    }

    private void closeSearch(String why) {
        if (searchId >= 0) finishSearch(searchId, false, why);
    }

    private class Bridge {
        @JavascriptInterface public void fetch(int id, String url) {
            pool.execute(() -> {
                try {
                    reply(id, true, download(url));
                } catch (Exception e) {
                    reply(id, false, String.valueOf(e.getMessage()));
                }
            });
        }
        @JavascriptInterface public void search(int id, String query) {
            ui.post(() -> MainActivity.this.search(id, query));
        }
        @JavascriptInterface public void playing() {
            ui.post(() -> {
                try { startForegroundService(new Intent(MainActivity.this, PlayService.class)); } catch (Exception ignored) { }
            });
        }
        /* B2: JS calls this on pause to stop the foreground service */
        @JavascriptInterface public void stopped() {
            ui.post(() -> {
                try {
                    Intent stop = new Intent(MainActivity.this, PlayService.class);
                    stop.setAction(PlayService.ACTION_STOP);
                    startService(stop);
                } catch (Exception ignored) { }
            });
        }
        @JavascriptInterface public void open(String url) {
            if (url.startsWith("https://")) ui.post(() -> openOutside(url));
        }
    }

    /* B3: suppressed deprecation for now; full AndroidX migration in Phase 1 */
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override protected void onDestroy() {
        stopService(new Intent(this, PlayService.class));
        pool.shutdownNow();
        web.destroy();
        super.onDestroy();
    }
}
