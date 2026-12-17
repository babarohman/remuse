package id.remuse.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * v1.12.0 ruangan Muse Talk Bridge (Supabase pengguna sendiri):
 * baca/kirim teks, anggota online/terakhir terlihat, reaksi emoji,
 * balas kutipan, sebutan @anggota, cari pesan, penanda pesan baru,
 * refresh berkala hemat fingerprint. Akun Remuse dapat membalas di
 * ruangan ini lewat job Talk (mode Andal/Latar dihormati, balasan
 * diposting kembali ke Bridge). Batas: satu ruangan, teks saja.
 */
public class BridgeActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout messages;
    private ScrollView scroll;
    private TextView status;
    private TextView membersLine;
    private TextView quoteBar;
    private EditText input;
    private EditText searchInput;
    private JSONObject doc;
    private long replyToId = 0;
    private String replyToLabel = "";
    private boolean busy = false;
    private boolean pinPending = false;
    private Runnable pollTick;
    private long lastReadIdAtOpen = 0;
    private static final String[] EMOJIS = {"🔥", "👍", "❤️", "😂", "🙏", "👀"};

    private String t(String id, String en) { return Store.t(this, id, en); }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            Ui.lastTouchX = e.getRawX(); Ui.lastTouchY = e.getRawY();
        }
        return super.dispatchTouchEvent(e);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        pinPending = true;
        if (!PinGate.guard(this, getIntent() != null
                        && getIntent().getBooleanExtra("from_app", false),
                this::recreate, this::finish)) return;
        pinPending = false;
        try {
            lastReadIdAtOpen = Long.parseLong(
                    Store.setting(this, "bridge_last_read_id", "0"));
        } catch (Exception ignored) {}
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
        TextView title = Ui.text(this, "Muse Talk Bridge", 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refresh = Ui.iconButton(this, Ui.I_SYNC,
                t("Muat ulang ruangan Bridge", "Reload Bridge room"), false);
        refresh.setOnClickListener(v -> load(true));
        header.addView(refresh);
        inner.addView(header);
        membersLine = Ui.muted(this, "", 12);
        membersLine.setPadding(Ui.dp(this, 16), Ui.dp(this, 2), Ui.dp(this, 16), 0);
        inner.addView(membersLine);
        status = Ui.muted(this, "", 12);
        status.setPadding(Ui.dp(this, 16), Ui.dp(this, 2), Ui.dp(this, 16), Ui.dp(this, 4));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        inner.addView(status);
        LinearLayout searchRow = Ui.row(this);
        searchRow.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 4));
        searchInput = new EditText(this);
        searchInput.setHint(t("Cari pesan di ruangan…", "Search messages in the room…"));
        searchInput.setContentDescription(t("Cari pesan Bridge", "Search Bridge messages"));
        searchInput.setSingleLine(true);
        Ui.input(searchInput);
        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable e) { render(); }
        });
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(searchRow);

        scroll = new ScrollView(this);
        messages = Ui.col(this);
        messages.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        scroll.setFillViewport(true);
        scroll.addView(messages);
        inner.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        quoteBar = Ui.muted(this, "", 13);
        quoteBar.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 6));
        quoteBar.setMinHeight(Ui.dp(this, 48));
        quoteBar.setVisibility(View.GONE);
        quoteBar.setFocusable(true);
        Ui.roleButton(quoteBar);
        quoteBar.setOnClickListener(v -> clearQuote());
        inner.addView(quoteBar);

        LinearLayout compose = Ui.col(this);
        compose.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 12));
        HorizontalScrollView mentionScroll = new HorizontalScrollView(this);
        mentionScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout mentionRow = Ui.row(this);
        mentionRow.setId(View.generateViewId());
        mentionScroll.addView(mentionRow);
        mentionScroll.setTag("mentionRow");
        compose.addView(mentionScroll);
        LinearLayout inputRow = Ui.row(this);
        LinearLayout.LayoutParams irLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irLp.setMargins(0, Ui.dp(this, 8), 0, 0);
        inputRow.setLayoutParams(irLp);
        input = new EditText(this);
        input.setHint(t("Tulis pesan… (@anggota)", "Message… (@member)"));
        input.setContentDescription(t("Kolom pesan Bridge", "Bridge message field"));
        Ui.input(input);
        input.setSingleLine(false);
        input.setMinLines(1);
        input.setMaxLines(5);
        inputRow.addView(input, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button send = Ui.button(this, t("Kirim", "Send"), true);
        Ui.setIconText(send, Ui.I_SEND, t("Kirim", "Send"));
        send.setOnClickListener(v -> doSend());
        inputRow.addView(send);
        compose.addView(inputRow);
        inner.addView(compose);
        setContentView(root);
        Ui.applyFonts(root);
        if (!Bridge.configured(this)) {
            status.setText(t("Bridge belum diatur. Buka Pengaturan > Muse Talk Bridge untuk mengisi URL Supabase dan kunci anon Anda sendiri. Satu ruangan, teks saja, tanpa gambar/berkas.",
                    "Bridge is not configured yet. Open Settings > Muse Talk Bridge to enter your own Supabase URL and anon key. One room, text only, no images/files."));
            render();
        } else {
            load(true);
        }
        pollTick = new Runnable() {
            @Override public void run() {
                if (Bridge.configured(BridgeActivity.this) && !busy) load(false);
                ui.postDelayed(this, 8000);
            }
        };
        ui.postDelayed(pollTick, 8000);
    }

    @Override protected void onDestroy() {
        if (pollTick != null) ui.removeCallbacks(pollTick);
        super.onDestroy();
    }

    private void load(boolean announce) {
        if (busy) return;
        busy = true;
        if (announce) status.setText(t("Memuat ruangan Bridge…", "Loading Bridge room…"));
        new Thread(() -> {
            Bridge.Result r = Bridge.fetch(this);
            ui.post(() -> {
                busy = false;
                if (!r.error.isEmpty()) { status.setText(r.error); return; }
                if (r.doc == null) {
                    status.setText(t("Dokumen ruangan belum ada di server. Ketuk muat ulang untuk membuatnya sebagai pemilik ruangan.",
                            "The room document does not exist on the server yet. Tap reload to create it as room owner."));
                    // Buat dokumen + daftarkan diri (seperti web Bridge).
                    new Thread(() -> {
                        Bridge.Result w = Bridge.write(this, null, null, null);
                        ui.post(() -> {
                            if (!w.error.isEmpty()) status.setText(w.error);
                            else { doc = w.doc; status.setText(""); render(); }
                        });
                    }).start();
                    return;
                }
                doc = r.doc;
                if (!r.unchanged) render();
                if (announce) status.setText("");
            });
        }).start();
    }

    private void doSend() {
        String text = input.getText().toString().trim();
        if (text.isEmpty() || busy) return;
        if (!Bridge.configured(this)) {
            toast(t("Atur Bridge dulu di Pengaturan", "Set up Bridge in Settings first"));
            return;
        }
        busy = true;
        status.setText(t("Mengirim ke ruangan Bridge…", "Sending to the Bridge room…"));
        long replyTo = replyToId;
        new Thread(() -> {
            Bridge.Result r = Bridge.send(this, text, replyTo);
            ui.post(() -> {
                busy = false;
                if (!r.error.isEmpty()) { status.setText(r.error); return; }
                doc = r.doc;
                input.setText("");
                clearQuote();
                status.setText("");
                render();
            });
        }).start();
    }

    private void clearQuote() {
        replyToId = 0;
        replyToLabel = "";
        if (quoteBar != null) quoteBar.setVisibility(View.GONE);
    }
    private void setQuote(JSONObject m) {
        replyToId = m.optLong("id", 0);
        replyToLabel = m.optString("from", "?") + ": "
                + m.optString("text", "").replace("\n", " ");
        if (replyToLabel.length() > 90) replyToLabel = replyToLabel.substring(0, 90) + "…";
        quoteBar.setText(t("Membalas ", "Replying to ") + replyToLabel
                + t("  (ketuk untuk batal)", "  (tap to cancel)"));
        quoteBar.setContentDescription(t("Membalas ", "Replying to ") + replyToLabel
                + t(". Ketuk untuk membatalkan kutipan.", ". Tap to cancel the quote."));
        quoteBar.setVisibility(View.VISIBLE);
        input.requestFocus();
    }

    private String timeLabel(String iso) {
        try {
            SimpleDateFormat in = new SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = in.parse(iso);
            if (d == null) return "";
            return new SimpleDateFormat(Store.en(this) ? "HH:mm" : "HH.mm",
                    Locale.US).format(d);
        } catch (Exception e) { return ""; }
    }
    private long isoMillis(String iso) {
        try {
            SimpleDateFormat in = new SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
            in.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date d = in.parse(iso);
            return d == null ? 0 : d.getTime();
        } catch (Exception e) { return 0; }
    }

    private void render() {
        if (messages == null) return;
        messages.removeAllViews();
        if (doc == null) {
            messages.addView(Ui.emptyState(this, Ui.I_COMMENTS,
                    t("Ruangan Bridge belum termuat", "Bridge room not loaded yet"),
                    Bridge.configured(this)
                            ? t("Menunggu data dari Supabase Anda.", "Waiting for data from your Supabase.")
                            : t("Atur URL Supabase dan kunci anon di Pengaturan.", "Set the Supabase URL and anon key in Settings."),
                    null, null));
            return;
        }
        // Anggota + chip sebutan.
        JSONArray members = doc.optJSONArray("members");
        StringBuilder mb = new StringBuilder();
        List<String> memberNames = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; members != null && i < members.length(); i++) {
            JSONObject m = members.optJSONObject(i);
            if (m == null || m.optString("name", "").isEmpty()) continue;
            String name = m.optString("name");
            memberNames.add(name);
            long seen = isoMillis(m.optString("lastSeen", ""));
            boolean online = seen > 0 && now - seen < 90_000;
            if (mb.length() > 0) mb.append(" · ");
            mb.append(name).append(online
                    ? t(" (online)", " (online)")
                    : seen > 0 ? t(" (terakhir ", " (last seen ") + timeLabel(m.optString("lastSeen")) + ")"
                    : "");
        }
        membersLine.setText(t("Anggota: ", "Members: ") + mb);
        View mentionScroll = findMentionScroll();
        if (mentionScroll instanceof HorizontalScrollView) {
            LinearLayout row = (LinearLayout) ((HorizontalScrollView) mentionScroll).getChildAt(0);
            row.removeAllViews();
            for (String name : memberNames) {
                if (name.equals(Bridge.displayName(this))) continue;
                Button chip = Ui.chipButton(this, "@" + name, false);
                chip.setContentDescription(t("Sebut ", "Mention ") + name);
                chip.setOnClickListener(v -> {
                    String cur = input.getText().toString();
                    input.setText((cur.isEmpty() || cur.endsWith(" ") ? cur : cur + " ")
                            + "@" + name + " ");
                    input.setSelection(input.getText().length());
                    input.requestFocus();
                });
                row.addView(chip);
            }
        }
        String query = searchInput == null ? ""
                : searchInput.getText().toString().trim().toLowerCase(Locale.US);
        List<JSONObject> visible = Bridge.visibleMessages(doc);
        java.util.Map<Long, JSONObject> byId = new java.util.HashMap<>();
        for (JSONObject m : visible) byId.put(m.optLong("id", 0), m);
        boolean dividerShown = false;
        long maxId = 0;
        int shown = 0;
        for (JSONObject m : visible) {
            maxId = Math.max(maxId, m.optLong("id", 0));
            if (!query.isEmpty()
                    && !(m.optString("text", "").toLowerCase(Locale.US).contains(query)
                    || m.optString("from", "").toLowerCase(Locale.US).contains(query)))
                continue;
            if (!dividerShown && lastReadIdAtOpen > 0
                    && m.optLong("id", 0) > lastReadIdAtOpen && query.isEmpty()) {
                dividerShown = true;
                TextView div = Ui.muted(this, "— " + t("pesan baru", "new messages") + " —", 12);
                div.setGravity(android.view.Gravity.CENTER);
                div.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
                messages.addView(div);
            }
            shown++;
            messages.addView(bubble(m, byId));
        }
        if (shown == 0) {
            messages.addView(Ui.emptyState(this, Ui.I_COMMENTS,
                    query.isEmpty() ? t("Ruangan masih kosong", "The room is empty")
                            : t("Tidak ada hasil", "No results"),
                    query.isEmpty()
                            ? t("Kirim pesan pertama ke ruangan bersama ini.", "Send the first message to this shared room.")
                            : t("Tidak ada pesan yang cocok dengan pencarian.", "No messages match the search."),
                    null, null));
        }
        if (maxId > 0)
            Store.setSetting(this, "bridge_last_read_id", String.valueOf(maxId));
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private View findMentionScroll() {
        // Cari HorizontalScrollView bertanda mentionRow di pohon tampilan.
        return findByTag(getWindow().getDecorView(), "mentionRow");
    }
    private View findByTag(View v, String tag) {
        if (tag.equals(v.getTag())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findByTag(g.getChildAt(i), tag);
                if (found != null) return found;
            }
        }
        return null;
    }

    private View bubble(JSONObject m, java.util.Map<Long, JSONObject> byId) {
        String from = m.optString("from", "?");
        boolean own = from.equals(Bridge.displayName(this));
        LinearLayout wrap = Ui.col(this);
        wrap.setGravity(own ? android.view.Gravity.END : android.view.Gravity.START);
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wrapLp.setMargins(Ui.dp(this, 16), Ui.dp(this, 3), Ui.dp(this, 16), Ui.dp(this, 3));
        wrap.setLayoutParams(wrapLp);
        LinearLayout c = Ui.col(this);
        c.setBackground(Ui.bubbleDrawable(this, own));
        c.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        c.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int textMax = Ui.dp(this, Features.bubbleMaxWidthDp(Ui.screenWidthDp(this)) - 24);
        LinearLayout head = Ui.row(this);
        TextView name = Ui.text(this, from, 13, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth(Ui.dp(this, 180));
        head.addView(name);
        head.addView(Ui.muted(this, "  " + timeLabel(m.optString("ts", "")), 11));
        c.addView(head);
        JSONObject quoted = m.optLong("replyTo", 0) > 0 ? byId.get(m.optLong("replyTo")) : null;
        if (quoted != null) {
            String q = quoted.optString("from", "?") + ": "
                    + quoted.optString("text", "").replace("\n", " ");
            if (q.length() > 110) q = q.substring(0, 110) + "…";
            TextView quote = Ui.muted(this, "↩ " + q, 12);
            quote.setMaxWidth(textMax);
            quote.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
            c.addView(quote);
        }
        TextView body = Ui.text(this, m.optBoolean("deleted", false)
                ? t("(pesan ditarik)", "(message withdrawn)")
                : m.optString("text", ""), 15, false);
        body.setTextIsSelectable(true);
        body.setMaxWidth(textMax);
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
        LinearLayout actions = Ui.row(this);
        actions.setGravity(own ? android.view.Gravity.END : android.view.Gravity.START);
        final String key = Bridge.messageKey(m);
        final String text = m.optString("text", "");
        Button react = Ui.smallIconButton(this, Ui.I_BELL,
                t("Beri reaksi emoji", "React with emoji"), false);
        react.setOnClickListener(v -> Ui.dialog(this)
                .setTitle(t("Reaksi", "Reaction"))
                .setItems(EMOJIS, (d, which) -> toggleReaction(key, EMOJIS[which]))
                .show());
        actions.addView(react);
        Button reply = Ui.smallIconButton(this, Ui.I_COMMENTS,
                t("Balas dengan kutipan", "Reply with quote"), false);
        reply.setOnClickListener(v -> setQuote(m));
        actions.addView(reply);
        Button copy = Ui.smallIconButton(this, Ui.I_COPY,
                t("Salin pesan", "Copy message"), false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Muse Talk Bridge", text));
            toast(t("Pesan disalin", "Message copied"));
        });
        actions.addView(copy);
        if (!own && !text.isEmpty()) {
            Button account = Ui.smallIconButton(this, Ui.I_BOLT,
                    t("Minta akun Remuse membalas di ruangan ini",
                            "Ask a Remuse account to reply in this room"), true);
            account.setOnClickListener(v -> askAccountReply(m));
            actions.addView(account);
        }
        wrap.addView(actions);
        return wrap;
    }

    private void toggleReaction(String key, String emoji) {
        if (busy) return;
        busy = true;
        new Thread(() -> {
            Bridge.Result r = Bridge.toggleReaction(this, key, emoji);
            ui.post(() -> {
                busy = false;
                if (!r.error.isEmpty()) { status.setText(r.error); return; }
                doc = r.doc;
                render();
            });
        }).start();
    }

    /** Akun Remuse membalas pesan Bridge lewat job Talk; balasan diposting kembali. */
    private void askAccountReply(JSONObject m) {
        List<Integer> slots = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (int slot = 1; slot <= Store.SLOT_TOTAL; slot++) {
            if (!Store.slotUsed(this, slot)) continue;
            slots.add(slot);
            labels.add(Store.displayName(this, slot));
        }
        if (slots.isEmpty()) {
            toast(t("Belum ada akun tertaut", "No linked accounts yet"));
            return;
        }
        Ui.dialog(this)
                .setTitle(t("Akun yang membalas", "Account that replies"))
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    int slot = slots.get(which);
                    String prompt = "[Muse Talk Bridge · " + m.optString("from", "?")
                            + "] " + m.optString("text", "");
                    JSONObject extra = new JSONObject();
                    try {
                        extra.put("room", "bridge");
                        extra.put("bridge", true);
                        extra.put("bridgeReplyTo", m.optLong("id", 0));
                    } catch (Exception ignored) {}
                    String jobId = Jobs.start(this, "talk", prompt,
                            java.util.Collections.singletonList(slot), extra);
                    if (jobId == null) {
                        toast(t("Antrean proses penuh. Tunggu proses berjalan selesai, lalu coba lagi.",
                                "Process queue is full. Wait for the running process, then try again."));
                        return;
                    }
                    status.setText(t("Meminta ", "Asking ") + Store.displayName(this, slot)
                            + t(" membalas… balasan masuk ke ruangan ini.",
                                    " to reply… the reply will land in this room."));
                }).show();
    }
}
