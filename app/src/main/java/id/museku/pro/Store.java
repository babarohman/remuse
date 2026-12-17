package id.museku.pro;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Penyimpanan berbasis file di filesDir — terbaca semua proses slot. */
public final class Store {
    public static final int SLOT_TOTAL = 20;
    public static final int WARM_CAP = 5;
    public static final String HOME_URL = "https://muse.ai";
    private Store() {}

    public static File dir(Context c) { File d = new File(c.getFilesDir(), "museku"); if (!d.exists()) d.mkdirs(); return d; }
    public static File file(Context c, String name) { return new File(dir(c), name); }

    // --- kunci antar-proses: 20 slot = 20 proses menulis file yang sama ---
    private static final Object MON = new Object();
    private static final ThreadLocal<Map<String, Integer>> LOCK_DEPTH =
            ThreadLocal.withInitial(HashMap::new);
    private static final ThreadLocal<Map<String, Object[]>> LOCK_HELD =
            ThreadLocal.withInitial(HashMap::new);

    /** Jalankan aksi di bawah kunci file antar-proses untuk berkas {@code name}. Reentrant per thread. */
    static void withLock(Context c, String name, Runnable action) {
        synchronized (MON) {
            Map<String, Integer> depth = LOCK_DEPTH.get();
            int d = depth.getOrDefault(name, 0);
            if (d > 0) {
                depth.put(name, d + 1);
                try { action.run(); } finally { depth.put(name, d); }
                return;
            }
            RandomAccessFile raf = null;
            FileLock lock = null;
            try {
                raf = new RandomAccessFile(file(c, name + ".lock"), "rw");
                FileChannel ch = raf.getChannel();
                lock = ch.lock();
                LOCK_HELD.get().put(name, new Object[]{raf, lock});
                depth.put(name, 1);
                action.run();
            } catch (Exception e) {
                // Kunci gagal didapat (mis. filesystem aneh): tetap jalankan aksi
                // daripada kehilangan data; tulis atomik via tmp+rename masih berlaku.
                if (depth.getOrDefault(name, 0) == 0) {
                    depth.put(name, 1);
                    try { action.run(); } finally { depth.remove(name); }
                } else throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
            } finally {
                depth.remove(name);
                Object[] held = LOCK_HELD.get().remove(name);
                if (held != null) {
                    try { ((FileLock) held[1]).release(); } catch (Exception ignored) {}
                    try { ((RandomAccessFile) held[0]).close(); } catch (Exception ignored) {}
                } else {
                    try { if (lock != null) lock.release(); } catch (Exception ignored) {}
                    try { if (raf != null) raf.close(); } catch (Exception ignored) {}
                }
            }
        }
    }

    // A15: batas tulis di bawah batas baca agar berkas yang ditulis selalu
    // bisa dibaca utuh; melewati batas = ditolak eksplisit, bukan terpotong.
    public static final int WRITE_CAP = 3_900_000;
    private static volatile String lastStoreError = "";
    /** Error penyimpanan terakhir ("" = tidak ada); untuk diagnostik/UI jujur. */
    public static String lastStoreError() { return lastStoreError; }
    public static void clearStoreError() { lastStoreError = ""; }

    // A31: cache isi berkas per nama, divalidasi mtime+ukuran. Rename atomik
    // penulis lain mengubah mtime/ukuran, jadi cache tidak menyajikan basi.
    private static final Map<String, Object[]> RAW_CACHE = new HashMap<>();
    private static String cachedRaw(Context c, String name) {
        File f = file(c, name);
        if (!f.exists()) return null;
        long mtime = f.lastModified(), len = f.length();
        synchronized (RAW_CACHE) {
            Object[] hit = RAW_CACHE.get(name);
            if (hit != null && (Long) hit[0] == mtime && (Long) hit[1] == len)
                return (String) hit[2];
        }
        return null;
    }
    private static void cacheRaw(Context c, String name, String raw) {
        File f = file(c, name);
        synchronized (RAW_CACHE) {
            if (raw == null || !f.exists()) RAW_CACHE.remove(name);
            else RAW_CACHE.put(name, new Object[]{f.lastModified(), f.length(), raw});
        }
    }
    /** Buang cache satu berkas (sesudah berkas diubah di luar Store.write). */
    public static void invalidateCache(String name) {
        synchronized (RAW_CACHE) { RAW_CACHE.remove(name); }
    }

    public static void write(Context c, String name, String text) {
        if (text == null) text = "";
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > WRITE_CAP) {
            lastStoreError = "write-too-large:" + name + ":" + bytes.length;
            return; // tolak: berkas lama yang bagus tidak ditimpa (A15)
        }
        String body = text;
        withLock(c, name, () -> {
            try {
                File dst = file(c, name);
                // A15: .bak selalu versi BAGUS terakhir sebelum ditimpa,
                // bukan salinan rusak. Hanya untuk JSON yang terparse.
                if (name.endsWith(".json") && dst.exists()) {
                    String prev = readRaw(c, name);
                    if (prev != null && !prev.trim().isEmpty() && parsesJson(prev)) {
                        File bakTmp = file(c, name + ".bak.tmp" + android.os.Process.myPid());
                        try (FileOutputStream o = new FileOutputStream(bakTmp)) {
                            o.write(prev.getBytes(StandardCharsets.UTF_8));
                        }
                        if (!bakTmp.renameTo(file(c, name + ".bak"))) bakTmp.delete();
                    }
                }
                File tmp = file(c, name + ".tmp" + android.os.Process.myPid());
                try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(bytes); }
                if (!tmp.renameTo(dst)) {
                    try (FileOutputStream o = new FileOutputStream(dst)) { o.write(bytes); }
                    tmp.delete();
                }
                cacheRaw(c, name, body);
            } catch (Exception e) {
                lastStoreError = "write-failed:" + name + ":" + e.getClass().getSimpleName();
            }
        });
    }
    private static boolean parsesJson(String raw) {
        try { new JSONObject(raw); return true; } catch (Exception e) {
            try { new JSONArray(raw); return true; } catch (Exception e2) { return false; }
        }
    }

    private static final int READ_CAP = 4_000_000;

    /**
     * Baca berkas utuh. Berkas melewati READ_CAP = error eksplisit (null +
     * lastStoreError), TIDAK dipotong diam-diam lalu tertimpa kosong (A15).
     */
    private static String readRaw(Context c, String name) {
        File f = file(c, name);
        if (!f.exists()) return null;
        if (f.length() > READ_CAP) {
            lastStoreError = "read-too-large:" + name + ":" + f.length();
            return null;
        }
        String hit = cachedRaw(c, name);
        if (hit != null) return hit;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bos.size() + n > READ_CAP) {
                    lastStoreError = "read-too-large:" + name;
                    return null;
                }
                bos.write(buf, 0, n);
            }
            String raw = bos.toString(StandardCharsets.UTF_8.name());
            cacheRaw(c, name, raw);
            return raw;
        } catch (Exception e) { return null; }
    }

    public static String read(Context c, String name, String def) {
        String hit = cachedRaw(c, name);
        if (hit != null && !hit.isEmpty()) return hit;
        String[] out = {def};
        withLock(c, name, () -> {
            String raw = readRaw(c, name);
            if (raw != null && !raw.isEmpty()) out[0] = raw;
        });
        return out[0];
    }

    /**
     * JSON rusak: salinan rusak disimpan ke .corrupt (bukti), .bak versi
     * bagus TIDAK disentuh, lalu pemulihan membaca .bak (A15).
     */
    private static void backupCorrupt(Context c, String name, String raw) {
        try {
            File corrupt = file(c, name + ".corrupt");
            try (FileOutputStream o = new FileOutputStream(corrupt)) {
                o.write(raw.getBytes(StandardCharsets.UTF_8));
            }
            lastStoreError = "json-corrupt:" + name;
        } catch (Exception ignored) {}
    }

    public static JSONObject json(Context c, String name) {
        String hit = cachedRaw(c, name);
        if (hit != null && !hit.trim().isEmpty()) {
            try { return new JSONObject(hit); } catch (Exception ignored) { /* jalur kunci */ }
        }
        JSONObject[] out = {new JSONObject()};
        withLock(c, name, () -> {
            String raw = readRaw(c, name);
            if (raw == null || raw.trim().isEmpty()) return;
            try { out[0] = new JSONObject(raw); return; }
            catch (Exception corrupt) { backupCorrupt(c, name, raw); }
            String bak = readRaw(c, name + ".bak");
            if (bak != null && !bak.equals(raw)) {
                try { out[0] = new JSONObject(bak); } catch (Exception ignored) {}
            }
        });
        return out[0];
    }

    public static JSONArray jsonArray(Context c, String name) {
        String hit = cachedRaw(c, name);
        if (hit != null && !hit.trim().isEmpty()) {
            try { return new JSONArray(hit); } catch (Exception ignored) { /* jalur kunci */ }
        }
        JSONArray[] out = {new JSONArray()};
        withLock(c, name, () -> {
            String raw = readRaw(c, name);
            if (raw == null || raw.trim().isEmpty()) return;
            try { out[0] = new JSONArray(raw); return; }
            catch (Exception corrupt) { backupCorrupt(c, name, raw); }
            String bak = readRaw(c, name + ".bak");
            if (bak != null && !bak.equals(raw)) {
                try { out[0] = new JSONArray(bak); } catch (Exception ignored) {}
            }
        });
        return out[0];
    }

    public static void putJson(Context c, String name, JSONObject o) { write(c, name, o.toString()); }

    /** Read-modify-write objek JSON di bawah satu kunci antar-proses. */
    private static void mutateJson(Context c, String name, java.util.function.Consumer<JSONObject> fn) {
        withLock(c, name, () -> {
            JSONObject o = json(c, name);
            fn.accept(o);
            putJson(c, name, o);
        });
    }

    // --- pengaturan umum ---
    public static String setting(Context c, String key, String def) { return json(c, "settings.json").optString(key, def); }
    public static void setSetting(Context c, String key, String val) {
        mutateJson(c, "settings.json", o -> { try { o.put(key, val); } catch (Exception ignored) {} });
    }
    /** v1.10.5 mode kirim: "reliable" (default, halaman depan) / "background". */
    public static String sendMode(Context c) {
        String v = setting(c, "send_mode", "reliable");
        return "background".equals(v) ? "background" : "reliable";
    }
    public static boolean en(Context c) { return "en".equals(setting(c, "lang", "id")); }
    public static String t(Context c, String id, String en) { return en(c) ? en : id; }

    // --- slot ---
    public static String slotName(Context c, int slot) {
        String n = json(c, "slots.json").optString("name" + slot, "");
        return n.isEmpty() ? t(c, "Akun ", "Account ") + slot : n;
    }
    public static void setSlotName(Context c, int slot, String name) {
        mutateJson(c, "slots.json", o -> { try { o.put("name" + slot, name); } catch (Exception ignored) {} });
    }
    public static boolean slotUsed(Context c, int slot) { return json(c, "slots.json").optBoolean("used" + slot, false); }
    /**
     * Tandai slot tertaut/tidak. used=true hanya sesudah login terbukti
     * (probe composer/login) dan sekaligus mencatat bukti pernah-login
     * "everLoginN" untuk pemulihan A1. used=false berarti reset/lepas
     * tautan: bukti pernah-login ikut dihapus agar slot reset tidak
     * pernah dibangkitkan recoverUsedSlots.
     */
    public static void setSlotUsed(Context c, int slot, boolean used) {
        mutateJson(c, "slots.json", o -> { try {
            o.put("used" + slot, used);
            if (used) o.put("everLogin" + slot, System.currentTimeMillis());
            else o.remove("everLogin" + slot);
        } catch (Exception ignored) {} });
    }
    /** Bukti pernah-login slot (epoch ms, 0 = tidak ada / sudah direset). */
    public static long slotEverLoggedInAt(Context c, int slot) {
        return json(c, "slots.json").optLong("everLogin" + slot, 0);
    }
    /**
     * A1: pulihkan flag used yang hilang/rusak HANYA bila ada bukti
     * pernah-login (everLoginN) dan tidak ada reset tertunda. Metadata
     * semata (nama/grup/tag/catatan/avatar) BUKAN bukti — slot yang
     * direset memang masih bermetadata dan tidak boleh bangkit lagi
     * (bug v1.9.1). Slot tertaut saat ini yang belum punya bukti
     * (pengguna lama) buktinya dicatat sekarang (migrasi). Slot reset
     * tertunda dipaksa used=false + bukti/catatan dibersihkan.
     * Kembalikan jumlah slot yang dipulihkan.
     */
    public static int recoverUsedSlots(Context c) {
        int[] recovered = {0};
        List<Integer> clearEvents = new ArrayList<>();
        mutateJson(c, "slots.json", o -> {
            for (int slot = 1; slot <= SLOT_TOTAL; slot++) {
                boolean used = o.optBoolean("used" + slot, false);
                boolean pending = o.optBoolean("resetPending" + slot, false);
                boolean ever = o.optLong("everLogin" + slot, 0) > 0;
                try {
                    if (pending) {
                        // Reset belum tuntas: jangan tampil tertaut.
                        if (used) o.put("used" + slot, false);
                        o.remove("everLogin" + slot);
                        o.remove("note" + slot);
                        clearEvents.add(slot);
                    } else if (used && !ever) {
                        o.put("everLogin" + slot, System.currentTimeMillis());
                    } else if (Features.slotRecoverable(used, pending, ever)) {
                        o.put("used" + slot, true);
                        recovered[0]++;
                    }
                } catch (Exception ignored) {}
            }
        });
        for (int slot : clearEvents) clearSlotEvents(c, slot);
        return recovered[0];
    }
    // --- reset tertunda: proses slot mati saat reset, cookie dibersihkan sebelum muat berikutnya ---
    public static boolean pendingReset(Context c, int slot) {
        return json(c, "slots.json").optBoolean("resetPending" + slot, false);
    }
    /**
     * Tandai reset tertunda. pending=true adalah titik awal SEMUA jalur
     * reset, jadi di sinilah bukti pernah-login (A1), catatan akun, dan
     * riwayat event slot (A15) dibersihkan — akun berikutnya di slot ini
     * tidak mewarisi catatan/riwayat akun sebelumnya. Event "reset"
     * penyelesaian yang dicatat sesudahnya tetap tersimpan.
     */
    public static void setPendingReset(Context c, int slot, boolean pending) {
        mutateJson(c, "slots.json", o -> { try {
            o.put("resetPending" + slot, pending);
            if (pending) {
                o.remove("everLogin" + slot);
                o.remove("note" + slot);
            }
        } catch (Exception ignored) {} });
        if (pending) clearSlotEvents(c, slot);
    }

    // --- antrean job: job kedua tidak menimpa/menghilangkan job pertama ---
    /** Tambah job ke antrean; kembalikan posisi (1 = berikutnya jalan). */
    public static final int JOB_QUEUE_MAX = 20;
    /** Tambah job; -1 bila antrean penuh, posisi lama bila id sama (dedup). */
    public static int enqueueJob(Context c, JSONObject job) {
        int[] pos = {-1};
        withLock(c, "job_queue.json", () -> {
            JSONArray q = pruneStaleJobs(jsonArray(c, "job_queue.json"));
            String id = job.optString("id", "");
            for (int i = 0; i < q.length(); i++) {
                JSONObject j = q.optJSONObject(i);
                if (j != null && !id.isEmpty() && id.equals(j.optString("id", ""))) {
                    pos[0] = i + 1; write(c, "job_queue.json", q.toString()); return;
                }
            }
            if (q.length() >= JOB_QUEUE_MAX) { write(c, "job_queue.json", q.toString()); return; }
            q.put(job);
            pos[0] = q.length();
            write(c, "job_queue.json", q.toString());
        });
        return pos[0];
    }
    /** Buang job antrean berumur >7 hari (isi plaintext tidak menumpuk, A34). */
    private static JSONArray pruneStaleJobs(JSONArray q) {
        long cutoff = System.currentTimeMillis() - 7L * 24 * 3600_000;
        JSONArray out = new JSONArray();
        for (int i = 0; i < q.length(); i++) {
            JSONObject j = q.optJSONObject(i);
            if (j == null) continue;
            long at = j.optLong("createdAt", 0);
            if (at > 0 && at < cutoff) continue;
            out.put(j);
        }
        return out;
    }
    /** Bersihkan antrean basi sekarang; kembalikan jumlah tersisa. */
    public static int cleanupJobQueue(Context c) {
        int[] left = {0};
        withLock(c, "job_queue.json", () -> {
            JSONArray q = pruneStaleJobs(jsonArray(c, "job_queue.json"));
            left[0] = q.length();
            write(c, "job_queue.json", q.toString());
        });
        return left[0];
    }
    /** Salinan antrean job saat ini (untuk dedup Jobs). */
    public static JSONArray jobQueue(Context c) { return jsonArray(c, "job_queue.json"); }
    /** Ambil job terdepan dari antrean; null bila kosong. */
    public static JSONObject dequeueJob(Context c) {
        JSONObject[] out = {null};
        withLock(c, "job_queue.json", () -> {
            JSONArray q = jsonArray(c, "job_queue.json");
            if (q.length() == 0) return;
            out[0] = q.optJSONObject(0);
            JSONArray rest = new JSONArray();
            for (int i = 1; i < q.length(); i++) rest.put(q.opt(i));
            write(c, "job_queue.json", rest.toString());
        });
        return out[0];
    }
    public static int jobQueueSize(Context c) { return jsonArray(c, "job_queue.json").length(); }
    public static boolean jobQueued(Context c, String id) {
        JSONArray q = jsonArray(c, "job_queue.json");
        for (int i = 0; i < q.length(); i++) {
            JSONObject j = q.optJSONObject(i);
            if (j != null && id.equals(j.optString("id", ""))) return true;
        }
        return false;
    }

    public static Class<?> accClass(int slot) {
        try { return Class.forName("id.museku.pro.Acc" + slot + "Activity"); }
        catch (Exception e) { return MainActivity.class; }
    }

    // --- tab hangat: file heartbeat per slot ---
    public static void touchWarm(Context c, int slot) { write(c, "warm_" + slot + ".txt", String.valueOf(System.currentTimeMillis())); }
    public static void clearWarm(Context c, int slot) { file(c, "warm_" + slot + ".txt").delete(); }
    public static long warmAt(Context c, int slot) {
        try { return Long.parseLong(read(c, "warm_" + slot + ".txt", "0").trim()); } catch (Exception e) { return 0; }
    }
    public static boolean isWarm(Context c, int slot) { return System.currentTimeMillis() - warmAt(c, slot) < 90_000; }
    public static List<Integer> warmSlots(Context c) {
        List<Integer> out = new ArrayList<>();
        for (int i = 1; i <= SLOT_TOTAL; i++) if (isWarm(c, i)) out.add(i);
        out.sort((a, b) -> Long.compare(warmAt(c, a), warmAt(c, b)));
        return out;
    }

    // --- avatar ---
    public static File avatarFile(Context c, int slot) { return file(c, "avatar_" + slot + ".png"); }
    public static File customAvatarFile(Context c, int slot) { return file(c, "avatar_custom_" + slot + ".png"); }
    public static File displayAvatar(Context c, int slot) {
        File cu = customAvatarFile(c, slot); if (cu.exists()) return cu;
        File a = avatarFile(c, slot); return a.exists() ? a : null;
    }

    // --- usage / status kerja ---
    public static JSONObject usage(Context c, int slot) { return json(c, "usage_" + slot + ".json"); }
    public static void saveUsage(Context c, int slot, JSONObject o) {
        putJson(c, "usage_" + slot + ".json", o);
        try {
            int ls = limitState(c, slot);
            if (ls == Features.LIMIT_OVER) {
                long last = 0;
                try { last = Long.parseLong(setting(c, "limit_notified_" + slot, "0")); } catch (Exception ignored) {}
                if (System.currentTimeMillis() - last > 6L * 3600_000) {
                    setSetting(c, "limit_notified_" + slot, String.valueOf(System.currentTimeMillis()));
                    Scheduler.notifyTap(c, t(c, "Token di bawah ambang", "Tokens below threshold"),
                            displayName(c, slot) + t(c, ": sisa token di bawah ambang yang kamu tetapkan.",
                                    ": tokens left are below your set threshold."), "open_monitor");
                }
            } else if (ls == Features.LIMIT_OK) setSetting(c, "limit_notified_" + slot, "0");
        } catch (Exception ignored) {}
        if (o.optBoolean("ok", false)) { // snapshot riwayat pemakaian (maks 50)
            withLock(c, "usage_hist_" + slot + ".json", () -> { try {
                JSONArray h = usageHistory(c, slot);
                JSONObject snap = new JSONObject();
                snap.put("at", o.optLong("at", System.currentTimeMillis()));
                snap.put("tokensLeft", o.optString("tokensLeft", ""));
                snap.put("weeklyReset", o.optString("weeklyReset", ""));
                snap.put("summary", o.optString("summary", ""));
                if (h.length() == 0 || h.optJSONObject(h.length() - 1) == null
                        || h.optJSONObject(h.length() - 1).optLong("at", 0) != snap.optLong("at", 0)) h.put(snap);
                while (h.length() > 50) h.remove(0);
                write(c, "usage_hist_" + slot + ".json", h.toString());
            } catch (Exception ignored) {} });
        }
    }
    public static JSONArray usageHistory(Context c, int slot) {
        return jsonArray(c, "usage_hist_" + slot + ".json");
    }
    public static JSONObject work(Context c, int slot) { return json(c, "work_" + slot + ".json"); }

    // --- proxy: per slot + global. Password hanya di file internal aplikasi. ---
    public static JSONObject proxy(Context c, int slot) {
        JSONObject all = json(c, "proxy.json");
        JSONObject p = all.optJSONObject("slot" + slot);
        if (p != null && p.optBoolean("enabled", false)) return p;
        JSONObject g = all.optJSONObject("global");
        return g != null ? g : new JSONObject();
    }
    public static JSONObject proxyRaw(Context c, String key) {
        JSONObject p = json(c, "proxy.json").optJSONObject(key);
        return p != null ? p : new JSONObject();
    }
    public static void saveProxy(Context c, String key, JSONObject p) {
        mutateJson(c, "proxy.json", all -> { try { all.put(key, p); } catch (Exception ignored) {} });
    }

    // --- log unduhan (30 terakhir) ---
    public static void logDownload(Context c, String line) {
        withLock(c, "download-log.txt", () -> {
            String cur = read(c, "download-log.txt", "");
            String[] lines = cur.isEmpty() ? new String[0] : cur.split("\n");
            StringBuilder sb = new StringBuilder(line);
            for (int i = 0; i < Math.min(lines.length, 29); i++) sb.append("\n").append(lines[i]);
            write(c, "download-log.txt", sb.toString());
        });
    }

    // --- riwayat Muse Talk ---
    public static JSONArray talkHistory(Context c) { return jsonArray(c, "talk.json"); }
    public static void talkAppend(Context c, JSONObject msg) { talkAppend(c, "room1", msg); }

    // --- favorit & mode desktop per akun ---
    public static boolean slotFav(Context c, int slot) { return json(c, "slots.json").optBoolean("fav" + slot, false); }
    public static void setSlotFav(Context c, int slot, boolean fav) {
        mutateJson(c, "slots.json", o -> { try { o.put("fav" + slot, fav); } catch (Exception ignored) {} });
    }
    public static boolean slotDesktop(Context c, int slot) { return json(c, "slots.json").optBoolean("desk" + slot, false); }
    public static void setSlotDesktop(Context c, int slot, boolean desk) {
        mutateJson(c, "slots.json", o -> { try { o.put("desk" + slot, desk); } catch (Exception ignored) {} });
    }

    // --- template & riwayat broadcast ---
    public static JSONArray bcTemplates(Context c) { return jsonArray(c, "bc_templates.json"); }
    public static void bcTemplateAdd(Context c, String text) {
        withLock(c, "bc_templates.json", () -> {
            JSONArray a = bcTemplates(c);
            for (int i = 0; i < a.length(); i++) if (text.equals(a.optString(i))) return;
            a.put(text);
            while (a.length() > 20) a.remove(0);
            write(c, "bc_templates.json", a.toString());
        });
    }
    public static void bcTemplateRemove(Context c, int idx) {
        withLock(c, "bc_templates.json", () -> {
            JSONArray a = bcTemplates(c);
            if (idx >= 0 && idx < a.length()) a.remove(idx);
            write(c, "bc_templates.json", a.toString());
        });
    }
    public static JSONArray bcHistory(Context c) { return jsonArray(c, "bc_history.json"); }
    /**
     * Tambah riwayat broadcast. A8: entri dengan jobId sama MENGGANTIKAN
     * entri lama (proses mati lalu job dipulihkan tidak menggandakan
     * riwayat); tanpa jobId, dedup per eid.
     */
    public static void bcHistoryAdd(Context c, JSONObject entry) {
        ensureEntryId(entry);
        withLock(c, "bc_history.json", () -> {
            JSONArray a = bcHistory(c); ensureEntryIds(a);
            String jobId = entry.optString("jobId", "");
            String eid = entry.optString("eid", "");
            int replaceAt = -1;
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.optJSONObject(i);
                if (e == null) continue;
                if ((!jobId.isEmpty() && jobId.equals(e.optString("jobId", "")))
                        || (!eid.isEmpty() && eid.equals(e.optString("eid", ""))))
                    replaceAt = i;
            }
            if (replaceAt >= 0) {
                try { a.put(replaceAt, entry); } catch (Exception ignored) { a.put(entry); }
            } else a.put(entry);
            while (a.length() > 20) a.remove(0);
            write(c, "bc_history.json", a.toString());
        });
    }

    // --- grup akun (v1.3.0) ---
    public static JSONArray groups(Context c) { return jsonArray(c, "groups.json"); }
    public static String groupId(Context c, int slot) { return json(c, "slots.json").optString("group" + slot, ""); }
    public static void setSlotGroup(Context c, int slot, String gid) {
        mutateJson(c, "slots.json", o -> { try { o.put("group" + slot, gid == null ? "" : gid); } catch (Exception ignored) {} });
    }
    public static String groupName(Context c, String gid) {
        JSONArray g = groups(c);
        for (int i = 0; i < g.length(); i++) {
            JSONObject o = g.optJSONObject(i);
            if (o != null && gid.equals(o.optString("id"))) return o.optString("name", gid);
        }
        return "";
    }
    public static String groupAdd(Context c, String name) {
        String[] id = {""};
        withLock(c, "groups.json", () -> { try {
            JSONArray g = groups(c);
            id[0] = "g" + System.currentTimeMillis();
            JSONObject o = new JSONObject(); o.put("id", id[0]); o.put("name", name);
            g.put(o); write(c, "groups.json", g.toString());
        } catch (Exception ignored) {} });
        return id[0];
    }
    public static void groupRename(Context c, String gid, String name) {
        withLock(c, "groups.json", () -> { try {
            JSONArray g = groups(c);
            for (int i = 0; i < g.length(); i++) {
                JSONObject o = g.optJSONObject(i);
                if (o != null && gid.equals(o.optString("id"))) o.put("name", name);
            }
            write(c, "groups.json", g.toString());
        } catch (Exception ignored) {} });
    }
    public static void groupDelete(Context c, String gid) {
        withLock(c, "groups.json", () -> { try {
            JSONArray g = groups(c); JSONArray out = new JSONArray();
            for (int i = 0; i < g.length(); i++) {
                JSONObject o = g.optJSONObject(i);
                if (o != null && !gid.equals(o.optString("id"))) out.put(o);
            }
            write(c, "groups.json", out.toString());
        } catch (Exception ignored) {} });
        for (int slot = 1; slot <= SLOT_TOTAL; slot++)
            if (gid.equals(groupId(c, slot))) setSlotGroup(c, slot, "");
    }
    public static List<Integer> groupMembers(Context c, String gid) {
        List<String> pairs = new ArrayList<>();
        for (int slot = 1; slot <= SLOT_TOTAL; slot++)
            if (slotUsed(c, slot)) pairs.add(slot + ":" + groupId(c, slot));
        return Features.groupMembers(pairs, gid);
    }

    // --- ruangan Talk (v1.3.0): riwayat lama talk.json bermigrasi ke ruangan pertama ---
    public static JSONArray talkRooms(Context c) {
        JSONArray r = jsonArray(c, "talk_rooms.json");
        if (r.length() == 0) {
            try {
                JSONObject first = new JSONObject();
                first.put("id", "room1");
                first.put("name", t(c, "Ruangan utama", "Main room"));
                r.put(first);
                write(c, "talk_rooms.json", r.toString());
                // migrasi: salin riwayat lama sekali, berkas lama dibiarkan sebagai cadangan
                if (!file(c, "talk_room1.json").exists()) {
                    JSONArray old = jsonArray(c, "talk.json");
                    if (old.length() > 0) write(c, "talk_room1.json", old.toString());
                }
            } catch (Exception ignored) {}
        }
        return r;
    }
    public static String talkRoomName(Context c, String roomId) {
        JSONArray r = talkRooms(c);
        for (int i = 0; i < r.length(); i++) {
            JSONObject o = r.optJSONObject(i);
            if (o != null && roomId.equals(o.optString("id"))) return o.optString("name", roomId);
        }
        return roomId;
    }
    public static String talkRoomAdd(Context c, String name) {
        String[] id = {""};
        withLock(c, "talk_rooms.json", () -> { try {
            JSONArray r = talkRooms(c);
            id[0] = "room" + System.currentTimeMillis();
            JSONObject o = new JSONObject(); o.put("id", id[0]); o.put("name", name);
            r.put(o); write(c, "talk_rooms.json", r.toString());
        } catch (Exception ignored) {} });
        return id[0];
    }
    public static void talkRoomRename(Context c, String roomId, String name) {
        withLock(c, "talk_rooms.json", () -> { try {
            JSONArray r = talkRooms(c);
            for (int i = 0; i < r.length(); i++) {
                JSONObject o = r.optJSONObject(i);
                if (o != null && roomId.equals(o.optString("id"))) o.put("name", name);
            }
            write(c, "talk_rooms.json", r.toString());
        } catch (Exception ignored) {} });
    }
    public static void talkRoomDelete(Context c, String roomId) {
        withLock(c, "talk_rooms.json", () -> { try {
            JSONArray r = talkRooms(c);
            if (r.length() <= 1) return;
            JSONArray out = new JSONArray();
            for (int i = 0; i < r.length(); i++) {
                JSONObject o = r.optJSONObject(i);
                if (o != null && !roomId.equals(o.optString("id"))) out.put(o);
            }
            write(c, "talk_rooms.json", out.toString());
            file(c, "talk_" + roomId + ".json").delete();
        } catch (Exception ignored) {} });
    }
    public static JSONArray talkHistory(Context c, String roomId) {
        talkRooms(c); // pastikan migrasi jalan
        return jsonArray(c, "talk_" + roomId + ".json");
    }
    /**
     * Tambah pesan Talk. A8 anti-dobel sesudah proses mati: pesan dengan
     * eid sama, atau pasangan (jobId, slot) sama, tidak digandakan —
     * entri lama diperbarui di tempat (balasan hasil pemulihan job
     * menggantikan catatan gagal sebelumnya untuk job+akun yang sama).
     */
    public static void talkAppend(Context c, String roomId, JSONObject msg) {
        ensureEntryId(msg);
        withLock(c, "talk_" + roomId + ".json", () -> {
            JSONArray a = talkHistory(c, roomId); ensureEntryIds(a);
            String eid = msg.optString("eid", "");
            String jobId = msg.optString("jobId", "");
            int slot = msg.optInt("slot", -1);
            int replaceAt = -1;
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.optJSONObject(i);
                if (e == null) continue;
                boolean sameEid = !eid.isEmpty() && eid.equals(e.optString("eid", ""));
                boolean sameJobSlot = !jobId.isEmpty() && slot >= 0
                        && jobId.equals(e.optString("jobId", ""))
                        && slot == e.optInt("slot", -2);
                if (sameEid || sameJobSlot) replaceAt = i;
            }
            if (replaceAt >= 0) {
                try { a.put(replaceAt, msg); } catch (Exception ignored) { a.put(msg); }
            } else a.put(msg);
            while (a.length() > 300) a.remove(0);
            write(c, "talk_" + roomId + ".json", a.toString());
        });
    }

    /**
     * Statistik riwayat satu ruangan Talk: {jumlah pesan, jumlah berbintang}.
     * Untuk konfirmasi hapus riwayat (v1.10.2).
     */
    public static int[] talkHistoryStats(Context c, String roomId) {
        JSONArray a = talkHistory(c, roomId);
        int starred = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optBoolean("star", false)) starred++;
        }
        return new int[]{a.length(), starred};
    }
    /** Statistik semua ruangan Talk: {jumlah ruangan, pesan, berbintang}. */
    public static int[] talkAllHistoryStats(Context c) {
        JSONArray rooms = talkRooms(c);
        int messages = 0, starred = 0;
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r == null) continue;
            int[] s = talkHistoryStats(c, r.optString("id"));
            messages += s[0]; starred += s[1];
        }
        return new int[]{rooms.length(), messages, starred};
    }
    /**
     * Hapus riwayat satu ruangan Talk (v1.10.2): ruangan tetap ada,
     * draft composer tidak disentuh. Kunci berkas yang sama dengan
     * talkAppend, jadi balasan job yang masuk sesudah penghapusan
     * tertulis normal sesudahnya. Mengembalikan jumlah pesan terhapus.
     */
    public static int talkClearRoom(Context c, String roomId) {
        int[] deleted = {0};
        withLock(c, "talk_" + roomId + ".json", () -> {
            deleted[0] = talkHistory(c, roomId).length();
            write(c, "talk_" + roomId + ".json", "[]");
            // Cadangan migrasi lama jangan membangkitkan riwayat room1.
            if ("room1".equals(roomId)) write(c, "talk.json", "[]");
        });
        return deleted[0];
    }
    /** Hapus riwayat semua ruangan Talk; ruangan tetap ada. */
    public static int talkClearAll(Context c) {
        JSONArray rooms = talkRooms(c);
        int deleted = 0;
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r != null) deleted += talkClearRoom(c, r.optString("id"));
        }
        return deleted;
    }

    // --- polling Talk ---
    public static JSONArray polls(Context c) { return jsonArray(c, "polls.json"); }
    public static void pollSave(Context c, JSONObject poll) {
        withLock(c, "polls.json", () -> { try {
            JSONArray a = polls(c); boolean replaced = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && poll.optString("id").equals(o.optString("id"))) { a.put(i, poll); replaced = true; }
            }
            if (!replaced) a.put(poll);
            while (a.length() > 30) a.remove(0);
            write(c, "polls.json", a.toString());
        } catch (Exception ignored) {} });
    }
    public static JSONObject pollById(Context c, String id) {
        JSONArray a = polls(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    // --- jadwal broadcast ---
    public static JSONArray schedules(Context c) { return jsonArray(c, "schedules.json"); }
    /** Simpan jadwal; jadwal baru ditolak diam-diam bila sudah cap (A4). */
    public static boolean scheduleSaveChecked(Context c, JSONObject sch) {
        boolean[] saved = {false};
        withLock(c, "schedules.json", () -> { try {
            JSONArray a = schedules(c); boolean replaced = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && sch.optString("id").equals(o.optString("id"))) { a.put(i, sch); replaced = true; }
            }
            if (!replaced) {
                if (a.length() >= Features.IMPORT_SCHEDULES_MAX) return;
                a.put(sch);
            }
            write(c, "schedules.json", a.toString());
            saved[0] = true;
        } catch (Exception ignored) {} });
        return saved[0];
    }
    public static void scheduleSave(Context c, JSONObject sch) {
        scheduleSaveChecked(c, sch);
    }
    public static void scheduleDelete(Context c, String id) {
        withLock(c, "schedules.json", () -> { try {
            JSONArray a = schedules(c); JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) out.put(o);
            }
            write(c, "schedules.json", out.toString());
        } catch (Exception ignored) {} });
    }
    public static JSONObject scheduleById(Context c, String id) {
        JSONArray a = schedules(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    // --- aktivitas terakhir + hemat RAM + sesi kedaluwarsa ---
    public static void touchActive(Context c, int slot) { write(c, "active_" + slot + ".txt", String.valueOf(System.currentTimeMillis())); }
    public static long activeAt(Context c, int slot) {
        try { return Long.parseLong(read(c, "active_" + slot + ".txt", "0").trim()); } catch (Exception e) { return 0; }
    }
    public static boolean ramSaver(Context c) { return "1".equals(setting(c, "ram_saver", "0")); }
    public static int idleMinutes(Context c) {
        try { return Integer.parseInt(setting(c, "ram_idle_min", "15")); } catch (Exception e) { return 15; }
    }
    public static int effectiveWarmCap(Context c) {
        if (!ramSaver(c)) return WARM_CAP;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); return Features.adaptiveWarmCap(mi.availMem, WARM_CAP); }
        } catch (Exception ignored) {}
        return WARM_CAP;
    }
    // --- v1.4.0: pustaka prompt bersama Talk+Broadcast ---
    /** Daftar prompt {id,title,text,at}; template broadcast lama bermigrasi sekali. */
    public static JSONArray prompts(Context c) {
        JSONArray a = jsonArray(c, "prompts.json");
        if (a.length() == 0 && !"1".equals(setting(c, "prompts_migrated", "0"))) {
            JSONArray old = bcTemplates(c);
            for (int i = 0; i < old.length(); i++) {
                String text = old.optString(i, "");
                if (text.trim().isEmpty()) continue;
                try {
                    JSONObject p = new JSONObject();
                    p.put("id", "pr" + System.currentTimeMillis() + "-" + i);
                    p.put("title", text.length() > 40 ? text.substring(0, 40) + "…" : text);
                    p.put("text", text);
                    p.put("at", System.currentTimeMillis());
                    a.put(p);
                } catch (Exception ignored) {}
            }
            if (a.length() > 0) write(c, "prompts.json", a.toString());
            setSetting(c, "prompts_migrated", "1");
        }
        return a;
    }
    public static final int PROMPT_MAX = 50;
    public static final int PROMPT_MAX_CHARS = 20_000;
    public static final int PROMPT_OK = 0, PROMPT_EVICTED_OLDEST = 1, PROMPT_TOO_LONG = -1;
    /**
     * Simpan prompt dengan laporan cap (A27): PROMPT_EVICTED_OLDEST bila
     * prompt tertua terhapus karena penuh, PROMPT_TOO_LONG bila teks
     * melewati PROMPT_MAX_CHARS (tidak disimpan).
     */
    public static int promptSaveChecked(Context c, String id, String title, String text) {
        if (text != null && text.length() > PROMPT_MAX_CHARS) return PROMPT_TOO_LONG;
        int[] result = {PROMPT_OK};
        withLock(c, "prompts.json", () -> { try {
            JSONArray a = prompts(c); boolean replaced = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && id != null && id.equals(o.optString("id"))) {
                    o.put("title", title); o.put("text", text); replaced = true;
                }
            }
            if (!replaced) {
                JSONObject o = new JSONObject();
                o.put("id", id == null || id.isEmpty()
                        ? "pr" + java.util.UUID.randomUUID() : id);
                o.put("title", title); o.put("text", text); o.put("at", System.currentTimeMillis());
                a.put(o);
            }
            if (a.length() > PROMPT_MAX) result[0] = PROMPT_EVICTED_OLDEST;
            while (a.length() > PROMPT_MAX) a.remove(0);
            write(c, "prompts.json", a.toString());
        } catch (Exception ignored) {} });
        return result[0];
    }
    public static void promptSave(Context c, String id, String title, String text) {
        promptSaveChecked(c, id, title, text);
    }
    /** Variabel template {nama}/{tanggal}/{grup} aktif? (A27, default aktif) */
    public static boolean templateVarsEnabled(Context c) {
        return !"0".equals(setting(c, "template_vars", "1"));
    }
    public static void setTemplateVarsEnabled(Context c, boolean on) {
        setSetting(c, "template_vars", on ? "1" : "0");
    }
    public static void promptDelete(Context c, String id) {
        withLock(c, "prompts.json", () -> { try {
            JSONArray a = prompts(c); JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id"))) out.put(o);
            }
            write(c, "prompts.json", out.toString());
        } catch (Exception ignored) {} });
    }

    // --- v1.4.0: tag warna, urutan akun, ambang sisa token ---
    public static int slotTag(Context c, int slot) { return json(c, "slots.json").optInt("tag" + slot, 0); }
    public static void setSlotTag(Context c, int slot, int color) {
        mutateJson(c, "slots.json", o -> { try { o.put("tag" + slot, color); } catch (Exception ignored) {} });
    }
    public static List<Integer> slotOrder(Context c) {
        List<Integer> out = new ArrayList<>();
        JSONArray a = json(c, "slots.json").optJSONArray("order");
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optInt(i));
        return out;
    }
    public static void setSlotOrder(Context c, List<Integer> order) {
        mutateJson(c, "slots.json", o -> { try {
            JSONArray a = new JSONArray();
            for (int s : order) a.put(s);
            o.put("order", a);
        } catch (Exception ignored) {} });
    }
    /** Akun tertaut dalam urutan tampil pengguna (persisten di semua daftar). */
    public static List<Integer> orderedUsedSlots(Context c) {
        List<Integer> used = new ArrayList<>();
        for (int i = 1; i <= SLOT_TOTAL; i++) if (slotUsed(c, i)) used.add(i);
        return Features.applyOrder(used, slotOrder(c));
    }
    public static long slotLimit(Context c, int slot) { return json(c, "slots.json").optLong("limit" + slot, 0); }
    public static void setSlotLimit(Context c, int slot, long limit) {
        mutateJson(c, "slots.json", o -> { try { o.put("limit" + slot, limit); } catch (Exception ignored) {} });
    }
    public static boolean slotLimitSkip(Context c, int slot) {
        return json(c, "slots.json").optBoolean("limitSkip" + slot, false);
    }
    public static void setSlotLimitSkip(Context c, int slot, boolean skip) {
        mutateJson(c, "slots.json", o -> { try { o.put("limitSkip" + slot, skip); } catch (Exception ignored) {} });
    }
    /** Keadaan ambang dari data usage terakhir yang terbaca aplikasi. */
    public static int limitState(Context c, int slot) {
        long left = Features.parseTokens(usage(c, slot).optString("tokensLeft", ""));
        return Features.limitState(left, slotLimit(c, slot));
    }

    // --- v1.4.0: rantai prompt ---
    public static JSONArray chains(Context c) { return jsonArray(c, "chains.json"); }
    public static void chainSave(Context c, JSONObject chain) {
        withLock(c, "chains.json", () -> { try {
            JSONArray a = chains(c); boolean replaced = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && chain.optString("id").equals(o.optString("id"))) { a.put(i, chain); replaced = true; }
            }
            if (!replaced) a.put(chain);
            while (a.length() > 20) a.remove(0);
            write(c, "chains.json", a.toString());
        } catch (Exception ignored) {} });
    }
    public static JSONObject chainById(Context c, String id) {
        JSONArray a = chains(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }
    public static void chainCancel(Context c, String id) {
        JSONObject ch = chainById(c, id);
        if (ch == null) return;
        try { ch.put("cancel", true); } catch (Exception ignored) {}
        chainSave(c, ch);
    }
    public static boolean chainCancelled(Context c, String id) {
        JSONObject ch = chainById(c, id);
        return ch != null && ch.optBoolean("cancel", false);
    }

    /** Tandai satu balasan Talk sebagai terbaik untuk prompt-nya (bandingkan). */
    public static void talkMarkBest(Context c, String roomId, String prompt, int slot) {
        withLock(c, "talk_" + roomId + ".json", () -> { try {
            JSONArray a = talkHistory(c, roomId);
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m != null && prompt.equals(m.optString("prompt", "")))
                    m.put("best", m.optInt("slot", 0) == slot);
            }
            write(c, "talk_" + roomId + ".json", a.toString());
        } catch (Exception ignored) {} });
    }

    /** true bila probe terakhir melihat halaman login (sesi mati), dan masih segar (<24 jam). */
    public static boolean sessionExpired(Context c, int slot) {
        JSONObject w = work(c, slot);
        return w.optBoolean("expired", false)
                && System.currentTimeMillis() - w.optLong("checkedAt", 0) < 24L * 3600_000;
    }

    // --- v1.5.0: kesehatan akun, daftar rotasi proxy, salin pengaturan slot ---
    /** Skor kesehatan 0..100 dari sinyal terbaca (lihat Features.healthScore). */
    public static int healthScore(Context c, int slot) {
        JSONObject p = proxy(c, slot);
        int proxyState = -1;
        if (p.optBoolean("enabled", false)) {
            String ok = setting(c, "proxy_ok_" + slot, "");
            proxyState = "1".equals(ok) ? 1 : "0".equals(ok) ? 0 : -1;
        } else proxyState = 1; // tanpa proxy: tidak ada yang gagal
        JSONObject w = work(c, slot);
        boolean sessionChecked = w.optLong("checkedAt", 0) > 0
                && System.currentTimeMillis() - w.optLong("checkedAt", 0) < 24L * 3600_000;
        return Features.healthScore(slotUsed(c, slot), sessionExpired(c, slot), sessionChecked,
                isWarm(c, slot), proxyState, limitState(c, slot));
    }
    /** Daftar proxy rotasi per kunci ("slotN"/"global"): JSONArray objek proxy. */
    public static JSONArray proxyList(Context c, String key) {
        JSONArray a = json(c, "proxy_list.json").optJSONArray(key);
        return a != null ? a : new JSONArray();
    }
    public static void saveProxyList(Context c, String key, JSONArray list) {
        mutateJson(c, "proxy_list.json", all -> { try { all.put(key, list); } catch (Exception ignored) {} });
    }
    public static int proxyIndex(Context c, String key) {
        try { return Integer.parseInt(setting(c, "proxy_idx_" + key, "0")); } catch (Exception e) { return 0; }
    }
    public static void setProxyIndex(Context c, String key, int idx) {
        setSetting(c, "proxy_idx_" + key, String.valueOf(idx));
    }
    /**
     * Salin pengaturan slot (grup, tag, desktop, ambang, proxy akun) ke slot lain.
     * Nama, avatar, dan sesi login TIDAK ikut tersalin.
     */
    public static void copySlotSettings(Context c, int from, int to) {
        setSlotGroup(c, to, groupId(c, from));
        setSlotTag(c, to, slotTag(c, from));
        setSlotDesktop(c, to, slotDesktop(c, from));
        setSlotLimit(c, to, slotLimit(c, from));
        setSlotLimitSkip(c, to, slotLimitSkip(c, from));
        try { saveProxy(c, "slot" + to, new JSONObject(proxyRaw(c, "slot" + from).toString())); }
        catch (Exception ignored) {}
        saveProxyList(c, "slot" + to, proxyList(c, "slot" + from));
    }

    // --- v1.6.0: cap kunci global antar-proses (A3) ---
    /** Cap waktu kunci global terakhir (epoch ms, 0 = belum pernah). */
    public static long globalLockAt(Context c) {
        try { return Long.parseLong(setting(c, "pin_global_lock_at", "0")); }
        catch (Exception e) { return 0; }
    }
    public static long globalUnlockAt(Context c) {
        try { return Long.parseLong(setting(c, "pin_global_unlock_at", "0")); }
        catch (Exception e) { return 0; }
    }
    public static void markGlobalLock(Context c) {
        setSetting(c, "pin_global_lock_at", String.valueOf(System.currentTimeMillis()));
    }
    public static void markGlobalUnlock(Context c) {
        setSetting(c, "pin_global_unlock_at", String.valueOf(System.currentTimeMillis()));
    }
    /** True bila kunci global lebih baru dari buka global terakhir. */
    public static boolean globallyLocked(Context c) {
        return globalLockAt(c) > globalUnlockAt(c);
    }

    // --- v1.6.0: id entri persisten (A25) ---
    /** Pastikan entri punya "eid" UUID persisten; kembalikan eid-nya. */
    public static String ensureEntryId(JSONObject entry) {
        if (entry == null) return "";
        String eid = entry.optString("eid", "");
        if (eid.isEmpty()) {
            eid = java.util.UUID.randomUUID().toString();
            try { entry.put("eid", eid); } catch (Exception ignored) {}
        }
        return eid;
    }
    public static void ensureEntryIds(JSONArray a) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) ensureEntryId(o);
        }
    }
    /** Tandai terbaik berdasarkan eid entri (stabil walau riwayat bergeser). */
    public static void talkMarkBestById(Context c, String roomId, String eid, int slot) {
        withLock(c, "talk_" + roomId + ".json", () -> { try {
            JSONArray a = talkHistory(c, roomId);
            ensureEntryIds(a);
            String prompt = null;
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m != null && eid != null && eid.equals(m.optString("eid", "")))
                    prompt = m.optString("prompt", "");
            }
            if (prompt != null) for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m != null && prompt.equals(m.optString("prompt", "")))
                    m.put("best", m.optInt("slot", 0) == slot);
            }
            write(c, "talk_" + roomId + ".json", a.toString());
        } catch (Exception ignored) {} });
    }

    // --- v1.6.0: label jumlah jamak benar (B12) ---
    /** "1 akun"/"2 akun" (ID) vs "1 account"/"2 accounts" (EN). */
    public static String countLabel(Context c, long n, String idWord, String enSingular,
                                    String enPlural) {
        return n + " " + (en(c) ? Features.plural(n, true, enSingular, enPlural) : idWord);
    }

    // ===== v1.7.0 jalur A: privasi, catatan, event, kuota, ruangan, ekspor =====

    /** Mode privasi: nama akun disamarkan jadi "Akun A".."Akun T" di tampilan. */
    public static boolean privacyMode(Context c) {
        return "1".equals(setting(c, "privacy_mode", "0"));
    }
    public static void setPrivacyMode(Context c, boolean on) {
        setSetting(c, "privacy_mode", on ? "1" : "0");
    }
    /** Nama tampil akun: samaran saat mode privasi, nama asli bila tidak. */
    public static String displayName(Context c, int slot) {
        return privacyMode(c) ? Features.maskedName(slot, en(c)) : slotName(c, slot);
    }

    /** Catatan bebas per akun (slots.json "noteN"); "" bila belum ada. */
    public static String slotNote(Context c, int slot) {
        return json(c, "slots.json").optString("note" + slot, "");
    }
    /**
     * Simpan catatan akun, dipotong ke Features.NOTE_MAX karakter (A15).
     * Kembalikan true bila tersimpan utuh, false bila terpotong.
     */
    public static boolean setSlotNoteChecked(Context c, int slot, String note) {
        String clean = Features.capText(note == null ? "" : note.trim(), Features.NOTE_MAX);
        mutateJson(c, "slots.json", o -> {
            try { o.put("note" + slot, clean); } catch (Exception ignored) {}
        });
        return note == null || note.trim().length() <= Features.NOTE_MAX;
    }
    public static void setSlotNote(Context c, int slot, String note) {
        setSlotNoteChecked(c, slot, note);
    }

    // --- riwayat event per akun: slot_events.json [{slot,type,detail,at}] ---
    // A15: cap per akun (Features.SLOT_EVENTS_PER_SLOT_MAX) agar satu akun
    // bising tidak mengusir riwayat akun lain, plus cap total pengaman.
    public static final int SLOT_EVENTS_MAX = 200;
    public static void slotEvent(Context c, int slot, String type, String detail) {
        withLock(c, "slot_events.json", () -> { try {
            JSONArray a = jsonArray(c, "slot_events.json");
            JSONObject e = new JSONObject();
            e.put("slot", slot);
            e.put("type", Features.capText(type, 40));
            e.put("detail", Features.capText(detail, Features.EVENT_DETAIL_MAX));
            e.put("at", System.currentTimeMillis());
            a.put(e);
            // Buang event tertua akun ini bila melewati cap per akun.
            int mine = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null && x.optInt("slot", -1) == slot) mine++;
            }
            for (int i = 0; i < a.length() && mine > Features.SLOT_EVENTS_PER_SLOT_MAX; ) {
                JSONObject x = a.optJSONObject(i);
                if (x != null && x.optInt("slot", -1) == slot) { a.remove(i); mine--; }
                else i++;
            }
            while (a.length() > SLOT_EVENTS_MAX) a.remove(0);
            write(c, "slot_events.json", a.toString());
        } catch (Exception ignored) {} });
    }
    /** Event satu akun, terbaru dulu. */
    public static JSONArray slotEvents(Context c, int slot) {
        JSONArray a = jsonArray(c, "slot_events.json");
        JSONArray out = new JSONArray();
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject e = a.optJSONObject(i);
            if (e != null && e.optInt("slot", -1) == slot) out.put(e);
        }
        return out;
    }
    public static void clearSlotEvents(Context c, int slot) {
        withLock(c, "slot_events.json", () -> {
            JSONArray a = jsonArray(c, "slot_events.json");
            JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.optJSONObject(i);
                if (e != null && e.optInt("slot", -1) != slot) out.put(e);
            }
            write(c, "slot_events.json", out.toString());
        });
    }

    // --- kiriman hari ini per akun: sends.json {date,counts:{"1":n}} ---
    /** Jumlah kiriman akun hari ini; otomatis 0 sesudah ganti hari lokal. */
    public static int sendsToday(Context c, int slot) {
        JSONObject o = json(c, "sends.json");
        if (!Features.dayKey(System.currentTimeMillis()).equals(o.optString("date", "")))
            return 0;
        JSONObject counts = o.optJSONObject("counts");
        return counts == null ? 0 : Math.max(0, counts.optInt(String.valueOf(slot), 0));
    }
    /** Catat satu kiriman hari ini (reset otomatis saat hari berganti); kembalikan total hari ini. */
    public static int recordSend(Context c, int slot) {
        return recordSendOnce(c, slot, null);
    }
    /**
     * Catat kiriman sekali per kunci (A8/A12): kunci yang sama (mis.
     * jobId+slot+langkah) tidak dihitung dobel walau job dipulihkan
     * sesudah proses mati. Kunci null/kosong = selalu catat (perilaku
     * lama). Kembalikan total kiriman akun hari ini.
     */
    public static int recordSendOnce(Context c, int slot, String key) {
        int[] total = {0};
        mutateJson(c, "sends.json", o -> { try {
            String today = Features.dayKey(System.currentTimeMillis());
            boolean sameDay = today.equals(o.optString("date", ""));
            JSONObject counts = sameDay ? o.optJSONObject("counts") : null;
            if (counts == null) counts = new JSONObject();
            JSONArray keys = sameDay ? o.optJSONArray("keys") : null;
            if (keys == null) keys = new JSONArray();
            total[0] = Math.max(0, counts.optInt(String.valueOf(slot), 0));
            boolean seen = false;
            if (key != null && !key.isEmpty()) {
                for (int i = 0; i < keys.length(); i++)
                    if (key.equals(keys.optString(i, ""))) { seen = true; break; }
            }
            if (!seen) {
                total[0] += 1;
                counts.put(String.valueOf(slot), total[0]);
                if (key != null && !key.isEmpty()) {
                    keys.put(key);
                    while (keys.length() > 500) keys.remove(0);
                }
            }
            o.put("date", today);
            o.put("counts", counts);
            o.put("keys", keys);
        } catch (Exception ignored) {} });
        return total[0];
    }
    /**
     * A12: catat kiriman ke kuota hanya bila memang menghitung
     * (terverifikasi/terklik/tidak-pasti, bukan dilewati/gagal-sebelum-
     * klik — lihat Features.sendCountsTowardQuota). Kembalikan true bila
     * tercatat. Pemanggil jalur kirim wajib memakai ini, bukan
     * recordSend polos yang hanya menghitung kiriman terverifikasi.
     */
    public static boolean recordSendIfCountable(Context c, int slot, String key,
                                                boolean ok, boolean clicked,
                                                boolean uncertain, boolean skipped) {
        if (!Features.sendCountsTowardQuota(ok, clicked, uncertain, skipped)) return false;
        recordSendOnce(c, slot, key);
        return true;
    }
    /**
     * A12: reservasi kuota atomik sebelum kirim — cek batas + catat dalam
     * satu kunci, jadi dua jalur tidak bisa sama-sama lolos melewati
     * batas. limit<=0 = tanpa kuota (selalu boleh, tetap tercatat).
     * Bila kiriman akhirnya tidak terklik sama sekali, panggil
     * releaseSendReservation dengan kunci yang sama.
     */
    public static boolean tryReserveSend(Context c, int slot, int limit, String key) {
        boolean[] allowed = {false};
        mutateJson(c, "sends.json", o -> { try {
            String today = Features.dayKey(System.currentTimeMillis());
            boolean sameDay = today.equals(o.optString("date", ""));
            JSONObject counts = sameDay ? o.optJSONObject("counts") : null;
            if (counts == null) counts = new JSONObject();
            JSONArray keys = sameDay ? o.optJSONArray("keys") : null;
            if (keys == null) keys = new JSONArray();
            int used = Math.max(0, counts.optInt(String.valueOf(slot), 0));
            boolean seen = false;
            if (key != null && !key.isEmpty())
                for (int i = 0; i < keys.length(); i++)
                    if (key.equals(keys.optString(i, ""))) { seen = true; break; }
            if (seen) { allowed[0] = true; return; } // reservasi lama job ini
            if (Features.quotaReached(used, limit)) {
                o.put("date", today); o.put("counts", counts); o.put("keys", keys);
                return;
            }
            counts.put(String.valueOf(slot), used + 1);
            if (key != null && !key.isEmpty()) {
                keys.put(key);
                while (keys.length() > 500) keys.remove(0);
            }
            o.put("date", today); o.put("counts", counts); o.put("keys", keys);
            allowed[0] = true;
        } catch (Exception ignored) {} });
        return allowed[0];
    }
    /** Lepas reservasi kuota (kiriman batal sebelum terklik). */
    public static void releaseSendReservation(Context c, int slot, String key) {
        if (key == null || key.isEmpty()) return;
        mutateJson(c, "sends.json", o -> { try {
            if (!Features.dayKey(System.currentTimeMillis()).equals(o.optString("date", "")))
                return;
            JSONArray keys = o.optJSONArray("keys");
            JSONObject counts = o.optJSONObject("counts");
            if (keys == null || counts == null) return;
            JSONArray kept = new JSONArray();
            boolean found = false;
            for (int i = 0; i < keys.length(); i++) {
                if (key.equals(keys.optString(i, ""))) found = true;
                else kept.put(keys.optString(i, ""));
            }
            if (!found) return;
            int used = Math.max(0, counts.optInt(String.valueOf(slot), 0));
            counts.put(String.valueOf(slot), Math.max(0, used - 1));
            o.put("counts", counts);
            o.put("keys", kept);
        } catch (Exception ignored) {} });
    }

    // --- ruangan Talk: sematkan / arsipkan (field pinned/archived di talk_rooms.json) ---
    public static void setTalkRoomPinned(Context c, String roomId, boolean pinned) {
        setTalkRoomFlag(c, roomId, "pinned", pinned);
    }
    public static void setTalkRoomArchived(Context c, String roomId, boolean archived) {
        setTalkRoomFlag(c, roomId, "archived", archived);
    }
    private static void setTalkRoomFlag(Context c, String roomId, String field, boolean value) {
        if (roomId == null || roomId.isEmpty()) return;
        withLock(c, "talk_rooms.json", () -> { try {
            JSONArray r = talkRooms(c);
            for (int i = 0; i < r.length(); i++) {
                JSONObject o = r.optJSONObject(i);
                if (o != null && roomId.equals(o.optString("id"))) o.put(field, value);
            }
            write(c, "talk_rooms.json", r.toString());
        } catch (Exception ignored) {} });
    }

    // --- ekspor / impor pengaturan (tanpa nama akun, avatar, cookie, password, proxy) ---
    /**
     * Paket pengaturan yang aman dibagikan: {app,kind:"settings",version:1,
     * settings:{allowlist},groups,templates(pustaka prompt),schedules,
     * slotsMeta:{order,slots:{"1":{tag,group,threshold,limitSkip,note,fav,desk}}}}.
     * Nama/avatar/cookie/password/proxy TIDAK pernah ikut.
     */
    public static JSONObject exportSettings(Context c) {
        JSONObject out = new JSONObject();
        try {
            out.put("app", "museku-pro");
            out.put("kind", "settings");
            out.put("version", 1);
            JSONObject settings = new JSONObject();
            JSONObject all = json(c, "settings.json");
            Iterator<String> keys = all.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (Features.settingsKeyAllowed(k)) settings.put(k, all.optString(k, ""));
            }
            out.put("settings", settings);
            JSONArray groups = new JSONArray();
            JSONArray g = groups(c);
            for (int i = 0; i < g.length(); i++) {
                JSONObject o = g.optJSONObject(i);
                if (o == null) continue;
                JSONObject clean = new JSONObject();
                clean.put("id", o.optString("id", ""));
                clean.put("name", o.optString("name", ""));
                groups.put(clean);
            }
            out.put("groups", groups);
            JSONArray templates = new JSONArray();
            JSONArray p = prompts(c);
            for (int i = 0; i < p.length(); i++) {
                JSONObject o = p.optJSONObject(i);
                if (o == null) continue;
                JSONObject clean = new JSONObject();
                clean.put("id", o.optString("id", ""));
                clean.put("title", o.optString("title", ""));
                clean.put("text", o.optString("text", ""));
                clean.put("at", o.optLong("at", 0));
                templates.put(clean);
            }
            out.put("templates", templates);
            JSONArray schedules = new JSONArray();
            JSONArray s = schedules(c);
            for (int i = 0; i < s.length(); i++) {
                JSONObject clean = cleanSchedule(s.optJSONObject(i));
                if (clean != null) schedules.put(clean);
            }
            out.put("schedules", schedules);
            JSONObject slotsMeta = new JSONObject();
            JSONArray order = new JSONArray();
            for (int slot : slotOrder(c)) order.put(slot);
            slotsMeta.put("order", order);
            JSONObject slots = new JSONObject();
            for (int slot = 1; slot <= SLOT_TOTAL; slot++) {
                int tag = slotTag(c, slot);
                String group = groupId(c, slot);
                long threshold = slotLimit(c, slot);
                boolean limitSkip = slotLimitSkip(c, slot);
                String note = slotNote(c, slot);
                boolean fav = slotFav(c, slot);
                boolean desk = slotDesktop(c, slot);
                if (tag == 0 && group.isEmpty() && threshold <= 0 && !limitSkip
                        && note.isEmpty() && !fav && !desk) continue;
                JSONObject m = new JSONObject();
                m.put("tag", tag);
                m.put("group", group);
                m.put("threshold", threshold);
                m.put("limitSkip", limitSkip);
                m.put("note", note);
                m.put("fav", fav);
                m.put("desk", desk);
                slots.put(String.valueOf(slot), m);
            }
            slotsMeta.put("slots", slots);
            out.put("slotsMeta", slotsMeta);
        } catch (Exception ignored) {}
        return out;
    }

    /** Jadwal hanya field konfigurasi; nextAt/missedNotifiedFor adalah state runtime. */
    private static JSONObject cleanSchedule(JSONObject sch) {
        if (sch == null) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("id", sch.optString("id", ""));
            o.put("hour", Math.max(0, Math.min(23, sch.optInt("hour", 0))));
            o.put("minute", Math.max(0, Math.min(59, sch.optInt("minute", 0))));
            o.put("daily", sch.optBoolean("daily", false));
            o.put("weekly", sch.optBoolean("weekly", false));
            JSONArray days = new JSONArray();
            JSONArray srcDays = sch.optJSONArray("days");
            for (int i = 0; i < 7; i++)
                days.put(srcDays != null && srcDays.optBoolean(i, false));
            o.put("days", days);
            o.put("enabled", sch.optBoolean("enabled", false));
            o.put("message", Features.capText(sch.optString("message", ""),
                    Features.IMPORT_MESSAGE_MAX));
            // A4: target dedup + rentang valid, urutan asli (anti kirim dobel).
            List<Integer> rawTargets = new ArrayList<>();
            JSONArray srcTargets = sch.optJSONArray("targets");
            if (srcTargets != null) for (int i = 0; i < srcTargets.length(); i++)
                rawTargets.add(srcTargets.optInt(i, -1));
            JSONArray targets = new JSONArray();
            for (int slot : Features.dedupTargets(rawTargets, SLOT_TOTAL)) targets.put(slot);
            o.put("targets", targets);
            o.put("wantReply", sch.optBoolean("wantReply", false));
            // Lampiran hanya nama pola aplikasi sendiri (A4/A6): path atau
            // nama asing dari berkas impor dibuang, bukan dirujuk.
            String attach = sch.optString("attach", "");
            int slash = Math.max(attach.lastIndexOf('/'), attach.lastIndexOf('\\'));
            String base = slash >= 0 ? attach.substring(slash + 1) : attach;
            o.put("attach", Features.isAttachFileName(base) ? base : "");
            return o;
        } catch (Exception e) { return null; }
    }

    /**
     * Terapkan paket exportSettings. Hanya kind="settings" version=1;
     * kunci di luar allowlist dan field tak dikenal diabaikan.
     * Kembalikan jumlah entri yang BENAR-BENAR diterapkan/berubah (A20);
     * 0 bila paket tidak valid. Rincian: importSettingsDetailed.
     */
    public static int importSettings(Context c, JSONObject pkg) {
        return importSettingsDetailed(c, pkg).optInt("applied", 0);
    }

    /**
     * A3/A4/A20: impor pengaturan dengan validasi penuh.
     * - Nilai pengaturan disanitasi/clamp (Features.sanitizeImportedSetting);
     *   jeda raksasa, enum asing, dan pelemahan mode privasi ditolak.
     * - Grup/template/jadwal: cap jumlah, dedup id, cap teks, target
     *   jadwal dedup. Array kosong/tanpa entri valid TIDAK menghapus
     *   data yang ada (A20).
     * - Sesudah impor, alarm jadwal lama dibatalkan dan semua alarm
     *   dipasang ulang (Scheduler.rearmAfterImport) — jadwal hasil impor
     *   langsung aktif, jadwal yang hilang tidak menembak lagi (A3).
     * Laporan: {applied, rejected, skippedEmptyArrays, schedulesReplaced,
     * groups, templates, schedules} — applied hanya menghitung yang
     * benar-benar berubah/tersimpan.
     */
    public static JSONObject importSettingsDetailed(Context c, JSONObject pkg) {
        JSONObject report = new JSONObject();
        int applied = 0, rejected = 0, skippedEmpty = 0;
        try {
            report.put("applied", 0);
            if (pkg == null || !"settings".equals(pkg.optString("kind", ""))
                    || pkg.optInt("version", -1) != 1) return report;

            // Id jadwal lama untuk pembatalan alarm sesudah impor (A3).
            List<String> oldScheduleIds = new ArrayList<>();
            JSONArray oldSchedules = schedules(c);
            for (int i = 0; i < oldSchedules.length(); i++) {
                JSONObject o = oldSchedules.optJSONObject(i);
                if (o != null && !o.optString("id", "").isEmpty())
                    oldScheduleIds.add(o.optString("id", ""));
            }

            JSONObject settings = pkg.optJSONObject("settings");
            if (settings != null) {
                Iterator<String> keys = settings.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    Object v = settings.opt(k);
                    if (v == null || v instanceof JSONObject || v instanceof JSONArray) {
                        rejected++;
                        continue;
                    }
                    String clean = Features.sanitizeImportedSetting(
                            k, String.valueOf(v), setting(c, k, ""));
                    if (clean == null) { rejected++; continue; }
                    if (!clean.equals(setting(c, k, ""))) {
                        setSetting(c, k, clean);
                        applied++;
                    }
                }
            }

            // Grup: cap + dedup id + cap nama; array kosong tak menghapus (A20).
            java.util.Set<String> validGroupIds = new java.util.HashSet<>();
            JSONArray existingGroups = groups(c);
            for (int i = 0; i < existingGroups.length(); i++) {
                JSONObject o = existingGroups.optJSONObject(i);
                if (o != null) validGroupIds.add(o.optString("id", ""));
            }
            JSONArray groupsIn = pkg.optJSONArray("groups");
            if (groupsIn != null) {
                JSONArray clean = new JSONArray();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < groupsIn.length()
                        && clean.length() < Features.IMPORT_GROUPS_MAX; i++) {
                    JSONObject o = groupsIn.optJSONObject(i);
                    String id = o == null ? "" : Features.capText(o.optString("id", ""), 64);
                    if (o == null || id.isEmpty() || !seen.add(id)) { rejected++; continue; }
                    JSONObject g = new JSONObject();
                    g.put("id", id);
                    g.put("name", Features.capText(o.optString("name", ""),
                            Features.IMPORT_NAME_MAX));
                    clean.put(g);
                }
                if (Features.importArrayShouldReplace(existingGroups.length(), clean.length())) {
                    write(c, "groups.json", clean.toString());
                    validGroupIds = seen;
                    applied += clean.length();
                    report.put("groups", clean.length());
                } else {
                    skippedEmpty++;
                    report.put("groups", existingGroups.length());
                }
            }

            // Template/prompt: cap + dedup id; array kosong tak menghapus (A20).
            JSONArray templatesIn = pkg.optJSONArray("templates");
            if (templatesIn != null) {
                JSONArray existing = prompts(c);
                JSONArray clean = new JSONArray();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < templatesIn.length() && clean.length() < PROMPT_MAX; i++) {
                    JSONObject o = templatesIn.optJSONObject(i);
                    if (o == null) { rejected++; continue; }
                    String text = o.optString("text", "");
                    if (text.isEmpty() || text.length() > PROMPT_MAX_CHARS) {
                        rejected++;
                        continue;
                    }
                    String id = Features.capText(o.optString("id", ""), 64);
                    if (id.isEmpty()) id = "pr" + java.util.UUID.randomUUID();
                    if (!seen.add(id)) { rejected++; continue; }
                    JSONObject p = new JSONObject();
                    p.put("id", id);
                    p.put("title", Features.capText(o.optString("title", ""), 200));
                    p.put("text", text);
                    p.put("at", Math.max(0, o.optLong("at", 0)));
                    clean.put(p);
                }
                if (Features.importArrayShouldReplace(existing.length(), clean.length())) {
                    write(c, "prompts.json", clean.toString());
                    setSetting(c, "prompts_migrated", "1");
                    applied += clean.length();
                    report.put("templates", clean.length());
                } else {
                    skippedEmpty++;
                    report.put("templates", existing.length());
                }
            }

            // Jadwal: cap + dedup id + target dedup (cleanSchedule);
            // array kosong tak menghapus jadwal yang ada (A20).
            boolean schedulesReplaced = false;
            JSONArray schedulesIn = pkg.optJSONArray("schedules");
            if (schedulesIn != null) {
                JSONArray clean = new JSONArray();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int i = 0; i < schedulesIn.length()
                        && clean.length() < Features.IMPORT_SCHEDULES_MAX; i++) {
                    JSONObject sch = cleanSchedule(schedulesIn.optJSONObject(i));
                    if (sch == null) { rejected++; continue; }
                    String id = Features.capText(sch.optString("id", ""), 64);
                    if (id.isEmpty()) id = "sch" + java.util.UUID.randomUUID();
                    if (!seen.add(id)) { rejected++; continue; }
                    sch.put("id", id);
                    if (sch.optBoolean("enabled", false)) {
                        boolean[] days = new boolean[7];
                        JSONArray d = sch.optJSONArray("days");
                        for (int j = 0; j < 7; j++)
                            days[j] = d != null && d.optBoolean(j, false);
                        long nextAt = sch.optBoolean("weekly", false)
                                ? Features.nextWeeklyFireMillis(System.currentTimeMillis(),
                                        sch.optInt("hour", 0), sch.optInt("minute", 0), days)
                                : Features.nextFireMillis(System.currentTimeMillis(),
                                        sch.optInt("hour", 0), sch.optInt("minute", 0));
                        sch.put("nextAt", nextAt);
                    }
                    clean.put(sch);
                }
                if (Features.importArrayShouldReplace(oldSchedules.length(), clean.length())) {
                    write(c, "schedules.json", clean.toString());
                    schedulesReplaced = true;
                    applied += clean.length();
                    report.put("schedules", clean.length());
                } else {
                    skippedEmpty++;
                    report.put("schedules", oldSchedules.length());
                }
            }
            report.put("schedulesReplaced", schedulesReplaced);

            JSONObject slotsMeta = pkg.optJSONObject("slotsMeta");
            if (slotsMeta != null) {
                JSONArray order = slotsMeta.optJSONArray("order");
                if (order != null) {
                    List<Integer> raw = new ArrayList<>();
                    for (int i = 0; i < order.length(); i++) raw.add(order.optInt(i, -1));
                    List<Integer> list = Features.dedupTargets(raw, SLOT_TOTAL);
                    // A20: urutan kosong tidak menghapus urutan yang ada.
                    if (!list.isEmpty() && !list.equals(slotOrder(c))) {
                        setSlotOrder(c, list);
                        applied++;
                    } else if (list.isEmpty() && !slotOrder(c).isEmpty()) skippedEmpty++;
                }
                JSONObject slots = slotsMeta.optJSONObject("slots");
                if (slots != null) {
                    Iterator<String> keys = slots.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        int slot;
                        try { slot = Integer.parseInt(k); } catch (Exception e) { continue; }
                        JSONObject m = slots.optJSONObject(k);
                        if (m == null || slot < 1 || slot > SLOT_TOTAL) { rejected++; continue; }
                        boolean changed = false;
                        if (m.has("tag") && m.optInt("tag", 0) != slotTag(c, slot)) {
                            setSlotTag(c, slot, m.optInt("tag", 0)); changed = true;
                        }
                        if (m.has("group")) {
                            String gid = Features.capText(m.optString("group", ""), 64);
                            // Grup tak dikenal: abaikan field, jangan hapus
                            // penugasan grup yang ada.
                            if ((gid.isEmpty() || validGroupIds.contains(gid))
                                    && !gid.equals(groupId(c, slot))) {
                                setSlotGroup(c, slot, gid); changed = true;
                            } else if (!gid.isEmpty() && !validGroupIds.contains(gid)) rejected++;
                        }
                        long threshold = m.has("threshold")
                                ? Features.clampLong(m.optLong("threshold", 0), 0, 1_000_000_000L)
                                : m.has("limit")
                                        ? Features.clampLong(m.optLong("limit", 0), 0, 1_000_000_000L)
                                        : -1;
                        if (threshold >= 0 && threshold != slotLimit(c, slot)) {
                            setSlotLimit(c, slot, threshold); changed = true;
                        }
                        if (m.has("limitSkip")
                                && m.optBoolean("limitSkip", false) != slotLimitSkip(c, slot)) {
                            setSlotLimitSkip(c, slot, m.optBoolean("limitSkip", false));
                            changed = true;
                        }
                        if (m.has("note")) {
                            String note = Features.capText(m.optString("note", ""),
                                    Features.NOTE_MAX);
                            if (!note.equals(slotNote(c, slot))) {
                                setSlotNote(c, slot, note); changed = true;
                            }
                        }
                        if (m.has("fav") && m.optBoolean("fav", false) != slotFav(c, slot)) {
                            setSlotFav(c, slot, m.optBoolean("fav", false)); changed = true;
                        }
                        if (m.has("desk") && m.optBoolean("desk", false) != slotDesktop(c, slot)) {
                            setSlotDesktop(c, slot, m.optBoolean("desk", false)); changed = true;
                        }
                        if (changed) applied++;
                    }
                }
            }

            report.put("applied", applied);
            report.put("rejected", rejected);
            report.put("skippedEmptyArrays", skippedEmpty);
            // A3: alarm lama dibatalkan, semua alarm (jadwal hasil impor,
            // backup, ringkasan harian) dipasang ulang dari keadaan baru.
            Scheduler.rearmAfterImport(c, oldScheduleIds);
        } catch (Exception ignored) {}
        return report;
    }
}
