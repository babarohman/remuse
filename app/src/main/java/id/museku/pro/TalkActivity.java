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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.net.Uri;
import android.text.InputType;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import android.content.ClipData;
import android.content.ClipboardManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Ruangan Muse Talk lokal. */
public class TalkActivity extends Activity {
    private LinearLayout messages;
    private ScrollView scroll;
    private String roomId = "room1";
    private String searchQuery = "";
    private Button sendBtn;
    private boolean waiting = false;
    private EditText composeInput;
    private String attachName = "";
    private TextView attachLabel;
    private boolean starOnly = false;
    private boolean showArchived = false;
    private HorizontalScrollView mentionBar;
    private LinearLayout mentionRow;
    private List<String[]> mentionCandidates; // {nama, "akun"|"grup"}; snapshot sesi ini
    // Balasan sementara di memori UI saja (tidak pernah ditulis ke riwayat):
    // slot -> teks parsial terakhir yang terlihat polling job_status.
    private final Map<Integer, String> partialReplies = new HashMap<>();
    private String partialJobId = "";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout inner;
    private android.view.View roomBarView;
    private TextView infoText;
    private TextView waitLabel;
    private TextView quoteBar; // v1.12.0 balas kutipan lokal
    private String quoteFrom = "", quoteText = "";
    private boolean pinPending = false;
    private int visibleCount = 50; // A31 paginasi
    private boolean scrollToBottom = true;
    private String waitingJobId = "";
    private long waitingSince = 0;
    private Runnable pollTick;
    private Runnable searchDebounce;
    private String t(String id, String en) { return Store.t(this, id, en); }

    /** Titik sentuh segar untuk spring dialog (bukan titik basi). */
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            Ui.lastTouchX = e.getRawX(); Ui.lastTouchY = e.getRawY();
        }
        return super.dispatchTouchEvent(e);
    }
    /** Antrean job penuh: beri tahu jujur; draft/lampiran tidak disentuh. */
    private void queueFull() {
        String msg = t("Antrean proses penuh (", "Process queue is full (")
                + Store.JOB_QUEUE_MAX
                + t("). Tunggu proses berjalan selesai, lalu kirim lagi. Draft tetap tersimpan.",
                        "). Wait for running processes to finish, then send again. The draft is kept.");
        toast(msg);
        if (waitLabel != null) waitLabel.announceForAccessibility(msg);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Dibuka dari luar aplikasi: PIN dulu sebelum isi ruangan dibangun.
        pinPending = true;
        if (!PinGate.guard(this, getIntent() != null && getIntent().getBooleanExtra("from_app", false),
                this::recreate, this::finish)) return;
        pinPending = false;
        // A8: ruangan dari saved-state menang atas intent lama (recreate).
        if (saved != null && saved.getString("room") != null) roomId = saved.getString("room");
        else if (getIntent() != null && getIntent().getStringExtra("room") != null)
            roomId = getIntent().getStringExtra("room");
        loadUiState();
        // Dibuka langsung ke ruangan arsip (mis. dari pencarian): tampilkan
        // bagian Arsip agar chip ruangan aktif terlihat.
        JSONObject opened = roomObject(roomId);
        if (opened != null && opened.optBoolean("archived", false)) showArchived = true;
        LinearLayout root = Ui.col(this);
        Ui.applyWallpaper(this, root);
        root.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        Ui.applyInsetsIme(root);
        inner = Ui.centeredColumn(this);
        root.addView(inner);
        // Header turunan ringkas: kembali + judul 17 + info (chrome Talk ringkas).
        LinearLayout header = Ui.row(this);
        header.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 16), 0);
        Button back = Ui.iconButton(this, Ui.I_CHEVRON, t("Kembali", "Back"), false);
        back.setRotation(180f);
        back.setOnClickListener(v -> finish());
        header.addView(back);
        TextView title = Ui.text(this, "Muse Talk", 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button info = Ui.iconButton(this, Ui.I_COMMENTS, t("Tentang ruangan ini", "About this room"), false);
        info.setOnClickListener(v -> infoText.setVisibility(
                infoText.getVisibility() == android.view.View.VISIBLE
                        ? android.view.View.GONE : android.view.View.VISIBLE));
        header.addView(info);
        // Hapus riwayat (v1.10.2) di header, bukan baris alat: di 320dp
        // kolom cari tinggal 64dp bila ikon keempat ditambah di sana;
        // judul header tetap muat (~128dp di 320dp).
        Button clearHistory = Ui.iconButton(this, Ui.I_TRASH,
                t("Hapus riwayat Talk", "Delete Talk history"), false);
        clearHistory.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Hapus riwayat Talk", "Delete Talk history"))
                .setItems(new String[]{
                        t("Hapus riwayat ruangan ini", "Delete this room's history"),
                        t("Hapus semua riwayat Talk", "Delete all Talk history")},
                        (d, which) -> {
                            if (which == 0)
                                confirmClearRoom(roomId, Store.talkRoomName(this, roomId));
                            else confirmClearAll();
                        }).show());
        header.addView(clearHistory);
        // v1.12.0 ruangan Muse Talk Bridge (Supabase pengguna sendiri).
        Button bridgeBtn = Ui.iconButton(this, Ui.I_GLOBE,
                t("Ruangan Muse Talk Bridge", "Muse Talk Bridge room"), false);
        bridgeBtn.setOnClickListener(v -> {
            Intent intent = new Intent(this, BridgeActivity.class);
            intent.putExtra("from_app", true);
            startActivity(intent);
        });
        header.addView(bridgeBtn);
        inner.addView(header);
        // B2: polling halaman vs pemungutan suara dibedakan istilahnya.
        infoText = Ui.muted(this, t("Chat dengan semua akun Muse dalam satu ruangan. Sebut @NamaAkun untuk akun tertentu; tanpa sebutan, semua akun tertaut menjawab. Balasan dibaca berkala dari halaman akun, jadi tidak langsung muncul.",
                "Chat with all Muse accounts in one room. Mention @AccountName for a specific account; without a mention, all linked accounts reply. Replies are read from the account page at intervals, so they do not appear instantly."), 13);
        infoText.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        infoText.setVisibility(android.view.View.GONE);
        inner.addView(infoText);
        android.view.View privacyBanner = Ui.privacyBanner(this, v -> {
            Store.setPrivacyMode(this, false);
            WidgetProvider.refresh(this);
            toast(t("Mode privasi mati: nama & foto akun tampil lagi.",
                    "Privacy mode off: account names & photos are visible again."));
            recreate();
        });
        if (privacyBanner != null) inner.addView(privacyBanner);
        roomBarView = roomBar();
        inner.addView(roomBarView);

        scroll = new ScrollView(this);
        messages = Ui.col(this);
        // v1.10.1: ruang napas atas 16dp (token spacing) agar bubble
        // teratas tidak menempel/ketutup bilah pencarian di atasnya.
        messages.setPadding(0, Ui.dp(this, 16), 0, Ui.dp(this, 16));
        scroll.setFillViewport(true);
        scroll.addView(messages);
        inner.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Composer dua baris agar kolom tulis tidak terjepit tombol di HP sempit:
        // baris alat (prompt/dikte/gambar/polling), lalu kolom tulis + Kirim.
        LinearLayout compose = Ui.col(this);
        compose.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 12));
        LinearLayout toolRow = Ui.row(this);
        compose.addView(toolRow);
        // Baris chip saran @NamaAkun/@Grup: tepat di atas kolom tulis, di dalam
        // composer yang sama, jadi ikut naik bersama keyboard (applyInsetsIme
        // di root) dan tidak pernah tertutup IME. Sembunyi sampai relevan.
        mentionBar = new HorizontalScrollView(this);
        mentionBar.setHorizontalScrollBarEnabled(false);
        mentionRow = Ui.row(this);
        mentionBar.addView(mentionRow);
        mentionBar.setVisibility(android.view.View.GONE);
        LinearLayout.LayoutParams mentionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mentionLp.setMargins(0, Ui.dp(this, 8), 0, 0);
        compose.addView(mentionBar, mentionLp);
        LinearLayout inputRow = Ui.row(this);
        LinearLayout.LayoutParams inputRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputRowLp.setMargins(0, Ui.dp(this, 8), 0, 0);
        inputRow.setLayoutParams(inputRowLp);
        compose.addView(inputRow);
        // onSelectionChanged: saran @ juga muncul saat kursor diketuk masuk ke
        // kata @… yang sudah ada, bukan hanya saat mengetik.
        EditText input = new EditText(this) {
            @Override protected void onSelectionChanged(int selStart, int selEnd) {
                super.onSelectionChanged(selStart, selEnd);
                if (mentionBar != null) updateMentionSuggestions(this);
            }
        };
        composeInput = input;
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                updateMentionSuggestions(input);
                Store.write(TalkActivity.this, "talk_draft_" + roomId + ".txt", e.toString());
                refreshSend();
            }
        });
        input.setHint(t("Tulis pesan… (@NamaAkun)", "Message… (@AccountName)"));
        input.setContentDescription(t("Kolom pesan", "Message field"));
        String savedDraft = Store.read(this, "talk_draft_" + roomId + ".txt", "");
        if (!savedDraft.isEmpty()) input.setText(savedDraft);
        Ui.input(input);
        input.setSingleLine(false);
        input.setMinLines(1);
        input.setMaxLines(5);
        input.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        inputRow.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button promptsBtn = Ui.iconButton(this, Ui.I_FILE, t("Pustaka prompt", "Prompt library"), false);
        promptsBtn.setOnClickListener(v -> PromptLibrary.show(this, text -> {
            input.setText(text);
            input.setSelection(input.getText().length());
            input.requestFocus();
        }));
        LinearLayout.LayoutParams promptsBtnLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        promptsBtnLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        toolRow.addView(promptsBtn, promptsBtnLp);
        Button micBtn = Ui.iconButton(this, Ui.I_PEN, t("Dikte suara", "Voice dictation"), false);
        micBtn.setOnClickListener(v -> dictate());
        LinearLayout.LayoutParams micBtnLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        micBtnLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        toolRow.addView(micBtn, micBtnLp);
        Button imgBtn = Ui.iconButton(this, Ui.I_IMAGE, t("Lampirkan gambar", "Attach image"), false);
        imgBtn.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.setType("image/*");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(pick,
                    t("Pilih gambar", "Choose image")), 82);
        });
        LinearLayout.LayoutParams imgBtnLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        imgBtnLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        toolRow.addView(imgBtn, imgBtnLp);
        Button poll = Ui.iconButton(this, Ui.I_CHART, t("Buat pemungutan suara", "Create poll"), false);
        poll.setOnClickListener(v -> pollDialog());
        LinearLayout.LayoutParams pollLp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        pollLp.setMargins(0, 0, Ui.dp(this, 8), 0);
        toolRow.addView(poll, pollLp);
        Button send = Ui.button(this, t("Kirim", "Send"), true);
        sendBtn = send;
        Ui.setIconText(send, Ui.I_SEND, t("Kirim", "Send"));
        send.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            MentionResult mr = parseMentions(text);
            if (!mr.unknown.isEmpty()) {
                // A9: mention tak dikenal tidak jatuh ke semua akun diam-diam.
                Ui.dialog(this).setTitle(t("Sebutan tidak dikenal", "Unknown mention"))
                        .setMessage(t("Tidak ada akun/grup bernama ", "No account/group named ")
                                + mr.unknown + t(". Periksa ejaannya, atau kirim ke semua akun tertaut?",
                                        ". Check the spelling, or send to all linked accounts?"))
                        .setPositiveButton(t("Kirim ke semua akun", "Send to all accounts"),
                                (d, w) -> doSend(text, mr.allUsed))
                        .setNegativeButton(t("Batal", "Cancel"), null).show();
                return;
            }
            if (mr.targets.isEmpty()) {
                toast(t("Belum ada akun tertaut", "No linked accounts yet"));
                return;
            }
            doSend(text, mr.targets);
        });
        inputRow.addView(send);
        quoteBar = Ui.muted(this, "", 13);
        quoteBar.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));
        quoteBar.setMinHeight(Ui.dp(this, 48));
        quoteBar.setVisibility(android.view.View.GONE);
        quoteBar.setFocusable(true);
        Ui.roleButton(quoteBar);
        quoteBar.setOnClickListener(v -> clearQuote());
        inner.addView(quoteBar);
        attachLabel = Ui.muted(this, "", 12);
        attachLabel.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        attachLabel.setMinHeight(Ui.dp(this, 48)); // target sentuh lepas lampiran
        attachLabel.setVisibility(android.view.View.GONE);
        attachLabel.setFocusable(true);
        Ui.roleButton(attachLabel);
        inner.addView(attachLabel);
        if (!attachName.isEmpty()) showAttachLabel();
        waitLabel = Ui.muted(this, "", 13);
        waitLabel.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        waitLabel.setMinHeight(Ui.dp(this, 48));
        waitLabel.setVisibility(android.view.View.GONE);
        waitLabel.setFocusable(true);
        Ui.roleButton(waitLabel);
        waitLabel.setAccessibilityLiveRegion(
                android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        waitLabel.setOnClickListener(v -> stopWaiting());
        inner.addView(waitLabel);
        inner.addView(compose);
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
        refreshSend();
        renderMessages();
        // A26: polling job yang masih jalan dilanjutkan sesudah recreate.
        if (!waitingJobId.isEmpty()) {
            JSONObject st = Store.json(this, "job_status.json");
            if (waitingJobId.equals(st.optString("id", ""))
                    && "running".equals(st.optString("state", ""))
                    || Store.jobQueued(this, waitingJobId)) {
                setWaiting(true);
                pollReplies(waitingJobId);
            } else { waitingJobId = ""; saveUiState(); }
        }
    }

    private void doSend(String text, List<Integer> targets) {
        if (targets.isEmpty()) { toast(t("Belum ada akun tertaut", "No linked accounts yet")); return; }
        JSONObject extra = new JSONObject();
        try {
            extra.put("room", roomId);
            if (!attachName.isEmpty()) extra.put("attach", attachName);
        } catch (Exception ignored) {}
        // Antrean penuh (null): jangan catat pesan/draft dibersihkan —
        // pesan belum terkirim dan draft harus tetap bisa dikirim ulang.
        String jobText = quoteText.isEmpty() ? text
                : "[Membalas " + quoteFrom + ": \"" + quoteText + "\"] " + text;
        String jobId = Jobs.start(this, "talk", jobText, targets, extra);
        if (jobId == null) { queueFull(); return; }
        try {
            JSONObject msg = new JSONObject();
            msg.put("from", t("Kamu", "You")); msg.put("slot", 0);
            msg.put("text", text); msg.put("at", System.currentTimeMillis());
            if (!quoteText.isEmpty()) {
                msg.put("quoteFrom", quoteFrom);
                msg.put("quoteText", quoteText);
            }
            Store.talkAppend(this, roomId, msg);
        } catch (Exception ignored) {}
        clearQuote();
        if (composeInput != null) composeInput.setText("");
        Store.write(this, "talk_draft_" + roomId + ".txt", "");
        scrollToBottom = true;
        renderMessages();
        attachName = "";
        saveUiState();
        if (attachLabel != null) attachLabel.setVisibility(android.view.View.GONE);
        waitingJobId = jobId;
        waitingSince = System.currentTimeMillis();
        saveUiState();
        setWaiting(true);
        toast(Jobs.isQueued(this, jobId)
                ? t("Mengantre di belakang proses lain…", "Queued behind another process…")
                : t("Menunggu balasan ", "Waiting for replies from ") + targets.size()
                        + (targets.size() == 1 ? t(" akun…", " account…") : t(" akun…", " accounts…")));
        pollReplies(jobId);
    }

    private void showAttachLabel() {
        if (attachLabel == null) return;
        attachLabel.setText(t("Lampiran: ", "Attachment: ") + attachName
                + t(" — terkirim bersama pesan berikutnya. Ketuk untuk melepas.",
                        " — sent with the next message. Tap to remove."));
        attachLabel.setContentDescription(attachLabel.getText()
                + t(". Ketuk untuk melepas lampiran.", ". Tap to remove the attachment."));
        attachLabel.setVisibility(android.view.View.VISIBLE);
        attachLabel.setOnClickListener(v -> {
            attachName = "";
            saveUiState();
            attachLabel.setVisibility(android.view.View.GONE);
        });
    }

    // A8: keadaan UI ruangan awet (search/bintang/lampiran/job ditunggu).
    private void loadUiState() {
        JSONObject o = Store.json(this, "talk_ui_" + roomId + ".json");
        searchQuery = o.optString("search", "");
        starOnly = o.optBoolean("star", false);
        attachName = o.optString("attach", "");
        waitingJobId = o.optString("waitingJob", "");
        waitingSince = o.optLong("waitingSince", 0);
    }
    private void saveUiState() {
        try {
            JSONObject o = new JSONObject();
            o.put("search", searchQuery);
            o.put("star", starOnly);
            o.put("attach", attachName);
            o.put("waitingJob", waitingJobId);
            o.put("waitingSince", waitingSince);
            Store.putJson(this, "talk_ui_" + roomId + ".json", o);
        } catch (Exception ignored) {}
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("room", roomId);
        saveUiState();
    }
    @Override protected void onResume() {
        super.onResume();
        // A3: gerbang PIN tiap kembali ke layar ini (kunci otomatis).
        if (!pinPending) {
            pinPending = true;
            if (PinGate.guardOnResume(this, () -> pinPending = false,
                    () -> { pinPending = false; finish(); })) pinPending = false;
        }
        if (!waitingJobId.isEmpty() && pollTick == null) pollReplies(waitingJobId);
    }
    /** Ganti ruangan tanpa recreate: draft/search/bintang/lampiran tetap (A8). */
    private void switchRoom(String rid) {
        saveUiState();
        roomId = rid;
        // Membuka ruangan arsip: bagian Arsip ditampilkan agar chip ruangan
        // aktif terlihat, dan ruangan arsip tetap ruangan aktif (tidak
        // memantul ke ruangan terlihat pertama di roomBar).
        JSONObject target = roomObject(rid);
        if (target != null && target.optBoolean("archived", false)) showArchived = true;
        visibleCount = 50;
        scrollToBottom = true;
        loadUiState();
        mentionCandidates = null;
        if (composeInput != null)
            composeInput.setText(Store.read(this, "talk_draft_" + roomId + ".txt", ""));
        if (attachName.isEmpty()) {
            if (attachLabel != null) attachLabel.setVisibility(android.view.View.GONE);
        } else showAttachLabel();
        int idx = inner.indexOfChild(roomBarView);
        inner.removeView(roomBarView);
        roomBarView = roomBar();
        inner.addView(roomBarView, idx);
        refreshSend();
        renderMessages();
    }

    static final class MentionResult {
        final List<Integer> targets = new ArrayList<>();
        final List<Integer> allUsed = new ArrayList<>();
        String unknown = "";
    }

    /**
     * A9: mention dengan batas kata. @akun10 hanya slot 10, @Budiman tidak
     * menarget Budi, nama duplikat dibedakan @Nama#slot. Mention tak dikenal
     * dilaporkan (unknown), tidak jatuh ke semua akun.
     */
    private MentionResult parseMentions(String text) {
        MentionResult out = new MentionResult();
        Map<String, List<Integer>> byName = new LinkedHashMap<>();
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(this, slot)) continue;
            out.allUsed.add(slot);
            // Mode privasi: hanya @NamaTersamar yang menarget; nama asli
            // tidak dicocokkan agar sebutan tidak membocorkan akun mana.
            String name = Store.displayName(this, slot).trim().toLowerCase(Locale.ROOT);
            if (!name.isEmpty())
                byName.computeIfAbsent(name, k -> new ArrayList<>()).add(slot);
        }
        Map<String, List<Integer>> groupsByName = new LinkedHashMap<>();
        JSONArray groups = Store.groups(this);
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            String gname = g.optString("name", "").trim().toLowerCase(Locale.ROOT);
            if (!gname.isEmpty())
                groupsByName.put(gname, Store.groupMembers(this, g.optString("id")));
        }
        // Nama terpanjang dulu agar "Budi Santoso" menang atas "Budi".
        List<String> names = new ArrayList<>();
        names.addAll(byName.keySet());
        names.addAll(groupsByName.keySet());
        names.sort((a, b) -> Integer.compare(b.length(), a.length()));
        String lower = text.toLowerCase(Locale.ROOT);
        boolean anyMention = false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '@') continue;
            if (i > 0 && (Character.isLetterOrDigit(text.charAt(i - 1))
                    || text.charAt(i - 1) == '_')) continue; // surel dsb.
            String rest = lower.substring(i + 1);
            boolean matched = false;
            // @akunN / @accN dengan batas kata persis.
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^(?:akun|acc)(\\d+)(#\\d+)?(?![\\p{L}\\p{N}_])").matcher(rest);
            if (m.find()) {
                int slot = Integer.parseInt(m.group(1));
                anyMention = true;
                matched = true;
                if (out.allUsed.contains(slot)) {
                    if (!out.targets.contains(slot)) out.targets.add(slot);
                } else if (out.unknown.isEmpty()) out.unknown = "@" + m.group(0);
                i += m.group(0).length();
                continue;
            }
            for (String name : names) {
                if (name.isEmpty() || !rest.startsWith(name)) continue;
                int after = name.length();
                Integer slotPin = null;
                if (after < rest.length() && rest.charAt(after) == '#') {
                    java.util.regex.Matcher sm = java.util.regex.Pattern
                            .compile("^#(\\d+)(?![\\p{L}\\p{N}_])")
                            .matcher(rest.substring(after));
                    if (!sm.find()) continue;
                    slotPin = Integer.parseInt(sm.group(1));
                    after += sm.group(0).length();
                } else if (after < rest.length()
                        && (Character.isLetterOrDigit(rest.charAt(after))
                            || rest.charAt(after) == '_')) {
                    continue; // @Budiman bukan @Budi
                }
                anyMention = true;
                matched = true;
                List<Integer> slots = byName.get(name);
                if (slots != null) {
                    if (slotPin != null) {
                        if (slots.contains(slotPin)) {
                            if (!out.targets.contains(slotPin)) out.targets.add(slotPin);
                        } else if (out.unknown.isEmpty())
                            out.unknown = "@" + name + "#" + slotPin;
                    } else if (slots.size() == 1) {
                        if (!out.targets.contains(slots.get(0))) out.targets.add(slots.get(0));
                    } else if (out.unknown.isEmpty()) {
                        // Duplikat tanpa #slot: minta dibedakan, jangan tebak.
                        out.unknown = "@" + name + t(" (ada ", " (") + slots.size()
                                + t(" akun bernama sama; pakai @", " accounts share this name; use @")
                                + name + t("#nomor akun)", "#account number)");
                    }
                } else {
                    for (int member : groupsByName.getOrDefault(name, new ArrayList<>()))
                        if (out.allUsed.contains(member) && !out.targets.contains(member))
                            out.targets.add(member);
                }
                i += after;
                break;
            }
            if (!matched) {
                java.util.regex.Matcher um = java.util.regex.Pattern
                        .compile("^[\\p{L}\\p{N}_][\\p{L}\\p{N}_.-]*").matcher(rest);
                if (um.find() && um.group(0).length() >= 2) {
                    anyMention = true;
                    if (out.unknown.isEmpty()) out.unknown = "@" + um.group(0);
                    i += um.group(0).length();
                }
            }
        }
        if (!anyMention) out.targets.addAll(out.allUsed);
        return out;
    }

    // --- autocomplete @NamaAkun/@Grup di composer ---
    private List<String[]> mentionCandidates() {
        if (mentionCandidates != null) return mentionCandidates;
        // {label tampil, jenis, teks sisip}
        List<String[]> out = new ArrayList<>();
        Map<String, Integer> nameCount = new HashMap<>();
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(this, slot)) continue;
            String name = Store.displayName(this, slot).trim();
            if (!name.isEmpty())
                nameCount.merge(name.toLowerCase(Locale.ROOT), 1, Integer::sum);
        }
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(this, slot)) continue;
            // displayName: nama asli saat privasi mati, tersamar saat aktif.
            String name = Store.displayName(this, slot).trim();
            if (name.isEmpty()) continue;
            boolean dup = nameCount.getOrDefault(name.toLowerCase(Locale.ROOT), 0) > 1;
            out.add(new String[]{dup ? name + "#" + slot : name, "akun",
                    dup ? name + "#" + slot : name, String.valueOf(slot)});
        }
        JSONArray groups = Store.groups(this);
        for (int i = 0; i < groups.length(); i++) {
            JSONObject g = groups.optJSONObject(i);
            if (g == null) continue;
            String name = g.optString("name", "").trim();
            if (!name.isEmpty()) out.add(new String[]{name, "grup", name, "0"});
        }
        mentionCandidates = out;
        return out;
    }

    /** Indeks '@' kata yang sedang diketik sebelum kursor, atau -1 bila tidak relevan. */
    private int mentionStart(EditText input) {
        int cursor = input.getSelectionStart();
        if (cursor < 0 || cursor != input.getSelectionEnd()) return -1;
        CharSequence text = input.getText();
        int i = cursor - 1;
        while (i >= 0) {
            char ch = text.charAt(i);
            if (ch == '@') {
                // '@' harus di awal teks atau sesudah spasi/baris baru,
                // agar alamat surel dsb. tidak memicu saran.
                return (i == 0 || Character.isWhitespace(text.charAt(i - 1))) ? i : -1;
            }
            if (Character.isWhitespace(ch)) return -1;
            i--;
        }
        return -1;
    }

    private void updateMentionSuggestions(EditText input) {
        if (mentionBar == null || mentionRow == null) return;
        int at = mentionStart(input);
        if (at < 0) { mentionBar.setVisibility(android.view.View.GONE); return; }
        int cursor = input.getSelectionStart();
        String query = Features.mentionQuery(input.getText().toString(), cursor);
        if (query == null) { mentionBar.setVisibility(android.view.View.GONE); return; }
        List<String> labels = new ArrayList<>();
        for (String[] cand : mentionCandidates()) labels.add(cand[0]);
        List<String> hits = Features.mentionSuggestions(query, labels);
        // Awalan cocok dulu, maks 10 chip.
        hits.sort((a, b) -> Boolean.compare(
                !a.toLowerCase(Locale.ROOT).startsWith(query.toLowerCase(Locale.ROOT)),
                !b.toLowerCase(Locale.ROOT).startsWith(query.toLowerCase(Locale.ROOT))));
        if (hits.size() > 10) hits = hits.subList(0, 10);
        if (hits.isEmpty()) { mentionBar.setVisibility(android.view.View.GONE); return; }
        mentionRow.removeAllViews();
        for (String label : hits) {
            String[] cand = null;
            for (String[] c : mentionCandidates()) if (c[0].equals(label)) { cand = c; break; }
            if (cand == null) continue;
            boolean group = "grup".equals(cand[1]);
            int candSlot = 0;
            try { candSlot = Integer.parseInt(cand.length > 3 ? cand[3] : "0"); }
            catch (Exception ignored) {}
            String quota = group || candSlot <= 0 ? "" : Ui.quotaLabel(this, candSlot);
            Button chip = Ui.chipButton(this, "@" + cand[0]
                    + (quota.isEmpty() ? "" : " · " + quota), group);
            chip.setFocusable(false);
            chip.setSingleLine(true);
            chip.setEllipsize(android.text.TextUtils.TruncateAt.END);
            chip.setMaxWidth(Ui.dp(this, quota.isEmpty() ? 220 : 300));
            chip.setContentDescription(t("Sebut @", "Mention @") + cand[0]
                    + (group ? t(" (grup)", " (group)") : "")
                    + (quota.isEmpty() ? "" : ", " + quota));
            if (Build.VERSION.SDK_INT >= 26) chip.setTooltipText(chip.getContentDescription());
            final String insert = cand[2];
            chip.setOnClickListener(v -> applyMention(input, insert));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
            lp.setMargins(0, 0, Ui.dp(this, 8), 0);
            mentionRow.addView(chip, lp);
        }
        mentionBar.setVisibility(android.view.View.VISIBLE);
        mentionBar.scrollTo(0, 0);
    }

    private void applyMention(EditText input, String name) {
        int at = mentionStart(input);
        if (at < 0) return;
        int cursor = input.getSelectionStart();
        String insert = "@" + name + " ";
        input.getText().replace(at, cursor, insert);
        input.requestFocus();
        input.setSelection(at + insert.length());
        // Penggantian di atas memicu watcher: kata kini berakhir spasi,
        // jadi baris saran sembunyi sendiri; pastikan juga di sini.
        mentionBar.setVisibility(android.view.View.GONE);
    }

    private void setWaiting(boolean w) {
        waiting = w;
        if (waitLabel != null && !w) waitLabel.setVisibility(android.view.View.GONE);
        refreshSend();
    }
    /** Kirim nonaktif tampak beda: pudar + label menunggu, bukan violet penuh. */
    private void refreshSend() {
        if (sendBtn == null) return;
        boolean empty = composeInput == null
                || composeInput.getText().toString().trim().isEmpty();
        boolean enabled = !waiting && !empty;
        sendBtn.setEnabled(enabled);
        sendBtn.setAlpha(enabled ? 1f : 0.45f);
        Ui.setIconText(sendBtn, waiting ? Ui.I_CLOCK : Ui.I_SEND,
                waiting ? t("Menunggu…", "Waiting…") : t("Kirim", "Send"));
        sendBtn.setContentDescription(waiting
                ? t("Menunggu balasan, tombol kirim nonaktif", "Waiting for replies, send disabled")
                : empty ? t("Kirim, tulis pesan dulu", "Send, write a message first")
                : t("Kirim pesan", "Send message"));
    }
    private void stopWaiting() {
        // Berhenti menunggu di layar saja; job tetap jalan di latar.
        if (pollTick != null) ui.removeCallbacks(pollTick);
        pollTick = null;
        waitingJobId = "";
        saveUiState();
        setWaiting(false);
        toast(t("Berhenti menunggu di layar; balasan tetap masuk ke ruangan.",
                "Stopped waiting on screen; replies still arrive in the room."));
    }

    private android.view.View roomBar() {
        LinearLayout wrap = Ui.col(this);
        wrap.setPadding(Ui.dp(this, 16), Ui.dp(this, 2), Ui.dp(this, 16), Ui.dp(this, 2));
        JSONArray rooms = Store.talkRooms(this);
        // Urutan: ruangan disematkan dulu, lalu sisanya; arsip sembunyi dari
        // daftar utama (bagian Arsip di bawah). Urutan asli stabil di tiap kelompok.
        java.util.List<JSONObject> pinned = new ArrayList<>(), normal = new ArrayList<>(),
                archived = new ArrayList<>();
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r == null) continue;
            if (r.optBoolean("archived", false)) archived.add(r);
            else if (r.optBoolean("pinned", false)) pinned.add(r);
            else normal.add(r);
        }
        java.util.List<JSONObject> visible = new ArrayList<>(pinned);
        visible.addAll(normal);
        boolean roomValid = false;
        for (JSONObject r : visible) if (roomId.equals(r.optString("id"))) roomValid = true;
        // Ruangan arsip yang dibuka eksplisit tetap valid (A10): jangan
        // ganti roomId ke ruangan terlihat pertama.
        for (JSONObject r : archived) if (roomId.equals(r.optString("id"))) roomValid = true;
        if (!roomValid && !visible.isEmpty()) roomId = visible.get(0).optString("id", "room1");
        // Chip ruangan satu baris geser: chrome ringkas, tidak makan tinggi.
        HorizontalScrollView roomScroll = new HorizontalScrollView(this);
        roomScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(this);
        for (JSONObject r : visible) {
            String rid = r.optString("id");
            String rname = r.optString("name", rid);
            boolean isPinned = r.optBoolean("pinned", false);
            Button b = Ui.chipButton(this, rname, rid.equals(roomId));
            if (isPinned) Ui.setIconText(b, Ui.I_PIN, rname);
            b.setSingleLine(true);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            b.setMaxWidth(Ui.dp(this, 180));
            b.setSelected(rid.equals(roomId));
            b.setContentDescription(rname
                    + (isPinned ? t(", disematkan", ", pinned") : "")
                    + (rid.equals(roomId)
                    ? t(", ruangan terpilih", ", selected room")
                    : t(", ketuk untuk membuka ruangan", ", tap to open room")));
            b.setOnClickListener(v -> { if (!rid.equals(roomId)) switchRoom(rid); });
            b.setOnLongClickListener(v -> { manageRoom(rid, rname); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
            lp.setMargins(0, Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
            row.addView(b, lp);
        }
        Button add = Ui.chipButton(this, t("Ruangan", "Room"), false);
        Ui.setIconText(add, Ui.I_PLUS, t("Ruangan", "Room"));
        add.setContentDescription(t("Buat ruangan baru", "Create a new room"));
        add.setOnClickListener(v -> {
            LinearLayout form = Ui.col(this);
            form.addView(Ui.text(this, t("Nama ruangan", "Room name"), 14, true));
            EditText input = new EditText(this);
            Ui.input(input);
            input.setHint(t("mis. Tim riset", "e.g. Research team"));
            input.setContentDescription(t("Nama ruangan", "Room name"));
            form.addView(input);
            Ui.dialog(this).setTitle(t("Ruangan baru", "New room")).setView(form)
                    .setPositiveButton(t("Simpan ruangan", "Save room"), (d, w) -> {
                        String name = input.getText().toString().trim();
                        if (!name.isEmpty()) switchRoom(Store.talkRoomAdd(this, name));
                    }).setNegativeButton(t("Batal", "Cancel"), null).show();
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
        addLp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        row.addView(add, addLp);
        roomScroll.addView(row);
        wrap.addView(roomScroll);
        // v1.11.0 Auto-Relay per ruangan: mention antar akun diteruskan
        // otomatis berantai (batas putaran + kuota harian + berhenti).
        LinearLayout relayRow = Ui.row(this);
        boolean relayOn = "1".equals(Store.setting(this, "relay_" + roomId, "0"));
        int relayMax = 3;
        try { relayMax = Math.max(1, Math.min(10,
                Integer.parseInt(Store.setting(this, "relay_max", "3")))); }
        catch (Exception ignored) {}
        Button relayChip = Ui.chipButton(this,
                t("Auto-Relay ", "Auto-Relay ") + (relayOn ? t("nyala", "on") : t("mati", "off"))
                        + " · maks " + relayMax, relayOn);
        relayChip.setContentDescription(t(
                "Auto-Relay ruangan ini: sebutan antar akun diteruskan otomatis berantai, maks ",
                "Auto-Relay for this room: mentions between accounts are forwarded automatically, max ")
                + relayMax + t(" putaran. Ketuk untuk ", " rounds. Tap to ")
                + (relayOn ? t("mematikan.", "turn off.") : t("menyalakan.", "turn on.")));
        relayChip.setOnClickListener(v -> {
            Store.setSetting(this, "relay_" + roomId, relayOn ? "0" : "1");
            if (!relayOn) Store.setSetting(this, "relay_stop_" + roomId, "0");
            toast(relayOn ? t("Auto-Relay ruangan ini mati", "Auto-Relay off for this room")
                    : t("Auto-Relay nyala: sebutan antar akun diteruskan otomatis",
                            "Auto-Relay on: mentions between accounts are forwarded"));
            refreshRoomBar();
        });
        final int relayMaxF = relayMax;
        relayChip.setOnLongClickListener(v -> {
            int next = relayMaxF >= 5 ? 1 : relayMaxF + 1;
            Store.setSetting(this, "relay_max", String.valueOf(next));
            toast(t("Batas Auto-Relay: ", "Auto-Relay limit: ") + next
                    + t(" putaran", " rounds"));
            refreshRoomBar();
            return true;
        });
        LinearLayout.LayoutParams relayLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
        relayLp.setMargins(0, Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
        relayRow.addView(relayChip, relayLp);
        if (relayOn) {
            Button relayStop = Ui.chipButton(this, t("Berhenti relay", "Stop relay"), false);
            relayStop.setContentDescription(t("Berhenti meneruskan relay ruangan ini sekarang",
                    "Stop forwarding relay in this room now"));
            relayStop.setOnClickListener(v -> {
                Store.setSetting(this, "relay_stop_" + roomId, "1");
                toast(t("Relay dihentikan; nyalakan ulang Auto-Relay untuk melanjutkan",
                        "Relay stopped; turn Auto-Relay on again to resume"));
            });
            LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
            stopLp.setMargins(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            relayRow.addView(relayStop, stopLp);
        }
        wrap.addView(relayRow);
        if (!archived.isEmpty()) {
            Button archiveToggle = Ui.chipButton(this,
                    t("Arsip (", "Archived (") + archived.size() + ")", showArchived);
            archiveToggle.setContentDescription(t("Ruangan terarsip, ", "Archived rooms, ")
                    + archived.size() + (showArchived
                            ? t(". Ketuk untuk menyembunyikan.", ". Tap to hide.")
                            : t(". Ketuk untuk menampilkan.", ". Tap to show.")));
            archiveToggle.setOnClickListener(v -> {
                showArchived = !showArchived;
                refreshRoomBar();
            });
            LinearLayout.LayoutParams atLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
            atLp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
            wrap.addView(archiveToggle, atLp);
            if (showArchived) {
                HorizontalScrollView archiveScroll = new HorizontalScrollView(this);
                archiveScroll.setHorizontalScrollBarEnabled(false);
                LinearLayout archiveRow = Ui.row(this);
                for (JSONObject r : archived) {
                    String rid = r.optString("id");
                    String rname = r.optString("name", rid);
                    Button b = Ui.chipButton(this, rname, rid.equals(roomId));
                    b.setSingleLine(true);
                    b.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    b.setMaxWidth(Ui.dp(this, 180));
                    b.setContentDescription(rname + t(", terarsip. Ketuk untuk membuka atau mengembalikan.",
                            ", archived. Tap to open or restore."));
                    b.setOnClickListener(v -> Ui.dialog(this).setTitle(rname)
                            .setItems(new String[]{t("Buka ruangan", "Open room"),
                                    t("Kembalikan dari arsip", "Restore from archive")},
                                    (d, which) -> {
                                        if (which == 0) switchRoom(rid);
                                        else {
                                            Store.setTalkRoomArchived(this, rid, false);
                                            toast(t("Ruangan dikembalikan dari arsip",
                                                    "Room restored from archive"));
                                            refreshRoomBar();
                                        }
                                    }).show());
                    b.setOnLongClickListener(v -> { manageRoom(rid, rname); return true; });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
                    lp.setMargins(0, Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
                    archiveRow.addView(b, lp);
                }
                archiveScroll.addView(archiveRow);
                wrap.addView(archiveScroll);
            }
        }
        LinearLayout tools = Ui.row(this);
        // Pola kolom cari yang sama: ikon di dalam pill.
        FrameLayout searchWrap = new FrameLayout(this);
        EditText search = new EditText(this); Ui.input(search);
        search.setHint(t("Cari di riwayat ruangan…", "Search room history…"));
        search.setContentDescription(t("Cari di riwayat ruangan", "Search room history"));
        search.setSingleLine(true);
        search.setPadding(Ui.dp(this, 44), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        search.setText(searchQuery);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                searchQuery = e.toString();
                saveUiState();
                if (searchDebounce != null) ui.removeCallbacks(searchDebounce);
                searchDebounce = () -> { visibleCount = 50; renderMessages(); };
                ui.postDelayed(searchDebounce, 250);
            }
        });
        searchWrap.addView(search, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView searchIcon = Ui.icon(this, Ui.I_SEARCH, 16, Ui.muted(this));
        searchIcon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams searchIconLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.MATCH_PARENT);
        searchIconLp.gravity = android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL;
        searchWrap.addView(searchIcon, searchIconLp);
        tools.addView(searchWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button starFilter = Ui.iconButton(this, Ui.I_STAR,
                starOnly ? t("Tampilkan semua pesan", "Show all messages")
                        : t("Tampilkan hanya pesan berbintang", "Show starred messages only"), starOnly);
        starFilter.setSelected(starOnly);
        starFilter.setOnClickListener(v -> {
            starOnly = !starOnly;
            saveUiState();
            visibleCount = 50;
            Button ref = Ui.iconButton(this, Ui.I_STAR, starOnly
                    ? t("Tampilkan semua pesan", "Show all messages")
                    : t("Tampilkan hanya pesan berbintang", "Show starred messages only"), starOnly);
            starFilter.setBackground(ref.getBackground());
            starFilter.setTextColor(ref.getTextColors());
            starFilter.setContentDescription(ref.getContentDescription()
                    + (starOnly ? t(", terpilih", ", selected") : ""));
            starFilter.setSelected(starOnly);
            if (Build.VERSION.SDK_INT >= 26) starFilter.setTooltipText(ref.getContentDescription());
            toast(starOnly ? t("Menampilkan pesan berbintang saja", "Showing starred messages only")
                    : t("Menampilkan semua pesan", "Showing all messages"));
            renderMessages();
        });
        tools.addView(starFilter);
        Button compare = Ui.iconButton(this, Ui.I_LAYERS, t("Bandingkan jawaban", "Compare answers"), false);
        compare.setOnClickListener(v -> {
            Intent intent = new Intent(this, CompareActivity.class);
            intent.putExtra("from_app", true);
            intent.putExtra("room", roomId);
            startActivity(intent);
        });
        tools.addView(compare);
        Button export = Ui.iconButton(this, Ui.I_EXPORT, t("Ekspor riwayat", "Export history"), false);
        export.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Ekspor riwayat ruangan", "Export room history"))
                .setItems(new String[]{"Markdown (.md)", t("Teks biasa (.txt)", "Plain text (.txt)")},
                        (d, which) -> {
                            exportMarkdown = which == 0;
                            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            create.setType(exportMarkdown ? "text/markdown" : "text/plain");
                            create.putExtra(Intent.EXTRA_TITLE,
                                    "muse-talk-" + roomId + (exportMarkdown ? ".md" : ".txt"));
                            create.addCategory(Intent.CATEGORY_OPENABLE);
                            startActivityForResult(create, 81);
                        }).show());
        tools.addView(export);
        wrap.addView(tools);
        return wrap;
    }
    private void refreshRoomBar() {
        int idx = inner.indexOfChild(roomBarView);
        inner.removeView(roomBarView);
        roomBarView = roomBar();
        inner.addView(roomBarView, Math.max(0, idx));
    }
    private JSONObject roomObject(String rid) {
        JSONArray rooms = Store.talkRooms(this);
        for (int i = 0; i < rooms.length(); i++) {
            JSONObject r = rooms.optJSONObject(i);
            if (r != null && rid.equals(r.optString("id"))) return r;
        }
        return null;
    }
    private void manageRoom(String rid, String name) {
        JSONObject roomObj = roomObject(rid);
        boolean isPinned = roomObj != null && roomObj.optBoolean("pinned", false);
        boolean isArchived = roomObj != null && roomObj.optBoolean("archived", false);
        Ui.dialog(this).setTitle(name)
                .setItems(new String[]{t("Ganti nama ruangan", "Rename room"),
                        isPinned ? t("Lepas sematan ruangan", "Unpin room")
                                : t("Sematkan ruangan di atas", "Pin room to top"),
                        isArchived ? t("Kembalikan dari arsip", "Restore from archive")
                                : t("Arsipkan ruangan", "Archive room"),
                        t("Hapus riwayat ruangan ini", "Delete this room's history"),
                        t("Hapus semua riwayat Talk", "Delete all Talk history"),
                        t("Hapus ruangan", "Delete room")}, (d, which) -> {
                    if (which == 3) { confirmClearRoom(rid, name); return; }
                    if (which == 4) { confirmClearAll(); return; }
                    if (which == 1) {
                        Store.setTalkRoomPinned(this, rid, !isPinned);
                        toast(isPinned ? t("Sematan ruangan dilepas", "Room unpinned")
                                : t("Ruangan disematkan di atas", "Room pinned to top"));
                        refreshRoomBar();
                    } else if (which == 2) {
                        if (!isArchived) {
                            // Jangan arsipkan ruangan terlihat terakhir.
                            JSONArray all = Store.talkRooms(this);
                            int visibleCount = 0;
                            for (int i = 0; i < all.length(); i++) {
                                JSONObject r = all.optJSONObject(i);
                                if (r != null && !r.optBoolean("archived", false)) visibleCount++;
                            }
                            if (visibleCount <= 1) {
                                toast(t("Ini satu-satunya ruangan yang terlihat; buat ruangan lain dulu sebelum mengarsipkan.",
                                        "This is the only visible room; create another room before archiving it."));
                                return;
                            }
                        }
                        Store.setTalkRoomArchived(this, rid, !isArchived);
                        toast(isArchived ? t("Ruangan dikembalikan dari arsip", "Room restored from archive")
                                : t("Ruangan diarsipkan", "Room archived"));
                        if (!isArchived && rid.equals(roomId)) {
                            JSONArray all = Store.talkRooms(this);
                            String next = "";
                            for (int i = 0; i < all.length() && next.isEmpty(); i++) {
                                JSONObject r = all.optJSONObject(i);
                                if (r != null && r.optBoolean("pinned", false)
                                        && !r.optBoolean("archived", false))
                                    next = r.optString("id");
                            }
                            for (int i = 0; i < all.length() && next.isEmpty(); i++) {
                                JSONObject r = all.optJSONObject(i);
                                if (r != null && !r.optBoolean("archived", false))
                                    next = r.optString("id");
                            }
                            if (!next.isEmpty()) switchRoom(next); else refreshRoomBar();
                        } else refreshRoomBar();
                    } else if (which == 0) {
                        LinearLayout form = Ui.col(this);
                        form.addView(Ui.text(this, t("Nama ruangan", "Room name"), 14, true));
                        EditText input = new EditText(this);
                        Ui.input(input); input.setText(name);
                        input.setContentDescription(t("Nama ruangan", "Room name"));
                        form.addView(input);
                        Ui.dialog(this).setTitle(t("Nama ruangan", "Room name")).setView(form)
                                .setPositiveButton(t("Simpan nama", "Save name"), (d2, w) -> {
                                    Store.talkRoomRename(this, rid, input.getText().toString().trim());
                                    int idx = inner.indexOfChild(roomBarView);
                                    inner.removeView(roomBarView);
                                    roomBarView = roomBar();
                                    inner.addView(roomBarView, idx);
                                }).setNegativeButton(t("Batal", "Cancel"), null).show();
                    } else {
                        // B16: konfirmasi objek + akibat, tombol mengulang aksi.
                        Ui.styleDestructive(Ui.dialog(this).setTitle(t("Hapus ruangan ", "Delete room ") + name + "?")
                                .setMessage(t("Ruangan ini dan seluruh riwayat pesannya dihapus permanen. Akun Muse tidak ikut terhapus.",
                                        "This room and its entire message history are permanently deleted. Muse accounts are not deleted."))
                                .setPositiveButton(t("Hapus ruangan", "Delete room"), (d2, w) -> {
                                    Store.talkRoomDelete(this, rid);
                                    Store.file(this, "talk_draft_" + rid + ".txt").delete();
                                    Store.file(this, "talk_ui_" + rid + ".json").delete();
                                    if (rid.equals(roomId)) {
                                        JSONArray left = Store.talkRooms(this);
                                        switchRoom(left.length() > 0
                                                ? left.optJSONObject(0).optString("id", "room1")
                                                : "room1");
                                    }
                                    else {
                                        int idx = inner.indexOfChild(roomBarView);
                                        inner.removeView(roomBarView);
                                        roomBarView = roomBar();
                                        inner.addView(roomBarView, idx);
                                    }
                                }).setNegativeButton(t("Batal", "Cancel"), null).show());
                    }
                }).show();
    }
    /**
     * Konfirmasi hapus riwayat satu ruangan (v1.10.2): destruktif jelas,
     * ruangan + draft tetap, hanya riwayat lokal. Job berjalan tidak
     * disentuh — balasannya tertulis sesudah penghapusan dan tampil normal.
     */
    private void confirmClearRoom(String rid, String name) {
        int[] s = Store.talkHistoryStats(this, rid);
        if (s[0] <= 0) {
            toast(Features.talkClearConfirm(false, 1, 0, 0, Store.en(this)));
            return;
        }
        Ui.styleDestructive(Ui.dialog(this)
                .setTitle(t("Hapus riwayat ", "Delete history of ") + name + "?")
                .setMessage(Features.talkClearConfirm(false, 1, s[0], s[1], Store.en(this)))
                .setPositiveButton(t("Hapus riwayat", "Delete history"), (d, w) -> {
                    int deleted = Store.talkClearRoom(this, rid);
                    visibleCount = 50;
                    renderMessages();
                    toast(Features.talkClearDone(false, deleted, Store.en(this)));
                }).setNegativeButton(t("Batal", "Cancel"), null).show());
    }
    /** Konfirmasi hapus riwayat semua ruangan Talk (v1.10.2). */
    private void confirmClearAll() {
        int[] s = Store.talkAllHistoryStats(this);
        if (s[1] <= 0) {
            toast(Features.talkClearConfirm(true, s[0], 0, 0, Store.en(this)));
            return;
        }
        Ui.styleDestructive(Ui.dialog(this)
                .setTitle(t("Hapus semua riwayat Talk?", "Delete all Talk history?"))
                .setMessage(Features.talkClearConfirm(true, s[0], s[1], s[2], Store.en(this)))
                .setPositiveButton(t("Hapus semua riwayat", "Delete all history"), (d, w) -> {
                    int deleted = Store.talkClearAll(this);
                    visibleCount = 50;
                    renderMessages();
                    toast(Features.talkClearDone(true, deleted, Store.en(this)));
                }).setNegativeButton(t("Batal", "Cancel"), null).show());
    }
    private void pollDialog() {
        LinearLayout form = Ui.col(this);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0);
        form.addView(Ui.text(this, t("Pertanyaan pemungutan suara", "Poll question"), 14, true));
        EditText q = new EditText(this); Ui.input(q);
        q.setHint(t("mis. Pilihan mana yang terbaik?", "e.g. Which option is best?"));
        form.addView(q);
        form.addView(Ui.text(this, t("Opsi, satu per baris (minimal 2)", "Options, one per line (minimum 2)"), 14, true));
        EditText opts = new EditText(this); Ui.input(opts);
        opts.setHint(t("mis. Opsi A\nOpsi B", "e.g. Option A\nOption B"));
        opts.setMinLines(3);
        form.addView(opts);
        form.addView(Ui.muted(this, t("Dikirim ke akun yang disebut @NamaAkun/@Grup di pertanyaan, atau semua akun tertaut bila tidak ada sebutan.",
                "Sent to accounts mentioned as @AccountName/@Group in the question, or all linked accounts if none."), 12));
        Ui.dialog(this).setTitle(t("Buat pemungutan suara", "Create poll")).setView(form)
                .setPositiveButton(t("Kirim pemungutan suara", "Send poll"), (d, w) -> {
                    String question = q.getText().toString().trim();
                    List<String> options = new ArrayList<>();
                    for (String line : opts.getText().toString().split("\n"))
                        if (!line.trim().isEmpty()) options.add(line.trim());
                    if (question.isEmpty() || options.size() < 2) {
                        toast(t("Isi pertanyaan dan minimal 2 opsi.", "Fill the question and at least 2 options."));
                        return;
                    }
                    MentionResult mr = parseMentions(question);
                    if (!mr.unknown.isEmpty()) {
                        toast(t("Sebutan tidak dikenal: ", "Unknown mention: ") + mr.unknown);
                        return;
                    }
                    List<Integer> targets = mr.targets;
                    if (targets.isEmpty()) { toast(t("Belum ada akun tertaut", "No linked accounts yet")); return; }
                    String pollId = "poll" + System.currentTimeMillis();
                    try {
                        JSONObject extra = new JSONObject();
                        extra.put("room", roomId);
                        extra.put("poll", pollId);
                        // Antrean penuh: jangan catat pemungutan suara/pesan;
                        // pertanyaan kembali jadi draft composer agar tidak hilang.
                        String pollJobId = Jobs.start(this, "talk", Features.pollMessage(question, options, Store.en(this)), targets, extra);
                        if (pollJobId == null) {
                            if (composeInput != null) composeInput.setText(question);
                            queueFull();
                            return;
                        }
                        pollJobIdHolder[0] = pollJobId;
                        JSONObject poll = new JSONObject();
                        poll.put("id", pollId);
                        poll.put("question", question);
                        JSONArray arr = new JSONArray();
                        for (String o : options) arr.put(o);
                        poll.put("options", arr);
                        poll.put("room", roomId);
                        poll.put("at", System.currentTimeMillis());
                        Store.pollSave(this, poll);
                        JSONObject msg = new JSONObject();
                        msg.put("from", t("Kamu", "You")); msg.put("slot", 0);
                        msg.put("text", Features.pollMessage(question, options, Store.en(this)));
                        msg.put("poll", pollId);
                        msg.put("at", System.currentTimeMillis());
                        Store.talkAppend(this, roomId, msg);
                    } catch (Exception ignored) {}
                    waitingJobId = pollJobIdHolder[0];
                    waitingSince = System.currentTimeMillis();
                    saveUiState();
                    setWaiting(true);
                    renderMessages();
                    pollReplies(pollJobIdHolder[0]);
                }).setNegativeButton(t("Batal", "Cancel"), null).show();
    }
    private final String[] pollJobIdHolder = {""};
    private boolean exportMarkdown = true;

    private void dictate() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 83);
            return;
        }
        Voice.dictate(this, composeInput);
    }
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == 83) {
            if (grants.length > 0 && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                Voice.dictate(this, composeInput);
            else toast(t("Izin mikrofon ditolak. Aktifkan di Pengaturan sistem > Aplikasi > MuseKu Pro > Izin, lalu coba lagi.",
                    "Microphone permission denied. Enable it in system Settings > Apps > MuseKu Pro > Permissions, then try again."));
        }
    }
    @Override protected void onPause() {
        super.onPause();
        Voice.stopDictate();
        Voice.stopSpeak();
        if (pollTick != null) ui.removeCallbacks(pollTick);
        pollTick = null;
        saveUiState();
    }
    @Override protected void onDestroy() {
        if (pollTick != null) ui.removeCallbacks(pollTick);
        if (searchDebounce != null) ui.removeCallbacks(searchDebounce);
        super.onDestroy();
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == 82) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                String saved = Attach.savePicked(this, data.getData());
                if (saved == null) {
                    toast(t("Gambar tidak bisa dibaca. Pakai JPG/PNG/WebP yang lebih kecil, lalu coba lagi.",
                            "Image could not be read. Use a smaller JPG/PNG/WebP, then try again."));
                } else {
                    attachName = saved;
                    saveUiState();
                    showAttachLabel();
                }
            }
            return;
        }
        if (code != 81 || result != RESULT_OK || data == null || data.getData() == null) return;
        try {
            StringBuilder sb = new StringBuilder();
            JSONArray history = Store.talkHistory(this, roomId);
            if (exportMarkdown) {
                java.util.List<String[]> entries = new ArrayList<>();
                for (int i = 0; i < history.length(); i++) {
                    JSONObject m = history.optJSONObject(i);
                    if (m == null) continue;
                    entries.add(new String[]{exportFrom(m),
                            Features.formatStamp(m.optLong("at", 0), Store.en(this)),
                            m.optString("text", "")});
                }
                sb.append(Features.markdownDoc("Muse Talk — " + Store.talkRoomName(this, roomId), entries));
            } else {
                sb.append("Muse Talk — ").append(Store.talkRoomName(this, roomId)).append("\n\n");
                for (int i = 0; i < history.length(); i++) {
                    JSONObject m = history.optJSONObject(i);
                    if (m == null) continue;
                    sb.append("[").append(Features.formatStamp(m.optLong("at", 0), Store.en(this))).append("] ")
                            .append(exportFrom(m)).append(": ")
                            .append(m.optString("text", "")).append("\n\n");
                }
            }
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out != null) out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            toast(t("Riwayat diekspor.", "History exported."));
        } catch (Exception e) {
            toast(t("Gagal ekspor: ", "Export failed: ") + e.getMessage());
        }
    }

    /** Nama pengirim untuk ekspor: tersamar mengikuti mode privasi. */
    private String exportFrom(JSONObject m) {
        int slot = m.optInt("slot", 0);
        return slot > 0 ? Store.displayName(this, slot) : m.optString("from", "?");
    }
    private void renderMessages() {
        messages.removeAllViews();
        JSONArray history = Store.talkHistory(this, roomId);
        refreshPartials(history);
        if (history.length() == 0) {
            messages.addView(Ui.emptyState(this, Ui.I_COMMENTS,
                    t("Ruangan masih kosong", "The room is empty"),
                    t("Kirim pesan ke semua Muse di ruangan ini.",
                            "Send a message to every Muse in this room."),
                    t("Tulis pesan", "Write a message"),
                    v -> { if (composeInput != null) composeInput.requestFocus(); }));
        }
        // A31 paginasi: kumpulkan indeks cocok, gambar hanya visibleCount terakhir.
        List<Integer> matched = new ArrayList<>();
        for (int i = 0; i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m == null) continue;
            if (starOnly && !m.optBoolean("star", false)) continue;
            if (!searchQuery.trim().isEmpty()) {
                int mSlot = m.optInt("slot", 0);
                String fromShown = mSlot > 0 ? Store.displayName(this, mSlot)
                        : m.optString("from", "");
                if (!Features.searchMatch(searchQuery.trim(),
                        fromShown + " " + m.optString("text", ""))) continue;
            }
            matched.add(i);
        }
        int shown = matched.size();
        int startIdx = Math.max(0, matched.size() - visibleCount);
        if (startIdx > 0) {
            Button older = Ui.button(this, t("Muat pesan lama (", "Load older messages (")
                    + startIdx + ")", false);
            older.setContentDescription(t("Muat ", "Load ")
                    + Store.countLabel(this, Math.min(50, startIdx),
                            "pesan lama lagi", "more older message", "more older messages"));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48));
            olp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
            olp.setMargins(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
            older.setLayoutParams(olp);
            older.setOnClickListener(v -> {
                visibleCount += 50;
                scrollToBottom = false;
                renderMessages();
            });
            messages.addView(older);
        }
        for (int mi = startIdx; mi < matched.size(); mi++) {
            JSONObject m = history.optJSONObject(matched.get(mi));
            if (m == null) continue;
            int slot = m.optInt("slot", 0);
            // v1.9.7 bubble ala chat iOS: mengikuti isi pesan sampai
            // maks 85% lebar layar, padding rapat, aksi kecil DI BAWAH
            // bubble (bukan tombol kaca 48dp di dalamnya).
            LinearLayout wrap = Ui.col(this);
            wrap.setGravity(slot == 0 ? android.view.Gravity.END
                    : android.view.Gravity.START);
            LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            wrapLp.setMargins(Ui.dp(this, 16), Ui.dp(this, 3),
                    Ui.dp(this, 16), Ui.dp(this, 3));
            wrap.setLayoutParams(wrapLp);
            LinearLayout c = Ui.col(this);
            c.setBackground(Ui.bubbleDrawable(this, slot == 0));
            c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8),
                    Ui.dp(this, 12), Ui.dp(this, 8));
            c.setElevation(Ui.dp(this, Ui.liquidGlass(this) ? 3 : 1));
            c.setOutlineAmbientShadowColor(0xFF8B5CF6);
            c.setOutlineSpotShadowColor(0xFF8B5CF6);
            c.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            int bubbleTextMax = Ui.dp(this,
                    Features.bubbleMaxWidthDp(Ui.screenWidthDp(this)) - 24);
            LinearLayout head = Ui.row(this);
            if (slot > 0) head.addView(Ui.avatar(this, slot, 28));
            String shownFrom = slot > 0 ? Store.displayName(this, slot) : m.optString("from", "?");
            TextView name = Ui.text(this, shownFrom, 13, true);
            name.setPadding(Ui.dp(this, slot > 0 ? 6 : 0), 0, 0, 0);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setMaxWidth(Ui.dp(this, 160));
            head.addView(name);
            TextView time = Ui.muted(this, "  " + Features.formatTalkTime(
                    m.optLong("at", 0), Store.en(this), System.currentTimeMillis()), 11);
            head.addView(time);
            if (m.optBoolean("star", false)) {
                TextView starMark = Ui.icon(this, Ui.I_STAR, 12,
                        Ui.dark(this) ? 0xFFFBBF24 : 0xFF92400E);
                starMark.setPadding(Ui.dp(this, 6), 0, 0, 0);
                starMark.setContentDescription(t("Berbintang", "Starred"));
                head.addView(starMark);
            }
            c.addView(head);
            if (!m.optString("quoteText", "").isEmpty()) {
                String q = m.optString("quoteFrom", "?") + ": "
                        + m.optString("quoteText").replace("\n", " ");
                if (q.length() > 110) q = q.substring(0, 110) + "…";
                TextView quote = Ui.muted(this, "↩ " + q, 12);
                quote.setMaxWidth(bubbleTextMax);
                quote.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
                c.addView(quote);
            }
            boolean failed = slot > 0 && m.has("ok") && !m.optBoolean("ok", true);
            TextView body = Ui.text(this, (failed ? t("Gagal: ", "Failed: ") : "") + m.optString("text", ""), 15, false);
            body.setTextIsSelectable(true);
            body.setMaxWidth(bubbleTextMax);
            body.setPadding(0, Ui.dp(this, 2), 0, 0);
            c.addView(body);
            JSONObject reactions = m.optJSONObject("reactions");
            if (reactions != null && reactions.length() > 0) {
                StringBuilder rb = new StringBuilder();
                java.util.Iterator<String> keys = reactions.keys();
                while (keys.hasNext()) {
                    String emoji = keys.next();
                    JSONArray users = reactions.optJSONArray(emoji);
                    int n = users == null ? 0 : users.length();
                    if (n == 0) continue;
                    if (rb.length() > 0) rb.append("  ");
                    rb.append(emoji).append(" ").append(n);
                }
                if (rb.length() > 0) {
                    TextView rv = Ui.muted(this, rb.toString(), 13);
                    rv.setPadding(0, Ui.dp(this, 4), 0, 0);
                    c.addView(rv);
                }
            }
            wrap.addView(c);
            // Aksi ikon kecil 40dp di bawah bubble, sejajar sisi pengirim.
            LinearLayout actions = Ui.row(this);
            actions.setGravity(slot == 0 ? android.view.Gravity.END
                    : android.view.Gravity.START);
            final String copyText = m.optString("text", "");
            Button copy = Ui.smallIconButton(this, Ui.I_COPY, t("Salin pesan", "Copy message"), false);
            copy.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Muse Talk", copyText));
                toast(t("Pesan disalin", "Message copied"));
            });
            actions.addView(copy);
            if (slot > 0) {
                Button speak = Ui.smallIconButton(this, Ui.I_BULLHORN, t("Dengarkan balasan", "Listen to reply"), false);
                speak.setOnClickListener(v -> {
                    if (Voice.isSpeaking()) { Voice.stopSpeak(); return; }
                    if (!Voice.speak(this, copyText))
                        toast(t("Pembaca suara belum siap. Periksa mesin TTS di Pengaturan sistem, lalu coba lagi.",
                                "Text-to-speech not ready. Check the TTS engine in system Settings, then try again."));
                    else toast(t("Membacakan balasan… ketuk lagi untuk berhenti.",
                            "Reading the reply… tap again to stop."));
                });
                actions.addView(speak);
            }
            boolean starred = m.optBoolean("star", false);
            final long msgAt = m.optLong("at", 0);
            final int msgSlot = slot;
            final String msgFrom = m.optString("from", "?");
            final String shownMsgFrom = shownFrom;
            Button starBtn = Ui.smallIconButton(this, Ui.I_STAR, starred
                    ? t("Lepas bintang pesan ini", "Unstar this message")
                    : t("Bintangi pesan ini", "Star this message"), starred);
            starBtn.setSelected(starred);
            starBtn.setOnClickListener(v -> toggleStar(msgAt, msgSlot, msgFrom, copyText));
            actions.addView(starBtn);
            Button shareBtn = Ui.smallIconButton(this, Ui.I_EXPORT, t("Bagikan pesan", "Share message"), false);
            shareBtn.setOnClickListener(v -> shareMessage(shownMsgFrom, copyText));
            actions.addView(shareBtn);
            Button reactBtn = Ui.smallIconButton(this, Ui.I_BELL,
                    t("Beri reaksi emoji", "React with emoji"), false);
            reactBtn.setOnClickListener(v -> Ui.dialog(this)
                    .setTitle(t("Reaksi", "Reaction"))
                    .setItems(new String[]{"🔥", "👍", "❤️", "😂", "🙏", "👀"},
                            (d, which) -> toggleReaction(msgAt, msgSlot, msgFrom, copyText,
                                    new String[]{"🔥", "👍", "❤️", "😂", "🙏", "👀"}[which]))
                    .show());
            actions.addView(reactBtn);
            Button replyBtn = Ui.smallIconButton(this, Ui.I_COMMENTS,
                    t("Balas dengan kutipan", "Reply with quote"), false);
            replyBtn.setOnClickListener(v -> setQuote(shownMsgFrom, copyText));
            actions.addView(replyBtn);
            if (failed && !m.optString("prompt", "").isEmpty()) {
                Button retry = Ui.smallIconButton(this, Ui.I_RETRY, t("Kirim ulang ke akun ini", "Retry to this account"), true);
                final int fSlot = slot;
                final String prompt = m.optString("prompt", "");
                final boolean uncertain = m.optBoolean("uncertain", false);
                retry.setOnClickListener(v -> {
                    Runnable go = () -> {
                        JSONObject extra = new JSONObject();
                        try { extra.put("room", roomId); } catch (Exception ignored) {}
                        String retryJobId = Jobs.start(this, "talk", prompt, List.of(fSlot), extra);
                        if (retryJobId == null) { queueFull(); return; }
                        waitingJobId = retryJobId;
                        waitingSince = System.currentTimeMillis();
                        saveUiState();
                        setWaiting(true);
                        toast(Jobs.isQueued(this, retryJobId)
                                ? t("Mengantre di belakang proses lain…", "Queued behind another process…")
                                : t("Mengirim ulang ke ", "Retrying to ") + Store.displayName(this, fSlot) + "…");
                        pollReplies(retryJobId);
                    };
                    // A11: hasil tak pasti wajib konfirmasi (bisa dobel).
                    if (uncertain) Ui.dialog(this)
                            .setTitle(t("Pesan mungkin sudah terkirim", "Message may already be sent"))
                            .setMessage(t("Pengiriman sebelumnya ke ", "The previous send to ")
                                    + Store.displayName(this, fSlot)
                                    + t(" tidak terverifikasi. Mengirim ulang bisa membuat pesan dobel di akun itu.",
                                            " was not verified. Retrying may duplicate the message in that account."))
                            .setPositiveButton(t("Kirim ulang tetap", "Retry anyway"), (d, w) -> go.run())
                            .setNegativeButton(t("Batal", "Cancel"), null).show();
                    else go.run();
                });
                actions.addView(retry);
            }
            wrap.addView(actions);
            // Ketuk lama gelembung: jalan pintas yang sama (Salin/Bagikan/Bintang).
            c.setOnLongClickListener(v -> {
                Ui.dialog(this).setTitle(shownMsgFrom)
                        .setItems(new String[]{t("Salin", "Copy"), t("Bagikan", "Share"),
                                starred ? t("Lepas bintang", "Unstar")
                                        : t("Bintangi", "Star")}, (d, which) -> {
                            if (which == 0) {
                                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Muse Talk", copyText));
                                toast(t("Pesan disalin", "Message copied"));
                            } else if (which == 1) shareMessage(shownMsgFrom, copyText);
                            else toggleStar(msgAt, msgSlot, msgFrom, copyText);
                        }).show();
                return true;
            });
            messages.addView(wrap);
        }
        if (history.length() > 0 && shown == 0) {
            messages.addView(Ui.emptyState(this, Ui.I_STAR,
                    starOnly ? t("Belum ada pesan berbintang", "No starred messages yet")
                            : t("Tidak ada hasil", "No results"),
                    starOnly ? t("Ketuk Bintang pada pesan untuk menandainya; pesan berbintang muncul di sini.",
                                    "Tap Star on a message to mark it; starred messages appear here.")
                            : t("Tidak ada pesan yang cocok dengan pencarian.",
                                    "No messages match the search."),
                    null, null));
        }
        // Gelembung sementara per akun yang ditunggu selama job talk berjalan:
        // "menulis…" saja, atau teks parsial terakhir dari polling bila ada.
        // Hanya di memori UI; diganti pesan final dari riwayat, tidak diduplikasi.
        // Disembunyikan saat menyaring (berbintang/pencarian) agar tidak rancu.
        JSONObject st = Store.json(this, "job_status.json");
        if (!starOnly && searchQuery.trim().isEmpty()
                && "talk".equals(st.optString("mode", "")) && "running".equals(st.optString("state", ""))) {
            JSONObject job = Store.json(this, "job.json");
            if (roomId.equals(job.optString("room", "room1"))) {
                JSONArray targets = job.optJSONArray("targets");
                JSONArray done = st.optJSONArray("results");
                Set<Integer> doneSlots = new HashSet<>();
                if (done != null) for (int i = 0; i < done.length(); i++) {
                    JSONObject r = done.optJSONObject(i);
                    if (r != null) doneSlots.add(r.optInt("slot", -1));
                }
                // Urutan target job dulu, lalu slot berparsial di luar daftar itu.
                Map<Integer, Boolean> pending = new LinkedHashMap<>();
                if (targets != null) for (int i = 0; i < targets.length(); i++) {
                    int tSlot = targets.optInt(i, -1);
                    if (tSlot >= 1 && !doneSlots.contains(tSlot)) pending.put(tSlot, true);
                }
                for (Integer s : partialReplies.keySet()) pending.put(s, true);
                for (Integer tSlot : pending.keySet()) {
                    // v1.9.7: bubble menunggu ringkas mengikuti isi,
                    // sebaris avatar+label+titik beranimasi; tahap jujur
                    // dari job_stage slot (mengirim/terkirim-menunggu).
                    LinearLayout wrap = Ui.col(this);
                    wrap.setGravity(android.view.Gravity.START);
                    LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    wrapLp.setMargins(Ui.dp(this, 16), Ui.dp(this, 3),
                            Ui.dp(this, 16), Ui.dp(this, 3));
                    wrap.setLayoutParams(wrapLp);
                    LinearLayout c = Ui.col(this);
                    c.setBackground(Ui.bubbleDrawable(this, false));
                    c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8),
                            Ui.dp(this, 12), Ui.dp(this, 8));
                    c.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    c.setAlpha(0.95f);
                    LinearLayout r = Ui.row(this);
                    r.addView(Ui.avatar(this, tSlot, 28));
                    String partialText = partialReplies.get(tSlot);
                    JSONObject stageObj = Store.json(this, "job_stage_" + tSlot + ".json");
                    String stage = stageObj.optString("stage", "");
                    // v1.9.8: tahap granular agar macet terbaca dari
                    // screenshot (dispatch/komposer/insert/klik/verify).
                    String stageLabel;
                    if ("membangunkan".equals(stage))
                        stageLabel = t(" membangunkan halaman akun", " waking the account page");
                    else if ("menunggu-balasan".equals(stage))
                        stageLabel = t(" terkirim, menunggu balasan", " sent, waiting for reply");
                    else if (partialText != null && !partialText.isEmpty())
                        stageLabel = t(" menulis", " is typing");
                    else if ("clicked".equals(stage))
                        stageLabel = t(" terkirim?, memverifikasi", " sent?, verifying");
                    else if ("insert-ok".equals(stage))
                        stageLabel = t(" teks masuk, mengklik kirim", " text entered, tapping send");
                    else if ("composer".equals(stage))
                        stageLabel = t(" halaman siap, menulis teks", " page ready, entering text");
                    else if ("menyiapkan".equals(stage))
                        stageLabel = t(" menyiapkan halaman akun", " preparing account page");
                    else if ("mulai".equals(stage))
                        stageLabel = t(" membuka halaman akun", " opening account page");
                    else stageLabel = t(" mengirim", " sending");
                    TextView label = Ui.muted(this, "  " + Store.displayName(this, tSlot)
                            + stageLabel, 13);
                    label.setSingleLine(true);
                    label.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    label.setMaxWidth(Ui.dp(this,
                            Features.bubbleMaxWidthDp(Ui.screenWidthDp(this)) - 80));
                    r.addView(label);
                    TextView dots = Ui.muted(this, "…", 13);
                    r.addView(dots);
                    if (!Ui.reducedMotion(this)) {
                        // Titik bernapas; berhenti sendiri saat view lepas.
                        Runnable pulse = new Runnable() {
                            boolean dim = false;
                            @Override public void run() {
                                if (!dots.isAttachedToWindow()) return;
                                dim = !dim;
                                dots.animate().alpha(dim ? 0.25f : 1f)
                                        .setDuration(450).start();
                                dots.postDelayed(this, 500);
                            }
                        };
                        dots.post(pulse);
                    }
                    c.addView(r);
                    if (partialText != null && !partialText.isEmpty()) {
                        TextView body = Ui.text(this, partialText, 15, false);
                        body.setMaxWidth(Ui.dp(this,
                                Features.bubbleMaxWidthDp(Ui.screenWidthDp(this)) - 24));
                        body.setPadding(0, Ui.dp(this, 4), 0, 0);
                        c.addView(body);
                    }
                    wrap.addView(c);
                    messages.addView(wrap);
                }
            }
        }
        if (scrollToBottom) scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }
    /**
     * A26: polling tanpa batas keras (dulu berhenti diam-diam di 400 tick dan
     * composer terkunci). Berjalan selama layar hidup; label status + lama
     * menunggu tampil, ketuk label untuk berhenti menunggu.
     */
    private void pollReplies(String jobId) {
        if (pollTick != null) ui.removeCallbacks(pollTick);
        pollTick = new Runnable() {
            int lastCount = -1;
            @Override public void run() {
                if (!jobId.equals(waitingJobId)) { pollTick = null; return; }
                int count = Store.talkHistory(TalkActivity.this, roomId).length();
                JSONObject stNow = Store.json(TalkActivity.this, "job_status.json");
                int doneNow = stNow.optInt("done", 0) * 1000 + count;
                JSONArray res = stNow.optJSONArray("results");
                if (res != null) for (int i = 0; i < res.length(); i++) {
                    JSONObject r = res.optJSONObject(i);
                    if (r != null) doneNow = doneNow * 31
                            + r.optString("reply", "").hashCode();
                }
                // Tahap/parcial per slot ikut sidik: label bubble
                // berubah mengirim -> terkirim -> menulis tanpa
                // menunggu hasil final.
                JSONObject jobNow = Store.json(TalkActivity.this, "job.json");
                JSONArray tg = jobNow.optJSONArray("targets");
                if (tg != null) for (int i = 0; i < tg.length(); i++) {
                    JSONObject stageObj = Store.json(TalkActivity.this,
                            "job_stage_" + tg.optInt(i, -1) + ".json");
                    doneNow = doneNow * 31 + stageObj.optString("stage", "").hashCode();
                    doneNow = doneNow * 31 + stageObj.optString("partial", "").hashCode();
                }
                if (doneNow != lastCount) {
                    lastCount = doneNow;
                    scrollToBottom = true;
                    renderMessages();
                }
                JSONObject st = Store.json(TalkActivity.this, "job_status.json");
                boolean mine = jobId.equals(st.optString("id", ""));
                if (mine && "done".equals(st.optString("state", ""))) {
                    waitingJobId = "";
                    saveUiState();
                    setWaiting(false);
                    renderMessages();
                    pollTick = null;
                    return;
                }
                long secs = waitingSince > 0
                        ? Math.max(0, (System.currentTimeMillis() - waitingSince) / 1000) : 0;
                if (waitLabel != null) {
                    waitLabel.setVisibility(android.view.View.VISIBLE);
                    waitLabel.setText((Store.jobQueued(TalkActivity.this, jobId)
                            ? t("Mengantre di belakang proses lain… ", "Queued behind another process… ")
                            : t("Menunggu balasan… ", "Waiting for replies… "))
                            + secs + t(" dtk (batas 4 mnt/akun) · ketuk untuk berhenti menunggu",
                                    " s (limit 4 min/account) · tap to stop waiting"));
                    waitLabel.setContentDescription(waitLabel.getText());
                }
                ui.postDelayed(this, Features.REPLY_POLL_MS);
            }
        };
        ui.postDelayed(pollTick, Features.REPLY_POLL_MS);
    }
    /** Bintangi/lepas bintang: field "star" di JSON pesan riwayat ruangan ini. */
    private void clearQuote() {
        quoteFrom = ""; quoteText = "";
        if (quoteBar != null) quoteBar.setVisibility(android.view.View.GONE);
    }
    private void setQuote(String from, String text) {
        quoteFrom = from;
        quoteText = text.replace("\n", " ");
        if (quoteText.length() > 160) quoteText = quoteText.substring(0, 160) + "…";
        if (quoteBar != null) {
            quoteBar.setText(t("Membalas ", "Replying to ") + from + ": " + quoteText
                    + t("  (ketuk untuk batal)", "  (tap to cancel)"));
            quoteBar.setContentDescription(t("Membalas ", "Replying to ") + from
                    + t(". Ketuk untuk membatalkan kutipan.", ". Tap to cancel the quote."));
            quoteBar.setVisibility(android.view.View.VISIBLE);
        }
        if (composeInput != null) composeInput.requestFocus();
    }
    /** Reaksi emoji lokal: toggle nama pengguna di pesan riwayat. */
    private void toggleReaction(long at, int slot, String from, String text, String emoji) {
        String me = t("Kamu", "You");
        boolean[] found = {false};
        Store.withLock(this, "talk_" + roomId + ".json", () -> {
            JSONArray a = Store.talkHistory(this, roomId);
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m == null) continue;
                if (m.optLong("at", 0) == at && m.optInt("slot", 0) == slot
                        && from.equals(m.optString("from", "?"))
                        && text.equals(m.optString("text", ""))) {
                    try {
                        JSONObject reactions = m.optJSONObject("reactions");
                        if (reactions == null) reactions = new JSONObject();
                        JSONArray users = reactions.optJSONArray(emoji);
                        java.util.List<String> list = new ArrayList<>();
                        for (int k = 0; users != null && k < users.length(); k++)
                            list.add(users.optString(k));
                        list = Features.toggleReactionUsers(list, me);
                        if (list.isEmpty()) reactions.remove(emoji);
                        else reactions.put(emoji, new JSONArray(list));
                        if (reactions.length() == 0) m.remove("reactions");
                        else m.put("reactions", reactions);
                    } catch (Exception ignored) {}
                    found[0] = true;
                    break;
                }
            }
            if (found[0]) Store.write(this, "talk_" + roomId + ".json", a.toString());
        });
        if (!found[0])
            toast(t("Pesan sudah tidak ada di riwayat.", "That message is no longer in the history."));
        renderMessages();
    }

    private void toggleStar(long at, int slot, String from, String text) {
        boolean[] nowStarred = {false};
        boolean[] found = {false};
        // Kunci antar-proses yang sama dengan talkAppend: balasan yang masuk
        // bersamaan dari proses slot tidak tertimpa tulis ulang riwayat ini.
        Store.withLock(this, "talk_" + roomId + ".json", () -> {
            JSONArray a = Store.talkHistory(this, roomId);
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m == null) continue;
                if (m.optLong("at", 0) == at && m.optInt("slot", 0) == slot
                        && from.equals(m.optString("from", "?"))
                        && text.equals(m.optString("text", ""))) {
                    nowStarred[0] = !m.optBoolean("star", false);
                    try { m.put("star", nowStarred[0]); } catch (Exception ignored) {}
                    found[0] = true;
                    break;
                }
            }
            if (found[0]) Store.write(this, "talk_" + roomId + ".json", a.toString());
        });
        if (!found[0]) {
            toast(t("Pesan sudah tidak ada di riwayat.", "That message is no longer in the history."));
        } else {
            toast(nowStarred[0] ? t("Pesan dibintangi", "Message starred")
                    : t("Bintang dilepas", "Star removed"));
        }
        renderMessages();
    }

    private void shareMessage(String from, String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Muse Talk — " + from);
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            startActivity(Intent.createChooser(send, t("Bagikan pesan", "Share message")));
        } catch (Exception e) {
            toast(t("Tidak ada aplikasi untuk membagikan teks.",
                    "No app available to share text."));
        }
    }

    /**
     * Perbarui peta balasan sementara dari job_status. Arsitektur saat ini
     * hanya menulis balasan final per akun ke results (dan langsung ke
     * riwayat), jadi teks parsial hanya tampil bila suatu saat results
     * memuat teks yang belum ada sebagai pesan final di riwayat; begitu
     * pesan finalnya ada, entri sementara dibuang agar tidak dobel.
     */
    private void refreshPartials(JSONArray history) {
        JSONObject st = Store.json(this, "job_status.json");
        JSONObject job = Store.json(this, "job.json");
        boolean active = "talk".equals(st.optString("mode", ""))
                && "running".equals(st.optString("state", ""))
                && roomId.equals(job.optString("room", "room1"));
        if (!active) { partialReplies.clear(); partialJobId = ""; return; }
        String jobId = st.optString("id", "");
        if (!jobId.equals(partialJobId)) { partialReplies.clear(); partialJobId = jobId; }
        // v1.9.7: teks parsial dari tahap slot yang sedang menulis.
        JSONArray targets = job.optJSONArray("targets");
        if (targets != null) for (int i = 0; i < targets.length(); i++) {
            int tSlot = targets.optInt(i, -1);
            if (tSlot < 1) continue;
            JSONObject stageObj = Store.json(this, "job_stage_" + tSlot + ".json");
            if (!jobId.equals(stageObj.optString("job", ""))) continue;
            String partial = stageObj.optString("partial", "");
            // v1.10.1: parsial kosong (penanda saja) membersihkan
            // teks lama agar "Still sending" tidak menetap di bubble.
            if (!partial.isEmpty()) partialReplies.put(tSlot, partial);
            else partialReplies.remove(tSlot);
        }
        JSONArray results = st.optJSONArray("results");
        if (results == null) return;
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null) continue;
            int slot = r.optInt("slot", -1);
            String reply = r.optString("reply", "");
            if (slot < 1 || reply.isEmpty()) continue;
            boolean alreadyFinal = false;
            for (int j = 0; j < history.length(); j++) {
                JSONObject m = history.optJSONObject(j);
                if (m != null && m.optInt("slot", 0) == slot
                        && reply.equals(m.optString("text", ""))) { alreadyFinal = true; break; }
            }
            if (alreadyFinal) partialReplies.remove(slot);
            else partialReplies.put(slot, reply);
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
