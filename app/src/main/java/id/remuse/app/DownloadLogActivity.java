package id.remuse.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Riwayat unduhan semua akun. */
public class DownloadLogActivity extends Activity {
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
        // A3: Log unduhan ikut gerbang PIN.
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
        TextView title = Ui.text(this, t("Log unduhan", "Download log"), 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(header);
        TextView sub = Ui.muted(this, t("30 percobaan unduhan terakhir, semua akun",
                "Last 30 download attempts, all accounts"), 13);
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
        String log = Store.read(this, "download-log.txt", "");
        if (log.isEmpty()) {
            content.addView(Ui.emptyState(this, Ui.I_DOWNLOAD,
                    t("Belum ada unduhan", "No downloads yet"),
                    t("Percobaan unduhan dari semua akun tercatat di sini, lengkap dengan sebab gagalnya.",
                            "Download attempts from every account are recorded here, including failure reasons."),
                    null, null));
        } else {
            // Baris rapat dalam satu kartu, status beda warna + label teks.
            LinearLayout card = Ui.cardView(this);
            String[] lines = log.split("\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i];
                if (line.trim().isEmpty()) continue;
                card.addView(logRow(line));
            }
            content.addView(card);
        }
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
    }

    /** Baris tampil: slot:N -> displayName; baris lama bernama asli disamarkan saat privasi. */
    private String shownLine(String line) {
        String[] parts = line.split(" · ", -1);
        if (parts.length < 3) return line;
        String who = parts[2].trim();
        if (who.startsWith("slot:")) {
            try {
                int slot = Integer.parseInt(who.substring(5));
                if (slot >= 1 && slot <= Store.SLOT_TOTAL)
                    parts[2] = Store.displayName(this, slot);
            } catch (Exception ignored) {}
        } else if (Store.privacyMode(this)) {
            String masked = t("Akun tersamar", "Masked account");
            for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++)
                if (who.equals(Store.slotName(this, slot))) {
                    masked = Store.displayName(this, slot);
                    break;
                }
            parts[2] = masked;
        }
        // Status lama kapital (OK/GAGAL/FAILED) ditampilkan manusiawi.
        String st = parts[1].trim();
        if ("OK".equals(st)) parts[1] = t("Berhasil", "Succeeded");
        else if ("GAGAL".equals(st) || "FAILED".equals(st)) parts[1] = t("Gagal", "Failed");
        return String.join(" · ", parts);
    }
    private boolean isOk(String[] parts) {
        if (parts.length < 2) return false;
        String st = parts[1].trim();
        return "OK".equals(st) || "Berhasil".equals(st) || "Succeeded".equals(st);
    }

    private android.view.View logRow(String rawLine) {
        String line = shownLine(rawLine);
        String[] parts = rawLine.split(" · ");
        boolean ok = isOk(parts);
        LinearLayout row = Ui.row(this);
        row.setMinimumHeight(Ui.dp(this, 48));
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        TextView badge = Ui.text(this, ok ? t("Berhasil", "Succeeded") : t("Gagal", "Failed"), 12, true);
        badge.setTextColor(ok ? (Ui.dark(this) ? 0xFF7EE2A8 : 0xFF1B7A43)
                : (Ui.dark(this) ? 0xFFFFB4AB : 0xFFB3261E));
        badge.setMinWidth(Ui.dp(this, 52));
        row.addView(badge);
        TextView body = Ui.muted(this, line, 13);
        body.setTextIsSelectable(true);
        row.addView(body, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String filename = okFilename(rawLine);
        if (filename != null) {
            Button open = Ui.iconButton(this, Ui.I_FILE,
                    t("Buka berkas ", "Open file ") + filename, false);
            open.setOnClickListener(v -> openDownload(filename));
            row.addView(open);
        }
        row.setContentDescription((ok ? t("Berhasil. ", "Succeeded. ") : t("Gagal. ", "Failed. ")) + line);
        return row;
    }

    /** Nama berkas dari baris log berhasil: "stamp · Berhasil · slot:N · nama (N B)". */
    private String okFilename(String line) {
        String[] parts = line.split(" · ");
        if (parts.length < 4 || !isOk(parts)) return null;
        String name = parts[3].trim();
        int paren = name.lastIndexOf(" (");
        if (paren > 0 && name.endsWith(" B)")) name = name.substring(0, paren);
        return name.isEmpty() ? null : name;
    }
    private void openDownload(String filename) {
        try {
            android.net.Uri uri = null;
            String mime = null;
            try (android.database.Cursor cur = getContentResolver().query(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{android.provider.MediaStore.Downloads._ID,
                            android.provider.MediaStore.Downloads.MIME_TYPE},
                    android.provider.MediaStore.Downloads.DISPLAY_NAME + "=?",
                    new String[]{filename}, null)) {
                if (cur != null && cur.moveToFirst()) {
                    uri = android.content.ContentUris.withAppendedId(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0));
                    mime = cur.getString(1);
                }
            }
            if (uri == null) {
                Toast.makeText(this, t("Berkas tidak ditemukan di Unduhan.",
                        "File not found in Downloads."), Toast.LENGTH_SHORT).show();
                return;
            }
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, mime == null ? "*/*" : mime);
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(view);
        } catch (Exception e) {
            Toast.makeText(this, t("Gagal membuka berkas: ", "Could not open file: ")
                    + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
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
