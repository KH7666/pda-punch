package tw.spx.pdapunch;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecureStore {
    private static final String PREFS = "store_punch_secure_v1";
    private static final String KEY_ALIAS = "store_punch_aes_gcm_v1";
    private static final int IV_BYTES = 12;
    private final SharedPreferences prefs;
    private final Object lock = new Object();

    SecureStore(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    PunchConfig loadConfig() {
        String plain = read("config");
        if (plain == null) return null;
        try {
            return new PunchConfigProxy(new JSONObject(plain)).config;
        } catch (Exception ignored) {
            return null;
        }
    }

    void saveConfig(PunchConfig config) throws Exception {
        write("config", config.toJson().toString());
    }

    void clearConfig() {
        synchronized (lock) { prefs.edit().remove("config").apply(); }
    }

    void clearLastStoreAndCaches() {
        synchronized (lock) { prefs.edit().remove("last_store").remove("list_cache").remove("bad_ui_version").apply(); }
    }

    JSONObject loadStore() {
        return parseObject(read("last_store"));
    }

    void saveStore(JSONObject value) throws Exception {
        write("last_store", value == null ? "{}" : value.toString());
    }

    JSONArray loadQueue() {
        try { return new JSONArray(read("outbox") == null ? "[]" : read("outbox")); }
        catch (JSONException ignored) { return new JSONArray(); }
    }

    void saveQueue(JSONArray value) throws Exception {
        write("outbox", value == null ? "[]" : value.toString());
    }

    JSONObject loadListCache(String point) {
        JSONObject all = parseObject(read("list_cache"));
        return all.optJSONObject(point);
    }

    void saveListCache(String point, JSONObject data) throws Exception {
        synchronized (lock) {
            JSONObject all = parseObject(readUnlocked("list_cache"));
            JSONObject entry = new JSONObject();
            entry.put("data", data);
            entry.put("cachedAt", System.currentTimeMillis());
            all.put(point, entry);
            writeUnlocked("list_cache", all.toString());
        }
    }

    String getBadUiVersion() { return read("bad_ui_version"); }

    void setBadUiVersion(String version) throws Exception { write("bad_ui_version", version == null ? "" : version); }

    private String read(String name) {
        synchronized (lock) {
            return readUnlocked(name);
        }
    }

    private String readUnlocked(String name) {
        String encoded = prefs.getString(name, null);
        if (encoded == null) return null;
        try {
            byte[] packed = Base64.decode(encoded, Base64.NO_WRAP);
            if (packed.length <= IV_BYTES) throw new IllegalArgumentException("Invalid encrypted value");
            ByteBuffer buffer = ByteBuffer.wrap(packed);
            byte[] iv = new byte[IV_BYTES];
            buffer.get(iv);
            byte[] ciphertext = new byte[buffer.remaining()];
            buffer.get(ciphertext);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(ciphertext), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            prefs.edit().remove(name).apply();
            return null;
        }
    }

    private void write(String name, String value) throws Exception {
        synchronized (lock) { writeUnlocked(name, value); }
    }

    private void writeUnlocked(String name, String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(), new SecureRandom());
        byte[] iv = cipher.getIV();
        byte[] ciphertext = cipher.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ByteBuffer packed = ByteBuffer.allocate(iv.length + ciphertext.length);
        packed.put(iv);
        packed.put(ciphertext);
        prefs.edit().putString(name, Base64.encodeToString(packed.array(), Base64.NO_WRAP)).apply();
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        java.security.Key existing = keyStore.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static JSONObject parseObject(String value) {
        try { return new JSONObject(value == null ? "{}" : value); }
        catch (JSONException ignored) { return new JSONObject(); }
    }

    private static final class PunchConfigProxy {
        final PunchConfig config;
        PunchConfigProxy(JSONObject json) throws Exception {
            // Reuse the same validation path used for scanned settings.
            String encoded = QRCodec.encode(json);
            config = PunchConfig.fromQr(encoded);
        }
    }

    private static final class QRCodec {
        static String encode(JSONObject json) {
            return PunchConfig.QR_PREFIX + Base64.encodeToString(json.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        }
    }
}
