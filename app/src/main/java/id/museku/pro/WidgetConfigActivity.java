package id.museku.pro;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

/**
 * Konfigurasi widget saat dipasang dari launcher: pilih akun yang
 * ditampilkan (daftar akun tertaut + Favorit otomatis) dan ukuran
 * Kecil/Besar. Pilihan disimpan per appWidgetId di settings Store
 * (widget_<id>_slot, widget_<id>_size), lalu widget itu diperbarui.
 * Hasil awal RESULT_CANCELED sesuai kontrak konfigurasi widget —
 * membatalkan tidak memasang widget setengah jadi.
 */
public class WidgetConfigActivity extends Activity {
    private int widgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private int chosenSlot = 0; // 0 = favorit otomatis
    private boolean large = false;
    private LinearLayout accountList;
    private LinearLayout sizeRow;
    private String t(String id, String en) { return Store.t(this, id, en); }

    @Override protected void onResume() {
        super.onResume();
        // Gerbang ulang tiap kembali ke layar ini (A3).
        PinGate.guardOnResume(this, null, this::finish);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Intent intent = getIntent();
        if (intent != null) widgetId = intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        Intent result = new Intent();
        result.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        setResult(RESULT_CANCELED, result);
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return; }
        // A30: activity exported — hanya appWidgetId milik provider kita
        // yang sah; id asing/palsu ditolak sebelum apa pun ditampilkan.
        try {
            android.appwidget.AppWidgetProviderInfo info =
                    AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId);
            if (info == null || info.provider == null
                    || !WidgetProvider.class.getName().equals(info.provider.getClassName())) {
                finish();
                return;
            }
        } catch (Exception e) { finish(); return; }
        // Nama akun tidak ditampilkan sebelum PIN benar (sama seperti
        // pintu masuk lain); keluar dari gerbang = batal pasang widget.
        if (!PinGate.guard(this, false, this::recreate, this::finish)) return;
        chosenSlot = WidgetProvider.chosenSlot(this, widgetId);
        if (chosenSlot < 0 || chosenSlot > Store.SLOT_TOTAL
                || (chosenSlot > 0 && !Store.slotUsed(this, chosenSlot))) chosenSlot = 0;
        large = WidgetProvider.isLarge(this, widgetId);

        LinearLayout root = Ui.col(this);
        Ui.applyWallpaper(this, root);
        root.setPadding(0, Ui.dp(this, Ui.SP_8), 0, Ui.dp(this, Ui.SP_8));
        Ui.applyInsets(root);
        LinearLayout inner = Ui.centeredColumn(this);
        root.addView(inner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Baris judul + tombol kembali (audit: layar ini tanpa back).
        LinearLayout titleRow = Ui.row(this);
        titleRow.setPadding(Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_4),
                Ui.dp(this, Ui.SP_16), 0);
        Button back = Ui.iconButton(this, Ui.I_CHEVRON, t("Kembali", "Back"), false);
        back.setRotation(180f);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                Ui.dp(this, 48), Ui.dp(this, 48));
        backLp.setMargins(0, 0, Ui.dp(this, Ui.SP_8), 0);
        back.setLayoutParams(backLp);
        titleRow.addView(back);
        TextView title = Ui.text(this, t("Atur widget", "Set up widget"), Ui.TYPE_HEADLINE, true);
        titleRow.addView(title, new LinearLayout.LayoutParams(
                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(titleRow);
        TextView sub = Ui.muted(this, t(
                "Pilih akun yang ditampilkan widget ini dan ukurannya. Setiap widget bisa berbeda. Tampilan widget mengikuti tema aplikasi dan saklar Liquid Glass.",
                "Choose the account this widget shows and its size. Each widget can differ. Widget appearance follows the app theme and the Liquid Glass switch."), Ui.TYPE_SMALL);
        sub.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4),
                Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8));
        inner.addView(sub);
        android.view.View privacyBanner = Ui.privacyBanner(this, v -> {
            Store.setPrivacyMode(this, false);
            WidgetProvider.refresh(this);
            recreate();
        });
        if (privacyBanner != null) inner.addView(privacyBanner);

        ScrollView scroll = new ScrollView(this);
        LinearLayout content = Ui.col(this);
        content.setPadding(0, 0, 0, Ui.dp(this, Ui.SP_16));
        scroll.addView(content);
        scroll.setFillViewport(true);
        inner.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        content.addView(sectionLabel(t("Akun", "Account")));
        accountList = Ui.col(this);
        content.addView(accountList);
        renderAccounts();

        content.addView(sectionLabel(t("Ukuran", "Size")));
        sizeRow = Ui.row(this);
        sizeRow.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4), Ui.dp(this, Ui.SP_16), 0);
        content.addView(sizeRow);
        renderSizes();
        TextView sizeHint = Ui.muted(this, t(
                "Besar menampilkan status lebih lengkap, tombol Broadcast, dan tombol buka aplikasi.",
                "Large shows fuller status, a Broadcast button, and an open-app button."), Ui.TYPE_CAPTION);
        sizeHint.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_16), 0);
        content.addView(sizeHint);

        // Baris aksi tetap di bawah (tidak ikut scroll) agar Simpan selalu
        // terjangkau walau daftar akun panjang; target 48dp, jarak 8dp.
        LinearLayout actions = Ui.row(this);
        actions.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8));
        Button cancel = Ui.button(this, t("Batal", "Cancel"), false);
        cancel.setMinHeight(Ui.dp(this, 48));
        cancel.setOnClickListener(v -> finish());
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button save = Ui.button(this, t("Simpan", "Save"), true);
        save.setMinHeight(Ui.dp(this, 48));
        save.setOnClickListener(v -> save());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        saveLp.setMargins(Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_4), 0, Ui.dp(this, Ui.SP_4));
        actions.addView(save, saveLp);
        inner.addView(actions);
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
    }

    private TextView sectionLabel(String label) {
        TextView h = Ui.text(this, label, Ui.TYPE_SMALL, true);
        h.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_12), Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_4));
        return h;
    }

    private void renderAccounts() {
        accountList.removeAllViews();
        accountList.addView(accountRow(0,
                t("Favorit otomatis", "Automatic favorite"),
                t("Mengikuti akun favorit; bila belum ada, akun tertaut pertama.",
                        "Follows the favorite account; if none, the first linked account.")));
        List<Integer> used = Store.orderedUsedSlots(this);
        if (used.isEmpty()) {
            TextView note = Ui.muted(this, t(
                    "Belum ada akun tertaut. Widget akan menampilkan favorit otomatis sesudah akun ditautkan.",
                    "No linked accounts yet. The widget will show the automatic favorite once an account is linked."), Ui.TYPE_SMALL);
            note.setPadding(Ui.dp(this, Ui.SP_16), Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_16), 0);
            accountList.addView(note);
        }
        for (int slot : used) {
            // Privasi: nama grup tersamar di daftar pilihan widget juga.
            String gid = Store.privacyMode(this) ? "" : Store.groupId(this, slot);
            String group = gid.isEmpty() ? "" : Store.groupName(this, gid);
            String sub = t("Akun ", "Account ") + slot + " · " + WidgetProvider.accountStatus(this, slot)
                    + (group.isEmpty() ? "" : " · " + t("Grup ", "Group ") + group);
            accountList.addView(accountRow(slot,
                    (Store.slotFav(this, slot) ? "★ " : "") + Store.displayName(this, slot), sub));
        }
    }

    /** Baris pilihan akun: tombol lebar penuh 48dp+, terpilih = primer + centang. */
    private LinearLayout accountRow(int slot, String label, String sub) {
        LinearLayout card = Ui.cardView(this);
        boolean selected = chosenSlot == slot;
        Button b = Ui.button(this, label, selected);
        if (selected) Ui.setIconText(b, Ui.I_CHECK, label);
        b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        b.setMaxLines(1);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setMinHeight(Ui.dp(this, 48));
        b.setContentDescription(label + (selected ? t(", terpilih", ", selected") : ""));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        b.setOnClickListener(v -> {
            if (chosenSlot == slot) return;
            chosenSlot = slot;
            Ui.haptic(v);
            renderAccounts();
        });
        card.addView(b);
        if (sub != null && !sub.isEmpty()) {
            TextView s = Ui.muted(this, sub, Ui.TYPE_CAPTION);
            s.setMaxLines(2);
            s.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(s);
        }
        return card;
    }

    private void renderSizes() {
        sizeRow.removeAllViews();
        sizeRow.addView(sizeButton(t("Kecil", "Small"), false));
        Button big = sizeButton(t("Besar", "Large"), true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(this, Ui.SP_8), Ui.dp(this, Ui.SP_4), 0, Ui.dp(this, Ui.SP_4));
        big.setLayoutParams(lp);
        sizeRow.addView(big);
    }

    private Button sizeButton(String label, boolean value) {
        boolean selected = large == value;
        Button b = Ui.chipButton(this, label, selected);
        if (selected) Ui.setIconText(b, Ui.I_CHECK, label);
        b.setMinHeight(Ui.dp(this, 48));
        b.setContentDescription(t("Ukuran ", "Size ") + label
                + (selected ? t(", terpilih", ", selected") : ""));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        b.setOnClickListener(v -> {
            if (large == value) return;
            large = value;
            Ui.haptic(v);
            renderSizes();
        });
        return b;
    }

    private void save() {
        Store.setSetting(this, WidgetProvider.slotKey(widgetId),
                chosenSlot > 0 ? String.valueOf(chosenSlot) : "auto");
        Store.setSetting(this, WidgetProvider.sizeKey(widgetId), large ? "large" : "small");
        WidgetProvider.updateOne(this, widgetId);
        Intent result = new Intent();
        result.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        setResult(RESULT_OK, result);
        finish();
    }
}
