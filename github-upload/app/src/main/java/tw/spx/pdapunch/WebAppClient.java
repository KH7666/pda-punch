package tw.spx.pdapunch;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

final class WebAppClient {
    private static final int TIMEOUT_MS = 20_000;
    private static final int MAX_RESPONSE_BYTES = 1_000_000;

    JSONObject get(PunchConfig config, String action, Map<String, String> parameters) throws IOException, JSONException {
        if (!("list".equals(action) || "day".equals(action) || "ui".equals(action) || "ping".equals(action))) {
            throw new IOException("不允許的雲端查詢。" );
        }
        Uri.Builder builder = Uri.parse(config.webAppUrl).buildUpon()
                .appendQueryParameter("action", action)
                .appendQueryParameter("key", config.storeKey);
        if (parameters != null) {
            for (Map.Entry<String, String> entry : parameters.entrySet()) {
                builder.appendQueryParameter(entry.getKey(), entry.getValue() == null ? "" : entry.getValue());
            }
        }
        HttpURLConnection connection = open(builder.build().toString(), "GET");
        try {
            return readJson(connection);
        } finally {
            connection.disconnect();
        }
    }

    JSONObject postPunch(PunchConfig config, JSONObject record) throws IOException, JSONException {
        JSONObject body = new JSONObject();
        body.put("action", "punch");
        body.put("key", config.storeKey);
        for (java.util.Iterator<String> it = record.keys(); it.hasNext();) {
            String key = it.next();
            body.put(key, record.get(key));
        }
        HttpURLConnection connection = open(config.webAppUrl, "POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream stream = connection.getOutputStream()) {
            stream.write(bytes);
        }
        try {
            return readJson(connection);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection open(String address, String method) throws IOException {
        URL url = new URL(address);
        if (!"https".equalsIgnoreCase(url.getProtocol()) || !"script.google.com".equalsIgnoreCase(url.getHost())) {
            throw new IOException("雲端網址不在允許範圍。" );
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        connection.setUseCaches(false);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json, text/plain;q=0.9");
        connection.setRequestProperty("Cache-Control", "no-store");
        return connection;
    }

    private static JSONObject readJson(HttpURLConnection connection) throws IOException, JSONException {
        int status = connection.getResponseCode();
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) throw new IOException("雲端沒有回覆。" );
        byte[] bytes;
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_RESPONSE_BYTES) throw new IOException("雲端回覆超過大小限制。" );
                output.write(buffer, 0, count);
            }
            bytes = output.toByteArray();
        }
        if (status < 200 || status >= 300) throw new IOException("雲端連線失敗（" + status + "）。" );
        try {
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (JSONException ex) {
            throw new IOException("雲端回覆格式不正確。", ex);
        }
    }
}
