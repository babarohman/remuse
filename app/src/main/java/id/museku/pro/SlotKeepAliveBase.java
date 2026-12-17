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

/**
 * v1.12.0 keep-alive per slot (pelajaran clean-room bedah Musenatix
 * v1.1.2 SlotKeepAliveService per proses): tiap proses slot hangat
 * punya FGS specialUse sendiri agar Android tidak membekukan WebView
 * latar slot itu. Hanya hidup bila opt-in keepalive pengguna aktif;
 * berhenti saat slot ditutup dari cap tab hangat / reset.
 */
public abstract class SlotKeepAliveBase extends Service {
    protected abstract int slot();

    static Class<?> serviceClass(int slot) {
        switch (slot) {
            case 1: return SlotKeepAlive1.class; case 2: return SlotKeepAlive2.class;
            case 3: return SlotKeepAlive3.class; case 4: return SlotKeepAlive4.class;
            case 5: return SlotKeepAlive5.class; case 6: return SlotKeepAlive6.class;
            case 7: return SlotKeepAlive7.class; case 8: return SlotKeepAlive8.class;
            case 9: return SlotKeepAlive9.class; case 10: return SlotKeepAlive10.class;
            case 11: return SlotKeepAlive11.class; case 12: return SlotKeepAlive12.class;
            case 13: return SlotKeepAlive13.class; case 14: return SlotKeepAlive14.class;
            case 15: return SlotKeepAlive15.class; case 16: return SlotKeepAlive16.class;
            case 17: return SlotKeepAlive17.class; case 18: return SlotKeepAlive18.class;
            case 19: return SlotKeepAlive19.class; default: return SlotKeepAlive20.class;
        }
    }
    static void startFor(Context c, int slot) {
        if (!"1".equals(Store.setting(c, "keepalive", "0"))) return;
        try {
            Intent i = new Intent(c, serviceClass(slot));
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            Store.setSetting(c, "keepalive_last_error",
                    "slot" + slot + ":" + e.getClass().getSimpleName()
                            + "@" + System.currentTimeMillis());
        }
    }
    static void stopFor(Context c, int slot) {
        try { c.stopService(new Intent(c, serviceClass(slot))); }
        catch (Exception ignored) {}
    }

    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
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
        PendingIntent pi = PendingIntent.getActivity(this, 7000 + slot(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "keepalive")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("MuseKu Pro")
                .setContentText(Store.t(this, "Menjaga ", "Keeping ")
                        + Store.displayName(this, slot())
                        + Store.t(this, " tetap hidup di latar", " alive in the background"))
                .setContentIntent(pi).setOngoing(true).build();
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(7100 + slot(), n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(7100 + slot(), n);
        } catch (Exception e) {
            Store.setSetting(this, "keepalive_last_error",
                    "slot" + slot() + ":" + e.getClass().getSimpleName()
                            + "@" + System.currentTimeMillis());
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }
    @Override public void onTimeout(int startId, int fgsType) {
        Store.setSetting(this, "keepalive_last_error",
                "slot" + slot() + ":fgs-timeout@" + System.currentTimeMillis());
        stopSelf();
    }
}
