package id.museku.pro;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Foreground service penjaga slot hangat (opt-in pengguna). */
public class KeepAliveService extends Service {
    private PowerManager.WakeLock wake;
    /** Wakelock dibatasi 4 jam per nyala, bukan 12 jam sticky (A32). */
    private static final long WAKELOCK_MS = 4L * 60 * 60 * 1000;
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // Setting mati = service tidak boleh hidup walau diminta ulang sistem.
        if (!"1".equals(Store.setting(this, "keepalive", "0"))) {
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(new NotificationChannel("keepalive",
                    Store.t(this, "Akun tetap hidup", "Keep accounts alive"),
                    NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 7, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "keepalive")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("MuseKu Pro")
                .setContentText(Store.t(this, "Menjaga tab hangat tetap hidup",
                        "Keeping warm tabs alive"))
                .setContentIntent(pi).setOngoing(true).build();
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(7001, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(7001, n);
        } catch (Exception e) {
            // Kegagalan FGS tidak ditelan (A32): catat + berhenti jujur.
            Store.setSetting(this, "keepalive_last_error",
                    e.getClass().getSimpleName() + "@" + System.currentTimeMillis());
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                if (wake == null) {
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "museku:keepalive");
                    wake.setReferenceCounted(false);
                }
                wake.acquire(WAKELOCK_MS);
            }
        } catch (Exception ignored) {}
        return START_STICKY;
    }
    /** Android 15: batas waktu FGS tercapai — berhenti rapi, bukan dibunuh kasar. */
    @Override public void onTimeout(int startId, int fgsType) {
        Store.setSetting(this, "keepalive_last_error",
                "fgs-timeout@" + System.currentTimeMillis());
        stopSelf();
    }
    @Override public void onDestroy() {
        try { if (wake != null && wake.isHeld()) wake.release(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
