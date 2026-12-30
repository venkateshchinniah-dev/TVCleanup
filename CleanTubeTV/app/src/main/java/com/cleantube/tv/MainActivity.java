package com.cleantube.tv;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.TrafficStats;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * CleanTube TV: lightweight, ad-free, Shorts-free YouTube Leanback client with SponsorBlock.
 */
public class MainActivity extends Activity {

    private static final String HOME_URL = "https://www.youtube.com/tv";
    private static final String TV_USER_AGENT =
        "Mozilla/5.0 (PS4; Leanback Shell) Gecko/20100101 Firefox/65.0 "
        + "LeanbackShell/01.00.01.75 Sony PS4/ (PS4, , no, CH)";

    private static final String PREFS_NAME = "cleantube_prefs";
    private static final String KEY_WIFI_SPEED = "wifi_speed_enabled";
    private static final long SPEED_INTERVAL_MS = 1500L;

    private FrameLayout rootLayout;
    private WebView webView;
    private ProgressBar loadingSpinner;
    private TextView toastPill;
    private TextView speedPill;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Bitmap defaultPoster;

    private SharedPreferences prefs;
    private boolean wifiSpeedEnabled = false;
    private boolean isResumedState = false;
    private long lastRxBytes = -1L;
    private long lastRxTimeMs = 0L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SponsorBlockClient sponsorBlockClient = new SponsorBlockClient();
    private String injectedScript = "";
    private boolean docStartActive = false;
    private long lastBackPressAt = 0;

    private final Runnable speedTickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!wifiSpeedEnabled || !isResumedState || speedPill == null || isFinishing()) {
                return;
            }
            long rx = readRxBytes();
            long now = SystemClock.elapsedRealtime();
            if (rx >= 0 && lastRxBytes >= 0 && now > lastRxTimeMs) {
                long deltaBytes = Math.max(0L, rx - lastRxBytes);
                double secs = (now - lastRxTimeMs) / 1000.0;
                double bps = (deltaBytes * 8.0) / secs;
                speedPill.setText(formatSpeed(bps));
            } else if (rx >= 0) {
                speedPill.setText("↓ -- Mbps");
            }
            lastRxBytes = rx;
            lastRxTimeMs = now;
            mainHandler.postDelayed(this, SPEED_INTERVAL_MS);
        }
    };

    private final Runnable hideToastRunnable = () -> {
        if (toastPill != null) {
            toastPill.animate().alpha(0f).setDuration(250).withEndAction(
                () -> toastPill.setVisibility(View.GONE)
            ).start();
        }
    };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();

        injectedScript = loadAssetText("cleantube.js");
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        wifiSpeedEnabled = prefs.getBoolean(KEY_WIFI_SPEED, false);

        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(0xFF0B0E14);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF0B0E14);
        webView.setFocusable(true);
        webView.setFocusableInTouchMode(true);
        // Do NOT force View.LAYER_TYPE_HARDWARE on WebView itself: android:hardwareAccelerated="true"
        // already accelerates Chromium directly, and an extra FBO layer adds an 8 MB full-screen copy
        // per frame that causes massive jank on 1 GB RAM TV sticks.

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(TV_USER_AGENT);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(true);
        // Target crisp 1080p edge-to-edge TV viewport so more video tiles fit per row cleanly
        // with zero cropping or blank margins (1920x1080 @ 320dpi -> 50% zoom = 1920x1080 CSS px).
        float density = getResources().getDisplayMetrics().density;
        int initialScale = Math.max(50, Math.round(100f / density));
        webView.setInitialScale(initialScale);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new CleanTubeBridge(), "CleanTubeBridge");

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) && !injectedScript.isEmpty()) {
            Set<String> origins = new HashSet<>(Collections.singletonList("https://*.youtube.com"));
            try {
                WebViewCompat.addDocumentStartJavaScript(webView, injectedScript, origins);
                docStartActive = true;
            } catch (Exception ignored) {
                docStartActive = false;
            }
        }

        webView.setWebViewClient(new CleanWebViewClient());
        webView.setWebChromeClient(new CleanWebChromeClient());

        rootLayout.addView(webView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));

        // Minimal centered loading spinner on pitch-black background
        loadingSpinner = new ProgressBar(this);
        loadingSpinner.setIndeterminate(true);
        FrameLayout.LayoutParams spParams = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER);
        rootLayout.addView(loadingSpinner, spParams);

        // Subtle glass pill toast for SponsorBlock / Ad-skip / Shorts-blocked feedback
        toastPill = new TextView(this);
        toastPill.setTextColor(Color.WHITE);
        toastPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        toastPill.setPadding(dp(18), dp(9), dp(18), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD91A1A22);
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), 0x44FFFFFF);
        toastPill.setBackground(bg);
        toastPill.setVisibility(View.GONE);
        toastPill.setAlpha(0f);
        FrameLayout.LayoutParams tpParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.END
        );
        tpParams.setMargins(0, 0, dp(32), dp(32));
        rootLayout.addView(toastPill, tpParams);

        // Optional live Wi-Fi speed overlay pill (toggled in player Settings under "Stats for nerds")
        speedPill = new TextView(this);
        speedPill.setTextColor(0xFFF5C518);
        speedPill.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        speedPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        speedPill.setPadding(dp(14), dp(7), dp(14), dp(7));
        GradientDrawable spBg = new GradientDrawable();
        spBg.setColor(0xCC0D1017);
        spBg.setCornerRadius(dp(16));
        spBg.setStroke(dp(1), 0x66F5C518);
        speedPill.setBackground(spBg);
        speedPill.setText("↓ -- Mbps");
        speedPill.setVisibility(wifiSpeedEnabled ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams speedParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP | Gravity.END
        );
        speedParams.setMargins(0, dp(22), dp(28), 0);
        rootLayout.addView(speedPill, speedParams);

        setContentView(rootLayout);
        webView.requestFocus();
        webView.loadUrl(HOME_URL);
    }

    private void showToastPill(String message) {
        mainHandler.post(() -> {
            if (toastPill == null || isFinishing()) return;
            mainHandler.removeCallbacks(hideToastRunnable);
            toastPill.setText(message);
            toastPill.setVisibility(View.VISIBLE);
            toastPill.animate().alpha(1f).setDuration(150).start();
            mainHandler.postDelayed(hideToastRunnable, 2600);
        });
    }

    private class CleanWebViewClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (RequestBlocker.isBlockedRequest(uri)) {
                return new WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    204,
                    "No Content",
                    Collections.emptyMap(),
                    new ByteArrayInputStream(new byte[0])
                );
            }
            return super.shouldInterceptRequest(view, request);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (RequestBlocker.isShortsUrl(uri)) {
                showToastPill("Shorts blocked");
                return true;
            }
            return !RequestBlocker.isAllowedNavigationHost(uri);
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            if (!docStartActive && !injectedScript.isEmpty()) {
                view.evaluateJavascript(injectedScript, null);
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            if (loadingSpinner != null) {
                loadingSpinner.setVisibility(View.GONE);
            }
            if (!injectedScript.isEmpty()) {
                view.evaluateJavascript(injectedScript, null);
            }
            CookieManager.getInstance().flush();
            view.requestFocus();
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
        }
    }

    private class CleanWebChromeClient extends WebChromeClient {
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customViewCallback = callback;
            webView.setVisibility(View.GONE);
            rootLayout.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ));
            hideSystemUi();
        }

        @Override
        public void onHideCustomView() {
            if (customView == null) return;
            rootLayout.removeView(customView);
            customView = null;
            if (customViewCallback != null) {
                customViewCallback.onCustomViewHidden();
                customViewCallback = null;
            }
            webView.setVisibility(View.VISIBLE);
            webView.requestFocus();
            hideSystemUi();
        }

        @Override
        public Bitmap getDefaultVideoPoster() {
            if (defaultPoster == null || defaultPoster.isRecycled()) {
                defaultPoster = createModernPoster();
            }
            return defaultPoster;
        }

        @Override
        public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
            return true;
        }
    }

    /**
     * Generates a sleek dark loading poster to replace Android WebView's dated gray play icon.
     */
    private static Bitmap createModernPoster() {
        int w = 640;
        int h = 360;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);

        // Deep obsidian base with subtle ambient crimson-indigo glow
        c.drawColor(0xFF090B10);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new RadialGradient(
            w * 0.5f, h * 0.5f, w * 0.45f,
            new int[]{0x44E52D37, 0x1F1E293B, 0x00090B10},
            new float[]{0f, 0.48f, 1f},
            Shader.TileMode.CLAMP
        ));
        c.drawRect(0, 0, w, h, glow);

        float cx = w * 0.5f;
        float cy = h * 0.5f;

        // Subtle outer halo ring
        Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        halo.setStyle(Paint.Style.STROKE);
        halo.setStrokeWidth(2f);
        halo.setColor(0x33FFFFFF);
        c.drawCircle(cx, cy, 48f, halo);

        // Frosted dark glass circle
        Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
        circle.setStyle(Paint.Style.FILL);
        circle.setColor(0xCC161923);
        c.drawCircle(cx, cy, 42f, circle);

        // Crisp accent ring
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2.5f);
        ring.setColor(0xCCE52D37);
        c.drawCircle(cx, cy, 42f, ring);

        // Modern rounded play triangle centered visually
        Path tri = new Path();
        tri.moveTo(cx - 10f, cy - 16f);
        tri.lineTo(cx - 10f, cy + 16f);
        tri.lineTo(cx + 18f, cy);
        tri.close();
        Paint triPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        triPaint.setStyle(Paint.Style.FILL);
        triPaint.setColor(0xFFF8FAFC);
        c.drawPath(tri, triPaint);

        return bmp;
    }

    private class CleanTubeBridge {
        @JavascriptInterface
        public void requestSponsorSegments(String videoId) {
            sponsorBlockClient.fetch(videoId, (id, jsonArray) -> mainHandler.post(() -> {
                if (webView == null || isFinishing()) return;
                String safeId = id.replace("'", "");
                String js = "window.__cleanTubeSetSegments && window.__cleanTubeSetSegments('"
                    + safeId + "'," + jsonArray + ");";
                webView.evaluateJavascript(js, null);
            }));
        }

        @JavascriptInterface
        public void onSegmentSkipped(String label, int seconds) {
            String msg = seconds > 0
                ? "Skipped " + label + " · " + formatSeconds(seconds)
                : "Skipped " + label;
            showToastPill(msg);
        }

        @JavascriptInterface
        public void onAdSkipped() {
            showToastPill("Ad skipped");
        }

        @JavascriptInterface
        public void onShortsBlocked() {
            showToastPill("Shorts blocked");
        }

        @JavascriptInterface
        public boolean isWifiSpeedEnabled() {
            return wifiSpeedEnabled;
        }

        @JavascriptInterface
        public void setWifiSpeedEnabled(boolean enabled) {
            mainHandler.post(() -> applyWifiSpeedEnabled(enabled, true));
        }

        @JavascriptInterface
        public void confirmAccountSelection() {
            mainHandler.post(() -> {
                if (webView == null || isFinishing()) return;
                long now = SystemClock.uptimeMillis();
                webView.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0));
                webView.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0));
            });
        }
    }

    private void applyWifiSpeedEnabled(boolean enabled, boolean showToast) {
        wifiSpeedEnabled = enabled;
        if (prefs != null) {
            prefs.edit().putBoolean(KEY_WIFI_SPEED, enabled).apply();
        }
        mainHandler.removeCallbacks(speedTickRunnable);
        if (speedPill != null) {
            speedPill.setVisibility(enabled ? View.VISIBLE : View.GONE);
        }
        if (enabled && isResumedState) {
            lastRxBytes = readRxBytes();
            lastRxTimeMs = SystemClock.elapsedRealtime();
            mainHandler.postDelayed(speedTickRunnable, SPEED_INTERVAL_MS);
        }
        if (showToast) {
            showToastPill(enabled ? "Wi-Fi speed ON" : "Wi-Fi speed OFF");
        }
    }

    private static long readRxBytes() {
        long uidBytes = TrafficStats.getUidRxBytes(Process.myUid());
        if (uidBytes >= 0) return uidBytes;
        return TrafficStats.getTotalRxBytes();
    }

    private static String formatSpeed(double bps) {
        if (bps >= 1_000_000.0) {
            return String.format(Locale.US, "↓ %.1f Mbps", bps / 1_000_000.0);
        }
        if (bps >= 1_000.0) {
            return String.format(Locale.US, "↓ %.0f Kbps", bps / 1_000.0);
        }
        return "↓ 0.0 Mbps";
    }

    private static String formatSeconds(int secs) {
        int m = secs / 60;
        int s = secs % 60;
        return m > 0 ? String.format("%d:%02d", m, s) : s + "s";
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_DOWN) {
            applyWifiSpeedEnabled(!wifiSpeedEnabled, true);
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_DOWN) {
            String url = webView != null ? webView.getUrl() : "";
            boolean atRoot = url == null
                || url.isEmpty()
                || url.equals(HOME_URL)
                || url.equals(HOME_URL + "/")
                || url.endsWith("/tv#/")
                || url.endsWith("/tv#");

            if (!atRoot && webView != null) {
                // Send Escape key so YouTube TV's own router pops back cleanly
                webView.evaluateJavascript(
                    "document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',keyCode:27,which:27,bubbles:true}));"
                    + "document.dispatchEvent(new KeyboardEvent('keyup',{key:'Escape',keyCode:27,which:27,bubbles:true}));",
                    null
                );
                return true;
            }

            long now = System.currentTimeMillis();
            if (now - lastBackPressAt < 2000) {
                finish();
            } else {
                lastBackPressAt = now;
                showToastPill("Press Back again to exit CleanTube");
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    private String loadAssetText(String name) {
        try (InputStream is = getAssets().open(name);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumedState = true;
        hideSystemUi();
        if (webView != null) {
            webView.onResume();
            webView.requestFocus();
        }
        if (wifiSpeedEnabled) {
            lastRxBytes = readRxBytes();
            lastRxTimeMs = SystemClock.elapsedRealtime();
            mainHandler.removeCallbacks(speedTickRunnable);
            mainHandler.postDelayed(speedTickRunnable, SPEED_INTERVAL_MS);
        }
    }

    @Override
    protected void onPause() {
        isResumedState = false;
        mainHandler.removeCallbacks(speedTickRunnable);
        if (webView != null) {
            webView.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(hideToastRunnable);
        mainHandler.removeCallbacks(speedTickRunnable);
        sponsorBlockClient.shutdown();
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
            webView = null;
        }
        if (defaultPoster != null && !defaultPoster.isRecycled()) {
            defaultPoster.recycle();
            defaultPoster = null;
        }
        super.onDestroy();
    }
}
