package id.museku.pro;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Antrean job + penyala BroadcastService. Job yang masuk saat job lain
 * berjalan mengantre (tidak menimpa job sebelumnya) dan jalan berurutan.
 * Id UUID, dedup job identik yang masih antre/berjalan, batas antrean
 * Store.JOB_QUEUE_MAX (A34).
 *
 * v1.7.0: antrean offline (offline_queue.json) untuk job kirim yang gagal
 * karena tidak ada koneksi; NetworkCallback mengantre ulang saat koneksi
 * kembali (dedup Jobs mencegah dobel), dibatasi setting offline_retry_max.
 * Juga pencatat kesehatan selector (selector_health.json) dari probe slot.
 */
public final class Jobs {
    private Jobs() {}

    static String start(Context ctx, String mode, String message, List<Integer> targets) {
        return start(ctx, mode, message, targets, null);
    }

    // --- A2: kontrak aman Jobs.start ---
    public static final int START_OK = 0;          // job baru masuk antrean
    public static final int START_DUPLICATE = 1;   // job identik sudah antre/berjalan
    public static final int START_QUEUE_FULL = 2;  // antrean penuh: TIDAK terkirim
    public static final int START_NO_TARGETS = 3;  // tidak ada target valid
    public static final int START_FAILED = 4;      // gagal lain: TIDAK terkirim

    /** Hasil startChecked: id null bila job tidak masuk antrean. */
    public static final class StartResult {
        public final String id;
        public final int code;
        StartResult(String id, int code) { this.id = id; this.code = code; }
        public boolean ok() { return id != null && !id.isEmpty(); }
        public boolean queueFull() { return code == START_QUEUE_FULL; }
    }

    /** Teks toast siap pakai untuk hasil start yang gagal. */
    static String startFailureMessage(Context ctx, StartResult r) {
        if (r != null && r.code == START_QUEUE_FULL)
            return Store.t(ctx,
                    "Antrean proses penuh. Tunggu proses berjalan selesai, lalu coba lagi — pesanmu belum terkirim.",
                    "Process queue is full. Wait for the running process to finish, then try again — your message was not sent.");
        if (r != null && r.code == START_NO_TARGETS)
            return Store.t(ctx, "Belum ada akun tujuan yang tertaut.",
                    "No destination accounts are linked yet.");
        return Store.t(ctx, "Gagal memulai proses. Pesanmu belum terkirim.",
                "Could not start the process. Your message was not sent.");
    }

    /**
     * Masukkan job ke antrean dan nyalakan service.
     * Job identik (mode+pesan+target+lampiran) yang masih antre/berjalan
     * mengembalikan id job lama (dedup). Target didedup + divalidasi
     * rentang slot (A4, anti kirim dobel). TIDAK PERNAH melempar
     * exception dan tidak NPE untuk argumen null (A2): kegagalan
     * dilaporkan lewat StartResult.code, pemanggil wajib memberi tahu
     * pengguna dan mempertahankan draft bila !ok().
     */
    static StartResult startChecked(Context ctx, String mode, String message,
                                    List<Integer> targets, JSONObject extra) {
        try {
            List<Integer> cleanTargets = Features.dedupTargets(targets, Store.SLOT_TOTAL);
            if (cleanTargets.isEmpty()) return new StartResult(null, START_NO_TARGETS);
            String safeMode = mode == null || mode.isEmpty() ? "broadcast" : mode;
            String safeMessage = message == null ? "" : message;
            String attach = extra == null ? "" : extra.optString("attach", "")
                    + "|" + (extra == null ? "" : extra.optString("room", ""))
                    + "|" + (extra == null ? "" : extra.optString("chainId", ""))
                    // v1.7.0: rantai dibedakan dari id rantai + isi langkahnya,
                    // agar coba-ulang offline (langkah subset) tidak tertelan
                    // dedup rantai lain dan sebaliknya.
                    + "|" + (extra == null ? "" : extra.optString("chain", ""))
                    + "|" + (extra == null || extra.optJSONArray("steps") == null ? ""
                            : String.valueOf(extra.optJSONArray("steps").toString().hashCode()));
            String dedupKey = Features.jobDedupKey(safeMode, safeMessage, cleanTargets, attach);
            String existing = findDuplicate(ctx, dedupKey);
            if (existing != null && !existing.isEmpty()) {
                kick(ctx);
                return new StartResult(existing, START_DUPLICATE);
            }
            String id = UUID.randomUUID().toString();
            JSONObject job = new JSONObject();
            job.put("id", id);
            job.put("mode", safeMode);
            job.put("message", safeMessage);
            job.put("createdAt", System.currentTimeMillis());
            job.put("dedupKey", dedupKey);
            if (extra != null) {
                java.util.Iterator<String> keys = extra.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    // Field inti job tidak boleh ditimpa extra.
                    if (k.equals("id") || k.equals("mode") || k.equals("message")
                            || k.equals("createdAt") || k.equals("dedupKey")
                            || k.equals("targets")) continue;
                    job.put(k, extra.opt(k));
                }
            }
            JSONArray arr = new JSONArray();
            for (int s : cleanTargets) arr.put(s);
            job.put("targets", arr);
            if (Store.enqueueJob(ctx, job) < 0)
                return new StartResult(null, START_QUEUE_FULL);
            kick(ctx);
            return new StartResult(id, START_OK);
        } catch (Exception e) {
            return new StartResult(null, START_FAILED);
        }
    }

    /**
     * Bentuk lama: id job, atau null bila tidak masuk antrean (penuh /
     * tanpa target / gagal). Tidak pernah melempar exception (A2).
     * Pemanggil WAJIB memeriksa null: null = belum terkirim, beri tahu
     * pengguna (startFailureMessage) dan pertahankan draft.
     * Pemanggil baru: pakai startChecked.
     */
    static String start(Context ctx, String mode, String message, List<Integer> targets,
                        JSONObject extra) {
        return startChecked(ctx, mode, message, targets, extra).id;
    }

    /** Id job identik yang masih antre atau sedang berjalan; null bila tidak ada. */
    static String findDuplicate(Context ctx, String dedupKey) {
        try {
            JSONArray q = Store.jobQueue(ctx);
            for (int i = 0; i < q.length(); i++) {
                JSONObject j = q.optJSONObject(i);
                if (j != null && dedupKey.equals(j.optString("dedupKey", "")))
                    return j.optString("id", "");
            }
            JSONObject running = Store.json(ctx, "job.json");
            JSONObject st = Store.json(ctx, "job_status.json");
            if ("running".equals(st.optString("state", ""))
                    && dedupKey.equals(running.optString("dedupKey", "")))
                return running.optString("id", "");
        } catch (Exception ignored) {}
        return null;
    }

    /** Nyalakan service bila antrean tidak kosong. FGS ditolak Android: job tetap di antrean. */
    static void kick(Context ctx) {
        ensureNetworkWatch(ctx);
        Store.cleanupJobQueue(ctx);
        Attach.cleanupOrphans(ctx, 24L * 3600_000);
        if (Store.jobQueueSize(ctx) == 0) return;
        Intent svc = new Intent(ctx, BroadcastService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(svc);
            else ctx.startService(svc);
        } catch (Exception e) {
            // Job aman di antrean; beri tahu jujur, ketuk notifikasi untuk menjalankan.
            Scheduler.notifyTap(ctx, Store.t(ctx, "Proses tertunda", "Pending process"),
                    Store.t(ctx, "Ketuk untuk menjalankan proses yang mengantre.",
                            "Tap to run the queued process."), "run_queue");
        }
    }

    /** True bila job ini masih mengantre di belakang job lain yang berjalan. */
    static boolean isQueued(Context ctx, String id) {
        if (id == null || id.isEmpty()) return false;
        if (Store.jobQueued(ctx, id)) {
            JSONObject st = Store.json(ctx, "job_status.json");
            return "running".equals(st.optString("state", ""))
                    && !id.equals(st.optString("id", ""));
        }
        return false;
    }

    /** Target job sebagai daftar (helper pemanggil/diagnostik). */
    static List<Integer> targetsOf(JSONObject job) {
        List<Integer> out = new ArrayList<>();
        JSONArray arr = job == null ? null : job.optJSONArray("targets");
        if (arr != null) for (int i = 0; i < arr.length(); i++) out.add(arr.optInt(i));
        return out;
    }

    // ---------- v1.7.0: koneksi + antrean offline ----------

    /**
     * A7: klasifikasi jaringan aktif (Features.NET_*). Captive portal
     * dan jaringan belum-tervalidasi dibedakan dari internet yang
     * terbukti jalan (NET_CAPABILITY_VALIDATED). Keadaan tak terbaca
     * (izin/sistem menolak) = NET_UNKNOWN, tidak memblokir kirim.
     */
    static int networkState(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return Features.NET_UNKNOWN;
            Network net = cm.getActiveNetwork();
            if (net == null) return Features.NET_OFFLINE;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return Features.NET_UNKNOWN;
            return Features.classifyNetwork(true,
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL));
        } catch (Exception e) {
            return Features.NET_UNKNOWN;
        }
    }

    /**
     * True bila kiriman boleh dicoba sekarang: internet tervalidasi,
     * atau keadaan tak terbaca. Captive portal / belum tervalidasi /
     * offline = false, jadi kiriman masuk antrean offline dan diantre
     * ulang saat jaringan tervalidasi — tidak dibakar ke portal login
     * Wi-Fi (A7).
     */
    static boolean isOnline(Context ctx) {
        return Features.networkUsableForSend(networkState(ctx));
    }

    /** Label keadaan jaringan untuk UI/diagnostik. */
    static String networkStateLabel(Context ctx) {
        switch (networkState(ctx)) {
            case Features.NET_VALIDATED:
                return Store.t(ctx, "online (tervalidasi)", "online (validated)");
            case Features.NET_CAPTIVE:
                return Store.t(ctx, "portal login Wi-Fi (captive)", "Wi-Fi sign-in portal (captive)");
            case Features.NET_UNVALIDATED:
                return Store.t(ctx, "jaringan belum tervalidasi", "network not yet validated");
            case Features.NET_OFFLINE:
                return Store.t(ctx, "offline", "offline");
            default:
                return Store.t(ctx, "keadaan jaringan tidak terbaca", "network state unreadable");
        }
    }

    /**
     * A7: hasil job ini gagal karena jaringan dan layak antre ulang?
     * Klasifikasi dari flag hasil + keadaan jaringan sekarang; yang
     * sudah terklik/tidak-pasti tidak pernah diulang (anti-dobel).
     */
    static boolean isNetworkFailureResult(Context ctx, JSONObject r) {
        if (r == null) return false;
        return Features.networkFailureRetryable(
                r.optBoolean("ok", false), r.optBoolean("clicked", false),
                r.optBoolean("uncertain", false), r.optBoolean("skipped", false),
                networkState(ctx));
    }

    /** Batas coba ulang offline dari setting (default 3, 0 = mati). */
    static int offlineRetryMax(Context ctx) {
        try {
            int v = Integer.parseInt(Store.setting(ctx, "offline_retry_max", "3").trim());
            return Math.max(0, Math.min(10, v));
        } catch (Exception e) {
            return 3;
        }
    }

    static JSONArray offlineQueue(Context ctx) {
        return Store.jsonArray(ctx, "offline_queue.json");
    }

    /**
     * Simpan satu entri coba-ulang offline:
     * {mode,message,targets,extra,attempts,queuedAt,lastError,dedupKey}.
     * Entri identik (dedupKey sama) tidak digandakan; attempts terbesar
     * yang dipertahankan agar batas coba ulang tidak bisa diakali antrean.
     * Entri basi (>7 hari, sejalan antrean job A34) dibuang.
     */
    static boolean enqueueOffline(Context ctx, JSONObject entry) {
        if (entry == null) return false;
        boolean[] stored = {false};
        Store.withLock(ctx, "offline_queue.json", () -> {
            try {
                JSONArray q = offlineQueue(ctx);
                long cutoff = System.currentTimeMillis() - 7L * 24 * 3600_000;
                JSONArray kept = new JSONArray();
                boolean merged = false;
                for (int i = 0; i < q.length(); i++) {
                    JSONObject e = q.optJSONObject(i);
                    if (e == null) continue;
                    long at = e.optLong("queuedAt", 0);
                    if (at > 0 && at < cutoff) continue;
                    if (!merged && entry.optString("dedupKey", "").equals(e.optString("dedupKey", ""))
                            && !entry.optString("dedupKey", "").isEmpty()) {
                        e.put("attempts", Math.max(e.optInt("attempts", 0),
                                entry.optInt("attempts", 0)));
                        e.put("queuedAt", System.currentTimeMillis());
                        e.put("lastError", entry.optString("lastError", ""));
                        merged = true;
                    }
                    kept.put(e);
                }
                if (!merged) {
                    if (kept.length() >= Store.JOB_QUEUE_MAX) return; // penuh: jujur gagal simpan
                    kept.put(entry);
                }
                Store.write(ctx, "offline_queue.json", kept.toString());
                stored[0] = true;
            } catch (Exception ignored) {}
        });
        return stored[0];
    }

    private static volatile boolean flushingOffline = false;

    static JSONArray offlineInflight(Context ctx) {
        return Store.jsonArray(ctx, "offline_inflight.json");
    }

    /**
     * A8: pulihkan jurnal inflight flush sebelumnya (proses mati di
     * tengah flush). Entri yang job-nya sudah antre/berjalan dibuang
     * (anti-dobel); klaim basi tanpa job dikembalikan ke antrean
     * offline (anti-hilang); klaim segar ditunggu flush berikutnya.
     */
    static void recoverOfflineInflight(Context ctx) {
        JSONArray journal = offlineInflight(ctx);
        if (journal.length() == 0) return;
        long now = System.currentTimeMillis();
        JSONArray keep = new JSONArray();
        List<JSONObject> requeue = new ArrayList<>();
        for (int i = 0; i < journal.length(); i++) {
            JSONObject e = journal.optJSONObject(i);
            if (e == null) continue;
            String dedupKey = e.optString("dedupKey", "");
            boolean hasJob = !dedupKey.isEmpty() && findDuplicate(ctx, dedupKey) != null;
            int action = Features.inflightOfflineAction(hasJob,
                    now - e.optLong("claimAt", 0));
            if (action == Features.INFLIGHT_REQUEUE) requeue.add(e);
            else if (action == Features.INFLIGHT_WAIT) keep.put(e);
            // INFLIGHT_DROP: job sudah terantre, jurnal selesai.
        }
        Store.withLock(ctx, "offline_inflight.json", () ->
                Store.write(ctx, "offline_inflight.json", keep.toString()));
        for (JSONObject e : requeue) {
            try { e.remove("claimAt"); } catch (Exception ignored) {}
            enqueueOffline(ctx, e);
        }
    }

    static int flushOfflineQueue(Context ctx) {
        return flushOfflineQueue(ctx, false);
    }

    /**
     * Antre ulang semua entri offline ke antrean job, berurutan.
     * A8: entri di-KLAIM dulu di bawah kunci (dipindah ke jurnal
     * offline_inflight.json) sebelum job dibuat, jadi proses mati di
     * tengah flush tidak menggandakan kiriman yang sudah terantre dan
     * tidak menghilangkan yang belum (recoverOfflineInflight).
     * force=true melewati pemeriksaan jaringan (tindakan manual
     * pengguna); bawaan hanya jalan saat jaringan usable (A7).
     * Kembalikan jumlah yang diantre ulang.
     */
    static int flushOfflineQueue(Context ctx, boolean force) {
        if (flushingOffline) return 0;
        if (!force && !isOnline(ctx)) return 0;
        flushingOffline = true;
        int requeued = 0;
        try {
            recoverOfflineInflight(ctx);
            // Klaim atomik: ambil semua entri, kosongkan antrean, tulis jurnal.
            List<JSONObject> claimed = new ArrayList<>();
            Store.withLock(ctx, "offline_queue.json", () -> {
                try {
                    JSONArray q = offlineQueue(ctx);
                    long cutoff = System.currentTimeMillis() - 7L * 24 * 3600_000;
                    JSONArray journal = offlineInflight(ctx);
                    for (int i = 0; i < q.length(); i++) {
                        JSONObject e = q.optJSONObject(i);
                        if (e == null) continue;
                        long at = e.optLong("queuedAt", 0);
                        if (at > 0 && at < cutoff) continue; // basi >7 hari
                        e.put("claimAt", System.currentTimeMillis());
                        claimed.add(e);
                        journal.put(e);
                    }
                    Store.write(ctx, "offline_inflight.json", journal.toString());
                    Store.write(ctx, "offline_queue.json", "[]");
                } catch (Exception ignored) {}
            });
            for (JSONObject e : claimed) {
                List<Integer> targets = targetsOf(e);
                JSONObject extra = e.optJSONObject("extra");
                if (extra == null) extra = new JSONObject();
                try {
                    extra = new JSONObject(extra.toString());
                    extra.put("offline_attempts", e.optInt("attempts", 0));
                } catch (Exception ignored) {}
                StartResult r = startChecked(ctx, e.optString("mode", "broadcast"),
                        e.optString("message", ""), targets, extra);
                // Jurnal entri ini selesai apa pun hasilnya: sukses =
                // job terantre; gagal = entri kembali ke antrean offline.
                removeFromInflight(ctx, e.optString("dedupKey", ""));
                if (r.ok()) requeued++;
                else {
                    try { e.remove("claimAt"); } catch (Exception ignored) {}
                    enqueueOffline(ctx, e);
                }
            }
        } finally {
            flushingOffline = false;
        }
        if (requeued > 0) {
            Scheduler.notifyTap(ctx,
                    Store.t(ctx, "Koneksi kembali", "Back online"),
                    Store.t(ctx, requeued + " proses yang tertunda offline diantre ulang.",
                            requeued + (requeued == 1
                                    ? " offline-pending process was re-queued."
                                    : " offline-pending processes were re-queued.")),
                    "run_queue");
        }
        return requeued;
    }

    private static void removeFromInflight(Context ctx, String dedupKey) {
        Store.withLock(ctx, "offline_inflight.json", () -> {
            try {
                JSONArray journal = offlineInflight(ctx);
                JSONArray keep = new JSONArray();
                boolean removed = false;
                for (int i = 0; i < journal.length(); i++) {
                    JSONObject e = journal.optJSONObject(i);
                    if (e == null) continue;
                    if (!removed && dedupKey.equals(e.optString("dedupKey", ""))) {
                        removed = true;
                        continue;
                    }
                    keep.put(e);
                }
                Store.write(ctx, "offline_inflight.json", keep.toString());
            } catch (Exception ignored) {}
        });
    }

    private static volatile boolean networkWatchOn = false;
    private static ConnectivityManager.NetworkCallback networkCallback = null;

    /**
     * Daftarkan NetworkCallback sekali per proses (konteks aplikasi, tidak
     * bocor ke activity/service). Dipanggil dari kick/service/rearmAll;
     * pendaftaran ulang diabaikan. Saat jaringan muncul/tervalidasi,
     * antrean offline diantre ulang di thread latar.
     */
    static void ensureNetworkWatch(Context ctx) {
        if (networkWatchOn) return;
        // Hanya proses utama: slot :accN tidak ikut mengantre ulang agar
        // flush tidak balapan antar-proses.
        try {
            String proc = android.app.Application.getProcessName();
            if (proc != null && !proc.equals(ctx.getPackageName())) return;
        } catch (Exception ignored) {}
        synchronized (Jobs.class) {
            if (networkWatchOn) return;
            try {
                final Context app = ctx.getApplicationContext();
                ConnectivityManager cm = (ConnectivityManager)
                        app.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm == null) return;
                networkCallback = new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network network) { flushAsync(app); }
                    @Override public void onCapabilitiesChanged(Network network,
                            NetworkCapabilities caps) {
                        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
                            flushAsync(app);
                    }
                };
                cm.registerDefaultNetworkCallback(networkCallback);
                networkWatchOn = true;
            } catch (Exception ignored) {
                // Tanpa callback pun flush tetap dicoba saat aplikasi dibuka
                // (rearmAll) dan saat job baru masuk (kick tidak memblokir).
                networkWatchOn = false;
            }
        }
    }

    private static void flushAsync(Context app) {
        new Thread(() -> {
            try { flushOfflineQueue(app); } catch (Exception ignored) {}
        }).start();
    }

    // ---------- v1.7.0: kesehatan selector (A13: dua probe + kedaluwarsa) ----------

    static JSONObject selectorHealth(Context ctx) {
        return Store.json(ctx, "selector_health.json");
    }

    /**
     * Catat hasil probe selector satu slot. probe = "detect" (kolom chat
     * terdeteksi) atau "send" (tombol kirim terbukti). Sehat penuh butuh
     * kedua probe ok dan segar (Features.selectorHealthState); detect ok
     * saja = sebagian, bukan sehat (positif palsu A13). Transisi ke
     * RUSAK dari keadaan bukan-rusak memicu notifikasi sekali.
     * Format per slot: {at, ok, detail, detect:{at,ok,detail},
     * send:{at,ok,detail}, state}. ok lama dipertahankan untuk pembaca
     * lama tetapi hanya true bila sehat penuh.
     */
    static void recordSelectorProbe(Context ctx, int slot, String probe,
                                    boolean ok, String detail) {
        if (slot < 1 || slot > Store.SLOT_TOTAL) return;
        String kind = "send".equals(probe) ? "send" : "detect";
        boolean[] becameBroken = {false};
        Store.withLock(ctx, "selector_health.json", () -> {
            try {
                JSONObject all = selectorHealth(ctx);
                JSONObject slots = all.optJSONObject("slots");
                if (slots == null) slots = new JSONObject();
                JSONObject mine = slots.optJSONObject(String.valueOf(slot));
                if (mine == null) mine = new JSONObject();
                int prevState = selectorStateOf(mine, System.currentTimeMillis());
                long now = System.currentTimeMillis();
                JSONObject rec = new JSONObject();
                rec.put("at", now);
                rec.put("ok", ok);
                rec.put("detail", Features.capText(detail, Features.EVENT_DETAIL_MAX));
                mine.put(kind, rec);
                mine.put("at", now);
                mine.put("detail", Features.capText(detail, Features.EVENT_DETAIL_MAX));
                int state = selectorStateOf(mine, now);
                mine.put("state", state);
                mine.put("ok", state == Features.SELECTOR_HEALTHY);
                slots.put(String.valueOf(slot), mine);
                JSONObject out = new JSONObject();
                out.put("at", now);
                out.put("ok", state == Features.SELECTOR_HEALTHY);
                out.put("state", state);
                out.put("detail", Features.capText(detail, Features.EVENT_DETAIL_MAX));
                out.put("slot", slot);
                out.put("slots", slots);
                Store.putJson(ctx, "selector_health.json", out);
                becameBroken[0] = state == Features.SELECTOR_BROKEN
                        && prevState != Features.SELECTOR_BROKEN
                        && prevState != Features.SELECTOR_UNKNOWN;
            } catch (Exception ignored) {}
        });
        if (becameBroken[0]) {
            Scheduler.notifyTap(ctx,
                    Store.t(ctx, "Pemeriksaan halaman gagal", "Page check failed"),
                    Store.displayName(ctx, slot) + Store.t(ctx,
                            ": kolom chat/tombol kirim tidak terdeteksi. Buka Diagnostik untuk rinciannya.",
                            ": chat field/send button not detected. Open Diagnostics for details."),
                    "open_diagnostics");
        }
    }

    /** Bentuk lama = probe detect. Pemanggil baru: recordSelectorProbe. */
    static void recordSelectorHealth(Context ctx, int slot, boolean ok, String detail) {
        recordSelectorProbe(ctx, slot, "detect", ok, detail);
    }

    private static int probeState(JSONObject mine, String kind, long now) {
        JSONObject rec = mine == null ? null : mine.optJSONObject(kind);
        if (rec == null) {
            // Catatan format lama (sebelum dua probe): hanya detect yang
            // pernah dicatat; perlakukan sebagai detect, send tak dikenal.
            if ("detect".equals(kind) && mine != null && mine.has("ok")
                    && mine.optLong("at", 0) > 0)
                return mine.optBoolean("ok", false) ? 1 : 0;
            return -1;
        }
        return rec.optBoolean("ok", false) ? 1 : 0;
    }

    private static int selectorStateOf(JSONObject mine, long now) {
        if (mine == null) return Features.SELECTOR_UNKNOWN;
        // Umur = probe tertua yang ada: detect segar tidak menyegarkan
        // bukti send yang sudah basi.
        long at = mine.optLong("at", 0);
        JSONObject detect = mine.optJSONObject("detect");
        JSONObject send = mine.optJSONObject("send");
        if (detect != null && detect.optLong("at", 0) > 0)
            at = at == 0 ? detect.optLong("at", 0) : Math.min(at, detect.optLong("at", 0));
        if (send != null && send.optLong("at", 0) > 0)
            at = at == 0 ? send.optLong("at", 0) : Math.min(at, send.optLong("at", 0));
        long age = at > 0 ? now - at : Long.MAX_VALUE;
        return Features.selectorHealthState(probeState(mine, "detect", now),
                probeState(mine, "send", now), age);
    }

    /** Keadaan kesehatan selector satu slot sekarang (termasuk basi). */
    static int selectorHealthState(Context ctx, int slot) {
        JSONObject slots = selectorHealth(ctx).optJSONObject("slots");
        JSONObject mine = slots == null ? null : slots.optJSONObject(String.valueOf(slot));
        return selectorStateOf(mine, System.currentTimeMillis());
    }

    /** Label keadaan kesehatan selector untuk UI/diagnostik. */
    static String selectorHealthLabel(Context ctx, int slot) {
        switch (selectorHealthState(ctx, slot)) {
            case Features.SELECTOR_HEALTHY:
                return Store.t(ctx, "sehat", "healthy");
            case Features.SELECTOR_PARTIAL:
                return Store.t(ctx, "sebagian terperiksa", "partially checked");
            case Features.SELECTOR_BROKEN:
                return Store.t(ctx, "BERMASALAH", "FAILING");
            case Features.SELECTOR_STALE:
                return Store.t(ctx, "catatan basi, perlu diperiksa ulang",
                        "stale record, needs a re-check");
            default:
                return Store.t(ctx, "belum diperiksa", "not checked yet");
        }
    }
}
