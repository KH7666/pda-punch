package tw.spx.pdapunch;

import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.util.Locale;

final class PunchConfig {
    static final String APP_ID = "tw.spx.pdapunch";
    static final String QR_PREFIX = "STORE-PUNCH-V1:";

    final String webAppUrl;
    final String storeKey;
    final String station;
    final String toPackName;
    final String toPackId;
    final int dupMinutes;
    final int successSeconds;
    final boolean autoOpen;

    private PunchConfig(JSONObject json) throws JSONException {
        webAppUrl = validateWebAppUrl(json.optString("webAppUrl", ""));
        storeKey = json.optString("storeKey", "").trim();
        if (storeKey.length() < 8 || storeKey.length() > 512 || storeKey.contains("\n") || storeKey.contains("\r")) {
            throw new IllegalArgumentException("設定碼內容不完整，請向系統管理員索取新設定碼。" );
        }
        String stationValue = json.optString("station", "").trim().toUpperCase(Locale.ROOT);
        if (!"SOC N".equals(stationValue) && !"SOC S".equals(stationValue)) {
            throw new IllegalArgumentException("設定碼缺少有效站點；請確認是 SOC N 或 SOC S。" );
        }
        station = stationValue;
        toPackName = required(json.optString("toPackName", ""), 80, "設定碼缺少 Point TO Pack 名稱，請索取正式設定碼。" );
        toPackId = limit(json.optString("toPackId", ""), 80, "");
        dupMinutes = clamp(json.optInt("dupMinutes", 10), 0, 180);
        successSeconds = clamp(json.optInt("successSeconds", 30), 0, 3600);
        autoOpen = json.optBoolean("autoOpen", false);
    }

    static PunchConfig fromQr(String raw) throws JSONException {
        String value = raw == null ? "" : raw.trim();
        JSONObject json;
        if (value.startsWith(QR_PREFIX)) {
            String encoded = value.substring(QR_PREFIX.length()).trim();
            if (encoded.length() > 4096) throw new IllegalArgumentException("設定碼太長，請使用系統管理員提供的門市設定碼。" );
            byte[] bytes = Base64.decode(encoded, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            json = new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
        } else if (value.startsWith("{")) {
            json = new JSONObject(value);
        } else {
            throw new IllegalArgumentException("這不是門市打卡設定碼。" );
        }
        if (!APP_ID.equals(json.optString("app", "")) || json.optInt("version", 0) != 1) {
            throw new IllegalArgumentException("設定碼版本不相容，請索取最新版。" );
        }
        return new PunchConfig(json);
    }

    JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("app", APP_ID);
        json.put("version", 1);
        json.put("webAppUrl", webAppUrl);
        json.put("storeKey", storeKey);
        json.put("station", station);
        json.put("toPackName", toPackName);
        json.put("toPackId", toPackId);
        json.put("dupMinutes", dupMinutes);
        json.put("successSeconds", successSeconds);
        json.put("autoOpen", autoOpen);
        return json;
    }

    JSONObject toUiConfig() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("station", station);
        json.put("toPackName", toPackName);
        json.put("toPackId", toPackId);
        json.put("dupMinutes", dupMinutes);
        json.put("successSeconds", successSeconds);
        json.put("successStay", successSeconds == 0);
        json.put("autoOpen", autoOpen);
        json.put("printSticker", true);
        return json;
    }

    private static String validateWebAppUrl(String raw) {
        try {
            URI uri = URI.create(raw.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) ||
                    !"script.google.com".equalsIgnoreCase(uri.getHost()) ||
                    uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null ||
                    uri.getPath() == null || !uri.getPath().matches("/macros/s/[A-Za-z0-9_-]+/exec")) {
                throw new IllegalArgumentException();
            }
            return uri.toASCIIString();
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("設定碼中的雲端網址格式不正確，請向系統管理員索取新設定碼。" );
        }
    }

    private static String limit(String value, int max, String fallback) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}]", "").replace('|', ' ').trim();
        return clean.isEmpty() ? fallback : clean.substring(0, Math.min(max, clean.length()));
    }

    private static String required(String value, int max, String message) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cntrl}]", "").replace('|', ' ').trim();
        if (clean.isEmpty()) throw new IllegalArgumentException(message);
        return clean.substring(0, Math.min(max, clean.length()));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
