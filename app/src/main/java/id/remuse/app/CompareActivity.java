package id.remuse.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bandingkan jawaban akun atas pertanyaan yang sama, berdampingan
 * (geser horizontal di HP sempit), tandai terbaik, ekspor Markdown.
 * Sumber: riwayat ruangan Talk (extra room) atau riwayat Broadcast (extra bc_index).
 */
public class CompareActivity extends Activity {
    private String roomId = "";
    private int bcIndex = -1;
    private String bcJobId = "";
    private long bcAt = 0;
    private boolean pinPending = false;
    private String exportMarkdown = "";
    private String t(String id, String en) { return Store.t(this, id, en); }

    /** Satu kelompok pertanyaan + jawaban-jawabannya. */
    static class Group {
        String prompt = "";
        String jobId = "";
        long at = 0;
        List<String[]> answers = new ArrayList<>(); // nama, isi, best(1/0), slot
    }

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
        roomId = saved != null ? saved.getString("room", "")
                : getIntent() == null ? "" : getIntent().getStringExtra("room");
        if (roomId == null) roomId = "";
        bcIndex = saved != null ? saved.getInt("bc_index", -1)
                : getIntent() == null ? -1 : getIntent().getIntExtra("bc_index", -1);
        bcJobId = saved != null ? saved.getString("bc_job_id", "")
                : getIntent() == null ? "" : getIntent().getStringExtra("bc_job_id");
        if (bcJobId == null) bcJobId = "";
        bcAt = saved != null ? saved.getLong("bc_at", 0)
                : getIntent() == null ? 0 : getIntent().getLongExtra("bc_at", 0);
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
        TextView title = Ui.text(this, t("Bandingkan jawaban", "Compare answers"), 17, true);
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
        TextView sub = Ui.muted(this, t("Geser ke samping untuk melihat jawaban akun lain. Tandai yang terbaik dengan bintang.",
                "Swipe sideways to see other accounts' answers. Mark the best with a star."), 13);
        sub.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 8));
        inner.addView(sub);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout content = Ui.col(this);
        content.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 24));
        scroll.addView(content);
        scroll.setFillViewport(true);
        inner.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        List<Group> groups = collect();
        if (groups.isEmpty()) {
            content.addView(Ui.emptyState(this, Ui.I_LAYERS,
                    t("Belum ada jawaban untuk dibandingkan", "No answers to compare yet"),
                    t("Kirim pertanyaan yang sama ke minimal dua akun lewat Talk atau Broadcast (dengan tunggu balasan), lalu bandingkan di sini.",
                            "Send the same question to at least two accounts via Talk or Broadcast (with wait-for-replies), then compare here."),
                    t("Buka Talk", "Open Talk"), v -> {
                        Intent intent = new Intent(this, TalkActivity.class);
                        intent.putExtra("from_app", true);
                        if (!roomId.isEmpty()) intent.putExtra("room", roomId);
                        startActivity(intent);
                    }));
        }
        for (Group g : groups) content.addView(groupCard(g));
        setContentView(root);
        Ui.applyFonts(root); // Inter ke teks yang dibangun langsung
    }

    private List<Group> collect() {
        List<Group> out = new ArrayList<>();
        if (bcIndex >= 0 || !bcJobId.isEmpty()) {
            JSONArray history = Store.bcHistory(this);
            JSONObject h = null;
            // A25: cari per jobId (stabil), indeks hanya cadangan terverifikasi waktu.
            if (!bcJobId.isEmpty()) {
                for (int i = history.length() - 1; i >= 0; i--) {
                    JSONObject cand = history.optJSONObject(i);
                    if (cand != null && bcJobId.equals(cand.optString("jobId", ""))) { h = cand; break; }
                }
            }
            if (h == null && bcIndex >= 0 && bcIndex < history.length()) {
                JSONObject cand = history.optJSONObject(bcIndex);
                if (cand != null && (bcAt == 0 || cand.optLong("at", 0) == bcAt)) h = cand;
            }
            if (h != null) {
                Group g = new Group();
                g.prompt = h.optString("message", "");
                g.jobId = h.optString("jobId", "");
                g.at = h.optLong("at", 0);
                JSONArray results = h.optJSONArray("results");
                if (results != null) for (int i = 0; i < results.length(); i++) {
                    JSONObject r = results.optJSONObject(i);
                    if (r == null || r.optBoolean("skipped", false)) continue;
                    String reply = r.optString("reply", "");
                    int rSlot = r.optInt("slot", 0);
                    g.answers.add(new String[]{rSlot > 0 ? Store.displayName(this, rSlot)
                                    : Store.privacyMode(this) ? t("Akun tersamar", "Masked account")
                                            : r.optString("name", "?"),
                            reply.isEmpty() ? r.optString("detail", "") : reply,
                            r.optBoolean("best", false) ? "1" : "0",
                            String.valueOf(r.optInt("slot", 0))});
                }
                if (g.answers.size() >= 2) out.add(g);
            }
            return out;
        }
        String room = roomId.isEmpty() ? "room1" : roomId;
        JSONArray history = Store.talkHistory(this, room);
        // A25: kunci prompt+jobId; pesan lama tanpa jobId dikelompokkan per
        // prompt + jendela waktu 30 menit, tidak campur lintas waktu.
        Map<String, Group> byKey = new LinkedHashMap<>();
        List<Group> legacy = new ArrayList<>();
        for (int i = 0; i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m == null || m.optInt("slot", 0) <= 0 || m.optBoolean("skipped", false)) continue;
            String prompt = m.optString("prompt", "");
            if (prompt.isEmpty()) continue;
            String jobId = m.optString("jobId", "");
            Group g;
            if (!jobId.isEmpty()) {
                String key = prompt + "\0" + jobId;
                g = byKey.get(key);
                if (g == null) {
                    g = new Group(); g.prompt = prompt; g.jobId = jobId;
                    byKey.put(key, g);
                }
            } else {
                g = null;
                for (Group cand : legacy) {
                    if (cand.prompt.equals(prompt)
                            && Math.abs(m.optLong("at", 0) - cand.at) <= 30 * 60_000L) { g = cand; break; }
                }
                if (g == null) { g = new Group(); g.prompt = prompt; legacy.add(g); }
            }
            g.at = Math.max(g.at, m.optLong("at", 0));
            String slot = String.valueOf(m.optInt("slot", 0));
            g.answers.removeIf(a -> a[3].equals(slot));
            int mSlot = m.optInt("slot", 0);
            g.answers.add(new String[]{mSlot > 0 ? Store.displayName(this, mSlot)
                            : Store.privacyMode(this) ? t("Akun tersamar", "Masked account")
                                    : m.optString("from", "?"), m.optString("text", ""),
                    m.optBoolean("best", false) ? "1" : "0", slot});
        }
        List<Group> all = new ArrayList<>(byKey.values());
        all.addAll(legacy);
        all.sort((a, b) -> Long.compare(b.at, a.at));
        for (Group g : all) if (g.answers.size() >= 2) out.add(g);
        return out;
    }

    private android.view.View groupCard(Group g) {
        LinearLayout card = Ui.cardView(this);
        TextView q = Ui.text(this, g.prompt, 15, true);
        card.addView(q);
        card.addView(Ui.muted(this, Features.formatStamp(g.at, Store.en(this))
                + " · " + Store.countLabel(this, g.answers.size(),
                        "jawaban", "answer", "answers"), 12));
        HorizontalScrollView hscroll = new HorizontalScrollView(this);
        LinearLayout row = Ui.row(this);
        row.setGravity(android.view.Gravity.TOP); // kolom rata atas
        int cardW = Math.min(Ui.dp(this, 300),
                Math.max(Ui.dp(this, 220), Ui.dp(this, Ui.screenWidthDp(this)) - Ui.dp(this, 96)));
        for (String[] a : g.answers) {
            LinearLayout col = Ui.col(this);
            col.setBackground(Ui.glass(this, Ui.R_CARD));
            col.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.gravity = android.view.Gravity.TOP;
            lp.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
            col.setLayoutParams(lp);
            int slot = 0;
            try { slot = Integer.parseInt(a[3]); } catch (Exception ignored) {}
            LinearLayout head = Ui.row(this);
            if (slot > 0) head.addView(Ui.avatar(this, slot, 32));
            String shownName = slot > 0 ? Store.displayName(this, slot) : a[0];
            TextView name = Ui.text(this, ("1".equals(a[2]) ? "★ " : "") + shownName, 14, true);
            name.setPadding(Ui.dp(this, 8), 0, 0, 0);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            head.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(head);
            TextView body = Ui.text(this, a[1], 14, false);
            body.setTextIsSelectable(true);
            col.addView(body);
            final int fSlot = slot;
            boolean isBest = "1".equals(a[2]);
            Button best = Ui.button(this, isBest
                    ? t("Terbaik (terpilih)", "Best (selected)") : t("Tandai terbaik", "Mark as best"), isBest);
            Ui.setIconText(best, Ui.I_STAR, best.getText().toString());
            // B15: status terbaik bukan tombol aktif tanpa efek.
            best.setEnabled(!isBest);
            best.setAlpha(isBest ? 0.45f : 1f);
            best.setSelected(isBest);
            best.setContentDescription(isBest
                    ? t("Jawaban terbaik terpilih", "Selected as best answer")
                    : t("Tandai jawaban ini sebagai terbaik", "Mark this answer as best"));
            best.setOnClickListener(v -> {
                if (bcIndex >= 0 || !bcJobId.isEmpty()) markBestBroadcast(fSlot);
                else markBestTalk(g, fSlot);
                recreate();
            });
            col.addView(best);
            row.addView(col);
        }
        hscroll.addView(row);
        card.addView(hscroll);
        Button export = Ui.button(this, t("Ekspor perbandingan (.md)", "Export comparison (.md)"), false);
        Ui.setIconText(export, Ui.I_EXPORT, t("Ekspor perbandingan (.md)", "Export comparison (.md)"));
        export.setOnClickListener(v -> {
            java.util.List<String[]> exportAnswers = new ArrayList<>();
            for (String[] a : g.answers) {
                int aSlot = 0;
                try { aSlot = Integer.parseInt(a[3]); } catch (Exception ignored) {}
                exportAnswers.add(new String[]{aSlot > 0 ? Store.displayName(this, aSlot)
                        : Store.privacyMode(this) ? t("Akun tersamar", "Masked account") : a[0],
                        a[1], a[2], a[3]});
            }
            exportMarkdown = Features.compareMarkdown(g.prompt,
                    Features.formatStamp(g.at, Store.en(this)), exportAnswers,
                    t("terbaik", "best"));
            Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            create.setType("text/markdown");
            create.putExtra(Intent.EXTRA_TITLE, t("perbandingan-jawaban.md", "answer-comparison.md"));
            create.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(create, 91);
        });
        card.addView(export);
        return card;
    }

    /** Tandai terbaik hanya dalam kelompok prompt+jobId ini (A25). */
    private void markBestTalk(Group g, int slot) {
        String room = roomId.isEmpty() ? "room1" : roomId;
        Store.withLock(this, "talk_" + room + ".json", () -> {
            JSONArray a = Store.talkHistory(this, room);
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.optJSONObject(i);
                if (m == null || !g.prompt.equals(m.optString("prompt", ""))) continue;
                boolean sameGroup = !g.jobId.isEmpty()
                        ? g.jobId.equals(m.optString("jobId", ""))
                        : m.optString("jobId", "").isEmpty()
                                && Math.abs(m.optLong("at", 0) - g.at) <= 30 * 60_000L;
                if (sameGroup) {
                    try { m.put("best", m.optInt("slot", 0) == slot); }
                    catch (Exception ignored) {}
                }
            }
            Store.write(this, "talk_" + room + ".json", a.toString());
        });
    }

    private void markBestBroadcast(int slot) {
        JSONArray history = Store.bcHistory(this);
        JSONObject h = null;
        if (!bcJobId.isEmpty()) {
            for (int i = history.length() - 1; i >= 0; i--) {
                JSONObject cand = history.optJSONObject(i);
                if (cand != null && bcJobId.equals(cand.optString("jobId", ""))) { h = cand; break; }
            }
        }
        if (h == null && bcIndex >= 0 && bcIndex < history.length()) h = history.optJSONObject(bcIndex);
        if (h == null) return;
        if (h == null) return;
        JSONArray results = h.optJSONArray("results");
        if (results != null) for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r != null) try { r.put("best", r.optInt("slot", 0) == slot); } catch (Exception ignored) {}
        }
        Store.write(this, "bc_history.json", history.toString());
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("room", roomId);
        out.putInt("bc_index", bcIndex);
        out.putString("bc_job_id", bcJobId);
        out.putLong("bc_at", bcAt);
    }
    @Override protected void onResume() {
        super.onResume();
        if (!pinPending) {
            pinPending = true;
            if (PinGate.guardOnResume(this, () -> pinPending = false,
                    () -> { pinPending = false; finish(); })) pinPending = false;
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != 91 || result != RESULT_OK || data == null || data.getData() == null) return;
        try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
            if (out != null) out.write(exportMarkdown.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, t("Perbandingan diekspor.", "Comparison exported."),
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, t("Gagal ekspor: ", "Export failed: ") + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }
}
