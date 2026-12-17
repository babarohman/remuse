package id.remuse.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pencarian global berfilter: akun, grup, prompt, isi riwayat Talk.
 * Chip filter menyaring kelompok hasil; kata yang cocok disorot di
 * judul/subjudul. Kolom pencarian tidak pernah dibangun ulang saat
 * mengetik/memfilter, jadi fokus dan keyboard tidak hilang.
 */
public class SearchActivity extends Activity {
    private static final int F_ALL = 0, F_ACCOUNT = 1, F_GROUP = 2, F_PROMPT = 3, F_TALK = 4;
    private LinearLayout results;
    private LinearLayout chipRow;
    private EditText input;
    private int filter = F_ALL;
    private boolean pinPending = false;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable debounce;
    private int searchToken = 0;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    static final class Item {
        String section = "", label = "", sub = "", kind = "", gid = "", text = "", roomId = "";
        int slot = 0;
    }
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
        pinPending = true;
        if (!PinGate.guard(this, getIntent() != null && getIntent().getBooleanExtra("from_app", false),
                this::recreate, this::finish)) return;
        pinPending = false;
        if (saved != null) filter = saved.getInt("filter", F_ALL);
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
        TextView title = Ui.text(this, t("Pencarian global", "Global search"), 17, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(this, 8), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inner.addView(header);
        android.view.View privacyBanner = Ui.privacyBanner(this, v -> {
            Store.setPrivacyMode(this, false);
            WidgetProvider.refresh(this);
            android.widget.Toast.makeText(this, t(
                    "Mode privasi mati: nama & foto akun tampil lagi.",
                    "Privacy mode off: account names & photos are visible again."),
                    android.widget.Toast.LENGTH_SHORT).show();
            recreate();
        });
        if (privacyBanner != null) inner.addView(privacyBanner);
        // Ikon cari DI DALAM pill kolom (overlay), bukan di luar seperti pola lama.
        android.widget.FrameLayout searchWrap = new android.widget.FrameLayout(this);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.setMargins(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 4));
        searchWrap.setLayoutParams(swLp);
        input = new EditText(this);
        input.setHint(t("Cari akun, grup, prompt, riwayat Talk…",
                "Search accounts, groups, prompts, Talk history…"));
        input.setContentDescription(t("Kolom pencarian global", "Global search field"));
        Ui.input(input);
        input.setSingleLine(true);
        input.setPadding(Ui.dp(this, 44), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable e) {
                // A28 debounce 250ms; pencarian berat di latar.
                if (debounce != null) ui.removeCallbacks(debounce);
                String q = e.toString();
                debounce = () -> search(q);
                ui.postDelayed(debounce, 250);
            }
        });
        searchWrap.addView(input, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView searchIcon = Ui.icon(this, Ui.I_SEARCH, 16, Ui.muted(this));
        searchIcon.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        android.widget.FrameLayout.LayoutParams iconLp = new android.widget.FrameLayout.LayoutParams(
                Ui.dp(this, 44), ViewGroup.LayoutParams.MATCH_PARENT);
        iconLp.gravity = android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL;
        searchWrap.addView(searchIcon, iconLp);
        inner.addView(searchWrap);
        // Chip filter: satu baris geser horizontal agar 5 chip tidak
        // terjepit/terpotong di layar sempit (320dp); target sentuh 48dp,
        // jarak antar chip 8dp dari margin bawaan Ui.button.
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipRow = Ui.row(this);
        chipRow.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 4));
        chipScroll.addView(chipRow);
        inner.addView(chipScroll);
        renderChips();
        ScrollView scroll = new ScrollView(this);
        results = Ui.col(this);
        results.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 24));
        results.setAccessibilityLiveRegion(
                android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        scroll.addView(results);
        scroll.setFillViewport(true);
        inner.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
        if (saved != null && saved.getString("query") != null)
            input.setText(saved.getString("query"));
        input.requestFocus();
        search(input.getText().toString());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("filter", filter);
        if (input != null) out.putString("query", input.getText().toString());
    }

    private void renderChips() {
        chipRow.removeAllViews();
        String[][] chips = {
                {t("Semua", "All"), String.valueOf(F_ALL)},
                {t("Akun", "Accounts"), String.valueOf(F_ACCOUNT)},
                {t("Grup", "Groups"), String.valueOf(F_GROUP)},
                {t("Prompt", "Prompts"), String.valueOf(F_PROMPT)},
                {t("Talk", "Talk"), String.valueOf(F_TALK)},
        };
        for (String[] chip : chips) {
            int value = Integer.parseInt(chip[1]);
            Button b = Ui.chipButton(this, chip[0], value == filter);
            b.setMinHeight(Ui.dp(this, 48));
            b.setSelected(value == filter);
            b.setContentDescription(t("Filter ", "Filter ") + chip[0]
                    + (value == filter ? t(", terpilih", ", selected") : ""));
            b.setOnClickListener(v -> {
                if (filter == value) return;
                filter = value;
                Ui.haptic(v);
                renderChips();
                if (debounce != null) ui.removeCallbacks(debounce);
                search(input.getText().toString());
                // Sentuhan chip tidak boleh mencuri fokus kolom pencarian.
                if (!input.hasFocus()) input.requestFocus();
            });
            chipRow.addView(b);
        }
    }

    /**
     * Sorot setiap kata kueri (tidak peka huruf) dengan latar violet muda
     * + tebal. Terang: latar #EFE6FF, teks violet #6C3CE9 (kontras >5:1);
     * gelap: latar violet tua, teks putih. Sorotan tidak hanya mengandalkan
     * warna — ketebalan huruf ikut membedakan.
     */
    private CharSequence highlight(String text, String query) {
        if (text == null) return "";
        if (query == null || query.trim().isEmpty()) return text;
        SpannableString out = new SpannableString(text);
        int bg = Ui.dark(this) ? 0xFF3D2A73 : Ui.GLOW;
        int fg = Ui.accentText(this);
        for (int[] range : Features.highlightRanges(query, text)) {
            int i = Math.max(0, Math.min(range[0], text.length()));
            int end = Math.max(i, Math.min(range[1], text.length()));
            if (end <= i) continue;
            out.setSpan(new BackgroundColorSpan(bg), i, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(fg), i, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new StyleSpan(Typeface.BOLD), i, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return out;
    }

    private void section(String label) {
        TextView h = Ui.muted(this, label, 12);
        h.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 4));
        results.addView(h);
    }
    /** Baris hasil satu ketukan: ikon/avatar + judul/subjudul + chevron, min 48dp. */
    private void resultRow(Item item, String query) {
        LinearLayout card = Ui.cardView(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(Ui.dp(this, 48));
        card.setClickable(true);
        card.setFocusable(true);
        Ui.roleButton(card);
        Ui.pressFeedback(card);
        if ("account".equals(item.kind) && item.slot > 0) card.addView(Ui.avatar(this, item.slot, 36));
        else {
            String code = "group".equals(item.kind) ? Ui.I_USERS
                    : "prompt".equals(item.kind) ? Ui.I_FILE : Ui.I_COMMENTS;
            TextView ic = Ui.icon(this, code, 18, Ui.dark(this) ? 0xFF7DD3FC : Ui.VIOLET);
            ic.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ic.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
            card.addView(ic);
        }
        LinearLayout col = Ui.col(this);
        col.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        TextView label = Ui.text(this, item.label, 15, true);
        label.setText(highlight(item.label, query));
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(label);
        if (!item.sub.isEmpty()) {
            TextView sub = Ui.muted(this, item.sub, 12);
            sub.setText(highlight(item.sub, query));
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(sub);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView chev = Ui.icon(this, Ui.I_CHEVRON, 14, Ui.muted(this));
        chev.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(chev);
        card.setContentDescription(item.label + (item.sub.isEmpty() ? "" : ", " + item.sub));
        card.setOnClickListener(v -> openItem(item));
        results.addView(card);
    }

    private void openItem(Item item) {
        switch (item.kind) {
            case "account": {
                Intent i = new Intent(this, Store.accClass(item.slot));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                i.putExtra("from_app", true);
                startActivity(i);
                break;
            }
            case "group": {
                Intent intent = new Intent(this, MainActivity.class);
                intent.putExtra("tab", 0);
                intent.putExtra("group_filter", item.gid);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(intent);
                break;
            }
            case "prompt": {
                Intent intent = new Intent(this, BroadcastActivity.class);
                intent.putExtra("from_app", true);
                intent.putExtra("draft", item.text);
                startActivity(intent);
                break;
            }
            default: {
                Intent intent = new Intent(this, TalkActivity.class);
                intent.putExtra("from_app", true);
                intent.putExtra("room", item.roomId);
                startActivity(intent);
            }
        }
    }

    private String filterKey(int f) {
        switch (f) {
            case F_ACCOUNT: return "account";
            case F_GROUP: return "group";
            case F_PROMPT: return "prompt";
            case F_TALK: return "talk";
            default: return "all";
        }
    }

    /** A28: kumpulkan hasil di latar (baca berkas), gambar di UI bila token masih segar. */
    private void search(String query) {
        String q = query == null ? "" : query.trim();
        int token = ++searchToken;
        int f = filter;
        if (q.isEmpty()) { renderResults(q, f, new ArrayList<>()); return; }
        bg.execute(() -> {
            List<Item> items = collect(q, f);
            ui.post(() -> {
                if (token == searchToken && !isFinishing()) renderResults(q, f, items);
            });
        });
    }

    private List<Item> collect(String q, int f) {
        List<Item> out = new ArrayList<>();
        String fk = filterKey(f);
        if (Features.searchCategoryVisible(fk, "account")) {
            for (int slot : Store.orderedUsedSlots(this)) {
                String name = Store.displayName(this, slot);
                String gid = Store.groupId(this, slot);
                String group = gid.isEmpty() ? "" : Store.groupName(this, gid);
                // Hanya nama tampil yang dicocokkan: saat privasi aktif
                // pencarian nama asli tidak membocorkan akun mana.
                if (!Features.searchMatch(q, name + " akun " + slot + " " + group)) continue;
                Item it = new Item();
                it.section = t("AKUN", "ACCOUNTS"); it.kind = "account"; it.slot = slot;
                it.label = name;
                it.sub = group.isEmpty() ? t("Akun ", "Account ") + slot : t("Grup ", "Group ") + group;
                out.add(it);
            }
        }
        if (Features.searchCategoryVisible(fk, "group")) {
            JSONArray groups = Store.groups(this);
            for (int i = 0; i < groups.length(); i++) {
                JSONObject g = groups.optJSONObject(i);
                if (g == null || !Features.searchMatch(q, g.optString("name", ""))) continue;
                Item it = new Item();
                it.section = t("GRUP", "GROUPS"); it.kind = "group";
                it.gid = g.optString("id");
                it.label = g.optString("name", it.gid);
                int n = Store.groupMembers(this, it.gid).size();
                it.sub = n + (n == 1 ? t(" akun", " account") : t(" akun", " accounts"));
                out.add(it);
            }
        }
        if (Features.searchCategoryVisible(fk, "prompt")) {
            JSONArray prompts = Store.prompts(this);
            for (int i = 0; i < prompts.length(); i++) {
                JSONObject pr = prompts.optJSONObject(i);
                if (pr == null) continue;
                if (!Features.searchMatch(q, pr.optString("title", "") + " " + pr.optString("text", "")))
                    continue;
                Item it = new Item();
                it.section = t("PUSTAKA PROMPT", "PROMPT LIBRARY"); it.kind = "prompt";
                it.label = pr.optString("title", t("Tanpa judul", "Untitled"));
                it.text = pr.optString("text", "");
                it.sub = it.text;
                out.add(it);
            }
        }
        if (Features.searchCategoryVisible(fk, "talk")) {
            JSONArray rooms = Store.talkRooms(this);
            int talkShown = 0;
            for (int ri = 0; ri < rooms.length() && talkShown < 30; ri++) {
                JSONObject room = rooms.optJSONObject(ri);
                if (room == null) continue;
                String roomId = room.optString("id", "room1");
                String roomName = room.optString("name", roomId);
                JSONArray history = Store.talkHistory(this, roomId);
                for (int i = history.length() - 1; i >= 0 && talkShown < 30; i--) {
                    JSONObject m = history.optJSONObject(i);
                    if (m == null) continue;
                    int haySlot = m.optInt("slot", 0);
                    String hay = (haySlot > 0 ? Store.displayName(this, haySlot)
                            : m.optString("from", "")) + " " + m.optString("text", "");
                    if (!Features.searchMatch(q, hay)) continue;
                    talkShown++;
                    Item it = new Item();
                    it.section = t("RIWAYAT TALK", "TALK HISTORY"); it.kind = "talk";
                    it.roomId = roomId;
                    int mSlot = m.optInt("slot", 0);
                    it.label = (mSlot > 0 ? Store.displayName(this, mSlot)
                            : m.optString("from", "?")) + " · " + roomName;
                    it.sub = Features.formatStamp(m.optLong("at", 0), Store.en(this))
                            + " · " + m.optString("text", "");
                    out.add(it);
                }
            }
        }
        return out;
    }

    private void renderResults(String q, int f, List<Item> items) {
        results.removeAllViews();
        if (q.isEmpty()) {
            results.addView(Ui.emptyState(this, Ui.I_SEARCH,
                    t("Ketik untuk mencari", "Type to search"),
                    t("Satu kolom untuk akun, grup, pustaka prompt, dan isi riwayat Talk semua ruangan.",
                            "One field for accounts, groups, the prompt library, and Talk history in every room."),
                    null, null));
            return;
        }
        String lastSection = "";
        for (Item it : items) {
            if (!it.section.equals(lastSection)) { section(it.section); lastSection = it.section; }
            resultRow(it, q);
        }
        if (items.isEmpty()) {
            // B20: empty state punya jalan keluar.
            results.addView(Ui.emptyState(this, Ui.I_SEARCH,
                    t("Tidak ada hasil", "No results"),
                    f == F_ALL
                            ? t("Tidak ada akun, grup, prompt, atau riwayat Talk yang cocok.",
                                    "No account, group, prompt, or Talk history matches.")
                            : t("Tidak ada hasil pada filter ini. Coba filter Semua.",
                                    "No results in this filter. Try the All filter."),
                    f == F_ALL ? t("Hapus pencarian", "Clear search") : t("Lihat filter Semua", "Show All filter"),
                    v -> {
                        if (f == F_ALL) input.setText("");
                        else { filter = F_ALL; renderChips(); search(input.getText().toString()); }
                    }));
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
    @Override protected void onDestroy() {
        if (debounce != null) ui.removeCallbacks(debounce);
        bg.shutdownNow();
        super.onDestroy();
    }
}
