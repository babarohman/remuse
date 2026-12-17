package id.museku.pro;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

/**
 * v1.12.0 klien Muse Talk Bridge: satu ruangan bersama di Supabase
 * milik pengguna sendiri. Format dokumen museBridge kompatibel dengan
 * repo fnatyx/musetalk-bridge (MIT) — perilaku/format dipelajari,
 * kode tidak disalin. Kunci anon tersimpan terenkripsi Keystore
 * (Extras.secret), tidak ikut ekspor; kunci service-role ditolak.
 * Tulis memakai baca-gabung-verifikasi berulang (union per cid +
 * anggota) agar pesan bersamaan tidak saling menimpa. Refresh hemat
 * memakai RPC fingerprint bila tersedia.
 * Batas jujur: satu ruangan, teks saja, polling berkala.
 */
public final class Bridge {
    private Bridge() {}
    static final String DOC_KEY = "museBridge";
    private static String cachedHash = null;
    private static String cachedJson = null;

    static String baseUrl(Context c) {
        String u = Store.setting(c, "bridge_url", "").trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }
    static String displayName(Context c) {
        String n = Store.setting(c, "bridge_name", "").trim();
        return n.isEmpty() ? "MuseKu" : n;
    }
    static boolean configured(Context c) {
        return Features.httpsUrlOk(baseUrl(c))
                && Features.bridgeKeyKind(Extras.secret(c, "bridge_anon")) == 1;
    }

    private static HttpURLConnection conn(Context c, String path, String method)
            throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
                new URL(baseUrl(c) + path).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod(method);
        conn.setInstanceFollowRedirects(false);
        String key = Extras.secret(c, "bridge_anon");
        conn.setRequestProperty("apikey", key);
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setRequestProperty("User-Agent", "MuseKuPro");
        return conn;
    }
    private static String readCapped(InputStream in, int cap) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > cap) return null;
            bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8.name());
    }
    private static String errorText(Context c, int code, String body) {
        if (code == 401 || code == 403)
            return Store.t(c, "Kunci anon ditolak server. Salin ulang kunci anon dari Project Settings > API.",
                    "Anon key refused by the server. Copy the anon key again from Project Settings > API.");
        if (code == 404 || (body != null && (body.contains("app_data") || body.contains("PGRST205"))))
            return Store.t(c, "Tabel app_data belum ada. Jalankan SQL setup Bridge di Supabase dulu.",
                    "Table app_data is missing. Run the Bridge setup SQL in Supabase first.");
        return Store.t(c, "Server Supabase mengembalikan error ", "Supabase server returned error ") + code + ".";
    }

    static final class Result {
        JSONObject doc; String error = ""; boolean unchanged = false;
    }

    private static String fingerprint(Context c) {
        try {
            HttpURLConnection conn = conn(c, "/rest/v1/rpc/muse_bridge_fingerprint", "POST");
            conn.setDoOutput(true);
            byte[] data = ("{\"doc_key\":\"" + DOC_KEY + "\"}").getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            if (conn.getResponseCode() != 200) return null;
            String body = readCapped(conn.getInputStream(), 65536);
            JSONArray rows = new JSONArray(body == null ? "[]" : body);
            if (rows.length() == 0) return null;
            String h = rows.optJSONObject(0) == null ? ""
                    : rows.optJSONObject(0).optString("doc_hash", "");
            return h.isEmpty() ? null : h;
        } catch (Exception e) { return null; }
    }

    /** Baca dokumen; unchanged=true bila fingerprint sama dengan cache. */
    static Result fetch(Context c) {
        Result r = new Result();
        if (!configured(c)) {
            r.error = Store.t(c, "Bridge belum diatur (URL Supabase + kunci anon).",
                    "Bridge is not configured yet (Supabase URL + anon key).");
            return r;
        }
        try {
            String hash = fingerprint(c);
            if (hash != null && hash.equals(cachedHash) && cachedJson != null) {
                r.doc = new JSONObject(cachedJson);
                r.unchanged = true;
                return r;
            }
            HttpURLConnection conn = conn(c,
                    "/rest/v1/app_data?key=eq." + DOC_KEY + "&select=value", "GET");
            int code = conn.getResponseCode();
            if (code != 200) {
                String body = "";
                try { body = readCapped(conn.getErrorStream(), 65536); } catch (Exception ignored) {}
                r.error = errorText(c, code, body);
                return r;
            }
            String body = readCapped(conn.getInputStream(), 17 * 1024 * 1024);
            if (body == null) {
                r.error = Store.t(c, "Dokumen Bridge terlalu besar.", "Bridge document is too large.");
                return r;
            }
            JSONArray rows = new JSONArray(body);
            if (rows.length() == 0) { r.doc = null; return r; } // belum dibuat
            String value = rows.optJSONObject(0).optString("value", "");
            cachedJson = value;
            cachedHash = hash;
            r.doc = normalize(new JSONObject(value));
            return r;
        } catch (Exception e) {
            r.error = Store.t(c, "Server Supabase tidak terjangkau. Periksa alamat proyek dan koneksi internet.",
                    "Supabase server unreachable. Check the project address and internet connection.");
            return r;
        }
    }

    static JSONObject normalize(JSONObject doc) {
        JSONObject d = doc == null ? new JSONObject() : doc;
        try {
            if (!d.has("seq")) d.put("seq", 0);
            if (!(d.opt("members") instanceof JSONArray)) d.put("members", new JSONArray());
            if (!(d.opt("messages") instanceof JSONArray)) d.put("messages", new JSONArray());
            if (!(d.opt("stok") instanceof JSONArray)) d.put("stok", new JSONArray());
            if (!(d.opt("monitor") instanceof JSONObject)) d.put("monitor", new JSONObject());
            if (d.optString("roomName", "").trim().isEmpty()) d.put("roomName", "Muse Talk");
        } catch (Exception ignored) {}
        return d;
    }

    private static JSONObject emptyDoc(Context c) {
        JSONObject d = normalize(new JSONObject());
        try {
            JSONObject me = new JSONObject();
            me.put("name", displayName(c));
            me.put("role", "Owner");
            me.put("lastSeen", isoNow());
            d.getJSONArray("members").put(me);
        } catch (Exception ignored) {}
        return d;
    }

    static String isoNow() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    private static String postDoc(Context c, JSONObject doc) {
        try {
            HttpURLConnection conn = conn(c, "/rest/v1/app_data", "POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal");
            JSONObject row = new JSONObject();
            row.put("key", DOC_KEY);
            row.put("value", doc.toString());
            byte[] data = new JSONArray().put(row).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = conn.getOutputStream()) { out.write(data); }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String body = "";
                try { body = readCapped(conn.getErrorStream(), 65536); } catch (Exception ignored) {}
                return errorText(c, code, body);
            }
            cachedJson = doc.toString();
            cachedHash = null;
            return "";
        } catch (Exception e) {
            return Store.t(c, "Server Supabase tidak terjangkau saat menyimpan.",
                    "Supabase server unreachable while saving.");
        }
    }

    /** Gabung anggota per nama; lastSeen terbaru menang, field lain dipertahankan. */
    private static JSONArray unionMembers(Context c, JSONArray a, JSONArray b) {
        List<JSONObject> order = new ArrayList<>();
        java.util.Map<String, JSONObject> byName = new java.util.LinkedHashMap<>();
        for (JSONArray arr : new JSONArray[]{a, b}) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m == null || m.optString("name", "").isEmpty()) continue;
                String name = m.optString("name");
                JSONObject prev = byName.get(name);
                if (prev == null) {
                    byName.put(name, m);
                    order.add(m);
                } else if (m.optString("lastSeen", "").compareTo(
                        prev.optString("lastSeen", "")) > 0) {
                    try { prev.put("lastSeen", m.optString("lastSeen")); }
                    catch (Exception ignored) {}
                }
            }
        }
        if (!byName.containsKey(displayName(c))) {
            JSONObject me = new JSONObject();
            try {
                me.put("name", displayName(c));
                me.put("role", "Owner");
                me.put("lastSeen", isoNow());
            } catch (Exception ignored) {}
            order.add(me);
        }
        JSONArray out = new JSONArray();
        for (JSONObject m : order) out.put(m);
        return out;
    }

    /** Gabung pesan per cid (tanpa cid dipertahankan), urut id. */
    private static JSONArray unionMessages(JSONArray a, JSONArray b, JSONObject add) {
        List<JSONObject> noCid = new ArrayList<>();
        java.util.Map<String, JSONObject> byCid = new java.util.LinkedHashMap<>();
        for (JSONArray arr : new JSONArray[]{a, b}) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject m = arr.optJSONObject(i);
                if (m == null) continue;
                String cid = m.optString("cid", "");
                if (!cid.isEmpty()) byCid.putIfAbsent(cid, m);
                else noCid.add(m);
            }
        }
        if (add != null) byCid.putIfAbsent(add.optString("cid", ""), add);
        List<JSONObject> all = new ArrayList<>(noCid);
        all.addAll(byCid.values());
        all.sort((x, y) -> Long.compare(x.optLong("id", 0), y.optLong("id", 0)));
        JSONArray out = new JSONArray();
        for (JSONObject m : all) out.put(m);
        return out;
    }

    interface Apply { void apply(JSONObject doc) throws Exception; }
    interface Verify { boolean ok(JSONObject doc); }

    /**
     * Tulis dengan baca-gabung-verifikasi maks 3 percobaan: pesan yang
     * masuk di antara bacaan tidak tertimpa (union per cid).
     */
    static Result write(Context c, JSONObject desiredMessage, Apply apply, Verify verify) {
        Result last = new Result();
        for (int attempt = 0; attempt < 3; attempt++) {
            Result fetched = fetch(c);
            if (!fetched.error.isEmpty()) return fetched;
            JSONObject fresh = fetched.doc == null ? emptyDoc(c) : normalize(fetched.doc);
            JSONObject toAdd = null;
            if (desiredMessage != null) {
                boolean already = false;
                JSONArray msgs = fresh.optJSONArray("messages");
                long maxId = fresh.optLong("seq", 0);
                for (int i = 0; msgs != null && i < msgs.length(); i++) {
                    JSONObject m = msgs.optJSONObject(i);
                    if (m == null) continue;
                    if (desiredMessage.optString("cid").equals(m.optString("cid"))) already = true;
                    maxId = Math.max(maxId, m.optLong("id", 0));
                }
                if (!already) {
                    try {
                        toAdd = new JSONObject(desiredMessage.toString());
                        toAdd.put("id", maxId + 1);
                    } catch (Exception ignored) {}
                }
            }
            Result latestR = fetch(c);
            JSONObject latest = latestR.doc == null ? fresh : normalize(latestR.doc);
            JSONObject doc = latest;
            try {
                doc.put("members", unionMembers(c,
                        latest.optJSONArray("members"), fresh.optJSONArray("members")));
                doc.put("messages", unionMessages(
                        latest.optJSONArray("messages"), fresh.optJSONArray("messages"), toAdd));
                long seq = Math.max(latest.optLong("seq", 0), fresh.optLong("seq", 0));
                JSONArray msgs = doc.optJSONArray("messages");
                for (int i = 0; msgs != null && i < msgs.length(); i++) {
                    JSONObject m = msgs.optJSONObject(i);
                    if (m != null) seq = Math.max(seq, m.optLong("id", 0));
                }
                doc.put("seq", seq);
                // Sentuh lastSeen sendiri agar status online jujur.
                JSONArray members = doc.optJSONArray("members");
                for (int i = 0; members != null && i < members.length(); i++) {
                    JSONObject m = members.optJSONObject(i);
                    if (m != null && displayName(c).equals(m.optString("name")))
                        m.put("lastSeen", isoNow());
                }
                if (apply != null) apply.apply(doc);
            } catch (Exception e) {
                last.error = String.valueOf(e.getMessage());
                return last;
            }
            String err = postDoc(c, doc);
            if (!err.isEmpty()) { last.error = err; return last; }
            cachedHash = null;
            Result verified = fetch(c);
            if (!verified.error.isEmpty() || verified.doc == null) continue;
            boolean memberOk = false, messageOk = desiredMessage == null;
            JSONArray members = verified.doc.optJSONArray("members");
            for (int i = 0; members != null && i < members.length(); i++) {
                JSONObject m = members.optJSONObject(i);
                if (m != null && displayName(c).equals(m.optString("name"))) memberOk = true;
            }
            JSONArray msgs = verified.doc.optJSONArray("messages");
            for (int i = 0; desiredMessage != null && msgs != null && i < msgs.length(); i++) {
                JSONObject m = msgs.optJSONObject(i);
                if (m != null && desiredMessage.optString("cid").equals(m.optString("cid")))
                    messageOk = true;
            }
            boolean customOk = verify == null || verify.ok(verified.doc);
            if (memberOk && messageOk && customOk) return verified;
            last = verified;
        }
        last.error = Store.t(c, "Tulisan tertimpa beberapa kali dan belum terverifikasi. Coba lagi sebentar lagi.",
                "The write was overwritten several times and is not verified yet. Try again shortly.");
        return last;
    }

    static JSONObject newMessage(String from, String text, long replyToId) {
        JSONObject m = new JSONObject();
        try {
            m.put("from", from);
            m.put("text", text);
            m.put("kind", "chat");
            m.put("room", "umum");
            m.put("ts", isoNow());
            m.put("cid", from + "-" + System.currentTimeMillis() + "-"
                    + UUID.randomUUID().toString().substring(0, 8));
            if (replyToId > 0) m.put("replyTo", replyToId);
        } catch (Exception ignored) {}
        return m;
    }

    static Result send(Context c, String text, long replyToId) {
        return write(c, newMessage(displayName(c), text, replyToId), null, null);
    }

    /** Posting sebagai nama akun MuseKu (balasan akun di ruangan Bridge). */
    static Result postAs(Context c, String from, String text, long replyToId) {
        if (!configured(c)) {
            Result r = new Result();
            r.error = "bridge-not-configured";
            return r;
        }
        return write(c, newMessage(from, text, replyToId), null, null);
    }

    static Result toggleReaction(Context c, String messageKey, String emoji) {
        final String me = displayName(c);
        // Tentukan arah dari dokumen terakhir yang diketahui.
        Result cur = fetch(c);
        if (!cur.error.isEmpty()) return cur;
        boolean desired = true;
        if (cur.doc != null) {
            JSONObject target = findMessage(cur.doc, messageKey);
            if (target != null) {
                JSONObject reactions = target.optJSONObject("reactions");
                JSONArray users = reactions == null ? null : reactions.optJSONArray(emoji);
                for (int i = 0; users != null && i < users.length(); i++)
                    if (me.equals(users.optString(i))) desired = false;
            }
        }
        final boolean want = desired;
        return write(c, null, doc -> {
            JSONObject target = findMessage(doc, messageKey);
            if (target == null) throw new Exception(Store.t(c,
                    "Pesan reaksi tidak ditemukan lagi.", "The reacted message is gone."));
            JSONObject reactions = target.optJSONObject("reactions");
            if (reactions == null) reactions = new JSONObject();
            JSONArray users = reactions.optJSONArray(emoji);
            List<String> list = new ArrayList<>();
            for (int i = 0; users != null && i < users.length(); i++) list.add(users.optString(i));
            list = Features.toggleReactionUsers(list, me);
            // toggleReactionUsers membalik; paksa ke arah yang diinginkan
            // bila dokumen berubah di antara bacaan.
            if (want && !list.contains(me)) list.add(me);
            if (!want) list.remove(me);
            if (list.isEmpty()) reactions.remove(emoji);
            else reactions.put(emoji, new JSONArray(list));
            if (reactions.length() == 0) target.remove("reactions");
            else target.put("reactions", reactions);
        }, doc -> {
            JSONObject target = findMessage(doc, messageKey);
            if (target == null) return false;
            JSONObject reactions = target.optJSONObject("reactions");
            JSONArray users = reactions == null ? null : reactions.optJSONArray(emoji);
            boolean has = false;
            for (int i = 0; users != null && i < users.length(); i++)
                if (me.equals(users.optString(i))) has = true;
            return has == want;
        });
    }

    static JSONObject findMessage(JSONObject doc, String key) {
        JSONArray msgs = doc == null ? null : doc.optJSONArray("messages");
        for (int i = 0; msgs != null && i < msgs.length(); i++) {
            JSONObject m = msgs.optJSONObject(i);
            if (m != null && key.equals(messageKey(m))) return m;
        }
        return null;
    }
    static String messageKey(JSONObject m) {
        String cid = m.optString("cid", "");
        return cid.isEmpty() ? "id-" + m.optLong("id", 0) : cid;
    }
    static List<JSONObject> visibleMessages(JSONObject doc) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray msgs = doc == null ? null : doc.optJSONArray("messages");
        Set<String> seen = new HashSet<>();
        for (int i = 0; msgs != null && i < msgs.length(); i++) {
            JSONObject m = msgs.optJSONObject(i);
            if (m == null) continue;
            if (!Features.bridgeVisible(m.optString("kind", ""), m.optString("room", ""))) continue;
            if (!seen.add(messageKey(m))) continue;
            out.add(m);
        }
        out.sort((x, y) -> Long.compare(x.optLong("id", 0), y.optLong("id", 0)));
        return out;
    }
    /** Uji koneksi: baca dokumen (membuatnya bila belum ada, seperti web). */
    static String test(Context c) {
        if (!configured(c))
            return Store.t(c, "Isi URL Supabase HTTPS dan kunci anon dulu.",
                    "Fill in the HTTPS Supabase URL and anon key first.");
        Result r = write(c, null, null, null);
        if (!r.error.isEmpty()) return r.error;
        int members = r.doc == null || r.doc.optJSONArray("members") == null
                ? 0 : r.doc.optJSONArray("members").length();
        return Store.t(c, "Terhubung. Ruangan \"", "Connected. Room \"")
                + (r.doc == null ? "Muse Talk" : r.doc.optString("roomName", "Muse Talk"))
                + Store.t(c, "\", ", "\", ") + members
                + Store.t(c, " anggota.", " members.");
    }
}
