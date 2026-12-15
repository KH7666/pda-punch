package tw.spx.pdapunch;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

final class PunchBridge {
    private static final int MAX_OUTBOX = 500;
    private static final int FLUSH_BATCH = 20;
    private final SecureStore store;
    private final WebAppClient api;
    private final Object queueLock = new Object();
    private final AtomicBoolean flushRunning = new AtomicBoolean(false);
    private volatile String embeddedCode;
    private volatile String embeddedVersion;
    private volatile String cloudCode = "";
    private volatile String cloudVersion = "";
    private volatile String pointStatus = "checking";
    private volatile String cloudStatus = "unknown";
    private volatile long cloudCheckedAt = 0L;

    PunchBridge(SecureStore store, WebAppClient api, String embeddedCode) {
        this.store = store;
        this.api = api;
        setEmbeddedCode(embeddedCode);
    }

    void setEmbeddedCode(String code) {
        embeddedCode = code == null ? "" : code;
        embeddedVersion = versionFromCode(embeddedCode);
    }

    JSONObject dispatch(JSONObject message) {
        String type = message == null ? "" : message.optString("type", "");
        try {
            switch (type) {
                case "punchGetCfg": return response(getUiConfig());
                case "punchPointStatus": return response(applyPointStatus(message.optString("status", "unknown")));
                case "punchStoreGet": return response(getStore());
                case "punchStoreSet": return response(setStore(message.optJSONObject("store")));
                case "punchGetList": return response(getList(message));
                case "punchGetDay": return response(getDay(message));
                case "punchLog": return response(logPunch(message.optJSONObject("rec")));
                case "punchUiCheck": return response(checkUi(message.optString("running", "")));
                case "punchUiReload": return response(reloadUi());
                case "punchUiMarkBad": return response(markUiBad(message.optString("version", "")));
                case "punchQueueInfo": return response(queueInfo());
                case "punchFlush": return response(flushQueue());
                default: return response(error("不支援的打卡訊息。"));
            }
        } catch (Exception ex) {
            JSONObject failure = safeErrorResponse(safeMessage(ex));
            try { return addUiMetadata(failure); } catch (JSONException ignored) { return failure; }
        }
    }

    void probeUi() {
        PunchConfig config = store.loadConfig();
        if (config == null) { setCloudStatus("unconfigured"); return; }
        setCloudStatus("checking");
        try { checkUi(currentUiVersion(), true); }
        catch (Exception ignored) { }
    }

    void setPointStatus(String status) {
        pointStatus = validPointStatus(status) ? status : "unknown";
    }

    String statusLine() {
        return "Point：" + pointStatusLabel(pointStatus) + "　雲端：" + cloudStatusLabel() + "　待補：" + queuedCount();
    }

    String statusDetails() {
        String checkedAt = cloudCheckedAt == 0L ? "" : "（檢查時間 " + new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN).format(new Date(cloudCheckedAt)) + "）";
        return "Point：" + pointStatusLabel(pointStatus) + "\n雲端：" + cloudStatusLabel() + checkedAt + "\n待補送紀錄：" + queuedCount() + " 筆";
    }

    private JSONObject applyPointStatus(String status) throws JSONException {
        setPointStatus(status);
        return addUiMetadata(ok());
    }

    private static boolean validPointStatus(String status) {
        return "checking".equals(status) || "connected".equals(status) || "loggedOut".equals(status) ||
                "offline".equals(status) || "storeMissing".equals(status) || "error".equals(status) || "unknown".equals(status);
    }

    private static String pointStatusLabel(String status) {
        switch (status == null ? "unknown" : status) {
            case "connected": return "已登入";
            case "loggedOut": return "未登入";
            case "offline": return "網路無法確認";
            case "storeMissing": return "未選門市";
            case "error": return "狀態異常";
            case "checking": return "確認中";
            default: return "未確認";
        }
    }

    private String cloudStatusLabel() {
        if (store.loadConfig() == null) return "未設定";
        switch (cloudStatus == null ? "unknown" : cloudStatus) {
            case "connected": return "已連線";
            case "disconnected": return "未連接";
            case "error": return "雲端回應異常";
            case "checking": return "檢查中";
            case "unconfigured": return "未設定";
            default: return "未確認";
        }
    }

    private void setCloudStatus(String status) {
        cloudStatus = status;
        cloudCheckedAt = "checking".equals(status) || "unconfigured".equals(status) ? 0L : System.currentTimeMillis();
    }

    private void recordCloudResponse(JSONObject response) {
        setCloudStatus(response != null && response.optBoolean("ok") ? "connected" : "error");
    }

    private JSONObject cloudGet(PunchConfig config, String action, Map<String, String> parameters) throws IOException, JSONException {
        try {
            JSONObject result = api.get(config, action, parameters);
            recordCloudResponse(result);
            return result;
        } catch (IOException ex) {
            setCloudStatus(cloudFailureStatus(ex));
            throw ex;
        } catch (JSONException ex) {
            setCloudStatus("error");
            throw ex;
        }
    }

    private JSONObject cloudPostPunch(PunchConfig config, JSONObject record) throws IOException, JSONException {
        try {
            JSONObject result = api.postPunch(config, record);
            recordCloudResponse(result);
            return result;
        } catch (IOException ex) {
            setCloudStatus(cloudFailureStatus(ex));
            throw ex;
        } catch (JSONException ex) {
            setCloudStatus("error");
            throw ex;
        }
    }

    private static String cloudFailureStatus(IOException ex) {
        String message = safeMessage(ex);
        if (message.startsWith("雲端連線失敗（")) {
            return message.contains("404") || message.contains("401") || message.contains("403") ? "disconnected" : "error";
        }
        if (message.contains("回覆格式") || message.contains("回覆超過大小")) return "error";
        return "disconnected";
    }

    int queuedCount() {
        synchronized (queueLock) { return store.loadQueue().length(); }
    }

    boolean isFlushRunning() { return flushRunning.get(); }

    private JSONObject getUiConfig() throws JSONException {
        PunchConfig config = store.loadConfig();
        JSONObject result = ok();
        result.put("cfg", config == null ? defaultUiConfig() : config.toUiConfig());
        return result;
    }

    private JSONObject getStore() throws JSONException {
        JSONObject result = ok();
        result.put("store", store.loadStore());
        return result;
    }

    private JSONObject setStore(JSONObject value) throws Exception {
        if (value == null) return error("門市資料格式不正確。" );
        String point = value.optString("point", "").trim();
        String name = value.optString("name", "").replaceAll("[\\p{Cntrl}]", "").replace('|', ' ').trim();
        if (!point.matches("\\d{1,16}") || name.length() > 60) return error("門市資料格式不正確。" );
        JSONObject saved = new JSONObject();
        saved.put("point", Long.parseLong(point));
        saved.put("name", name);
        store.saveStore(saved);
        JSONObject result = ok();
        result.put("store", saved);
        return result;
    }

    private JSONObject getList(JSONObject message) throws Exception {
        PunchConfig config = store.loadConfig();
        if (config == null) return error("尚未設定雲端連線，請先掃描門市設定碼。" );
        String point = message.optString("point", "").trim();
        String name = message.optString("name", "");
        String ver = message.optString("ver", "");
        if (!point.matches("\\d{1,16}") || name.length() > 120 || ver.length() > 80) return error("門市資料格式不正確。" );
        Map<String, String> params = new LinkedHashMap<>();
        params.put("point", point);
        params.put("name", name);
        params.put("v", ver);
        try {
            JSONObject remote = cloudGet(config, "list", params);
            if (remote.optBoolean("ok")) {
                JSONObject data = remote.optJSONObject("data");
                if (data == null) data = new JSONObject(remote.toString());
                if (data != null) store.saveListCache(point, data);
                JSONObject result = ok();
                result.put("data", data);
                result.put("cached", false);
                return addUiMetadata(result);
            }
            throw new IOException(remote.optString("error", "雲端查詢失敗。" ));
        } catch (Exception ex) {
            JSONObject cache = store.loadListCache(point);
            JSONObject cached = cache == null ? null : cache.optJSONObject("data");
            if (cached == null) return addUiMetadata(error(safeMessage(ex)));
            JSONObject result = ok();
            result.put("data", cached);
            result.put("cached", true);
            result.put("cachedAt", cache.optLong("cachedAt", 0));
            result.put("error", safeMessage(ex));
            return addUiMetadata(result);
        }
    }

    private JSONObject getDay(JSONObject message) throws Exception {
        PunchConfig config = store.loadConfig();
        if (config == null) return error("尚未設定雲端連線，請先掃描門市設定碼。" );
        String number = message.optString("no", "");
        if (number.length() > 1200 || number.contains("\n") || number.contains("\r")) return error("查詢資料格式不正確。" );
        Map<String, String> params = new LinkedHashMap<>();
        params.put("no", number); // Keep @m| and @x| protocol markers unchanged.
        JSONObject remote = cloudGet(config, "day", params);
        if (!remote.optBoolean("ok")) return addUiMetadata(remote);
        JSONObject result = ok();
        JSONObject data = remote.optJSONObject("data");
        result.put("data", data == null ? new JSONObject(remote.toString()) : data);
        return addUiMetadata(result);
    }

    private JSONObject logPunch(JSONObject rawRecord) throws Exception {
        PunchConfig config = store.loadConfig();
        if (config == null) return error("尚未設定雲端連線，請先掃描門市設定碼。" );
        JSONObject record = sanitizeRecord(rawRecord);
        try {
            JSONObject remote = cloudPostPunch(config, record);
            if (!remote.optBoolean("ok")) return addUiMetadata(remote);
            JSONObject result = ok();
            JSONObject data = remote.optJSONObject("data");
            result.put("data", data == null ? new JSONObject(remote.toString()) : data);
            return addUiMetadata(result);
        } catch (IOException networkError) {
            synchronized (queueLock) {
                JSONArray queue = store.loadQueue();
                if (queue.length() >= MAX_OUTBOX) {
                    JSONObject failed = error("離線待補送資料已滿，請先連線補送，並通知督導處理這筆紀錄。" );
                    failed.put("queued", false);
                    return failed;
                }
                JSONObject item = new JSONObject();
                item.put("id", UUID.randomUUID().toString());
                item.put("rec", record);
                item.put("savedAt", System.currentTimeMillis());
                queue.put(item);
                store.saveQueue(queue);
            }
            JSONObject queued = error("目前連不上雲端，打卡紀錄已先存於這台裝置。" );
            queued.put("queued", true);
            return addUiMetadata(queued);
        }
    }

    private JSONObject checkUi(String running) throws Exception {
        return checkUi(running, false);
    }

    private JSONObject checkUi(String running, boolean forceCloudCheck) throws Exception {
        PunchConfig config = store.loadConfig();
        if (config == null) { setCloudStatus("unconfigured"); return addUiMetadata(error("尚未設定雲端連線。" )); }
        String best = currentUiVersion();
        if (!forceCloudCheck && !cloudCode.isEmpty() && UiVersion.isNewer(cloudVersion, running)) {
            JSONObject ready = ok();
            ready.put("reload", true);
            ready.put("version", cloudVersion);
            ready.put("source", "雲端");
            return ready;
        }
        Map<String, String> params = new LinkedHashMap<>();
        params.put("have", running);
        JSONObject remote = cloudGet(config, "ui", params);
        if (!remote.optBoolean("ok")) return addUiMetadata(error(remote.optString("error", "打卡畫面更新查詢失敗。" )));
        String version = remote.optString("version", "");
        String code = remote.optString("code", "");
        if (code.isEmpty() || !UiVersion.isNewer(version, running) || !UiVersion.isNewer(version, best)) {
            JSONObject current = ok();
            current.put("reload", false);
            current.put("version", best);
            current.put("source", cloudCode.isEmpty() ? "內建" : "雲端");
            return current;
        }
        if (!isValidUi(code, version)) {
            store.setBadUiVersion(version);
            JSONObject rejected = ok();
            rejected.put("reload", false);
            rejected.put("version", best);
            rejected.put("source", "內建");
            return rejected;
        }
        if (version.equals(store.getBadUiVersion())) {
            JSONObject rejected = ok();
            rejected.put("reload", false);
            rejected.put("version", best);
            rejected.put("source", "內建");
            return rejected;
        }
        cloudCode = code;
        cloudVersion = version;
        JSONObject update = ok();
        update.put("reload", true);
        update.put("version", version);
        update.put("source", "雲端");
        return update;
    }

    private JSONObject reloadUi() throws JSONException {
        JSONObject result = ok();
        boolean useCloud = !cloudCode.isEmpty() && UiVersion.isNewer(cloudVersion, embeddedVersion);
        result.put("code", useCloud ? cloudCode : embeddedCode);
        result.put("version", useCloud ? cloudVersion : embeddedVersion);
        result.put("source", useCloud ? "雲端" : "內建");
        return result;
    }

    private JSONObject markUiBad(String version) throws Exception {
        if (version != null && !version.isEmpty()) store.setBadUiVersion(version);
        if (version != null && version.equals(cloudVersion)) {
            cloudCode = "";
            cloudVersion = "";
        }
        return ok();
    }

    private JSONObject queueInfo() throws JSONException {
        JSONObject result = ok();
        result.put("count", store.loadQueue().length());
        return addUiMetadata(result);
    }

    private JSONObject flushQueue() throws Exception {
        PunchConfig config = store.loadConfig();
        if (config == null) return error("尚未設定雲端連線。" );
        if (!flushRunning.compareAndSet(false, true)) {
            JSONObject busy = ok();
            busy.put("sent", 0);
            busy.put("remaining", queuedCount());
            return busy;
        }
        try {
        JSONArray pending;
        synchronized (queueLock) { pending = new JSONArray(store.loadQueue().toString()); }
        Set<String> sentIds = new HashSet<>();
        int sent = 0;
        String error = "";
        int processed = 0;
        for (int i = 0; i < pending.length(); i++) {
            JSONObject item = pending.optJSONObject(i);
            JSONObject record = item == null ? null : item.optJSONObject("rec");
            if (record == null) continue;
            if (processed >= FLUSH_BATCH) break;
            processed++;
            JSONObject retry = new JSONObject(record.toString());
            String note = retry.optString("note", "");
            retry.put("note", note.isEmpty() ? "補送（原本送出失敗）" : note + "；補送（原本送出失敗）");
            try {
                JSONObject result = cloudPostPunch(config, retry);
                if (result.optBoolean("ok")) {
                    sent++;
                    sentIds.add(item.optString("id", ""));
                }
                else {
                    error = result.optString("error", "雲端尚未接受待補送紀錄。" );
                }
            } catch (Exception ex) {
                error = safeMessage(ex);
                break;
            }
        }
        JSONArray remaining = new JSONArray();
        synchronized (queueLock) {
            JSONArray current = store.loadQueue();
            for (int i = 0; i < current.length(); i++) {
                JSONObject item = current.optJSONObject(i);
                if (item == null || !sentIds.contains(item.optString("id", ""))) remaining.put(current.opt(i));
            }
            store.saveQueue(remaining);
        }
        JSONObject result = ok();
        result.put("sent", sent);
        result.put("remaining", remaining.length());
        if (!error.isEmpty()) result.put("error", error);
        return result;
        } finally {
            flushRunning.set(false);
        }
    }

    private JSONObject addUiMetadata(JSONObject result) throws JSONException {
        if (result == null) result = ok();
        result.put("uiVersion", currentUiVersion());
        result.put("uiSource", cloudCode.isEmpty() ? "內建" : "雲端");
        result.put("pointStatus", pointStatus);
        result.put("cloudStatus", store.loadConfig() == null ? "unconfigured" : cloudStatus);
        result.put("cloudCheckedAt", cloudCheckedAt);
        result.put("queueCount", queuedCount());
        return result;
    }

    JSONObject statusSnapshot() throws JSONException {
        JSONObject result = new JSONObject();
        result.put("pointStatus", pointStatus);
        result.put("cloudStatus", store.loadConfig() == null ? "unconfigured" : cloudStatus);
        result.put("queueCount", queuedCount());
        return result;
    }

    private String currentUiVersion() {
        return UiVersion.isNewer(cloudVersion, embeddedVersion) ? cloudVersion : embeddedVersion;
    }

    private static JSONObject sanitizeRecord(JSONObject raw) throws JSONException {
        if (raw == null) throw new IllegalArgumentException("打卡紀錄內容不完整。" );
        if (raw.toString().length() > 40_000) throw new IllegalArgumentException("打卡紀錄超過大小限制。" );
        String[] fields = {"point", "store", "no", "name", "home", "code", "clientTime", "type", "result", "toGroupId", "punchTime", "note", "role"};
        JSONObject clean = new JSONObject();
        for (String field : fields) {
            if (!raw.has(field)) continue;
            Object value = raw.opt(field);
            if (value instanceof String) {
                String text = (String) value;
                int limit = "note".equals(field) ? 3000 : 160;
                clean.put(field, text.substring(0, Math.min(text.length(), limit)));
            } else if (value instanceof Number || value instanceof Boolean) {
                clean.put(field, value);
            }
        }
        JSONArray multi = raw.optJSONArray("multi");
        if (multi != null) {
            if (multi.length() > 12) throw new IllegalArgumentException("多段班資料超過上限。" );
            JSONArray cleanMulti = new JSONArray();
            for (int i = 0; i < multi.length(); i++) {
                JSONObject segment = multi.optJSONObject(i);
                if (segment == null) continue;
                JSONObject cleanSegment = new JSONObject();
                cleanSegment.put("s", segment.optString("s", "").substring(0, Math.min(5, segment.optString("s", "").length())));
                cleanSegment.put("e", segment.optString("e", "").substring(0, Math.min(5, segment.optString("e", "").length())));
                JSONArray stores = segment.optJSONArray("stores");
                JSONArray cleanStores = new JSONArray();
                if (stores != null) {
                    for (int j = 0; j < Math.min(8, stores.length()); j++) {
                        String storeName = stores.optString(j, "");
                        cleanStores.put(storeName.substring(0, Math.min(120, storeName.length())));
                    }
                }
                cleanSegment.put("stores", cleanStores);
                cleanMulti.put(cleanSegment);
            }
            clean.put("multi", cleanMulti);
        }
        if (clean.length() == 0) throw new IllegalArgumentException("打卡紀錄內容不完整。" );
        return clean;
    }

    private static boolean isValidUi(String code, String version) {
        if (code.length() < 2_000 || code.length() > 600_000) return false;
        String prefix = code.substring(0, Math.min(200, code.length()));
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("//\\s*punch-ui\\s+([0-9]+(?:\\.[0-9]+){1,3})").matcher(prefix);
        return matcher.find() && version.equals(matcher.group(1)) && code.contains("var __punchUiMain = function");
    }

    private static String versionFromCode(String code) {
        if (code == null) return "";
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("//\\s*punch-ui\\s+([0-9]+(?:\\.[0-9]+){1,3})").matcher(code.substring(0, Math.min(200, code.length())));
        return matcher.find() ? matcher.group(1) : "";
    }

    private static JSONObject defaultUiConfig() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("station", "");
        json.put("toPackName", "");
        json.put("toPackId", "");
        json.put("dupMinutes", 10);
        json.put("successSeconds", 30);
        json.put("successStay", false);
        json.put("autoOpen", false);
        json.put("printSticker", true);
        return json;
    }

    private static JSONObject ok() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("ok", true);
        return json;
    }

    private static JSONObject error(String message) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("ok", false);
        json.put("error", message == null ? "操作失敗。" : message);
        return json;
    }

    private JSONObject response(JSONObject data) throws JSONException {
        return addUiMetadata(data == null ? error("沒有回傳資料。" ) : data);
    }

    private static JSONObject safeErrorResponse(String message) {
        JSONObject json = new JSONObject();
        try {
            json.put("ok", false);
            json.put("error", message == null ? "操作失敗。" : message);
        } catch (JSONException ignored) { }
        return json;
    }

    private static String safeMessage(Exception ex) {
        String message = ex.getMessage();
        return message == null || message.trim().isEmpty() ? "目前無法連線，請稍後再試。" : message;
    }
}
