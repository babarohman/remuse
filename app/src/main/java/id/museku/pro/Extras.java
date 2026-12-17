package id.museku.pro;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * v1.11.0 paket rekomendasi: WebDAV Auto-Sync AES-256, Agent Bridge
 * webhook, VPN Leak Guard (IP+negara), laporan Audit Semua.
 * Rahasia (kata sandi WebDAV, URL webhook yang bisa memuat token)
 * disimpan terenkripsi kunci Android Keystore, tidak ikut ekspor
 * pengaturan (allowlist Features.settingsKeyAllowed menolaknya).
 * Semua jaringan HTTPS saja, timeout terbatas, respons dibatasi.
 */
public final class Extras {
    private Extras() {}

    // ---------- rahasia Keystore ----------
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        String alias = "museku_extras";
        if (ks.containsAlias(alias)) return (SecretKey) ks.getKey(alias, null);
        KeyGenerator gen = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }
    static boolean saveSecret(Context c, String name, String value) {
        try {
            if (value == null || value.isEmpty()) {
                Store.setSetting(c, "x_" + name + "_iv", "");
                Store.setSetting(c, "x_" + name + "_ct", "");
                return true;
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] ct = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            Store.setSetting(c, "x_" + name + "_iv",
                    Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
            Store.setSetting(c, "x_" + name + "_ct",
                    Base64.encodeToString(ct, Base64.NO_WRAP));
            return true;
        } catch (Exception e) { return false; }
    }
    static String secret(Context c, String name) {
        try {
            String iv = Store.setting(c, "x_" + name + "_iv", "");
            String ct = Store.setting(c, "x_" + name + "_ct", "");
            if (iv.isEmpty() || ct.isEmpty()) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP)),
                    StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }

    // ---------- HTTP terbatas ----------
    private static String readCapped(InputStream in, int cap) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > cap) return null;
            bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8.name());
    }
    private static HttpURLConnection conn(String url, String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", "MuseKuPro");
        c.setInstanceFollowRedirects(false); // jangan ikuti redirect ke http
        return c;
    }

    // ---------- Agent Bridge webhook ----------
    static boolean webhookEnabled(Context c) {
        return "1".equals(Store.setting(c, "webhook_on", "0"))
                && Features.httpsUrlOk(secret(c, "webhook_url"));
    }
    /** Kirim hasil ke webhook user (utas latar). Gagal dicatat di status. */
    static void webhookSend(Context c, String kind, String title, String body) {
        if (!webhookEnabled(c)) return;
        Context app = c.getApplicationContext();
        new Thread(() -> {
            String status = webhookPost(app, kind, title, body);
            Store.setSetting(app, "webhook_last_status", status);
            Store.setSetting(app, "webhook_last_at",
                    String.valueOf(System.currentTimeMillis()));
        }).start();
    }
    static String webhookPost(Context c, String kind, String title, String body) {
        String url = secret(c, "webhook_url");
        if (!Features.httpsUrlOk(url))
            return Store.t(c, "URL webhook tidak sah (wajib HTTPS).",
                    "Webhook URL invalid (HTTPS required).");
        try {
            JSONObject o = new JSONObject();
            o.put("app", "MuseKu Pro");
            o.put("kind", kind);
            o.put("title", title == null ? "" : title);
            // Telegram Bot API menerima field text; webhook umum membaca body.
            o.put("text", (title == null ? "" : title + "\n")
                    + (body == null ? "" : body));
            o.put("body", body == null ? "" : body);
            o.put("at", System.currentTimeMillis());
            HttpURLConnection conn = conn(url, "POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] data = o.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            int code = conn.getResponseCode();
            try { readCapped(conn.getInputStream(), 65536); } catch (Exception ignored) {}
            return code >= 200 && code < 300
                    ? Store.t(c, "Terkirim (HTTP ", "Sent (HTTP ") + code + ")"
                    : Store.t(c, "Webhook menolak (HTTP ", "Webhook refused (HTTP ") + code + ")";
        } catch (Exception e) {
            return Store.t(c, "Gagal menghubungi webhook: ",
                    "Could not reach webhook: ") + e.getClass().getSimpleName();
        }
    }

    // ---------- WebDAV Auto-Sync AES-256 ----------
    static String webdavBase(Context c) {
        String u = Store.setting(c, "webdav_url", "").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }
    static boolean webdavConfigured(Context c) {
        return Features.httpsUrlOk(webdavBase(c))
                && !Store.setting(c, "webdav_user", "").isEmpty()
                && !secret(c, "webdav_pass").isEmpty();
    }
    private static HttpURLConnection dav(Context c, String method) throws Exception {
        HttpURLConnection conn = conn(webdavBase(c) + "/museku-pengaturan.json.enc",
                method);
        String auth = Store.setting(c, "webdav_user", "") + ":" + secret(c, "webdav_pass");
        conn.setRequestProperty("Authorization", "Basic " + Base64.encodeToString(
                auth.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
        return conn;
    }
    /** Waktu ubah berkas remote (ms), 0 bila tidak ada/gagal dibaca. */
    static long webdavRemoteMtime(Context c) {
        try {
            HttpURLConnection conn = dav(c, "HEAD");
            if (conn.getResponseCode() != 200) return 0;
            long lm = conn.getLastModified();
            return Math.max(0, lm);
        } catch (Exception e) { return 0; }
    }
    /**
     * Unggah pengaturan terenkripsi AES-256 (SessionCrypto, kata sandi
     * WebDAV user). Konflik: remote lebih baru sejak sinkron terakhir
     * dan lokal berubah sesudahnya -> berhenti, tidak menimpa diam-diam
     * (kecuali force sesudah user memilih).
     */
    static String webdavUpload(Context c, boolean force) {
        if (!webdavConfigured(c))
            return Store.t(c, "WebDAV belum diatur lengkap.",
                    "WebDAV is not fully configured.");
        try {
            long lastSync = parseLong(Store.setting(c, "webdav_last_sync", "0"));
            long localChanged = Store.file(c, "settings.json").lastModified();
            long remote = webdavRemoteMtime(c);
            if (!force && Features.webdavConflict(remote, lastSync,
                    localChanged > lastSync))
                return Store.t(c,
                        "Konflik: berkas di server lebih baru sejak sinkron terakhir. Unduh dulu atau paksa unggah.",
                        "Conflict: the server file is newer since the last sync. Download first or force upload.");
            String plain = Store.exportSettings(c).toString();
            String payload = SessionCrypto.encrypt(plain,
                    secret(c, "webdav_pass").toCharArray()).toString(2);
            HttpURLConnection conn = dav(c, "PUT");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] data = payload.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300)
                return Store.t(c, "Server WebDAV menolak unggahan (HTTP ",
                        "WebDAV server refused upload (HTTP ") + code + ")";
            long now = System.currentTimeMillis();
            Store.setSetting(c, "webdav_last_sync", String.valueOf(now));
            Store.setSetting(c, "webdav_local_changed", "0");
            return Store.t(c, "Pengaturan terenkripsi tersinkron ke WebDAV.",
                    "Encrypted settings synced to WebDAV.");
        } catch (Exception e) {
            return Store.t(c, "Sinkron WebDAV gagal: ", "WebDAV sync failed: ")
                    + e.getClass().getSimpleName();
        }
    }
    /** Unduh + terapkan pengaturan dari WebDAV (pemanggil sudah konfirmasi). */
    static String webdavDownload(Context c) {
        if (!webdavConfigured(c))
            return Store.t(c, "WebDAV belum diatur lengkap.",
                    "WebDAV is not fully configured.");
        try {
            HttpURLConnection conn = dav(c, "GET");
            int code = conn.getResponseCode();
            if (code == 404)
                return Store.t(c, "Belum ada berkas sinkron di server.",
                        "No sync file on the server yet.");
            if (code != 200)
                return Store.t(c, "Server WebDAV menolak unduhan (HTTP ",
                        "WebDAV server refused download (HTTP ") + code + ")";
            String payload;
            try (InputStream in = conn.getInputStream()) {
                payload = readCapped(in, 4_000_000);
            }
            if (payload == null)
                return Store.t(c, "Berkas sinkron terlalu besar/rusak.",
                        "Sync file too large or damaged.");
            JSONObject envelope = new JSONObject(payload);
            if (!envelope.optBoolean("encrypted", false))
                return Store.t(c, "Berkas di server tidak terenkripsi, ditolak.",
                        "Server file is not encrypted; refused.");
            String plain = SessionCrypto.decrypt(envelope,
                    secret(c, "webdav_pass").toCharArray());
            JSONObject pkg = new JSONObject(plain);
            int applied = Store.importSettings(c, pkg);
            if (applied < 0)
                return Store.t(c, "Isi berkas sinkron tidak dikenali.",
                        "Sync file content not recognized.");
            long now = System.currentTimeMillis();
            Store.setSetting(c, "webdav_last_sync", String.valueOf(now));
            Store.setSetting(c, "webdav_local_changed", "0");
            return Store.t(c, "Pengaturan dari WebDAV diterapkan (",
                    "Settings from WebDAV applied (") + applied
                    + Store.t(c, " butir).", " items).");
        } catch (Exception e) {
            return Store.t(c, "Unduh WebDAV gagal (kata sandi salah/berkas rusak): ",
                    "WebDAV download failed (wrong password/damaged file): ")
                    + e.getClass().getSimpleName();
        }
    }
    /** Sinkron otomatis berkala saat aplikasi dibuka (interval jam). */
    static void webdavAutoCheck(Context c) {
        try {
            int hours = Integer.parseInt(Store.setting(c, "webdav_auto_hours", "0"));
            if (hours <= 0 || !webdavConfigured(c)) return;
            long last = parseLong(Store.setting(c, "webdav_last_sync", "0"));
            if (System.currentTimeMillis() - last < hours * 3600_000L) return;
            Context app = c.getApplicationContext();
            new Thread(() -> Store.setSetting(app, "webdav_last_status",
                    webdavUpload(app, false))).start();
        } catch (Exception ignored) {}
    }
    static long parseLong(String s) {
        try { return Long.parseLong(s == null ? "0" : s.trim()); }
        catch (Exception e) { return 0; }
    }

    // ---------- VPN Leak Guard ----------
    static boolean vpnActive(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm != null ? cm.getActiveNetwork() : null;
            NetworkCapabilities caps = net != null
                    ? cm.getNetworkCapabilities(net) : null;
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Exception e) { return false; }
    }
    /** IP publik + negara (ipapi.co). {ip, negara} atau kosong bila gagal. */
    static String[] ipCountry(String ip) {
        try {
            String url = ip == null || ip.isEmpty()
                    ? "https://ipapi.co/json/"
                    : "https://ipapi.co/" + ip.trim() + "/json/";
            HttpURLConnection conn = conn(url, "GET");
            if (conn.getResponseCode() != 200) return new String[]{"", ""};
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readCapped(in, 65536);
            }
            if (body == null) return new String[]{"", ""};
            JSONObject o = new JSONObject(body);
            return new String[]{o.optString("ip", ip == null ? "" : ip),
                    o.optString("country_name", "")};
        } catch (Exception e) { return new String[]{"", ""}; }
    }

    // ---------- Audit Semua ----------
    /** Laporan ringkas per akun dari sinyal yang sudah terbukti tersimpan. */
    static String auditReport(Context c, List<Integer> slots) {
        StringBuilder sb = new StringBuilder();
        int sehat = 0, perhatian = 0, masalah = 0;
        for (int slot : slots) {
            int score = Store.healthScore(c, slot);
            boolean expired = Store.sessionExpired(c, slot);
            int sel = Jobs.selectorHealthState(c, slot);
            int grade = Features.auditGrade(score, expired, sel);
            if (grade == 2) sehat++; else if (grade == 1) perhatian++; else masalah++;
            JSONObject usage = Store.usage(c, slot);
            String left = usage.optString("tokensLeft", "");
            JSONObject proxy = Store.proxy(c, slot);
            sb.append(grade == 2 ? "● " : grade == 1 ? "◐ " : "○ ")
              .append(Store.displayName(c, slot))
              .append(" · ").append(score).append("/100 · ")
              .append(expired ? Store.t(c, "sesi kedaluwarsa", "session expired")
                      : Store.t(c, "sesi hidup", "session alive"))
              .append(" · ").append(Store.t(c, "kolom chat ", "chat box "))
              .append(Jobs.selectorHealthLabel(c, slot));
            if (!left.isEmpty()) sb.append(" · ").append(Store.t(c, "sisa token ", "tokens left "))
                    .append(left);
            if (proxy != null && proxy.optBoolean("enabled", false))
                sb.append(" · proxy ").append(proxy.optString("type", "http"));
            String country = Store.setting(c, "ip_country_" + slot, "");
            if (!country.isEmpty()) sb.append(" · ").append(country);
            sb.append("\n");
        }
        sb.append("\n").append(Store.t(c, "Ringkasan: ", "Summary: "))
          .append(sehat).append(Store.t(c, " sehat, ", " healthy, "))
          .append(perhatian).append(Store.t(c, " perlu perhatian, ", " need attention, "))
          .append(masalah).append(Store.t(c, " bermasalah.", " failing."));
        return sb.toString().trim();
    }
}
