package id.museku.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Orkestrator job berurutan (broadcast / talk / usage / ip / export / import).
 * Job diambil satu per satu dari antrean job_queue.json; job yang sedang
 * jalan dicerminkan ke job.json, progres ditulis ke job_status.json.
 */
public class BroadcastService extends Service {
    private volatile boolean running = false;
    private volatile int lastStartId = 0;
    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        Jobs.ensureNetworkWatch(this); // v1.7.0: antrean offline hidup lagi saat koneksi kembali
        // A12: startForeground SELALU dipanggil lebih dulu, juga bila drain
        // sudah berjalan — startForegroundService yang tidak dipenuhi dalam
        // batas waktu membuat Android membunuh proses.
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("job",
                    Store.t(this, "Progres pengiriman", "Sending progress"), NotificationManager.IMPORTANCE_LOW));
        Notification n = buildNotif(Store.t(this, "Menyiapkan…", "Preparing…"));
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(7002, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(7002, n);
        } catch (Exception e) {
            // Kegagalan tidak ditelan diam-diam: catat untuk Diagnostik.
            try {
                Store.write(this, "fgs_error.txt",
                        System.currentTimeMillis() + " startForeground gagal: " + e);
            } catch (Exception ignored) {}
        }
        synchronized (this) {
            if (running) return START_STICKY;
            running = true;
        }
        new Thread(this::drainQueue).start();
        // STICKY: bila proses mati di tengah job, sistem menyalakan lagi dan
        // drainQueue memulihkan job_running.json (ack per akun/langkah).
        return START_STICKY;
    }

    private Notification buildNotif(String text) {
        // v1.9.9: ketuk notifikasi proses membuka Talk, bukan halaman
        // akun; gerbang PIN tetap berlaku (tanpa from_app).
        Intent open = new Intent(this, TalkActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 8, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "job")
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle("MuseKu Pro")
                .setContentText(text).setContentIntent(pi).setOngoing(true).build();
    }
    private void updateNotif(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) try { nm.notify(7002, buildNotif(text)); } catch (Exception ignored) {}
    }

    /**
     * Kerjakan antrean sampai kosong; job yang masuk di tengah ikut dikerjakan.
     * A12 ack: job berjalan dicatat di job_running.json beserta hasil per
     * akun/langkah yang sudah selesai; berkas dihapus hanya sesudah job
     * tuntas. Proses mati -> job dipulihkan dan akun selesai dilewati,
     * bukan dikirim ulang.
     */
    private void drainQueue() {
        while (true) {
            JSONObject recovered = Store.json(this, "job_running.json");
            JSONObject job = recovered.optJSONObject("job");
            org.json.JSONArray doneResults = recovered.optJSONArray("results");
            if (job == null) {
                job = Store.dequeueJob(this);
                doneResults = null;
            }
            if (job == null) {
                synchronized (this) {
                    // Job bisa masuk persis saat antrean terlihat kosong.
                    if (Store.jobQueueSize(this) > 0
                            || Store.json(this, "job_running.json").optJSONObject("job") != null)
                        continue;
                    running = false;
                }
                break;
            }
            Store.putJson(this, "job.json", job);
            ackRunning(job, doneResults == null ? new JSONArray() : doneResults);
            try {
                runJob(job, doneResults);
            } finally {
                Store.file(this, "job_running.json").delete(); // ack tuntas
            }
        }
        stopForeground(true);
        stopSelf(lastStartId); // A12: hanya berhenti untuk start terakhir
    }

    private void ackRunning(JSONObject job, JSONArray results) {
        try {
            JSONObject o = new JSONObject();
            o.put("job", job);
            o.put("results", results);
            o.put("at", System.currentTimeMillis());
            Store.putJson(this, "job_running.json", o);
        } catch (Exception ignored) {}
    }

    /**
     * Isi variabel untuk satu akun tujuan: variabel dinamis waktu
     * ({hari}/{jam}/{kemarin} + alias Inggris) lalu template
     * ({nama}/{tanggal}/{grup}). Dinamis lebih dulu agar nama akun yang
     * kebetulan memuat pola variabel tidak ikut terisi. Keduanya mati
     * bila pengguna mematikan variabel template (A27). Nama di isi pesan
     * memakai nama asli (isi kiriman pengguna), bukan samaran privasi.
     */
    private String fillFor(String message, int slot) {
        if (!Store.templateVarsEnabled(this)) return message;
        long now = System.currentTimeMillis();
        String gid = Store.groupId(this, slot);
        return Features.fillAllVars(message, Store.slotName(this, slot),
                Features.formatStamp(now, Store.en(this)),
                gid.isEmpty() ? "" : Store.groupName(this, gid),
                now, Store.en(this), true);
    }

    /** Batas kirim harian per akun dari setting; 0 = tanpa batas. */
    private int sendLimitDay() {
        try {
            return Math.max(0, Integer.parseInt(
                    Store.setting(this, "send_limit_day", "0").trim()));
        } catch (Exception e) { return 0; }
    }

    /** Hasil "dilewati" bila kuota kirim harian akun tercapai; null bila boleh kirim. */
    private JSONObject quotaSkipResult(int slot) {
        int limit = sendLimitDay();
        int used = Store.sendsToday(this, slot);
        if (!Features.quotaReached(used, limit)) return null;
        JSONObject r = result(slot, false, Store.t(this,
                "dilewati: batas kirim harian tercapai (",
                "skipped: daily send limit reached (") + used + "/" + limit + ")", "");
        try { r.put("skipped", true); r.put("quota", true); } catch (Exception ignored) {}
        return r;
    }

    /**
     * Jeda anti-spam antar akun (broadcast/talk/rantai) dari setting
     * bc_delay_min/bc_delay_max detik. Progres menampilkan sisa jeda
     * apa adanya ("jeda n dtk") dan dihitung mundur tiap detik.
     */
    private void antiSpamDelay(String jobId, String mode, int done, int total,
                               JSONArray results, BcProgress progress, int progressIndex) {
        int min = 0, max = 0;
        try { min = Math.max(0, Integer.parseInt(Store.setting(this, "bc_delay_min", "0").trim())); }
        catch (Exception ignored) {}
        try { max = Math.max(0, Integer.parseInt(Store.setting(this, "bc_delay_max", "0").trim())); }
        catch (Exception ignored) {}
        long delayMs = Features.randomDelayMillis(min, max, Math.random());
        if (delayMs <= 0) return;
        long until = System.currentTimeMillis() + delayMs;
        while (true) {
            long leftMs = until - System.currentTimeMillis();
            if (leftMs <= 0) break;
            long leftSec = (leftMs + 999) / 1000;
            String label = Store.t(this, "jeda ", "delay ") + leftSec
                    + Store.t(this, " dtk", "s");
            updateNotif(label);
            writeStatus(jobId, mode, "running", done, total, results, label);
            if (progress != null && progressIndex >= 0)
                progress.set(progressIndex, "queued", label, false);
            try { Thread.sleep(Math.min(1000, leftMs)); }
            catch (InterruptedException e) { break; }
        }
    }

    /** Mode yang benar-benar mengirim pesan (kuota/jeda/offline berlaku). */
    private static boolean isSendMode(String mode) {
        return "broadcast".equals(mode) || "talk".equals(mode) || "chain".equals(mode);
    }

    /**
     * Hasil gagal karena offline, atau null bila hasil ini bukan kandidat
     * coba ulang: hanya kiriman yang belum terklik/belum tidak-pasti
     * (anti-dobel A11) dan koneksi memang tidak ada saat diperiksa.
     */
    private boolean offlineCandidate(JSONObject r) {
        return r != null && !r.optBoolean("ok", false)
                && !r.optBoolean("skipped", false)
                && !r.optBoolean("clicked", false)
                && !r.optBoolean("uncertain", false)
                && !Jobs.isOnline(this);
    }

    /** Detail jujur untuk akun yang gagal offline. */
    private String offlineDetail(int attemptsSoFar) {
        int max = Jobs.offlineRetryMax(this);
        if (max <= 0) return Store.t(this,
                "offline: tidak ada koneksi; coba ulang offline mati di pengaturan",
                "offline: no connection; offline retry is off in settings");
        if (attemptsSoFar + 1 > max) return Store.t(this,
                "offline: tidak ada koneksi; batas coba ulang offline tercapai (",
                "offline: no connection; offline retry limit reached (")
                + max + ")";
        return Store.t(this,
                "offline: tidak ada koneksi; disimpan ke antrean offline, dikirim ulang saat koneksi kembali",
                "offline: no connection; saved to the offline queue, resent when back online");
    }

    /**
     * Simpan entri coba ulang offline + beri tahu pengguna sekali.
     * attempts = jumlah kegagalan offline sampai sekarang (termasuk ini).
     */
    private void storeOfflineRetry(JSONObject entry, int attempts, String what) {
        int max = Jobs.offlineRetryMax(this);
        if (max <= 0 || attempts > max) {
            Scheduler.notifyTap(this,
                    Store.t(this, "Kiriman tertunda offline", "Send held offline"),
                    what + Store.t(this,
                            " tidak terkirim karena offline dan tidak diantre ulang (",
                            " was not sent while offline and was not re-queued (")
                            + (max <= 0
                                ? Store.t(this, "coba ulang offline mati", "offline retry is off")
                                : Store.t(this, "batas coba ulang tercapai", "retry limit reached"))
                            + ").",
                    "run_queue");
            return;
        }
        try {
            entry.put("attempts", attempts);
            entry.put("queuedAt", System.currentTimeMillis());
        } catch (Exception ignored) {}
        boolean stored = Jobs.enqueueOffline(this, entry);
        Scheduler.notifyTap(this,
                Store.t(this, "Kiriman tertunda offline", "Send held offline"),
                what + (stored
                        ? Store.t(this,
                                " disimpan ke antrean offline dan dikirim ulang saat koneksi kembali (percobaan ",
                                " was saved to the offline queue and will be resent when back online (attempt ")
                                + attempts + "/" + max + ")."
                        : Store.t(this,
                                " gagal disimpan ke antrean offline (antrean penuh).",
                                " could not be saved to the offline queue (queue full).")),
                "run_queue");
    }

    /** Entri antrean offline untuk job broadcast/talk (target = akun yang gagal saja). */
    private JSONObject offlineEntry(JSONObject job, String mode, String message,
                                    java.util.List<Integer> failedSlots, String lastError) {
        JSONObject e = new JSONObject();
        try {
            e.put("mode", mode);
            e.put("message", message);
            JSONArray arr = new JSONArray();
            for (int slot : failedSlots) arr.put(slot);
            e.put("targets", arr);
            JSONObject extra = new JSONObject();
            if (!job.optString("attach", "").isEmpty())
                extra.put("attach", job.optString("attach"));
            if (job.optBoolean("wantReply", false)) extra.put("wantReply", true);
            if (!job.optString("room", "").isEmpty())
                extra.put("room", job.optString("room"));
            // poll sengaja tidak dibawa: hasil polling job asal sudah
            // dihitung; coba ulang hanya mengirim pesannya.
            e.put("extra", extra);
            e.put("lastError", lastError == null ? "" : lastError);
            e.put("dedupKey", Features.jobDedupKey(mode, message, failedSlots,
                    extra.optString("attach", "") + "|" + extra.optString("room", "") + "|||"));
        } catch (Exception ignored) {}
        return e;
    }

    /** Hasil "dilewati" bila ambang sisa token melewati dan opsi lewati aktif; null bila jalan. */
    private JSONObject limitSkipResult(int slot) {
        if (!Store.slotLimitSkip(this, slot)) return null;
        if (Store.limitState(this, slot) != Features.LIMIT_OVER) return null;
        JSONObject u = Store.usage(this, slot);
        String detail = Store.t(this, "dilewati: sisa token terbaca ", "skipped: tokens left read as ")
                + u.optString("tokensLeft", "?")
                + Store.t(this, " di bawah ambang ", " below the limit ")
                + Features.formatTokens(Store.slotLimit(this, slot), Store.en(this))
                + " (" + Features.formatStamp(u.optLong("at", 0), Store.en(this)) + ")";
        JSONObject r = result(slot, false, detail, "");
        try { r.put("skipped", true); } catch (Exception ignored) {}
        return r;
    }

    /** v1.10.5: batal dari overlay halaman akun (mode andal). */
    private boolean jobCancelled(String jobId) {
        return Store.file(this, "job_cancel_"
                + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json").exists();
    }

    private void runJob(JSONObject job, JSONArray recovered) {
        String mode = job.optString("mode", "broadcast");
        if ("chain".equals(mode)) { runChain(job, recovered); return; }
        String message = job.optString("message", "");
        String jobId = job.optString("id", String.valueOf(System.currentTimeMillis()));
        String room = job.optString("room", "room1");
        String pollId = job.optString("poll", "");
        JSONArray targets = job.optJSONArray("targets");
        JSONArray results = recovered == null ? new JSONArray() : recovered;
        java.util.Set<Integer> alreadyDone = new java.util.HashSet<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r != null) alreadyDone.add(r.optInt("slot", -1));
        }
        // Progres per akun khusus broadcast: dibaca berkala BroadcastActivity.
        BcProgress progress = "broadcast".equals(mode) ? new BcProgress(job, targets) : null;
        if (progress != null) progress.write("running");
        writeStatus(jobId, mode, "running", 0, targets == null ? 0 : targets.length(), results, "");
        // v1.7.0: akun yang gagal murni karena offline dikumpulkan untuk
        // antrean offline; akun yang sudah terkirim tidak pernah diulang.
        java.util.List<Integer> offlineFailed = new java.util.ArrayList<>();
        int offlineAttempts = job.optInt("offline_attempts", 0);
        int sendsAttempted = 0;
        if (targets != null) {
            for (int i = 0; i < targets.length(); i++) {
                int slot = targets.optInt(i, -1);
                if (alreadyDone.contains(slot)) {
                    // Pulih sesudah proses mati: akun ini sudah selesai, jangan kirim ulang.
                    if (progress != null) {
                        JSONObject prev = null;
                        for (int k = 0; k < results.length(); k++) {
                            JSONObject r = results.optJSONObject(k);
                            if (r != null && r.optInt("slot", -1) == slot) prev = r;
                        }
                        if (prev != null) progress.set(i,
                                prev.optBoolean("skipped", false) ? "skipped"
                                        : prev.optBoolean("ok", false) ? "done" : "failed",
                                prev.optString("detail", ""), prev.optBoolean("skipped", false));
                    }
                    continue;
                }
                if (slot < 1 || slot > Store.SLOT_TOTAL) {
                    JSONObject bad = result(slot, false,
                            Store.t(this, "akun tidak valid", "invalid account"), "");
                    results.put(bad);
                    if (progress != null) progress.set(i, "failed", bad.optString("detail"), false);
                    continue;
                }
                updateNotif(Store.displayName(this, slot) + " (" + (i + 1) + "/" + targets.length() + ")");
                writeStatus(jobId, mode, "running", i, targets.length(), results, Store.displayName(this, slot));
                if (progress != null) progress.set(i, "sending", "", false);
                JSONObject skipped = null;
                if (isSendMode(mode) && jobCancelled(jobId)) {
                    skipped = result(slot, false, Store.t(this,
                            "dibatalkan pengguna", "cancelled by user"), "");
                    try { skipped.put("skipped", true); } catch (Exception ignored) {}
                }
                if (skipped == null && isSendMode(mode)) {
                    skipped = quotaSkipResult(slot);
                    if (skipped == null) skipped = limitSkipResult(slot);
                }
                JSONObject r;
                if (skipped != null) {
                    r = skipped;
                } else if (isSendMode(mode) && !Jobs.isOnline(this)) {
                    // Offline sebelum mulai: jangan bakar waktu membuka akun,
                    // langsung catat jujur + antre offline.
                    r = result(slot, false, offlineDetail(offlineAttempts), "");
                    offlineFailed.add(slot);
                } else {
                    if (isSendMode(mode) && sendsAttempted > 0)
                        antiSpamDelay(jobId, mode, i, targets.length(), results, progress, i);
                    if (progress != null) progress.set(i, "sending", "", false);
                    r = runOne(mode, fillFor(message, slot), jobId, slot, job, progress, i, targets.length());
                    if (isSendMode(mode)) {
                        sendsAttempted++;
                        // Kuota hanya dihitung sesudah kirim terverifikasi.
                        Store.recordSendIfCountable(this, slot, jobId + ":" + slot, r.optBoolean("ok", false), r.optBoolean("clicked", false), r.optBoolean("uncertain", false), r.optBoolean("skipped", false));
                        if (offlineCandidate(r)) {
                            offlineFailed.add(slot);
                            try { r.put("detail", offlineDetail(offlineAttempts)
                                    + " (" + r.optString("detail", "") + ")"); }
                            catch (Exception ignored) {}
                        }
                    }
                }
                results.put(r);
                ackRunning(job, results); // ack per akun sebelum lanjut
                if (progress != null) progress.set(i,
                        r.optBoolean("skipped", false) ? "skipped" // B6: state ketiga
                                : r.optBoolean("ok", false) ? "done" : "failed",
                        r.optString("detail", ""), r.optBoolean("skipped", false));
                if ("talk".equals(mode)) {
                    try {
                        JSONObject msg = new JSONObject();
                        msg.put("from", Store.displayName(this, slot));
                        msg.put("slot", slot);
                        msg.put("text", r.optBoolean("ok", false) && !r.optString("reply", "").isEmpty()
                                ? r.optString("reply") : r.optString("detail", Store.t(this, "gagal", "failed")));
                        msg.put("ok", r.optBoolean("ok", false));
                        if (r.optBoolean("skipped", false)) msg.put("skipped", true);
                        if (r.optBoolean("uncertain", false)) msg.put("uncertain", true);
                        msg.put("prompt", message);
                        msg.put("jobId", jobId); // A25: kunci kelompok per job
                        msg.put("at", System.currentTimeMillis());
                        Store.talkAppend(this, room, msg);
                        // v1.12.0 balasan akun untuk ruangan Bridge
                        // diposting kembali ke Supabase pengguna.
                        if (job.optBoolean("bridge", false)
                                && r.optBoolean("ok", false)
                                && !r.optString("reply", "").isEmpty()) {
                            Bridge.Result br = Bridge.postAs(this,
                                    Store.displayName(this, slot),
                                    r.optString("reply"),
                                    job.optLong("bridgeReplyTo", 0));
                            if (!br.error.isEmpty()) {
                                JSONObject note = new JSONObject();
                                note.put("from", "Bridge");
                                note.put("slot", 0);
                                note.put("text", Store.t(this,
                                        "Balasan gagal diposting ke Bridge: ",
                                        "Reply could not be posted to Bridge: ")
                                        + br.error);
                                note.put("at", System.currentTimeMillis());
                                Store.talkAppend(this, room, note);
                            }
                        }
                    } catch (Exception ignored) {}
                }
                writeStatus(jobId, mode, "running", i + 1, targets.length(), results, "");
            }
        }
        if ("talk".equals(mode) && !pollId.isEmpty()) finishPoll(pollId, room, results);
        if ("broadcast".equals(mode)) {
            try {
                int okCount = 0, skippedCount = 0, failedCount = 0;
                for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null) continue;
                    if (r.optBoolean("skipped", false)) skippedCount++;
                    else if (r.optBoolean("ok", false)) okCount++;
                    else failedCount++;
                }
                JSONObject entry = new JSONObject();
                entry.put("at", System.currentTimeMillis());
                entry.put("message", message);
                entry.put("ok", okCount);
                entry.put("skipped", skippedCount);
                entry.put("failed", failedCount);
                entry.put("total", results.length());
                entry.put("results", results);
                entry.put("jobId", jobId);
                if (progress != null) {
                    entry.put("startedAt", progress.startedAt);
                    entry.put("finishedAt", System.currentTimeMillis());
                    entry.put("durationMs", Math.max(0, System.currentTimeMillis() - progress.startedAt));
                }
                if (job.optBoolean("wantReply", false)) entry.put("wantReply", true);
                if (!job.optString("attach", "").isEmpty()) entry.put("attach", job.optString("attach"));
                Store.bcHistoryAdd(this, entry);
            } catch (Exception ignored) {}
        }
        if (progress != null) progress.finish();
        String doneNote = "";
        if (!offlineFailed.isEmpty()) {
            doneNote = offlineDetail(offlineAttempts);
            storeOfflineRetry(offlineEntry(job, mode, message, offlineFailed, doneNote),
                    offlineAttempts + 1,
                    Store.t(this, "Pesan ke ", "Message to ") + offlineFailed.size()
                            + Store.t(this, " akun", offlineFailed.size() == 1 ? " account" : " accounts"));
        }
        // v1.11.0 Auto-Relay + Agent Bridge webhook sesudah job selesai.
        try { maybeRelay(job, mode, room, results); } catch (Exception ignored) {}
        try {
            if (("talk".equals(mode) || "broadcast".equals(mode))
                    && Extras.webhookEnabled(this)) {
                StringBuilder wb = new StringBuilder();
                for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null || !r.optBoolean("ok", false)) continue;
                    String reply = r.optString("reply", "");
                    if (reply.isEmpty()) continue;
                    wb.append(Store.displayName(this, r.optInt("slot"))).append(": ")
                      .append(reply).append("\n\n");
                }
                if (wb.length() > 0)
                    Extras.webhookSend(this, mode,
                            "talk".equals(mode) ? "Muse Talk" : "Broadcast",
                            wb.toString().trim());
            }
        } catch (Exception ignored) {}
        Store.file(this, "job_cancel_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json").delete();
        writeStatus(jobId, mode, "done", targets == null ? 0 : targets.length(),
                targets == null ? 0 : targets.length(), results, doneNote);
    }

    /**
     * v1.11.0 Auto-Relay: balasan Talk yang menyebut @NamaAkun lain
     * diteruskan sebagai pesan baru ke akun itu, berantai sampai batas
     * putaran. Kuota harian + saklar berhenti per ruangan dihormati;
     * label relay tertulis di riwayat agar tidak menyamar jadi user.
     */
    private void maybeRelay(JSONObject job, String mode, String room,
                            JSONArray results) {
        if (!"talk".equals(mode)) return;
        if (!"1".equals(Store.setting(this, "relay_" + room, "0"))) return;
        int round = job.optInt("relayRound", 0);
        int max = 3;
        try { max = Math.max(1, Math.min(10,
                Integer.parseInt(Store.setting(this, "relay_max", "3")))); }
        catch (Exception ignored) {}
        boolean stopped = "1".equals(Store.setting(this, "relay_stop_" + room, "0"));
        int dailyLimit = 0;
        try { dailyLimit = Math.max(0,
                Integer.parseInt(Store.setting(this, "send_limit_day", "0"))); }
        catch (Exception ignored) {}
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 1; i <= Store.SLOT_TOTAL; i++)
            names.add(Store.slotUsed(this, i) ? Store.slotName(this, i) : "");
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null || !r.optBoolean("ok", false)) continue;
            int from = r.optInt("slot", 0);
            String reply = r.optString("reply", "");
            if (from < 1 || reply.isEmpty()) continue;
            for (int target : Features.relayMentionSlots(reply, names, from)) {
                if (!Store.slotUsed(this, target)) continue;
                if (!Features.relayAllowed(round, max,
                        Store.sendsToday(this, target), dailyLimit, stopped)) {
                    JSONObject note = new JSONObject();
                    try {
                        note.put("from", "Auto-Relay");
                        note.put("slot", 0);
                        note.put("text", Store.t(this,
                                "Relay ke ", "Relay to ")
                                + Store.displayName(this, target)
                                + Store.t(this,
                                " berhenti: batas putaran/kuota harian tercapai atau relay dihentikan.",
                                " stopped: round/daily limit reached or relay stopped."));
                        note.put("at", System.currentTimeMillis());
                        Store.talkAppend(this, room, note);
                    } catch (Exception ignored) {}
                    continue;
                }
                String relayMsg = "[Relay dari " + Store.displayName(this, from)
                        + ", putaran " + (round + 1) + "/" + max + "] " + reply;
                JSONObject extra = new JSONObject();
                try {
                    extra.put("room", room);
                    extra.put("relayRound", round + 1);
                    if (job.optBoolean("bridge", false)) {
                        extra.put("bridge", true);
                        extra.put("bridgeReplyTo", job.optLong("bridgeReplyTo", 0));
                    }
                } catch (Exception ignored) {}
                String id = Jobs.start(this, "talk", relayMsg,
                        java.util.Collections.singletonList(target), extra);
                JSONObject note = new JSONObject();
                try {
                    note.put("from", "Auto-Relay");
                    note.put("slot", 0);
                    note.put("text", id == null
                            ? Store.t(this, "Relay ke ", "Relay to ")
                                    + Store.displayName(this, target)
                                    + Store.t(this, " gagal masuk antrean.",
                                            " could not be queued.")
                            : Store.t(this, "Meneruskan sebutan ", "Forwarding mention from ")
                                    + Store.displayName(this, from) + " → "
                                    + Store.displayName(this, target)
                                    + " (" + (round + 1) + "/" + max + ")");
                    note.put("at", System.currentTimeMillis());
                    Store.talkAppend(this, room, note);
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * Rantai prompt: langkah berurutan ke tiap akun terpilih; balasan tiap
     * langkah ditunggu (mode talk di slot) sebelum langkah berikutnya.
     * Status per langkah disimpan di chains.json; bisa dibatalkan di tengah.
     */
    /** A10: simpan rantai tanpa menimpa flag batal yang ditulis pengguna. */
    private void saveChain(JSONObject chain) {
        String id = chain.optString("id", "");
        if (!id.isEmpty() && Store.chainCancelled(this, id)) {
            try {
                chain.put("cancel", true);
                if ("running".equals(chain.optString("state", "")))
                    chain.put("state", "cancelled");
            } catch (Exception ignored) {}
        }
        Store.chainSave(this, chain);
    }

    private void runChain(JSONObject job, JSONArray recovered) {
        String jobId = job.optString("id", String.valueOf(System.currentTimeMillis()));
        String chainId = job.optString("chain", jobId);
        JSONArray steps = job.optJSONArray("steps");
        JSONArray targets = job.optJSONArray("targets");
        int stepCount = steps == null ? 0 : steps.length();
        int targetCount = targets == null ? 0 : targets.length();
        int total = stepCount * targetCount;
        JSONArray results = recovered == null ? new JSONArray() : recovered;
        java.util.Set<String> chainDone = new java.util.HashSet<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r != null) chainDone.add(r.optInt("step", 0) + ":" + r.optInt("slot", -1));
        }
        JSONObject chain = Store.chainById(this, chainId);
        if (chain == null) chain = new JSONObject();
        try {
            chain.put("id", chainId);
            chain.put("state", "running");
            chain.put("steps", steps);
            chain.put("targets", targets);
            if (chain.optLong("at", 0) == 0) chain.put("at", System.currentTimeMillis());
        } catch (Exception ignored) {}
        saveChain(chain);
        writeStatus(jobId, "chain", "running", 0, total, results, "");
        int done = 0;
        int sendsAttempted = 0;
        int offlineAttempts = job.optInt("offline_attempts", 0);
        // Langkah yang gagal murni offline per akun, untuk antrean offline.
        java.util.Map<Integer, java.util.List<String>> offlineSteps =
                new java.util.LinkedHashMap<>();
        boolean cancelled = Store.chainCancelled(this, chainId);
        for (int si = 0; si < stepCount && !cancelled; si++) {
            String stepText = steps.optString(si, "");
            for (int ti = 0; ti < targetCount; ti++) {
                if (Store.chainCancelled(this, chainId)) { cancelled = true; break; }
                int slot = targets.optInt(ti, -1);
                if (slot < 1 || slot > Store.SLOT_TOTAL) { done++; continue; }
                if (chainDone.contains((si + 1) + ":" + slot)) { done++; continue; }
                String label = Store.t(this, "Langkah ", "Step ") + (si + 1) + "/" + stepCount
                        + " · " + Store.displayName(this, slot);
                updateNotif(label);
                writeStatus(jobId, "chain", "running", done, total, results, label);
                JSONObject skipped = jobCancelled(jobId)
                        ? result(slot, false, Store.t(this,
                                "dibatalkan pengguna", "cancelled by user"), "") : null;
                if (skipped != null) {
                    try { skipped.put("skipped", true); } catch (Exception ignored) {}
                }
                if (skipped == null) skipped = quotaSkipResult(slot);
                if (skipped == null) skipped = limitSkipResult(slot);
                JSONObject r;
                if (skipped != null) {
                    r = skipped;
                } else if (!Jobs.isOnline(this)) {
                    r = result(slot, false, offlineDetail(offlineAttempts), "");
                    offlineSteps.computeIfAbsent(slot, k -> new java.util.ArrayList<>())
                            .add(stepText);
                } else {
                    if (sendsAttempted > 0)
                        antiSpamDelay(jobId, "chain", done, total, results, null, -1);
                    updateNotif(label);
                    r = runOne("talk", fillFor(stepText, slot), jobId + "-s" + si + "-" + slot, slot, job, null, done, total);
                    sendsAttempted++;
                    Store.recordSendIfCountable(this, slot, jobId + ":" + slot, r.optBoolean("ok", false), r.optBoolean("clicked", false), r.optBoolean("uncertain", false), r.optBoolean("skipped", false));
                    if (offlineCandidate(r)) {
                        offlineSteps.computeIfAbsent(slot, k -> new java.util.ArrayList<>())
                                .add(stepText);
                        try { r.put("detail", offlineDetail(offlineAttempts)
                                + " (" + r.optString("detail", "") + ")"); }
                        catch (Exception ignored) {}
                    }
                }
                try {
                    r.put("step", si + 1);
                    r.put("prompt", stepText);
                } catch (Exception ignored) {}
                results.put(r);
                ackRunning(job, results);
                done++;
                try {
                    chain.put("currentStep", si + 1);
                    chain.put("done", done);
                    chain.put("total", total);
                    chain.put("results", results);
                } catch (Exception ignored) {}
                saveChain(chain);
                writeStatus(jobId, "chain", "running", done, total, results, "");
            }
        }
        try {
            chain.put("state", cancelled ? "cancelled" : "done");
            chain.put("done", done);
            chain.put("total", total);
            chain.put("results", results);
            chain.put("finishedAt", System.currentTimeMillis());
        } catch (Exception ignored) {}
        saveChain(chain);
        String chainNote = cancelled ? Store.t(this, "dibatalkan", "cancelled") : "";
        if (!cancelled && !offlineSteps.isEmpty()) {
            // Coba ulang per akun hanya langkah yang gagal offline;
            // langkah yang sudah terkirim tidak diulang. Id rantai baru
            // agar catatan rantai asal tidak tertimpa.
            chainNote = offlineDetail(offlineAttempts);
            for (java.util.Map.Entry<Integer, java.util.List<String>> en
                    : offlineSteps.entrySet()) {
                try {
                    JSONArray stepArr = new JSONArray();
                    for (String st : en.getValue()) stepArr.put(st);
                    JSONObject extra = new JSONObject();
                    extra.put("chain", chainId + "-retry" + (offlineAttempts + 1)
                            + "-" + en.getKey());
                    extra.put("steps", stepArr);
                    JSONObject entry = new JSONObject();
                    entry.put("mode", "chain");
                    entry.put("message", en.getValue().isEmpty() ? "" : en.getValue().get(0));
                    JSONArray arr = new JSONArray();
                    arr.put(en.getKey());
                    entry.put("targets", arr);
                    entry.put("extra", extra);
                    entry.put("lastError", chainNote);
                    entry.put("dedupKey", Features.jobDedupKey("chain",
                            entry.optString("message", ""),
                            java.util.Collections.singletonList(en.getKey()),
                            "|||" + extra.optString("chain", "") + "|"
                                    + stepArr.toString().hashCode()));
                    storeOfflineRetry(entry, offlineAttempts + 1,
                            Store.t(this, "Rantai ke ", "Chain to ")
                                    + Store.displayName(this, en.getKey()));
                } catch (Exception ignored) {}
            }
        }
        Store.file(this, "job_cancel_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json").delete();
        writeStatus(jobId, "chain", "done", done, total, results, chainNote);
    }

    /** Kumpulkan suara polling dari balasan; yang tak terbaca ditandai jujur di hasil. */
    private void finishPoll(String pollId, String room, JSONArray results) {
        try {
            JSONObject poll = Store.pollById(this, pollId);
            if (poll == null) return;
            JSONArray options = poll.optJSONArray("options");
            int n = options == null ? 0 : options.length();
            java.util.List<Integer> votes = new java.util.ArrayList<>();
            StringBuilder detail = new StringBuilder();
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.optJSONObject(i);
                if (r == null) continue;
                int v = r.optBoolean("ok", false) ? Features.parseVote(r.optString("reply", ""), n) : -1;
                if (v >= 0) votes.add(v);
                detail.append("\n• ").append(r.optString("name")).append(": ")
                        .append(v >= 0 ? options.optString(v) : Store.t(this, "jawaban tidak terbaca", "answer unreadable"));
            }
            int[] tally = Features.tallyVotes(votes, n);
            JSONArray tallyArr = new JSONArray();
            StringBuilder summary = new StringBuilder();
            summary.append(Store.t(this, "Hasil pemungutan suara: ", "Poll results: ")).append(poll.optString("question"));
            for (int i = 0; i < n; i++) {
                tallyArr.put(tally[i]);
                summary.append("\n").append(i + 1).append(". ").append(options.optString(i))
                        .append(" — ").append(tally[i]).append(Store.t(this, " suara", tally[i] == 1 ? " vote" : " votes"));
            }
            summary.append(detail);
            poll.put("tally", tallyArr);
            poll.put("doneAt", System.currentTimeMillis());
            Store.pollSave(this, poll);
            JSONObject msg = new JSONObject();
            msg.put("from", Store.t(this, "Hasil polling", "Poll results"));
            msg.put("slot", 0);
            msg.put("text", summary.toString());
            msg.put("ok", true);
            msg.put("poll", pollId);
            msg.put("at", System.currentTimeMillis());
            Store.talkAppend(this, room, msg);
        } catch (Exception ignored) {}
    }

    private JSONObject runOne(String mode, String message, String jobId, int slot, JSONObject job,
                              BcProgress progress, int progressIndex, int progressTotal) {
        Store.file(this, "job_result_" + slot + ".json").delete();
        Intent intent = new Intent(this, Store.accClass(slot));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra("job_mode", mode);
        intent.putExtra("job_message", message);
        intent.putExtra("job_id", jobId);
        // v1.10.5 mode kirim andal/latar + progres overlay n/total.
        String sendMode = Store.sendMode(this);
        boolean reliable = Features.reliableForeground(mode, sendMode);
        intent.putExtra("job_send_mode", sendMode);
        intent.putExtra("job_index", Math.max(0, progressIndex));
        intent.putExtra("job_total", Math.max(1, progressTotal));
        intent.putExtra("job_origin", "talk".equals(mode) ? "talk" : "broadcast");
        intent.putExtra("job_cancel_id", job == null ? jobId : job.optString("id", jobId));
        if (job != null) {
            if (!job.optString("attach", "").isEmpty())
                intent.putExtra("job_attach", job.optString("attach"));
            if (job.optBoolean("wantReply", false)) intent.putExtra("job_want_reply", true);
        }
        // v1.9.9 dispatch latar: slot hangat menerima job lewat
        // broadcast berkas dan bekerja tanpa halaman akun dibuka ke
        // depan (pengguna tetap di Talk). Payload di berkas dispatch,
        // broadcast hanya sinyal slot+id. Ack tak datang = slot
        // ternyata mati -> fallback membuka Activity, yang langsung
        // kembali ke Talk pada resume pertama (slot dingin).
        boolean acked = false;
        // Mode andal: halaman akun SELALU dibawa ke depan selama job
        // kirim (balasan dibaca dari halaman ter-render). Mode latar
        // mempertahankan dispatch broadcast slot hangat v1.9.9.
        if (!reliable && Store.isWarm(this, slot)) {
            try {
                JSONObject d = new JSONObject();
                d.put("job", jobId); d.put("mode", mode); d.put("message", message);
                d.put("attach", job == null ? "" : job.optString("attach", ""));
                d.put("wantReply", job != null && job.optBoolean("wantReply", false));
                d.put("sendMode", sendMode);
                d.put("index", Math.max(0, progressIndex));
                d.put("total", Math.max(1, progressTotal));
                d.put("at", System.currentTimeMillis());
                Store.putJson(this, "job_dispatch_" + slot + ".json", d);
                Intent sig = new Intent(BaseAccountActivity.ACTION_JOB);
                sig.setPackage(getPackageName());
                sig.putExtra("slot", slot);
                sig.putExtra("job_id", jobId);
                sendBroadcast(sig);
            } catch (Exception ignored) {}
            long waitStart = System.currentTimeMillis();
            while (Features.dispatchRoute(true, acked,
                    System.currentTimeMillis() - waitStart) == Features.ROUTE_WAIT_ACK) {
                JSONObject st = Store.json(this, "job_stage_" + slot + ".json");
                if (jobId.equals(st.optString("job", ""))) { acked = true; break; }
                JSONObject r0 = Store.json(this, "job_result_" + slot + ".json");
                if (jobId.equals(r0.optString("job", ""))) { acked = true; break; }
                try { Thread.sleep(200); } catch (InterruptedException e) { break; }
            }
        }
        if (!acked) {
            try { startActivity(intent); } catch (Exception e) {
                return result(slot, false, Store.t(this, "gagal membuka akun: ", "could not open account: ") + e.getMessage(), "");
            }
        }
        long budget = "talk".equals(mode) ? 260_000 : "usage".equals(mode) ? 90_000
                : ("export".equals(mode) || "import".equals(mode)) ? 30_000
                : (job != null && job.optBoolean("wantReply", false)) ? 260_000 : 140_000;
        long deadline = System.currentTimeMillis() + budget;
        // v1.9.8 ack dispatch: stage job ini harus muncul <=8 dtk;
        // tidak muncul = startActivity gagal senyap (OEM/BAL) ->
        // relaunch sekali, lalu gagal jujur (bukan menunggu 260 dtk).
        long ackDeadline = System.currentTimeMillis() + 8_000;
        boolean relaunched = false;
        while (System.currentTimeMillis() < deadline) {
            if (!acked) {
                JSONObject st = Store.json(this, "job_stage_" + slot + ".json");
                if (jobId.equals(st.optString("job", ""))) acked = true;
                else if (System.currentTimeMillis() > ackDeadline) {
                    if (!relaunched) {
                        relaunched = true;
                        ackDeadline = System.currentTimeMillis() + 8_000;
                        try { startActivity(intent); } catch (Exception ignored) {}
                    } else {
                        return result(slot, false, Store.t(this,
                                "akun tidak merespons (halaman akun tidak terbuka)",
                                "account did not respond (account page did not open)"), "");
                    }
                }
            }
            JSONObject r = Store.json(this, "job_result_" + slot + ".json");
            if (jobId.equals(r.optString("job", ""))) {
                JSONObject out = result(slot, r.optBoolean("ok", false), r.optString("detail", ""), r.optString("reply", ""));
                // A11: flag clicked/uncertain dibawa ke hasil agar retry minta konfirmasi.
                try {
                    out.put("clicked", r.optBoolean("clicked", false));
                    out.put("uncertain", r.optBoolean("uncertain", false));
                } catch (Exception ignored) {}
                return out;
            }
            // Tahap slot "menunggu-balasan" (sesudah kirim terverifikasi) ->
            // status per akun naik dari mengirim ke menunggu balasan.
            if (progress != null) {
                JSONObject stage = Store.json(this, "job_stage_" + slot + ".json");
                if (jobId.equals(stage.optString("job", ""))
                        && "menunggu-balasan".equals(stage.optString("stage", "")))
                    progress.setWaiting(progressIndex);
            }
            try { Thread.sleep(800); } catch (InterruptedException e) { break; }
        }
        JSONObject stage = Store.json(this, "job_stage_" + slot + ".json");
        boolean clicked = jobId.equals(stage.optString("job", "")) && stage.optBoolean("clicked", false);
        JSONObject out = result(slot, false, clicked
                ? Store.t(this, "waktu habis sesudah kirim, tidak diulang agar tidak dobel", "timed out after sending, not retried to avoid duplicates")
                : Store.t(this, "akun tidak merespons", "account did not respond"), "");
        try { out.put("clicked", clicked); out.put("uncertain", clicked); }
        catch (Exception ignored) {}
        return out;
    }

    private JSONObject result(int slot, boolean ok, String detail, String reply) {
        JSONObject r = new JSONObject();
        try {
            r.put("slot", slot); r.put("name", Store.displayName(this, slot));
            r.put("ok", ok); r.put("detail", detail); r.put("reply", reply);
        } catch (Exception ignored) {}
        return r;
    }
    /**
     * Progres broadcast per akun -> bc_progress.json:
     * {id, mode, state: running|done, message, attach, wantReply, queuedAt,
     *  startedAt, finishedAt, durationMs, total, ok, failed,
     *  accounts:[{slot, name, state: queued|sending|waiting|done|failed,
     *             detail, skipped, at}]}
     * BroadcastActivity membaca berkas ini berkala; antrean job tidak berubah.
     */
    private final class BcProgress {
        final String jobId;
        final String message;
        final String attach;
        final boolean wantReply;
        final long queuedAt;
        final long startedAt = System.currentTimeMillis();
        final JSONArray accounts = new JSONArray();

        BcProgress(JSONObject job, JSONArray targets) {
            jobId = job.optString("id", String.valueOf(startedAt));
            message = job.optString("message", "");
            attach = job.optString("attach", "");
            wantReply = job.optBoolean("wantReply", false);
            // Seed "mengantre" dari BroadcastActivity (id sama) membawa queuedAt.
            JSONObject prev = Store.json(BroadcastService.this, "bc_progress.json");
            queuedAt = jobId.equals(prev.optString("id", "")) ? prev.optLong("queuedAt", 0) : 0;
            if (targets != null) for (int i = 0; i < targets.length(); i++) {
                int slot = targets.optInt(i, -1);
                JSONObject a = new JSONObject();
                try {
                    a.put("slot", slot);
                    a.put("name", Store.displayName(BroadcastService.this, slot));
                    a.put("state", "queued");
                    a.put("detail", "");
                    a.put("at", startedAt);
                } catch (Exception ignored) {}
                accounts.put(a);
            }
        }
        void set(int index, String state, String detail, boolean skipped) {
            JSONObject a = accounts.optJSONObject(index);
            if (a == null) return;
            try {
                a.put("state", state);
                a.put("detail", detail == null ? "" : detail);
                if (skipped) a.put("skipped", true);
                a.put("at", System.currentTimeMillis());
            } catch (Exception ignored) {}
            write("running");
        }
        /** Naik ke menunggu balasan sekali saja (tanpa menulis berkas berulang). */
        void setWaiting(int index) {
            JSONObject a = accounts.optJSONObject(index);
            if (a == null || !"sending".equals(a.optString("state", ""))) return;
            set(index, "waiting", "", false);
        }
        void finish() { write("done"); }
        void write(String state) {
            try {
                int ok = 0, failed = 0, skipped = 0;
                for (int i = 0; i < accounts.length(); i++) {
                    JSONObject a = accounts.optJSONObject(i);
                    if (a == null) continue;
                    if ("done".equals(a.optString("state", ""))) ok++;
                    else if ("skipped".equals(a.optString("state", ""))) skipped++;
                    else if ("failed".equals(a.optString("state", ""))) failed++;
                }
                long now = System.currentTimeMillis();
                JSONObject o = new JSONObject();
                o.put("id", jobId); o.put("mode", "broadcast"); o.put("state", state);
                o.put("message", message);
                if (!attach.isEmpty()) o.put("attach", attach);
                if (wantReply) o.put("wantReply", true);
                if (queuedAt > 0) o.put("queuedAt", queuedAt);
                o.put("startedAt", startedAt);
                if ("done".equals(state)) {
                    o.put("finishedAt", now);
                    o.put("durationMs", Math.max(0, now - startedAt));
                }
                o.put("total", accounts.length()); o.put("ok", ok); o.put("failed", failed);
                o.put("skipped", skipped);
                o.put("accounts", accounts); o.put("at", now);
                Store.putJson(BroadcastService.this, "bc_progress.json", o);
                // A26: progres per jobId, seed/job lain tidak menimpa yang ditunggu layar.
                Store.putJson(BroadcastService.this,
                        "bc_progress_" + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json", o);
            } catch (Exception ignored) {}
        }
    }

    private void writeStatus(String id, String mode, String state, int done, int total, JSONArray results, String current) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", id); o.put("mode", mode); o.put("state", state);
            o.put("done", done); o.put("total", total); o.put("current", current);
            o.put("results", results); o.put("at", System.currentTimeMillis());
            Store.putJson(this, "job_status.json", o);
        } catch (Exception ignored) {}
    }
}
