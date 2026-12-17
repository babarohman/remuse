package id.museku.pro;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Widget layar utama per pilihan pengguna: akun terpilih (atau favorit
 * otomatis) + ukuran Kecil/Besar, disimpan per appWidgetId di settings
 * Store: widget_<id>_slot ("auto" atau nomor slot) dan
 * widget_<id>_size ("small" atau "large"). Diatur WidgetConfigActivity.
 * Klik membuka akun tanpa from_app — gerbang PIN di tujuan tetap berlaku.
 */
public class WidgetProvider extends AppWidgetProvider {
    static String slotKey(int widgetId) { return "widget_" + widgetId + "_slot"; }
    static String sizeKey(int widgetId) { return "widget_" + widgetId + "_size"; }
    static boolean isLarge(Context c, int widgetId) {
        return "large".equals(Store.setting(c, sizeKey(widgetId), "small"));
    }
    /** Slot pilihan widget ini; 0 = favorit otomatis. */
    static int chosenSlot(Context c, int widgetId) {
        try { return Integer.parseInt(Store.setting(c, slotKey(widgetId), "auto")); }
        catch (Exception e) { return 0; }
    }

    @Override public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) mgr.updateAppWidget(id, build(c, id));
    }

    @Override public void onDeleted(Context c, int[] ids) {
        // Bersihkan setting widget yang dihapus agar tidak menumpuk.
        Store.withLock(c, "settings.json", () -> {
            org.json.JSONObject o = Store.json(c, "settings.json");
            for (int id : ids) { o.remove(slotKey(id)); o.remove(sizeKey(id)); }
            Store.putJson(c, "settings.json", o);
        });
    }

    static void refresh(Context c) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
            for (int id : ids) mgr.updateAppWidget(id, build(c, id));
        } catch (Exception ignored) {}
    }

    /** Perbarui satu widget (dipakai WidgetConfigActivity sesudah Simpan). */
    static void updateOne(Context c, int widgetId) {
        try {
            AppWidgetManager.getInstance(c).updateAppWidget(widgetId, build(c, widgetId));
        } catch (Exception ignored) {}
    }

    static RemoteViews build(Context c) {
        return build(c, AppWidgetManager.INVALID_APPWIDGET_ID);
    }

    static RemoteViews build(Context c, int widgetId) {
        boolean large = widgetId != AppWidgetManager.INVALID_APPWIDGET_ID && isLarge(c, widgetId);
        RemoteViews rv = new RemoteViews(c.getPackageName(),
                large ? R.layout.widget_museku_large : R.layout.widget_museku);
        int fav = -1, used = 0, warm = 0, working = 0;
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(c, slot)) continue;
            used++;
            if (Store.isWarm(c, slot)) warm++;
            if (Store.work(c, slot).optBoolean("working", false)) working++;
            if (fav < 0 && Store.slotFav(c, slot)) fav = slot;
        }
        if (fav < 0) for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++)
            if (Store.slotUsed(c, slot)) { fav = slot; break; }
        // Akun pilihan widget ini menang; bila slot pilihan sudah tidak
        // tertaut, jujur jatuh kembali ke favorit otomatis.
        int chosen = widgetId == AppWidgetManager.INVALID_APPWIDGET_ID ? 0 : chosenSlot(c, widgetId);
        int shown = chosen > 0 && chosen <= Store.SLOT_TOTAL && Store.slotUsed(c, chosen)
                ? chosen : fav;
        // A3: PIN terpasang = widget tidak menampilkan nama akun, grup,
        // sisa token, maupun hitungan sebelum aplikasi dibuka.
        boolean masked = PinGate.isSet(c);
        if (masked) {
            rv.setTextViewText(R.id.widget_fav,
                    Store.t(c, "Terkunci", "Locked"));
            rv.setTextViewText(R.id.widget_status, Store.t(c,
                    "Buka aplikasi untuk melihat akun",
                    "Open the app to see accounts"));
            if (large) {
                rv.setTextViewText(R.id.widget_detail, "");
                rv.setTextViewText(R.id.widget_app, Store.t(c, "Buka aplikasi", "Open app"));
            }
            rv.setTextViewText(R.id.widget_open, Store.t(c, "Buka aplikasi", "Open app"));
        } else {
            // Bintang hanya untuk favorit sungguhan, bukan akun pertama/pilihan.
            rv.setTextViewText(R.id.widget_fav, shown > 0
                    ? (Store.slotFav(c, shown) ? "\u2605 " : "") + Store.displayName(c, shown)
                    : Store.t(c, "Belum ada akun tertaut", "No linked accounts yet"));
            String accountStatus = shown > 0 ? accountStatus(c, shown) : "";
            String counts = Store.countLabel(c, used, "akun", "account", "accounts")
                    + " \u00b7 " + warm + Store.t(c, " hangat", " warm")
                    + " \u00b7 " + working + Store.t(c, " bekerja", " working");
            String statusLine = accountStatus.isEmpty() ? counts
                    : accountStatus + " \u00b7 " + counts;
            if (Store.privacyMode(c))
                statusLine += " \u00b7 " + Store.t(c, "mode privasi", "privacy mode");
            rv.setTextViewText(R.id.widget_status, statusLine);
            if (large) {
                rv.setTextViewText(R.id.widget_detail, shown > 0 ? detail(c, shown) : "");
                rv.setTextViewText(R.id.widget_app, Store.t(c, "Buka aplikasi", "Open app"));
            }
            rv.setTextViewText(R.id.widget_open, shown <= 0
                    ? Store.t(c, "Buka aplikasi", "Open app")
                    : chosen > 0 && shown == chosen
                    ? Store.t(c, "Buka akun", "Open account")
                    : Store.t(c, "Buka favorit", "Open favorite"));
        }
        // Label pendek agar muat widget 180dp; aksi sama dengan Kirim Broadcast.
        rv.setTextViewText(R.id.widget_broadcast, "Broadcast");
        rv.setContentDescription(R.id.widget_broadcast,
                Store.t(c, "Kirim Broadcast", "Send Broadcast"));
        rv.setTextViewText(R.id.widget_title, "MuseKu Pro");
        applyAppTheme(c, rv, large);
        // Kode permintaan per widget di namespace sendiri agar PendingIntent
        // antar widget (akun berbeda) tidak saling menimpa (A30).
        int base = widgetId == AppWidgetManager.INVALID_APPWIDGET_ID
                ? 2_000_000 : 2_000_000 + (Math.abs(widgetId) % 100_000) * 10;
        Intent open = !masked && shown > 0
                ? new Intent(c, Store.accClass(shown)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                : new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_open, PendingIntent.getActivity(c, base + 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        Intent bc = new Intent(c, BroadcastActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_broadcast, PendingIntent.getActivity(c, base + 2, bc,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        Intent main = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_title, PendingIntent.getActivity(c, base + 3, main,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        if (large) rv.setOnClickPendingIntent(R.id.widget_app,
                PendingIntent.getActivity(c, base + 4, main,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return rv;
    }

    /**
     * E1/E2/D5: widget mengikuti tema APLIKASI + saklar Liquid Glass,
     * bukan tema sistem launcher. Warna teks terhitung >=4,5:1 terhadap
     * latar widget di wallpaper terburuk (kaca terang D9 di atas hitam;
     * kaca gelap E6 di atas putih). Tombol primer violet + teks putih
     * 6,07:1 di kedua tema.
     */
    private static void applyAppTheme(Context c, RemoteViews rv, boolean large) {
        boolean dark = Ui.dark(c);
        boolean glass = Ui.liquidGlass(c);
        rv.setInt(R.id.widget_root, "setBackgroundResource", dark
                ? (glass ? R.drawable.widget_bg_dark_glass : R.drawable.widget_bg_dark_solid)
                : (glass ? R.drawable.widget_bg_light_glass : R.drawable.widget_bg_light_solid));
        int text = dark ? 0xFFFFFFFF : Ui.TEXT_DARK;
        int accent = dark ? 0xFFD8CCFF : 0xFF4C1D95;
        int muted = dark ? 0xFFEDE9FE : 0xFF544336;
        rv.setTextColor(R.id.widget_title, text);
        rv.setTextColor(R.id.widget_fav, accent);
        rv.setTextColor(R.id.widget_status, muted);
        if (large) rv.setTextColor(R.id.widget_detail, muted);
        rv.setInt(R.id.widget_open, "setBackgroundResource", R.drawable.widget_btn_primary);
        rv.setTextColor(R.id.widget_open, 0xFFFFFFFF);
        int secondary = dark ? R.drawable.widget_btn_dark : R.drawable.widget_btn_light;
        rv.setInt(R.id.widget_broadcast, "setBackgroundResource", secondary);
        rv.setTextColor(R.id.widget_broadcast, accent);
        if (large) {
            rv.setInt(R.id.widget_app, "setBackgroundResource", secondary);
            rv.setTextColor(R.id.widget_app, accent);
        }
    }

    /** Status akun yang terbaca aplikasi; kedaluwarsa menang atas bekerja/hangat. */
    static String accountStatus(Context c, int slot) {
        if (Store.sessionExpired(c, slot))
            return Store.t(c, "Sesi kedaluwarsa", "Session expired");
        if (Store.work(c, slot).optBoolean("working", false))
            return Store.t(c, "Sedang bekerja", "Working");
        if (Store.isWarm(c, slot)) return Store.t(c, "Hangat", "Warm");
        return Store.t(c, "Tidak hangat", "Not warm");
    }

    /** Baris info tambahan widget besar: nomor akun, grup, sisa token terbaca. */
    private static String detail(Context c, int slot) {
        StringBuilder sb = new StringBuilder(Store.t(c, "Akun ", "Account ") + slot);
        // Privasi: nama grup tidak tampil di widget (sama seperti nama akun).
        if (!Store.privacyMode(c)) {
            String gid = Store.groupId(c, slot);
            String group = gid.isEmpty() ? "" : Store.groupName(c, gid);
            if (!group.isEmpty())
                sb.append(" · ").append(Store.t(c, "Grup ", "Group ")).append(group);
        }
        String tokens = Store.usage(c, slot).optString("tokensLeft", "");
        if (!tokens.isEmpty())
            sb.append(" · ").append(Store.t(c, "Sisa token ", "Tokens left ")).append(tokens);
        return sb.toString();
    }
}
