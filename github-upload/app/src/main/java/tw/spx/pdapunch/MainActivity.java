package tw.spx.pdapunch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public final class MainActivity extends Activity {
    private static final String POINT_URL = "https://sp.spx.shopee.tw/";
    private static final String POINT_HOST = "sp.spx.shopee.tw";
    private static final String BRIDGE_ORIGIN = "https://sp.spx.shopee.tw";
    private static final int MAX_BRIDGE_MESSAGE_CHARS = 64_000;
    private static final long FIVE_MINUTES_MS = 5 * 60 * 1000L;
    private static final long THIRTY_MINUTES_MS = 30 * 60 * 1000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService workers = Executors.newFixedThreadPool(3);
    private final AtomicInteger bridgeRequests = new AtomicInteger(0);
    private SecureStore secureStore;
    private PunchBridge punchBridge;
    private WebView webView;
    private TextView statusText;
    private String embeddedUi = "";
    private String bridgeScript = "";
    private boolean bridgeReady;
    private boolean setupDialogShown;

    private final Runnable periodicFlush = new Runnable() {
        @Override public void run() {
            if (punchBridge != null && punchBridge.queuedCount() > 0) {
                workers.execute(() -> {
                    JSONObject result = punchBridge.dispatch(localMessage("punchFlush"));
                    mainHandler.post(() -> updateQueueStatus(result));
                });
            }
            mainHandler.postDelayed(this, FIVE_MINUTES_MS);
        }
    };

    private final Runnable periodicUiCheck = new Runnable() {
        @Override public void run() {
            probeCloudStatus();
            mainHandler.postDelayed(this, THIRTY_MINUTES_MS);
        }
    };

    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        secureStore = new SecureStore(this);
        try {
            embeddedUi = readAsset("ui.html");
            bridgeScript = readAsset("bridge.js");
        } catch (IOException ex) {
            showFatal("無法讀取內建打卡畫面，請重新安裝 App。" );
            return;
        }
        punchBridge = new PunchBridge(secureStore, new WebAppClient(), embeddedUi);
        buildWebView();
        mainHandler.postDelayed(periodicFlush, FIVE_MINUTES_MS);
        mainHandler.postDelayed(periodicUiCheck, THIRTY_MINUTES_MS);
        if (secureStore.loadConfig() == null) mainHandler.postDelayed(this::showFirstRunSetup, 600);
    }

    private void buildWebView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(true);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setKeepScreenOn(true);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setTextZoom(100);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.setSafeBrowsingEnabled(true);

        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(webView, "PunchNative",
                    java.util.Collections.singleton(BRIDGE_ORIGIN),
                    (view, message, sourceOrigin, isMainFrame, replyProxy) -> onBridgeMessage(message, sourceOrigin, isMainFrame, replyProxy));
            bridgeReady = true;
        } else {
            bridgeReady = false;
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleNavigation(request.getUrl(), request.isForMainFrame());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleNavigation(Uri.parse(url), true);
            }

            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (isPointUri(Uri.parse(url))) {
                    punchBridge.setPointStatus("checking");
                    injectPunchUi();
                } else {
                    punchBridge.setPointStatus("checking");
                    setStatus("Point：登入中");
                }
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, android.webkit.WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    punchBridge.setPointStatus("offline");
                    refreshStatusText();
                }
            }

            @Override public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
                handler.cancel();
                showToast("安全連線無法驗證，已停止開啟此頁面。" );
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        root.addView(webView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        Button settingsButton = new Button(this);
        settingsButton.setText("⚙");
        settingsButton.setTextSize(22);
        settingsButton.setTextColor(Color.WHITE);
        settingsButton.setAllCaps(false);
        settingsButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xCC17212B));
        settingsButton.setContentDescription("門市打卡設定");
        settingsButton.setOnClickListener(view -> showSettingsMenu());
        FrameLayout.LayoutParams buttonParams = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        buttonParams.setMargins(0, dp(8), dp(8), 0);
        root.addView(settingsButton, buttonParams);

        statusText = new TextView(this);
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(10);
        statusText.setPadding(dp(7), dp(3), dp(7), dp(3));
        statusText.setSingleLine(true);
        statusText.setMaxWidth(dp(260));
        statusText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusText.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xAA17212B));
        statusText.setBackgroundColor(0xAA17212B);
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        statusParams.setMargins(dp(6), dp(10), 0, 0);
        root.addView(statusText, statusParams);
        setContentView(root);
        enterImmersiveMode();

        if (!bridgeReady) {
            showFatal("這台 PDA 的 Android System WebView 版本太舊，請先更新 WebView 後再使用。" );
            return;
        }
        webView.loadUrl(POINT_URL);
    }

    private void onBridgeMessage(WebMessageCompat message, Uri sourceOrigin, boolean isMainFrame, JavaScriptReplyProxy replyProxy) {
        String payload = message == null ? null : message.getData();
        if (!isMainFrame || !isExactBridgeOrigin(sourceOrigin) || webView == null || !isPointUri(Uri.parse(webView.getUrl() == null ? "about:blank" : webView.getUrl()))) {
            replyProxy.postMessage("{\"id\":\"\",\"result\":{\"ok\":false,\"error\":\"不允許的頁面來源。\"}}");
            return;
        }
        if (payload == null || payload.length() > MAX_BRIDGE_MESSAGE_CHARS) {
            replyProxy.postMessage("{\"id\":\"\",\"result\":{\"ok\":false,\"error\":\"訊息超過大小限制。\"}}");
            return;
        }
        final JSONObject envelope;
        final String id;
        final JSONObject messageObject;
        try {
            envelope = new JSONObject(payload);
            id = envelope.optString("id", "");
            messageObject = envelope.optJSONObject("message");
            if (id.length() > 64 || messageObject == null) throw new JSONException("Invalid request");
        } catch (JSONException ex) {
            replyProxy.postMessage("{\"id\":\"\",\"result\":{\"ok\":false,\"error\":\"訊息格式不正確。\"}}");
            return;
        }
        bridgeRequests.incrementAndGet();
        workers.execute(() -> {
            JSONObject result;
            try { result = punchBridge.dispatch(messageObject); }
            finally { bridgeRequests.decrementAndGet(); }
            final String response;
            try {
                JSONObject out = new JSONObject();
                out.put("id", id);
                out.put("result", result);
                response = out.toString();
            } catch (JSONException ex) {
                return;
            }
            mainHandler.post(() -> {
                refreshStatusText();
                if (webView != null && isPointUri(Uri.parse(webView.getUrl() == null ? "about:blank" : webView.getUrl()))) {
                    try { replyProxy.postMessage(response); } catch (RuntimeException ignored) { }
                }
            });
        });
    }

    private void injectPunchUi() {
        if (webView == null || !bridgeReady) return;
        String ui = embeddedUi + "\n//# sourceURL=store-punch-embedded-ui.js";
        webView.evaluateJavascript(ui, ignored -> {
            if (webView != null && isPointUri(Uri.parse(webView.getUrl() == null ? "about:blank" : webView.getUrl()))) {
                String version = embeddedUi.split("\\r?\\n", 2)[0].replace("// punch-ui ", "");
                String configuredAutoOpen = Boolean.toString(secureStore.loadConfig() != null);
                String script = bridgeScript
                        .replace("__EMBEDDED_UI_VERSION__", version)
                        .replace("__PDA_AUTO_OPEN__", configuredAutoOpen);
                webView.evaluateJavascript(script, ignoredResult -> refreshStatusText());
            }
        });
    }

    private boolean handleNavigation(Uri uri, boolean mainFrame) {
        if (!mainFrame) return false;
        if (isAllowedWebUri(uri)) return false;
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
        if ("https".equals(scheme) || "mailto".equals(scheme) || "tel".equals(scheme)) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
            catch (ActivityNotFoundException ignored) { showToast("這個連結無法在裝置上開啟。" ); }
        }
        return true;
    }

    private static boolean isAllowedWebUri(Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        return host.equals(POINT_HOST) || host.equals("shopee.tw") || host.endsWith(".shopee.tw") ||
                host.equals("shopee.com") || host.endsWith(".shopee.com") ||
                host.equals("google.com") || host.endsWith(".google.com") ||
                host.equals("googleusercontent.com") || host.endsWith(".googleusercontent.com") ||
                host.equals("gstatic.com") || host.endsWith(".gstatic.com") ||
                host.equals("googleapis.com") || host.endsWith(".googleapis.com");
    }

    private static boolean isPointUri(Uri uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && POINT_HOST.equalsIgnoreCase(uri.getHost()) &&
                (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private static boolean isExactBridgeOrigin(Uri uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && POINT_HOST.equalsIgnoreCase(uri.getHost()) &&
                (uri.getPort() == -1 || uri.getPort() == 443);
    }

    private void showFirstRunSetup() {
        if (setupDialogShown || secureStore.loadConfig() != null || isFinishing()) return;
        setupDialogShown = true;
        new AlertDialog.Builder(this)
                .setTitle("設定這台門市 PDA")
                .setMessage("先掃描由系統管理員提供的門市設定碼，再開始使用打卡。設定碼會加密保存在這台裝置，不會放進 App 或打卡畫面。" )
                .setPositiveButton("掃描設定碼", (dialog, which) -> scanSetupCode())
                .setNegativeButton("稍後", (dialog, which) -> setupDialogShown = false)
                .setOnCancelListener(dialog -> setupDialogShown = false)
                .show();
    }

    private void showSettingsMenu() {
        PunchConfig config = secureStore.loadConfig();
        String summary = punchBridge.statusDetails() + "\n門市設定：" + (config == null ? "尚未設定" : "已保存");
        String[] options = config == null
                ? new String[]{"掃描門市設定碼", "補送離線紀錄", "重新載入 Point", "關於與版本"}
                : new String[]{"掃描／更新設定碼", "補送離線紀錄", "清除門市設定", "重新載入 Point", "關於與版本"};
        new AlertDialog.Builder(this).setTitle("門市打卡").setMessage(summary).setItems(options, (dialog, which) -> {
            String selected = options[which];
            if (selected.contains("設定碼")) scanSetupCode();
            else if (selected.contains("補送")) flushQueueNow(true);
            else if (selected.contains("清除")) confirmClearConfig();
            else if (selected.contains("重新載入")) reloadPoint();
            else showAbout();
        }).show();
    }

    private void scanSetupCode() {
        try {
            IntentIntegrator scanner = new IntentIntegrator(this);
            scanner.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
            scanner.setPrompt("掃描系統管理員提供的設定碼");
            scanner.setBeepEnabled(false);
            scanner.setBarcodeImageEnabled(false);
            scanner.setOrientationLocked(true);
            scanner.initiateScan();
        } catch (RuntimeException ex) {
            setupDialogShown = false;
            showToast("無法開啟掃描器，請檢查相機權限。" );
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        IntentResult result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (result != null) {
            setupDialogShown = false;
            if (result.getContents() == null) return;
            if (punchBridge.queuedCount() > 0 || punchBridge.isFlushRunning() || bridgeRequests.get() > 0) {
                showToast("仍有待補送紀錄，先補送完成後才能更換門市設定。" );
                return;
            }
            try {
                PunchConfig config = PunchConfig.fromQr(result.getContents());
                secureStore.clearLastStoreAndCaches();
                secureStore.saveConfig(config);
                probeCloudStatus();
                showToast("門市設定已安全保存，正在重新整理 Point。" );
                reloadPoint();
            } catch (Exception ex) {
                showToast(ex.getMessage() == null ? "設定碼無效，請向系統管理員索取新設定碼。" : ex.getMessage());
                if (secureStore.loadConfig() == null) mainHandler.postDelayed(this::showFirstRunSetup, 300);
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void flushQueueNow(boolean notify) {
        if (punchBridge == null) return;
        workers.execute(() -> {
            JSONObject result = punchBridge.dispatch(localMessage("punchFlush"));
            mainHandler.post(() -> {
                updateQueueStatus(result);
                if (notify) {
                    String text = result.optInt("sent", 0) + " 筆已補送，尚有 " + result.optInt("remaining", 0) + " 筆待處理。";
                    if (!result.optString("error", "").isEmpty()) text += " " + result.optString("error");
                    showToast(text);
                }
            });
        });
    }

    private void updateQueueStatus(JSONObject result) {
        if (statusText == null || result == null) return;
        refreshStatusText();
    }

    private void confirmClearConfig() {
        if (punchBridge.queuedCount() > 0 || punchBridge.isFlushRunning() || bridgeRequests.get() > 0) {
            showToast("仍有待補送紀錄，為避免送錯門市，暫時不能清除設定。" );
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清除門市設定？")
                .setMessage("清除後，這台 PDA 需要重新掃描設定碼才能打卡。" )
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (dialog, which) -> {
                    secureStore.clearConfig();
                    secureStore.clearLastStoreAndCaches();
                    probeCloudStatus();
                    showToast("門市設定已從這台裝置清除。" );
                }).show();
    }

    private void reloadPoint() {
        punchBridge.setPointStatus("checking");
        refreshStatusText();
        if (webView != null) webView.loadUrl(POINT_URL);
    }

    private void showAbout() {
        String version = embeddedUi.isEmpty() ? "未知" : embeddedUi.split("\\r?\\n", 2)[0].replace("// punch-ui ", "");
        new AlertDialog.Builder(this)
                .setTitle("門市上下班打卡")
                .setMessage("內建畫面版本：" + version + "\n\nApp 不讀取或複製 Point Cookie。門市登入狀態由 WebView 自己保存。" )
                .setPositiveButton("關閉", null)
                .show();
    }

    private String readAsset(String name) throws IOException {
        try (InputStream input = getAssets().open(name); java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }

    private void setStatus(String text) {
        if (statusText != null) statusText.setText(text);
    }

    private void probeCloudStatus() {
        if (punchBridge == null) return;
        workers.execute(() -> {
            punchBridge.probeUi();
            mainHandler.post(this::refreshStatusText);
        });
    }

    private void refreshStatusText() {
        if (punchBridge == null) return;
        setStatus(punchBridge.statusLine());
        if (webView == null) return;
        try {
            String snapshot = punchBridge.statusSnapshot().toString();
            webView.evaluateJavascript("if(window.__storePunchStatus)window.__storePunchStatus(" + snapshot + ");", null);
        } catch (JSONException ignored) { }
    }

    private static JSONObject localMessage(String type) {
        JSONObject message = new JSONObject();
        try { message.put("type", type); } catch (JSONException ignored) { }
        return message;
    }

    private void showFatal(String message) {
        new AlertDialog.Builder(this).setTitle("無法啟動").setMessage(message)
                .setPositiveButton("關閉", (dialog, which) -> finish()).show();
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }

    private void enterImmersiveMode() {
        View decorView = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller = decorView.getWindowInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decorView.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersiveMode();
    }

    @Override protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (punchBridge != null) {
            probeCloudStatus();
            if (punchBridge.queuedCount() > 0) flushQueueNow(false);
        }
    }

    @Override protected void onPause() {
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override public void onBackPressed() {
        // Keep the PDA in the punch screen; use the settings menu to reload or leave the app.
    }

    @Override protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        workers.shutdownNow();
        if (webView != null) {
            webView.stopLoading();
            webView.removeAllViews();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
