package id.museku.pro;

import android.app.Activity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.List;

/** Pustaka prompt bersama Talk + Broadcast, dengan variabel per akun tujuan. */
public final class PromptLibrary {
    private PromptLibrary() {}

    public interface OnPick { void picked(String text); }

    private static String t(Activity a, String id, String en) { return Store.t(a, id, en); }

    /**
     * Pratinjau hasil variabel memakai akun tertaut pertama sebagai contoh.
     * Urutan sama dengan pengiriman (dinamis waktu dulu, lalu per akun) dan
     * saklar variabel dihormati: mati = pratinjau apa adanya seperti terkirim.
     * Saat privasi aktif {nama} pratinjau tersamar, sedangkan pesan terkirim
     * memakai nama asli akun tujuan (disebut di teks pendamping dialog).
     */
    public static String preview(Activity act, String text) {
        if (text == null) return "";
        if (!Store.templateVarsEnabled(act)) return text;
        List<Integer> used = Store.orderedUsedSlots(act);
        String name = used.isEmpty() ? t(act, "NamaAkun", "AccountName")
                : Store.displayName(act, used.get(0));
        String group = "";
        if (!used.isEmpty()) {
            String gid = Store.groupId(act, used.get(0));
            if (!gid.isEmpty()) group = Store.groupName(act, gid);
        }
        long now = System.currentTimeMillis();
        return Features.fillAllVars(text, name, Features.formatStamp(now, Store.en(act)),
                group, now, Store.en(act), Store.templateVarsEnabled(act));
    }

    public static void show(Activity act, OnPick onPick) {
        LinearLayout form = Ui.col(act);
        form.setPadding(Ui.dp(act, 16), Ui.dp(act, 8), Ui.dp(act, 16), Ui.dp(act, 8));
        form.addView(Ui.muted(act, !Store.templateVarsEnabled(act)
                ? t(act, "Variabel prompt sedang dimatikan di Pengaturan: {nama} {tanggal} {grup} {hari} {jam} {kemarin} terkirim apa adanya.",
                        "Prompt variables are off in Settings: {name} {date} {group} {day} {time} {yesterday} are sent as written.")
                : Store.privacyMode(act)
                ? t(act, "Variabel {nama} {tanggal} {grup} {hari} {jam} {kemarin} terisi otomatis saat dikirim; {kemarin} adalah tanggal dan jam kemarin. Pratinjau {nama} tersamar, pesan terkirim memakai nama asli akun tujuan.",
                        "Variables {name} {date} {group} {day} {time} {yesterday} are filled automatically when sent; {yesterday} is yesterday's date and time. The {name} preview is masked; the sent message uses each target account's real name.")
                : t(act, "Variabel {nama} {tanggal} {grup} {hari} {jam} {kemarin} terisi otomatis saat dikirim; {kemarin} adalah tanggal dan jam kemarin.",
                        "Variables {name} {date} {group} {day} {time} {yesterday} are filled automatically when sent; {yesterday} is yesterday's date and time."), 12));
        JSONArray prompts = Store.prompts(act);
        if (prompts.length() >= Store.PROMPT_MAX)
            form.addView(Ui.muted(act, t(act, "Pustaka penuh (", "Library is full (")
                    + Store.countLabel(act, Store.PROMPT_MAX, "prompt", "prompt", "prompts")
                    + t(act, "). Prompt baru menggantikan yang paling lama.",
                            "). A new prompt replaces the oldest."), 12));
        if (prompts.length() == 0)
            form.addView(Ui.muted(act, t(act, "Pustaka masih kosong. Ketuk Prompt baru untuk membuat prompt.",
                    "The library is empty. Tap New prompt to create one."), 13));
        android.app.AlertDialog[] holder = {null};
        for (int i = 0; i < prompts.length(); i++) {
            JSONObject p = prompts.optJSONObject(i);
            if (p == null) continue;
            String id = p.optString("id");
            String title = p.optString("title", t(act, "Tanpa judul", "Untitled"));
            String text = p.optString("text", "");
            LinearLayout row = Ui.row(act);
            Button use = Ui.button(act, title, false);
            use.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            use.setMaxLines(1);
            use.setEllipsize(android.text.TextUtils.TruncateAt.END);
            use.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                onPick.picked(text);
            });
            row.addView(use, new LinearLayout.LayoutParams(0,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button edit = Ui.iconButton(act, Ui.I_PEN, t(act, "Ubah prompt", "Edit prompt"), false);
            edit.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                editDialog(act, id, title, text, () -> show(act, onPick));
            });
            row.addView(edit);
            form.addView(row);
            TextView prev = Ui.muted(act, preview(act, text), 12);
            prev.setMaxLines(2);
            prev.setEllipsize(android.text.TextUtils.TruncateAt.END);
            form.addView(prev);
        }
        Button add = Ui.button(act, t(act, "Prompt baru", "New prompt"), true);
        Ui.setIconText(add, Ui.I_PLUS, t(act, "Prompt baru", "New prompt"));
        add.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
            editDialog(act, "", "", "", () -> show(act, onPick));
        });
        form.addView(add);
        ScrollView scroll = new ScrollView(act);
        scroll.addView(form);
        holder[0] = Ui.dialog(act).setTitle(t(act, "Pustaka prompt", "Prompt library"))
                .setView(scroll)
                .setNegativeButton(t(act, "Tutup", "Close"), null).show();
    }

    public static void editDialog(Activity act, String id, String title, String text, Runnable after) {
        LinearLayout form = Ui.col(act);
        form.setPadding(Ui.dp(act, 16), Ui.dp(act, 8), Ui.dp(act, 16), 0);
        form.addView(Ui.text(act, t(act, "Judul prompt", "Prompt title"), 14, true));
        EditText titleIn = new EditText(act); Ui.input(titleIn);
        titleIn.setHint(t(act, "mis. Ringkas artikel", "e.g. Summarize article"));
        titleIn.setContentDescription(t(act, "Judul prompt", "Prompt title"));
        titleIn.setText(title);
        form.addView(titleIn);
        form.addView(Ui.text(act, t(act, "Isi prompt", "Prompt text"), 14, true));
        EditText textIn = new EditText(act); Ui.input(textIn);
        textIn.setHint(t(act, "Tulis prompt, boleh memakai {nama} {tanggal} {grup} {hari} {jam} {kemarin}",
                "Write the prompt, may use {name} {date} {group} {day} {time} {yesterday}"));
        textIn.setContentDescription(t(act, "Isi prompt", "Prompt text"));
        textIn.setText(text);
        textIn.setMinLines(4);
        textIn.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        form.addView(textIn);
        TextView prev = Ui.muted(act, "", 12);
        form.addView(prev);
        Runnable refresh = () -> prev.setText(t(act, "Pratinjau: ", "Preview: ")
                + preview(act, textIn.getText().toString()));
        refresh.run();
        textIn.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) { refresh.run(); }
        });
        android.app.AlertDialog.Builder b = Ui.dialog(act)
                .setTitle(id == null || id.isEmpty()
                        ? t(act, "Prompt baru", "New prompt") : t(act, "Ubah prompt", "Edit prompt"))
                .setView(form)
                .setPositiveButton(t(act, "Simpan", "Save"), (d, w) -> {
                    String ti = titleIn.getText().toString().trim();
                    String te = textIn.getText().toString().trim();
                    if (te.isEmpty()) {
                        Toast.makeText(act, t(act, "Isi prompt dulu.", "Write the prompt first."),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (ti.isEmpty()) ti = te.length() > 40 ? te.substring(0, 40) + "…" : te;
                    Store.promptSave(act, id, ti, te);
                    Toast.makeText(act, t(act, "Prompt tersimpan", "Prompt saved"),
                            Toast.LENGTH_SHORT).show();
                    if (after != null) after.run();
                })
                .setNegativeButton(t(act, "Batal", "Cancel"), (d, w) -> { if (after != null) after.run(); });
        if (id != null && !id.isEmpty())
            b.setNeutralButton(t(act, "Hapus prompt", "Delete prompt"), (d, w) ->
                // B16: konfirmasi objek + akibat sebelum hapus.
                Ui.styleDestructive(Ui.dialog(act).setTitle(t(act, "Hapus prompt ini?", "Delete this prompt?"))
                        .setMessage(t(act, "Prompt \"", "Prompt \"")
                                + (title == null || title.isEmpty()
                                    ? t(act, "Tanpa judul", "Untitled") : title)
                                + t(act, "\" dihapus permanen dari pustaka.",
                                        "\" is permanently deleted from the library."))
                        .setPositiveButton(t(act, "Hapus prompt", "Delete prompt"), (d2, w2) -> {
                            Store.promptDelete(act, id);
                            Toast.makeText(act, t(act, "Prompt dihapus", "Prompt deleted"),
                                    Toast.LENGTH_SHORT).show();
                            if (after != null) after.run();
                        })
                        .setNegativeButton(t(act, "Batal", "Cancel"), (d2, w2) -> {
                            if (after != null) after.run();
                        }).show()));
        b.show();
    }
}
