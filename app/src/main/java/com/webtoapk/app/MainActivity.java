package com.webtoapk.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;

public class MainActivity extends AppCompatActivity {

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36";

    private WebView webView;
    private ProgressBar progressBar;
    private SwipeRefreshLayout swipe;
    private FrameLayout fullscreenContainer;
    private View splash;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private ValueCallback<Uri[]> filePathCallback;
    private String[] pendingDownload;

    private JSONObject config;
    private SharedPreferences prefs;
    private long lastBackPress = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<Intent> fileChooser = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] uris = null;
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null) {
                    if (data.getClipData() != null) {
                        int n = data.getClipData().getItemCount();
                        uris = new Uri[n];
                        for (int i = 0; i < n; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                    } else if (data.getData() != null) {
                        uris = new Uri[]{data.getData()};
                    }
                }
                filePathCallback.onReceiveValue(uris);
                filePathCallback = null;
            });

    private final ActivityResultLauncher<String> storagePermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                String[] d = pendingDownload;
                pendingDownload = null;
                if (d == null) return;
                if (granted) startDownload(d[0], d[1], d[2], d[3]);
                else toast("Izin penyimpanan ditolak, unduhan dibatalkan");
            });

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences("webtoapk", MODE_PRIVATE);
        config = loadConfig();

        webView = findViewById(R.id.webview);
        progressBar = findViewById(R.id.progress);
        swipe = findViewById(R.id.swipe);
        fullscreenContainer = findViewById(R.id.fullscreen);
        splash = findViewById(R.id.splash);

        applyWindowOptions();
        setupWebView();
        setupSwipe();
        setupBack();

        // Splash paling lama 6 detik walau halaman belum selesai dimuat
        handler.postDelayed(this::hideSplash, 6000);

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            Uri deepLink = getIntent() != null ? getIntent().getData() : null;
            webView.loadUrl(deepLink != null ? deepLink.toString() : config.optString("url"));
        }

        fetchRemoteConfig();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        webView.onResume();
    }

    @Override
    protected void onPause() {
        webView.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ config

    private JSONObject loadConfig() {
        JSONObject base;
        try {
            base = new JSONObject(readStream(getAssets().open("config.json")));
        } catch (Exception e) {
            base = new JSONObject();
        }
        String cached = prefs.getString("remote_config", null);
        if (cached != null) {
            try {
                merge(base, new JSONObject(cached));
            } catch (Exception ignored) {
            }
        }
        return base;
    }

    private static void merge(JSONObject target, JSONObject source) {
        Iterator<String> keys = source.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            try {
                target.put(k, source.get(k));
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Mengambil config JSON jarak jauh (misalnya file di GitHub). Kalau "url" di dalamnya
     * berubah, aplikasi langsung pindah ke alamat baru dan alamat itu dipakai seterusnya.
     */
    private void fetchRemoteConfig() {
        final String remoteUrl = config.optString("remote_config_url", "").trim();
        if (remoteUrl.isEmpty()) return;
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                String u = remoteUrl + (remoteUrl.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis();
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) return;
                String body = readStream(c.getInputStream());
                JSONObject remote = new JSONObject(body);
                prefs.edit().putString("remote_config", body).apply();
                runOnUiThread(() -> {
                    String oldUrl = config.optString("url");
                    merge(config, remote);
                    String newUrl = config.optString("url");
                    if (!newUrl.isEmpty() && !hostOf(newUrl).equals(hostOf(oldUrl))) {
                        toast("Alamat situs diperbarui");
                        webView.loadUrl(newUrl);
                    }
                });
            } catch (Exception ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    private static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.toLowerCase();
        } catch (Exception e) {
            return "";
        }
    }

    private static String readStream(InputStream in) throws Exception {
        try (InputStream is = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int r;
            while ((r = is.read(buf)) != -1) out.write(buf, 0, r);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------ window

    private void applyWindowOptions() {
        if (config.optBoolean("keep_screen_on", false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        int brand = ContextCompat.getColor(this, R.color.brand);
        WindowInsetsControllerCompat ctrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        ctrl.setAppearanceLightStatusBars(isLightColor(brand));
        applyImmersive(config.optBoolean("fullscreen", false));
    }

    private void applyImmersive(boolean on) {
        WindowInsetsControllerCompat ctrl =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (on) {
            ctrl.hide(WindowInsetsCompat.Type.systemBars());
            ctrl.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            ctrl.show(WindowInsetsCompat.Type.systemBars());
        }
    }

    private static boolean isLightColor(int color) {
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255;
        return lum > 0.6;
    }

    private void hideSplash() {
        if (splash == null || splash.getVisibility() != View.VISIBLE) return;
        splash.animate().alpha(0f).setDuration(250).withEndAction(() -> splash.setVisibility(View.GONE)).start();
    }

    // ------------------------------------------------------------------ webview

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadsImagesAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setAllowFileAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        boolean zoom = config.optBoolean("zoom", false);
        s.setSupportZoom(zoom);
        s.setBuiltInZoomControls(zoom);
        s.setDisplayZoomControls(false);

        if (config.optBoolean("desktop_mode", false)) {
            s.setUserAgentString(DESKTOP_UA);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new AppWebViewClient());
        webView.setWebChromeClient(chromeClient);
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                startDownload(url, userAgent, contentDisposition, mimeType));
    }

    private void setupSwipe() {
        boolean enabled = config.optBoolean("pull_to_refresh", true);
        swipe.setEnabled(enabled);
        swipe.setColorSchemeColors(ContextCompat.getColor(this, R.color.brand));
        // Hanya bisa ditarik kalau halaman ada di posisi paling atas
        swipe.setOnChildScrollUpCallback((parent, child) -> webView.getScrollY() > 0);
        swipe.setOnRefreshListener(() -> webView.reload());
    }

    private void setupBack() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customView != null) {
                    chromeClient.onHideCustomView();
                    return;
                }
                if (webView.canGoBack()) {
                    webView.goBack();
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastBackPress < 2000) {
                    finish();
                } else {
                    lastBackPress = now;
                    toast("Tekan kembali sekali lagi untuk keluar");
                }
            }
        });
    }

    private void injectCustomCode(WebView view) {
        String css = config.optString("custom_css", "");
        if (!css.isEmpty()) {
            view.evaluateJavascript("(function(){var s=document.createElement('style');s.innerHTML="
                    + JSONObject.quote(css) + ";(document.head||document.documentElement).appendChild(s);})();", null);
        }
        String js = config.optString("custom_js", "");
        if (!js.isEmpty()) {
            view.evaluateJavascript("(function(){try{" + js + "}catch(e){console.log(e)}})();", null);
        }
    }

    private void showOfflinePage(WebView view, String failedUrl) {
        String color = String.format("#%06X", 0xFFFFFF & ContextCompat.getColor(this, R.color.brand));
        String html = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{font-family:sans-serif;display:flex;flex-direction:column;align-items:center;"
                + "justify-content:center;height:100vh;margin:0;padding:24px;box-sizing:border-box;text-align:center;color:#333}"
                + "h2{margin:0 0 8px}p{color:#777;margin:0 0 24px}"
                + "button{background:" + color + ";color:#fff;border:0;border-radius:24px;padding:12px 32px;font-size:16px}</style>"
                + "<script>var target=" + JSONObject.quote(failedUrl) + ";</script></head><body>"
                + "<h2>Tidak ada koneksi</h2><p>Periksa internet kamu, lalu coba lagi.</p>"
                + "<button onclick='location.href=target'>Coba lagi</button></body></html>";
        view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    private boolean handleUrl(WebView view, String url) {
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        switch (scheme) {
            case "http":
            case "https":
            case "about":
            case "data":
            case "blob":
            case "javascript":
                return false;
            case "intent":
                try {
                    Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    i.setSelector(null);
                    try {
                        startActivity(i);
                    } catch (ActivityNotFoundException e) {
                        String fallback = i.getStringExtra("browser_fallback_url");
                        if (fallback != null) view.loadUrl(fallback);
                        else if (i.getPackage() != null) openExternal("market://details?id=" + i.getPackage());
                    }
                } catch (Exception ignored) {
                }
                return true;
            default:
                // tel:, mailto:, whatsapp:, market:, dll. dibuka di aplikasi lain
                openExternal(url);
                return true;
        }
    }

    private void openExternal(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Tidak ada aplikasi untuk membuka tautan ini");
        }
    }

    private class AppWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return handleUrl(view, request.getUrl().toString());
        }

        @SuppressWarnings("deprecation")
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return handleUrl(view, url);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            progressBar.setVisibility(View.VISIBLE);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            swipe.setRefreshing(false);
            progressBar.setVisibility(View.GONE);
            hideSplash();
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) {
                injectCustomCode(view);
            }
            CookieManager.getInstance().flush();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && request.isForMainFrame()) {
                showOfflinePage(view, request.getUrl().toString());
            }
        }

        @SuppressWarnings("deprecation")
        @Override
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                showOfflinePage(view, failingUrl);
            }
        }
    }

    private final WebChromeClient chromeClient = new WebChromeClient() {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            progressBar.setProgress(newProgress);
            if (newProgress >= 100) progressBar.setVisibility(View.GONE);
            if (newProgress >= 80) hideSplash();
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customViewCallback = callback;
            fullscreenContainer.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            fullscreenContainer.setVisibility(View.VISIBLE);
            applyImmersive(true);
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) return;
            fullscreenContainer.removeView(customView);
            fullscreenContainer.setVisibility(View.GONE);
            customView = null;
            if (customViewCallback != null) customViewCallback.onCustomViewHidden();
            customViewCallback = null;
            applyImmersive(config.optBoolean("fullscreen", false));
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (filePathCallback != null) filePathCallback.onReceiveValue(null);
            filePathCallback = callback;
            try {
                Intent intent = params.createIntent();
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                fileChooser.launch(intent);
                return true;
            } catch (ActivityNotFoundException e) {
                filePathCallback = null;
                toast("Tidak ada aplikasi pemilih file");
                return false;
            }
        }
    };

    // ------------------------------------------------------------------ download

    private void startDownload(String url, String userAgent, String contentDisposition, String mimeType) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast("Jenis unduhan ini belum didukung");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = new String[]{url, userAgent, contentDisposition, mimeType};
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            return;
        }
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            if (mimeType != null) req.setMimeType(mimeType);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) req.addRequestHeader("Cookie", cookies);
            if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
            req.setTitle(fileName);
            req.setDescription("Mengunduh…");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(req);
            toast("Mengunduh " + fileName);
        } catch (Exception e) {
            openExternal(url);
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
