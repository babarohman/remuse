package id.museku.pro;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Layar kirim broadcast ke banyak akun. */
public class BroadcastActivity extends Activity {
    private final Set<Integer> selected = new HashSet<>();
    private final java.util.Map<Integer, CheckBox> boxes = new java.util.HashMap<>();
    private TextView status;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String t(String id, String en) { return Store.t(this, id, en); }
    // A26: draft persisten di berkas (bukan static), dibersihkan sesudah kirim.
    private String draftMessage = "";
    private final Set<Integer> draftSelected = new HashSet<>();
    private TextView summaryLabel;
    private Button sendBtn;
    private boolean pinPending = false;
    private android.widget.ProgressBar progressBar;
    private Runnable pollTick;
    private String pollJobId = "";
    private long pollSince = 0;
    private EditText messageInput;
    private String attachName = "";
    private TextView attachLabel;
    private boolean wantReply = false;
    // Progres broadcast per akun (bc_progress.json): diperbarui di tempat,
    // draft + centang akun tidak disentuh polling.
    private ScrollView scrollView;
    private LinearLayout progressCard;
    private LinearLayout progressRows;
    private TextView progressSummary;
    private Button progressRetry;
    private JSONObject lastProgress;
    private String progressShownKey = "";
    private final java.util.Map<Integer, TextView> progressRowViews = new java.util.HashMap<>();
    private String pendingJobId = "";
    private List<Integer> pendingTargets = new ArrayList<>();
    private String pendingMessage = "";
    private boolean progressPolling = false;
    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            refreshProgress();
            if (progressPolling) ui.postDelayed(this, 1500);
        }
    };

    /** Titik sentuh segar untuk spring dialog (bukan titik basi). */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            Ui.lastTouchX = e.getRawX(); Ui.lastTouchY = e.getRawY();
        }
        return super.dispatchTouchEvent(e);
    }
    /** Antrean job penuh: beri tahu jujur; draft/pilihan tidak disentuh. */
    private void queueFull() {
        String msg = t("Antrean proses penuh (", "Process queue is full (")
                + Store.JOB_QUEUE_MAX
                + t("). Tunggu proses berjalan selesai, lalu kirim lagi. Draft tetap tersimpan.",
                        "). Wait for running processes to finish, then send again. The draft is kept.");
        toast(msg);
        if (status != null) {
            status.setText(msg);
            status.announceForAccessibility(msg);
        }
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        pinPending = true;
        if (!PinGate.guard(this, getIntent() != null && getIntent().getBooleanExtra("from_app", false),
                this::recreate, this::finish)) return;
        pinPending = false;
        loadDraft();
        if (getIntent() != null && getIntent().getStringExtra("draft") != null) {
            draftMessage = getIntent().getStringExtra("draft");
            saveDraft();
        }
        LinearLayout root = Ui.col(this);
        Ui.applyWallpaper(this, root);
        root.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        Ui.applyInsetsIme(root);
        LinearLayout inner = Ui.centeredColumn(this);
        root.addView(inner);
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 16), 0);
        Button back = Ui.iconButton(this, Ui.I_CHEVRON, t("Kembali", "Back"), false);
        back.setRotation(180f);
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView title = Ui.text(this, t("Kirim Broadcast", "Send Broadcast"), 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(header);
        TextView sub = Ui.muted(this, t("Satu pesan dikirim sebagai chat baru ke tiap akun terpilih, satu per satu.",
                "One message is sent as a new chat to each selected account, one by one."), 13);
        sub.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        inner.addView(sub);
        android.view.View privacyBanner = Ui.privacyBanner(this, v -> {
            Store.setPrivacyMode(this, false);
            WidgetProvider.refresh(this);
            toast(t("Mode privasi mati: nama & foto akun tampil lagi.",
                    "Privacy mode off: account names & photos are visible again."));
            recreate();
        });
        if (privacyBanner != null) inner.addView(privacyBanner);

        ScrollView scroll = new ScrollView(this);
        scrollView = scroll;
        LinearLayout content = Ui.col(this);
        content.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 24));
        scroll.addView(content);
        scroll.setFillViewport(true);
        inner.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout pick = Ui.cardView(this);
        pick.addView(Ui.text(this, t("Pilih akun tujuan", "Choose target accounts"), 16, true));
        // Pola kolom cari yang sama dengan Pencarian global: ikon di dalam pill.
        FrameLayout accSearchWrap = new FrameLayout(this);
        EditText accSearch = new EditText(this); Ui.input(accSearch);
        accSearch.setHint(t("Cari akun…", "Search accounts…"));
        accSearch.setContentDescription(t("Cari akun tujuan", "Search target accounts"));
        accSearch.setSingleLine(true);
        accSearch.setPadding(Ui.dp(this, 44), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        accSearchWrap.addView(accSearch, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView accSearchIcon = Ui.icon(this, Ui.I_SEARCH, 16, Ui.muted(this));
        accSearchIcon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams accIconLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.MATCH_PARENT);
        accIconLp.gravity = android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL;
        accSearchWrap.addView(accSearchIcon, accIconLp);
        pick.addView(accSearchWrap);
        LinearLayout selRow = Ui.row(this);
        Button selAll = Ui.button(this, t("Pilih semua", "Select all"), false);
        selAll.setOnClickListener(v -> {
            for (CheckBox cb : boxes.values()) if (cb.getVisibility() == android.view.View.VISIBLE) cb.setChecked(true);
        });
        selRow.addView(selAll, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        Button selNone = Ui.button(this, t("Kosongkan pilihan", "Clear selection"), false);
        selNone.setOnClickListener(v -> {
            for (CheckBox cb : boxes.values()) cb.setChecked(false);
        });
        selRow.addView(selNone, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        pick.addView(selRow);
        JSONArray groups = Store.groups(this);
        if (groups.length() > 0) {
            LinearLayout grow = Ui.row(this);
            for (int gi = 0; gi < groups.length(); gi++) {
                JSONObject g = groups.optJSONObject(gi);
                if (g == null) continue;
                String gid = g.optString("id");
                Button gb = Ui.button(this, g.optString("name", gid), false);
                gb.setMaxLines(1);
                gb.setEllipsize(android.text.TextUtils.TruncateAt.END);
                gb.setOnClickListener(v -> {
                    for (int member : Store.groupMembers(this, gid)) {
                        CheckBox cb = boxes.get(member);
                        if (cb != null) cb.setChecked(true);
                    }
                });
                grow.addView(gb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                if (grow.getChildCount() >= 3) { pick.addView(grow); grow = Ui.row(this); }
            }
            if (grow.getChildCount() > 0) pick.addView(grow);
            pick.addView(Ui.muted(this, t("Ketuk grup untuk memilih semua anggotanya.",
                    "Tap a group to select all its members."), 12));
        }
        boolean any = false;
        for (int slot : Store.orderedUsedSlots(this)) {
            any = true;
            CheckBox cb = new CheckBox(this);
            String label = Store.displayName(this, slot);
            if (Store.slotTag(this, slot) != 0) label = "● " + label;
            if (Store.limitState(this, slot) == Features.LIMIT_OVER)
                label += " · " + t("di bawah ambang token", "below token threshold");
            else if (Store.limitState(this, slot) == Features.LIMIT_NEAR)
                label += " · " + t("mendekati ambang token", "near token threshold");
            String quota = Ui.quotaLabel(this, slot);
            if (!quota.isEmpty()) label += " · " + quota;
            cb.setText(label);
            Ui.styleCompound(cb);
            // Sufiks kuota/token tidak boleh hilang terpotong di 320dp.
            cb.setSingleLine(false);
            cb.setMaxLines(2);
            cb.setMinHeight(Ui.dp(this, 48));
            cb.setEllipsize(android.text.TextUtils.TruncateAt.END);
            final int s = slot;
            cb.setContentDescription(label);
            cb.setOnCheckedChangeListener((b, checked) -> {
                if (checked) { selected.add(s); draftSelected.add(s); }
                else { selected.remove(s); draftSelected.remove(s); }
                saveDraft();
                refreshSummary();
            });
            if (draftSelected.contains(slot)) cb.setChecked(true);
            boxes.put(slot, cb);
            pick.addView(cb);
        }
        accSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                String q = e.toString().trim();
                for (java.util.Map.Entry<Integer, CheckBox> en : boxes.entrySet())
                    // Hanya nama tampil yang dicocokkan: saat privasi aktif
                    // pencarian nama asli tidak boleh membocorkan akun mana.
                    en.getValue().setVisibility(q.isEmpty()
                            || Features.searchMatch(q, Store.displayName(BroadcastActivity.this, en.getKey()))
                            ? android.view.View.VISIBLE : android.view.View.GONE);
            }
        });
        if (!any) pick.addView(Ui.emptyState(this, Ui.I_BULLHORN,
                t("Belum ada akun tertaut", "No linked accounts yet"),
                t("Masuk ke akun Muse dulu, lalu broadcast bisa dikirim ke akun itu.",
                        "Sign in to a Muse account first, then broadcasts can target it."),
                t("Ke tab Akun", "Go to Accounts tab"), v -> {
                    Intent intent = new Intent(this, MainActivity.class);
                    intent.putExtra("tab", 0);
                    intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(intent);
                }));
        content.addView(pick);

        LinearLayout compose = Ui.cardView(this);
        compose.addView(Ui.text(this, t("Pesan broadcast", "Broadcast message"), 16, true));
        EditText message = new EditText(this);
        messageInput = message;
        message.setHint(t("Tulis pesan broadcast…", "Write a broadcast message…"));
        message.setText(draftMessage);
        message.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                draftMessage = e.toString();
                saveDraft();
                refreshSummary();
            }
        });
        message.setMinLines(4);
        Ui.input(message);
        message.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        compose.addView(message);
        LinearLayout toolRow = Ui.row(this);
        Button promptsBtn = Ui.button(this, t("Pustaka prompt", "Prompt library"), false);
        Ui.setIconText(promptsBtn, Ui.I_FILE, t("Pustaka prompt", "Prompt library"));
        promptsBtn.setOnClickListener(v -> PromptLibrary.show(this, text -> {
            message.setText(text);
            message.setSelection(message.getText().length());
        }));
        promptsBtn.setTextSize(13); promptsBtn.setSingleLine(true);
        promptsBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolRow.addView(promptsBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        Button micBtn = Ui.button(this, t("Dikte", "Dictate"), false);
        Ui.setIconText(micBtn, Ui.I_PEN, t("Dikte", "Dictate"));
        micBtn.setOnClickListener(v -> dictate());
        micBtn.setTextSize(13); micBtn.setSingleLine(true);
        micBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolRow.addView(micBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        Button imgBtn = Ui.button(this, t("Gambar", "Image"), false);
        Ui.setIconText(imgBtn, Ui.I_IMAGE, t("Gambar", "Image"));
        imgBtn.setOnClickListener(v -> {
            Intent pickImg = new Intent(Intent.ACTION_GET_CONTENT);
            pickImg.setType("image/*");
            pickImg.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pickImg,
                    t("Pilih gambar", "Choose image")), 72);
        });
        imgBtn.setTextSize(13); imgBtn.setSingleLine(true);
        imgBtn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolRow.addView(imgBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        compose.addView(toolRow);
        attachLabel = Ui.muted(this, "", 12);
        attachLabel.setMinHeight(Ui.dp(this, 48));
        attachLabel.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        attachLabel.setVisibility(android.view.View.GONE);
        attachLabel.setFocusable(true);
        Ui.roleButton(attachLabel);
        compose.addView(attachLabel);
        if (!attachName.isEmpty()) showAttachLabel();
        CheckBox replyCb = new CheckBox(this);
        replyCb.setText(t("Tunggu balasan & simpan untuk perbandingan",
                "Wait for replies & save for comparison"));
        Ui.styleCompound(replyCb);
        replyCb.setChecked(wantReply);
        replyCb.setOnCheckedChangeListener((b, checked) -> { wantReply = checked; saveDraft(); refreshSummary(); });
        compose.addView(replyCb);
        compose.addView(Ui.muted(this, t("Variabel {nama} {tanggal} {grup} {hari} {jam} {kemarin} terisi per akun tujuan saat dikirim; {kemarin} adalah tanggal dan jam kemarin. Akun di bawah ambang token dilewati bila opsi lewati otomatis aktif di menu akun.",
                "Variables {name} {date} {group} {day} {time} {yesterday} are filled per target account when sent; {yesterday} is yesterday's date and time. Accounts below their token threshold are skipped when auto-skip is on in the account menu."), 12));
        Button send = Ui.button(this, t("Kirim ke akun terpilih", "Send to selected accounts"), true);
        sendBtn = send;
        Ui.setIconText(send, Ui.I_SEND, t("Kirim ke akun terpilih", "Send to selected accounts"));
        send.setOnClickListener(v -> {
            String text = message.getText().toString().trim();
            if (text.isEmpty()) { toast(t("Tulis pesan dulu.", "Write a message first.")); return; }
            if (selected.isEmpty()) { toast(t("Pilih minimal satu akun.", "Choose at least one account.")); return; }
            List<Integer> targets = new ArrayList<>(selected);
            targets.sort(Integer::compareTo);
            JSONObject extra = new JSONObject();
            try {
                if (!attachName.isEmpty()) extra.put("attach", attachName);
                if (wantReply) extra.put("wantReply", true);
            } catch (Exception ignored) {}
            String jobId = Jobs.start(this, "broadcast", text, targets, extra);
            if (jobId == null) { queueFull(); return; } // draft+lampiran utuh
            attachName = "";
            // A26: draft dibersihkan sesudah kirim (tidak terkirim dobel dari draft lama).
            draftMessage = "";
            message.setText("");
            saveDraft();
            refreshSummary();
            if (attachLabel != null) attachLabel.setVisibility(android.view.View.GONE);
            status.setText(Jobs.isQueued(this, jobId)
                    ? t("Mengantre di belakang proses lain…", "Queued behind another process…")
                    : t("Mengirim…", "Sending…"));
            beginProgress(jobId, text, targets, extra);
            poll(jobId);
        });
        send.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        // CTA lengket di bawah layar (ditambahkan ke inner sesudah scroll).
        Button saveTpl = Ui.button(this, t("Simpan ke pustaka prompt", "Save to prompt library"), false);
        Ui.setIconText(saveTpl, Ui.I_SAVE, t("Simpan ke pustaka prompt", "Save to prompt library"));
        saveTpl.setOnClickListener(v -> {
            String text = message.getText().toString().trim();
            if (text.isEmpty()) { toast(t("Tulis pesan dulu.", "Write a message first.")); return; }
            PromptLibrary.editDialog(this, "", "", text, this::recreate);
        });
        saveTpl.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        compose.addView(saveTpl);
        status = Ui.muted(this, "", 14);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        compose.addView(status);
        content.addView(compose);
        LinearLayout sendCard = Ui.cardView(this);
        sendCard.addView(Ui.text(this, t("Jeda & batas kirim", "Send delay & limit"), 16, true));
        sendCard.addView(Ui.muted(this, Ui.sendSettingsSummary(this), 13));
        sendCard.addView(Ui.muted(this, t(
                "Jeda acak berlaku antar akun dalam satu broadcast. Batas kirim hanya menghitung kiriman yang terverifikasi terkirim; akun yang kuotanya habis dilewati dan sisa kuota tampil di label akun di atas.",
                "The random delay applies between accounts in one broadcast. The send limit only counts sends verified as delivered; accounts out of quota are skipped and remaining quota shows on the account labels above."), 12));
        Button sendSettingsBtn = Ui.button(this, t("Atur jeda & batas", "Set delay & limit"), false);
        Ui.setIconText(sendSettingsBtn, Ui.I_CLOCK, t("Atur jeda & batas", "Set delay & limit"));
        sendSettingsBtn.setOnClickListener(v -> Ui.sendSettingsDialog(this, false, () -> {
            toast(t("Jeda & batas kirim tersimpan", "Send delay & limit saved"));
            recreate();
        }));
        sendCard.addView(sendSettingsBtn);
        content.addView(sendCard);
        content.addView(buildProgressCard());
        content.addView(scheduleCard(message));
        content.addView(chainCard());

        JSONArray prompts = Store.prompts(this);
        if (prompts.length() > 0) {
            LinearLayout tplCard = Ui.cardView(this);
            tplCard.addView(Ui.text(this, t("Pustaka prompt", "Prompt library"), 16, true));
            tplCard.addView(Ui.muted(this, Store.privacyMode(this)
                    ? t("Ketuk untuk memakai. Pratinjau memakai nama tersamar akun tertaut pertama; pesan terkirim memakai nama asli akun tujuan.",
                            "Tap to use. Preview uses the first linked account's masked name; the sent message uses each target account's real name.")
                    : t("Ketuk untuk memakai. Pratinjau memakai akun tertaut pertama sebagai contoh.",
                            "Tap to use. Preview uses the first linked account as an example."), 12));
            for (int i = 0; i < prompts.length(); i++) {
                JSONObject pr = prompts.optJSONObject(i);
                if (pr == null) continue;
                String text = pr.optString("text", "");
                Button b = Ui.button(this, pr.optString("title", t("Tanpa judul", "Untitled")), false);
                b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
                b.setMaxLines(1);
                b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                b.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                b.setOnClickListener(v -> message.setText(text));
                tplCard.addView(b);
                TextView prev = Ui.muted(this, PromptLibrary.preview(this, text), 12);
                prev.setMaxLines(2);
                prev.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tplCard.addView(prev);
            }
            content.addView(tplCard);
        }

        JSONArray history = Store.bcHistory(this);
        if (history.length() > 0) {
            LinearLayout histCard = Ui.cardView(this);
            histCard.addView(Ui.text(this, t("Riwayat broadcast", "Broadcast history"), 16, true));
            Button exportMd = Ui.button(this, t("Ekspor riwayat (.md)", "Export history (.md)"), false);
            Ui.setIconText(exportMd, Ui.I_EXPORT, t("Ekspor riwayat (.md)", "Export history (.md)"));
            exportMd.setOnClickListener(v -> {
                Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                create.setType("text/markdown");
                create.putExtra(Intent.EXTRA_TITLE, t("riwayat-broadcast.md", "broadcast-history.md"));
                create.addCategory(Intent.CATEGORY_OPENABLE);
                startActivityForResult(create, 73);
            });
            histCard.addView(exportMd);
            for (int i = history.length() - 1; i >= 0; i--) {
                JSONObject h = history.optJSONObject(i);
                if (h == null) continue;
                String when = Features.formatStamp(h.optLong("at", 0), Store.en(this));
                String msg = h.optString("message", "");
                Button b = Ui.button(this, when + " · " + h.optInt("ok") + "/" + h.optInt("total")
                        + " · " + (msg.length() > 50 ? msg.substring(0, 50) + "…" : msg), false);
                b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
                b.setMaxLines(2);
                b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                b.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                b.setOnClickListener(v -> message.setText(msg));
                histCard.addView(b);
                JSONArray res = h.optJSONArray("results");
                boolean hasReplies = false;
                if (res != null) for (int ri = 0; ri < res.length(); ri++) {
                    JSONObject r = res.optJSONObject(ri);
                    if (r != null && !r.optString("reply", "").isEmpty()) hasReplies = true;
                }
                if (hasReplies) {
                    final int histIdx = i;
                    final String histJobId = h.optString("jobId", "");
                    final long histAt = h.optLong("at", 0);
                    Button cmp = Ui.button(this, t("Bandingkan jawaban", "Compare answers"), false);
                    Ui.setIconText(cmp, Ui.I_LAYERS, t("Bandingkan jawaban", "Compare answers"));
                    cmp.setOnClickListener(v -> {
                        Intent intent = new Intent(this, CompareActivity.class);
                        intent.putExtra("from_app", true);
                        intent.putExtra("bc_index", histIdx);
                        intent.putExtra("bc_job_id", histJobId);
                        intent.putExtra("bc_at", histAt);
                        startActivity(intent);
                    });
                    histCard.addView(cmp);
                }
                // Coba lagi yang gagal saja, langsung dari entri riwayat ini.
                List<Integer> failedSlots = failedSlotsOf(res);
                if (!failedSlots.isEmpty() && !msg.isEmpty()) {
                    String label = t("Coba lagi yang gagal saja (", "Retry failed only (")
                            + failedSlots.size() + ")";
                    Button retry = Ui.button(this, label, false);
                    Ui.setIconText(retry, Ui.I_RETRY, label);
                    retry.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    String attach = h.optString("attach", "");
                    boolean wr = h.optBoolean("wantReply", false);
                    List<Integer> uncertainSlots = uncertainSlotsOf(res);
                    retry.setOnClickListener(v -> retryFailed(msg, failedSlots, attach, wr, uncertainSlots));
                    histCard.addView(retry);
                }
            }
            content.addView(histCard);
        }
        // Ringkasan + CTA lengket: selalu terlihat tanpa scroll ke kartu pesan.
        LinearLayout sticky = Ui.col(this);
        sticky.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 12));
        sticky.setBackground(Ui.glass(this, Ui.R_CARD));
        summaryLabel = Ui.muted(this, "", 13);
        summaryLabel.setSingleLine(true);
        summaryLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sticky.addView(summaryLabel);
        if (sendBtn != null) sticky.addView(sendBtn);
        inner.addView(sticky);
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
        refreshSummary();
        startProgressPolling();
    }

    private void loadDraft() {
        JSONObject o = Store.json(this, "bc_draft.json");
        draftMessage = o.optString("message", "");
        attachName = o.optString("attach", "");
        wantReply = o.optBoolean("wantReply", false);
        draftSelected.clear();
        JSONArray sel = o.optJSONArray("selected");
        if (sel != null) for (int i = 0; i < sel.length(); i++) draftSelected.add(sel.optInt(i));
    }
    private void saveDraft() {
        try {
            JSONObject o = new JSONObject();
            o.put("message", draftMessage);
            o.put("attach", attachName);
            o.put("wantReply", wantReply);
            JSONArray sel = new JSONArray();
            for (int slot : draftSelected) sel.put(slot);
            o.put("selected", sel);
            Store.putJson(this, "bc_draft.json", o);
        } catch (Exception ignored) {}
    }
    private void refreshSummary() {
        int n = selected.size();
        if (summaryLabel != null) {
            StringBuilder sb = new StringBuilder();
            sb.append(n).append(n == 1 ? t(" akun terpilih", " account selected")
                    : t(" akun terpilih", " accounts selected"));
            int chars = messageInput == null ? draftMessage.trim().length()
                    : messageInput.getText().toString().trim().length();
            sb.append(" · ").append(Store.countLabel(this, chars,
                    "karakter", "character", "characters"));
            if (!attachName.isEmpty()) sb.append(t(" · ada lampiran gambar", " · image attached"));
            if (wantReply) sb.append(t(" · tunggu balasan", " · wait for replies"));
            summaryLabel.setText(sb.toString());
            summaryLabel.setContentDescription(sb.toString());
        }
        if (sendBtn != null) {
            String label = n == 0 ? t("Kirim broadcast", "Send broadcast")
                    : t("Kirim ke ", "Send to ") + n
                            + (n == 1 ? t(" akun", " account") : t(" akun", " accounts"));
            Ui.setIconText(sendBtn, Ui.I_SEND, label);
            boolean ready = n > 0 && messageInput != null
                    && !messageInput.getText().toString().trim().isEmpty();
            sendBtn.setAlpha(ready ? 1f : 0.45f);
            sendBtn.setContentDescription(label + (ready ? ""
                    : t(", pilih akun dan tulis pesan dulu", ", choose accounts and write a message first")));
        }
    }
    @Override protected void onResume() {
        super.onResume();
        if (!pinPending) {
            pinPending = true;
            if (PinGate.guardOnResume(this, () -> pinPending = false,
                    () -> { pinPending = false; finish(); })) pinPending = false;
        }
        startProgressPolling();
        if (!pollJobId.isEmpty() && pollTick == null) poll(pollJobId);
    }
    private void showAttachLabel() {
        if (attachLabel == null) return;
        attachLabel.setText(t("Lampiran: ", "Attachment: ") + attachName
                + t(" — terkirim bersama broadcast berikutnya. Ketuk untuk melepas.",
                        " — sent with the next broadcast. Tap to remove."));
        attachLabel.setContentDescription(attachLabel.getText());
        attachLabel.setVisibility(android.view.View.VISIBLE);
        attachLabel.setOnClickListener(v -> {
            attachName = "";
            saveDraft();
            attachLabel.setVisibility(android.view.View.GONE);
            refreshSummary();
        });
    }
    private void dictate() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 74);
            return;
        }
        Voice.dictate(this, messageInput);
    }
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == 74) {
            if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                Voice.dictate(this, messageInput);
            else toast(t("Izin mikrofon ditolak. Aktifkan di Pengaturan sistem > Aplikasi > MuseKu Pro > Izin, lalu coba lagi.",
                    "Microphone permission denied. Enable it in system Settings > Apps > MuseKu Pro > Permissions, then try again."));
        }
    }
    @Override protected void onPause() {
        super.onPause();
        Voice.stopDictate();
        progressPolling = false;
        ui.removeCallbacks(progressTick);
        if (pollTick != null) ui.removeCallbacks(pollTick);
        pollTick = null;
        saveDraft();
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 72) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                String saved = Attach.savePicked(this, data.getData());
                if (saved == null) toast(t("Gambar tidak bisa dibaca. Pakai JPG/PNG/WebP yang lebih kecil, lalu coba lagi.",
                        "Image could not be read. Use a smaller JPG/PNG/WebP, then try again."));
                else {
                    attachName = saved;
                    saveDraft();
                    showAttachLabel();
                    refreshSummary();
                }
            }
            return;
        }
        if (code == 73 && result == RESULT_OK && data != null && data.getData() != null) {
            try {
                java.util.List<String[]> entries = new ArrayList<>();
                JSONArray history = Store.bcHistory(this);
                for (int i = history.length() - 1; i >= 0; i--) {
                    JSONObject h = history.optJSONObject(i);
                    if (h == null) continue;
                    StringBuilder body = new StringBuilder();
                    body.append(h.optString("message", "")).append("\n\n");
                    body.append(t("Terkirim ", "Sent ")).append(h.optInt("ok"))
                            .append("/").append(h.optInt("total"));
                    JSONArray res = h.optJSONArray("results");
                    if (res != null) for (int ri = 0; ri < res.length(); ri++) {
                        JSONObject r = res.optJSONObject(ri);
                        if (r == null) continue;
                        int rSlot = r.optInt("slot", 0);
                        body.append("\n\n### ").append(rSlot > 0
                                ? Store.displayName(this, rSlot)
                                : Store.privacyMode(this)
                                        ? t("Akun tersamar", "Masked account")
                                        : r.optString("name", "?")).append("\n\n");
                        String reply = r.optString("reply", "");
                        body.append(reply.isEmpty() ? r.optString("detail", "") : reply);
                    }
                    entries.add(new String[]{t("Broadcast", "Broadcast"),
                            Features.formatStamp(h.optLong("at", 0), Store.en(this)),
                            body.toString()});
                }
                String md = Features.markdownDoc(t("Riwayat Broadcast", "Broadcast History"), entries);
                try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                    if (out != null) out.write(md.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                toast(t("Riwayat diekspor.", "History exported."));
            } catch (Exception e) {
                toast(t("Gagal ekspor: ", "Export failed: ") + e.getMessage());
            }
        }
    }

    /** Kartu rantai prompt: langkah berurutan, tunggu balasan tiap langkah. */
    private android.view.View chainCard() {
        LinearLayout card = Ui.cardView(this);
        card.addView(Ui.text(this, t("Rantai prompt", "Prompt chain"), 16, true));
        card.addView(Ui.muted(this, t("Beberapa langkah dikirim berurutan ke akun terpilih di atas; balasan tiap langkah ditunggu sebelum lanjut. Pisahkan langkah dengan baris ---. Variabel {nama} {tanggal} {grup} {hari} {jam} {kemarin} berlaku.",
                "Steps are sent in order to the accounts selected above; each step's reply is awaited before continuing. Separate steps with a --- line. Variables {name} {date} {group} {day} {time} {yesterday} apply."), 13));
        card.addView(Ui.text(this, t("Langkah rantai", "Chain steps"), 14, true));
        EditText steps = new EditText(this);
        steps.setContentDescription(t("Langkah rantai prompt", "Prompt chain steps"));
        steps.setHint(t("Langkah 1…\n---\nLangkah 2…", "Step 1…\n---\nStep 2…"));
        steps.setMinLines(5);
        Ui.input(steps);
        steps.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        card.addView(steps);
        Button run = Ui.button(this, t("Jalankan rantai ke akun terpilih", "Run chain to selected accounts"), true);
        Ui.setIconText(run, Ui.I_SYNC, t("Jalankan rantai ke akun terpilih", "Run chain to selected accounts"));
        run.setOnClickListener(v -> {
            java.util.List<String> stepList = Features.splitChainSteps(steps.getText().toString());
            if (stepList.isEmpty()) { toast(t("Tulis minimal satu langkah.", "Write at least one step.")); return; }
            if (selected.isEmpty()) { toast(t("Pilih minimal satu akun.", "Choose at least one account.")); return; }
            try {
                String chainId = "chain" + System.currentTimeMillis();
                JSONObject chain = new JSONObject();
                chain.put("id", chainId);
                chain.put("at", System.currentTimeMillis());
                chain.put("state", "queued");
                JSONArray stepArr = new JSONArray();
                for (String st : stepList) stepArr.put(st);
                chain.put("steps", stepArr);
                Store.chainSave(this, chain);
                JSONObject extra = new JSONObject();
                extra.put("chain", chainId);
                extra.put("steps", stepArr);
                List<Integer> targets = new ArrayList<>(selected);
                targets.sort(Integer::compareTo);
                String jobId = Jobs.start(this, "chain", stepList.get(0), targets, extra);
                if (jobId == null) {
                    Store.chainCancel(this, chainId);
                    queueFull(); // teks langkah tetap di kolom
                    return;
                }
                status.setText(Jobs.isQueued(this, jobId)
                        ? t("Rantai mengantre di belakang proses lain…", "Chain queued behind another process…")
                        : t("Rantai berjalan…", "Chain running…"));
                poll(jobId);
            } catch (Exception e) {
                toast(t("Gagal menjalankan rantai: ", "Could not run chain: ") + e.getMessage());
            }
        });
        card.addView(run);
        JSONArray chains = Store.chains(this);
        for (int i = chains.length() - 1; i >= 0 && i >= chains.length() - 5; i--) {
            JSONObject ch = chains.optJSONObject(i);
            if (ch == null) continue;
            String state = ch.optString("state", "");
            String stateLabel = "running".equals(state) ? t("berjalan", "running")
                    : "queued".equals(state) ? t("mengantre", "queued")
                    : "cancelled".equals(state) ? t("dibatalkan", "cancelled")
                    : t("selesai", "done");
            JSONArray stepArr = ch.optJSONArray("steps");
            int nSteps = stepArr == null ? 0 : stepArr.length();
            card.addView(Ui.muted(this, Features.formatStamp(ch.optLong("at", 0), Store.en(this))
                    + " · " + Store.countLabel(this, nSteps, "langkah", "step", "steps") + " · "
                    + stateLabel + " · " + ch.optInt("done") + "/" + ch.optInt("total"), 13));
            JSONArray res = ch.optJSONArray("results");
            if (res != null) for (int ri = 0; ri < res.length(); ri++) {
                JSONObject r = res.optJSONObject(ri);
                if (r == null) continue;
                int rSlot = r.optInt("slot", 0);
                TextView line = Ui.muted(this, "• " + t("Langkah ", "Step ") + r.optInt("step")
                        + " · " + (rSlot > 0 ? Store.displayName(this, rSlot)
                                : Store.privacyMode(this) ? t("Akun tersamar", "Masked account")
                                        : r.optString("name")) + ": "
                        + (r.optBoolean("ok", false)
                            ? (r.optString("reply", "").isEmpty() ? t("terkirim", "sent") : r.optString("reply"))
                            : r.optString("detail")), 12);
                line.setMaxLines(3);
                line.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(line);
            }
            if ("running".equals(state) || "queued".equals(state)) {
                String cid = ch.optString("id");
                Button cancel = Ui.button(this, t("Batalkan rantai", "Cancel chain"), false);
                cancel.setOnClickListener(v -> {
                    Store.chainCancel(this, cid);
                    toast(t("Rantai akan berhenti sebelum langkah berikutnya.",
                            "The chain will stop before the next step."));
                    recreate();
                });
                card.addView(cancel);
            }
        }
        return card;
    }

    private android.view.View scheduleCard(EditText message) {
        LinearLayout card = Ui.cardView(this);
        card.addView(Ui.text(this, t("Jadwal broadcast", "Scheduled broadcast"), 16, true));
        card.addView(Ui.muted(this, Scheduler.exactAllowed(this)
                ? t("Pesan + akun terpilih di atas masuk antrean kirim pada jam yang dipilih.",
                    "The message + selected accounts above enter the send queue at the chosen time.")
                : t("Izin alarm tepat belum diberikan: jadwal bisa bergeser beberapa menit. Beri izin di Pengaturan sistem agar masuk antrean pada jam yang dipilih.",
                    "Exact-alarm permission not granted: the schedule may shift by minutes. Grant it in system Settings so it enters the queue at the chosen time."), 13));
        final int[] hourMin = {8, 0};
        // Mode jadwal: 0 sekali, 1 harian, 2 mingguan (chip 48dp, jarak 8dp).
        final int[] mode = {0};
        final boolean[] days = {true, true, true, true, true, false, false}; // Sen..Min
        card.addView(Ui.text(this, t("Jam kirim", "Send time"), 14, true));
        Button timeBtn = Ui.button(this, Ui.timeLabel(this, 8, 0), false);
        timeBtn.setContentDescription(t("Pilih jam kirim jadwal", "Choose schedule send time"));
        Ui.setIconText(timeBtn, Ui.I_CLOCK, Ui.timeLabel(this, 8, 0));
        timeBtn.setOnClickListener(v -> {
            android.app.TimePickerDialog dlg = new android.app.TimePickerDialog(this,
                    Ui.dark(this) ? R.style.DialogDark : R.style.DialogLight, (view, h, m) -> {
                hourMin[0] = h; hourMin[1] = m;
                Ui.setIconText(timeBtn, Ui.I_CLOCK, Ui.timeLabel(this, h, m));
            }, hourMin[0], hourMin[1], true);
            // Dialog bukan Ui.dialog: pasang gaya kaca + spring titik sentuh
            // segar sendiri (tidak menimpa listener dialog lain).
            dlg.setOnShowListener(d -> {
                Ui.styleDialogWindow(dlg);
                Ui.styleDialogButtons(dlg);
            });
            dlg.show();
        });
        timeBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(timeBtn);
        String[] modeLabels = {t("Sekali", "Once"), t("Harian", "Daily"), t("Mingguan", "Weekly")};
        Button[] modeChips = new Button[3];
        LinearLayout modeRow = Ui.row(this);
        // Pilihan hari mingguan: 4 + 3 chip agar lebar sentuh tetap >=48dp
        // di layar 320dp (7 chip sebaris hanya ~36dp per chip).
        LinearLayout daysBox = Ui.col(this);
        daysBox.setVisibility(android.view.View.GONE);
        String[] dayShort = Store.en(this)
                ? new String[]{"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"}
                : new String[]{"Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min"};
        String[] dayFull = Store.en(this)
                ? new String[]{"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"}
                : new String[]{"Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu", "Minggu"};
        for (int r = 0; r < 2; r++) {
            LinearLayout dayRow = Ui.row(this);
            int from = r * 4, to = Math.min(7, from + 4);
            for (int d = from; d < to; d++) {
                final int day = d;
                Button chip = Ui.chipButton(this, dayShort[d], days[d]);
                chip.setTextSize(13);
                chip.setSingleLine(true);
                chip.setContentDescription(dayFull[d] + (days[d] ? t(", terpilih", ", selected") : ""));
                chip.setSelected(days[d]);
                chip.setOnClickListener(v -> {
                    days[day] = !days[day];
                    chip.setSelected(days[day]);
                    chip.setContentDescription(dayFull[day] + (days[day] ? t(", terpilih", ", selected") : ""));
                    styleToggleChip(chip, days[day]);
                    Ui.haptic(chip);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
                lp.setMargins(0, Ui.dp(this, 4), d < from + 3 ? Ui.dp(this, 8) : 0, Ui.dp(this, 4));
                dayRow.addView(chip, lp);
            }
            if (to - from < 4) { // spacer: chip baris kedua selebar baris pertama
                android.view.View spacer = new android.view.View(this);
                dayRow.addView(spacer, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
            }
            daysBox.addView(dayRow);
        }
        for (int m = 0; m < 3; m++) {
            final int mm = m;
            Button chip = Ui.chipButton(this, modeLabels[m], m == 0);
            chip.setTextSize(13);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setSelected(m == 0);
            chip.setContentDescription(modeLabels[m] + (m == 0 ? t(", terpilih", ", selected") : ""));
            chip.setOnClickListener(v -> {
                mode[0] = mm;
                for (int k = 0; k < 3; k++) {
                    modeChips[k].setSelected(k == mm);
                    modeChips[k].setContentDescription(modeLabels[k]
                            + (k == mm ? t(", terpilih", ", selected") : ""));
                    styleToggleChip(modeChips[k], k == mm);
                }
                daysBox.setVisibility(mm == 2 ? android.view.View.VISIBLE : android.view.View.GONE);
                Ui.haptic(chip);
            });
            modeChips[m] = chip;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
            lp.setMargins(0, Ui.dp(this, 4), m < 2 ? Ui.dp(this, 8) : 0, Ui.dp(this, 4));
            modeRow.addView(chip, lp);
        }
        card.addView(modeRow);
        card.addView(daysBox);
        if (!Scheduler.exactAllowed(this) && android.os.Build.VERSION.SDK_INT >= 31) {
            Button perm = Ui.button(this, t("Beri izin alarm tepat", "Grant exact-alarm permission"), false);
            perm.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            android.net.Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {}
            });
            perm.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.addView(perm);
        }
        Button save = Ui.button(this, t("Simpan jadwal", "Save schedule"), true);
        Ui.setIconText(save, Ui.I_CALENDAR, t("Simpan jadwal", "Save schedule"));
        save.setOnClickListener(v -> {
            String text = message.getText().toString().trim();
            if (text.isEmpty()) { toast(t("Tulis pesan dulu.", "Write a message first.")); return; }
            if (selected.isEmpty()) { toast(t("Pilih minimal satu akun.", "Choose at least one account.")); return; }
            if (mode[0] == 2) {
                boolean anyDay = false;
                for (boolean d : days) if (d) anyDay = true;
                if (!anyDay) { toast(t("Pilih minimal satu hari.", "Choose at least one day.")); return; }
            }
            try {
                JSONObject sch = new JSONObject();
                sch.put("id", "sch" + System.currentTimeMillis());
                sch.put("message", text);
                JSONArray arr = new JSONArray();
                List<Integer> targets = new ArrayList<>(selected);
                targets.sort(Integer::compareTo);
                for (int slot : targets) arr.put(slot);
                sch.put("targets", arr);
                sch.put("hour", hourMin[0]);
                sch.put("minute", hourMin[1]);
                sch.put("daily", mode[0] == 1);
                sch.put("weekly", mode[0] == 2);
                if (mode[0] == 2) {
                    JSONArray dayArr = new JSONArray();
                    for (boolean d : days) dayArr.put(d);
                    sch.put("days", dayArr);
                }
                sch.put("enabled", true);
                // A26: lampiran + tunggu balasan ikut jadwal, tidak hilang.
                if (!attachName.isEmpty()) sch.put("attach", attachName);
                if (wantReply) sch.put("wantReply", true);
                long at = Scheduler.scheduleBroadcast(this, sch);
                toast(t("Terjadwal: ", "Scheduled: ") + Features.formatStamp(at, Store.en(this)));
                recreate();
            } catch (Exception e) {
                toast(t("Gagal menjadwalkan: ", "Scheduling failed: ") + e.getMessage());
            }
        });
        save.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(save);
        JSONArray schedules = Store.schedules(this);
        for (int i = 0; i < schedules.length(); i++) {
            JSONObject sch = schedules.optJSONObject(i);
            if (sch == null) continue;
            LinearLayout r = Ui.row(this);
            String when = Ui.timeLabel(this, sch.optInt("hour"), sch.optInt("minute"))
                    + (sch.optBoolean("weekly", false) ? " · " + t("mingguan", "weekly") + " " + weeklyDaysLabel(sch)
                    : sch.optBoolean("daily", false) ? " · " + t("harian", "daily") : " · " + t("sekali", "once"));
            String msg = sch.optString("message", "");
            int nTargets = sch.optJSONArray("targets") == null ? 0 : sch.optJSONArray("targets").length();
            TextView label = Ui.muted(this, when + " · " + nTargets
                    + (nTargets == 1 ? t(" akun · ", " account · ") : t(" akun · ", " accounts · "))
                    + (sch.optString("attach", "").isEmpty() ? "" : t("lampiran · ", "attachment · "))
                    + (sch.optBoolean("wantReply", false) ? t("tunggu balasan · ", "wait for replies · ") : "")
                    + (msg.length() > 40 ? msg.substring(0, 40) + "…" : msg), 13);
            label.setMaxLines(2);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button cancel = Ui.button(this, t("Hapus jadwal", "Delete schedule"), false);
            String sid = sch.optString("id");
            cancel.setOnClickListener(v -> Ui.styleDestructive(Ui.dialog(this)
                    .setTitle(t("Hapus jadwal ini?", "Delete this schedule?"))
                    .setMessage(t("Jadwal ", "The ") + when + t(" untuk ", " schedule for ")
                            + Store.countLabel(this, nTargets, "akun", "account", "accounts")
                            + t(" dihapus dan tidak akan terkirim. Pesan dan akun tidak ikut terhapus.",
                                    " is deleted and will not be sent. The message and accounts are not deleted."))
                    .setPositiveButton(t("Hapus jadwal", "Delete schedule"),
                            (d, w) -> { Scheduler.cancelBroadcast(this, sid); recreate(); })
                    .setNegativeButton(t("Batal", "Cancel"), null).show()));
            r.addView(cancel);
            card.addView(r);
        }
        return card;
    }
    /** Chip toggle mode/hari: violet terisi saat aktif, kaca saat mati (gaya v1.4.1). */
    private void styleToggleChip(Button chip, boolean on) {
        android.graphics.drawable.GradientDrawable g =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        on ? new int[]{Ui.VIOLET, Ui.VIOLET_END}
                           : new int[]{Ui.dark(this) ? 0x24FFFFFF : Ui.GLOW,
                                       Ui.dark(this) ? 0x24FFFFFF : Ui.GLOW});
        g.setCornerRadius(Ui.dp(this, Ui.R_CHIP));
        if (!on) g.setStroke(Math.max(1, Ui.dp(this, 1)),
                Ui.dark(this) ? 0x33FFFFFF : Ui.HAIRLINE);
        chip.setBackground(g);
        chip.setTextColor(on ? android.graphics.Color.WHITE
                : (Ui.dark(this) ? android.graphics.Color.WHITE : Ui.VIOLET));
    }

    /** Label hari jadwal mingguan, mis. "Sen, Rab, Jum"; tanpa hari = fallback harian. */
    private String weeklyDaysLabel(JSONObject sch) {
        String[] dayShort = Store.en(this)
                ? new String[]{"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"}
                : new String[]{"Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min"};
        JSONArray arr = sch.optJSONArray("days");
        StringBuilder sb = new StringBuilder();
        if (arr != null) for (int i = 0; i < 7 && i < arr.length(); i++) {
            if (!arr.optBoolean(i, false)) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(dayShort[i]);
        }
        return sb.length() == 0 ? t("semua hari", "every day") : sb.toString();
    }

    // ---------- progres broadcast per akun ----------

    private android.view.View buildProgressCard() {
        progressCard = Ui.cardView(this);
        progressCard.addView(Ui.text(this, t("Progres broadcast", "Broadcast progress"), 16, true));
        progressSummary = Ui.muted(this, "", 14);
        progressSummary.setAccessibilityLiveRegion(
                android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        progressCard.addView(progressSummary);
        progressBar = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setMinHeight(Ui.dp(this, 12));
        progressBar.setContentDescription(t("Batang progres broadcast", "Broadcast progress bar"));
        progressCard.addView(progressBar);
        progressRows = Ui.col(this);
        progressCard.addView(progressRows);
        progressRetry = Ui.button(this, t("Coba lagi yang gagal saja", "Retry failed only"), false);
        progressRetry.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        progressRetry.setVisibility(android.view.View.GONE);
        progressRetry.setOnClickListener(v -> {
            if (lastProgress == null) return;
            retryFailed(lastProgress.optString("message", ""),
                    failedSlotsOfProgress(lastProgress),
                    lastProgress.optString("attach", ""),
                    lastProgress.optBoolean("wantReply", false),
                    uncertainSlotsOfProgress(lastProgress));
        });
        progressCard.addView(progressRetry);
        progressCard.setVisibility(android.view.View.GONE);
        return progressCard;
    }

    private void startProgressPolling() {
        if (progressCard == null || progressPolling) return;
        progressPolling = true;
        ui.post(progressTick);
    }

    /** Job broadcast baru dimulai dari layar ini: tandai pending + seed antre. */
    private void beginProgress(String jobId, String message, List<Integer> targets, JSONObject extra) {
        pendingJobId = jobId;
        pendingMessage = message;
        pendingTargets = new ArrayList<>(targets);
        JSONObject cur = Store.json(this, "bc_progress.json");
        // Seed per jobId selalu ditulis; berkas bersama hanya bila tidak ada
        // broadcast lain berjalan (progresnya tidak ditimpa).
        {
            boolean sharedFree = !"running".equals(cur.optString("state", ""));
            try {
                JSONObject seed = new JSONObject();
                seed.put("id", jobId); seed.put("mode", "broadcast"); seed.put("state", "queued");
                seed.put("message", message);
                if (extra != null && !extra.optString("attach", "").isEmpty())
                    seed.put("attach", extra.optString("attach"));
                if (extra != null && extra.optBoolean("wantReply", false)) seed.put("wantReply", true);
                seed.put("queuedAt", System.currentTimeMillis());
                JSONArray accounts = new JSONArray();
                for (int slot : targets) {
                    JSONObject a = new JSONObject();
                    a.put("slot", slot); a.put("name", Store.displayName(this, slot));
                    a.put("state", "queued"); a.put("detail", "");
                    a.put("at", System.currentTimeMillis());
                    accounts.put(a);
                }
                seed.put("total", accounts.length()); seed.put("ok", 0); seed.put("failed", 0);
                seed.put("accounts", accounts); seed.put("at", System.currentTimeMillis());
                if (sharedFree) Store.putJson(this, "bc_progress.json", seed);
                Store.putJson(this, "bc_progress_"
                        + jobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json", seed);
            } catch (Exception ignored) {}
        }
        refreshProgress();
        scrollToProgress();
    }

    private void scrollToProgress() {
        if (scrollView == null || progressCard == null) return;
        scrollView.post(() -> scrollView.smoothScrollTo(0, Math.max(0, progressCard.getTop() - Ui.dp(this, 8))));
    }

    /** Baca bc_progress.json dan perbarui kartu di tempat (draft/centang utuh). */
    private void refreshProgress() {
        if (progressCard == null) return;
        // A26: progres per jobId yang ditunggu layar ini, bukan berkas bersama.
        JSONObject p = pendingJobId.isEmpty() ? Store.json(this, "bc_progress.json")
                : Store.json(this, "bc_progress_"
                        + pendingJobId.replaceAll("[^A-Za-z0-9_-]", "_") + ".json");
        if (p.optJSONArray("accounts") == null)
            p = Store.json(this, "bc_progress.json");
        if (!pendingJobId.isEmpty() && !pendingJobId.equals(p.optString("id", ""))) {
            if ("running".equals(p.optString("state", ""))) {
                renderProgress(p); // broadcast lain berjalan; job kita mengantre
                return;
            }
            if (Store.jobQueued(this, pendingJobId)) {
                renderProgress(syntheticQueued());
                return;
            }
            pendingJobId = ""; // sudah selesai & tertimpa progres yang lebih baru
        }
        JSONArray accounts = p.optJSONArray("accounts");
        if (accounts == null || accounts.length() == 0) {
            progressCard.setVisibility(android.view.View.GONE);
            return;
        }
        renderProgress(p);
        if ("done".equals(p.optString("state", ""))
                && pendingJobId.equals(p.optString("id", ""))) pendingJobId = "";
    }

    private JSONObject syntheticQueued() {
        JSONObject p = new JSONObject();
        try {
            p.put("id", pendingJobId); p.put("mode", "broadcast"); p.put("state", "queued");
            p.put("message", pendingMessage);
            JSONArray accounts = new JSONArray();
            for (int slot : pendingTargets) {
                JSONObject a = new JSONObject();
                a.put("slot", slot); a.put("name", Store.displayName(this, slot));
                a.put("state", "queued"); a.put("detail", "");
                accounts.put(a);
            }
            p.put("accounts", accounts);
        } catch (Exception ignored) {}
        return p;
    }

    private String progressStateLabel(String state) {
        switch (state) {
            case "queued": return t("mengantre", "queued");
            case "sending": return t("mengirim", "sending");
            case "waiting": return t("menunggu balasan", "waiting for reply");
            case "done": return t("selesai", "done");
            case "failed": return t("gagal", "failed");
            case "skipped": return t("dilewati", "skipped");
            default: return state;
        }
    }
    private int progressStateColor(String state) {
        boolean dark = Ui.dark(this);
        switch (state) {
            case "done": return dark ? 0xFF7EE2A8 : 0xFF1B7A43;
            case "failed": return dark ? 0xFFFFB4AB : 0xFFB3261E;
            case "skipped": return dark ? 0xFFFBBF24 : 0xFF92400E;
            case "sending": case "waiting": return dark ? 0xFFC4B5FD : Ui.VIOLET;
            default: return Ui.muted(this);
        }
    }
    private String fmtDuration(long ms) {
        long s = Math.max(0, Math.round(ms / 1000.0));
        if (s < 60) return s + t(" dtk", " s");
        if (s < 3600) return (s / 60) + t(" mnt ", " min ") + (s % 60) + t(" dtk", " s");
        return (s / 3600) + t(" jam ", " h ") + ((s % 3600) / 60) + t(" mnt", " min");
    }

    private void renderProgress(JSONObject p) {
        lastProgress = p;
        JSONArray accounts = p.optJSONArray("accounts");
        if (accounts == null) accounts = new JSONArray();
        progressCard.setVisibility(android.view.View.VISIBLE);
        // Baris dibangun ulang hanya bila job/daftar akun berubah; selain itu
        // teks diperbarui di tempat agar tidak berkedip / menggeser scroll.
        StringBuilder key = new StringBuilder(p.optString("id", ""));
        for (int i = 0; i < accounts.length(); i++) {
            JSONObject a = accounts.optJSONObject(i);
            key.append(':').append(a == null ? -1 : a.optInt("slot", -1));
        }
        if (!key.toString().equals(progressShownKey)) {
            progressShownKey = key.toString();
            progressRows.removeAllViews();
            progressRowViews.clear();
            for (int i = 0; i < accounts.length(); i++) {
                JSONObject a = accounts.optJSONObject(i);
                if (a == null) continue;
                TextView row = Ui.text(this, "", 14, false);
                row.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                progressRows.addView(row);
                progressRowViews.put(i, row);
            }
        }
        int ok = 0, failed = 0, skipped = 0;
        for (int i = 0; i < accounts.length(); i++) {
            JSONObject a = accounts.optJSONObject(i);
            if (a == null) continue;
            String state = a.optString("state", "queued");
            if ("done".equals(state)) ok++;
            else if ("skipped".equals(state) || a.optBoolean("skipped", false)) skipped++;
            else if ("failed".equals(state)) failed++;
            TextView row = progressRowViews.get(i);
            if (row == null) continue;
            int aSlot = a.optInt("slot", 0);
            String name = aSlot > 0 ? Store.displayName(this, aSlot)
                    : Store.privacyMode(this) ? t("Akun tersamar", "Masked account")
                            : a.optString("name", "?");
            String label = progressStateLabel(state);
            String detail = a.optString("detail", "");
            boolean showDetail = !detail.isEmpty()
                    && ("failed".equals(state) || "skipped".equals(state)
                        || ("done".equals(state) && !detail.endsWith("-ok")));
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder();
            sb.append(name);
            sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    0, name.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(" — ");
            int labelStart = sb.length();
            sb.append(label);
            sb.setSpan(new android.text.style.ForegroundColorSpan(progressStateColor(state)),
                    labelStart, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                    labelStart, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (showDetail) {
                int detailStart = sb.length();
                sb.append(" · ").append(detail);
                sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.muted(this)),
                        detailStart, sb.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            row.setText(sb);
            row.setContentDescription(name + ", " + label + (showDetail ? ", " + detail : ""));
        }
        String state = p.optString("state", "");
        StringBuilder summary = new StringBuilder();
        if (progressBar != null) {
            int totalAcc = Math.max(1, accounts.length());
            progressBar.setProgress(Math.round(100f * (ok + failed + skipped) / totalAcc));
            progressBar.setContentDescription(t("Progres broadcast ", "Broadcast progress ")
                    + (ok + failed + skipped) + "/" + accounts.length());
        }
        if ("done".equals(state)) {
            summary.append(t("Selesai · ", "Finished · "))
                    .append(ok).append(t(" selesai · ", " done · "))
                    .append(skipped).append(t(" dilewati · ", " skipped · "))
                    .append(failed).append(t(" gagal", " failed"));
            long dur = p.optLong("durationMs", 0);
            if (dur > 0) summary.append(t(" · durasi ", " · took ")).append(fmtDuration(dur));
        } else if ("queued".equals(state)) {
            summary.append(t("Mengantre · ", "Queued · ")).append(accounts.length())
                    .append(accounts.length() == 1 ? t(" akun", " account") : t(" akun", " accounts"));
        } else {
            summary.append(t("Berjalan · ", "Running · "))
                    .append(ok + failed + skipped).append("/").append(accounts.length());
            if (skipped > 0) summary.append(" · ").append(skipped).append(t(" dilewati", " skipped"));
            if (failed > 0) summary.append(" · ").append(failed).append(t(" gagal", " failed"));
        }
        progressSummary.setText(summary.toString());
        List<Integer> retryable = "done".equals(state) ? failedSlotsOfProgress(p) : new ArrayList<>();
        if (!retryable.isEmpty() && !p.optString("message", "").isEmpty()) {
            String label = t("Coba lagi yang gagal saja (", "Retry failed only (")
                    + retryable.size() + ")";
            Ui.setIconText(progressRetry, Ui.I_RETRY, label);
            progressRetry.setVisibility(android.view.View.VISIBLE);
        } else progressRetry.setVisibility(android.view.View.GONE);
    }

    /** Slot gagal yang layak dicoba lagi: bukan dilewati ambang, masih tertaut. */
    private List<Integer> failedSlotsOf(JSONArray results) {
        List<Integer> out = new ArrayList<>();
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null || r.optBoolean("ok", false) || r.optBoolean("skipped", false)) continue;
            int slot = r.optInt("slot", -1);
            if (slot >= 1 && slot <= Store.SLOT_TOTAL && Store.slotUsed(this, slot)
                    && !out.contains(slot)) out.add(slot);
        }
        return out;
    }
    private List<Integer> failedSlotsOfProgress(JSONObject p) {
        List<Integer> out = new ArrayList<>();
        JSONArray accounts = p.optJSONArray("accounts");
        if (accounts == null) return out;
        for (int i = 0; i < accounts.length(); i++) {
            JSONObject a = accounts.optJSONObject(i);
            if (a == null || !"failed".equals(a.optString("state", ""))
                    || a.optBoolean("skipped", false)) continue;
            int slot = a.optInt("slot", -1);
            if (slot >= 1 && slot <= Store.SLOT_TOTAL && Store.slotUsed(this, slot)
                    && !out.contains(slot)) out.add(slot);
        }
        return out;
    }

    private List<Integer> uncertainSlotsOf(JSONArray results) {
        List<Integer> out = new ArrayList<>();
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r != null && r.optBoolean("uncertain", false)) out.add(r.optInt("slot", -1));
        }
        return out;
    }
    private List<Integer> uncertainSlotsOfProgress(JSONObject p) {
        // Progres per akun tidak membawa uncertain; riwayat job yang sama yang membawa.
        String jobId = p.optString("id", "");
        JSONArray history = Store.bcHistory(this);
        for (int i = history.length() - 1; i >= 0; i--) {
            JSONObject h = history.optJSONObject(i);
            if (h != null && jobId.equals(h.optString("jobId", "")))
                return uncertainSlotsOf(h.optJSONArray("results"));
        }
        return new ArrayList<>();
    }

    /** Kirim ulang pesan yang sama hanya ke akun gagal, lewat antrean Jobs. */
    private void retryFailed(String message, List<Integer> slots, String attach, boolean wr,
                             List<Integer> uncertainSlots) {
        List<Integer> targets = new ArrayList<>();
        for (int slot : slots)
            if (slot >= 1 && slot <= Store.SLOT_TOTAL && Store.slotUsed(this, slot)
                    && !targets.contains(slot)) targets.add(slot);
        if (message == null || message.trim().isEmpty()) {
            toast(t("Pesan broadcast terakhir tidak terbaca.", "The last broadcast message could not be read."));
            return;
        }
        if (targets.isEmpty()) {
            toast(t("Akun yang gagal sudah tidak tertaut.", "The failed accounts are no longer linked."));
            return;
        }
        targets.sort(Integer::compareTo);
        // A11: akun uncertain (mungkin sudah terkirim) wajib konfirmasi.
        List<Integer> uncertainHere = new ArrayList<>();
        if (uncertainSlots != null) for (int slot : uncertainSlots)
            if (targets.contains(slot)) uncertainHere.add(slot);
        if (!uncertainHere.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (int slot : uncertainHere) {
                if (names.length() > 0) names.append(", ");
                names.append(Store.displayName(this, slot));
            }
            Ui.dialog(this).setTitle(t("Sebagian pesan mungkin sudah terkirim",
                            "Some messages may already be sent"))
                    .setMessage(t("Pengiriman ke ", "Sending to ") + names
                            + t(" tidak terverifikasi. Mengirim ulang bisa membuat pesan dobel di akun itu.",
                                    " was not verified. Retrying may duplicate the message in those accounts."))
                    .setPositiveButton(t("Kirim ulang tetap", "Retry anyway"),
                            (d, w) -> retryFailedConfirmed(message, targets, attach, wr))
                    .setNegativeButton(t("Batal", "Cancel"), null).show();
            return;
        }
        retryFailedConfirmed(message, targets, attach, wr);
    }

    private void retryFailedConfirmed(String message, List<Integer> targets, String attach, boolean wr) {
        JSONObject extra = new JSONObject();
        try {
            if (attach != null && !attach.isEmpty()) {
                if (Attach.file(this, attach) != null) extra.put("attach", attach);
                else toast(t("Lampiran lama tidak ditemukan; dikirim tanpa gambar.",
                        "The old attachment was not found; sending without the image."));
            }
            if (wr) extra.put("wantReply", true);
        } catch (Exception ignored) {}
        String jobId = Jobs.start(this, "broadcast", message, targets, extra);
        if (jobId == null) { queueFull(); return; } // riwayat tetap, bisa dicoba lagi
        status.setText(Jobs.isQueued(this, jobId)
                ? t("Mengantre di belakang proses lain…", "Queued behind another process…")
                : t("Mengirim ulang ke akun yang gagal…", "Retrying the failed accounts…"));
        beginProgress(jobId, message, targets, extra);
        poll(jobId);
    }

    /** A26: polling status tanpa batas keras; berhenti hanya saat job selesai. */
    private void poll(String jobId) {
        pollJobId = jobId;
        if (pollSince == 0) pollSince = System.currentTimeMillis();
        if (pollTick != null) ui.removeCallbacks(pollTick);
        pollTick = new Runnable() {
            @Override public void run() {
                JSONObject st = Store.json(BroadcastActivity.this, "job_status.json");
                long secs = Math.max(0, (System.currentTimeMillis() - pollSince) / 1000);
                if (!jobId.equals(st.optString("id", ""))) {
                    if (Store.jobQueued(BroadcastActivity.this, jobId)) {
                        status.setText(t("Mengantre di belakang proses lain… ", "Queued behind another process… ")
                                + secs + t(" dtk", " s"));
                        ui.postDelayed(this, 2000);
                    } else {
                        // Job sudah selesai dan status tertimpa job lain.
                        pollJobId = ""; pollSince = 0; pollTick = null;
                        refreshProgress();
                    }
                    return;
                }
                StringBuilder sb = new StringBuilder();
                sb.append(st.optInt("done")).append("/").append(st.optInt("total"));
                if (!st.optString("current", "").isEmpty()) sb.append(" · ").append(st.optString("current"));
                sb.append(" · ").append(secs).append(t(" dtk", " s")).append("\n");
                JSONArray results = st.optJSONArray("results");
                if (results != null) for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r != null) sb.append(r.optBoolean("skipped", false)
                                    ? t("Dilewati · ", "Skipped · ")
                                    : r.optBoolean("ok", false) ? t("Berhasil · ", "Succeeded · ")
                                    : t("Gagal · ", "Failed · "))
                            .append(r.optInt("slot", 0) > 0
                                    ? Store.displayName(BroadcastActivity.this, r.optInt("slot", 0))
                                    : Store.privacyMode(BroadcastActivity.this)
                                            ? t("Akun tersamar", "Masked account")
                                            : r.optString("name"))
                            .append(" — ").append(r.optString("detail")).append("\n");
                }
                status.setText(sb.toString().trim());
                if ("done".equals(st.optString("state", ""))) {
                    pollJobId = ""; pollSince = 0; pollTick = null;
                    refreshProgress();
                } else ui.postDelayed(this, 2000);
            }
        };
        ui.postDelayed(pollTick, 1500);
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
