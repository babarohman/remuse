package id.remuse.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private int tab = 0; // 0 Akun 1 Monitor 2 Sesi 3 Pengaturan
    private LinearLayout content;
    private LinearLayout navBar;
    private View navIndicator; // pill cair yang meleleh berpindah tab
    private int navIndicatorTab = -1;
    private android.animation.ValueAnimator navAnimator;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int pendingAvatarSlot = -1;
    private String pendingSaf = ""; // export|import
    private TextView vpnText;
    private TextView updateText;
    private String searchQuery = "";
    private boolean searchFocusPending = false;
    private String pendingExportPassword = "";
    private LinearLayout headerView;
    private Button fabAdd;
    private String groupFilter = "";
    private boolean skeletonDone = false;
    private int lastScrollY = 0;
    // A1/A3: extra & render ditunda sampai PIN dibuka; overlay buram menutup isi.
    private final List<Intent> deferredIntents = new ArrayList<>();
    private boolean uiUnlocked = false;
    private boolean gateShowing = false;
    private boolean firstUnlockDone = false;
    private FrameLayout lockOverlay;
    private FrameLayout rootView;
    private ScrollView scrollView;
    private int searchToken = 0;
    // A22: keadaan ekspor eksplisit; hilang = batal, tidak pernah plaintext diam-diam.
    private boolean exportPasswordSet = false;
    private List<Integer> pendingExportSlots = new ArrayList<>();
    private long pendingExportStartedAt = 0;
    private String syncJobId = "";
    private final java.util.concurrent.atomic.AtomicBoolean updateBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final Object PROXY_TEST_LOCK = new Object();
    private static final long USAGE_FRESH_MS = 24L * 3600_000;
    private static final long UPDATE_CAP_BYTES = 100L * 1024 * 1024;
    // Repo GitHub Remuse untuk cek pembaruan, format "pemilik/repo".
    // Sengaja kosong: repo tujuan belum dibuat. Isi setelah repo Remuse
    // siap dan merilis APK bernama remuse-v<versi>.apk; selama kosong,
    // cek pembaruan menunjuk repo Remuse.
    private static final String UPDATE_REPO = "babarohman/remuse";

    String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception e) { return "1.6.0"; }
    }

    private String t(String id, String en) { return Store.t(this, id, en); }

    // Warna semantik per tema (D1): amber/merah lama gagal kontras di krem.
    private int warnColor() { return Ui.warn(this); }
    private int dangerColor() { return Ui.danger(this); }
    private int okColor() { return Ui.success(this); } // token sukses tunggal
    /** Chip terpilih terbaca TalkBack, bukan hanya warna (B21/C). */
    private Button markChip(Button b, String label, boolean selected) {
        b.setSelected(selected);
        b.setContentDescription(label + (selected ? t(", terpilih", ", selected") : ""));
        return b;
    }
    private Switch labelSwitch(Switch sw, String label) {
        sw.setContentDescription(label);
        sw.setMinimumHeight(Ui.dp(this, 48));
        return sw;
    }
    /** Kolom berlabel persisten + hint contoh (B22), bukan hint sebagai label. */
    private EditText labeledField(LinearLayout form, String label, String hint, String value) {
        TextView lab = Ui.text(this, label, 13, true);
        lab.setPadding(Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 2));
        form.addView(lab);
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(value); e.setSingleLine(true);
        e.setContentDescription(label);
        Ui.input(e);
        form.addView(e);
        return e;
    }
    private ScrollView scrollForm(LinearLayout form) {
        ScrollView sv = new ScrollView(this);
        sv.addView(form);
        return sv;
    }
    private void friendlyFail(String whatId, String whatEn) {
        toast(t(whatId + " Coba lagi; bila berulang, periksa Diagnostik.",
                whatEn + " Try again; if it keeps happening, check Diagnostics."));
    }
    private boolean usageFresh(JSONObject u) {
        return u != null && u.optBoolean("ok", false)
                && System.currentTimeMillis() - u.optLong("at", 0) < USAGE_FRESH_MS
                && u.optLong("at", 0) > 0;
    }
    /** Keadaan ambang lokal dengan batas kesegaran 24 jam (A24). */
    private int freshLimitState(int slot) {
        JSONObject u = Store.usage(this, slot);
        if (!usageFresh(u)) return Features.LIMIT_NONE;
        return Features.limitState(Features.parseTokens(u.optString("tokensLeft", "")),
                Store.slotLimit(this, slot));
    }

    /** Nyalakan/matikan mode privasi dari mana pun; widget ikut diperbarui. */
    private void setPrivacy(boolean on) {
        Store.setPrivacyMode(this, on);
        WidgetProvider.refresh(this);
        toast(on ? t("Mode privasi aktif: nama & foto tersamar di aplikasi & widget.",
                        "Privacy mode on: names & photos masked in app & widgets.")
                : t("Mode privasi mati: nama & foto akun tampil lagi.",
                        "Privacy mode off: account names & photos are visible again."));
        render();
    }
    /**
     * Satu pola saklar di seluruh MainActivity: label bisa diketuk untuk
     * membalik saklar (target 48dp), keadaan terbaca TalkBack dari saklar.
     */
    private View switchRow(String label, boolean checked,
                           android.widget.CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 48));
        TextView lab = Ui.text(this, label, Ui.TYPE_BODY, false);
        lab.setMinimumHeight(Ui.dp(this, 48));
        lab.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = labelSwitch(new Switch(this), label);
        Ui.styleCompound(sw);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener(listener);
        lab.setOnClickListener(v -> { if (sw.isEnabled()) sw.setChecked(!sw.isChecked()); });
        row.addView(sw);
        return row;
    }
    private Switch switchOf(View row) {
        return (Switch) ((LinearLayout) row).getChildAt(1);
    }
    /** switchRow yang langsung ditambahkan; kembalikan saklarnya. */
    private Switch addSwitchRow(LinearLayout parent, String label, boolean checked,
            android.widget.CompoundButton.OnCheckedChangeListener listener) {
        View row = switchRow(label, checked, listener);
        parent.addView(row);
        return switchOf(row);
    }
    /**
     * Status antrean offline + kesehatan selector (v1.7.0), dibaca defensif
     * dari offline_queue.json / selector_health.json milik jalur A/B.
     * null bila belum ada data sama sekali (kartu tidak ditampilkan).
     */
    private View queueHealthCard() {
        try {
            JSONArray queue = Store.jsonArray(this, "offline_queue.json");
            JSONObject queueObj = Store.json(this, "offline_queue.json");
            if (queue.length() == 0) {
                JSONArray nested = queueObj.optJSONArray("queue");
                if (nested == null) nested = queueObj.optJSONArray("items");
                if (nested != null) queue = nested;
            }
            int queued = queue.length();
            if (queued == 0) queued = Math.max(0, queueObj.optInt("count",
                    queueObj.optInt("queued", queueObj.optInt("pending", 0))));
            JSONObject health = Store.json(this, "selector_health.json");
            JSONArray healthArr = Store.jsonArray(this, "selector_health.json");
            JSONObject slots = health.optJSONObject("slots");
            if (slots == null) slots = health.optJSONObject("accounts");
            boolean hasHealth = healthArr.length() > 0 || (slots != null && slots.length() > 0)
                    || health.has("ok") || health.has("fail") || health.has("checkedAt")
                    || health.has("lastCheckedAt");
            if (queued == 0 && !hasHealth) return null;
            LinearLayout card = Ui.cardView(this);
            card.addView(Ui.text(this, t("Antrean offline & kesehatan selector",
                    "Offline queue & selector health"), Ui.TYPE_CARD_TITLE, true));
            if (queued > 0) {
                // Entri Jobs: {mode,message,targets,attempts,queuedAt,lastError}.
                long oldestAt = 0;
                int maxAttempts = 0;
                String lastError = "";
                for (int i = 0; i < queue.length(); i++) {
                    JSONObject item = queue.optJSONObject(i);
                    if (item == null) continue;
                    long at = item.optLong("queuedAt", item.optLong("at", 0));
                    if (at > 0 && (oldestAt == 0 || at < oldestAt)) oldestAt = at;
                    maxAttempts = Math.max(maxAttempts, item.optInt("attempts", 0));
                    if (!item.optString("lastError", "").isEmpty())
                        lastError = item.optString("lastError", "");
                }
                card.addView(statusRow(Ui.I_CLOCK, t("Pesan mengantre offline", "Messages queued offline"),
                        queued + (oldestAt > 0
                                ? t(" · tertua sejak ", " · oldest since ") + stamp(oldestAt) : "")
                                + (maxAttempts > 0
                                ? t(" · percobaan terbanyak ", " · most attempts ") + maxAttempts : ""),
                        false));
                if (!lastError.isEmpty())
                    card.addView(Ui.muted(this, t("Galat terakhir: ", "Last error: ")
                            + lastError, 12));
                int retryMax = Ui.settingInt(this, "offline_retry_max", 3);
                card.addView(Ui.muted(this, retryMax > 0
                        ? t("Percobaan ulang otomatis maks ", "Automatic retries up to ")
                                + retryMax + (retryMax == 1
                                        ? t(" kali per pesan.", " time per message.")
                                        : t(" kali per pesan.", " times per message."))
                        : t("Percobaan ulang offline mati; nyalakan di Pengaturan bila perlu.",
                                "Offline retry is off; enable it in Settings if needed."), 12));
            } else {
                card.addView(statusRow(Ui.I_CHECK, t("Antrean offline", "Offline queue"),
                        t("kosong", "empty"), true));
            }
            if (hasHealth) {
                int ok = 0, fail = 0;
                long checkedAt = Math.max(health.optLong("at", 0),
                        Math.max(health.optLong("checkedAt", 0),
                                health.optLong("lastCheckedAt", 0)));
                java.util.List<JSONObject> entries = new ArrayList<>();
                for (int i = 0; i < healthArr.length(); i++) {
                    JSONObject e = healthArr.optJSONObject(i);
                    if (e != null) entries.add(e);
                }
                if (slots != null) {
                    java.util.Iterator<String> keys = slots.keys();
                    while (keys.hasNext()) {
                        JSONObject e = slots.optJSONObject(keys.next());
                        if (e != null) entries.add(e);
                    }
                }
                for (JSONObject e : entries) {
                    if (e.optBoolean("ok", e.optInt("fail", 0) == 0)) ok++; else fail++;
                    checkedAt = Math.max(checkedAt, Math.max(e.optLong("checkedAt", 0),
                            e.optLong("lastCheckedAt", e.optLong("at", 0))));
                }
                if (entries.isEmpty()) {
                    ok = health.optInt("ok", 0);
                    fail = health.optInt("fail", health.optInt("failed", 0));
                }
                String value = t("sehat ", "healthy ") + ok
                        + (fail > 0 ? t(" · bermasalah ", " · failing ") + fail : "")
                        + (checkedAt > 0 ? t(" · dicek ", " · checked ") + stamp(checkedAt) : "");
                card.addView(statusRow(fail > 0 ? Ui.I_WARN : Ui.I_CHECK,
                        t("Selector halaman Muse", "Muse page selectors"), value, fail == 0));
                if (fail > 0)
                    card.addView(Ui.muted(this, t(
                            "Selector bermasalah bisa berarti tampilan muse.ai berubah; baca pemakaian/balasan mungkin gagal sampai aplikasi diperbarui.",
                            "Failing selectors may mean the muse.ai layout changed; usage/reply reading may fail until the app is updated."), 12));
            }
            return card;
        } catch (Exception e) {
            return null; // data belum ada/rusak: jangan tampilkan kartu kosong
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (saved != null) restoreState(saved);
        buildUi();
        FrameLog.start(this); // v1.12.0 log jeda frame diagnostik
        applyFlagSecure();
        maybePinGate();
        // Ekstra peluncuran tidak dijalankan sebelum gerbang PIN terbuka (A1).
        handleLaunchExtras(getIntent());
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("searchQuery", searchQuery);
        out.putString("groupFilter", groupFilter);
        out.putInt("pendingAvatarSlot", pendingAvatarSlot);
        out.putString("pendingSaf", pendingSaf);
        // Kata sandi ekspor hanya di saved-state proses ini, tidak ke berkas (A22).
        out.putBoolean("exportPasswordSet", exportPasswordSet);
        out.putString("pendingExportPassword", pendingExportPassword);
        out.putLong("pendingExportStartedAt", pendingExportStartedAt);
        int[] slots = new int[pendingExportSlots.size()];
        for (int i = 0; i < slots.length; i++) slots[i] = pendingExportSlots.get(i);
        out.putIntArray("pendingExportSlots", slots);
    }
    private void restoreState(Bundle saved) {
        tab = Math.max(0, Math.min(3, saved.getInt("tab", 0)));
        searchQuery = saved.getString("searchQuery", "");
        groupFilter = saved.getString("groupFilter", "");
        pendingAvatarSlot = saved.getInt("pendingAvatarSlot", -1);
        pendingSaf = saved.getString("pendingSaf", "");
        exportPasswordSet = saved.getBoolean("exportPasswordSet", false);
        pendingExportPassword = saved.getString("pendingExportPassword", "");
        pendingExportStartedAt = saved.getLong("pendingExportStartedAt", 0);
        int[] slots = saved.getIntArray("pendingExportSlots");
        pendingExportSlots = new ArrayList<>();
        if (slots != null) for (int slot : slots)
            if (slot >= 1 && slot <= Store.SLOT_TOTAL) pendingExportSlots.add(slot);
    }
    private void applyFlagSecure() {
        boolean secure = PinGate.isSet(this)
                && "1".equals(Store.setting(this, "pin_flag_secure", "0"));
        if (secure) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    /** Gerbang PIN: isi tidak dirender & extra tidak jalan sebelum terbuka. */
    private void maybePinGate() {
        if (!PinGate.isSet(this) || PinGate.isUnlocked(this)) { onUnlocked(); return; }
        uiUnlocked = false;
        if (lockOverlay != null) lockOverlay.setVisibility(View.VISIBLE);
        if (gateShowing) return;
        gateShowing = true;
        boolean open = PinGate.guard(this, false,
                () -> { gateShowing = false; onUnlocked(); },
                () -> { gateShowing = false; finish(); });
        if (open) { gateShowing = false; onUnlocked(); }
    }
    private void onUnlocked() {
        uiUnlocked = true;
        if (lockOverlay != null) lockOverlay.setVisibility(View.GONE);
        applyFlagSecure();
        if (!firstUnlockDone) {
            firstUnlockDone = true;
            Store.recoverUsedSlots(this); // v1.9.1: flag tertaut dari metadata slot
            if ("1".equals(Store.setting(this, "keepalive", "0"))) startKeepAlive();
            Scheduler.rearmAll(this);
            Jobs.kick(this);
            WidgetProvider.refresh(this);
        }
        render();
        // Extra yang datang saat terkunci baru dijalankan sekarang, sekali.
        List<Intent> queued = new ArrayList<>(deferredIntents);
        deferredIntents.clear();
        for (Intent intent : queued) runLaunchExtras(intent);
        maybeAutoSyncUsage();
        maybePeriodicProxyTest();
    }
    @Override protected void onPause() {
        super.onPause();
        Store.setSetting(this, "background_at", String.valueOf(System.currentTimeMillis()));
    }
    @Override protected void onResume() {
        super.onResume();
        Extras.webdavAutoCheck(this); // v1.11.0 sinkron berkala bila jatuh tempo
        applyFlagSecure();
        // Kunci otomatis: PIN/biometrik diminta lagi sesudah cukup lama di latar.
        int lockMin = 0;
        try { lockMin = Integer.parseInt(Store.setting(this, "pin_autolock_min", "0")); } catch (Exception ignored) {}
        long bgAt = 0;
        try { bgAt = Long.parseLong(Store.setting(this, "background_at", "0")); } catch (Exception ignored) {}
        if (PinGate.isSet(this) && Features.autoLockDue(bgAt, System.currentTimeMillis(), lockMin)) {
            PinGate.lock(this);
            uiUnlocked = false;
        }
        if (PinGate.isSet(this) && !PinGate.isUnlocked(this)) { maybePinGate(); return; }
        if (!uiUnlocked) { onUnlocked(); return; }
        render(); maybeAutoSyncUsage(); maybePeriodicProxyTest(); WidgetProvider.refresh(this);
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent); handleLaunchExtras(intent);
    }
    private void handleLaunchExtras(Intent intent) {
        if (intent == null) return;
        boolean hasWork = intent.hasExtra("tab")
                || intent.getStringExtra("group_filter") != null
                || "1".equals(intent.getStringExtra("run_backup"))
                || "1".equals(intent.getStringExtra("run_queue"))
                || "1".equals(intent.getStringExtra("run_schedule"));
        if (!hasWork) return;
        if (!uiUnlocked || (PinGate.isSet(this) && !PinGate.isUnlocked(this))) {
            deferredIntents.add(new Intent(intent));
            maybePinGate();
            return;
        }
        runLaunchExtras(intent);
    }
    private void runLaunchExtras(Intent intent) {
        if (intent.hasExtra("tab")) tab = Math.max(0, Math.min(3, intent.getIntExtra("tab", 0)));
        if (intent.getStringExtra("group_filter") != null)
            groupFilter = intent.getStringExtra("group_filter");
        if ("1".equals(intent.getStringExtra("run_backup"))) runManualBackup();
        if ("1".equals(intent.getStringExtra("run_queue"))) Jobs.kick(this);
        if ("1".equals(intent.getStringExtra("run_schedule"))) {
            String id = Store.setting(this, "pending_schedule_id", "");
            JSONObject sch = id.isEmpty() ? null : Store.scheduleById(this, id);
            if (sch != null) {
                java.util.List<Integer> targets = new ArrayList<>();
                JSONArray arr = sch.optJSONArray("targets");
                if (arr != null) for (int i = 0; i < arr.length(); i++) {
                    int slot = arr.optInt(i, -1);
                    if (slot >= 1 && slot <= Store.SLOT_TOTAL && Store.slotUsed(this, slot)) targets.add(slot);
                }
                // Draft jadwal dipertahankan bila antrean penuh (startJob "").
                if (!targets.isEmpty()
                        && !startJob("broadcast", sch.optString("message", ""), targets).isEmpty())
                    Store.setSetting(this, "pending_schedule_id", "");
            }
        }
        render();
    }

    private void buildUi() {
        // Channel "schedule" dipakai jadwal + ringkasan harian: namanya
        // menyebut keduanya, bukan hanya "Jadwal" (B A13).
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                android.app.NotificationManager nm =
                        (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    android.app.NotificationChannel ch = new android.app.NotificationChannel(
                            "schedule", t("Jadwal & ringkasan", "Schedules & summary"),
                            android.app.NotificationManager.IMPORTANCE_DEFAULT);
                    ch.setDescription(t("Broadcast terjadwal dan ringkasan harian Remuse",
                            "Remuse scheduled broadcasts and daily summary"));
                    nm.createNotificationChannel(ch);
                }
            } catch (Exception ignored) {}
        }
        FrameLayout root = new FrameLayout(this);
        rootView = root;
        root.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Ui.applyWallpaper(this, root);
        Ui.applyInsets(root);
        LinearLayout inner = Ui.centeredColumn(this);
        root.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header overlay (tanpa reflow saat sembunyi). Lebar judul dihitung:
        // 360dp: margin 16 + padding 16 + logo 32 + jarak 8 + 3 aksi 168
        // = judul 120dp (nama + subjudul utuh). Logo M tampil >=340dp
        // (v1.9.1: sebelumnya hanya >=412dp sehingga hilang di HP user);
        // di bawah 340dp judul saja agar tidak terpotong.
        int widthDp = Ui.screenWidthDp(this);
        boolean narrow = widthDp < 400;
        LinearLayout header = Ui.row(this);
        headerView = header;
        header.setBackground(Ui.glass(this, Ui.R_PILL));
        header.setElevation(Ui.dp(this, 6));
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        int edge = narrow ? 8 : 16;
        hlp.setMargins(Ui.dp(this, edge), Ui.dp(this, 12), Ui.dp(this, edge), 0);
        header.setLayoutParams(hlp);
        header.setPadding(Ui.dp(this, narrow ? 8 : 12), Ui.dp(this, 10),
                Ui.dp(this, narrow ? 8 : 12), Ui.dp(this, 10));
        boolean showLogo = widthDp >= 340;
        if (showLogo) header.addView(Ui.logo(this, widthDp >= 412 ? 40 : 32));
        LinearLayout titles = Ui.col(this);
        titles.setPadding(Ui.dp(this, showLogo ? 8 : 4), 0, 0, 0);
        TextView appName = Ui.text(this, "Remuse", narrow ? 17 : 19, true);
        appName.setSingleLine(true);
        appName.setLetterSpacing(-0.01f);
        appName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(appName);
        if (widthDp >= 360) {
            TextView appSub = Ui.muted(this, t("Semua akun Muse", "All Muse accounts"), 12);
            appSub.setTextColor(Ui.subtitle(this));
            appSub.setSingleLine(true);
            appSub.setLetterSpacing(0.01f);
            appSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titles.addView(appSub);
        }
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button globalSearch = Ui.iconButton(this, Ui.I_SEARCH,
                t("Pencarian global", "Global search"), false);
        globalSearch.setOnClickListener(v -> startActivity(
                new Intent(this, SearchActivity.class).putExtra("from_app", true)));
        header.addView(globalSearch);
        Button talk = Ui.iconButton(this, Ui.I_COMMENTS, "Muse Talk", false); // D2: setara, bukan primer tunggal
        talk.setOnClickListener(v -> startActivity(new Intent(this, TalkActivity.class).putExtra("from_app", true)));
        header.addView(talk);
        Button bc = Ui.iconButton(this, Ui.I_SEND, t("Kirim Broadcast", "Send Broadcast"), false);
        bc.setOnClickListener(v -> startActivity(new Intent(this, BroadcastActivity.class).putExtra("from_app", true)));
        header.addView(bc);

        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            // Header overlay memudar/geser tanpa reflow; reduced motion = seketika.
            if (headerView == null) return;
            boolean hide = y > oy + 6 && y > Ui.dp(this, 80);
            boolean show = y < oy - 6 || y < Ui.dp(this, 24);
            if (hide && headerView.getVisibility() == View.VISIBLE) {
                if (Ui.reducedMotion(this)) {
                    headerView.setAlpha(0f);
                    headerView.setVisibility(View.INVISIBLE);
                } else headerView.animate().alpha(0f).translationY(-Ui.dp(this, 24)).setDuration(180)
                        .withEndAction(() -> headerView.setVisibility(View.INVISIBLE)).start();
            } else if (show && headerView.getVisibility() != View.VISIBLE) {
                headerView.setVisibility(View.VISIBLE);
                if (Ui.reducedMotion(this)) {
                    headerView.setAlpha(1f); headerView.setTranslationY(0f);
                } else headerView.animate().alpha(1f).translationY(0f).setDuration(180).start();
            }
            // Sheen kaca header/nav bergeser mengikuti scroll, diam saat berhenti.
            if (Ui.liquidGlass(this) && !Ui.reducedMotion(this)) {
                Ui.shiftSheenBy(headerView, (y - oy) * 0.6f);
                Ui.shiftSheenBy(navBar, (y - oy) * 0.6f);
            }
            lastScrollY = y;
        });
        content = Ui.col(this);
        // Ruang header overlay: 12 margin + ~68 tinggi + 8 jarak.
        content.setPadding(0, Ui.dp(this, 88), 0, Ui.dp(this, 92));
        scroll.setFillViewport(true);
        scroll.addView(content);
        inner.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Geometri nav (audit 320/360/412dp, v1.9.3): margin tepi 12dp di
        // layar <400dp (16dp di atasnya), padding nav 4dp, 4 sel bobot sama.
        // Lebar sel = (lebar - 2*margin - 2*padding) / 4:
        //   320dp -> nav 296, sel 72 | 360dp -> nav 336, sel 82
        //   412dp -> nav 380, sel 93
        // Pill indikator menyusut 3dp di dalam sel (lihat positionNavIndicator):
        // lebar pill 66/76/87dp, jarak ke tepi nav 7dp, celah antar-pill 6dp.
        navBar = Ui.row(this);
        navBar.setBackground(Ui.glass(this, Ui.R_PILL));
        navBar.setWeightSum(4f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int navEdge = narrow ? 12 : 16;
        nlp.setMargins(Ui.dp(this, navEdge), Ui.dp(this, 6), Ui.dp(this, navEdge), Ui.dp(this, 12));
        navBar.setLayoutParams(nlp);
        navBar.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        String[] labels = {t("Akun", "Accounts"), "Monitor", t("Sesi", "Sessions"), t("Pengaturan", "Settings")};
        String[] icons = {Ui.I_USERS, Ui.I_GAUGE, Ui.I_LAYERS, Ui.I_GEAR};
        // Ukuran label seragam semua tab. "Pengaturan" tebal 11sp ~65dp,
        // 12sp ~71dp (Noto Sans; Roboto lebih sempit): muat di dalam pill
        // 66dp@320 (11sp), 76dp@360 dan 87dp@412 (12sp mulai 360dp);
        // autosize turun bila font perangkat lebih lebar / fontScale besar.
        int navLabelSp = widthDp >= 360 ? 12 : 11;
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout cell = Ui.col(this);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
            cell.setMinimumWidth(0);
            cell.setMinimumHeight(Ui.dp(this, 48));
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setContentDescription(labels[i]);
            Ui.roleTab(cell, i == tab);
            // Badge melayang menimpa pojok ikon: tinggi nav tetap saat badge muncul/hilang.
            // Tinggi ikon/label tetap (24+2+16dp) agar baseline sejajar semua sel.
            FrameLayout iconWrap = new FrameLayout(this);
            iconWrap.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 24)));
            TextView navIcon = Ui.icon(this, icons[i], 18, Ui.muted(this));
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.gravity = Gravity.CENTER;
            navIcon.setLayoutParams(ilp);
            iconWrap.addView(navIcon);
            TextView badge = Ui.text(this, "", 12, true);
            badge.setTextSize(11);
            badge.setTextColor(0xFFFFFFFF);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(Ui.rounded(0xFFDB2777, Ui.R_CHIP, this));
            badge.setPadding(Ui.dp(this, 5), 0, Ui.dp(this, 5), 0);
            badge.setMinWidth(Ui.dp(this, 18));
            badge.setVisibility(View.GONE);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            // Rata tengah ikon lalu geser ke pojok kanan-atas ikon: posisi
            // badge tidak bergantung lebar sel dan tidak menggeser layout.
            blp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            badge.setLayoutParams(blp);
            badge.setTranslationX(Ui.dp(this, 14));
            iconWrap.addView(badge);
            cell.addView(iconWrap);
            TextView lab = Ui.muted(this, labels[i], 12);
            lab.setTextSize(navLabelSp);
            lab.setGravity(Gravity.CENTER);
            lab.setSingleLine(true);
            lab.setEllipsize(null);
            lab.setIncludeFontPadding(false);
            lab.setMinimumWidth(0);
            // Jaring pengaman fontScale besar / font lebar: label menyusut
            // (maks tetap navLabelSp agar seragam), tidak pernah terpotong.
            lab.setAutoSizeTextTypeUniformWithConfiguration(
                    9, navLabelSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 16));
            // Lebar label = lebar pill (sel - 2*3dp): autosize mengukur
            // terhadap pill, bukan sel, agar teks tidak meluber pill.
            llp.setMargins(Ui.dp(this, 3), Ui.dp(this, 2), Ui.dp(this, 3), 0);
            cell.addView(lab, llp);
            cell.setOnClickListener(v -> { Ui.haptic(v); tab = idx; render(); });
            navBar.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        // Nav cair: satu pill indikator di belakang sel, meleleh berpindah
        // (stretch+squash spring) alih-alih pill per sel yang lompat.
        FrameLayout navWrap = new FrameLayout(this);
        navWrap.setClipChildren(true); // pill tidak pernah meluber keluar nav
        navWrap.setLayoutParams(nlp);
        navBar.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        navIndicator = new View(this);
        navIndicator.setBackground(Ui.liquidGlass(this)
                ? new Ui.LiquidDrawable(this, Ui.R_PILL, Ui.LiquidDrawable.NAV)
                : Ui.rounded(Ui.dark(this) ? 0x667C4DFF : 0xFFE9DEFF, Ui.R_PILL, this));
        navIndicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams ilp2 = new FrameLayout.LayoutParams(0, 0);
        ilp2.gravity = Gravity.TOP | Gravity.START;
        navIndicator.setLayoutParams(ilp2);
        navWrap.addView(navIndicator);
        navWrap.addView(navBar);
        inner.addView(navWrap);
        navBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if (navIndicatorTab < 0) positionNavIndicator(tab, false);
            else positionNavIndicator(navIndicatorTab, false);
        });
        // FAB tambah akun melayang (tab Akun saja).
        fabAdd = Ui.iconButton(this, Ui.I_PLUS, t("Tambahkan akun", "Add account"), true);
        fabAdd.setTextSize(20);
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.setMargins(0, 0, Ui.dp(this, 16), Ui.dp(this, 12));
        fabAdd.setLayoutParams(fabLp);
        // Posisi FAB dihitung dari posisi nav sungguhan (termasuk window insets),
        // bukan margin tetap; padding bawah konten menyesuaikan agar kartu terakhir bebas.
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            int[] navLoc = new int[2]; int[] rootLoc = new int[2];
            navBar.getLocationOnScreen(navLoc);
            root.getLocationOnScreen(rootLoc);
            int navTopInRoot = navLoc[1] - rootLoc[1];
            // FAB sepenuhnya di atas nav: tepi bawah FAB 12dp di atas tepi atas nav.
            int bottom = Math.max(Ui.dp(this, 12),
                    root.getHeight() - navTopInRoot + Ui.dp(this, 12));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fabAdd.getLayoutParams();
            if (lp.bottomMargin != bottom) { lp.bottomMargin = bottom; fabAdd.setLayoutParams(lp); }
            int padBottom = tab == 0 ? Ui.dp(this, 24) + Ui.dp(this, 56) + Ui.dp(this, 12)
                    : Ui.dp(this, 24);
            if (content.getPaddingBottom() != padBottom)
                content.setPadding(0, Ui.dp(this, 88), 0, padBottom);
            if (headerView != null) {
                int maxW = Math.min(root.getWidth(), Ui.dp(this, Ui.CONTENT_MAX_DP));
                FrameLayout.LayoutParams h = (FrameLayout.LayoutParams) headerView.getLayoutParams();
                int want = maxW - h.leftMargin - h.rightMargin;
                if (h.width != want && want > 0) { h.width = want; headerView.setLayoutParams(h); }
            }
        });
        fabAdd.setElevation(Ui.dp(this, 6));
        fabAdd.setOnClickListener(v -> {
            Ui.haptic(v);
            for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++)
                if (!Store.slotUsed(this, slot)) { openSlot(slot); return; }
            toast(t("Semua 20 akun sudah terpakai.", "All 20 accounts are in use."));
        });
        root.addView(fabAdd);
        root.addView(header);
        // Penutup buram selama PIN belum terbuka: isi tidak terlihat/dirender.
        lockOverlay = new FrameLayout(this);
        lockOverlay.setBackgroundColor(Ui.bg(this));
        lockOverlay.setClickable(true);
        lockOverlay.setFocusable(true);
        lockOverlay.setContentDescription(t("Aplikasi terkunci", "App locked"));
        LinearLayout lockBox = Ui.col(this);
        lockBox.setGravity(Gravity.CENTER);
        TextView lockIcon = Ui.icon(this, Ui.I_LOCK, 28, Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET);
        lockIcon.setGravity(Gravity.CENTER);
        lockBox.addView(lockIcon);
        TextView lockLabel = Ui.text(this, "Remuse", 19, true);
        lockLabel.setGravity(Gravity.CENTER);
        lockBox.addView(lockLabel);
        lockBox.addView(Ui.muted(this, t("Terkunci. Masukkan PIN untuk membuka.",
                "Locked. Enter your PIN to unlock."), 13));
        FrameLayout.LayoutParams lb = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lb.gravity = Gravity.CENTER;
        lockOverlay.addView(lockBox, lb);
        lockOverlay.setVisibility(PinGate.isSet(this) && !PinGate.isUnlocked(this)
                ? View.VISIBLE : View.GONE);
        root.addView(lockOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
    }

    private void render() {
        if (content == null || !uiUnlocked) return;
        for (int i = 0; i < navBar.getChildCount(); i++) {
            LinearLayout cell = (LinearLayout) navBar.getChildAt(i);
            boolean active = i == tab;
            cell.setBackground(null);
            cell.setElevation(0);
            // Sel tidak diskalakan (skala sel menggeser label keluar pill/tepi
            // nav dan merusak lebar sama rata); hanya ikon membesar halus di
            // dalam kotak tetapnya, baseline label tidak bergerak.
            cell.setScaleX(1f); cell.setScaleY(1f);
            int navColor = active ? (Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET) : Ui.muted(this);
            FrameLayout iconWrap = (FrameLayout) cell.getChildAt(0);
            TextView navIcon = (TextView) iconWrap.getChildAt(0);
            navIcon.setTextColor(navColor);
            float iconTarget = active ? 1.1f : 1f;
            if (Ui.reducedMotion(this)) {
                navIcon.animate().cancel();
                navIcon.setScaleX(iconTarget); navIcon.setScaleY(iconTarget);
            } else if (Math.abs(navIcon.getScaleX() - iconTarget) > 0.01f) {
                navIcon.animate().scaleX(iconTarget).scaleY(iconTarget).setDuration(260)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.8f))
                        .start();
            }
            TextView badge = (TextView) iconWrap.getChildAt(1);
            int badgeCount = navBadgeCount(i);
            badge.setText(badgeCount > 0 ? String.valueOf(badgeCount) : "");
            badge.setVisibility(badgeCount > 0 ? View.VISIBLE : View.GONE);
            cell.setSelected(active);
            Ui.roleTab(cell, active);
            cell.setContentDescription(labelsForNav(i)
                    + (active ? t(", terpilih", ", selected") : ""));
            badge.setContentDescription(badgeCount > 0
                    ? Store.countLabel(this, badgeCount, "pemberitahuan",
                            "notification", "notifications") : null);
            TextView navLab = (TextView) cell.getChildAt(1);
            navLab.setTextColor(navColor);
            Ui.applyFont(navLab, active ? Ui.W_SEMIBOLD : Ui.W_MEDIUM);
            navLab.setSingleLine(true);
            navLab.setGravity(Gravity.CENTER);
            navLab.setEllipsize(null); // label utuh; autosize yang menyesuaikan
        }
        positionNavIndicator(tab, navIndicatorTab >= 0 && navIndicatorTab != tab);
        if (fabAdd != null) fabAdd.setVisibility(tab == 0 ? View.VISIBLE : View.GONE);
        content.removeAllViews();
        skeletonDone = true; // tanpa skeleton kedip dekoratif (audit C)
        // transisi antar-tab halus
        if (!Ui.reducedMotion(this)) {
            content.setAlpha(0f);
            content.setTranslationY(Ui.dp(this, 8));
            content.animate().alpha(1f).translationY(0f).setDuration(180)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        } else { content.setAlpha(1f); content.setTranslationY(0f); }
        View privacyBanner = Ui.privacyBanner(this, v -> setPrivacy(false));
        if (privacyBanner != null) content.addView(privacyBanner);
        switch (tab) {
            case 0: renderAccounts(); break;
            case 1: renderMonitor(); break;
            case 2: renderSessions(); break;
            default: renderSettings(); makeCollapsible();
        }
    }
    /**
     * Pill nav meleleh ke tab tujuan: X spring + stretch di tengah.
     * Geometri: cell.getLeft() sudah termasuk padding navBar, jadi X pill =
     * cell.getLeft() + inset (3dp) — versi lama menambah padding lagi
     * sehingga pill bergeser 8dp ke kanan dan tepi kanannya menempel/
     * keluar tepi nav di tab Pengaturan. Pill menyusut 3dp di dalam sel,
     * 5dp dari tepi atas/bawah nav. Overshoot spring dan stretch sama-sama
     * di-clamp ke dalam navWrap agar animasi tidak pernah keluar nav.
     */
    private void positionNavIndicator(int target, boolean animate) {
        if (navBar == null || navIndicator == null || navBar.getChildCount() == 0) return;
        View cell = navBar.getChildAt(Math.max(0, Math.min(3, target)));
        if (cell.getWidth() <= 0 || navBar.getWidth() <= 0) { navIndicatorTab = target; return; }
        int inset = Ui.dp(this, 3);
        int w = Math.max(0, cell.getWidth() - inset * 2);
        int top = Ui.dp(this, 5);
        int h = Math.max(0, navBar.getHeight() - top * 2);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) navIndicator.getLayoutParams();
        if (lp.width != w || lp.height != h || lp.topMargin != top) {
            lp.width = w; lp.height = h;
            lp.topMargin = top;
            navIndicator.setLayoutParams(lp);
        }
        // Batas X pill di dalam nav: sel pertama s.d. sel terakhir.
        float minX = navBar.getChildAt(0).getLeft() + inset;
        float maxX = navBar.getWidth() - navBar.getPaddingRight() - inset - w;
        float endX = Math.max(minX, Math.min(maxX, cell.getLeft() + inset));
        int fromTab = navIndicatorTab;
        navIndicatorTab = target;
        if (navAnimator != null) navAnimator.cancel();
        navIndicator.setPivotX(w / 2f);
        navIndicator.setPivotY(h / 2f);
        if (!animate || Ui.reducedMotion(this) || fromTab < 0) {
            navIndicator.setTranslationX(endX);
            navIndicator.setScaleX(1f); navIndicator.setScaleY(1f);
            return;
        }
        float startX = Math.max(minX, Math.min(maxX, navIndicator.getTranslationX()));
        float edge = Ui.dp(this, 4); // margin aman stretch dari tepi nav
        float navW = navBar.getWidth();
        navAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
        navAnimator.setDuration(420);
        navAnimator.setInterpolator(new android.view.animation.OvershootInterpolator(1.1f));
        navAnimator.addUpdateListener(a -> {
            float t = (Float) a.getAnimatedValue();
            float tc = (float) Features.liquidClamp01(t);
            // Overshoot (t>1) di-clamp: pill memantul di dalam nav, bukan keluar.
            float x = Math.max(minX, Math.min(maxX, startX + (endX - startX) * t));
            navIndicator.setTranslationX(x);
            // Stretch meleleh, dibatasi ruang ke tepi nav terdekat.
            float centerX = x + w / 2f;
            float room = Math.min(centerX - edge, navW - edge - centerX);
            float maxScale = w > 0 ? Math.max(1f, room * 2f / w) : 1f;
            navIndicator.setScaleX(Math.min((float) Features.navStretch(tc), maxScale));
            navIndicator.setScaleY(1f - 0.10f * (float) Math.sin(Math.PI * tc));
        });
        navAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                navIndicator.setTranslationX(endX);
                navIndicator.setScaleX(1f); navIndicator.setScaleY(1f);
            }
        });
        navAnimator.start();
    }
    private String labelsForNav(int i) {
        String[] labels = {t("Akun", "Accounts"), "Monitor", t("Sesi", "Sessions"),
                t("Pengaturan", "Settings")};
        return labels[Math.max(0, Math.min(3, i))];
    }
    private int navBadgeCount(int navIdx) {
        int working = 0, fresh = 0, expired = 0;
        long now = System.currentTimeMillis();
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(this, slot)) continue;
            JSONObject w = Store.work(this, slot);
            if (w.optBoolean("working", false)) working++;
            if (Store.sessionExpired(this, slot)) expired++;
            if (now - w.optLong("changedAt", 0) < 10 * 60_000 && !w.optBoolean("working", false)) fresh++;
        }
        if (navIdx == 0) return fresh;
        if (navIdx == 1) return working + expired;
        return 0;
    }
    /** Kartu Pengaturan bisa dilipat: judul + chevron, keadaan terbaca TalkBack. */
    private void makeCollapsible() {
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (!(child instanceof LinearLayout)) continue;
            LinearLayout card = (LinearLayout) child;
            if (card.getChildCount() < 2) continue;
            View head = card.getChildAt(0);
            String title;
            LinearLayout headRow;
            if (head instanceof LinearLayout) {
                headRow = (LinearLayout) head;
                title = "";
                for (int j = 0; j < headRow.getChildCount(); j++)
                    if (headRow.getChildAt(j) instanceof TextView)
                        title += ((TextView) headRow.getChildAt(j)).getText();
                title = title.trim();
            } else if (head instanceof TextView) {
                title = String.valueOf(((TextView) head).getText());
                headRow = Ui.row(this);
                card.removeViewAt(0);
                headRow.addView(head, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(headRow, 0);
            } else continue;
            TextView chevron = Ui.icon(this, Ui.I_CHEVRON, 14, Ui.muted(this));
            chevron.setGravity(Gravity.CENTER);
            chevron.setRotation(90f); // terbuka: chevron menunjuk bawah
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            headRow.addView(chevron, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            headRow.setClickable(true);
            headRow.setFocusable(true);
            headRow.setMinimumHeight(Ui.dp(this, 48));
            final String fTitle = title;
            headRow.setContentDescription(fTitle + t(", terbuka. Ketuk untuk melipat.",
                    ", expanded. Tap to collapse."));
            headRow.setOnClickListener(v -> {
                Ui.haptic(v);
                boolean nowVisible = card.getChildAt(1).getVisibility() != View.VISIBLE;
                for (int j = 1; j < card.getChildCount(); j++)
                    card.getChildAt(j).setVisibility(nowVisible ? View.VISIBLE : View.GONE);
                chevron.setRotation(nowVisible ? 90f : 0f);
                headRow.setContentDescription(fTitle + (nowVisible
                        ? t(", terbuka. Ketuk untuk melipat.", ", expanded. Tap to collapse.")
                        : t(", terlipat. Ketuk untuk membuka.", ", collapsed. Tap to expand.")));
            });
        }
    }

    // ---------- tab Akun ----------
    private void renderAccounts() {
        boolean grid = !"list".equals(Store.setting(this, "layout", "grid"));
        List<Integer> used = Store.orderedUsedSlots(this), free = new ArrayList<>();
        for (int i = 1; i <= Store.SLOT_TOTAL; i++) if (!Store.slotUsed(this, i)) free.add(i);
        int totalUsed = used.size();
        if (!searchQuery.trim().isEmpty()) {
            String q = searchQuery.trim().toLowerCase();
            // Privasi: nama asli tidak bisa dicari/ditebak dari hasil cari.
            used.removeIf(slot -> !(Store.privacyMode(this)
                            ? Store.displayName(this, slot)
                            : Store.slotName(this, slot)).toLowerCase().contains(q)
                    && !Store.displayName(this, slot).toLowerCase().contains(q)
                    && !String.valueOf(slot).equals(q));
        }
        if (!groupFilter.isEmpty()) used.removeIf(slot -> !groupFilter.equals(Store.groupId(this, slot)));
        // D3: kartu ringkas saat mati; saat aktif cukup banner di atas
        // (ketuk banner untuk mematikan), tanpa kartu permanen besar.
        if (!Store.privacyMode(this)) {
            LinearLayout privacyCard = Ui.cardView(this);
            privacyCard.addView(switchRow(t("Mode privasi", "Privacy mode"),
                    false, (b, checked) -> setPrivacy(checked)));
            privacyCard.addView(Ui.muted(this,
                    t("Samarkan nama & foto akun di aplikasi dan widget, mis. saat berbagi layar.",
                            "Mask account names & photos in the app and widgets, e.g. while screen-sharing."),
                    Ui.TYPE_CAPTION));
            content.addView(privacyCard);
        }
        LinearLayout searchCard = Ui.cardView(this);
        searchCard.setPadding(Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_8),
                Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_8));
        LinearLayout searchRow = Ui.row(this);
        // Satu pola kolom cari: permukaan inset Ui (ikut Liquid Glass).
        searchRow.setBackground(Ui.inset(this, Ui.R_BUTTON));
        searchRow.setPadding(Ui.dp(this, Ui.SP_8), 0, Ui.dp(this, Ui.SP_8), 0);
        TextView searchIcon = Ui.icon(this, Ui.I_SEARCH, 16, Ui.muted(this));
        searchRow.addView(searchIcon, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 48)));
        EditText search = new EditText(this);
        search.setHint(t("Cari akun…", "Search accounts…"));
        search.setContentDescription(t("Cari akun", "Search accounts"));
        searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        search.setText(searchQuery);
        search.setSelection(searchQuery.length());
        Ui.input(search);
        search.setBackground(null);
        search.setPadding(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_12));
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                String v = e.toString();
                if (!v.equals(searchQuery)) {
                    searchQuery = v;
                    searchFocusPending = true;
                    int token = ++searchToken; // hanya ketikan terakhir yang render
                    ui.postDelayed(() -> { if (tab == 0 && token == searchToken) render(); }, 350);
                }
            }
        });
        searchRow.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (searchFocusPending) {
            // Render ulang karena ketikan: fokus + kursor kembali ke kolom cari.
            searchFocusPending = false;
            search.post(() -> { search.requestFocus(); search.setSelection(search.getText().length()); });
        }
        searchCard.addView(searchRow);
        content.addView(searchCard);
        content.addView(groupChips());
        TextView head = Ui.muted(this, t("Akun tertaut di perangkat ini", "Accounts linked on this device")
                + " \u00b7 " + totalUsed + "/" + Store.SLOT_TOTAL, Ui.TYPE_CAPTION);
        head.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8),
                Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4));
        content.addView(head);
        // v1.11.0 Quick Create 1-klik + Audit Semua.
        LinearLayout quickRow = Ui.row(this);
        quickRow.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4),
                Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4));
        Button quickCreate = Ui.button(this, t("Buat akun cepat", "Quick create account"), true);
        Ui.setIconText(quickCreate, Ui.I_PLUS, t("Buat akun cepat", "Quick create account"));
        quickCreate.setContentDescription(t(
                "Buat akun cepat: buka slot kosong berikutnya langsung ke login, nama otomatis",
                "Quick create: open the next empty slot straight to sign-in, automatic name"));
        quickCreate.setOnClickListener(v -> quickCreateAccount());
        quickRow.addView(quickCreate, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button auditAll = Ui.button(this, t("Audit semua akun", "Audit all accounts"), false);
        Ui.setIconText(auditAll, Ui.I_SHIELD, t("Audit semua akun", "Audit all accounts"));
        auditAll.setContentDescription(t(
                "Audit semua akun tertaut: sesi, kolom chat, proxy, dan token",
                "Audit all linked accounts: session, chat box, proxy, and tokens"));
        auditAll.setOnClickListener(v -> auditAllAccounts());
        quickRow.addView(auditAll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        content.addView(quickRow);
        if (totalUsed > 0) {
            TextView swipeHint = Ui.muted(this, t(
                    "Geser kartu akun ke kanan untuk favorit, ke kiri untuk menutup tab hangat. Ketuk lama untuk menu.",
                    "Swipe an account card right for favorite, left to close its warm tab. Long-press for the menu."),
                    Ui.TYPE_CAPTION);
            swipeHint.setPadding(Ui.dp(this, Ui.SP_16), 0, Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4));
            content.addView(swipeHint);
        }
        if (grid) {
            GridLayout g = new GridLayout(this);
            g.setColumnCount(Ui.gridColumns(this));
            g.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
            for (int slot : used) g.addView(accountCell(slot));
            content.addView(g);
        } else {
            for (int slot : used) content.addView(accountRow(slot));
        }
        if (used.isEmpty() && totalUsed > 0) {
            content.addView(Ui.emptyState(this, Ui.I_SEARCH,
                    t("Tidak ada hasil", "No results"),
                    t("Tidak ada akun yang cocok dengan pencarian/filter ini.",
                            "No account matches this search/filter."),
                    t("Hapus pencarian & filter", "Clear search & filter"),
                    v -> { searchQuery = ""; groupFilter = ""; render(); }));
        } else if (used.isEmpty()) {
            content.addView(Ui.emptyState(this, Ui.I_USERS,
                    t("Belum ada akun tertaut", "No linked accounts yet"),
                    t("Ketuk Tambahkan akun untuk masuk ke akun Muse pertama.",
                            "Tap Add account to sign in to the first Muse account."),
                    t("Tambahkan akun", "Add account"),
                    v -> { if (!free.isEmpty()) openSlot(free.get(0)); }));
        }
    }

    private View groupChips() {
        LinearLayout wrap = Ui.col(this);
        wrap.setPadding(Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_4));
        // 320dp: 2 chip/baris maks 128dp; 412dp: 3 chip/baris. Tanpa overflow.
        int chipCols = Ui.screenWidthDp(this) >= 412 ? 3 : 2;
        int chipMaxW = Math.max(96, (Ui.screenWidthDp(this) - 64) / chipCols);
        LinearLayout row = Ui.row(this);
        Button all = markChip(Ui.chipButton(this, t("Semua", "All"), groupFilter.isEmpty()),
                t("Semua", "All"), groupFilter.isEmpty());
        all.setOnClickListener(v -> { groupFilter = ""; render(); });
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allLp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
        row.addView(all, allLp);
        JSONArray groups = Store.groups(this);
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            String gid = g.optString("id");
            Button b = markChip(Ui.chipButton(this, g.optString("name", gid), gid.equals(groupFilter)),
                    g.optString("name", gid), gid.equals(groupFilter));
            b.setMaxLines(1);
            b.setMaxWidth(Ui.dp(this, chipMaxW));
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setOnClickListener(v -> { groupFilter = gid.equals(groupFilter) ? "" : gid; render(); });
            b.setOnLongClickListener(v -> { manageGroup(gid, g.optString("name", gid)); return true; });
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
            row.addView(b, glp);
            if (row.getChildCount() >= chipCols) { wrap.addView(row); row = Ui.row(this); }
        }
        Button add = markChip(Ui.chipButton(this, t("Grup", "Group"), false),
                t("Tambah grup", "Add group"), false);
        Ui.setIconText(add, Ui.I_PLUS, t("Grup", "Group"));
        add.setOnClickListener(v -> {
            LinearLayout form = Ui.col(this);
            form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
            EditText input = labeledField(form, t("Nama grup", "Group name"),
                    t("mis. Kerja", "e.g. Work"), "");
            Ui.dialog(this).setTitle(t("Grup baru", "New group")).setView(scrollForm(form))
                    .setPositiveButton(t("Simpan", "Save"), (d, w) -> {
                        String name = input.getText().toString().trim();
                        if (!name.isEmpty()) { groupFilter = Store.groupAdd(this, name); render(); }
                    }).setNegativeButton(t("Batal", "Cancel"), null).show();
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addLp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
        if (row.getChildCount() >= chipCols) { wrap.addView(row); row = Ui.row(this); }
        row.addView(add, addLp);
        wrap.addView(row);
        if (groups.length() > 0)
            wrap.addView(Ui.muted(this, t("Ketuk lama chip grup untuk ganti nama/hapus.",
                    "Long-press a group chip to rename/delete."), Ui.TYPE_CAPTION));
        return wrap;
    }
    private void manageGroup(String gid, String name) {
        Ui.dialog(this).setTitle(name)
                .setItems(new String[]{t("Ganti nama grup", "Rename group"), t("Hapus grup", "Delete group")}, (d, which) -> {
                    if (which == 0) {
                        LinearLayout form = Ui.col(this);
                        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
                        EditText input = labeledField(form, t("Nama grup", "Group name"), "", name);
                        Ui.dialog(this).setTitle(t("Nama grup", "Group name")).setView(scrollForm(form))
                                .setPositiveButton(t("Simpan", "Save"), (d2, w) -> {
                                    Store.groupRename(this, gid, input.getText().toString().trim()); render();
                                }).setNegativeButton(t("Batal", "Cancel"), null).show();
                    } else {
                        android.app.AlertDialog del = Ui.dialog(this)
                                .setTitle(t("Hapus grup ", "Delete group ") + name + "?")
                                .setMessage(t("Grup dihapus; akun di dalamnya tidak ikut terhapus dan menjadi tanpa grup.",
                                        "The group is deleted; its accounts are kept and become ungrouped."))
                                .setPositiveButton(t("Hapus grup", "Delete group"), (d2, w) -> {
                                    Store.groupDelete(this, gid);
                                    if (gid.equals(groupFilter)) groupFilter = "";
                                    render();
                                }).setNegativeButton(t("Batal", "Cancel"), null).create();
                        del.show();
                        Ui.styleDestructive(del);
                    }
                }).show();
    }
    private void assignGroup(int slot) {
        JSONArray groups = Store.groups(this);
        List<String> labels = new ArrayList<>();
        labels.add(t("Tanpa grup", "No group"));
        List<String> ids = new ArrayList<>(); ids.add("");
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            labels.add(g.optString("name", g.optString("id")));
            ids.add(g.optString("id"));
        }
        Ui.dialog(this).setTitle(t("Grup untuk ", "Group for ") + Store.displayName(this, slot))
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    Store.setSlotGroup(this, slot, ids.get(which)); render();
                }).show();
    }

    private String tagName(int color) {
        if (color == 0xFF6C3CE9) return t("Ungu", "Violet");
        if (color == 0xFFDB2777) return t("Merah muda", "Pink");
        if (color == 0xFFF59E0B) return t("Ambar", "Amber"); // D4: serapan resmi
        if (color == 0xFF16A34A) return t("Hijau", "Green");
        if (color == 0xFF0EA5B7) return t("Toska", "Teal");
        if (color == 0xFF2563EB) return t("Biru", "Blue");
        if (color == 0xFFDC2626) return t("Merah", "Red");
        if (color == 0xFF78716C) return t("Abu", "Gray");
        return t("Tanpa tag", "No tag");
    }
    /** Swatch tag sebagai lingkaran berwarna sungguhan, bukan glyph sewarna teks. */
    private View tagSwatch(int color, int sizeDp) {
        TextView dot = new TextView(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(color == 0 ? (Ui.dark(this) ? 0x33FFFFFF : 0xFFE7DED2) : color);
        g.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.dark(this) ? 0x66FFFFFF : 0xFFFFFFFF);
        dot.setBackground(g);
        dot.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, sizeDp), Ui.dp(this, sizeDp)));
        dot.setContentDescription(t("Tag warna ", "Color tag ") + tagName(color));
        return dot;
    }
    private int statusDotColor(int slot) {
        JSONObject w = Store.work(this, slot);
        if (Store.sessionExpired(this, slot)) return dangerColor();
        if (w.optBoolean("working", false)) return Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET;
        if (Store.isWarm(this, slot)) return okColor();
        return Ui.muted(this);
    }
    private View statusDot(int slot) {
        TextView dot = new TextView(this);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(statusDotColor(slot));
        dot.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10));
        lp.setMargins(0, 0, Ui.dp(this, 6), 0);
        dot.setLayoutParams(lp);
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return dot;
    }
    private View accountCell(int slot) {
        FrameLayout wrap = new FrameLayout(this);
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0; lp.height = ViewGroup.LayoutParams.WRAP_CONTENT; // font scale aman
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        lp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
        wrap.setLayoutParams(lp);
        LinearLayout cell = Ui.col(this);
        cell.setGravity(Gravity.CENTER);
        cell.setBackground(Ui.glass(this, Ui.R_CARD));
        cell.setPadding(Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_12),
                Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_12));
        cell.setMinimumHeight(Ui.dp(this, 128));
        cell.setClickable(true); cell.setFocusable(true);
        Ui.roleButton(cell);
        cell.setContentDescription(Store.displayName(this, slot) + ", " + statusLine(slot)
                + t(". Ketuk untuk membuka.", ". Tap to open."));
        FrameLayout avatarWrap = new FrameLayout(this);
        avatarWrap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52)));
        android.widget.ImageView av = Ui.avatar(this, slot, 44);
        av.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams avLp = new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44));
        avLp.gravity = Gravity.CENTER;
        av.setLayoutParams(avLp);
        avatarWrap.addView(av);
        int tag = Store.slotTag(this, slot);
        if (tag != 0) {
            View sw = tagSwatch(tag, 14);
            FrameLayout.LayoutParams swLp = new FrameLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14));
            swLp.gravity = Gravity.BOTTOM | Gravity.END;
            sw.setLayoutParams(swLp);
            avatarWrap.addView(sw);
        }
        cell.addView(avatarWrap);
        TextView name = Ui.text(this, (Store.slotFav(this, slot) ? "★ " : "")
                + Store.displayName(this, slot), Ui.TYPE_BODY, true);
        name.setGravity(Gravity.CENTER); name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_16), 0);
        cell.addView(name, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout statusRow = Ui.row(this);
        statusRow.setGravity(Gravity.CENTER);
        statusRow.addView(statusDot(slot));
        TextView status = Ui.muted(this, statusLine(slot), Ui.TYPE_CAPTION);
        status.setMaxLines(1);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusRow.addView(status);
        cell.addView(statusRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        cell.setOnClickListener(v -> openSlot(slot));
        cell.setOnLongClickListener(v -> { slotMenu(slot); return true; });
        attachSwipe(cell, slot); // D6: swipe sama di kisi dan daftar
        wrap.addView(cell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Button more = Ui.iconButton(this, Ui.I_ELLIPSIS,
                t("Menu akun ", "Account menu for ") + Store.displayName(this, slot), false);
        FrameLayout.LayoutParams moreLp = new FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        moreLp.gravity = Gravity.TOP | Gravity.END;
        more.setLayoutParams(moreLp);
        more.setOnClickListener(v -> slotMenu(slot));
        wrap.addView(more);
        return wrap;
    }
    private View accountRow(int slot) {
        LinearLayout card = Ui.cardView(this);
        LinearLayout row = Ui.row(this);
        FrameLayout avatarWrap = new FrameLayout(this);
        avatarWrap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
        android.widget.ImageView av = Ui.avatar(this, slot, 40);
        av.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams avLp = new FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        avLp.gravity = Gravity.CENTER;
        av.setLayoutParams(avLp);
        avatarWrap.addView(av);
        int tag = Store.slotTag(this, slot);
        if (tag != 0) {
            View sw = tagSwatch(tag, 14);
            FrameLayout.LayoutParams swLp = new FrameLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14));
            swLp.gravity = Gravity.BOTTOM | Gravity.END;
            sw.setLayoutParams(swLp);
            avatarWrap.addView(sw);
        }
        row.addView(avatarWrap);
        LinearLayout texts = Ui.col(this);
        texts.setPadding(Ui.dp(this, Ui.SP_12), 0, 0, 0);
        TextView rowName = Ui.text(this, (Store.slotFav(this, slot) ? "★ " : "")
                + Store.displayName(this, slot), Ui.TYPE_CARD_TITLE, true);
        rowName.setSingleLine(true);
        rowName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(rowName);
        LinearLayout statusRow = Ui.row(this);
        statusRow.addView(statusDot(slot));
        TextView st = Ui.muted(this, statusLine(slot), Ui.TYPE_SMALL);
        st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusRow.addView(st);
        texts.addView(statusRow);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button more = Ui.iconButton(this, Ui.I_ELLIPSIS,
                t("Menu akun ", "Account menu for ") + Store.displayName(this, slot), false);
        more.setOnClickListener(v -> slotMenu(slot));
        row.addView(more);
        card.addView(row);
        card.setClickable(true); card.setFocusable(true);
        Ui.roleButton(card);
        card.setContentDescription(Store.displayName(this, slot) + ", " + statusLine(slot)
                + t(". Ketuk untuk membuka.", ". Tap to open."));
        card.setOnClickListener(v -> openSlot(slot));
        card.setOnLongClickListener(v -> { slotMenu(slot); return true; });
        attachSwipe(card, slot);
        return card;
    }
    /**
     * D6: geser kanan = favorit, kiri = tutup tab hangat, sama di kisi
     * dan daftar. ACTION_CANCEL hanya mengembalikan posisi, tidak pernah
     * mengeksekusi aksi. Klik/scroll vertikal tidak terganggu.
     */
    private void attachSwipe(View target, int slot) {
        final float[] down = {0, 0};
        target.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                down[0] = e.getX(); down[1] = e.getY();
            } else if (e.getAction() == android.view.MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - down[0];
                if (Math.abs(dx) > Ui.dp(this, 24) && Math.abs(dx) > Math.abs(e.getY() - down[1]) * 1.5f)
                    v.setTranslationX(Math.max(-Ui.dp(this, 96), Math.min(Ui.dp(this, 96), dx)));
            } else if (e.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                v.animate().translationX(0f).setDuration(160).start();
            } else if (e.getAction() == android.view.MotionEvent.ACTION_UP) {
                float dx = e.getX() - down[0];
                v.animate().translationX(0f).setDuration(160).start();
                if (Math.abs(dx) > Ui.dp(this, 72)) {
                    Ui.haptic(v);
                    if (dx > 0) {
                        Store.setSlotFav(this, slot, !Store.slotFav(this, slot));
                        toast(Store.slotFav(this, slot)
                                ? t("Disematkan favorit", "Pinned as favorite")
                                : t("Sematan favorit dilepas", "Favorite unpinned"));
                        render();
                    } else if (Store.isWarm(this, slot)) {
                        Intent i = new Intent(BaseAccountActivity.ACTION_CLOSE);
                        i.setPackage(getPackageName()); i.putExtra("slot", slot);
                        sendBroadcast(i);
                        Store.clearWarm(this, slot);
                        toast(t("Tab ditutup", "Tab closed"));
                        ui.postDelayed(this::render, 500);
                    } else toast(t("Tab akun ini tidak hangat.", "This account tab is not warm."));
                    return true;
                }
            }
            return false;
        });
    }
    private String statusLine(int slot) {
        JSONObject w = Store.work(this, slot);
        String base;
        if (Store.sessionExpired(this, slot)) base = t("Sesi kedaluwarsa", "Session expired");
        else if (Store.isWarm(this, slot)) base = w.optBoolean("working", false)
                ? t("Sedang bekerja", "Working") : t("Tab hangat", "Warm tab");
        else if (w.optLong("checkedAt", 0) > 0) base = t("Tertaut", "Linked");
        else base = t("Belum terverifikasi masuk", "Sign-in not verified yet");
        if (!Store.privacyMode(this)) {
            String gid = Store.groupId(this, slot);
            if (!gid.isEmpty()) base += " · " + Store.groupName(this, gid);
        }
        JSONObject p = Store.proxy(this, slot);
        if (p.optBoolean("enabled", false)) {
            base += " · proxy";
            if ("0".equals(Store.setting(this, "proxy_ok_" + slot, "")))
                base += t(" gagal tes", " test failed");
        }
        if (Store.slotDesktop(this, slot)) base += " · desktop";
        int ls = freshLimitState(slot);
        if (ls == Features.LIMIT_OVER) base += " · " + t("di bawah ambang token", "below token threshold");
        else if (ls == Features.LIMIT_NEAR) base += " · " + t("mendekati ambang token", "near token threshold");
        if (!Store.slotNote(this, slot).trim().isEmpty())
            base += " · " + t("ada catatan", "has a note");
        String country = Store.setting(this, "ip_country_" + slot, "");
        if (!country.isEmpty()) base += " · " + country;
        base += " · " + t("kesehatan ", "health ") + Store.healthScore(this, slot) + "/100";
        return base;
    }
    /** v1.11.0 Quick Create: slot kosong berikutnya langsung ke login. */
    private void quickCreateAccount() {
        boolean[] used = new boolean[Store.SLOT_TOTAL];
        for (int i = 1; i <= Store.SLOT_TOTAL; i++) used[i - 1] = Store.slotUsed(this, i);
        int slot = Features.nextEmptySlot(used);
        if (slot < 0) {
            toast(t("Semua 20 slot sudah terpakai", "All 20 slots are in use"));
            return;
        }
        if (Store.slotName(this, slot).trim().isEmpty()
                || Store.slotName(this, slot).startsWith("Akun "))
            Store.setSlotName(this, slot, t("Akun ", "Account ") + slot);
        toast(t("Slot ", "Slot ") + slot
                + t(" dibuka untuk login akun baru", " opened for new account sign-in"));
        openSlot(slot);
    }
    /** v1.11.0 Audit Semua: job usage semua akun lalu laporan ringkas. */
    private void auditAllAccounts() {
        List<Integer> targets = usedSlots();
        if (targets.isEmpty()) {
            toast(t("Belum ada akun tertaut", "No linked accounts yet"));
            return;
        }
        String id = startJob("usage", "", targets);
        if (id.isEmpty()) return;
        toast(t("Mengaudit ", "Auditing ") + targets.size()
                + t(" akun… laporan tampil sesudah selesai",
                        " accounts… report shows when done"));
        waitJobThen(id, () -> Ui.dialog(this)
                .setTitle(t("Audit semua akun", "Audit all accounts"))
                .setMessage(Extras.auditReport(this, targets)
                        + "\n\n" + t(
                        "Skor dari sinyal terbaca terakhir; akun yang halamannya belum sempat diperiksa tampil apa adanya.",
                        "Scores use the latest readable signals; accounts not yet checked show as-is."))
                .setPositiveButton(t("Tutup", "Close"), null).show());
    }
    private void openSlot(int slot) { openSlot(slot, false); }
    private void openSlot(int slot, boolean relogin) {
        Intent i = new Intent(this, Store.accClass(slot));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra("from_app", true);
        if (relogin) i.putExtra("relogin", true);
        startActivity(i);
    }
    /** Menu akun berkelompok; Reset terpisah di kelompok terakhir. */
    private void slotMenu(int slot) {
        String[] groups = {
            t("Buka akun", "Open account"),
            t("Buka untuk masuk ulang", "Open to sign in again"),
            t("Nama, favorit & urutan", "Name, favorite & order"),
            t("Grup & tag warna", "Group & color tag"),
            t("Proxy & ambang token", "Proxy & token threshold"),
            t("Avatar, desktop & pintasan", "Avatar, desktop & shortcut"),
            t("Salin pengaturan ke akun lain", "Copy settings to another account"),
            t("Catatan & riwayat akun", "Account note & history"),
            t("Reset akun (hapus login)…", "Reset account (delete login)…"),
        };
        Ui.dialog(this).setTitle(Store.displayName(this, slot) + " · " + statusLine(slot))
                .setItems(groups, (d, which) -> {
                    switch (which) {
                        case 0: openSlot(slot); break;
                        case 1:
                            toast(t("Membuka akun untuk masuk ulang. Status berubah sesudah halaman terbaca masuk.",
                                    "Opening the account to sign in again. Status changes after the page is read as signed in."));
                            openSlot(slot, true); break;
                        case 2: slotSubMenu(slot, new String[]{
                                t("Ganti nama akun", "Rename account"),
                                Store.slotFav(this, slot) ? t("Lepas sematan favorit", "Unpin favorite")
                                        : t("Sematkan favorit", "Pin favorite"),
                                t("Naikkan urutan", "Move up"),
                                t("Turunkan urutan", "Move down")},
                                new Runnable[]{() -> renameSlot(slot),
                                        () -> { Store.setSlotFav(this, slot, !Store.slotFav(this, slot)); render(); },
                                        () -> moveSlot(slot, -1), () -> moveSlot(slot, 1)}); break;
                        case 3: slotSubMenu(slot, new String[]{
                                t("Grup akun", "Account group"), t("Tag warna", "Color tag")},
                                new Runnable[]{() -> assignGroup(slot), () -> tagDialog(slot)}); break;
                        case 4: slotSubMenu(slot, new String[]{
                                t("Proxy akun ini", "Proxy for this account"),
                                t("Ambang sisa token", "Low-token threshold")},
                                new Runnable[]{() -> proxyDialog("slot" + slot, Store.displayName(this, slot)),
                                        () -> limitDialog(slot)}); break;
                        case 5: slotSubMenu(slot, new String[]{
                                t("Pasang avatar khusus", "Set custom avatar"),
                                t("Hapus avatar khusus", "Remove custom avatar"),
                                Store.slotDesktop(this, slot) ? t("Matikan mode desktop", "Turn off desktop mode")
                                        : t("Nyalakan mode desktop", "Turn on desktop mode"),
                                t("Tambah pintasan di launcher", "Add launcher shortcut")},
                                new Runnable[]{() -> pickAvatar(slot),
                                        () -> { Store.customAvatarFile(this, slot).delete(); render(); },
                                        () -> { Store.setSlotDesktop(this, slot, !Store.slotDesktop(this, slot));
                                                toast(t("Mode desktop diubah. Buka ulang akun agar berlaku.",
                                                        "Desktop mode changed. Reopen the account to apply."));
                                                render(); },
                                        () -> pinShortcut(slot)}); break;
                        case 6: copySettingsDialog(slot); break;
                        case 7: noteDialog(slot); break;
                        case 8: confirmReset(slot); break;
                    }
                }).show();
    }
    private void slotSubMenu(int slot, String[] items, Runnable[] actions) {
        Ui.dialog(this).setTitle(Store.displayName(this, slot))
                .setItems(items, (d, which) -> actions[which].run()).show();
    }
    private void tagDialog(int slot) {
        int[] colors = {0, 0xFF6C3CE9, 0xFFDB2777, 0xFFF59E0B, 0xFF16A34A,
                0xFF0EA5B7, 0xFF2563EB, 0xFFDC2626, 0xFF78716C};
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        for (int color : colors) {
            LinearLayout row = Ui.row(this);
            row.setMinimumHeight(Ui.dp(this, 48));
            row.setClickable(true); row.setFocusable(true);
            boolean selected = Store.slotTag(this, slot) == color;
            row.setSelected(selected);
            row.setContentDescription(tagName(color)
                    + (selected ? t(", terpilih", ", selected") : ""));
            row.addView(tagSwatch(color, 24));
            TextView lab = Ui.text(this, "  " + tagName(color), 15, selected);
            row.addView(lab, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (selected) row.addView(Ui.icon(this, Ui.I_CHECK, 16,
                    Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET));
            row.setOnClickListener(v -> {
                Store.setSlotTag(this, slot, color);
                if (holder[0] != null) holder[0].dismiss();
                render();
            });
            form.addView(row);
        }
        holder[0] = Ui.dialog(this).setTitle(t("Tag warna ", "Color tag ") + Store.displayName(this, slot))
                .setView(scrollForm(form))
                .setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    private void moveSlot(int slot, int dir) {
        List<Integer> order = Store.orderedUsedSlots(this);
        List<Integer> moved = Features.moveInOrder(order, slot, dir);
        if (moved.equals(order)) {
            toast(dir < 0 ? t("Sudah paling atas.", "Already at the top.")
                    : t("Sudah paling bawah.", "Already at the bottom."));
            return;
        }
        Store.setSlotOrder(this, moved);
        render();
    }
    private void limitDialog(int slot) {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        form.addView(Ui.muted(this, t("Ambang sisa token dari data pemakaian segar (maks. 24 jam). Data basi dianggap belum diketahui. Kosong/0 = tanpa ambang.",
                "Low-token threshold from fresh usage data (max. 24 hours old). Stale data counts as unknown. Empty/0 = no threshold."), 13));
        EditText input = labeledField(form, t("Ambang sisa token", "Low-token threshold"),
                t("mis. 50.000", "e.g. 50,000"), "");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        long cur = Store.slotLimit(this, slot);
        if (cur > 0) input.setText(String.valueOf(cur));
        Switch skip = addSwitchRow(form,
                t("Lewati otomatis dari Broadcast/Talk/Rantai saat di bawah ambang",
                        "Auto-skip from Broadcast/Talk/Chain when below the threshold"),
                Store.slotLimitSkip(this, slot), null);
        Ui.dialog(this).setTitle(t("Ambang sisa token ", "Low-token threshold ") + Store.displayName(this, slot))
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan", "Save"), (d, w) -> {
                    long limit = Features.parseTokens(input.getText().toString().trim());
                    Store.setSlotLimit(this, slot, Math.max(0, limit));
                    Store.setSlotLimitSkip(this, slot, skip.isChecked());
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    private void copySettingsDialog(int from) {
        List<Integer> targets = new ArrayList<>();
        for (int i = 1; i <= Store.SLOT_TOTAL; i++) if (i != from) targets.add(i);
        String[] labels = new String[targets.size()];
        for (int i = 0; i < targets.size(); i++) {
            int slot = targets.get(i);
            labels[i] = Store.displayName(this, slot)
                    + (Store.slotUsed(this, slot) ? "" : t(" (kosong)", " (empty)"));
        }
        Ui.dialog(this).setTitle(t("Salin pengaturan ", "Copy settings from ")
                        + Store.displayName(this, from) + t(" ke…", " to…"))
                .setMessage(t("Ikut tersalin: grup, tag warna, mode desktop, ambang token beserta lewati-otomatisnya, proxy akun, dan daftar giliran proxy termasuk kata sandi proxy. Tidak ikut: nama, avatar, favorit, urutan, dan sesi login.",
                        "Copied: group, color tag, desktop mode, token threshold with its auto-skip setting, account proxy, and the proxy rotation list including proxy passwords. Not copied: name, avatar, favorite, order, and login session."))
                .setItems(labels, (d, which) -> {
                    int to = targets.get(which);
                    Store.copySlotSettings(this, from, to);
                    toast(t("Pengaturan tersalin ke ", "Settings copied to ") + Store.displayName(this, to));
                    render();
                }).show();
    }
    /** Catatan bebas per akun + riwayat kejadian slot (v1.7.0). */
    private void noteDialog(int slot) {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText note = labeledField(form, t("Catatan akun ini", "Note for this account"),
                t("mis. akun kerja, perbarui tiap Senin", "e.g. work account, renew every Monday"),
                Store.slotNote(this, slot));
        note.setSingleLine(false);
        note.setMinLines(2);
        note.setMaxLines(5);
        note.setGravity(Gravity.TOP | Gravity.START);
        form.addView(Ui.text(this, t("Riwayat kejadian", "Event history"), Ui.TYPE_BODY, true));
        JSONArray events = Store.slotEvents(this, slot);
        if (events == null || events.length() == 0) {
            form.addView(Ui.muted(this, t("Belum ada kejadian tercatat untuk akun ini.",
                    "No events recorded for this account yet."), 13));
        } else {
            int shown = 0;
            // slotEvents: terbaru dulu, entri {slot,type,detail,at}.
            for (int i = 0; i < events.length() && shown < 30; i++, shown++) {
                Object raw = events.opt(i);
                String line;
                if (raw instanceof JSONObject) {
                    JSONObject e = (JSONObject) raw;
                    long at = e.optLong("at", e.optLong("time", e.optLong("ts", 0)));
                    String type = e.optString("type", "");
                    String detail = e.optString("detail", e.optString("text",
                            e.optString("msg", e.optString("label", ""))));
                    String label = type.isEmpty() ? "" : Features.slotEventLabel(type, Store.en(this));
                    String text = label.isEmpty() ? detail
                            : detail.isEmpty() ? label : label + " — " + detail;
                    if (text.isEmpty()) text = e.toString();
                    line = (at > 0 ? stamp(at) + " · " : "") + text;
                } else {
                    line = String.valueOf(raw);
                }
                TextView ev = Ui.muted(this, "• " + line, 13);
                ev.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
                form.addView(ev);
            }
            if (events.length() > shown)
                form.addView(Ui.muted(this, t("…dan ", "…and ") + (events.length() - shown)
                        + t(" kejadian lebih lama.", " older events."), 12));
        }
        Ui.dialog(this).setTitle(t("Catatan & riwayat ", "Note & history ")
                        + Store.displayName(this, slot))
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan catatan", "Save note"), (d, w) -> {
                    Store.setSlotNote(this, slot, note.getText().toString().trim());
                    toast(t("Catatan tersimpan", "Note saved"));
                    render();
                })
                .setNeutralButton(t("Hapus riwayat", "Clear history"), (d, w) ->
                        Ui.dialog(this).setTitle(t("Hapus riwayat akun ini?",
                                        "Clear this account's history?"))
                                .setMessage(t("Seluruh riwayat kejadian akun ini dihapus. Catatan dan sesi login tidak berubah.",
                                        "All recorded events for this account are deleted. The note and login session do not change."))
                                .setPositiveButton(t("Hapus riwayat", "Clear history"), (d2, w2) -> {
                                    Store.clearSlotEvents(this, slot);
                                    toast(t("Riwayat dihapus", "History cleared"));
                                })
                                .setNegativeButton(t("Batal", "Cancel"), null).show())
                .setNegativeButton(t("Tutup", "Close"), null).show();
    }
    private void renameSlot(int slot) {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        // Prefill nama ASLI: menyimpan nama tersamar akan menimpa nama akun.
        EditText input = labeledField(form, t("Nama akun", "Account name"), "",
                Store.slotName(this, slot));
        if (Store.privacyMode(this))
            form.addView(Ui.muted(this, t(
                    "Mode privasi aktif: nama asli hanya tampil di dialog ini.",
                    "Privacy mode is on: the real name shows only in this dialog."), 12));
        Ui.dialog(this).setTitle(t("Nama akun", "Account name")).setView(scrollForm(form))
                .setPositiveButton(t("Simpan", "Save"), (d, w) -> {
                    Store.setSlotName(this, slot, input.getText().toString().trim());
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    private void confirmReset(int slot) {
        android.app.AlertDialog dlg = Ui.dialog(this)
                .setTitle(t("Reset ", "Reset ") + Store.displayName(this, slot) + "?")
                .setMessage(t("Semua data login, cookie, dan penyimpanan akun ini akan dihapus. Akun lain tidak terpengaruh.",
                        "All login data, cookies, and storage for this account will be deleted. Other accounts are not affected."))
                .setPositiveButton(t("Reset akun", "Reset account"), (d, w) -> {
                    // Penanda reset tertunda: bila proses slot mati dan broadcast
                    // tidak sampai, cookie/storage dibersihkan sebelum halaman
                    // dimuat saat slot dibuka berikutnya.
                    Store.setPendingReset(this, slot, true);
                    Intent i = new Intent(BaseAccountActivity.ACTION_RESET);
                    i.setPackage(getPackageName()); i.putExtra("slot", slot);
                    sendBroadcast(i);
                    Store.setSlotUsed(this, slot, false);
                    Store.clearWarm(this, slot);
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).create();
        dlg.show();
        Ui.styleDestructive(dlg);
    }
    private void pickAvatar(int slot) {
        pendingAvatarSlot = slot;
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*"); pick.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(pick, t("Pilih gambar", "Choose image")), 51);
    }

    private boolean usageJobRunning() {
        JSONObject st = Store.json(this, "job_status.json");
        return "usage".equals(st.optString("mode", ""))
                && !"done".equals(st.optString("state", ""))
                && !st.optString("state", "").isEmpty();
    }

    // ---------- tab Monitor ----------
    private void renderMonitor() {
        LinearLayout card = Ui.cardView(this);
        card.addView(Ui.text(this, t("Pemakaian & status akun", "Account usage & status"), 17, true));
        card.addView(Ui.muted(this, t("Pemakaian dibaca dari bagian pemakaian di halaman Muse tiap akun. Bila tidak terbaca atau datanya basi (lebih dari 24 jam), ditampilkan apa adanya. Skor kesehatan 0–100 dari: tertaut, sesi hidup, tab hangat, proxy, dan ambang token; sinyal yang belum dicek tidak dihitung sebagai sehat.",
                "Usage is read from the Usage part on each account's Muse page. Unreadable or stale data (over 24 hours old) is shown as-is. Health score 0–100 from: linked, live session, warm tab, proxy, and token threshold; unchecked signals do not count as healthy."), 13));
        LinearLayout row = Ui.row(this);
        boolean syncing = usageJobRunning();
        Button syncAll = Ui.button(this, syncing
                ? t("Menyinkronkan…", "Syncing…") : t("Sinkronkan semua", "Sync all"), true);
        Ui.setIconText(syncAll, Ui.I_SYNC, syncing
                ? t("Menyinkronkan…", "Syncing…") : t("Sinkronkan semua", "Sync all"));
        syncAll.setEnabled(!syncing);
        syncAll.setAlpha(syncing ? 0.55f : 1f);
        syncAll.setOnClickListener(v -> { syncJobId = startJob("usage", "", usedSlots()); render(); });
        row.addView(syncAll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        Button diag = Ui.button(this, t("Diagnostik", "Diagnostics"), false);
        diag.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        row.addView(diag, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);
        Button log = Ui.button(this, t("Log unduhan", "Download log"), false);
        Ui.setIconText(log, Ui.I_DOWNLOAD, t("Log unduhan", "Download log"));
        log.setOnClickListener(v -> startActivity(new Intent(this, DownloadLogActivity.class)));
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        logLp.setMargins(0, Ui.dp(this, 2), 0, Ui.dp(this, 4));
        log.setLayoutParams(logLp);
        card.addView(log);
        card.addView(switchRow(t("Notifikasi pesan baru (tab hangat)", "New-message notifications (warm tabs)"),
                "1".equals(Store.setting(this, "acc_notify", "0")), (b, checked) -> {
                    if (checked && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 61);
                    Store.setSetting(this, "acc_notify", checked ? "1" : "0");
                }));
        card.addView(switchRow(t("Sinkron pemakaian otomatis (tab hangat)", "Auto-sync usage (warm tabs)"),
                "1".equals(Store.setting(this, "usage_auto", "0")), (b, checked) -> {
                    Store.setSetting(this, "usage_auto", checked ? "1" : "0");
                    if (checked) maybeAutoSyncUsage();
                }));
        card.addView(choiceRow(t("Interval sinkron otomatis", "Auto-sync interval"), new String[][]{
                {"15", "15 " + t("menit", "min")}, {"30", "30 " + t("menit", "min")}, {"60", "60 " + t("menit", "min")}}, "usage_auto_min", "30"));
        content.addView(card);
        View queueCard = queueHealthCard();
        if (queueCard != null) content.addView(queueCard);
        content.addView(statsCard());

        List<Integer> used = usedSlots();
        if (used.isEmpty()) {
            content.addView(Ui.emptyState(this, Ui.I_GAUGE,
                    t("Belum ada akun yang masuk", "No signed-in accounts yet"),
                    t("Masuk ke akun Muse dulu, lalu pemakaiannya terbaca di sini.",
                            "Sign in to a Muse account first, then its usage shows here."),
                    t("Ke tab Akun", "Go to Accounts"),
                    v -> { tab = 0; render(); }));
        }
        for (int slot : used) {
            LinearLayout c = Ui.cardView(this);
            LinearLayout r = Ui.row(this);
            r.addView(Ui.avatar(this, slot, 40));
            LinearLayout texts = Ui.col(this);
            texts.setPadding(Ui.dp(this, 12), 0, 0, 0);
            TextView acctName = Ui.text(this, Store.displayName(this, slot), Ui.TYPE_CARD_TITLE, true);
            acctName.setSingleLine(true);
            acctName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(acctName);
            texts.addView(Ui.muted(this, statusLine(slot), 13));
            r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button sync = Ui.button(this, syncing
                    ? t("Menyinkronkan…", "Syncing…") : t("Baca pemakaian", "Read usage"), false);
            sync.setEnabled(!syncing);
            sync.setAlpha(syncing ? 0.55f : 1f);
            sync.setOnClickListener(v -> { syncJobId = startJob("usage", "", List.of(slot)); render(); });
            r.addView(sync);
            c.addView(r);
            JSONObject u = Store.usage(this, slot);
            if (u.length() == 0) {
                c.addView(Ui.muted(this, t("Pemakaian belum terbaca. Ketuk Baca pemakaian.", "Usage not read yet. Tap Read usage."), 13));
            } else if (!u.optBoolean("ok", false)) {
                String det = u.optString("detail", "");
                c.addView(Ui.muted(this, (det.isEmpty()
                        ? t("Pemakaian belum terbaca dari halaman akun", "Usage could not be read from the account page")
                        : det) + " · " + stamp(u.optLong("at", 0)), 13));
            } else {
                String summary = u.optString("summary", "");
                if (!u.optString("tokensLeft", "").isEmpty())
                    c.addView(Ui.text(this, t("Token ekstra tersisa: ", "Extra tokens left: ") + u.optString("tokensLeft"), 14, true));
                if (u.has("extraUsedPct"))
                    c.addView(Ui.muted(this, t("Token ekstra terpakai: ", "Extra tokens used: ")
                            + String.format(java.util.Locale.US, "%.1f%%", u.optDouble("extraUsedPct")), 13));
                if (u.has("weeklyUsedPct"))
                    c.addView(Ui.muted(this, t("Batas mingguan terpakai: ", "Weekly limit used: ")
                            + String.format(java.util.Locale.US, "%.1f%%", u.optDouble("weeklyUsedPct")), 13));
                if (!u.optString("plan", "").isEmpty())
                    c.addView(Ui.muted(this, t("Paket: ", "Plan: ") + u.optString("plan"), 13));
                if (!u.optString("extraExpiry", "").isEmpty())
                    c.addView(Ui.muted(this, t("Token ekstra: ", "Extra tokens: ") + u.optString("extraExpiry"), 13));
                if (!u.optString("weeklyReset", "").isEmpty())
                    c.addView(Ui.muted(this, t("Batas mingguan reset: ", "Weekly limit resets: ") + u.optString("weeklyReset"), 13));
                if (!summary.isEmpty()) c.addView(Ui.muted(this, summary, 12));
                c.addView(Ui.muted(this, t("Terakhir diperbarui: ", "Last updated: ") + stamp(u.optLong("at", 0))
                        + (usageFresh(u) ? "" : t(" · data basi", " · stale data")), 12));
                int ls = freshLimitState(slot);
                if (Store.slotLimit(this, slot) > 0) {
                    String limitLine = t("Ambang sisa token: ", "Low-token threshold: ")
                            + Features.formatTokens(Store.slotLimit(this, slot), Store.en(this))
                            + (Store.slotLimitSkip(this, slot)
                                ? t(" · lewati otomatis aktif", " · auto-skip on") : "")
                            + (ls == Features.LIMIT_OVER
                                ? t(" · DI BAWAH AMBANG", " · BELOW THRESHOLD")
                                : ls == Features.LIMIT_NEAR
                                ? t(" · mendekati ambang", " · near threshold")
                                : ls == Features.LIMIT_OK ? t(" · aman", " · ok")
                                : t(" · belum diketahui (data basi/belum terbaca)", " · unknown (stale/not read yet)"));
                    TextView lt = Ui.text(this, limitLine, 13, ls >= Features.LIMIT_NEAR);
                    if (ls == Features.LIMIT_OVER) lt.setTextColor(dangerColor());
                    else if (ls == Features.LIMIT_NEAR) lt.setTextColor(warnColor());
                    c.addView(lt);
                }
                String warn = usageWarning(u);
                if (!warn.isEmpty()) {
                    LinearLayout wr = Ui.row(this);
                    wr.addView(Ui.icon(this, Ui.I_WARN, 14, warnColor()));
                    TextView wt = Ui.text(this, "  " + warn, 13, true);
                    wt.setTextColor(warnColor());
                    wr.addView(wt);
                    c.addView(wr);
                }
            }
            JSONArray hist = Store.usageHistory(this, slot);
            if (hist.length() > 1) c.addView(accountChart(slot, hist));
            if (hist.length() > 1) {
                c.addView(Ui.muted(this, t("Riwayat pemakaian", "Usage history"), 13));
                for (int hi = hist.length() - 1; hi >= Math.max(0, hist.length() - 5); hi--) {
                    JSONObject h = hist.optJSONObject(hi);
                    if (h == null) continue;
                    c.addView(Ui.muted(this, "• " + stamp(h.optLong("at", 0))
                            + (h.optString("tokensLeft", "").isEmpty() ? ""
                                : " · " + t("token tersisa ", "tokens left ") + h.optString("tokensLeft")), 12));
                }
            }
            content.addView(c);
        }
    }

    /** Statistik gabungan: total token tersisa, akun paling aktif, grafik snapshot 7 hari. */
    private View statsCard() {
        LinearLayout card = Ui.cardView(this);
        card.addView(Ui.text(this, t("Statistik gabungan", "Combined statistics"), 17, true));
        long totalTokens = 0; int known = 0; int stale = 0;
        int mostActive = -1; int mostSnaps = -1;
        long[] perDay = new long[7];
        java.util.Calendar cal0 = java.util.Calendar.getInstance();
        cal0.set(java.util.Calendar.HOUR_OF_DAY, 0); cal0.set(java.util.Calendar.MINUTE, 0);
        cal0.set(java.util.Calendar.SECOND, 0); cal0.set(java.util.Calendar.MILLISECOND, 0);
        long todayStart = cal0.getTimeInMillis();
        for (int slot : usedSlots()) {
            JSONObject u = Store.usage(this, slot);
            long tok = Features.parseTokens(u.optString("tokensLeft", ""));
            if (tok >= 0 && usageFresh(u)) { totalTokens += tok; known++; }
            else if (tok >= 0) stale++;
            JSONArray hist = Store.usageHistory(this, slot);
            if (hist.length() > mostSnaps) { mostSnaps = hist.length(); mostActive = slot; }
            for (int i = 0; i < hist.length(); i++) {
                JSONObject h = hist.optJSONObject(i);
                if (h == null) continue;
                long at = h.optLong("at", 0);
                java.util.Calendar ca = java.util.Calendar.getInstance();
                ca.setTimeInMillis(at);
                ca.set(java.util.Calendar.HOUR_OF_DAY, 0); ca.set(java.util.Calendar.MINUTE, 0);
                ca.set(java.util.Calendar.SECOND, 0); ca.set(java.util.Calendar.MILLISECOND, 0);
                int dayIdx = 6 - (int) Math.round((todayStart - ca.getTimeInMillis()) / 86400000.0);
                if (dayIdx >= 0 && dayIdx < 7) perDay[dayIdx]++;
            }
        }
        card.addView(Ui.muted(this, t("Total token ekstra tersisa (", "Total extra tokens left (")
                + Store.countLabel(this, known, "akun data segar",
                        "account with fresh data", "accounts with fresh data")
                + (stale > 0 ? ", " + Store.countLabel(this, stale, "basi tidak dihitung",
                        "stale excluded", "stale excluded") : "")
                + "): " + (known > 0 ? Features.formatTokens(totalTokens, Store.en(this)) : "-"), 14));
        if (mostActive > 0 && mostSnaps > 0)
            card.addView(Ui.muted(this, t("Paling aktif terpantau: ", "Most active observed: ")
                    + Store.displayName(this, mostActive) + " · "
                    + Store.countLabel(this, mostSnaps, "snapshot pemakaian",
                            "usage snapshot", "usage snapshots"), 14));
        else
            card.addView(Ui.muted(this, t("Belum ada data pemakaian.", "No usage data yet."), 14));
        long snapTotal = 0;
        for (long v : perDay) snapTotal += v;
        if (snapTotal == 0) {
            card.addView(Ui.muted(this, t("Belum ada snapshot pemakaian 7 hari terakhir.",
                    "No usage snapshots in the last 7 days yet."), 13));
            Button csv0 = Ui.button(this, t("Ekspor CSV riwayat pemakaian", "Export usage history CSV"), false);
            csv0.setOnClickListener(v -> exportUsageCsv());
            card.addView(csv0);
            return card;
        }
        card.addView(Ui.muted(this, t("Snapshot pemakaian 7 hari terakhir", "Usage snapshots, last 7 days"), 13));
        // grafik batang: angka di atas batang, nama hari di bawah (12sp)
        final long[] days = perDay;
        final String[] dayNames = new String[7];
        String[] idDays = {"Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab"};
        String[] enDays = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        for (int i = 0; i < 7; i++) {
            java.util.Calendar cd = java.util.Calendar.getInstance();
            cd.setTimeInMillis(todayStart - (6L - i) * 86400_000L);
            int dow = cd.get(java.util.Calendar.DAY_OF_WEEK) - 1;
            dayNames[i] = t(idDays[dow], enDays[dow]);
        }
        View chart = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas cv) {
                super.onDraw(cv);
                long max = 1;
                for (long v : days) max = Math.max(max, v);
                android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                android.graphics.Paint label = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                label.setColor(Ui.muted(MainActivity.this));
                label.setTextSize(android.util.TypedValue.applyDimension(
                        android.util.TypedValue.COMPLEX_UNIT_SP, 12,
                        getResources().getDisplayMetrics()));
                label.setTextAlign(android.graphics.Paint.Align.CENTER);
                float w = getWidth(), h = getHeight();
                float slotW = w / 7f;
                for (int i = 0; i < 7; i++) {
                    float barH = Math.max(Ui.dp(MainActivity.this, 3),
                            (h - Ui.dp(MainActivity.this, 44)) * days[i] / (float) max);
                    paint.setColor(i == 6 ? Ui.VIOLET : (Ui.dark(MainActivity.this) ? 0x800284C7 : 0xFFBAE6FD));
                    float left = i * slotW + slotW * 0.22f;
                    float right = (i + 1) * slotW - slotW * 0.22f;
                    float base = h - Ui.dp(MainActivity.this, 20);
                    cv.drawRoundRect(left, base - barH, right, base,
                            Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 5), paint);
                    cv.drawText(String.valueOf(days[i]), i * slotW + slotW / 2f,
                            base - barH - Ui.dp(MainActivity.this, 4), label);
                    cv.drawText(dayNames[i], i * slotW + slotW / 2f,
                            h - Ui.dp(MainActivity.this, 4), label);
                }
            }
        };
        chart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 84)));
        chart.setContentDescription(t("Grafik snapshot pemakaian 7 hari", "7-day usage snapshot chart"));
        card.addView(chart);
        Button csv = Ui.button(this, t("Ekspor CSV riwayat pemakaian", "Export usage history CSV"), false);
        csv.setOnClickListener(v -> exportUsageCsv());
        card.addView(csv);
        return card;
    }

    /** Grafik batang sisa token per akun dari snapshot riwayat (maks 14 titik). */
    private View accountChart(int slot, JSONArray hist) {
        List<Long> vals = new ArrayList<>();
        for (int i = 0; i < hist.length(); i++) {
            JSONObject h = hist.optJSONObject(i);
            long v = h == null ? -1 : Features.parseTokens(h.optString("tokensLeft", ""));
            if (v >= 0) vals.add(v);
        }
        if (vals.size() > 14) vals = vals.subList(vals.size() - 14, vals.size());
        final List<Long> data = vals;
        LinearLayout wrap = Ui.col(this);
        wrap.addView(Ui.muted(this, t("Grafik sisa token ", "Tokens-left chart ")
                + Store.displayName(this, slot), 13));
        long chartMax = 0;
        for (long v : data) chartMax = Math.max(chartMax, v);
        if (data.size() < 2 || chartMax == 0) {
            wrap.addView(Ui.muted(this, data.isEmpty()
                    ? t("Belum ada snapshot sisa token.", "No tokens-left snapshots yet.")
                    : t("Sisa token terakhir: ", "Latest tokens left: ")
                            + Features.formatTokens(data.get(data.size() - 1), Store.en(this)), 12));
            return wrap;
        }
        wrap.addView(Ui.muted(this, t("Awal ", "First ")
                + Features.formatTokens(data.get(0), Store.en(this))
                + t(" · terakhir ", " · latest ")
                + Features.formatTokens(data.get(data.size() - 1), Store.en(this))
                + t(" · tertinggi ", " · highest ")
                + Features.formatTokens(chartMax, Store.en(this)), 12));
        View chart = new View(this) {
            @Override protected void onDraw(android.graphics.Canvas cv) {
                super.onDraw(cv);
                long max = 1;
                for (long v : data) max = Math.max(max, v);
                android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
                float w = getWidth(), h = getHeight();
                float slotW = w / data.size();
                for (int i = 0; i < data.size(); i++) {
                    float barH = Math.max(Ui.dp(MainActivity.this, 3),
                            (h - Ui.dp(MainActivity.this, 8)) * data.get(i) / (float) max);
                    paint.setColor(i == data.size() - 1 ? Ui.VIOLET
                            : (Ui.dark(MainActivity.this) ? 0x800284C7 : 0xFFBAE6FD));
                    float left = i * slotW + slotW * 0.2f;
                    float right = (i + 1) * slotW - slotW * 0.2f;
                    cv.drawRoundRect(left, h - barH, right, h,
                            Ui.dp(MainActivity.this, 4), Ui.dp(MainActivity.this, 4), paint);
                }
            }
        };
        chart.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 64)));
        chart.setContentDescription(t("Grafik sisa token ", "Tokens-left chart ") + Store.displayName(this, slot)
                + t(", terakhir ", ", latest ")
                + Features.formatTokens(data.get(data.size() - 1), Store.en(this)));
        wrap.addView(chart);
        return wrap;
    }
    /** Ekspor CSV riwayat pemakaian semua akun via SAF. */
    private void exportUsageCsv() {
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        create.addCategory(Intent.CATEGORY_OPENABLE);
        create.setType("text/csv");
        create.putExtra(Intent.EXTRA_TITLE, t("remuse-pemakaian.csv", "remuse-usage.csv"));
        startActivityForResult(create, 74);
    }
    private String usageCsvText() {
        List<String[]> rows = new ArrayList<>();
        rows.add(Store.en(this)
                ? new String[]{"account", "slot", "time_iso", "tokens_left", "weekly_reset", "summary"}
                : new String[]{"akun", "slot", "waktu_iso", "token_tersisa", "reset_mingguan", "ringkasan"});
        java.text.SimpleDateFormat iso = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        for (int slot : usedSlots()) {
            JSONArray hist = Store.usageHistory(this, slot);
            for (int i = 0; i < hist.length(); i++) {
                JSONObject h = hist.optJSONObject(i);
                if (h == null) continue;
                rows.add(new String[]{Store.displayName(this, slot), String.valueOf(slot), // privasi: nama tersamar di CSV
                        iso.format(new Date(h.optLong("at", 0))),
                        h.optString("tokensLeft", ""), h.optString("weeklyReset", ""),
                        h.optString("summary", "")});
            }
        }
        // Netralkan formula spreadsheet (= + - @) di sel teks (A24).
        for (int r = 1; r < rows.size(); r++)
            for (int c = 0; c < rows.get(r).length; c++) {
                String v = rows.get(r)[c];
                if (v != null && !v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0)
                    rows.get(r)[c] = "'" + v;
            }
        return Features.usageCsv(rows);
    }
    private String stamp(long at) {
        return Features.formatStamp(at, Store.en(this));
    }
    private List<Integer> usedSlots() {
        return Store.orderedUsedSlots(this);
    }
    String startJob(String mode, String message, List<Integer> targets) {
        // Dedup target: akun yang sama tidak dikirimi dua kali.
        List<Integer> dedup = new ArrayList<>();
        for (int slot : targets) if (!dedup.contains(slot)) dedup.add(slot);
        if (dedup.isEmpty()) { toast(t("Belum ada akun tertaut", "No linked accounts yet")); return ""; }
        String id = Jobs.start(this, mode, message, dedup);
        if (id == null) {
            // A2: antrean penuh bukan terkirim; pemanggil mempertahankan
            // draft/berkasnya karena return "" (bukan NPE, bukan sukses palsu).
            toast(t("Antrean pekerjaan penuh. Tunggu pekerjaan berjalan selesai, lalu coba lagi; isian Anda tidak hilang.",
                    "The job queue is full. Wait for running jobs to finish, then try again; your input is kept."));
            return "";
        }
        toast(Jobs.isQueued(this, id)
                ? t("Pekerjaan lain berjalan \u2014 masuk antrean.", "Another job is running \u2014 queued.")
                : t("Berjalan di latar belakang\u2026", "Running in background\u2026"));
        pollJobStatus(id);
        return id;
    }
    private void pollJobStatus(String jobId) {
        ui.postDelayed(new Runnable() {
            int ticks = 0;
            @Override public void run() {
                if (isFinishing() || isDestroyed()) return;
                JSONObject st = Store.json(MainActivity.this, "job_status.json");
                boolean mine = jobId.equals(st.optString("id", ""));
                if (mine && "done".equals(st.optString("state", ""))) { render(); return; }
                if (++ticks == 400)
                    toast(t("Pekerjaan masih berjalan di latar belakang; status diperbarui saat selesai.",
                            "The job is still running in the background; status updates when it finishes."));
                ui.postDelayed(this, 3000);
            }
        }, 3000);
    }

    private View statusRow(String icon, String label, String value, boolean ok) {
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 48));
        row.addView(Ui.icon(this, icon, 15, ok ? okColor() : warnColor()),
                new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 48)));
        LinearLayout texts = Ui.col(this);
        texts.addView(Ui.text(this, label, 13, true));
        texts.addView(Ui.muted(this, value, 13));
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setContentDescription(label + ": " + value);
        return row;
    }
    private String humanBackupStatus(String raw) {
        if (raw == null || raw.isEmpty() || "-".equals(raw)) return "";
        String low = raw.toLowerCase();
        if (low.startsWith("berhasil:") || low.startsWith("done:"))
            return t("berhasil", "succeeded");
        if (low.startsWith("gagal") || low.startsWith("failed"))
            return t("gagal — periksa folder, kata sandi, dan akun tertaut",
                    "failed — check folder, password, and linked accounts");
        if (low.contains("belum dikonfigurasi") || low.contains("not configured"))
            return t("belum dikonfigurasi atau tidak ada akun", "not configured or no accounts");
        return raw;
    }
    /** Backup manual: kosongkan ekspor basi dulu agar tidak ikut ter-backup (A5). */
    private void runManualBackup() {
        for (int slot : usedSlots()) Store.file(this, "export_" + slot + ".json").delete();
        BackupManager.run(this, false);
    }

    // ---------- tab Sesi ----------
    private void renderSessions() {
        LinearLayout card = Ui.cardView(this);
        card.addView(Ui.text(this, t("Tab hangat & cookie login", "Warm tabs & login cookies"), 17, true));
        card.addView(Ui.muted(this, t("Maks ", "Max ")
                + Store.countLabel(this, Store.effectiveWarmCap(this), "tab hangat",
                        "warm tab", "warm tabs")
                + (Store.ramSaver(this) ? t(" (adaptif RAM). ", " (RAM-adaptive). ")
                        : t(" di RAM. ", " in RAM. "))
                + t("Menutup tab melepaskan memori WebView tanpa menghapus cookie login.",
                "Closing a tab releases WebView memory without deleting login cookies."), 13));
        content.addView(card);
        View queueCard = queueHealthCard();
        if (queueCard != null) content.addView(queueCard);
        List<Integer> warm = Store.warmSlots(this);
        if (warm.isEmpty()) {
            content.addView(Ui.emptyState(this, Ui.I_CLOCK,
                    t("Tidak ada tab hangat", "No warm tabs"),
                    t("Buka akun dan biarkan tabnya terbuka, tab hangatnya muncul di sini.",
                            "Open an account and leave its tab open; warm tabs appear here."),
                    t("Ke tab Akun", "Go to Accounts"),
                    v -> { tab = 0; render(); }));
        }
        for (int slot : warm) {
            LinearLayout c = Ui.cardView(this);
            LinearLayout r = Ui.row(this);
            r.addView(Ui.avatar(this, slot, 40));
            LinearLayout texts = Ui.col(this);
            texts.setPadding(Ui.dp(this, 12), 0, 0, 0);
            TextView acctName = Ui.text(this, Store.displayName(this, slot), Ui.TYPE_CARD_TITLE, true);
            acctName.setSingleLine(true);
            acctName.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(acctName);
            texts.addView(Ui.muted(this, statusLine(slot), 13));
            r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button close = Ui.button(this, t("Tutup tab", "Close tab"), false);
            close.setOnClickListener(v -> {
                Intent i = new Intent(BaseAccountActivity.ACTION_CLOSE);
                i.setPackage(getPackageName()); i.putExtra("slot", slot);
                sendBroadcast(i);
                Store.clearWarm(this, slot);
                ui.postDelayed(this::render, 600);
            });
            r.addView(close);
            c.addView(r);
            content.addView(c);
        }

        // --- Mode hemat RAM ---
        LinearLayout ram = Ui.cardView(this);
        ram.addView(Ui.text(this, t("Mode hemat RAM", "RAM saver mode"), Ui.TYPE_CARD_TITLE, true));
        long availMb = -1;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            if (am != null) { am.getMemoryInfo(mi); availMb = mi.availMem / (1024 * 1024); }
        } catch (Exception ignored) {}
        ram.addView(Ui.muted(this, t("Tab latar yang idle melewati ambang ditutup otomatis (cookie tetap). Batas hangat menyesuaikan RAM bebas"
                + (availMb >= 0 ? " (" + availMb + " MB bebas, batas kini " + Store.effectiveWarmCap(this) + ")" : "") + ".",
                "Idle background tabs close automatically (cookies kept). The warm cap adapts to free RAM"
                + (availMb >= 0 ? " (" + availMb + " MB free, cap now " + Store.effectiveWarmCap(this) + ")" : "") + "."), 13));
        ram.addView(switchRow(t("Hemat RAM", "RAM saver"), Store.ramSaver(this),
                (b, checked) -> {
                    Store.setSetting(this, "ram_saver", checked ? "1" : "0");
                    render();
                }));
        ram.addView(choiceRow(t("Tutup tab idle setelah", "Close idle tabs after"), new String[][]{
                {"5", "5 " + t("menit", "min")}, {"15", "15 " + t("menit", "min")},
                {"30", "30 " + t("menit", "min")}, {"60", "60 " + t("menit", "min")}}, "ram_idle_min", "15"));
        content.addView(ram);

        // --- Backup otomatis terenkripsi ---
        LinearLayout backup = Ui.cardView(this);
        backup.addView(Ui.text(this, t("Backup otomatis sesi", "Automatic session backup"), Ui.TYPE_CARD_TITLE, true));
        String treeUri = Store.setting(this, "backup_tree_uri", "");
        long lastAt = 0;
        try { lastAt = Long.parseLong(Store.setting(this, "backup_last_at", "0")); } catch (Exception ignored) {}
        backup.addView(statusRow(Ui.I_FILE, t("Folder tujuan", "Destination folder"),
                treeUri.isEmpty() ? t("belum dipilih", "not chosen yet") : t("terpasang", "set"),
                !treeUri.isEmpty()));
        backup.addView(statusRow(Ui.I_KEY, t("Kata sandi enkripsi", "Encryption password"),
                BackupManager.password(this).isEmpty()
                        ? t("belum dipasang", "not set yet")
                        : t("tersimpan aman di Keystore", "stored safely in Keystore"),
                !BackupManager.password(this).isEmpty()));
        String lastStatus = Store.setting(this, "backup_last_status", "-");
        String humanStatus = humanBackupStatus(lastStatus);
        backup.addView(statusRow(Ui.I_CLOCK, t("Backup terakhir", "Last backup"),
                (lastAt > 0 ? stamp(lastAt) : t("belum pernah", "never"))
                        + (humanStatus.isEmpty() ? "" : " · " + humanStatus),
                lastAt > 0 && !lastStatus.toLowerCase().startsWith("gagal")
                        && !lastStatus.toLowerCase().startsWith("failed")));
        LinearLayout brow1 = Ui.row(this);
        Button pickFolder = Ui.button(this, t("Pilih folder", "Choose folder"), false);
        pickFolder.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(pick, 73);
        });
        brow1.addView(pickFolder, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button setPw = Ui.button(this, t("Kata sandi backup", "Backup password"), false);
        setPw.setOnClickListener(v -> {
            LinearLayout form = Ui.col(this);
            form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
            EditText pw = labeledField(form, t("Kata sandi enkripsi backup", "Backup encryption password"),
                    t("minimal 8 karakter", "at least 8 characters"), "");
            pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            TextView error = Ui.muted(this, "", 13);
            error.setTextColor(dangerColor());
            form.addView(error);
            android.app.AlertDialog dlg = Ui.dialog(this)
                    .setTitle(t("Kata sandi backup", "Backup password")).setView(scrollForm(form))
                    .setPositiveButton(t("Simpan", "Save"), null)
                    .setNegativeButton(t("Batal", "Cancel"), null).create();
            dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(x -> {
                        if (pw.getText().toString().length() < 8) {
                            error.setText(t("Kata sandi minimal 8 karakter.",
                                    "Password needs at least 8 characters."));
                            return;
                        }
                        BackupManager.savePassword(this, pw.getText().toString());
                        Scheduler.scheduleBackup(this);
                        dlg.dismiss();
                        render();
                    }));
            dlg.show();
        });
        brow1.addView(setPw, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        backup.addView(brow1);
        backup.addView(choiceRow(t("Interval backup", "Backup interval"), new String[][]{
                {"off", t("Mati", "Off")}, {"daily", t("Harian", "Daily")},
                {"weekly", t("Mingguan", "Weekly")}}, "backup_interval"));
        Button backupNow = Ui.button(this, t("Backup sekarang", "Back up now"), true);
        backupNow.setOnClickListener(v -> {
            if (!BackupManager.configured(this)
                    && (Store.setting(this, "backup_tree_uri", "").isEmpty() || BackupManager.password(this).isEmpty())) {
                toast(t("Pilih folder dan pasang kata sandi dulu.", "Choose a folder and set a password first."));
                return;
            }
            runManualBackup();
            toast(t("Backup berjalan… Status akhir tampil di kartu ini.",
                    "Backup running… The final status shows on this card."));
            ui.postDelayed(this::render, 8000);
        });
        LinearLayout.LayoutParams backupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        backupLp.setMargins(Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 4));
        backupNow.setLayoutParams(backupLp);
        backup.addView(backupNow);
        // Versi backup tersimpan (maks 5, lama terhapus otomatis) + pulihkan.
        JSONArray versions = BackupManager.versions(this);
        backup.addView(Ui.muted(this, t("Versi backup tersimpan: ", "Stored backup versions: ")
                + versions.length() + t(" (maks 5, yang lama terhapus otomatis)",
                " (max 5, older ones are pruned automatically)"), 13));
        for (int i = versions.length() - 1; i >= 0; i--) {
            JSONObject ver = versions.optJSONObject(i);
            if (ver == null) continue;
            LinearLayout vrow = Ui.row(this);
            TextView vlabel = Ui.muted(this, ver.optString("name", "backup")
                    + " · " + stamp(ver.optLong("at", 0)), 13);
            vrow.addView(vlabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button restore = Ui.button(this, t("Pulihkan", "Restore"), false);
            final String verUri = ver.optString("uri", "");
            restore.setOnClickListener(v -> Ui.dialog(this)
                    .setTitle(t("Pulihkan versi ini?", "Restore this version?"))
                    .setMessage(t("Sesi login dari berkas backup diimpor ke slot masing-masing dan menimpa sesi slot itu saat ini. Nama akun di berkas juga menimpa nama slot tujuan. Pengaturan proxy/grup/tag tidak berubah.",
                            "Login sessions from the backup file are imported into their slots, replacing current sessions there. Account names in the file also overwrite destination slot names. Proxy/group/tag settings do not change."))
                    .setPositiveButton(t("Pulihkan", "Restore"), (d, w) -> {
                        toast(t("Memulihkan…", "Restoring…"));
                        BackupManager.restoreVersion(this, verUri, msg -> ui.post(() -> {
                            toast(msg);
                            render();
                        }));
                    }).setNegativeButton(t("Batal", "Cancel"), null).show());
            vrow.addView(restore);
            backup.addView(vrow);
        }
        content.addView(backup);

        LinearLayout cookieCard = Ui.cardView(this);
        cookieCard.addView(Ui.text(this, t("Cookie login tersimpan", "Saved login cookies"), Ui.TYPE_CARD_TITLE, true));
        for (int slot : usedSlots()) {
            LinearLayout crow = Ui.row(this);
            crow.setMinimumHeight(Ui.dp(this, 48));
            crow.addView(Ui.avatar(this, slot, 32));
            TextView cname = Ui.text(this, "  " + Store.displayName(this, slot), 14, false);
            cname.setSingleLine(true);
            cname.setEllipsize(android.text.TextUtils.TruncateAt.END);
            crow.addView(cname, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            crow.addView(statusDot(slot));
            crow.addView(Ui.muted(this, Store.isWarm(this, slot)
                    ? t("hangat", "warm") : t("diam", "idle"), 12));
            cookieCard.addView(crow);
        }
        LinearLayout row = Ui.row(this);
        Button exp = Ui.button(this, t("Ekspor sesi", "Export sessions"), true);
        Ui.setIconText(exp, Ui.I_EXPORT, t("Ekspor sesi", "Export sessions"));
        exp.setOnClickListener(v -> startExport());
        row.addView(exp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button imp = Ui.button(this, t("Impor sesi", "Import sessions"), false);
        Ui.setIconText(imp, Ui.I_IMPORT, t("Impor sesi", "Import sessions"));
        imp.setOnClickListener(v -> {
            pendingSaf = "import";
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("application/json"); pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, 71);
        });
        row.addView(imp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cookieCard.addView(row);
        cookieCard.addView(Ui.muted(this, t("Ekspor berisi cookie muse.ai per akun (tanpa kata sandi proxy) dan bisa dienkripsi kata sandi. Jaga berkasnya seperti kata sandi.",
                "Export contains per-account muse.ai cookies (no proxy passwords) and can be password-encrypted. Guard the file like a password."), 12));
        content.addView(cookieCard);
    }

    private void startExport() {
        List<Integer> used = usedSlots();
        if (used.isEmpty()) { toast(t("Belum ada akun tertaut", "No linked accounts yet")); return; }
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        form.addView(Ui.muted(this, t("Ekspor berisi cookie login tiap akun tertaut. Kosongkan kata sandi hanya bila berkas memang harus tanpa enkripsi.",
                "The export contains each linked account's login cookies. Leave the password empty only if the file must be unencrypted."), 13));
        EditText pw = labeledField(form, t("Kata sandi enkripsi (opsional)", "Encryption password (optional)"),
                t("minimal 8 karakter bila diisi", "at least 8 characters if filled"), "");
        pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText pw2 = labeledField(form, t("Ulangi kata sandi", "Repeat password"), "", "");
        pw2.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView error = Ui.muted(this, "", 13);
        error.setTextColor(dangerColor());
        form.addView(error);
        android.app.AlertDialog dlg = Ui.dialog(this).setTitle(t("Ekspor sesi", "Export sessions"))
                .setView(scrollForm(form))
                .setPositiveButton(t("Lanjut", "Continue"), null)
                .setNegativeButton(t("Batal", "Cancel"), null).create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(x -> {
                    String a = pw.getText().toString(), b = pw2.getText().toString();
                    if (!a.isEmpty() && a.length() < 8) {
                        error.setText(t("Kata sandi ekspor minimal 8 karakter, atau kosongkan untuk tanpa enkripsi.",
                                "Export password needs at least 8 characters, or leave it empty for no encryption."));
                        return;
                    }
                    if (!a.equals(b)) {
                        error.setText(t("Kata sandi tidak sama.", "Passwords do not match."));
                        return;
                    }
                    pendingExportPassword = a;
                    exportPasswordSet = true;
                    dlg.dismiss();
                    collectExport(used);
                }));
        dlg.show();
    }
    private void collectExport(List<Integer> used) {
        // Snapshot slot + kosongkan ekspor basi: hanya hasil segar terverifikasi yang diekspor.
        pendingExportSlots = new ArrayList<>(used);
        pendingExportStartedAt = System.currentTimeMillis();
        for (int slot : pendingExportSlots) Store.file(this, "export_" + slot + ".json").delete();
        toast(t("Mengumpulkan cookie dari tiap akun…", "Collecting cookies from each account…"));
        String exportJobId = startJob("export", "", new ArrayList<>(pendingExportSlots));
        if (exportJobId.isEmpty()) { clearExportState(); return; }
        ui.postDelayed(new Runnable() {
            int ticks = 0;
            @Override public void run() {
                JSONObject st = Store.json(MainActivity.this, "job_status.json");
                if ("done".equals(st.optString("state", "")) && exportJobId.equals(st.optString("id", ""))) {
                    verifyExportThenSave();
                    return;
                }
                if (++ticks < 600) ui.postDelayed(this, 2000);
                else {
                    clearExportState();
                    toast(t("Ekspor kehabisan waktu, coba lagi.", "Export timed out, try again."));
                }
            }
        }, 2000);
    }
    private void clearExportState() {
        for (int slot : pendingExportSlots) Store.file(this, "export_" + slot + ".json").delete();
        pendingExportSlots = new ArrayList<>();
        pendingExportPassword = "";
        exportPasswordSet = false;
        pendingExportStartedAt = 0;
        pendingSaf = "";
    }
    private void verifyExportThenSave() {
        List<Integer> okSlots = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (int slot : pendingExportSlots) {
            File f = Store.file(this, "export_" + slot + ".json");
            JSONObject o = Store.json(this, "export_" + slot + ".json");
            boolean fresh = f.exists() && f.lastModified() >= pendingExportStartedAt - 1000;
            boolean okField = !o.has("ok") || o.optBoolean("ok", false);
            boolean atField = !o.has("at") || o.optLong("at", 0) >= pendingExportStartedAt - 1000;
            boolean hasCookie = !o.optString("cookie", "").isEmpty()
                    || !o.optString("cookie_www", "").isEmpty();
            if (fresh && okField && atField && hasCookie && o.optInt("slot", slot) == slot)
                okSlots.add(slot);
            else failed.add(Store.displayName(this, slot));
        }
        if (okSlots.isEmpty()) {
            clearExportState();
            toast(t("Ekspor gagal: cookie tidak terkumpul dari akun mana pun. Buka akun lalu coba lagi.",
                    "Export failed: no account cookies were collected. Open an account and try again."));
            return;
        }
        Runnable proceed = () -> {
            pendingExportSlots = okSlots;
            pendingSaf = "export";
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.setType("application/json");
            create.putExtra(Intent.EXTRA_TITLE, t("remuse-sesi.json", "remuse-sessions.json"));
            create.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(create, 72);
        };
        if (failed.isEmpty()) { proceed.run(); return; }
        Ui.dialog(this).setTitle(t("Sebagian akun gagal diekspor", "Some accounts failed to export"))
                .setMessage(t("Cookie segar tidak terkumpul dari: ", "Fresh cookies were not collected from: ")
                        + String.join(", ", failed)
                        + t(". Ekspor hanya ", ". Export only the ")
                        + Store.countLabel(this, okSlots.size(), "akun yang berhasil?",
                                "account that succeeded?", "accounts that succeeded?"))
                .setPositiveButton(t("Ekspor yang berhasil", "Export succeeded ones"), (d, w) -> proceed.run())
                .setNegativeButton(t("Batal", "Cancel"), (d, w) -> clearExportState()).show();
    }

    // ---------- tab Pengaturan ----------
    private void renderSettings() {
        // v1.12.0 pusat pemberitahuan lokal (tanpa server).
        LinearLayout announce = Ui.cardView(this);
        LinearLayout announceHead = Ui.row(this);
        announceHead.addView(Ui.icon(this, Ui.I_BELL, 16, Ui.ACCENT));
        int unread = Announcements.unread(this);
        announceHead.addView(Ui.text(this, "  " + t("Pemberitahuan", "Announcements")
                + (unread > 0 ? " (" + unread + " " + t("baru", "new") + ")" : ""), 17, true));
        announce.addView(announceHead);
        announce.addView(Ui.muted(this, t(
                "Catatan perubahan penting aplikasi ini, tersimpan lokal di perangkat.",
                "Important change notes for this app, stored locally on the device."), 13));
        Button announceBtn = Ui.button(this, t("Lihat pemberitahuan", "View announcements"), unread > 0);
        announceBtn.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Pemberitahuan", "Announcements"))
                .setMessage(Announcements.body(this))
                .setPositiveButton(t("Tandai sudah dibaca", "Mark as read"), (d, w) -> {
                    Announcements.markAllRead(this);
                    render();
                })
                .setNegativeButton(t("Tutup", "Close"), null).show());
        announce.addView(announceBtn);
        content.addView(announce);

        LinearLayout appearance = Ui.cardView(this);
        appearance.addView(Ui.text(this, t("Tampilan, wallpaper, dan tema", "Appearance, wallpaper, and theme"), 17, true));
        appearance.addView(choiceRow(t("Tema", "Theme"), new String[][]{
                {"light", t("Biru terang", "Light blue")}, {"dark", t("Biru gelap", "Dark blue")},
                {"system", t("Sistem", "System")}}, "theme"));
        appearance.addView(choiceRow("Wallpaper", new String[][]{
                {"none", t("Polos", "Plain")}, {"aurora", "Aurora"}, {"senja", t("Senja", "Dusk")},
                {"hutan", t("Hutan", "Forest")}, {"laut", t("Laut", "Sea")}}, "wallpaper"));
        Button customWp = Ui.button(this, t("Wallpaper khusus dari galeri", "Custom wallpaper from gallery"), false);
        customWp.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*"); pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pick, "Wallpaper"), 52);
        });
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        customLp.setMargins(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 4));
        customWp.setLayoutParams(customLp);
        appearance.addView(customWp);
        appearance.addView(choiceRow(t("Tampilan daftar akun", "Account list layout"), new String[][]{
                {"grid", t("Kisi", "Grid")}, {"list", t("Daftar", "List")}}, "layout"));
        appearance.addView(choiceRow(t("Bahasa", "Language"), new String[][]{
                {"id", "Bahasa Indonesia"}, {"en", "English"}}, "lang"));
        appearance.addView(Ui.muted(this, t(
                "Liquid Glass: kartu, header, navigasi, dan widget menjadi kaca translusen (tembus cahaya, bukan transparan penuh) di atas wallpaper, mengikuti tema aplikasi. Matikan untuk tampilan pekat sebelumnya.",
                "Liquid Glass: cards, header, navigation, and widgets become translucent glass (light passes through, not fully transparent) over the wallpaper, following the app theme. Turn it off for the previous solid look."), 13));
        appearance.addView(switchRow("Liquid Glass", Ui.liquidGlass(this), (b, checked) -> {
            Store.setSetting(this, "liquid_glass", checked ? "1" : "0");
            WidgetProvider.refresh(this);
            recreate();
        }));
        content.addView(appearance);

        LinearLayout privacy = Ui.cardView(this);
        LinearLayout privacyHead = Ui.row(this);
        privacyHead.addView(Ui.icon(this, Ui.I_SHIELD, 16, Ui.ACCENT));
        privacyHead.addView(Ui.text(this, "  " + t("Mode privasi", "Privacy mode"), 17, true));
        privacy.addView(privacyHead);
        privacy.addView(Ui.muted(this, t(
                "Nama akun diganti nama tersamar dan foto akun tidak ditampilkan di layar aplikasi dan widget, termasuk nama grup. Nama asli hanya tampil bila Anda membukanya sendiri, mis. dialog ganti nama, dan tetap ada di berkas ekspor yang Anda buat. Sesi login dan data lain tidak berubah.",
                "Account names are replaced with masked names and account photos are hidden on app screens and widgets, including group names. Real names show only where you open them yourself, e.g. the rename dialog, and remain in export files you create. Login sessions and other data do not change."), 13));
        privacy.addView(switchRow(t("Samarkan nama & foto akun", "Mask account names & photos"),
                Store.privacyMode(this), (b, checked) -> setPrivacy(checked)));
        content.addView(privacy);

        LinearLayout pinCard = Ui.cardView(this);
        LinearLayout pinHead = Ui.row(this);
        pinHead.addView(Ui.icon(this, Ui.I_LOCK, 16, Ui.ACCENT));
        pinHead.addView(Ui.text(this, "  " + t("Kunci aplikasi PIN", "App PIN lock"), 17, true));
        pinCard.addView(pinHead);
        boolean pinSet = !Store.setting(this, "pin_hash", "").isEmpty();
        pinCard.addView(Ui.muted(this, (pinSet
                ? t("PIN aktif. Diminta saat aplikasi dibuka dari awal dan sesudah kunci otomatis di latar. ",
                        "PIN is on. Asked when the app starts fresh and after auto-lock in the background. ")
                : t("PIN belum dipasang. ", "No PIN set yet. "))
                + t("Lupa PIN berarti reset data aplikasi (semua sesi login hilang).",
                    "Forgetting the PIN means resetting app data (all login sessions are lost)."), 13));
        LinearLayout pinRow = Ui.row(this);
        Button setPin = Ui.button(this, pinSet ? t("Ganti PIN", "Change PIN") : t("Pasang PIN", "Set PIN"), true);
        Ui.setIconText(setPin, Ui.I_KEY, pinSet ? t("Ganti PIN", "Change PIN") : t("Pasang PIN", "Set PIN"));
        setPin.setOnClickListener(v -> pinSetupDialog());
        pinRow.addView(setPin, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (pinSet) {
            Button clearPin = Ui.button(this, t("Hapus PIN", "Remove PIN"), false);
            clearPin.setOnClickListener(v -> verifyPinThen(
                    t("Hapus PIN", "Remove PIN"), currentPin ->
                        new Thread(() -> {
                            boolean ok = PinGate.clearPin(this, currentPin);
                            ui.post(() -> {
                                if (ok) {
                                    applyFlagSecure();
                                    toast(t("PIN dihapus", "PIN removed"));
                                    render();
                                } else toast(t("PIN gagal dihapus. Coba lagi.",
                                        "PIN could not be removed. Try again."));
                            });
                        }).start()));
            pinRow.addView(clearPin, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        pinCard.addView(pinRow);
        if (pinSet) {
            View secureRow = switchRow(
                    t("Sembunyikan isi dari tangkapan layar & pratinjau aplikasi terakhir",
                            "Hide content from screenshots & recents preview"),
                    "1".equals(Store.setting(this, "pin_flag_secure", "0")), (v, on) -> {
                        Store.setSetting(this, "pin_flag_secure", on ? "1" : "0");
                        applyFlagSecure();
                    });
            final Switch[] bioRef = new Switch[1];
            View bioRow = switchRow(
                    t("Buka dengan biometrik perangkat, PIN sebagai cadangan",
                            "Unlock with device biometrics, PIN as fallback"),
                    PinGate.biometricEnabled(this), (v, on) -> {
                        // Ubah biometrik wajib verifikasi PIN lama (A2).
                        bioRef[0].setChecked(!on);
                        verifyPinThen(t("Ubah biometrik", "Change biometrics"), currentPin ->
                            new Thread(() -> {
                                boolean ok = PinGate.setBiometricEnabled(this, currentPin, on);
                                ui.post(() -> {
                                    if (ok) {
                                        bioRef[0].setChecked(on);
                                        toast(on ? t("Biometrik perangkat aktif untuk membuka aplikasi.",
                                                        "Device biometric unlock on.")
                                                : t("Biometrik dimatikan.", "Biometric unlock off."));
                                    } else toast(t("Biometrik gagal diubah. Coba lagi.",
                                            "Biometrics could not be changed. Try again."));
                                });
                            }).start());
                    });
            bioRef[0] = switchOf(bioRow);
            bioRef[0].setEnabled(PinGate.biometricAvailable(this));
            pinCard.addView(secureRow);
            pinCard.addView(bioRow);
            if (!PinGate.biometricAvailable(this))
                pinCard.addView(Ui.muted(this, t("Biometrik tidak tersedia/terdaftar di perangkat ini.",
                        "Biometrics are not available/enrolled on this device."), 12));
            pinCard.addView(choiceRow(t("Kunci otomatis sesudah di latar", "Auto-lock after in background"),
                    new String[][]{{"0", t("Mati", "Off")}, {"1", "1 " + t("menit", "min")},
                            {"5", "5 " + t("menit", "min")}, {"15", "15 " + t("menit", "min")},
                            {"30", "30 " + t("menit", "min")}}, "pin_autolock_min", "0"));
        }
        content.addView(pinCard);

        LinearLayout sendMode = Ui.cardView(this);
        sendMode.addView(Ui.text(this, t("Mode kirim Talk & Broadcast", "Talk & Broadcast send mode"), 17, true));
        sendMode.addView(Ui.muted(this, t(
                "Andal (disarankan): halaman akun tampil sesaat selama pengiriman dan membaca balasan, lalu otomatis kembali. Ini cara paling pasti jalan. Latar: halaman akun tidak dibuka, tetapi di sebagian HP balasan bisa tidak terbaca karena halaman latar dibekukan Android.",
                "Reliable (recommended): the account page shows briefly while sending and reading the reply, then returns automatically. This is the surest way. Background: the account page is not opened, but on some phones the reply may not be read because Android freezes background pages."), 13));
        sendMode.addView(choiceRow(t("Mode kirim", "Send mode"), new String[][]{
                {"reliable", t("Andal (halaman akun tampil sesaat)", "Reliable (account page shows briefly)")},
                {"background", t("Latar (bisa gagal di sebagian HP)", "Background (may fail on some phones)")}},
                "send_mode", "reliable"));
        content.addView(sendMode);

        LinearLayout keep = Ui.cardView(this);
        keep.addView(Ui.text(this, t("Jaga akun tetap hidup", "Keep accounts alive"), 17, true));
        keep.addView(Ui.muted(this, t("Membantu Android tidak menutup tab hangat di latar belakang. Baterai lebih boros saat menyala.",
                "Helps Android keep warm tabs open in the background. Uses more battery while on."), 13));
        keep.addView(switchRow(t("Jaga tab hangat tetap hidup", "Keep warm tabs alive"),
                "1".equals(Store.setting(this, "keepalive", "0")), (b, checked) -> {
                    if (checked && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 62);
                    Store.setSetting(this, "keepalive", checked ? "1" : "0");
                    if (checked) startKeepAlive(); else stopService(new Intent(this, KeepAliveService.class));
                }));
        content.addView(keep);

        LinearLayout proxy = Ui.cardView(this);
        proxy.addView(Ui.text(this, "Proxy", 17, true));
        proxy.addView(Ui.muted(this, t("Proxy sendiri per akun (ketuk lama kartu akun), atau satu proxy untuk semua akun di sini. Berlaku saat akun dibuka ulang.",
                "Your own proxy per account (long-press an account card), or one proxy for all accounts here. Applies when the account is reopened."), 13));
        JSONObject g = Store.proxyRaw(this, "global");
        String globalStatus = t("Semua akun: ", "All accounts: ") + (g.optBoolean("enabled", false)
                ? g.optString("type", "http") + "://" + maskHost(g.optString("host", ""))
                        + ":" + g.optInt("port")
                        + ("0".equals(Store.setting(this, "proxy_ok_global", ""))
                            ? t(" · tes terakhir gagal", " · last test failed")
                            : "1".equals(Store.setting(this, "proxy_ok_global", ""))
                            ? t(" · tes terakhir berhasil", " · last test OK") : "")
                        + (g.optBoolean("failClosed", false)
                            ? t(" · tanpa sambungan langsung bila gagal", " · no direct fallback on failure") : "")
                : t("mati", "off"));
        TextView globalLine = Ui.muted(this, globalStatus, 13);
        if ("0".equals(Store.setting(this, "proxy_ok_global", "")) && g.optBoolean("enabled", false))
            globalLine.setTextColor(dangerColor());
        proxy.addView(globalLine);
        Button gp = Ui.button(this, t("Proxy semua akun", "Proxy for all accounts"), true);
        Ui.setIconText(gp, Ui.I_GLOBE, t("Proxy semua akun", "Proxy for all accounts"));
        gp.setOnClickListener(v -> proxyDialog("global", t("Semua akun", "All accounts")));
        proxy.addView(gp);
        proxy.addView(choiceRow(t("Tes proxy berkala (saat aplikasi dibuka; gilir bila gagal dan gilir otomatis menyala)",
                        "Periodic proxy test (on app open; rotates on failure when auto-rotate is on)"),
                new String[][]{{"0", t("Mati", "Off")}, {"6", "6 " + t("jam", "hours")},
                        {"12", "12 " + t("jam", "hours")}, {"24", "24 " + t("jam", "hours")}},
                "proxy_test_hours", "0"));
        content.addView(proxy);

        LinearLayout vpn = Ui.cardView(this);
        vpn.addView(Ui.text(this, t("VPN & IP keluar", "VPN & outgoing IP"), 17, true));
        vpnText = Ui.muted(this, t("Belum dicek.", "Not checked yet."), 14);
        vpn.addView(vpnText);
        LinearLayout vrow = Ui.row(this);
        Button check = Ui.button(this, t("Cek sekarang", "Check now"), true);
        Ui.setIconText(check, Ui.I_WIFI, t("Cek sekarang", "Check now"));
        check.setOnClickListener(v -> checkVpnIp());
        vrow.addView(check, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button checkAcc = Ui.button(this, t("IP per akun (proxy)", "Per-account IP (proxy)"), false);
        checkAcc.setOnClickListener(v -> {
            long startedAt = System.currentTimeMillis();
            String id = startJob("ip", "", usedSlots());
            if (!id.isEmpty()) waitJobThen(id, () -> showAccountIps(startedAt));
        });
        vrow.addView(checkAcc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        vpn.addView(vrow);
        content.addView(vpn);

        // v1.11.0 WebDAV Auto-Sync AES-256 + Agent Bridge webhook.
        LinearLayout syncCard = Ui.cardView(this);
        syncCard.addView(Ui.text(this, t("Sinkron WebDAV & webhook", "WebDAV sync & webhook"), 17, true));
        syncCard.addView(Ui.muted(this, t(
                "Pengaturan disinkron terenkripsi AES-256 ke server WebDAV pilihan Anda sendiri; kata sandi tersimpan di Keystore perangkat dan tidak ikut ekspor. Webhook mengirim hasil Talk/Broadcast ke URL HTTPS pilihan Anda (mis. bot Telegram Anda).",
                "Settings sync AES-256-encrypted to your own WebDAV server; the password stays in the device Keystore and is never exported. The webhook sends Talk/Broadcast results to your chosen HTTPS URL (e.g. your Telegram bot)."), 13));
        String davStatus = Extras.webdavConfigured(this)
                ? t("WebDAV: ", "WebDAV: ") + Extras.webdavBase(this)
                : t("WebDAV belum diatur.", "WebDAV not configured yet.");
        String davLast = Store.setting(this, "webdav_last_status", "");
        if (!davLast.isEmpty()) davStatus += "\n" + davLast;
        syncCard.addView(Ui.muted(this, davStatus, 13));
        LinearLayout davRow = Ui.row(this);
        Button davSetup = Ui.button(this, t("Atur WebDAV", "Set up WebDAV"), true);
        Ui.setIconText(davSetup, Ui.I_GLOBE, t("Atur WebDAV", "Set up WebDAV"));
        davSetup.setOnClickListener(v -> webdavDialog());
        davRow.addView(davSetup, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button davSync = Ui.button(this, t("Sinkron sekarang", "Sync now"), false);
        davSync.setOnClickListener(v -> {
            toast(t("Menyinkron ke WebDAV…", "Syncing to WebDAV…"));
            new Thread(() -> {
                String status = Extras.webdavUpload(this, false);
                Store.setSetting(this, "webdav_last_status", status);
                ui.post(() -> { toast(status); render(); });
            }).start();
        });
        davRow.addView(davSync, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        syncCard.addView(davRow);
        LinearLayout davRow2 = Ui.row(this);
        Button davDown = Ui.button(this, t("Unduh dari WebDAV", "Download from WebDAV"), false);
        davDown.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Unduh pengaturan dari WebDAV?", "Download settings from WebDAV?"))
                .setMessage(t("Pengaturan di server diterapkan ke aplikasi ini. Sesi login dan kata sandi tidak berubah.",
                        "Server settings will be applied to this app. Login sessions and passwords do not change."))
                .setPositiveButton(t("Unduh & terapkan", "Download & apply"), (d, w) ->
                        new Thread(() -> {
                            String status = Extras.webdavDownload(this);
                            Store.setSetting(this, "webdav_last_status", status);
                            ui.post(() -> { toast(status); render(); });
                        }).start())
                .setNegativeButton(t("Batal", "Cancel"), null).show());
        davRow2.addView(davDown, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button davForce = Ui.button(this, t("Paksa unggah", "Force upload"), false);
        davForce.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Paksa unggah ke WebDAV?", "Force upload to WebDAV?"))
                .setMessage(t("Berkas di server ditimpa pengaturan aplikasi ini, walau server lebih baru.",
                        "The server file will be overwritten with this app's settings, even if the server is newer."))
                .setPositiveButton(t("Paksa unggah", "Force upload"), (d, w) ->
                        new Thread(() -> {
                            String status = Extras.webdavUpload(this, true);
                            Store.setSetting(this, "webdav_last_status", status);
                            ui.post(() -> { toast(status); render(); });
                        }).start())
                .setNegativeButton(t("Batal", "Cancel"), null).show());
        davRow2.addView(davForce, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        syncCard.addView(davRow2);
        syncCard.addView(choiceRow(t("Sinkron WebDAV otomatis (saat aplikasi dibuka)",
                        "Automatic WebDAV sync (on app open)"),
                new String[][]{{"0", t("Mati", "Off")}, {"6", "6 " + t("jam", "hours")},
                        {"12", "12 " + t("jam", "hours")}, {"24", "24 " + t("jam", "hours")}},
                "webdav_auto_hours", "0"));
        syncCard.addView(switchRow(t("Kirim hasil Talk/Broadcast ke webhook",
                        "Send Talk/Broadcast results to webhook"),
                Extras.webhookEnabled(this), (b, checked) -> {
                    Store.setSetting(this, "webhook_on", checked ? "1" : "0");
                    if (checked && !Features.httpsUrlOk(Extras.secret(this, "webhook_url")))
                        toast(t("Atur URL webhook HTTPS dulu", "Set an HTTPS webhook URL first"));
                    render();
                }));
        String hookLast = Store.setting(this, "webhook_last_status", "");
        if (!hookLast.isEmpty())
            syncCard.addView(Ui.muted(this, t("Webhook terakhir: ", "Last webhook: ")
                    + hookLast, 12));
        LinearLayout hookRow = Ui.row(this);
        Button hookSetup = Ui.button(this, t("Atur webhook", "Set up webhook"), false);
        hookSetup.setOnClickListener(v -> webhookDialog());
        hookRow.addView(hookSetup, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button hookTest = Ui.button(this, t("Uji webhook", "Test webhook"), false);
        hookTest.setOnClickListener(v -> new Thread(() -> {
            String status = Extras.webhookPost(this, "test", "Remuse",
                    t("Uji Agent Bridge dari Remuse.", "Agent Bridge test from Remuse."));
            Store.setSetting(this, "webhook_last_status", status);
            ui.post(() -> { toast(status); render(); });
        }).start());
        hookRow.addView(hookTest, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        syncCard.addView(hookRow);
        content.addView(syncCard);

        // v1.12.0 klien Muse Talk Bridge (Supabase pengguna sendiri).
        LinearLayout bridgeCard = Ui.cardView(this);
        LinearLayout bridgeHead = Ui.row(this);
        bridgeHead.addView(Ui.icon(this, Ui.I_GLOBE, 16, Ui.ACCENT));
        bridgeHead.addView(Ui.text(this, "  Muse Talk Bridge", 17, true));
        bridgeCard.addView(bridgeHead);
        bridgeCard.addView(Ui.muted(this, t(
                "Satu ruangan bersama di proyek Supabase Anda sendiri: anggota, reaksi, balas kutipan, dan sebutan. Kunci anon tersimpan terenkripsi di Keystore dan tidak ikut ekspor; jangan pernah memakai kunci service-role. Batas: satu ruangan, teks saja, tanpa gambar/berkas, refresh berkala.",
                "One shared room in your own Supabase project: members, reactions, quoted replies, and mentions. The anon key is stored encrypted in the Keystore and never exported; never use a service-role key. Limits: one room, text only, no images/files, periodic refresh."), 13));
        String bridgeStatus = Bridge.configured(this)
                ? t("Terhubung ke ", "Configured for ") + Bridge.baseUrl(this)
                        + " · " + Bridge.displayName(this)
                : t("Bridge belum diatur.", "Bridge is not configured yet.");
        String bridgeLast = Store.setting(this, "bridge_last_status", "");
        if (!bridgeLast.isEmpty()) bridgeStatus += "\n" + bridgeLast;
        bridgeCard.addView(Ui.muted(this, bridgeStatus, 13));
        LinearLayout bridgeRow = Ui.row(this);
        Button bridgeSetup = Ui.button(this, t("Atur Bridge", "Set up Bridge"), true);
        Ui.setIconText(bridgeSetup, Ui.I_GLOBE, t("Atur Bridge", "Set up Bridge"));
        bridgeSetup.setOnClickListener(v -> bridgeDialog());
        bridgeRow.addView(bridgeSetup, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button bridgeTest = Ui.button(this, t("Uji koneksi", "Test connection"), false);
        bridgeTest.setOnClickListener(v -> {
            toast(t("Menguji koneksi Bridge…", "Testing Bridge connection…"));
            new Thread(() -> {
                String status = Bridge.test(this);
                Store.setSetting(this, "bridge_last_status", status);
                ui.post(() -> { toast(status); render(); });
            }).start();
        });
        bridgeRow.addView(bridgeTest, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bridgeCard.addView(bridgeRow);
        Button bridgeOpen = Ui.button(this, t("Buka ruangan Bridge", "Open Bridge room"), false);
        bridgeOpen.setOnClickListener(v -> {
            Intent intent = new Intent(this, BridgeActivity.class);
            intent.putExtra("from_app", true);
            startActivity(intent);
        });
        bridgeCard.addView(bridgeOpen);
        content.addView(bridgeCard);

        LinearLayout sendCard = Ui.cardView(this);
        sendCard.addView(Ui.text(this, t("Jeda & batas kirim", "Send delay & limit"), 17, true));
        sendCard.addView(Ui.muted(this, Ui.sendSettingsSummary(this)
                + t(" Percobaan ulang offline: ", " Offline retries: ")
                + (Ui.settingInt(this, "offline_retry_max", 3) > 0
                        ? Ui.settingInt(this, "offline_retry_max", 3)
                                + (Ui.settingInt(this, "offline_retry_max", 3) == 1
                                        ? t(" kali.", " time.") : t(" kali.", " times."))
                        : t("mati.", "off.")), 13));
        sendCard.addView(Ui.muted(this, t(
                "Jeda acak memberi jarak antar akun saat Broadcast/Talk agar tidak terkirim serentak. Batas harian menghentikan kiriman ke akun yang kuotanya habis hari ini; sisa kuota tampil di pilihan akun Broadcast dan saran @ Talk.",
                "The random delay spaces out accounts during Broadcast/Talk so sends are not simultaneous. The daily limit stops sends to an account whose quota is used up today; remaining quota shows in Broadcast account choices and Talk @ suggestions."), 12));
        Button sendBtn = Ui.button(this, t("Atur jeda & batas", "Set delay & limit"), true);
        Ui.setIconText(sendBtn, Ui.I_CLOCK, t("Atur jeda & batas", "Set delay & limit"));
        sendBtn.setOnClickListener(v -> Ui.sendSettingsDialog(this, true, () -> {
            toast(t("Jeda & batas kirim tersimpan", "Send delay & limit saved"));
            render();
        }));
        sendCard.addView(sendBtn);
        content.addView(sendCard);

        LinearLayout summary = Ui.cardView(this);
        LinearLayout summaryHead = Ui.row(this);
        summaryHead.addView(Ui.icon(this, Ui.I_BELL, 16, Ui.ACCENT));
        summaryHead.addView(Ui.text(this, "  " + t("Ringkasan harian", "Daily summary"), 17, true));
        summary.addView(summaryHead);
        summary.addView(Ui.muted(this, t(
                "Satu notifikasi ringkasan tiap hari pada jam pilihan: akun tertaut, sesi kedaluwarsa, sisa token terendah yang terbaca, jadwal hari ini, dan backup terakhir. Tab hangat tidak ikut dihitung.",
                "One summary notification each day at the chosen time: linked accounts, expired sessions, lowest tokens left read, today's schedules, and last backup. Warm tabs are not counted."), 13));
        boolean summaryOn = "1".equals(Store.setting(this, "daily_summary_on", "0"));
        summary.addView(switchRow(t("Kirim ringkasan harian", "Send daily summary"), summaryOn,
                (b, checked) -> {
                    if (checked && Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                                    != PackageManager.PERMISSION_GRANTED)
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 63);
                    Store.setSetting(this, "daily_summary_on", checked ? "1" : "0");
                    Scheduler.scheduleDailySummary(this);
                    toast(checked
                            ? t("Ringkasan harian aktif pukul ", "Daily summary on at ")
                                    + dailySummaryTimeLabel()
                            : t("Ringkasan harian mati", "Daily summary off"));
                    render();
                }));
        LinearLayout timeRow = Ui.row(this);
        timeRow.setMinimumHeight(Ui.dp(this, 48));
        timeRow.addView(Ui.text(this, t("Jam ringkasan", "Summary time"), Ui.TYPE_BODY, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button timeBtn = Ui.button(this, dailySummaryTimeLabel(), false);
        Ui.setIconText(timeBtn, Ui.I_CLOCK, dailySummaryTimeLabel());
        timeBtn.setContentDescription(t("Jam ringkasan harian, kini ", "Daily summary time, now ")
                + dailySummaryTimeLabel() + t(". Ketuk untuk mengubah.", ". Tap to change."));
        timeBtn.setOnClickListener(v -> {
            int hour = Math.max(0, Math.min(23, Ui.settingInt(this, "daily_summary_hour", 7)));
            int minute = Math.max(0, Math.min(59, Ui.settingInt(this, "daily_summary_minute", 0)));
            android.app.TimePickerDialog picker = new android.app.TimePickerDialog(this,
                    (view, h, m) -> {
                        Store.setSetting(this, "daily_summary_hour", String.valueOf(h));
                        Store.setSetting(this, "daily_summary_minute", String.valueOf(m));
                        Scheduler.scheduleDailySummary(this);
                        toast(t("Jam ringkasan diubah ke ", "Summary time set to ")
                                + dailySummaryTimeLabel());
                        render();
                    }, hour, minute, true);
            picker.setTitle(t("Jam ringkasan harian", "Daily summary time"));
            picker.show();
            Ui.styleDialogWindow(picker);
        });
        timeRow.addView(timeBtn);
        summary.addView(timeRow);
        content.addView(summary);

        LinearLayout settingsFile = Ui.cardView(this);
        settingsFile.addView(Ui.text(this, t("Ekspor & impor pengaturan", "Export & import settings"), 17, true));
        settingsFile.addView(Ui.muted(this, t(
                "Berkas JSON berisi pengaturan aplikasi: grup, pustaka prompt, jadwal (jadwal aktif ikut berjalan di perangkat tujuan), catatan akun, tag/favorit/mode desktop/ambang token per akun, serta pilihan tampilan/kirim termasuk mode privasi dan interval backup. Tanpa sesi login, cookie, kata sandi, dan proxy — akun tetap masuk sendiri di perangkat tujuan. Jaga berkas ini bila catatan akun bersifat pribadi.",
                "The JSON file holds app settings: groups, prompt library, schedules (active schedules will run on the target device), account notes, per-account tag/favorite/desktop mode/token threshold, and display/send choices including privacy mode and backup interval. No login sessions, cookies, passwords, or proxies — accounts still sign in themselves on the target device. Guard this file if account notes are private."), 13));
        LinearLayout sfRow = Ui.row(this);
        Button expSettings = Ui.button(this, t("Ekspor pengaturan", "Export settings"), true);
        Ui.setIconText(expSettings, Ui.I_EXPORT, t("Ekspor pengaturan", "Export settings"));
        expSettings.setOnClickListener(v -> {
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.setType("application/json");
            create.putExtra(Intent.EXTRA_TITLE, "remuse-pengaturan.json");
            create.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(create, 75);
        });
        sfRow.addView(expSettings, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button impSettings = Ui.button(this, t("Impor pengaturan", "Import settings"), false);
        Ui.setIconText(impSettings, Ui.I_IMPORT, t("Impor pengaturan", "Import settings"));
        impSettings.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("application/json");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick, 76);
        });
        sfRow.addView(impSettings, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        settingsFile.addView(sfRow);
        content.addView(settingsFile);

        LinearLayout update = Ui.cardView(this);
        update.addView(Ui.text(this, t("Pembaruan aplikasi", "App updates"), 17, true));
        LinearLayout verRow = Ui.row(this);
        verRow.addView(Ui.icon(this, Ui.I_CLOUD_DOWN, 16, Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET),
                new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 48)));
        verRow.addView(Ui.text(this, t("Versi ", "Version ") + appVersion(), 16, true));
        update.addView(verRow);
        updateText = Ui.muted(this, UPDATE_REPO.isEmpty() ? t("Cek pembaruan belum aktif: repo GitHub Remuse belum diatur.", "Update check is not active yet: the Remuse GitHub repo is not configured.") : t("Cek rilis terbaru di GitHub.", "Check the latest GitHub release."), 14);
        update.addView(updateText);
        Button upd = Ui.button(this, t("Cek pembaruan", "Check for updates"), true);
        Ui.setIconText(upd, Ui.I_CLOUD_DOWN, t("Cek pembaruan", "Check for updates"));
        upd.setOnClickListener(v -> checkUpdate());
        update.addView(upd);
        content.addView(update);

        LinearLayout about = Ui.cardView(this);
        about.addView(Ui.text(this, t("Tentang Remuse", "About Remuse"), 17, true));
        about.addView(Ui.muted(this, t("Wrapper multi-akun Muse: 20 akun terisolasi proses, Broadcast, Muse Talk, proxy per akun, monitor pemakaian. Anda masuk langsung di muse.ai; aplikasi tidak meminta kata sandi muse.ai, dan cookie sesi tersimpan terisolasi per akun di perangkat ini.",
                "Multi-account Muse wrapper: 20 process-isolated accounts, Broadcast, Muse Talk, per-account proxy, usage monitor. You sign in directly on muse.ai; the app never asks for your muse.ai password, and session cookies are stored isolated per account on this device."), 13));
        content.addView(about);
    }

    private String dailySummaryTimeLabel() {
        int hour = Ui.settingInt(this, "daily_summary_hour", 7);
        int minute = Ui.settingInt(this, "daily_summary_minute", 0);
        return Ui.timeLabel(this, hour, minute); // ID 07.00, EN 07:00
    }
    // --- A3/A4: impor pengaturan divalidasi di MainActivity sebelum Store ---
    private static int clampImportInt(JSONObject o, String key, int lo, int hi) {
        if (!o.has(key)) return 0;
        int v;
        try { v = Integer.parseInt(String.valueOf(o.opt(key)).trim()); }
        catch (Exception e) { o.remove(key); return 1; }
        int clamped = Math.max(lo, Math.min(hi, v));
        try { o.put(key, String.valueOf(clamped)); } catch (Exception ignored) {}
        return clamped != v ? 1 : 0;
    }
    private static int whitelistImport(JSONObject o, String key, String... allowed) {
        if (!o.has(key)) return 0;
        String v = String.valueOf(o.opt(key)).trim();
        for (String a : allowed) if (a.equals(v)) return 0;
        o.remove(key);
        return 1;
    }
    /** Salinan tersanitasi + hitungan jujur untuk pratinjau/terapkan. */
    private static class ImportPlan {
        JSONObject pkg;
        int settings, groups, templates, schedules, activeSchedules, notes, metaSlots;
        int adjusted; // nilai di-clamp/dibuang/didedup
        boolean emptyArraysIgnored;
        boolean turnsPrivacyOff, turnsBackupOn;
        int total() { return settings + groups + templates + schedules + metaSlots; }
    }
    private ImportPlan sanitizeImport(JSONObject root) {
        ImportPlan plan = new ImportPlan();
        try { plan.pkg = new JSONObject(root.toString()); }
        catch (Exception e) { plan.pkg = new JSONObject(); return plan; }
        JSONObject pkg = plan.pkg;
        JSONObject settings = pkg.optJSONObject("settings");
        if (settings != null) {
            // Jeda raksasa tidak boleh mengunci antrean; batas sama dialog jeda.
            plan.adjusted += clampImportInt(settings, "bc_delay_min", 0, 3600);
            plan.adjusted += clampImportInt(settings, "bc_delay_max", 0, 3600);
            try {
                int min = settings.has("bc_delay_min")
                        ? Integer.parseInt(settings.optString("bc_delay_min", "0")) : 0;
                int max = settings.has("bc_delay_max")
                        ? Integer.parseInt(settings.optString("bc_delay_max", "0")) : min;
                if (max < min) { settings.put("bc_delay_max", String.valueOf(min)); plan.adjusted++; }
            } catch (Exception ignored) {}
            plan.adjusted += clampImportInt(settings, "send_limit_day", 0, 10000);
            plan.adjusted += clampImportInt(settings, "offline_retry_max", 0, 10);
            plan.adjusted += clampImportInt(settings, "ram_idle_min", 1, 240);
            plan.adjusted += clampImportInt(settings, "usage_auto_min", 5, 1440);
            plan.adjusted += clampImportInt(settings, "daily_summary_hour", 0, 23);
            plan.adjusted += clampImportInt(settings, "daily_summary_minute", 0, 59);
            plan.adjusted += whitelistImport(settings, "theme", "light", "dark", "system");
            plan.adjusted += whitelistImport(settings, "lang", "id", "en");
            plan.adjusted += whitelistImport(settings, "layout", "grid", "list");
            plan.adjusted += whitelistImport(settings, "wallpaper",
                    "none", "aurora", "senja", "hutan", "laut", "custom");
            plan.adjusted += whitelistImport(settings, "backup_interval",
                    "off", "daily", "weekly");
            for (String key : new String[]{"privacy_mode", "liquid_glass", "ram_saver",
                    "keepalive", "usage_auto", "acc_notify", "daily_summary_on"})
                plan.adjusted += whitelistImport(settings, key, "0", "1");
            java.util.Iterator<String> keys = settings.keys();
            while (keys.hasNext()) if (Features.settingsKeyAllowed(keys.next())) plan.settings++;
            plan.turnsPrivacyOff = Store.privacyMode(this)
                    && "0".equals(settings.optString("privacy_mode", "1"));
            String backupNow = Store.setting(this, "backup_interval", "off");
            String backupNext = settings.optString("backup_interval", backupNow);
            plan.turnsBackupOn = "off".equals(backupNow) && !"off".equals(backupNext);
        }
        // Array kosong tidak menghapus data lama: kuncinya dibuang dari paket.
        for (String key : new String[]{"groups", "templates", "schedules"}) {
            JSONArray arr = pkg.optJSONArray(key);
            if (arr != null && arr.length() == 0) {
                pkg.remove(key);
                plan.emptyArraysIgnored = true;
            }
        }
        JSONArray groups = pkg.optJSONArray("groups");
        if (groups != null) {
            JSONArray clean = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < groups.length() && clean.length() < 50; i++) {
                JSONObject g = groups.optJSONObject(i);
                if (g == null) { plan.adjusted++; continue; }
                String id = g.optString("id", "").trim();
                String name = g.optString("name", "").trim();
                if (id.isEmpty() || name.isEmpty() || !seen.add(id)) { plan.adjusted++; continue; }
                try {
                    JSONObject o = new JSONObject();
                    o.put("id", id);
                    o.put("name", name.length() > 60 ? name.substring(0, 60) : name);
                    clean.put(o);
                } catch (Exception ignored) {}
            }
            if (groups.length() > 50) plan.adjusted += groups.length() - 50;
            try { pkg.put("groups", clean); } catch (Exception ignored) {}
            plan.groups = clean.length();
            if (clean.length() == 0) { pkg.remove("groups"); plan.emptyArraysIgnored = true; }
        }
        JSONArray templates = pkg.optJSONArray("templates");
        if (templates != null) {
            JSONArray clean = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < templates.length() && clean.length() < Store.PROMPT_MAX; i++) {
                JSONObject tp = templates.optJSONObject(i);
                if (tp == null || tp.optString("text", "").isEmpty()) { plan.adjusted++; continue; }
                String id = tp.optString("id", "").trim();
                if (!id.isEmpty() && !seen.add(id)) { plan.adjusted++; continue; }
                clean.put(tp);
            }
            if (templates.length() > Store.PROMPT_MAX)
                plan.adjusted += templates.length() - Store.PROMPT_MAX;
            try { pkg.put("templates", clean); } catch (Exception ignored) {}
            plan.templates = clean.length();
            if (clean.length() == 0) { pkg.remove("templates"); plan.emptyArraysIgnored = true; }
        }
        JSONArray schedules = pkg.optJSONArray("schedules");
        if (schedules != null) {
            JSONArray clean = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < schedules.length() && clean.length() < 50; i++) {
                JSONObject sch = schedules.optJSONObject(i);
                if (sch == null) { plan.adjusted++; continue; }
                String id = sch.optString("id", "").trim();
                if (!id.isEmpty() && !seen.add(id)) { plan.adjusted++; continue; }
                try {
                    sch.put("hour", Math.max(0, Math.min(23, sch.optInt("hour", 0))));
                    sch.put("minute", Math.max(0, Math.min(59, sch.optInt("minute", 0))));
                    String msg = sch.optString("message", "");
                    if (msg.length() > 20000) { sch.put("message", msg.substring(0, 20000)); plan.adjusted++; }
                    JSONArray targets = sch.optJSONArray("targets");
                    JSONArray dedup = new JSONArray();
                    java.util.Set<Integer> seenSlot = new java.util.HashSet<>();
                    if (targets != null) for (int k = 0; k < targets.length(); k++) {
                        int slot = targets.optInt(k, -1);
                        if (slot >= 1 && slot <= Store.SLOT_TOTAL && seenSlot.add(slot))
                            dedup.put(slot);
                        else plan.adjusted++;
                    }
                    sch.put("targets", dedup);
                } catch (Exception ignored) {}
                if (sch.optBoolean("enabled", false)) plan.activeSchedules++;
                clean.put(sch);
            }
            if (schedules.length() > 50) plan.adjusted += schedules.length() - 50;
            try { pkg.put("schedules", clean); } catch (Exception ignored) {}
            plan.schedules = clean.length();
            if (clean.length() == 0) { pkg.remove("schedules"); plan.emptyArraysIgnored = true; }
        }
        JSONObject meta = pkg.optJSONObject("slotsMeta");
        if (meta != null) {
            JSONArray order = meta.optJSONArray("order");
            if (order != null) {
                JSONArray dedup = new JSONArray();
                java.util.Set<Integer> seenSlot = new java.util.HashSet<>();
                for (int i = 0; i < order.length(); i++) {
                    int slot = order.optInt(i, -1);
                    if (slot >= 1 && slot <= Store.SLOT_TOTAL && seenSlot.add(slot)) dedup.put(slot);
                    else plan.adjusted++;
                }
                try {
                    if (dedup.length() == 0) meta.remove("order");
                    else meta.put("order", dedup);
                } catch (Exception ignored) {}
            }
            JSONObject slots = meta.optJSONObject("slots");
            if (slots != null) {
                java.util.Iterator<String> keys = slots.keys();
                while (keys.hasNext()) {
                    JSONObject m = slots.optJSONObject(keys.next());
                    if (m == null) continue;
                    plan.metaSlots++;
                    if (!m.optString("note", "").trim().isEmpty()) plan.notes++;
                }
            }
            if (meta.length() == 0) pkg.remove("slotsMeta");
        }
        return plan;
    }
    private void previewImportSettings(JSONObject root) {
        boolean validKind = "settings".equals(root.optString("kind", ""))
                && root.optInt("version", -1) == 1;
        if (!validKind) {
            // Pasti ditolak Store, bukan "kemungkinan": tidak ada tombol impor.
            Ui.dialog(this).setTitle(t("Impor pengaturan", "Import settings"))
                    .setMessage(t("Berkas ini bukan ekspor pengaturan Remuse versi 1, jadi impor ditolak dan tidak ada yang diubah. Pilih berkas hasil Ekspor pengaturan.",
                            "This file is not a Remuse settings export version 1, so import is rejected and nothing changes. Choose a file from Export settings."))
                    .setPositiveButton(t("Tutup", "Close"), null).show();
            return;
        }
        ImportPlan plan = sanitizeImport(root);
        StringBuilder preview = new StringBuilder();
        preview.append(t("Pengaturan: ", "Settings: ")).append(plan.settings)
                .append("\n").append(t("Grup: ", "Groups: ")).append(plan.groups)
                .append("\n").append(t("Pustaka prompt: ", "Prompt library: ")).append(plan.templates)
                .append("\n").append(t("Jadwal: ", "Schedules: ")).append(plan.schedules)
                .append(t(" (", " (")).append(plan.activeSchedules)
                .append(t(" aktif, akan berjalan di perangkat ini)", " active, will run on this device)"))
                .append("\n").append(t("Catatan akun: ", "Account notes: ")).append(plan.notes)
                .append("\n").append(t("Meta akun (tag/favorit/desktop/ambang): ",
                        "Account meta (tag/favorite/desktop/threshold): ")).append(plan.metaSlots);
        if (plan.emptyArraysIgnored)
            preview.append("\n\n").append(t(
                    "Daftar kosong di berkas diabaikan; grup/pustaka prompt/jadwal yang ada tidak dihapus.",
                    "Empty lists in the file are ignored; existing groups/prompt library/schedules are not deleted."));
        if (plan.adjusted > 0)
            preview.append("\n\n").append(Store.countLabel(this, plan.adjusted,
                    "nilai di luar batas/duplikat disesuaikan atau dibuang sebelum diterapkan.",
                    "out-of-range/duplicate value is adjusted or dropped before applying.",
                    "out-of-range/duplicate values are adjusted or dropped before applying."));
        if (plan.turnsPrivacyOff)
            preview.append("\n\n").append(t(
                    "Perhatian: berkas ini mematikan mode privasi yang sedang aktif. Nama & foto akun akan tampil lagi sesudah impor.",
                    "Warning: this file turns off the currently active privacy mode. Account names & photos will show again after import."));
        if (plan.turnsBackupOn)
            preview.append("\n\n").append(t(
                    "Perhatian: berkas ini menyalakan backup otomatis. Backup hanya berjalan bila folder dan kata sandi backup sudah terpasang di perangkat ini.",
                    "Warning: this file turns on automatic backup. Backup runs only if a backup folder and password are already set on this device."));
        preview.append("\n\n").append(t(
                "Isi berkas menimpa pengaturan saat ini. Tanpa sesi login, cookie, kata sandi, dan proxy; akun dan login yang ada tidak berubah.",
                "File contents overwrite current settings. No login sessions, cookies, passwords, or proxies; existing accounts and logins do not change."));
        Ui.dialog(this).setTitle(t("Impor pengaturan ini?", "Import these settings?"))
                .setMessage(preview.toString())
                .setPositiveButton(t("Impor pengaturan", "Import settings"),
                        (d, w) -> confirmSensitiveImport(plan))
                .setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    /** Impor tidak diam-diam mematikan privasi/menyalakan backup. */
    private void confirmSensitiveImport(ImportPlan plan) {
        if (!plan.turnsPrivacyOff && !plan.turnsBackupOn) { applyImport(plan); return; }
        StringBuilder msg = new StringBuilder();
        if (plan.turnsPrivacyOff) msg.append(t(
                "Mode privasi akan dimatikan; nama & foto akun tampil lagi di aplikasi dan widget.",
                "Privacy mode will be turned off; account names & photos will show again in the app and widgets."));
        if (plan.turnsBackupOn) {
            if (msg.length() > 0) msg.append("\n\n");
            msg.append(t("Backup otomatis akan dinyalakan (berjalan bila folder & kata sandi backup terpasang).",
                    "Automatic backup will be turned on (runs if a backup folder & password are set)."));
        }
        Ui.dialog(this).setTitle(t("Konfirmasi perubahan sensitif", "Confirm sensitive change"))
                .setMessage(msg.toString())
                .setPositiveButton(t("Tetap impor", "Import anyway"), (d, w) -> applyImport(plan))
                .setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    private void applyImport(ImportPlan plan) {
        if (plan.total() == 0) {
            toast(t("Tidak ada entri valid di berkas; tidak ada yang diubah.",
                    "No valid entries in the file; nothing was changed."));
            return;
        }
        java.util.Set<String> oldScheduleIds = new java.util.HashSet<>();
        JSONArray before = Store.schedules(this);
        for (int i = 0; i < before.length(); i++) {
            JSONObject sch = before.optJSONObject(i);
            if (sch != null && !sch.optString("id", "").isEmpty())
                oldScheduleIds.add(sch.optString("id", ""));
        }
        String themeBefore = Store.setting(this, "theme", "light")
                + "|" + Store.setting(this, "lang", "id")
                + "|" + Store.setting(this, "wallpaper", "none")
                + "|" + Store.setting(this, "liquid_glass", "1");
        int applied = Store.importSettings(this, plan.pkg);
        if (applied <= 0) {
            toast(t("Pengaturan gagal diimpor. Tidak ada perubahan yang diterapkan.",
                    "Settings could not be imported. No changes were applied."));
            return;
        }
        // A3: batalkan alarm jadwal lama yang tidak ada lagi, lalu pasang
        // ulang semua (jadwal baru + backup + ringkasan) lewat rearmAll.
        java.util.Set<String> newScheduleIds = new java.util.HashSet<>();
        JSONArray after = Store.schedules(this);
        for (int i = 0; i < after.length(); i++) {
            JSONObject sch = after.optJSONObject(i);
            if (sch != null && !sch.optString("id", "").isEmpty())
                newScheduleIds.add(sch.optString("id", ""));
        }
        for (String id : oldScheduleIds)
            if (!newScheduleIds.contains(id)) Scheduler.cancelBroadcast(this, id);
        Scheduler.rearmAll(this);
        WidgetProvider.refresh(this);
        // Hitungan jujur per bagian dari paket tersanitasi, bukan satu angka kabur.
        toast(t("Pengaturan diimpor: ", "Settings imported: ")
                + Store.countLabel(this, plan.settings, "pengaturan", "setting", "settings")
                + ", " + Store.countLabel(this, plan.groups, "grup", "group", "groups")
                + ", " + Store.countLabel(this, plan.templates, "pustaka prompt",
                        "prompt", "prompts")
                + ", " + Store.countLabel(this, plan.schedules, "jadwal", "schedule", "schedules")
                + " (" + plan.activeSchedules + t(" aktif)", " active)")
                + ", " + Store.countLabel(this, plan.notes, "catatan akun",
                        "account note", "account notes") + ".");
        String themeAfter = Store.setting(this, "theme", "light")
                + "|" + Store.setting(this, "lang", "id")
                + "|" + Store.setting(this, "wallpaper", "none")
                + "|" + Store.setting(this, "liquid_glass", "1");
        if (!themeBefore.equals(themeAfter)) recreate();
        else render();
    }
    private View choiceRow(String label, String[][] options, String key) {
        return choiceRow(label, options, key, options[0][0]);
    }
    private View choiceRow(String label, String[][] options, String key, String def) {
        LinearLayout wrap = Ui.col(this);
        TextView choiceLabel = Ui.text(this, label, Ui.TYPE_SMALL, true);
        choiceLabel.setPadding(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
        wrap.addView(choiceLabel);
        String current = Store.setting(this, key, def);
        int cols = options.length <= 2 ? options.length : (options.length == 4 ? 2 : 3);
        LinearLayout row = null;
        for (int i = 0; i < options.length; i++) {
            if (i % cols == 0) { row = Ui.row(this); wrap.addView(row); }
            final String[] opt = options[i];
            Button b = markChip(Ui.chipButton(this, opt[1], opt[0].equals(current)), opt[1], opt[0].equals(current));
            b.setTextSize(Ui.TYPE_SMALL);
            b.setMaxLines(2);
            b.setOnClickListener(v -> {
                Store.setSetting(this, key, opt[0]);
                if ("backup_interval".equals(key)) Scheduler.scheduleBackup(this);
                if ("lang".equals(key) || "theme".equals(key) || "wallpaper".equals(key)) recreate();
                else render();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
            row.addView(b, blp);
        }
        // Baris terakhir tidak penuh: spacer agar lebar chip tetap seragam sekolom.
        if (row != null) {
            int rest = options.length % cols;
            if (rest != 0) for (int s = rest; s < cols; s++) {
                View spacer = new View(this);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                slp.setMargins(Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_4));
                row.addView(spacer, slp);
            }
        }
        return wrap;
    }

    private void startKeepAlive() {
        Intent svc = new Intent(this, KeepAliveService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
        } catch (Exception ignored) {}
    }

    private String maskHost(String host) {
        if (host == null || host.isEmpty()) return host == null ? "" : host;
        return host.contains(":") ? "[" + host + "]" : host;
    }
    /** Host proxy valid: hostname, IPv4, atau IPv6 (tanpa skema/path/spasi). */
    private boolean validProxyHost(String raw) {
        if (raw == null) return false;
        String h = raw.trim();
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        if (h.isEmpty() || h.length() > 253 || h.contains(" ") || h.contains("/")
                || h.contains("@") || h.contains("://")) return false;
        if (h.contains(":")) // IPv6: grup heksadesimal dipisah titik dua
            return h.matches("[0-9a-fA-F:]+") && h.contains("::") || h.matches("([0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}");
        return h.matches("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?");
    }
    private String cleanProxyHost(String raw) {
        String h = raw == null ? "" : raw.trim();
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        return h;
    }
    /** Satu baris proxy: host:port[:user:pass], [ipv6]:port[:user:pass], atau skema://user:pass@host:port. */
    private JSONObject parseProxyLine(String line, String type) {
        if (line == null) return null;
        String text = line.trim();
        if (text.isEmpty()) return null;
        String ty = "socks5".equals(type) ? "socks5" : "http";
        String host = "", user = "", pass = "";
        int port = 0;
        try {
            if (text.contains("://")) {
                java.net.URI uri = new java.net.URI(text);
                if ("socks5".equalsIgnoreCase(uri.getScheme())) ty = "socks5";
                else if (!"http".equalsIgnoreCase(uri.getScheme())
                        && !"https".equalsIgnoreCase(uri.getScheme())) return null;
                host = uri.getHost() == null ? "" : uri.getHost();
                port = uri.getPort();
                String ui = uri.getUserInfo();
                if (ui != null) {
                    int c = ui.indexOf(':');
                    user = c >= 0 ? ui.substring(0, c) : ui;
                    pass = c >= 0 ? ui.substring(c + 1) : "";
                }
            } else if (text.startsWith("[")) {
                int close = text.indexOf(']');
                if (close < 0 || close + 1 >= text.length() || text.charAt(close + 1) != ':') return null;
                host = text.substring(1, close);
                String[] parts = text.substring(close + 2).split(":", -1);
                port = Integer.parseInt(parts[0].trim());
                if (parts.length > 1) user = parts[1].trim();
                if (parts.length > 2)
                    pass = String.join(":", java.util.Arrays.copyOfRange(parts, 2, parts.length));
            } else {
                String[] parts = text.split(":", -1);
                if (parts.length < 2) return null;
                host = parts[0].trim();
                port = Integer.parseInt(parts[1].trim());
                if (parts.length > 2) user = parts[2].trim();
                if (parts.length > 3)
                    pass = String.join(":", java.util.Arrays.copyOfRange(parts, 3, parts.length));
            }
        } catch (Exception e) { return null; }
        if (!validProxyHost(host) || port < 1 || port > 65535) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", true);
            o.put("type", ty);
            o.put("host", cleanProxyHost(host));
            o.put("port", port);
            o.put("user", user);
            o.put("pass", pass);
            return o;
        } catch (Exception e) { return null; }
    }
    private String proxyLineText(JSONObject rp, boolean maskPass) {
        String host = maskHost(rp.optString("host", ""));
        StringBuilder sb = new StringBuilder(host).append(":").append(rp.optInt("port", 0));
        if (!rp.optString("user", "").isEmpty()) {
            sb.append(":").append(rp.optString("user", "")).append(":");
            sb.append(maskPass && !rp.optString("pass", "").isEmpty()
                    ? "••••" : rp.optString("pass", ""));
        }
        return sb.toString();
    }
    /** Tab hangat ditutup agar proxy baru berlaku saat dibuka lagi; yang bekerja dibiarkan + diperingatkan. */
    private void applyProxyToWarmTabs(String key) {
        List<Integer> affected = new ArrayList<>();
        if ("global".equals(key)) affected.addAll(Store.warmSlots(this));
        else if (key.startsWith("slot")) {
            try {
                int slot = Integer.parseInt(key.substring(4));
                if (Store.isWarm(this, slot)) affected.add(slot);
            } catch (Exception ignored) {}
        }
        int closed = 0, busy = 0;
        for (int slot : affected) {
            if (Store.work(this, slot).optBoolean("working", false)) { busy++; continue; }
            Intent i = new Intent(BaseAccountActivity.ACTION_CLOSE);
            i.setPackage(getPackageName()); i.putExtra("slot", slot);
            sendBroadcast(i);
            Store.clearWarm(this, slot);
            closed++;
        }
        if (busy > 0) toast(t("Proxy tersimpan. ", "Proxy saved. ")
                + Store.countLabel(this, busy, "tab hangat sedang bekerja",
                        "warm tab is working", "warm tabs are working")
                + t("; proxy baru berlaku sesudah tab itu dibuka ulang.",
                        "; the new proxy applies after reopening them."));
        else if (closed > 0) toast(t("Proxy tersimpan. Tab hangat ditutup agar proxy baru berlaku saat akun dibuka lagi.",
                "Proxy saved. Warm tabs were closed so the new proxy applies on reopen."));
        else toast(t("Proxy tersimpan. Berlaku saat akun dibuka.", "Proxy saved. Applies when the account is opened."));
    }

    void proxyDialog(String key, String title) {
        JSONObject p = Store.proxyRaw(this, key);
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        String lastOk = Store.setting(this, "proxy_ok_" + key, "");
        if (p.optBoolean("enabled", false) && "0".equals(lastOk)) {
            TextView fail = Ui.text(this, t("Tes proxy terakhir gagal. Periksa host/port/kredensial, atau gilir ke proxy berikutnya.",
                    "The last proxy test failed. Check host/port/credentials, or rotate to the next proxy."), 13, true);
            fail.setTextColor(dangerColor());
            form.addView(fail);
        }
        Switch enabled = addSwitchRow(form, t("Proxy aktif", "Proxy enabled"),
                p.optBoolean("enabled", false), null);
        EditText type = labeledField(form, t("Tipe", "Type"), "http / socks5", p.optString("type", "http"));
        EditText host = labeledField(form, "Host", t("mis. proxy.contoh.com atau [2001:db8::1]",
                "e.g. proxy.example.com or [2001:db8::1]"), maskHost(p.optString("host", "")));
        EditText port = labeledField(form, "Port", "8080",
                p.optInt("port", 0) > 0 ? String.valueOf(p.optInt("port")) : "");
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        EditText user = labeledField(form, t("Nama pengguna (opsional)", "Username (optional)"), "",
                p.optString("user", ""));
        EditText pass = labeledField(form, t("Kata sandi (opsional)", "Password (optional)"), "",
                p.optString("pass", ""));
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Switch failClosed = addSwitchRow(form,
                t("Bila proxy gagal, jangan sambung langsung (fail-closed)",
                        "If the proxy fails, do not connect directly (fail-closed)"),
                p.optBoolean("failClosed", false)
                        || "1".equals(Store.setting(this, "proxy_failclosed_" + key, "0")), null);
        EditText quick = labeledField(form, t("Impor cepat", "Quick import"),
                "host:port:user:pass", "");
        TextView error = Ui.muted(this, "", 13);
        error.setTextColor(dangerColor());
        Button fill = Ui.button(this, t("Isi dari teks", "Fill from text"), false);
        Ui.setIconText(fill, Ui.I_IMPORT, t("Isi dari teks", "Fill from text"));
        fill.setOnClickListener(v -> {
            JSONObject parsed = parseProxyLine(quick.getText().toString(),
                    type.getText().toString().trim().toLowerCase(Locale.US));
            if (parsed == null) {
                error.setText(t("Format tidak terbaca. Pakai host:port:user:pass, [ipv6]:port:user:pass, atau http://user:pass@host:port.",
                        "Unreadable format. Use host:port:user:pass, [ipv6]:port:user:pass, or http://user:pass@host:port."));
                return;
            }
            error.setText("");
            type.setText(parsed.optString("type", "http"));
            host.setText(maskHost(parsed.optString("host", "")));
            port.setText(String.valueOf(parsed.optInt("port", 0)));
            user.setText(parsed.optString("user", ""));
            pass.setText(parsed.optString("pass", ""));
            enabled.setChecked(true);
        });
        form.addView(fill);
        TextView testResult = Ui.muted(this, "", 13);
        String[] testedSignature = {""};
        boolean[] testedOk = {false};
        Button test = Ui.button(this, t("Tes calon proxy", "Test candidate proxy"), false);
        Ui.setIconText(test, Ui.I_BOLT, t("Tes calon proxy", "Test candidate proxy"));
        test.setOnClickListener(v -> {
            JSONObject candidate = readProxyCandidate(type, host, port, user, pass, error);
            if (candidate == null) return;
            testResult.setText(t("Menguji calon proxy…", "Testing candidate proxy…"));
            testProxyAsync(candidate, (ok, detail) -> {
                testedSignature[0] = candidate.toString();
                testedOk[0] = ok;
                testResult.setText(ok
                        ? t("Berhasil · IP keluar ", "OK · outgoing IP ") + detail
                        : t("Gagal: ", "Failed: ") + detail);
                testResult.setTextColor(ok ? okColor() : dangerColor());
            });
        });
        form.addView(test);
        form.addView(testResult);
        // Daftar giliran: kata sandi ditampilkan tersamar; baris tersamar yang
        // tidak diubah memulihkan kata sandi aslinya saat disimpan.
        JSONArray rotList = Store.proxyList(this, key);
        StringBuilder rotText = new StringBuilder();
        for (int i = 0; i < rotList.length(); i++) {
            JSONObject rp = rotList.optJSONObject(i);
            if (rp == null) continue;
            if (rotText.length() > 0) rotText.append("\n");
            rotText.append(proxyLineText(rp, true));
        }
        EditText rot = labeledField(form,
                t("Daftar giliran proxy (satu per baris)", "Proxy rotation list (one per line)"),
                "host1:8080\nhost2:8080:user:pass", rotText.toString());
        rot.setSingleLine(false);
        rot.setMinLines(2);
        form.addView(Ui.muted(this, t("Kata sandi di daftar ditampilkan tersamar (••••). Tes manual tidak menggilir; giliran terjadi saat tes berkala gagal dan gilir otomatis menyala, atau lewat tombol gilir di bawah.",
                "Passwords in the list are shown masked (••••). A manual test does not rotate; rotation happens when a periodic test fails with auto-rotate on, or via the rotate button below."), 12));
        Switch autoRot = addSwitchRow(form,
                t("Gilir otomatis bila tes berkala gagal", "Auto-rotate when a periodic test fails"),
                "1".equals(Store.setting(this, "proxy_autorotate_" + key, "1")), null);
        Button rotateNow = Ui.button(this, t("Gilir ke proxy berikutnya", "Rotate to next proxy"), false);
        rotateNow.setOnClickListener(v -> {
            JSONArray list = parseProxyList(rot.getText().toString(),
                    type.getText().toString().trim().toLowerCase(Locale.US), rotList);
            if (list.length() < 2) {
                error.setText(t("Isi minimal 2 baris daftar giliran yang valid dulu.",
                        "Add at least 2 valid rotation lines first."));
                return;
            }
            error.setText("");
            int idx = Features.rotateProxyIndex(Store.proxyIndex(this, key), list.length());
            Store.setProxyIndex(this, key, idx);
            Store.saveProxyList(this, key, list);
            JSONObject next = list.optJSONObject(idx);
            if (next != null) {
                host.setText(maskHost(next.optString("host", "")));
                port.setText(String.valueOf(next.optInt("port", 0)));
                user.setText(next.optString("user", ""));
                pass.setText(next.optString("pass", ""));
                enabled.setChecked(true);
                testedSignature[0] = "";
                testResult.setTextColor(Ui.muted(this));
                testResult.setText(t("Proxy berikutnya terisi (#", "Next proxy filled in (#") + (idx + 1)
                        + " · " + maskHost(next.optString("host", ""))
                        + t("). Ketuk Simpan agar berlaku.", "). Tap Save to apply."));
            }
        });
        form.addView(rotateNow);
        form.addView(error);
        android.app.AlertDialog dlg = Ui.dialog(this).setTitle("Proxy — " + title)
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan", "Save"), null)
                .setNegativeButton(t("Batal", "Cancel"), null).create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(x -> {
                    if (!enabled.isChecked()) {
                        saveProxyFromDialog(key, type, host, port, user, pass, false,
                                failClosed.isChecked(), rot, rotList, autoRot.isChecked());
                        dlg.dismiss();
                        return;
                    }
                    JSONObject candidate = readProxyCandidate(type, host, port, user, pass, error);
                    if (candidate == null) return;
                    JSONArray list = parseProxyList(rot.getText().toString(),
                            candidate.optString("type", "http"), rotList);
                    int invalid = countInvalidProxyLines(rot.getText().toString());
                    if (invalid > 0) {
                        error.setText(t("Ada ", "There are ") + invalid
                                + t(" baris daftar giliran tidak valid; perbaiki atau hapus baris itu.",
                                        " invalid rotation line(s); fix or remove them."));
                        return;
                    }
                    // Calon yang belum teruji dites dulu; gagal = tidak disimpan
                    // kecuali pengguna mengetuk Simpan sekali lagi sesudah peringatan.
                    if (!candidate.toString().equals(testedSignature[0])) {
                        testResult.setText(t("Menguji calon proxy sebelum disimpan…",
                                "Testing candidate proxy before saving…"));
                        testProxyAsync(candidate, (ok, detail) -> {
                            testedSignature[0] = candidate.toString();
                            testedOk[0] = ok;
                            if (ok) {
                                saveProxyFromDialog(key, type, host, port, user, pass, true,
                                        failClosed.isChecked(), rot, rotList, autoRot.isChecked());
                                dlg.dismiss();
                            } else {
                                testResult.setTextColor(dangerColor());
                                testResult.setText(t("Tes calon gagal: ", "Candidate test failed: ") + detail
                                        + t(". Ketuk Simpan sekali lagi untuk menyimpan tetap, atau perbaiki dulu.",
                                                ". Tap Save again to save anyway, or fix it first."));
                            }
                        });
                        return;
                    }
                    saveProxyFromDialog(key, type, host, port, user, pass, true,
                            failClosed.isChecked(), rot, rotList, autoRot.isChecked());
                    dlg.dismiss();
                }));
        dlg.show();
    }
    private JSONObject readProxyCandidate(EditText type, EditText host, EditText port,
                                          EditText user, EditText pass, TextView error) {
        String ty = type.getText().toString().trim().toLowerCase(Locale.US);
        if (!"http".equals(ty) && !"socks5".equals(ty)) {
            error.setText(t("Tipe proxy harus http atau socks5.", "Proxy type must be http or socks5."));
            return null;
        }
        String h = cleanProxyHost(host.getText().toString());
        if (!validProxyHost(h)) {
            error.setText(t("Host tidak valid. Pakai nama host, IPv4, atau IPv6 dalam kurung siku, tanpa skema/path.",
                    "Invalid host. Use a hostname, IPv4, or bracketed IPv6, without scheme/path."));
            return null;
        }
        int prt;
        try { prt = Integer.parseInt(port.getText().toString().trim()); }
        catch (Exception e) { prt = 0; }
        if (prt < 1 || prt > 65535) {
            error.setText(t("Port harus 1–65535.", "Port must be 1–65535."));
            return null;
        }
        error.setText("");
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", true);
            o.put("type", ty);
            o.put("host", h);
            o.put("port", prt);
            o.put("user", user.getText().toString().trim());
            o.put("pass", pass.getText().toString());
            return o;
        } catch (Exception e) { return null; }
    }
    private void saveProxyFromDialog(String key, EditText type, EditText host, EditText port,
                                     EditText user, EditText pass, boolean enabled,
                                     boolean failClosed, EditText rot, JSONArray originalList,
                                     boolean autoRotate) {
        try {
            JSONObject o = new JSONObject();
            String ty = type.getText().toString().trim().toLowerCase(Locale.US);
            o.put("enabled", enabled);
            o.put("type", "socks5".equals(ty) ? "socks5" : "http");
            o.put("host", cleanProxyHost(host.getText().toString()));
            int prt = 0;
            try { prt = Integer.parseInt(port.getText().toString().trim()); } catch (Exception ignored) {}
            o.put("port", prt);
            o.put("user", user.getText().toString().trim());
            o.put("pass", pass.getText().toString());
            o.put("failClosed", failClosed);
            Store.saveProxy(this, key, o);
            Store.saveProxyList(this, key, parseProxyList(rot.getText().toString(),
                    o.optString("type", "http"), originalList));
            Store.setSetting(this, "proxy_autorotate_" + key, autoRotate ? "1" : "0");
            Store.setSetting(this, "proxy_failclosed_" + key, failClosed ? "1" : "0");
            applyProxyToWarmTabs(key);
            render();
        } catch (Exception e) {
            friendlyFail("Proxy gagal disimpan.", "Proxy could not be saved.");
        }
    }
    // ---------- VPN & IP ----------
    /** Dialog atur WebDAV: URL HTTPS + user + kata sandi (Keystore). */
    private void webdavDialog() {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText url = labeledField(form, t("URL folder WebDAV (HTTPS)", "WebDAV folder URL (HTTPS)"),
                "https://dav.contoh.com/remuse", Extras.webdavBase(this));
        EditText user = labeledField(form, t("Nama pengguna WebDAV", "WebDAV username"), "",
                Store.setting(this, "webdav_user", ""));
        EditText pass = labeledField(form, t("Kata sandi WebDAV (min. 8 karakter)",
                "WebDAV password (min. 8 characters)"), "", "");
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(Ui.muted(this, t(
                "Kata sandi dipakai masuk WebDAV dan mengenkripsi berkas sinkron (AES-256). Tersimpan di Keystore perangkat, tidak ikut ekspor pengaturan. Kosongkan untuk memakai kata sandi tersimpan.",
                "The password signs in to WebDAV and encrypts the sync file (AES-256). Stored in the device Keystore, never exported. Leave empty to keep the saved password."), 12));
        Ui.dialog(this).setTitle(t("Atur WebDAV", "Set up WebDAV"))
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan WebDAV", "Save WebDAV"), (d, w) -> {
                    String u = url.getText().toString().trim();
                    String pw = pass.getText().toString();
                    if (!Features.httpsUrlOk(u)) {
                        toast(t("URL WebDAV wajib HTTPS yang sah", "WebDAV URL must be valid HTTPS"));
                        return;
                    }
                    if (!pw.isEmpty() && pw.length() < 8) {
                        toast(t("Kata sandi WebDAV minimal 8 karakter",
                                "WebDAV password must be at least 8 characters"));
                        return;
                    }
                    Store.setSetting(this, "webdav_url", u);
                    Store.setSetting(this, "webdav_user", user.getText().toString().trim());
                    if (!pw.isEmpty()) Extras.saveSecret(this, "webdav_pass", pw);
                    toast(t("WebDAV tersimpan", "WebDAV saved"));
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    /** Dialog atur webhook HTTPS (URL bisa memuat token: disimpan Keystore). */
    private void webhookDialog() {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText url = labeledField(form, t("URL webhook (HTTPS)", "Webhook URL (HTTPS)"),
                "https://api.telegram.org/bot.../sendMessage", "");
        form.addView(Ui.muted(this, t(
                "Hasil Talk/Broadcast yang berhasil dikirim sebagai JSON (field text + body) ke URL ini. URL tersimpan terenkripsi di Keystore dan tidak ditampilkan lagi. Kosongkan untuk menghapus.",
                "Successful Talk/Broadcast results are sent as JSON (text + body fields) to this URL. The URL is stored encrypted in the Keystore and never shown again. Leave empty to remove it."), 12));
        Ui.dialog(this).setTitle(t("Atur webhook", "Set up webhook"))
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan webhook", "Save webhook"), (d, w) -> {
                    String u = url.getText().toString().trim();
                    if (!u.isEmpty() && !Features.httpsUrlOk(u)) {
                        toast(t("URL webhook wajib HTTPS yang sah",
                                "Webhook URL must be valid HTTPS"));
                        return;
                    }
                    Extras.saveSecret(this, "webhook_url", u);
                    if (!u.isEmpty()) Store.setSetting(this, "webhook_on", "1");
                    toast(u.isEmpty() ? t("Webhook dihapus", "Webhook removed")
                            : t("Webhook tersimpan & aktif", "Webhook saved & on"));
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    /** Dialog atur Muse Talk Bridge: URL Supabase + nama + kunci anon. */
    private void bridgeDialog() {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText url = labeledField(form, t("Alamat Supabase (HTTPS)", "Supabase address (HTTPS)"),
                "https://abcdefgh.supabase.co", Bridge.baseUrl(this));
        EditText name = labeledField(form, t("Nama tampil di ruangan", "Display name in the room"),
                "", Bridge.displayName(this));
        EditText key = labeledField(form, t("Kunci anon / publishable", "Anon / publishable key"),
                "sb_publishable_… / eyJ…", "");
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        form.addView(Ui.muted(this, t(
                "Pakai Project URL dan kunci anon/publishable dari Project Settings > API proyek Supabase Anda sendiri, sesudah menjalankan SQL setup Bridge (tabel app_data). Kunci service-role/secret ditolak. Kunci tersimpan terenkripsi di Keystore, tidak ikut ekspor, dan tidak ditampilkan lagi; kosongkan untuk memakai kunci tersimpan.",
                "Use the Project URL and anon/publishable key from Project Settings > API of your own Supabase project, after running the Bridge setup SQL (app_data table). Service-role/secret keys are refused. The key is stored encrypted in the Keystore, never exported, and never shown again; leave empty to keep the saved key."), 12));
        Ui.dialog(this).setTitle("Muse Talk Bridge")
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan Bridge", "Save Bridge"), (d, w) -> {
                    String u = url.getText().toString().trim();
                    String k = key.getText().toString().trim();
                    if (!Features.httpsUrlOk(u)) {
                        toast(t("Alamat Supabase wajib HTTPS yang sah",
                                "Supabase address must be valid HTTPS"));
                        return;
                    }
                    int kind = k.isEmpty()
                            ? Features.bridgeKeyKind(Extras.secret(this, "bridge_anon"))
                            : Features.bridgeKeyKind(k);
                    if (kind == 2) {
                        toast(t("Kunci service-role/secret ditolak. Pakai kunci anon/publishable.",
                                "Service-role/secret key refused. Use the anon/publishable key."));
                        return;
                    }
                    if (kind != 1) {
                        toast(t("Kunci anon tidak dikenal. Salin kunci anon/publishable dari Supabase.",
                                "Anon key not recognized. Copy the anon/publishable key from Supabase."));
                        return;
                    }
                    Store.setSetting(this, "bridge_url", u);
                    String n = name.getText().toString().trim();
                    Store.setSetting(this, "bridge_name", n.isEmpty() ? "Remuse" : n);
                    if (!k.isEmpty()) Extras.saveSecret(this, "bridge_anon", k);
                    toast(t("Bridge tersimpan. Uji koneksi untuk memastikan.",
                            "Bridge saved. Test the connection to confirm."));
                    render();
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    /**
     * v1.11.0 VPN Leak Guard: IP+negara langsung vs IP per akun (hasil
     * cek IP per akun). Bocor = VPN/proxy diharapkan aktif tetapi IP
     * akun sama dengan IP langsung. Batas jujur: hanya membandingkan IP
     * publik terbaca, bukan membuktikan seluruh lalu lintas.
     */
    private void checkVpnIp() {
        vpnText.setText(t("Mengecek…", "Checking…"));
        new Thread(() -> {
            boolean vpn = Extras.vpnActive(this);
            String[] direct = Extras.ipCountry("");
            StringBuilder sb = new StringBuilder();
            sb.append(vpn ? t("VPN aktif", "VPN active")
                    : t("VPN tidak terdeteksi", "No VPN detected"));
            sb.append("\nIP: ").append(direct[0].isEmpty()
                    ? t("gagal dibaca", "could not read") : direct[0]);
            if (!direct[1].isEmpty()) sb.append(" · ").append(direct[1]);
            int leaks = 0, checked = 0;
            for (int slot : usedSlots()) {
                JSONObject o = Store.json(this, "ip_" + slot + ".json");
                String accIp = o.optString("ip", "");
                if (accIp.isEmpty()) continue;
                String[] cc = Extras.ipCountry(accIp);
                if (!cc[1].isEmpty())
                    Store.setSetting(this, "ip_country_" + slot, cc[1]);
                JSONObject proxy = Store.proxy(this, slot);
                boolean proxyOn = proxy != null && proxy.optBoolean("enabled", false);
                int verdict = Features.leakVerdict(vpn, proxyOn, direct[0], accIp);
                if (verdict > 0) checked++;
                sb.append("\n").append(Store.displayName(this, slot)).append(": ")
                  .append(accIp);
                if (!cc[1].isEmpty()) sb.append(" · ").append(cc[1]);
                if (verdict == 2) {
                    leaks++;
                    sb.append(" · ").append(t("BOCOR: sama dengan IP langsung",
                            "LEAK: same as direct IP"));
                } else if (verdict == 1) {
                    sb.append(" · ").append(t("beda dari IP langsung",
                            "differs from direct IP"));
                }
            }
            if (checked == 0)
                sb.append("\n").append(t(
                        "Jalankan IP per akun (proxy) dulu agar kebocoran bisa dinilai. Pemeriksaan ini hanya membandingkan IP publik terbaca.",
                        "Run per-account IP (proxy) first so leaks can be judged. This only compares readable public IPs."));
            else if (leaks > 0)
                sb.append("\n").append(t("Peringatan: ", "Warning: ")).append(leaks)
                  .append(t(" akun IP-nya sama dengan IP langsung padahal VPN/proxy aktif.",
                            " account(s) share the direct IP while VPN/proxy is on."));
            final String text = sb.toString();
            ui.post(() -> { if (vpnText != null) vpnText.setText(text); });
        }).start();
    }
    /** Tunggu job tertentu selesai (termasuk bila mengantre), lalu jalankan aksi. */
    private void waitJobThen(String jobId, Runnable action) {
        ui.postDelayed(new Runnable() {
            int ticks = 0;
            @Override public void run() {
                JSONObject st = Store.json(MainActivity.this, "job_status.json");
                if (jobId.equals(st.optString("id", ""))
                        && "done".equals(st.optString("state", ""))) { action.run(); return; }
                if (isFinishing() || isDestroyed()) return;
                if (++ticks == 600)
                    toast(t("Masih menunggu hasil; hasil ditampilkan saat pekerjaan selesai.",
                            "Still waiting; results show when the job finishes."));
                ui.postDelayed(this, 2000);
            }
        }, 2000);
    }
    private void showAccountIps(long startedAt) {
        StringBuilder sb = new StringBuilder();
        for (int slot : usedSlots()) {
            JSONObject o = Store.json(this, "ip_" + slot + ".json");
            long at = o.optLong("at", 0);
            sb.append(Store.displayName(this, slot)).append(": ")
              .append(o.optString("ip", "").isEmpty() ? t("belum terbaca", "not read") : o.optString("ip"));
            if (at > 0) sb.append(" · ").append(stamp(at));
            if (at > 0 && at < startedAt)
                sb.append(" ").append(t("(hasil lama)", "(stale result)"));
            sb.append("\n");
        }
        Ui.dialog(this).setTitle(t("IP per akun", "Per-account IP"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(t("Tutup", "Close"), null).show();
    }
    /** Baca stream teks dengan batas byte; null bila melebihi batas/gagal. */
    private static String readCapped(InputStream in, int cap) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) {
            if (bos.size() + n > cap) return null;
            bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8.name());
    }
    private String fetchText(String url) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(15000); conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "RemusePro/" + appVersion());
            try (InputStream in = conn.getInputStream()) {
                return readCapped(in, 2_000_000);
            }
        } catch (Exception e) { return null; }
    }

    // ---------- update in-app ----------
    private void checkUpdate() {
        if (UPDATE_REPO.isEmpty()) {
            if (updateText != null) updateText.setText(t(
                    "Cek pembaruan belum aktif: repo GitHub Remuse belum diatur.",
                    "Update check is not active yet: the Remuse GitHub repo is not configured."));
            toast(t("Repo pembaruan Remuse belum diatur.",
                    "The Remuse update repo is not configured yet."));
            return;
        }
        if (!updateBusy.compareAndSet(false, true)) {
            toast(t("Pemeriksaan/unduhan pembaruan sedang berjalan.",
                    "An update check/download is already running."));
            return;
        }
        updateText.setText(t("Mengecek GitHub…", "Checking GitHub…"));
        new Thread(() -> {
            String body = fetchText("https://api.github.com/repos/" + UPDATE_REPO + "/releases/latest");
            if (body == null) {
                updateBusy.set(false);
                ui.post(() -> { if (updateText != null) updateText.setText(t("Gagal mengecek pembaruan. Periksa koneksi lalu coba lagi.", "Update check failed. Check the connection and try again.")); });
                return;
            }
            try {
                JSONObject rel = new JSONObject(body);
                String tag = rel.optString("tag_name", "");
                String latest = tag.replaceFirst("^v", "");
                JSONArray assets = rel.optJSONArray("assets");
                // Nama aset persis saja; APK lain di rilis yang sama tidak dipilih.
                String[] exactNames = {"app-release.apk",
                        "remuse-v" + latest + ".apk",
                        "remuse-" + latest + ".apk",
                        "Remuse-v" + latest + ".apk",
                        "Remuse-" + latest + ".apk"};
                String apkUrl = "", apkDigest = "";
                long apkSize = -1;
                if (assets != null) for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    for (String exact : exactNames) {
                        if (exact.equals(a.optString("name", ""))) {
                            apkUrl = a.optString("browser_download_url", "");
                            apkSize = a.optLong("size", -1);
                            apkDigest = a.optString("digest", "");
                        }
                    }
                }
                final String fLatest = latest, fUrl = apkUrl, fDigest = apkDigest;
                final long fSize = apkSize;
                ui.post(() -> {
                    if (compareVersion(fLatest, appVersion()) <= 0) {
                        updateBusy.set(false);
                        if (updateText != null) updateText.setText(t("Sudah versi terbaru (", "Already up to date (") + fLatest + ").");
                    } else if (fUrl.isEmpty() || fSize <= 0 || fSize > UPDATE_CAP_BYTES
                            || fDigest.trim().isEmpty()) {
                        updateBusy.set(false);
                        if (updateText != null) updateText.setText(t("Versi ", "Version ") + fLatest
                                + t(" tersedia, tapi aset APK-nya tidak lengkap/terverifikasi (nama, ukuran, atau digest). Unduhan dibatalkan demi keamanan.",
                                        " is available, but its APK asset is incomplete/unverified (name, size, or digest). Download cancelled for safety."));
                    } else {
                        Ui.dialog(this).setTitle(t("Pembaruan tersedia", "Update available"))
                                .setMessage(t("Versi ", "Version ") + fLatest + t(" tersedia. Unduh dan pasang sekarang?",
                                        " is available. Download and install now?"))
                                .setPositiveButton(t("Unduh", "Download"), (d, w) -> downloadUpdate(fUrl, fSize, fDigest))
                                .setNegativeButton(t("Nanti", "Later"), (d, w) -> updateBusy.set(false))
                                .setOnCancelListener(d -> updateBusy.set(false)).show();
                    }
                });
            } catch (Exception e) {
                updateBusy.set(false);
                ui.post(() -> { if (updateText != null) updateText.setText(t("Gagal membaca data rilis. Coba lagi nanti.", "Could not read release data. Try again later.")); });
            }
        }).start();
    }
    private int compareVersion(String a, String b) {
        String[] pa = a.split("\\."), pb = b.split("\\.");
        for (int i = 0; i < Math.max(pa.length, pb.length); i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }
    private int parseIntSafe(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; }
    }
    private void downloadUpdate(String url, long expectedSize, String expectedDigest) {
        // Kunci tunggal dipegang checkUpdate sampai unduhan selesai/gagal.
        toast(t("Mengunduh pembaruan…", "Downloading update…"));
        new Thread(() -> {
            File out = new File(getCacheDir(), "update.apk");
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(30_000);
                conn.setRequestProperty("User-Agent", "RemusePro/" + appVersion());
                long total = expectedSize;
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                long done = 0; int lastPct = -1;
                try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(out)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = in.read(buf)) > 0) {
                        done += n;
                        if (done > UPDATE_CAP_BYTES || done > expectedSize)
                            throw new Exception("update exceeds expected size/cap");
                        fos.write(buf, 0, n);
                        md.update(buf, 0, n);
                        int pct = (int) Math.min(100, done * 100 / total);
                        if (pct >= lastPct + 10) {
                            lastPct = pct;
                            final int fPct = pct;
                            ui.post(() -> { if (updateText != null) updateText.setText(
                                    t("Mengunduh pembaruan… ", "Downloading update… ") + fPct + "%"); });
                        }
                    }
                }
                StringBuilder hex = new StringBuilder();
                for (byte b : md.digest()) hex.append(String.format("%02x", b));
                String wantDigest = expectedDigest == null ? "" : expectedDigest.trim().toLowerCase(Locale.US);
                if (wantDigest.startsWith("sha256:")) wantDigest = wantDigest.substring(7);
                boolean sizeOk = done == expectedSize;
                boolean digestOk = !wantDigest.isEmpty() && wantDigest.equals(hex.toString());
                if (!sizeOk || !digestOk) {
                    out.delete();
                    ui.post(() -> {
                        if (updateText != null) updateText.setText(t(
                                "Unduhan pembaruan tidak cocok (ukuran/digest), dibatalkan.",
                                "Update download mismatch (size/digest), cancelled."));
                        toast(t("Unduhan pembaruan tidak cocok, dibatalkan.",
                                "Update download mismatch, cancelled."));
                    });
                    return;
                }
                ui.post(() -> {
                    Uri uri = Uri.parse("content://id.remuse.app.update/update.apk");
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(uri, "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try { startActivity(install); }
                    catch (Exception e) { friendlyFail("Installer tidak bisa dibuka.", "The installer could not be opened."); }
                });
            } catch (java.net.SocketTimeoutException e) {
                out.delete();
                ui.post(() -> toast(t("Unduhan pembaruan kehabisan waktu. Coba lagi.",
                        "Update download timed out. Try again.")));
            } catch (Exception e) {
                out.delete();
                ui.post(() -> friendlyFail("Unduhan pembaruan gagal.", "Update download failed."));
            } finally {
                updateBusy.set(false);
            }
        }).start();
    }

    // ---------- hasil picker / SAF ----------
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (code == 72) clearExportState(); // batal SAF: hapus cookie plaintext
            if (code == 51) pendingAvatarSlot = -1;
            return;
        }
        Uri uri = data.getData();
        try {
            if (code == 51 && pendingAvatarSlot > 0) {
                Bitmap bmp = decodeUri(uri);
                if (bmp != null) {
                    Bitmap sq = centerSquare(bmp, 320);
                    try (FileOutputStream out = new FileOutputStream(Store.customAvatarFile(this, pendingAvatarSlot))) {
                        sq.compress(Bitmap.CompressFormat.PNG, 100, out);
                    }
                    toast(t("Avatar khusus dipasang", "Custom avatar set"));
                }
                pendingAvatarSlot = -1;
                render();
            } else if (code == 52) {
                Bitmap bmp = decodeUri(uri);
                if (bmp != null) {
                    int maxDim = 1600;
                    if (Math.max(bmp.getWidth(), bmp.getHeight()) > maxDim) {
                        float scale = (float) maxDim / Math.max(bmp.getWidth(), bmp.getHeight());
                        bmp = Bitmap.createScaledBitmap(bmp,
                                Math.round(bmp.getWidth() * scale), Math.round(bmp.getHeight() * scale), true);
                    }
                    try (FileOutputStream out = new FileOutputStream(Store.file(this, "wallpaper.jpg"))) {
                        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out);
                    }
                    Store.setSetting(this, "wallpaper", "custom");
                    recreate();
                }
            } else if (code == 73) { // folder backup otomatis
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {}
                Store.setSetting(this, "backup_tree_uri", uri.toString());
                Scheduler.scheduleBackup(this);
                toast(t("Folder backup terpasang", "Backup folder set"));
                render();
            } else if (code == 74) { // ekspor CSV pemakaian
                String csv = usageCsvText();
                new Thread(() -> {
                    boolean ok = false;
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out != null) { out.write(csv.getBytes(StandardCharsets.UTF_8)); ok = true; }
                    } catch (Exception ignored) {}
                    final boolean fOk = ok;
                    ui.post(() -> toast(fOk ? t("CSV pemakaian diekspor.", "Usage CSV exported.")
                            : t("CSV gagal ditulis. Pilih lokasi lain lalu coba lagi.",
                                    "CSV could not be written. Choose another location and try again.")));
                }).start();
            } else if (code == 72) { // export SAF
                writeExportTo(uri);
            } else if (code == 71) { // import SAF
                readImportFrom(uri);
            } else if (code == 75) { // ekspor pengaturan JSON (tanpa sesi/kata sandi)
                new Thread(() -> {
                    boolean ok = false;
                    try {
                        JSONObject exported = Store.exportSettings(this);
                        String text = exported == null ? "" : exported.toString(2);
                        if (!text.isEmpty()) {
                            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                                if (out != null) {
                                    out.write(text.getBytes(StandardCharsets.UTF_8));
                                    ok = true;
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                    final boolean fOk = ok;
                    ui.post(() -> toast(fOk
                            ? t("Pengaturan diekspor, termasuk catatan akun & jadwal aktif (tanpa sesi & kata sandi).",
                                    "Settings exported, including account notes & active schedules (no sessions & passwords).")
                            : t("Pengaturan gagal diekspor. Pilih lokasi lain lalu coba lagi.",
                                    "Settings could not be exported. Choose another location and try again.")));
                }).start();
            } else if (code == 76) { // impor pengaturan: baca -> pratinjau -> konfirmasi
                new Thread(() -> {
                    JSONObject parsed = null;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in != null) parsed = new JSONObject(readCapped(in, 2_000_000));
                    } catch (Exception ignored) {}
                    final JSONObject root = parsed;
                    ui.post(() -> {
                        if (root == null || root.length() == 0)
                            toast(t("Berkas pengaturan tidak terbaca. Pilih berkas JSON ekspor Remuse.",
                                    "The settings file could not be read. Choose a Remuse JSON export."));
                        else previewImportSettings(root);
                    });
                }).start();
            }
        } catch (Exception e) {
            friendlyFail("Berkas gagal diproses.", "The file could not be processed.");
        }
    }
    /** Tulis ekspor dari snapshot terverifikasi; enkripsi di thread latar (A16/A22). */
    private void writeExportTo(Uri uri) {
        if (!exportPasswordSet || pendingExportSlots.isEmpty()) {
            // Keadaan ekspor hilang (mis. proses mati tanpa saved-state):
            // batal, jangan pernah jatuh ke plaintext diam-diam.
            clearExportState();
            toast(t("Ekspor dibatalkan karena keadaan ekspor hilang. Ulangi ekspor dari awal.",
                    "Export cancelled because its state was lost. Start the export again."));
            return;
        }
        List<Integer> slotsSnapshot = new ArrayList<>(pendingExportSlots);
        String password = pendingExportPassword;
        boolean encrypted = !password.isEmpty();
        toast(t("Menulis berkas ekspor…", "Writing export file…"));
        new Thread(() -> {
            boolean ok = false;
            try {
                JSONObject root = new JSONObject();
                root.put("app", "Remuse");
                root.put("version", 1);
                JSONArray slots = new JSONArray();
                for (int slot : slotsSnapshot) {
                    JSONObject o = Store.json(this, "export_" + slot + ".json");
                    if (o.optString("cookie", "").isEmpty()
                            && o.optString("cookie_www", "").isEmpty())
                        throw new Exception("missing verified export for slot " + slot);
                    slots.put(o);
                }
                root.put("slots", slots);
                String payload = root.toString(2);
                if (encrypted)
                    payload = SessionCrypto.encrypt(payload, password.toCharArray()).toString(2);
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new Exception("openOutputStream null");
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                }
                ok = true;
            } catch (Exception ignored) {}
            final boolean fOk = ok;
            ui.post(() -> {
                clearExportState();
                toast(fOk ? (encrypted ? t("Sesi diekspor terenkripsi.", "Sessions exported encrypted.")
                                : t("Sesi diekspor tanpa enkripsi.", "Sessions exported unencrypted."))
                        : t("Ekspor gagal ditulis. Ulangi ekspor dari awal.",
                                "Export could not be written. Start the export again."));
            });
        }).start();
    }
    private void readImportFrom(Uri uri) {
        toast(t("Membaca berkas impor…", "Reading import file…"));
        new Thread(() -> {
            JSONObject root = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                String text = in == null ? null : readCapped(in, 10_000_000);
                if (text != null) root = new JSONObject(text);
            } catch (Exception ignored) {}
            final JSONObject fRoot = root;
            ui.post(() -> {
                if (fRoot == null) {
                    toast(t("Berkas terlalu besar, rusak, atau tidak terbaca.",
                            "File is too large, corrupted, or unreadable."));
                    return;
                }
                if (!fRoot.optBoolean("encrypted", false)) { importSessions(fRoot); return; }
                LinearLayout form = Ui.col(this);
                form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
                EditText pw = labeledField(form, t("Kata sandi berkas ekspor", "Export file password"), "", "");
                pw.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                TextView error = Ui.muted(this, "", 13);
                error.setTextColor(dangerColor());
                form.addView(error);
                android.app.AlertDialog dlg = Ui.dialog(this)
                        .setTitle(t("Berkas terenkripsi", "Encrypted file"))
                        .setView(scrollForm(form))
                        .setPositiveButton(t("Buka", "Unlock"), null)
                        .setNegativeButton(t("Batal", "Cancel"), null).create();
                dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener(x -> {
                            String password = pw.getText().toString();
                            error.setText(t("Membuka enkripsi…", "Decrypting…"));
                            new Thread(() -> {
                                JSONObject plain = null;
                                try {
                                    plain = new JSONObject(SessionCrypto.decrypt(
                                            fRoot, password.toCharArray()));
                                } catch (Exception ignored) {}
                                final JSONObject fPlain = plain;
                                ui.post(() -> {
                                    if (fPlain == null) {
                                        error.setText(t("Kata sandi salah atau berkas rusak. Periksa lalu coba lagi.",
                                                "Wrong password or corrupted file. Check and try again."));
                                    } else {
                                        dlg.dismiss();
                                        importSessions(fPlain);
                                    }
                                });
                            }).start();
                        }));
                dlg.show();
            });
        }).start();
    }
    private Bitmap decodeUri(Uri uri) throws Exception {
        // Downsample saat decode: batas 1600px cukup untuk wallpaper/avatar,
        // foto galeri penuh tidak pernah masuk memori apa adanya.
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = Ui.sampleSize(bounds.outWidth, bounds.outHeight, 1600, 1600);
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(in, null, opts);
        }
    }
    private Bitmap centerSquare(Bitmap bmp, int size) {
        int side = Math.min(bmp.getWidth(), bmp.getHeight());
        Bitmap cropped = Bitmap.createBitmap(bmp, (bmp.getWidth() - side) / 2, (bmp.getHeight() - side) / 2, side, side);
        return Bitmap.createScaledBitmap(cropped, size, size, true);
    }
    private void importSessions(JSONObject root) {
        JSONArray slots = root.optJSONArray("slots");
        if (slots == null || slots.length() == 0) {
            toast(t("Berkas tidak berisi sesi valid.", "File contains no valid sessions."));
            return;
        }
        if (slots.length() > Store.SLOT_TOTAL) {
            toast(t("Berkas berisi ", "File contains ") + slots.length()
                    + t(" sesi, melebihi maks. 20 slot. Impor dibatalkan.",
                            " sessions, over the 20-slot maximum. Import cancelled."));
            return;
        }
        List<JSONObject> sessions = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        for (int i = 0; i < slots.length(); i++) {
            JSONObject s = slots.optJSONObject(i);
            if (s == null) { invalid.add("#" + (i + 1)); continue; }
            int origin = s.optInt("slot", -1);
            boolean hasCookie = !s.optString("cookie", "").isEmpty()
                    || !s.optString("cookie_www", "").isEmpty();
            if (origin < 1 || origin > Store.SLOT_TOTAL || !hasCookie)
                invalid.add((Store.privacyMode(this)
                        ? t("Akun ", "Account ") + origin
                        : s.optString("name", "#" + (i + 1)))
                        + " (slot " + origin + ")");
            else sessions.add(s);
        }
        if (!invalid.isEmpty()) {
            Ui.dialog(this).setTitle(t("Impor dibatalkan", "Import cancelled"))
                    .setMessage(t("Sesi tidak valid (slot di luar 1–20 atau cookie kosong): ",
                            "Invalid sessions (slot outside 1–20 or empty cookie): ")
                            + String.join(", ", invalid)
                            + t(". Tidak ada sesi yang diimpor.", ". No sessions were imported."))
                    .setPositiveButton(t("Tutup", "Close"), null).show();
            return;
        }
        if (sessions.isEmpty()) { toast(t("Berkas tidak berisi sesi valid.", "File contains no valid sessions.")); return; }
        // pilih akun tujuan per sesi (ketuk nomor untuk mengganti)
        int[] dest = new int[sessions.size()];
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        form.addView(Ui.muted(this, t("Ketuk nomor untuk memilih akun tujuan tiap sesi. Sesi dan nama tujuan akan ditimpa.",
                "Tap the number to choose each session's destination account. The destination session and name are overwritten."), 13));
        for (int i = 0; i < sessions.size(); i++) {
            JSONObject s = sessions.get(i);
            int origin = s.optInt("slot", i + 1);
            dest[i] = origin;
            LinearLayout r = Ui.row(this);
            r.setMinimumHeight(Ui.dp(this, 48));
            String label = Store.privacyMode(this)
                    ? Store.displayName(this, origin)
                    : s.optString("name", t("Akun ", "Account ") + origin);
            r.addView(Ui.text(this, label, 14, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button pick = Ui.button(this, String.valueOf(dest[i]), false);
            pick.setContentDescription(t("Tujuan untuk ", "Destination for ") + label
                    + t(": akun ", ": account ") + dest[i]);
            final int idx = i;
            pick.setOnClickListener(v -> {
                dest[idx] = dest[idx] % Store.SLOT_TOTAL + 1;
                pick.setText(String.valueOf(dest[idx]));
                pick.setContentDescription(t("Tujuan untuk ", "Destination for ") + label
                        + t(": akun ", ": account ") + dest[idx]);
                if (Features.firstDuplicate(dest) > 0)
                    toast(t("Tujuan ganda: dua sesi ke akun yang sama akan saling menimpa.",
                            "Duplicate destination: two sessions to the same account would overwrite each other."));
            });
            r.addView(pick);
            form.addView(r);
        }
        Ui.dialog(this).setTitle(t("Impor sesi", "Import sessions")).setView(scrollForm(form))
                .setPositiveButton(t("Impor", "Import"), (d, w) -> {
                    int dup = Features.firstDuplicate(dest);
                    if (dup > 0) {
                        toast(t("Dua sesi menuju akun ", "Two sessions target account ") + dup
                                + t(" yang sama. Ubah tujuan salah satunya agar tidak ada sesi yang hilang.",
                                    ". Change one destination so no session is lost."));
                        importSessions(root);
                        return;
                    }
                    List<Integer> targets = new ArrayList<>();
                    for (int i = 0; i < sessions.size(); i++) {
                        JSONObject s = sessions.get(i);
                        int slot = dest[i];
                        try { s.put("slot", slot); } catch (Exception ignored) {}
                        Store.putJson(this, "import_" + slot + ".json", s);
                        if (!s.optString("name", "").isEmpty()) Store.setSlotName(this, slot, s.optString("name"));
                        if (!targets.contains(slot)) targets.add(slot);
                    }
                    startJob("import", "", targets);
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }

    /** Parse daftar giliran; kata sandi tersamar (••••) dipulihkan dari daftar asli. */
    private JSONArray parseProxyList(String text, String type, JSONArray original) {
        JSONArray list = new JSONArray();
        if (text == null) return list;
        for (String line : text.split("\n")) {
            if (line.trim().isEmpty()) continue;
            JSONObject o = parseProxyLine(line, type);
            if (o == null) continue;
            if ("••••".equals(o.optString("pass", "")) && original != null) {
                for (int i = 0; i < original.length(); i++) {
                    JSONObject orig = original.optJSONObject(i);
                    if (orig != null
                            && orig.optString("host", "").equals(o.optString("host", ""))
                            && orig.optInt("port", 0) == o.optInt("port", 0)
                            && orig.optString("user", "").equals(o.optString("user", ""))) {
                        try { o.put("pass", orig.optString("pass", "")); } catch (Exception ignored) {}
                        break;
                    }
                }
            }
            list.put(o);
        }
        return list;
    }
    private int countInvalidProxyLines(String text) {
        if (text == null) return 0;
        int invalid = 0;
        for (String line : text.split("\n"))
            if (!line.trim().isEmpty() && parseProxyLine(line, "http") == null) invalid++;
        return invalid;
    }
    /** Tes satu proxy di thread latar; callback(ok, ipAtauPesan) di thread UI.
     *  Tes diserialkan: Authenticator global tidak tertukar antar-tes paralel. */
    private void testProxyAsync(JSONObject p, java.util.function.BiConsumer<Boolean, String> done) {
        new Thread(() -> {
            boolean ok = false; String detail = "";
            synchronized (PROXY_TEST_LOCK) {
                try {
                    String user = p.optString("user", ""), pass = p.optString("pass", "");
                    if (!user.isEmpty()) java.net.Authenticator.setDefault(new java.net.Authenticator() {
                        @Override protected java.net.PasswordAuthentication getPasswordAuthentication() {
                            return new java.net.PasswordAuthentication(user, pass.toCharArray());
                        }
                    });
                    java.net.Proxy proxy = new java.net.Proxy(
                            "socks5".equals(p.optString("type", "http"))
                                    ? java.net.Proxy.Type.SOCKS : java.net.Proxy.Type.HTTP,
                            new java.net.InetSocketAddress(p.optString("host", ""), p.optInt("port", 0)));
                    HttpURLConnection conn = (HttpURLConnection) new URL("https://api.ipify.org").openConnection(proxy);
                    conn.setConnectTimeout(12000); conn.setReadTimeout(12000);
                    conn.setRequestProperty("User-Agent", "RemusePro/" + appVersion());
                    try (InputStream in = conn.getInputStream()) {
                        String raw = readCapped(in, 4096);
                        if (raw == null) throw new Exception("response too large");
                        detail = raw.trim(); ok = true;
                    }
                } catch (Exception e) {
                    detail = t("tidak terhubung. Periksa host, port, tipe, dan kredensial proxy.",
                            "could not connect. Check proxy host, port, type, and credentials.");
                } finally {
                    try { java.net.Authenticator.setDefault(null); } catch (Exception ignored) {}
                }
            }
            final boolean fOk = ok; final String fDetail = detail;
            ui.post(() -> done.accept(fOk, fDetail));
        }).start();
    }
    /** Gilir proxy kunci ini ke entri berikutnya dan jadikan aktif. True bila tergilir. */
    private boolean rotateProxy(String key) {
        JSONArray list = Store.proxyList(this, key);
        if (list.length() < 2) return false;
        int idx = Features.rotateProxyIndex(Store.proxyIndex(this, key), list.length());
        JSONObject next = list.optJSONObject(idx);
        if (next == null) return false;
        Store.setProxyIndex(this, key, idx);
        try {
            JSONObject merged = new JSONObject(next.toString());
            merged.put("failClosed", Store.proxyRaw(this, key).optBoolean("failClosed", false)
                    || "1".equals(Store.setting(this, "proxy_failclosed_" + key, "0")));
            Store.saveProxy(this, key, merged);
        } catch (Exception ignored) {}
        return true;
    }
    /** Tes berkala proxy global + per akun saat aplikasi dibuka (interval Pengaturan). */
    private void maybePeriodicProxyTest() {
        if (!uiUnlocked) return;
        int hours = 0;
        try { hours = Integer.parseInt(Store.setting(this, "proxy_test_hours", "0")); } catch (Exception ignored) {}
        if (hours <= 0) return;
        long last = 0;
        try { last = Long.parseLong(Store.setting(this, "proxy_test_last", "0")); } catch (Exception ignored) {}
        if (System.currentTimeMillis() - last < hours * 3600_000L) return;
        Store.setSetting(this, "proxy_test_last", String.valueOf(System.currentTimeMillis()));
        List<String> keys = new ArrayList<>();
        keys.add("global");
        for (int slot : usedSlots()) keys.add("slot" + slot);
        for (String key : keys) {
            JSONObject p = Store.proxyRaw(this, key);
            if (!p.optBoolean("enabled", false) || p.optString("host", "").isEmpty()) continue;
            final String fKey = key;
            testProxyAsync(p, (ok, detail) -> {
                Store.setSetting(this, "proxy_ok_" + fKey, ok ? "1" : "0");
                Store.setSetting(this, "proxy_test_at_" + fKey,
                        String.valueOf(System.currentTimeMillis()));
                if (!ok && "1".equals(Store.setting(this, "proxy_autorotate_" + fKey, "1"))
                        && rotateProxy(fKey)) {
                    toast(t("Proxy ", "Proxy for ")
                            + ("global".equals(fKey) ? t("semua akun", "all accounts")
                                    : Store.displayName(this, Integer.parseInt(fKey.substring(4))))
                            + t(" gagal tes berkala, digilir ke berikutnya.",
                                    " failed its periodic test, rotated to the next."));
                    applyProxyToWarmTabs(fKey);
                } else if (!ok) {
                    toast(t("Tes proxy gagal untuk ", "Proxy test failed for ")
                            + ("global".equals(fKey) ? t("semua akun", "all accounts")
                                    : Store.displayName(this, Integer.parseInt(fKey.substring(4))))
                            + t(". Statusnya tampil di Pengaturan/kartu akun.",
                                    ". Its status shows in Settings/account card."));
                }
                render();
            });
        }
    }
    private String usageWarning(JSONObject u) {
        if (!usageFresh(u)) return "";
        long left = Features.parseTokens(u.optString("tokensLeft", ""));
        if (left >= 0 && left < 50_000)
            return t("Token ekstra menipis (", "Extra tokens running low (") + u.optString("tokensLeft") + ")";
        String summary = u.optString("summary", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,3})\\s*%").matcher(summary);
        while (m.find()) {
            try {
                if (Integer.parseInt(m.group(1)) >= 90)
                    return t("Pemakaian sudah ", "Usage already at ") + m.group(1) + "%";
            } catch (Exception ignored) {}
        }
        String reset = u.optString("weeklyReset", "").toLowerCase();
        if (reset.contains("today") || reset.contains("hari ini") || reset.contains("tomorrow") || reset.contains("besok"))
            return t("Batas mingguan reset sebentar lagi: ", "Weekly limit resets soon: ") + u.optString("weeklyReset");
        return "";
    }

    private void maybeAutoSyncUsage() {
        if (!"1".equals(Store.setting(this, "usage_auto", "0"))) return;
        long intervalMin = 30;
        try { intervalMin = Long.parseLong(Store.setting(this, "usage_auto_min", "30")); } catch (Exception ignored) {}
        long last = 0;
        try { last = Long.parseLong(Store.setting(this, "usage_auto_last", "0")); } catch (Exception ignored) {}
        if (System.currentTimeMillis() - last < intervalMin * 60_000) return;
        List<Integer> warm = new ArrayList<>();
        for (int slot : Store.warmSlots(this)) if (Store.slotUsed(this, slot)) warm.add(slot);
        if (warm.isEmpty()) return;
        Store.setSetting(this, "usage_auto_last", String.valueOf(System.currentTimeMillis()));
        startJob("usage", "", warm);
    }

    private void pinShortcut(int slot) {
        try {
            ShortcutManager sm = getSystemService(ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) {
                toast(t("Launcher tidak mendukung pintasan.", "Launcher does not support shortcuts."));
                return;
            }
            Intent open = new Intent(this, Store.accClass(slot));
            open.setAction(Intent.ACTION_VIEW);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Icon icon;
            File avatar = Store.displayAvatar(this, slot);
            Bitmap bmp = avatar != null ? Ui.decodeSampled(avatar, 192) : null;
            icon = bmp != null ? Icon.createWithBitmap(bmp)
                    : Icon.createWithResource(this, R.mipmap.ic_launcher);
            ShortcutInfo info = new ShortcutInfo.Builder(this, "acc" + slot)
                    .setShortLabel(Store.displayName(this, slot))
                    .setLongLabel(Store.displayName(this, slot) + " — Remuse")
                    .setIcon(icon).setIntent(open).build();
            sm.requestPinShortcut(info, null);
            toast(t("Pintasan diminta ke launcher.", "Shortcut requested from launcher."));
        } catch (Exception e) {
            friendlyFail("Pintasan gagal dibuat.", "The shortcut could not be created.");
        }
    }

    // ---------- kunci PIN ----------
    /** Verifikasi PIN lama sebelum mengubah pengaturan keamanan (A2). */
    private void verifyPinThen(String title, java.util.function.Consumer<String> action) {
        if (!PinGate.isSet(this)) { action.accept(""); return; }
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText pin = labeledField(form, t("PIN saat ini", "Current PIN"), "", "");
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        TextView error = Ui.muted(this, "", 13);
        error.setTextColor(dangerColor());
        form.addView(error);
        android.app.AlertDialog dlg = Ui.dialog(this).setTitle(title).setView(scrollForm(form))
                .setPositiveButton(t("Verifikasi", "Verify"), null)
                .setNegativeButton(t("Batal", "Cancel"), null).create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(x -> {
                    String entered = pin.getText().toString();
                    error.setText(t("Memverifikasi…", "Verifying…"));
                    new Thread(() -> {
                        boolean ok = PinGate.verifyPin(this, entered);
                        long waitMs = PinGate.lockoutRemainingMs(this);
                        ui.post(() -> {
                            if (ok) {
                                dlg.dismiss();
                                action.accept(entered);
                            } else {
                                pin.setText("");
                                error.setText(waitMs > 0
                                        ? t("Terlalu banyak PIN salah. Coba lagi dalam ",
                                                "Too many wrong PINs. Try again in ")
                                                + Store.countLabel(this, Math.max(1, waitMs / 1000),
                                                        "detik.", "second.", "seconds.")
                                        : t("PIN salah. Coba lagi.", "Wrong PIN. Try again."));
                            }
                        });
                    }).start();
                }));
        dlg.show();
    }
    private void pinSetupDialog() {
        boolean pinSet = PinGate.isSet(this);
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        EditText oldPin = pinSet ? labeledField(form, t("PIN saat ini", "Current PIN"), "", "") : null;
        if (oldPin != null)
            oldPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText pin1 = labeledField(form, t("PIN baru", "New PIN"),
                t("6–12 angka", "6–12 digits"), "");
        pin1.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        EditText pin2 = labeledField(form, t("Ulangi PIN baru", "Repeat new PIN"), "", "");
        pin2.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        form.addView(Ui.muted(this, t("Lupa PIN berarti reset data aplikasi (semua sesi login hilang).",
                "Forgetting the PIN means resetting app data (all login sessions are lost)."), 13));
        TextView error = Ui.muted(this, "", 13);
        error.setTextColor(dangerColor());
        form.addView(error);
        android.app.AlertDialog dlg = Ui.dialog(this).setTitle(t("Kunci aplikasi PIN", "App PIN lock"))
                .setView(scrollForm(form))
                .setPositiveButton(t("Simpan", "Save"), null)
                .setNegativeButton(t("Batal", "Cancel"), null).create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(x -> {
                    String a = pin1.getText().toString(), b = pin2.getText().toString();
                    if (!PinGate.pinValidFormat(a)) {
                        error.setText(t("PIN baru harus 6–12 angka.", "New PIN must be 6–12 digits."));
                        return;
                    }
                    if (!a.equals(b)) {
                        error.setText(t("PIN baru tidak sama.", "New PINs do not match."));
                        return;
                    }
                    String old = pinSet ? oldPin.getText().toString() : "";
                    error.setText(t("Menyimpan PIN…", "Saving PIN…"));
                    new Thread(() -> {
                        boolean ok = pinSet ? PinGate.changePin(this, old, a)
                                : PinGate.setPin(this, a);
                        ui.post(() -> {
                            if (ok) {
                                dlg.dismiss();
                                toast(t("PIN dipasang", "PIN set"));
                                render();
                            } else error.setText(pinSet
                                    ? t("PIN saat ini salah, atau terlalu banyak percobaan. Coba lagi.",
                                            "Current PIN is wrong, or too many attempts. Try again.")
                                    : t("PIN gagal dipasang. Coba lagi.",
                                            "PIN could not be set. Try again."));
                        });
                    }).start();
                }));
        dlg.show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
