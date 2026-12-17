package id.museku.pro;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Alarm jadwal broadcast + backup otomatis. Exact alarm bila diizinkan, selain itu inexact (jujur di UI). */
public final class Scheduler {
    private Scheduler() {}
    public static final String ACTION_BC = "id.museku.pro.SCHEDULED_BROADCAST";
    public static final String ACTION_BACKUP = "id.museku.pro.AUTO_BACKUP";
    public static final String ACTION_DAILY = "id.museku.pro.DAILY_SUMMARY";

    public static boolean exactAllowed(Context c) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }
    private static PendingIntent pending(Context c, String action, String id, int req) {
        Intent i = new Intent(c, ScheduleReceiver.class).setAction(action).putExtra("id", id);
        return PendingIntent.getBroadcast(c, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    /** Kode lama 14-bit (tabrakan) — hanya untuk membatalkan alarm lama. */
    private static int legacyReqCode(String id) { return 10000 + (id.hashCode() & 0x3FFF); }
    /**
     * RequestCode unik persisten per jadwal (A7): dialokasikan sekali dari
     * penghitung di settings, tidak berubah antar-reboot/proses.
     */
    private static int reqCode(Context c, String id) {
        String key = "sched_req_" + id;
        String existing = Store.setting(c, key, "");
        if (!existing.isEmpty()) {
            try { return Integer.parseInt(existing); } catch (Exception ignored) {}
        }
        int[] allocated = {0};
        Store.withLock(c, "settings.json", () -> {
            String again = Store.setting(c, key, "");
            if (!again.isEmpty()) {
                try { allocated[0] = Integer.parseInt(again); return; }
                catch (Exception ignored) {}
            }
            int counter = 20000;
            try { counter = Integer.parseInt(Store.setting(c, "sched_req_counter", "20000")); }
            catch (Exception ignored) {}
            allocated[0] = counter;
            Store.setSetting(c, "sched_req_counter", String.valueOf(counter + 1));
            Store.setSetting(c, key, String.valueOf(counter));
        });
        return allocated[0];
    }

    /** Hari terpilih jadwal mingguan: days[0]=Senin..days[6]=Minggu; kosong = semua false. */
    static boolean[] weeklyDays(JSONObject sch) {
        boolean[] days = new boolean[7];
        JSONArray arr = sch == null ? null : sch.optJSONArray("days");
        if (arr != null) for (int i = 0; i < 7 && i < arr.length(); i++) days[i] = arr.optBoolean(i, false);
        return days;
    }

    /**
     * Jadwalkan satu broadcast; kembalikan waktu tembak berikutnya.
     * Mingguan ("weekly":true + "days":[bool x7 Senin dulu]) memakai
     * Features.nextWeeklyFireMillis; jadwal lama tanpa field weekly tetap
     * sekali/harian seperti sebelumnya.
     */
    public static long scheduleBroadcast(Context c, JSONObject sch) {
        long now = System.currentTimeMillis();
        long at = sch.optBoolean("weekly", false)
                ? Features.nextWeeklyFireMillis(now, sch.optInt("hour", 8), sch.optInt("minute", 0), weeklyDays(sch))
                : Features.nextFireMillis(now, sch.optInt("hour", 8), sch.optInt("minute", 0));
        try {
            sch.put("nextAt", at);
            sch.remove("missedNotifiedFor");
        } catch (Exception ignored) {}
        Store.scheduleSave(c, sch);
        // Batalkan alarm format lama agar tidak tembak dobel.
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pending(c, ACTION_BC, sch.optString("id"),
                legacyReqCode(sch.optString("id"))));
        arm(c, ACTION_BC, sch.optString("id"), at);
        return at;
    }
    public static void cancelBroadcast(Context c, String id) {
        cancelScheduleAlarm(c, id);
        Store.scheduleDelete(c, id);
    }
    /** Batalkan alarm satu jadwal TANPA menghapus catatannya. */
    public static void cancelScheduleAlarm(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(pending(c, ACTION_BC, id, reqCode(c, id)));
            am.cancel(pending(c, ACTION_BC, id, legacyReqCode(id)));
        }
    }
    /**
     * A3: sesudah impor pengaturan, batalkan alarm semua jadwal lama
     * (yang hilang/berubah/nonaktif tidak menembak lagi), lalu pasang
     * ulang semua alarm dari keadaan baru — jadwal hasil impor langsung
     * aktif tanpa menunggu boot/buka aplikasi berikutnya. Dipanggil
     * Store.importSettingsDetailed; pemanggil impor lain wajib memakai
     * ini juga.
     */
    public static void rearmAfterImport(Context c, List<String> oldScheduleIds) {
        if (oldScheduleIds != null)
            for (String id : oldScheduleIds) cancelScheduleAlarm(c, id);
        rearmAll(c);
    }
    /**
     * Jadwal backup berikutnya (A6): dari backup sukses terakhir + periode,
     * atau percobaan terakhir + backoff kegagalan — mana yang lebih akhir.
     * Tidak pernah berputar tiap 60 detik sesudah gagal.
     */
    public static void scheduleBackup(Context c) {
        String interval = Store.setting(c, "backup_interval", "off");
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(c, ACTION_BACKUP, "backup", 9999);
        am.cancel(pi);
        if ("off".equals(interval)) {
            Store.setSetting(c, "backup_next_at", "0");
            return;
        }
        long period = "weekly".equals(interval) ? 7L * 24 * 3600_000 : 24L * 3600_000;
        long lastSuccess = parseLong(Store.setting(c, "backup_last_at", "0"));
        long lastAttempt = parseLong(Store.setting(c, "backup_last_attempt_at", "0"));
        int fails = 0;
        try { fails = Integer.parseInt(Store.setting(c, "backup_fail_count", "0")); }
        catch (Exception ignored) {}
        long now = System.currentTimeMillis();
        long at = Math.max(lastSuccess + period,
                lastAttempt + Features.backupBackoffMillis(fails));
        if (lastSuccess == 0 && lastAttempt == 0) at = now + 60_000;
        else if (at <= now) at = now + 60_000; // sudah jatuh tempo: sekali, lalu attempt tercatat
        arm(c, ACTION_BACKUP, "backup", at);
        Store.setSetting(c, "backup_next_at", String.valueOf(at));
    }
    private static long parseLong(String v) {
        try { return Long.parseLong(v); } catch (Exception e) { return 0; }
    }
    private static void arm(Context c, String action, String id, long at) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(c, action, id, ACTION_BACKUP.equals(action) ? 9999 : reqCode(c, id));
        try {
            if (exactAllowed(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Exception e) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); } catch (Exception ignored) {}
        }
    }
    /**
     * Pasang (atau batalkan) alarm ringkasan harian dari setting
     * daily_summary_on/hour/minute. Dipanggil UI saat saklar/jam berubah,
     * dari rearmAll (boot/buka aplikasi), dan sesudah ringkasan bunyi
     * agar tembakan berikutnya selalu terpasang. Mati = alarm dibatalkan.
     */
    public static void scheduleDailySummary(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (!"1".equals(Store.setting(c, "daily_summary_on", "0"))) {
            am.cancel(pending(c, ACTION_DAILY, "daily_summary", reqCode(c, "daily_summary")));
            Store.setSetting(c, "daily_summary_next_at", "0");
            return;
        }
        int hour = 7, minute = 0;
        try { hour = Integer.parseInt(Store.setting(c, "daily_summary_hour", "7").trim()); }
        catch (Exception ignored) {}
        try { minute = Integer.parseInt(Store.setting(c, "daily_summary_minute", "0").trim()); }
        catch (Exception ignored) {}
        long at = Features.nextFireMillis(System.currentTimeMillis(), hour, minute);
        arm(c, ACTION_DAILY, "daily_summary", at);
        Store.setSetting(c, "daily_summary_next_at", String.valueOf(at));
    }

    /**
     * Isi ringkasan harian dari data yang sudah terbaca aplikasi (tidak
     * membuka akun): akun kedaluwarsa, sisa token terendah yang terbaca,
     * jadwal hari ini, backup terakhir. Nama akun lewat displayName
     * sehingga mode privasi menyamarkannya di notifikasi.
     */
    static String dailySummaryText(Context c) {
        boolean en = Store.en(c);
        StringBuilder sb = new StringBuilder();
        // Akun kedaluwarsa (probe terakhir melihat halaman login, <24 jam).
        java.util.List<String> expired = new ArrayList<>();
        int linked = 0;
        int lowestSlot = -1;
        long lowestTokens = -1;
        String lowestRaw = "";
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(c, slot)) continue;
            linked++;
            if (Store.sessionExpired(c, slot)) expired.add(Store.displayName(c, slot));
            JSONObject u = Store.usage(c, slot);
            long tok = Features.parseTokens(u.optString("tokensLeft", ""));
            if (tok >= 0 && (lowestTokens < 0 || tok < lowestTokens)) {
                lowestTokens = tok;
                lowestSlot = slot;
                lowestRaw = u.optString("tokensLeft", "");
            }
        }
        sb.append(Store.t(c, "Akun tertaut: ", "Linked accounts: ")).append(linked);
        if (!expired.isEmpty()) {
            sb.append("\n").append(Store.t(c, "Sesi kedaluwarsa: ", "Expired sessions: "));
            int show = Math.min(5, expired.size());
            for (int i = 0; i < show; i++) {
                if (i > 0) sb.append(", ");
                sb.append(expired.get(i));
            }
            if (expired.size() > show)
                sb.append(" +").append(expired.size() - show);
        }
        if (lowestSlot > 0) {
            sb.append("\n").append(Store.t(c, "Sisa token terendah terbaca: ",
                    "Lowest tokens left read: "))
                    .append(Store.displayName(c, lowestSlot)).append(" · ")
                    .append(lowestRaw.isEmpty()
                            ? Features.formatTokens(lowestTokens, en) : lowestRaw);
        }
        // Jadwal broadcast yang tembakannya hari ini (tanggal lokal sama).
        String today = Features.dayKey(System.currentTimeMillis());
        int todayCount = 0;
        long earliest = 0;
        JSONArray schedules = Store.schedules(c);
        for (int i = 0; i < schedules.length(); i++) {
            JSONObject sch = schedules.optJSONObject(i);
            if (sch == null || !sch.optBoolean("enabled", true)) continue;
            long nextAt = sch.optLong("nextAt", 0);
            if (nextAt > 0 && today.equals(Features.dayKey(nextAt))) {
                todayCount++;
                if (earliest == 0 || nextAt < earliest) earliest = nextAt;
            }
        }
        sb.append("\n").append(Store.t(c, "Jadwal hari ini: ", "Schedules today: "))
                .append(todayCount);
        if (earliest > 0)
            sb.append(Store.t(c, " (terdekat ", " (next "))
                    .append(Features.formatStamp(earliest, en)).append(")");
        long backupAt = parseLong(Store.setting(c, "backup_last_at", "0"));
        sb.append("\n").append(Store.t(c, "Backup terakhir: ", "Last backup: "))
                .append(backupAt > 0 ? Features.formatStamp(backupAt, en)
                        : Store.t(c, "belum pernah", "never"));
        int offline = Jobs.offlineQueue(c).length();
        if (offline > 0)
            sb.append("\n").append(Store.t(c, "Mengantre offline: ",
                    "Queued offline: ")).append(offline);
        return sb.toString();
    }

    /** Tampilkan notifikasi ringkasan harian (teks panjang, ketuk membuka aplikasi). */
    static void notifyDailySummary(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("schedule",
                    Store.t(c, "Jadwal", "Schedules"), NotificationManager.IMPORTANCE_DEFAULT));
        String text = dailySummaryText(c);
        Intent open = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 910_001, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, "schedule")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(Store.t(c, "Ringkasan harian MuseKu Pro",
                        "MuseKu Pro daily summary"))
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi).setAutoCancel(true).build();
        try { nm.notify(910_001, n); } catch (Exception ignored) {}
    }

    /**
     * Pasang ulang semua alarm (boot / buka aplikasi). Jadwal yang
     * tembakannya terlewat saat perangkat mati/aplikasi tertutup tidak
     * hilang diam-diam (A7): pengguna diberi notifikasi susulan sekali
     * per tembakan, harian/mingguan lanjut ke tembakan berikutnya,
     * sekali tetap tersimpan menunggu dikirim manual/dihapus.
     */
    public static void rearmAll(Context c) {
        JSONArray a = Store.schedules(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject sch = a.optJSONObject(i);
            if (sch == null || !sch.optBoolean("enabled", true)) continue;
            long nextAt = sch.optLong("nextAt", 0);
            boolean missed = nextAt > 0 && nextAt < now - 60_000;
            if (missed && sch.optLong("missedNotifiedFor", 0) != nextAt) {
                try { sch.put("missedNotifiedFor", nextAt); } catch (Exception ignored) {}
                Store.scheduleSave(c, sch);
                Store.setSetting(c, "pending_schedule_id", sch.optString("id"));
                notifyTap(c, Store.t(c, "Broadcast terjadwal terlewat",
                                "Missed scheduled broadcast"),
                        Store.t(c, "Jadwal " + Features.formatStamp(nextAt, Store.en(c))
                                        + " terlewat. Ketuk untuk mengirim sekarang.",
                                "The " + Features.formatStamp(nextAt, Store.en(c))
                                        + " schedule was missed. Tap to send now."),
                        "run_schedule");
            }
            if (sch.optBoolean("daily", false) || sch.optBoolean("weekly", false)
                    || !missed) {
                scheduleBroadcast(c, sch);
            }
            // Sekali + terlewat: jangan pasang alarm masa lalu, jangan hapus.
        }
        scheduleBackup(c);
        scheduleDailySummary(c); // v1.7.0: ringkasan harian ikut dipasang ulang
        Jobs.ensureNetworkWatch(c);
        // Antrean offline dari sesi/boot sebelumnya: antre ulang sekarang
        // bila koneksi ada (callback jaringan menangani sisanya).
        new Thread(() -> {
            try { Jobs.flushOfflineQueue(c.getApplicationContext()); }
            catch (Exception ignored) {}
        }).start();
    }

    static void notifyTap(Context c, String title, String text, String extraKey) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("schedule",
                    Store.t(c, "Jadwal", "Schedules"), NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(c, MainActivity.class).putExtra(extraKey, "1")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int req = 900_000 + (extraKey.hashCode() & 0xFFFF);
        PendingIntent pi = PendingIntent.getActivity(c, req, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, "schedule")
                .setSmallIcon(android.R.drawable.ic_menu_send)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(pi).setAutoCancel(true).build();
        try { nm.notify(req, n); } catch (Exception ignored) {}
    }

    public static class ScheduleReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (ACTION_DAILY.equals(action)) {
                if ("1".equals(Store.setting(c, "daily_summary_on", "0")))
                    notifyDailySummary(c);
                scheduleDailySummary(c); // pasang tembakan besok (atau batal bila mati)
                return;
            }
            if (ACTION_BACKUP.equals(action)) {
                // Jadwal berikutnya dipasang BackupManager dari waktu
                // selesai + backoff (A6), bukan sekarang.
                if (!BackupManager.run(c, true)) scheduleBackup(c);
                return;
            }
            if (!ACTION_BC.equals(action)) return;
            String id = intent.getStringExtra("id");
            JSONObject sch = id == null ? null : Store.scheduleById(c, id);
            if (sch == null || !sch.optBoolean("enabled", true)) return;
            List<Integer> rawTargets = new ArrayList<>();
            JSONArray arr = sch.optJSONArray("targets");
            if (arr != null) for (int i = 0; i < arr.length(); i++)
                rawTargets.add(arr.optInt(i, -1));
            // A4: dedup target jadwal (anti kirim dobel), hanya akun tertaut.
            List<Integer> targets = new ArrayList<>();
            for (int s : Features.dedupTargets(rawTargets, Store.SLOT_TOTAL))
                if (Store.slotUsed(c, s)) targets.add(s);
            boolean enqueued = false;
            if (targets.isEmpty()) {
                // Target kosong (akun dilepas): jadwal sekali TIDAK terhapus
                // diam-diam; beri tahu pengguna (A7/B8).
                Store.setSetting(c, "pending_schedule_id", id);
                notifyTap(c, Store.t(c, "Broadcast terjadwal", "Scheduled broadcast"),
                        Store.t(c, "Tidak ada akun tujuan yang tertaut. Ketuk untuk memeriksa jadwal.",
                                "No destination accounts are linked. Tap to check the schedule."),
                        "run_schedule");
            } else {
                try {
                    // Masuk antrean job: tetap jalan sesudah job lain selesai.
                    // FGS ditolak Android pun job aman di antrean + notifikasi.
                    JSONObject extra = new JSONObject();
                    extra.put("attach", sch.optString("attach", ""));
                    extra.put("wantReply", sch.optBoolean("wantReply", false));
                    enqueued = Jobs.start(c, "broadcast",
                            sch.optString("message", ""), targets, extra) != null;
                    if (!enqueued) {
                        Store.setSetting(c, "pending_schedule_id", id);
                        notifyTap(c, Store.t(c, "Broadcast terjadwal", "Scheduled broadcast"),
                                Store.t(c, "Antrean proses penuh. Ketuk untuk mengirim sekarang.",
                                        "Process queue is full. Tap to send now."),
                                "run_schedule");
                    }
                } catch (Exception e) {
                    // Gagal masuk antrean: jadwal sekali TIDAK dihapus, pengguna
                    // diberi tahu untuk mengirim manual.
                    Store.setSetting(c, "pending_schedule_id", id);
                    notifyTap(c, Store.t(c, "Broadcast terjadwal", "Scheduled broadcast"),
                            Store.t(c, "Ketuk untuk mengirim sekarang.", "Tap to send now."), "run_schedule");
                }
            }
            // Harian & mingguan dijadwalkan ulang ke tembakan berikutnya
            // (bukan dihapus); sekali dihapus hanya bila benar masuk antrean.
            if (sch.optBoolean("daily", false) || sch.optBoolean("weekly", false)) scheduleBroadcast(c, sch);
            else if (enqueued) Store.scheduleDelete(c, id);
        }
    }

    public static class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            // Receiver exported: hanya aksi boot/update aplikasi (A7).
            if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                    || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) rearmAll(c);
        }
    }
}
