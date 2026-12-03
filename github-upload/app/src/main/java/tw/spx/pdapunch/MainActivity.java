package tw.spx.pdapunch;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 跑店打卡的「殼」。
 *
 * 畫面是一份 HTML（assets/pda.html 是內建版；伺服器上版本比較新時下載雲端版改用，不用重裝 APK）。
 * 這個殼只做四件事：
 *   1. 保管 Web App 網址和 PDA 金鑰（掃設定碼寫入，畫面拿不到）
 *   2. 代替畫面連到 Web App（只放行白名單裡的 action）
 *   3. 記住這台 PDA 是哪家店
 *   4. 下載、檢查、切換打卡畫面；雲端版啟動失敗就退回內建版
 * 畫面本身不能連任何網路（setBlockNetworkLoads）、不能開別的網頁。
 */
public class MainActivity extends Activity {

    private static final String BASE = "https://pda-punch.invalid/";
    private static final Pattern VERSION = Pattern.compile("^<!-- pda-ui (\\d+(?:\\.\\d+){0,3}) -->");
    private static final Set<String> ACTIONS = new HashSet<>(Arrays.asList("pdaInit", "pdaDay", "pdaPunch", "pdaPin"));
    private static final long UPDATE_EVERY_MS = 30 * 60 * 1000L;
    private static final long READY_TIMEOUT_MS = 8000L;

    private WebView web;
    private SharedPreferences sp;
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile String uiSource = "builtin";   // 目前畫面是內建版還是雲端版
    private volatile String uiVersion = "";         // 目前畫面的版本
    private volatile boolean uiReady = false;       // 畫面有沒有回報「啟動成功」
    private int loadSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sp = getSharedPreferences("pda", MODE_PRIVATE);
        if (sp.getString("dev", "").isEmpty()) {
            sp.edit().putString("dev", UUID.randomUUID().toString().replace("-", "").substring(0, 8)).apply();
        }

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setTextZoom(100);                         // 不跟著系統字體大小放大，版面才不會跑掉
        ws.setSupportZoom(false);
        ws.setBlockNetworkLoads(true);               // 畫面自己不能連網路，所有連線都走 PdaHost.api
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;                         // 畫面不能跳到任何網址
            }

        });
        web.addJavascriptInterface(new Host(), "PdaHost");
        setContentView(web);
        loadUi();
        main.postDelayed(updateTick, 5000);
    }

    private final Runnable updateTick = new Runnable() {
        @Override
        public void run() {
            checkCloud();
            main.postDelayed(this, UPDATE_EVERY_MS);
        }
    };

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (web != null) web.destroy();
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // 不處理返回鍵，避免誤觸離開打卡畫面
    }

    // ───────────────────────── 打卡畫面：選哪一份、載入、失敗退回 ─────────────────────────

    private File cloudFile() {
        return new File(getFilesDir(), "pda-cloud.html");
    }

    private static String versionOf(String html) {
        if (html == null) return "";
        Matcher m = VERSION.matcher(html.length() > 100 ? html.substring(0, 100) : html);
        return m.find() ? m.group(1) : "";
    }

    /** a 比 b 新回傳正數 */
    static int compareVersion(String a, String b) {
        String[] x = a.isEmpty() ? new String[0] : a.split("\\.");
        String[] y = b.isEmpty() ? new String[0] : b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p - q;
        }
        return 0;
    }

    private String readBuiltin() {
        try (InputStream in = getAssets().open("pda.html")) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "<!-- pda-ui 0 --><html><body style='font:20px sans-serif;padding:24px'>內建畫面讀取失敗，請重新安裝 App。</body></html>";
        }
    }

    private String readCloud() {
        File f = cloudFile();
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** 雲端版要比內建版新、而且沒有在這台 PDA 啟動失敗過，才會採用 */
    private String usableCloud(String builtin) {
        String cloud = readCloud();
        if (cloud == null) return null;
        String cv = versionOf(cloud);
        if (cv.isEmpty() || compareVersion(cv, versionOf(builtin)) <= 0) return null;
        if (cv.equals(sp.getString("badUi", ""))) return null;
        return cloud;
    }

    private void loadUi() {
        final String builtin = readBuiltin();
        final String cloud = usableCloud(builtin);
        final String html = cloud != null ? cloud : builtin;
        uiSource = cloud != null ? "cloud" : "builtin";
        uiVersion = versionOf(html);
        uiReady = false;
        final int seq = ++loadSeq;
        web.loadDataWithBaseURL(BASE, html, "text/html", "UTF-8", null);
        if (cloud != null) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (seq != loadSeq || uiReady) return;
                    sp.edit().putString("badUi", versionOf(cloud)).apply();   // 這個雲端版在這台啟動不了：記下來，改用內建版
                    loadUi();
                }
            }, READY_TIMEOUT_MS);
        }
    }

    /** 問伺服器目前的畫面版本；比內建新就存下來，否則把之前存的雲端版拿掉（退版） */
    private void checkCloud() {
        final String url = sp.getString("url", "");
        final String key = sp.getString("key", "");
        if (url.isEmpty() || key.isEmpty()) return;
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String builtin = readBuiltin();
                    String cached = readCloud();
                    String cachedVersion = cached == null ? "" : versionOf(cached);
                    JSONObject q = new JSONObject();
                    q.put("action", "pdaUi");
                    q.put("key", key);
                    q.put("have", cachedVersion.isEmpty() ? versionOf(builtin) : cachedVersion);
                    JSONObject r = new JSONObject(httpPost(url, q.toString()));
                    if (!r.optBoolean("ok")) return;
                    String sv = r.optString("version", "");
                    if (sv.isEmpty()) return;
                    String code = r.optString("code", "");
                    boolean changed = false;
                    if (compareVersion(sv, versionOf(builtin)) <= 0) {
                        if (cached != null) changed = cloudFile().delete();
                    } else if (!code.isEmpty() && !sv.equals(cachedVersion)) {
                        boolean valid = sv.equals(versionOf(code)) && code.length() > 3000
                                && code.contains("PdaHost") && code.trim().endsWith("</html>");
                        if (valid) {
                            File tmp = new File(getFilesDir(), "pda-cloud.tmp");
                            try (OutputStream out = new FileOutputStream(tmp)) {
                                out.write(code.getBytes(StandardCharsets.UTF_8));
                            }
                            changed = tmp.renameTo(cloudFile());
                        }
                    }
                    if (!changed) return;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            String next = usableCloud(readBuiltin());
                            String nextVersion = next != null ? versionOf(next) : versionOf(readBuiltin());
                            if (nextVersion.equals(uiVersion)) return;
                            if (!uiReady) { loadUi(); return; }
                            web.evaluateJavascript("window.__pdaUpdate&&window.__pdaUpdate()", null);   // 畫面閒置時自己會呼叫 reload
                        }
                    });
                } catch (Exception ignored) {
                    // 連不上就維持現狀，30 分鐘後再試
                }
            }
        });
    }

    // ───────────────────────── 連線 ─────────────────────────

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** POST 到 Apps Script Web App。它會回 302 轉到 googleusercontent，要改用 GET 去拿結果。 */
    private static String httpPost(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(10000);
        c.setReadTimeout(25000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
        try (OutputStream out = c.getOutputStream()) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        for (int hop = 0; hop < 5 && (code == 301 || code == 302 || code == 303 || code == 307); hop++) {
            String next = c.getHeaderField("Location");
            c.disconnect();
            if (next == null || !next.startsWith("https://")) throw new Exception("bad redirect");
            c = (HttpURLConnection) new URL(next).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(25000);
            code = c.getResponseCode();
        }
        if (code != 200) {
            c.disconnect();
            throw new Exception("HTTP " + code);
        }
        try (InputStream in = c.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private void callback(final String id, final boolean ok, final String text) {
        main.post(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript("window.__pdaCb&&window.__pdaCb(" + JSONObject.quote(id) + "," + ok + "," + JSONObject.quote(text) + ")", null);
            }
        });
    }

    // ───────────────────────── 給畫面呼叫的介面（window.PdaHost） ─────────────────────────

    private class Host {

        @JavascriptInterface
        public String info() {
            try {
                JSONObject o = new JSONObject();
                o.put("app", BuildConfig.VERSION_NAME);
                o.put("ui", uiSource);
                o.put("configured", !sp.getString("url", "").isEmpty() && !sp.getString("key", "").isEmpty());
                o.put("store", sp.getString("store", ""));
                o.put("dev", sp.getString("dev", ""));
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** 設定碼＝PDA1|Web App 網址|金鑰。傳空字串＝清掉網址和金鑰（門市設定保留）。回傳空字串＝成功，否則是錯誤訊息。 */
        @JavascriptInterface
        public String configure(String code) {
            code = code == null ? "" : code.trim();
            if (code.isEmpty()) {
                sp.edit().remove("url").remove("key").apply();
                return "";
            }
            String[] p = code.split("\\|");
            if (p.length != 3 || !"PDA1".equals(p[0].trim())) return "這不是 PDA 設定碼，請重新掃描。";
            String url = p[1].trim(), key = p[2].trim();
            if (!url.startsWith("https://script.google.com/") || !url.endsWith("/exec")) return "設定碼裡的網址不對（要是結尾 /exec 的 Web App 網址）。";
            if (!key.matches("[A-Za-z0-9]{12,60}")) return "設定碼裡的金鑰格式不對。";
            sp.edit().putString("url", url).putString("key", key).apply();
            return "";
        }

        @JavascriptInterface
        public void setStore(String name) {
            sp.edit().putString("store", name == null ? "" : name.trim()).apply();
        }

        @JavascriptInterface
        public void ready(String version) {
            uiReady = true;
        }

        @JavascriptInterface
        public void reload() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    loadUi();
                }
            });
        }

        @JavascriptInterface
        public void checkUpdate() {
            checkCloud();
        }

        @JavascriptInterface
        public void api(final String id, final String body) {
            final String url = sp.getString("url", "");
            final String key = sp.getString("key", "");
            if (url.isEmpty() || key.isEmpty()) {
                callback(id, false, "還沒有設定");
                return;
            }
            io.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        JSONObject q = new JSONObject(body);
                        if (!ACTIONS.contains(q.optString("action"))) {
                            callback(id, false, "不允許的要求");
                            return;
                        }
                        q.put("key", key);
                        callback(id, true, httpPost(url, q.toString()));
                    } catch (Exception e) {
                        callback(id, false, "連不上伺服器");
                    }
                }
            });
        }
    }
}
