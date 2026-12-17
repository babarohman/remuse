package id.museku.pro;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Log pemeriksaan terakhir per akun. */
public class DiagnosticsActivity extends Activity {
    private boolean pinPending = false;
    private String t(String id, String en) { return Store.t(this, id, en); }

    /** Titik sentuh segar untuk spring dialog (bukan titik basi). */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            Ui.lastTouchX = e.getRawX(); Ui.lastTouchY = e.getRawY();
        }
        return super.dispatchTouchEvent(e);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // A3: Diagnostik ikut gerbang PIN seperti layar lain.
        pinPending = true;
        if (!PinGate.guard(this, getIntent() != null && getIntent().getBooleanExtra("from_app", false),
                this::recreate, this::finish)) return;
        pinPending = false;
        LinearLayout root = Ui.col(this);
        Ui.applyWallpaper(this, root);
        root.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        Ui.applyInsets(root);
        LinearLayout inner = Ui.centeredColumn(this);
        root.addView(inner);
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 16), 0);
        Button back = Ui.iconButton(this, Ui.I_CHEVRON, t("Kembali", "Back"), false);
        back.setRotation(180f);
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView title = Ui.text(this, t("Diagnostik", "Diagnostics"), 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(header);
        TextView sub = Ui.muted(this, t("Catatan pemeriksaan terakhir tiap akun, untuk mencari sebab gagal kirim/baca.",
                "Latest check log per account, to find why sending/reading failed."), 13);
        sub.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        inner.addView(sub);
        android.view.View privacyBanner = Ui.privacyBanner(this, v -> {
            Store.setPrivacyMode(this, false);
            WidgetProvider.refresh(this);
            Toast.makeText(this, t("Mode privasi mati: nama & foto akun tampil lagi.",
                    "Privacy mode off: account names & photos are visible again."),
                    Toast.LENGTH_SHORT).show();
            recreate();
        });
        if (privacyBanner != null) inner.addView(privacyBanner);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = Ui.col(this);
        content.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 24));
        scroll.addView(content);
        scroll.setFillViewport(true);
        inner.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        boolean any = false;
        // v1.7.0: kesehatan selector terakhir per akun (probe saat
        // Baca pemakaian/sync di slot hangat).
        org.json.JSONObject health = Jobs.selectorHealth(this);
        org.json.JSONObject healthSlots = health.optJSONObject("slots");
        if (healthSlots != null && healthSlots.length() > 0) {
            any = true;
            StringBuilder hb = new StringBuilder();
            int checked = 0, failing = 0;
            for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
                org.json.JSONObject e = healthSlots.optJSONObject(String.valueOf(slot));
                if (e == null) continue;
                checked++;
                if (!e.optBoolean("ok", false)) failing++;
                hb.append(Store.displayName(this, slot)).append(": ")
                        .append(e.optBoolean("ok", false)
                                ? t("sehat", "healthy") : t("bermasalah", "failing"))
                        .append(" · ").append(humanDetail(e.optString("detail", "")))
                        .append(" (").append(Features.formatStamp(
                                e.optLong("at", 0), Store.en(this))).append(")\n");
            }
            String healthTitle = t("Deteksi kolom chat halaman Muse",
                    "Muse page chat-field detection") + " · "
                    + Store.countLabel(this, checked, "akun diperiksa",
                            "account checked", "accounts checked")
                    + (failing > 0 ? " · " + Store.countLabel(this, failing,
                            "bermasalah", "failing", "failing") : "");
            content.addView(logCard(healthTitle, hb.toString().trim()));
        }
        // v1.7.0: antrean offline yang menunggu koneksi.
        org.json.JSONArray offline = Jobs.offlineQueue(this);
        if (offline.length() > 0) {
            any = true;
            StringBuilder ob = new StringBuilder();
            for (int i = 0; i < offline.length(); i++) {
                org.json.JSONObject e = offline.optJSONObject(i);
                if (e == null) continue;
                ob.append(modeLabel(e.optString("mode", "?"))).append(" · ")
                        .append(t("percobaan ", "attempt "))
                        .append(e.optInt("attempts", 0)).append("/")
                        .append(Jobs.offlineRetryMax(this)).append(" · ")
                        .append(Features.formatStamp(e.optLong("queuedAt", 0),
                                Store.en(this)));
                org.json.JSONArray tg = e.optJSONArray("targets");
                if (tg != null && tg.length() > 0) {
                    ob.append(" · ");
                    for (int k = 0; k < tg.length(); k++) {
                        if (k > 0) ob.append(", ");
                        ob.append(Store.displayName(this, tg.optInt(k, -1)));
                    }
                }
                if (!e.optString("lastError", "").isEmpty())
                    ob.append("\n  ").append(e.optString("lastError", ""));
                ob.append("\n");
            }
            ob.append(t("Batas antrean offline: maks ", "Offline queue limit: at most ")
                    ).append(Store.JOB_QUEUE_MAX)
                    .append(t(" entri, entri lebih dari 7 hari dibuang; percobaan ulang mengikuti batas di atas.",
                            " entries, entries older than 7 days are dropped; retries follow the limit above."));
            content.addView(logCard(t("Antrean offline", "Offline queue"),
                    ob.toString().trim()));
        }
        String frameGaps = Store.read(this, "frame_gaps.log", "");
        if (!frameGaps.isEmpty()) {
            any = true;
            content.addView(logCard(t("Jeda frame antarmuka", "Interface frame gaps"),
                    frameGaps.trim()));
        }
        String keepErr = Store.setting(this, "keepalive_last_error", "");
        if (!keepErr.isEmpty()) {
            any = true;
            content.addView(logCard(t("Penjaga latar per akun", "Per-account background keeper"),
                    keepErr));
        }
        String fgsError = Store.read(this, "fgs_error.txt", "");
        if (!fgsError.isEmpty()) {
            any = true;
            content.addView(logCard(t("Layanan latar", "Background service"), fgsError));
        }
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            String diag = Store.read(this, "diag_" + slot + ".txt", "");
            if (!diag.isEmpty()) {
                any = true;
                content.addView(logCard(Store.displayName(this, slot) + " · "
                        + t("tahap kirim terakhir", "last sending stages"), diag));
            }
            String log = Store.read(this, "probe_log_" + slot + ".txt", "");
            if (log.isEmpty()) continue;
            any = true;
            content.addView(logCard(Store.displayName(this, slot), log));
        }
        if (!any) {
            content.addView(Ui.emptyState(this, Ui.I_WRENCH,
                    t("Belum ada catatan pemeriksaan", "No check log yet"),
                    t("Jalankan Baca pemakaian atau Broadcast dulu, catatannya muncul di sini.",
                            "Run Read usage or Broadcast first; its log appears here."),
                    null, null));
        }
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
    }

    /** Detail lama berjargon (state=…) ditampilkan manusiawi. */
    private String humanDetail(String detail) {
        if (detail == null) return "";
        return detail.replaceAll("\\s*\\(state=[^)]*\\)", "")
                .replace("probe tombol kirim gagal: error",
                        t("probe tombol kirim gagal", "send-button probe failed"))
                .replace("send-button probe failed: error",
                        t("probe tombol kirim gagal", "send-button probe failed"));
    }
    private String modeLabel(String mode) {
        switch (mode == null ? "" : mode) {
            case "broadcast": return "Broadcast";
            case "talk": return "Talk";
            case "chain": return t("Rantai prompt", "Prompt chain");
            case "usage": return t("Baca pemakaian", "Read usage");
            case "ip": return t("Cek IP", "Check IP");
            default: return t("Proses lain", "Other process");
        }
    }

    private android.view.View logCard(String name, String log) {
        LinearLayout c = Ui.cardView(this);
        LinearLayout head = Ui.row(this);
        head.addView(Ui.text(this, name, 15, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button copy = Ui.iconButton(this, Ui.I_COPY,
                t("Salin catatan ", "Copy log for ") + name, false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("MuseKu Pro", log));
            Toast.makeText(this, t("Catatan disalin", "Log copied"), Toast.LENGTH_SHORT).show();
        });
        head.addView(copy);
        c.addView(head);
        TextView body = Ui.muted(this, log, 12);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        c.addView(body);
        return c;
    }

    @Override protected void onResume() {
        super.onResume();
        if (!pinPending) {
            pinPending = true;
            if (PinGate.guardOnResume(this, () -> pinPending = false,
                    () -> { pinPending = false; finish(); })) pinPending = false;
        }
    }
}
