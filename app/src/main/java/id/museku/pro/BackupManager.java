package id.museku.pro;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Backup otomatis sesi terenkripsi ke folder SAF pilihan pengguna.
 * Kata sandi enkripsi disimpan terenkripsi kunci Android Keystore, bukan plaintext.
 */
public final class BackupManager {
    private BackupManager() {}
    private static final String KEY_ALIAS = "museku_backup_pw";
    /** Mutex backup/restore: tidak pernah dua proses bersamaan (A6). */
    private static final java.util.concurrent.atomic.AtomicBoolean BUSY =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    public static boolean isBusy() { return BUSY.get(); }

    // --- simpan/ambil kata sandi via Keystore ---
    /** Simpan kata sandi backup; false bila lebih pendek dari minimum (A16). */
    public static boolean savePassword(Context c, String password) {
        if (!SessionCrypto.passwordStrongEnough(password)) return false;
        try {
            SecretKey key = key();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] ct = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            Store.setSetting(c, "backup_pw_iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP));
            Store.setSetting(c, "backup_pw_ct", Base64.encodeToString(ct, Base64.NO_WRAP));
            return true;
        } catch (Exception e) { return false; }
    }
    public static String password(Context c) {
        try {
            String iv = Store.setting(c, "backup_pw_iv", "");
            String ct = Store.setting(c, "backup_pw_ct", "");
            if (iv.isEmpty() || ct.isEmpty()) return "";
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(ct, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Exception e) { return ""; }
    }
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
        KeyGenerator gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return gen.generateKey();
    }

    public static boolean configured(Context c) {
        return !Store.setting(c, "backup_tree_uri", "").isEmpty()
                && !password(c).isEmpty()
                && !"off".equals(Store.setting(c, "backup_interval", "off"));
    }

    /**
     * Jalankan backup: kumpulkan cookie lewat job export yang ada, enkripsi, tulis ke folder SAF.
     * Bila dari alarm dan Android menolak proses latar, kirim notifikasi ketuk-untuk-backup.
     */
    /**
     * Jalankan backup; true bila dimulai, false bila backup/restore lain
     * sedang berjalan (mutex A6). Jadwal berikutnya dipasang dari waktu
     * selesai + backoff kegagalan, bukan dari alarm (A6).
     */
    public static boolean run(Context c, boolean fromAlarm) {
        if (!BUSY.compareAndSet(false, true)) {
            Store.setSetting(c, "backup_last_status", Store.t(c,
                    "Backup lain sedang berjalan; tunggu selesai.",
                    "Another backup is already running; wait for it to finish."));
            return false;
        }
        Context app = c.getApplicationContext();
        new Thread(() -> {
            try { runBlocking(app, fromAlarm); }
            finally {
                BUSY.set(false);
                Scheduler.scheduleBackup(app); // dari selesai + backoff
            }
        }).start();
        return true;
    }

    private static void noteFailure(Context c, String status) {
        int fails = 0;
        try { fails = Integer.parseInt(Store.setting(c, "backup_fail_count", "0")); }
        catch (Exception ignored) {}
        Store.setSetting(c, "backup_fail_count", String.valueOf(fails + 1));
        Store.setSetting(c, "backup_last_status", status);
    }

    private static void runBlocking(Context c, boolean fromAlarm) {
        Store.setSetting(c, "backup_last_attempt_at",
                String.valueOf(System.currentTimeMillis()));
        String tree = Store.setting(c, "backup_tree_uri", "");
        String pw = password(c);
        List<Integer> used = new ArrayList<>();
        for (int i = 1; i <= Store.SLOT_TOTAL; i++) if (Store.slotUsed(c, i)) used.add(i);
        if (tree.isEmpty() || pw.isEmpty()) {
            noteFailure(c, Store.t(c,
                    "Belum dikonfigurasi: folder tujuan atau kata sandi backup belum diatur.",
                    "Not configured: destination folder or backup password is not set."));
            return;
        }
        if (!SessionCrypto.passwordStrongEnough(pw)) {
            noteFailure(c, Store.t(c,
                    "Kata sandi backup tersimpan terlalu pendek (minimal "
                            + SessionCrypto.MIN_PASSWORD_LENGTH
                            + " karakter). Atur kata sandi baru di Pengaturan.",
                    "Saved backup password is too short (minimum "
                            + SessionCrypto.MIN_PASSWORD_LENGTH
                            + " characters). Set a new password in Settings."));
            return;
        }
        if (used.isEmpty()) {
            noteFailure(c, Store.t(c,
                    "Tidak ada akun tertaut untuk dibackup.",
                    "No linked accounts to back up."));
            return;
        }
        // A5: kosongkan export basi SEBELUM job, agar hasil lama tidak
        // pernah ikut terkirim sebagai hasil baru.
        long startedAt = System.currentTimeMillis();
        for (int slot : used) Store.file(c, "export_" + slot + ".json").delete();
        String jobId;
        try { jobId = Jobs.start(c, "export", "", used); }
        catch (Exception e) {
            noteFailure(c, Store.t(c, "Gagal memulai pengumpulan cookie.",
                    "Could not start cookie collection."));
            if (fromAlarm) fallbackNotify(c);
            return;
        }
        if (jobId == null) {
            noteFailure(c, Store.t(c,
                    "Antrean proses penuh; backup ditunda.",
                    "Process queue is full; backup postponed."));
            if (fromAlarm) fallbackNotify(c);
            return;
        }
        long deadline = System.currentTimeMillis() + 900_000;
        boolean done = false;
        while (System.currentTimeMillis() < deadline) {
            JSONObject st = Store.json(c, "job_status.json");
            if ("done".equals(st.optString("state", ""))
                    && jobId.equals(st.optString("id", ""))) { done = true; break; }
            try { Thread.sleep(2000); } catch (InterruptedException e) { break; }
        }
        if (!done) {
            noteFailure(c, Store.t(c,
                    "Gagal: pengumpulan cookie tidak selesai tepat waktu.",
                    "Failed: cookie collection did not finish in time."));
            if (fromAlarm) fallbackNotify(c);
            return;
        }
        // A5: verifikasi per slot — berkas baru (mtime >= mulai), ok tidak
        // false, cookie tidak kosong. Yang gagal dilaporkan namanya.
        JSONArray slots = new JSONArray();
        List<String> failedNames = new ArrayList<>();
        for (int slot : used) {
            java.io.File f = Store.file(c, "export_" + slot + ".json");
            JSONObject exp = Store.json(c, "export_" + slot + ".json");
            boolean fresh = f.exists() && f.lastModified() >= startedAt - 1000;
            long expAt = exp.optLong("at", 0);
            boolean ok = fresh && exp.optBoolean("ok", true)
                    && (expAt == 0 || expAt >= startedAt - 1000)
                    && (!exp.optString("cookie", "").isEmpty()
                    || !exp.optString("cookie_www", "").isEmpty());
            if (ok) slots.put(exp);
            else failedNames.add(Store.slotName(c, slot));
            f.delete(); // plaintext export tidak ditinggalkan (A4/A5)
            Store.invalidateCache("export_" + slot + ".json");
        }
        if (slots.length() == 0) {
            noteFailure(c, Store.t(c,
                    "Gagal: tidak ada sesi yang berhasil dikumpulkan dari "
                            + Store.countLabel(c, used.size(), "akun", "account", "accounts")
                            + ". Periksa login akun lalu coba lagi.",
                    "Failed: no sessions could be collected from "
                            + Store.countLabel(c, used.size(), "akun", "account", "accounts")
                            + ". Check account logins and try again."));
            if (fromAlarm) fallbackNotify(c);
            return;
        }
        try {
            JSONObject root = new JSONObject();
            root.put("app", "MuseKu Pro");
            root.put("version", 1);
            root.put("slots", slots);
            String payload = SessionCrypto.encrypt(root.toString(), pw.toCharArray()).toString(2);
            // A23: nama unik sampai detik + acak, tidak tabrakan semenit.
            String name = "museku-backup-"
                    + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date())
                    + "-" + String.format(Locale.US, "%04x",
                            new java.security.SecureRandom().nextInt(0x10000)) + ".json";
            Uri treeUri = Uri.parse(tree);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri));
            Uri fileUri = DocumentsContract.createDocument(
                    c.getContentResolver(), docUri, "application/json", name);
            if (fileUri == null) throw new Exception("createDocument null");
            try (OutputStream out = c.getContentResolver().openOutputStream(fileUri)) {
                if (out == null) throw new Exception("openOutputStream null");
                out.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            Store.setSetting(c, "backup_last_at", String.valueOf(System.currentTimeMillis()));
            Store.setSetting(c, "backup_fail_count", "0");
            String status = failedNames.isEmpty()
                    ? Store.t(c, "Berhasil membackup ", "Backed up ")
                            + Store.countLabel(c, slots.length(), "akun", "account", "accounts")
                            + " (" + name + ")."
                    : Store.t(c, "Berhasil sebagian: ", "Partially backed up: ")
                            + slots.length() + "/" + used.size()
                            + Store.t(c, " akun. Gagal: ", " accounts. Failed: ")
                            + String.join(", ", failedNames) + " (" + name + ").";
            Store.setSetting(c, "backup_last_status", status);
            recordVersion(c, name, fileUri,
                    payload.getBytes(StandardCharsets.UTF_8).length);
        } catch (Exception e) {
            noteFailure(c, Store.t(c,
                    "Gagal menulis berkas backup ke folder tujuan. Periksa izin folder lalu coba lagi.",
                    "Could not write the backup file to the destination folder. Check folder permission and try again."));
            if (fromAlarm) fallbackNotify(c);
        }
    }
    // --- backup berversi (v1.5.0): catat tiap backup, simpan maks 5 ---
    private static final int MAX_VERSIONS = 5;
    private static final String VERSIONS_FILE = "backup_versions.json";

    /**
     * Daftar versi backup tercatat, terbaru dulu. Tiap entri:
     * {name, uri, at (epoch ms), size (byte, bila diketahui)}.
     * Kata sandi tidak pernah ikut dicatat.
     */
    public static JSONArray versions(Context c) {
        JSONArray a = Store.jsonArray(c, VERSIONS_FILE);
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) list.add(o);
        }
        list.sort((x, y) -> Long.compare(y.optLong("at", 0), x.optLong("at", 0)));
        JSONArray out = new JSONArray();
        for (JSONObject o : list) out.put(o);
        return out;
    }

    /**
     * Catat versi baru lalu prune di bawah kunci berkas (A23). Berkas lama
     * yang gagal dihapus catatannya DIPERTAHANKAN dengan tanda
     * prune_failed dan dicoba lagi pada prune berikutnya — tidak yatim
     * diam-diam melebihi batas tanpa jejak.
     */
    private static void recordVersion(Context c, String name, Uri fileUri, long size) {
        Store.withLock(c, VERSIONS_FILE, () -> {
            try {
                List<JSONObject> all = new ArrayList<>();
                JSONObject entry = new JSONObject();
                entry.put("name", name);
                entry.put("uri", fileUri.toString());
                entry.put("at", System.currentTimeMillis());
                if (size > 0) entry.put("size", size);
                all.add(entry);
                JSONArray old = versions(c);
                for (int i = 0; i < old.length(); i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o != null && !fileUri.toString().equals(o.optString("uri", "")))
                        all.add(o);
                }
                JSONArray kept = new JSONArray();
                for (int i = 0; i < all.size(); i++) {
                    JSONObject o = all.get(i);
                    if (i < MAX_VERSIONS) { kept.put(o); continue; }
                    boolean deleted = false;
                    try {
                        String uri = o.optString("uri", "");
                        deleted = uri.isEmpty() || DocumentsContract.deleteDocument(
                                c.getContentResolver(), Uri.parse(uri));
                    } catch (Exception ignored) {}
                    if (!deleted) {
                        o.put("prune_failed", true);
                        kept.put(o); // tercatat, dicoba lagi nanti
                    }
                }
                Store.write(c, VERSIONS_FILE, kept.toString());
            } catch (Exception ignored) {}
        });
    }

    /**
     * Pulihkan satu versi backup: baca berkas, dekripsi dengan kata sandi
     * backup tersimpan, lalu impor sesi ke slot asal masing-masing memakai
     * jalur impor yang sama dengan impor manual (import_<slot>.json +
     * job "import" per slot lewat antrean Jobs). Sesi tujuan ditimpa.
     * Callback done dipanggil di utas utama dengan pesan status ID/EN;
     * kegagalan sebagian dilaporkan apa adanya (jumlah berhasil/total).
     */
    public static void restoreVersion(Context c, String uriString,
                                      java.util.function.Consumer<String> done) {
        Context app = c.getApplicationContext();
        if (!BUSY.compareAndSet(false, true)) {
            String busy = Store.t(app,
                    "Backup/pemulihan lain sedang berjalan; tunggu selesai.",
                    "Another backup/restore is already running; wait for it to finish.");
            new Handler(Looper.getMainLooper()).post(() -> { if (done != null) done.accept(busy); });
            return;
        }
        new Thread(() -> {
            String message;
            try {
                message = restoreBlocking(app, uriString);
            } catch (Exception e) {
                message = Store.t(app, "Gagal memulihkan: ", "Restore failed: ")
                        + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            }
            BUSY.set(false);
            String out = message;
            new Handler(Looper.getMainLooper()).post(() -> { if (done != null) done.accept(out); });
        }).start();
    }

    private static String restoreBlocking(Context c, String uriString) throws Exception {
        if (uriString == null || uriString.isEmpty())
            return Store.t(c, "Versi backup tidak dipilih.", "No backup version selected.");
        String text;
        try (InputStream in = c.getContentResolver().openInputStream(Uri.parse(uriString))) {
            text = in == null ? null : readCapped(in, 10_000_000);
        }
        if (text == null)
            return Store.t(c, "Berkas backup terlalu besar atau tidak terbaca.",
                    "Backup file is too large or unreadable.");
        JSONObject root = new JSONObject(text);
        // A23: restore versi backup wajib terenkripsi; plaintext ditolak
        // (impor manual adalah jalur untuk berkas plaintext pilihan pengguna).
        if (!root.optBoolean("encrypted", false))
            return Store.t(c,
                    "Versi backup ini tidak terenkripsi, jadi tidak dipulihkan dari sini. Gunakan Impor sesi manual bila berkas ini memang milikmu.",
                    "This backup version is not encrypted, so it is not restored from here. Use manual session import if this file is really yours.");
        {
            String pw = password(c);
            if (pw.isEmpty())
                return Store.t(c, "Kata sandi backup belum tersimpan, versi terenkripsi tidak bisa dibuka.",
                        "No saved backup password, the encrypted version cannot be opened.");
            try {
                root = new JSONObject(SessionCrypto.decrypt(root, pw.toCharArray()));
            } catch (Exception e) {
                return Store.t(c, "Kata sandi backup tidak cocok atau berkas rusak.",
                        "Saved backup password does not match or the file is corrupted.");
            }
        }
        JSONArray slots = root.optJSONArray("slots");
        List<JSONObject> sessions = new ArrayList<>();
        if (slots != null) for (int i = 0; i < slots.length(); i++) {
            JSONObject s = slots.optJSONObject(i);
            if (s != null && (!s.optString("cookie", "").isEmpty()
                    || !s.optString("cookie_www", "").isEmpty())) sessions.add(s);
        }
        if (sessions.isEmpty())
            return Store.t(c, "Versi backup tidak berisi sesi valid.",
                    "This backup version contains no valid sessions.");
        if (sessions.size() > Store.SLOT_TOTAL)
            return Store.t(c, "Versi backup berisi lebih dari ", "This backup version contains more than ")
                    + Store.SLOT_TOTAL + Store.t(c, " sesi; pemulihan dibatalkan.",
                            " sessions; restore cancelled.");
        int[] dest = new int[sessions.size()];
        for (int i = 0; i < sessions.size(); i++) {
            int slot = sessions.get(i).optInt("slot", i + 1);
            if (slot < 1 || slot > Store.SLOT_TOTAL)
                return Store.t(c,
                        "Versi backup menunjuk akun tidak valid (" + slot
                                + "); pemulihan dibatalkan agar tidak ada sesi tertimpa salah.",
                        "This backup version targets an invalid account (" + slot
                                + "); restore cancelled so no session is overwritten by mistake.");
            dest[i] = slot;
        }
        int dup = Features.firstDuplicate(dest);
        if (dup > 0)
            return Store.t(c, "Dua sesi dalam versi ini menuju akun ", "Two sessions in this version target account ")
                    + dup + Store.t(c, " yang sama; pemulihan dibatalkan agar tidak ada sesi yang hilang. Gunakan Impor sesi manual untuk memilih tujuan.",
                            "; restore cancelled so no session is lost. Use manual session import to choose destinations.");
        List<Integer> targets = new ArrayList<>();
        for (int i = 0; i < sessions.size(); i++) {
            JSONObject s = sessions.get(i);
            int slot = dest[i];
            s.put("slot", slot);
            Store.putJson(c, "import_" + slot + ".json", s);
            if (!s.optString("name", "").isEmpty()) Store.setSlotName(c, slot, s.optString("name"));
            if (!targets.contains(slot)) targets.add(slot);
        }
        String jobId = Jobs.start(c, "import", "", targets);
        if (jobId == null) return Store.t(c,
                "Antrean proses penuh; pemulihan ditunda, coba lagi sebentar.",
                "Process queue is full; restore postponed, try again shortly.");
        // Job bisa mengantre di belakang proses lain: tenggat longgar,
        // sama seperti pengumpulan cookie saat backup.
        long deadline = System.currentTimeMillis() + 900_000;
        while (System.currentTimeMillis() < deadline) {
            JSONObject st = Store.json(c, "job_status.json");
            if ("done".equals(st.optString("state", ""))
                    && jobId.equals(st.optString("id", ""))) {
                JSONArray results = st.optJSONArray("results");
                int ok = 0;
                StringBuilder failed = new StringBuilder();
                if (results != null) for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null) continue;
                    if (r.optBoolean("ok", false)) ok++;
                    else {
                        if (failed.length() > 0) failed.append(", ");
                        failed.append(r.optString("name",
                                Store.t(c, "Akun ", "Account ") + r.optInt("slot", 0)));
                    }
                }
                if (ok == targets.size())
                    return Store.t(c, "Berhasil memulihkan ", "Restored ")
                            + Store.countLabel(c, ok, "sesi", "session", "sessions")
                            + Store.t(c, " dari versi backup ini. Nama akun tujuan mengikuti nama di backup.",
                                    " from this backup version. Destination account names now follow the backup.");
                return Store.t(c, "Pulih sebagian: ", "Partially restored: ")
                        + ok + "/" + targets.size()
                        + Store.t(c, " sesi. Gagal: ", " sessions. Failed: ") + failed;
            }
            Thread.sleep(2000);
        }
        return Store.t(c, "Impor pemulihan masih mengantre/berjalan untuk ", "Restore import is still queued/running for ")
                + targets.size()
                + Store.t(c, " sesi; periksa status proses di aplikasi.",
                        " sessions; check the process status in the app.");
    }

    /** Baca aliran dengan batas byte; null bila melewati batas. */
    private static String readCapped(InputStream in, int cap) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > cap) return null;
            bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8.name());
    }

    private static void fallbackNotify(Context c) {
        Scheduler.notifyTap(c, Store.t(c, "Backup otomatis", "Auto backup"),
                Store.t(c, "Ketuk untuk menjalankan backup sekarang.", "Tap to run the backup now."),
                "run_backup");
    }
}
