package id.museku.pro;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Logika murni fitur v1.3.0 — tanpa Android, bisa diuji harness lokal. */
public final class Features {
    private Features() {}

    // --- v1.8.0 Liquid Glass: token permukaan kaca teruji kontras ---
    // Alpha minimum permukaan kaca agar teks >=4,5:1 pada kasus terburuk:
    // terang = kaca putih di atas wallpaper hitam, gelap = kaca gelap
    // di atas wallpaper putih (better-accessibility / ui-ux-pro-max).
    public static final double GLASS_LIGHT_ALPHA_MIN = 0.72;
    public static final double GLASS_DARK_ALPHA_MIN = 0.65;
    /** Muted terang khusus glass (lebih gelap dari MUTED_LIGHT D1). */
    public static final int GLASS_MUTED_LIGHT = 0x544336;
    /** Aksen teks terang khusus glass (violet pekat, lolos di atas kaca). */
    public static final int GLASS_ACCENT_LIGHT = 0x4C1D95;

    /** Komposit warna fg (RGB) dengan alpha 0..1 di atas bg (RGB). */
    public static int composite(int fgRgb, double alpha, int bgRgb) {
        double a = Math.max(0.0, Math.min(1.0, alpha));
        int r = (int) Math.round(a * ((fgRgb >> 16) & 0xFF) + (1 - a) * ((bgRgb >> 16) & 0xFF));
        int g = (int) Math.round(a * ((fgRgb >> 8) & 0xFF) + (1 - a) * ((bgRgb >> 8) & 0xFF));
        int b = (int) Math.round(a * (fgRgb & 0xFF) + (1 - a) * (bgRgb & 0xFF));
        return (r << 16) | (g << 8) | b;
    }
    /** Rasio kontras WCAG dua warna RGB. */
    public static double contrastRatio(int rgb1, int rgb2) {
        double l1 = luminance(rgb1), l2 = luminance(rgb2);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }
    private static double luminance(int rgb) {
        return 0.2126 * channel((rgb >> 16) & 0xFF)
                + 0.7152 * channel((rgb >> 8) & 0xFF)
                + 0.0722 * channel(rgb & 0xFF);
    }
    // --- v1.9.0 Liquid Glass cair ala iOS: matematika gerak murni ---
    // Apple-design: spring interruptible; better-motion: nilai eksak.
    public static double liquidClamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }
    /** Fase sheen specular 0..1: diam di posisi kini, bergeser searah
     *  sentuhan/scroll (deltaPx), terbatas agar kilau tidak keluar kaca. */
    public static double sheenPhase(double current, double deltaPx) {
        return liquidClamp01(liquidClamp01(current) + deltaPx / 480.0);
    }
    /** Jelly tekan: melebar X, memampat Y (squash); lepas kembali 1. */
    public static double jellyScaleX(boolean pressed) { return pressed ? 1.04 : 1.0; }
    public static double jellyScaleY(boolean pressed) { return pressed ? 0.93 : 1.0; }
    /** Stretch indikator nav saat meleleh berpindah: 1 di ujung,
     *  memuncak ~1,28 di tengah perjalanan (sinus). */
    public static double navStretch(double t) {
        double c = liquidClamp01(t);
        return 1.0 + 0.28 * Math.sin(Math.PI * c);
    }
    /** X indikator nav (px) interpolasi sel from->to selebar cellW. */
    public static double navIndicatorX(int from, int to, double cellW, double t) {
        double c = liquidClamp01(t);
        return (from + (to - from) * c) * cellW;
    }
    // --- v1.9.1: geometri highlight tepi lensa (bug goresan v1.9.0) ---
    /** Tinggi pita specular atas (px): menempel tepi atas, memudar ke
     *  bawah, TIDAK pernah melintasi permukaan. Maks 45% tinggi / 56dp. */
    public static double liquidSpecularHeight(double heightPx, double density) {
        if (heightPx <= 0) return 0;
        return Math.min(heightPx * 0.45, 56 * Math.max(0.5, density));
    }
    /** Garis tepi dalam hanya di permukaan tinggi; chip/tombol pendek
     *  cukup satu tepi agar tidak terbaca bingkai ganda. */
    public static boolean liquidInnerEdgeVisible(double heightDp) {
        return heightDp > 72;
    }
    private static double channel(int v) {
        double c = v / 255.0;
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    /** Parse jawaban polling: cari "JAWAB: 2", "Jawaban: B", atau angka/huruf opsi di awal baris. -1 = tak terbaca. */
    public static int parseVote(String reply, int optionCount) {
        if (reply == null || optionCount <= 0) return -1;
        String s = reply.trim();
        Matcher m = Pattern.compile("(?i)(?:JAWAB(?:AN)?|ANSWER)\\s*[:\\-]?\\s*([0-9]+|[A-Za-z])\\b").matcher(s);
        if (m.find()) {
            int idx = tokenIndex(m.group(1));
            if (idx >= 0 && idx < optionCount) return idx;
        }
        // Baris pertama yang isinya hanya nomor/huruf opsi.
        for (String line : s.split("\\R")) {
            String t = line.trim().replaceAll("[.)\\]:]+$", "").trim();
            if (t.matches("[0-9]+|[A-Za-z]")) {
                int idx = tokenIndex(t);
                if (idx >= 0 && idx < optionCount) return idx;
            }
        }
        return -1;
    }
    private static int tokenIndex(String tok) {
        if (tok == null || tok.isEmpty()) return -1;
        if (Character.isDigit(tok.charAt(0))) {
            try { return Integer.parseInt(tok) - 1; } catch (Exception e) { return -1; }
        }
        return Character.toUpperCase(tok.charAt(0)) - 'A';
    }
    public static String pollMessage(String question, List<String> options, boolean en) {
        StringBuilder sb = new StringBuilder();
        sb.append(en ? "POLL: " : "POLLING: ").append(question).append("\n");
        for (int i = 0; i < options.size(); i++)
            sb.append(i + 1).append(". ").append(options.get(i)).append("\n");
        sb.append(en
                ? "Reply with exactly one line in this format: ANSWER: <option number>, then a short reason."
                : "Balas dengan tepat satu baris format: JAWAB: <nomor opsi>, lalu alasan singkat.");
        return sb.toString();
    }
    public static int[] tallyVotes(List<Integer> votes, int optionCount) {
        int[] out = new int[Math.max(0, optionCount)];
        for (int v : votes) if (v >= 0 && v < out.length) out[v]++;
        return out;
    }

    /** Waktu tembak berikutnya untuk jadwal jam:menit (sekali/harian sama: kemunculan berikutnya). */
    public static long nextFireMillis(long now, int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, hour)));
        cal.set(Calendar.MINUTE, Math.max(0, Math.min(59, minute)));
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= now) cal.add(Calendar.DAY_OF_YEAR, 1);
        return cal.getTimeInMillis();
    }

    /** "12.500", "1,2 jt", "300K", "2M", "1.5 million" -> angka token; -1 bila tak terbaca. */
    public static long parseTokens(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toLowerCase(Locale.US).replace("token", "").trim();
        if (s.isEmpty()) return -1;
        double mult = 1;
        if (s.contains("miliar") || s.contains("milyar") || s.contains("billion")
                || s.endsWith("b")) mult = 1_000_000_000;
        else if (s.endsWith("jt") || s.contains("juta") || s.contains("million") || s.endsWith("m")) mult = 1_000_000;
        else if (s.endsWith("rb") || s.contains("ribu") || s.endsWith("k")) mult = 1_000;
        Matcher m = Pattern.compile("[0-9][0-9.,]*").matcher(s);
        if (!m.find()) return -1;
        String num = m.group();
        try {
            if (mult > 1) {
                // 1,2 jt / 1.5m: koma/titik terakhir adalah desimal.
                num = num.replace(".", "X").replace(",", ".").replace("X", ".");
                int lastDot = num.lastIndexOf('.');
                if (lastDot >= 0 && num.length() - lastDot == 4 && mult == 1_000) num = num.replace(".", "");
                return Math.round(Double.parseDouble(num) * mult);
            }
            // Tanpa pengali: titik/koma adalah pemisah ribuan bila diikuti 3 digit.
            String digits = num.replaceAll("[.,](?=\\d{3}\\b)", "").replace(",", ".");
            return Math.round(Double.parseDouble(digits));
        } catch (Exception e) { return -1; }
    }
    public static String formatTokens(long n) { return formatTokens(n, false); }
    /** Format token ikut bahasa: "1,2 jt"/"12,5 rb" (ID) vs "1.2M"/"12.5K" (EN). */
    public static String formatTokens(long n, boolean en) {
        if (n < 0) return "-";
        if (n >= 1_000_000) return trimNum(n / 1_000_000.0, en) + (en ? "M" : " jt");
        if (n >= 1_000) return trimNum(n / 1_000.0, en) + (en ? "K" : " rb");
        return String.valueOf(n);
    }
    private static String trimNum(double v, boolean en) {
        String s = String.format(Locale.US, "%.1f", v);
        if (s.endsWith(".0")) return s.substring(0, s.length() - 2);
        return en ? s : s.replace('.', ',');
    }

    private static final String[] MONTHS_ID = {"Jan", "Feb", "Mar", "Apr", "Mei", "Jun",
            "Jul", "Agu", "Sep", "Okt", "Nov", "Des"};
    private static final String[] MONTHS_EN = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};

    /** Cap waktu gaya lokal: "14 Des 09.32" (ID) / "14 Dec 09:32" (EN); tahun tampil bila beda tahun. */
    public static String formatStamp(long at, boolean en) {
        return formatStamp(at, en, System.currentTimeMillis());
    }
    public static String formatStamp(long at, boolean en, long now) {
        if (at <= 0) return "-";
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(at);
        Calendar n = Calendar.getInstance(); n.setTimeInMillis(now);
        String date = c.get(Calendar.DAY_OF_MONTH) + " "
                + (en ? MONTHS_EN : MONTHS_ID)[c.get(Calendar.MONTH)];
        if (c.get(Calendar.YEAR) != n.get(Calendar.YEAR)) date += " " + c.get(Calendar.YEAR);
        return date + " " + formatClock(c, en);
    }
    private static String formatClock(Calendar c, boolean en) {
        return String.format(Locale.US, en ? "%02d:%02d" : "%02d.%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }
    /** Waktu gelembung Talk: hari ini cukup jam, selain itu tanggal + jam. */
    public static String formatTalkTime(long at, boolean en, long now) {
        if (at <= 0) return "-";
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(at);
        Calendar n = Calendar.getInstance(); n.setTimeInMillis(now);
        boolean today = c.get(Calendar.YEAR) == n.get(Calendar.YEAR)
                && c.get(Calendar.DAY_OF_YEAR) == n.get(Calendar.DAY_OF_YEAR);
        return today ? formatClock(c, en) : formatStamp(at, en, now);
    }

    /** Tujuan impor pertama yang dipakai dua sesi; -1 bila semua beda. */
    public static int firstDuplicate(int[] dest) {
        if (dest == null) return -1;
        for (int i = 0; i < dest.length; i++)
            for (int j = i + 1; j < dest.length; j++)
                if (dest[i] == dest[j]) return dest[i];
        return -1;
    }

    /** Batas tab hangat adaptif dari RAM bebas (byte). */
    public static int adaptiveWarmCap(long availBytes, int hardCap) {
        long mb = availBytes / (1024 * 1024);
        int cap = mb < 700 ? 2 : (mb < 1500 ? 3 : (mb < 2500 ? 4 : hardCap));
        return Math.max(1, Math.min(hardCap, cap));
    }
    public static boolean idleExpired(long lastActive, long now, int idleMinutes) {
        return idleMinutes > 0 && lastActive > 0 && now - lastActive >= idleMinutes * 60_000L;
    }

    // --- v1.4.0: pustaka prompt, rantai, markdown, pencarian, ambang, urutan ---

    /**
     * Isi variabel template per akun tujuan: {nama} {tanggal} {grup}
     * (+ alias Inggris). Satu lintasan (A17): nilai yang disisipkan tidak
     * pernah terisi ulang, jadi nama "A {grup}" tetap apa adanya.
     */
    public static String fillTemplate(String text, String name, String date, String group) {
        if (text == null) return "";
        Matcher m = Pattern.compile("\\{(nama|name|tanggal|date|grup|group)\\}").matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String key = m.group(1);
            String value = key.equals("nama") || key.equals("name") ? name
                    : key.equals("tanggal") || key.equals("date") ? date : group;
            m.appendReplacement(sb, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(sb);
        return sb.toString();
    }
    /** Seperti fillTemplate, tetapi variabel bisa dimatikan pengguna (A27). */
    public static String fillTemplate(String text, String name, String date, String group,
                                      boolean variablesEnabled) {
        if (text == null) return "";
        return variablesEnabled ? fillTemplate(text, name, date, group) : text;
    }
    public static boolean hasVariables(String text) {
        return text != null && (text.contains("{nama}") || text.contains("{tanggal}")
                || text.contains("{grup}") || text.contains("{name}")
                || text.contains("{date}") || text.contains("{group}")
                || text.contains("{hari}") || text.contains("{jam}")
                || text.contains("{kemarin}") || text.contains("{day}")
                || text.contains("{time}") || text.contains("{yesterday}"));
    }

    /** Pisah langkah rantai prompt: baris "---" sebagai pemisah. */
    public static List<String> splitChainSteps(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        StringBuilder cur = new StringBuilder();
        for (String line : text.split("\n")) {
            if (line.trim().equals("---")) {
                if (cur.toString().trim().length() > 0) out.add(cur.toString().trim());
                cur.setLength(0);
            } else cur.append(line).append("\n");
        }
        if (cur.toString().trim().length() > 0) out.add(cur.toString().trim());
        return out;
    }

    /** Dokumen Markdown rapi: judul + entri (pengirim, waktu, isi). */
    public static String markdownDoc(String title, List<String[]> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(title == null ? "" : title.trim()).append("\n\n");
        for (String[] e : entries) {
            sb.append("## ").append(e[0]).append(" — ").append(e[1]).append("\n\n");
            sb.append(e[2] == null ? "" : e[2].trim()).append("\n\n");
        }
        return sb.toString();
    }
    /** Markdown perbandingan jawaban atas satu pertanyaan. */
    public static String compareMarkdown(String question, String when, List<String[]> answers, String bestLabel) {
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(question == null ? "" : question.trim()).append("\n\n");
        if (when != null && !when.isEmpty()) sb.append("_").append(when).append("_\n\n");
        for (String[] a : answers) {
            sb.append("## ").append(a[0]);
            if (a.length > 2 && "1".equals(a[2])) sb.append(" ★ ").append(bestLabel);
            sb.append("\n\n").append(a[1] == null ? "" : a[1].trim()).append("\n\n");
        }
        return sb.toString();
    }

    /** Cocok pencarian: semua kata kueri harus ada di teks (tidak peka huruf). */
    public static boolean searchMatch(String query, String haystack) {
        if (query == null || query.trim().isEmpty()) return false;
        String hay = haystack == null ? "" : haystack.toLowerCase(Locale.US);
        for (String word : query.trim().toLowerCase(Locale.US).split("\\s+"))
            if (!hay.contains(word)) return false;
        return true;
    }

    public static final int LIMIT_NONE = 0, LIMIT_OK = 1, LIMIT_NEAR = 2, LIMIT_OVER = 3;
    /**
     * Keadaan ambang sisa token. limit = ambang sisa minimum yang ditetapkan
     * pengguna; sisa <= limit = melewati, sisa <= limit*1,25 = mendekati.
     * Data tak terbaca / tanpa ambang = LIMIT_NONE (jujur: tidak diketahui).
     */
    public static int limitState(long tokensLeft, long limit) {
        if (limit <= 0 || tokensLeft < 0) return LIMIT_NONE;
        if (tokensLeft <= limit) return LIMIT_OVER;
        if (tokensLeft <= limit + Math.max(1, limit / 4)) return LIMIT_NEAR;
        return LIMIT_OK;
    }

    /** Urutkan slot mengikuti urutan tersimpan; slot baru di belakang sesuai nomor. */
    public static List<Integer> applyOrder(List<Integer> slots, List<Integer> order) {
        List<Integer> out = new ArrayList<>();
        if (order != null) for (int s : order) if (slots.contains(s) && !out.contains(s)) out.add(s);
        List<Integer> rest = new ArrayList<>(slots);
        rest.removeAll(out);
        rest.sort(Integer::compareTo);
        out.addAll(rest);
        return out;
    }
    /** Geser slot satu posisi dalam daftar; kembalikan daftar baru. */
    public static List<Integer> moveInOrder(List<Integer> order, int slot, int dir) {
        List<Integer> out = new ArrayList<>(order);
        int i = out.indexOf(slot);
        int j = i + (dir < 0 ? -1 : 1);
        if (i < 0 || j < 0 || j >= out.size()) return out;
        out.set(i, out.get(j));
        out.set(j, slot);
        return out;
    }

    /** Slot anggota grup dari daftar "slot:groupId" — dipakai filter/target. */
    public static List<Integer> groupMembers(List<String> slotGroups, String groupId) {
        List<Integer> out = new ArrayList<>();
        if (groupId == null || groupId.isEmpty()) return out;
        for (String e : slotGroups) {
            int i = e.indexOf(':');
            if (i > 0 && groupId.equals(e.substring(i + 1))) {
                try { out.add(Integer.parseInt(e.substring(0, i))); } catch (Exception ignored) {}
            }
        }
        return out;
    }

    // ===== v1.5.0: logika murni upgrade =====

    /**
     * Tembakan berikutnya jadwal mingguan. daysMonFirst[0]=Senin..[6]=Minggu.
     * Semua false / null = perilaku harian (kemunculan jam:menit berikutnya).
     */
    public static long nextWeeklyFireMillis(long now, int hour, int minute, boolean[] daysMonFirst) {
        boolean any = false;
        if (daysMonFirst != null) for (boolean d : daysMonFirst) if (d) { any = true; break; }
        if (!any) return nextFireMillis(now, hour, minute);
        for (int add = 0; add <= 7; add++) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(now);
            cal.add(Calendar.DAY_OF_YEAR, add);
            int dow = cal.get(Calendar.DAY_OF_WEEK); // 1=Minggu..7=Sabtu
            int monFirst = (dow + 5) % 7;            // 0=Senin..6=Minggu
            if (monFirst >= daysMonFirst.length || !daysMonFirst[monFirst]) continue;
            cal.set(Calendar.HOUR_OF_DAY, Math.max(0, Math.min(23, hour)));
            cal.set(Calendar.MINUTE, Math.max(0, Math.min(59, minute)));
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            if (cal.getTimeInMillis() > now) return cal.getTimeInMillis();
        }
        return nextFireMillis(now, hour, minute);
    }

    /** Indeks proxy berikutnya secara bergilir; count<=1 tetap 0. */
    public static int rotateProxyIndex(int current, int count) {
        if (count <= 1) return 0;
        return ((current % count) + count + 1) % count;
    }
    /** Proxy sehat berikutnya sesudah current (melingkar); -1 bila tidak ada yang sehat. */
    public static int nextHealthyProxy(int current, boolean[] healthy) {
        if (healthy == null || healthy.length == 0) return -1;
        for (int step = 1; step <= healthy.length; step++) {
            int i = ((current + step) % healthy.length + healthy.length) % healthy.length;
            if (healthy[i]) return i;
        }
        return -1;
    }

    /**
     * Skor kesehatan sesi 0..100 dari sinyal yang benar-benar terbaca aplikasi:
     * tertaut, tidak kedaluwarsa, hangat, proxy (1 sehat, 0 gagal, -1 tak diketahui),
     * keadaan ambang token. Akun belum tertaut = 0.
     */
    public static int healthScore(boolean used, boolean expired, boolean warm,
                                  int proxyState, int limitState) {
        return healthScore(used, expired, true, warm, proxyState, limitState);
    }
    /**
     * Skor jujur (A24): sinyal yang belum/tidak diketahui memberi 0 poin,
     * bukan poin netral — skor tinggi hanya dari sinyal yang terbukti baik.
     * sessionChecked=false berarti kedaluwarsa belum pernah diperiksa.
     */
    public static int healthScore(boolean used, boolean expired, boolean sessionChecked,
                                  boolean warm, int proxyState, int limitState) {
        if (!used) return 0;
        int score = 30;                       // tertaut
        if (sessionChecked && !expired) score += 30; // sesi terbukti hidup
        if (warm) score += 10;                // tab hangat
        if (proxyState == 1) score += 10;     // proxy sehat / tidak perlu proxy
        else if (proxyState == 0) score -= 10;
        // proxyState -1 (belum dicek): 0 poin.
        if (limitState == LIMIT_OK) score += 20;
        else if (limitState == LIMIT_NEAR) score += 8;
        else if (limitState == LIMIT_OVER) score -= 6;
        // LIMIT_NONE (belum diketahui): 0 poin.
        if (expired) score = Math.min(score, 35); // sesi mati: skor memang rendah
        return Math.max(0, Math.min(100, score));
    }
    /** Jumlah sinyal kesehatan yang benar-benar diketahui (0..4), untuk label jujur. */
    public static int healthKnownSignals(boolean sessionChecked, int proxyState, int limitState) {
        int n = 1; // tertaut selalu diketahui pemanggil
        if (sessionChecked) n++;
        if (proxyState >= 0) n++;
        if (limitState != LIMIT_NONE) n++;
        return n;
    }

    /**
     * Sel CSV RFC4180 + netralisasi formula injection (A24): sel yang diawali
     * = + - @ (sesudah spasi/tab) diberi awalan apostrof agar spreadsheet
     * tidak menjalankannya sebagai rumus.
     */
    public static String csvCell(String v) {
        if (v == null) return "";
        String out = v;
        String trimmed = v.replaceFirst("^[ \\t]+", "");
        if (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0) out = "'" + v;
        if (out.contains(",") || out.contains("\"") || out.contains("\n") || out.contains("\r"))
            return "\"" + out.replace("\"", "\"\"") + "\"";
        return out;
    }
    /** Dokumen CSV dari baris-baris sel, pemisah CRLF. */
    public static String usageCsv(List<String[]> rows) {
        StringBuilder sb = new StringBuilder();
        if (rows != null) for (String[] row : rows) {
            for (int i = 0; i < row.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(csvCell(row[i]));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    /**
     * Kata mention yang sedang diketik: teks sesudah '@' terakhir sebelum kursor
     * bila belum ada spasi; null bila tidak sedang mengetik mention.
     */
    public static String mentionQuery(String text, int cursor) {
        if (text == null) return null;
        int end = Math.max(0, Math.min(cursor, text.length()));
        int at = text.lastIndexOf('@', end - 1);
        if (at < 0) return null;
        String partial = text.substring(at + 1, end);
        if (partial.contains(" ") || partial.contains("\n")) return null;
        return partial;
    }
    /** Saran mention: nama yang mengandung kueri (tidak peka huruf), urutan asli. */
    public static List<String> mentionSuggestions(String query, List<String> names) {
        List<String> out = new ArrayList<>();
        String q = query == null ? "" : query.toLowerCase(Locale.US);
        if (names != null) for (String n : names)
            if (n != null && n.toLowerCase(Locale.US).contains(q)) out.add(n);
        return out;
    }

    /** Indeks versi tertua yang harus dihapus agar tersisa maks max (daftar tertua->terbaru). */
    public static List<Integer> pruneIndices(int count, int max) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < count - Math.max(0, max); i++) out.add(i);
        return out;
    }

    /** Kunci otomatis jatuh tempo? minutes<=0 = mati. */
    public static boolean autoLockDue(long backgroundAt, long now, int minutes) {
        return minutes > 0 && backgroundAt > 0 && now - backgroundAt >= minutes * 60_000L;
    }

    /** Rentang [awal,akhir) tiap kata kueri di teks, untuk sorotan pencarian. */
    public static List<int[]> highlightRanges(String query, String text) {
        List<int[]> out = new ArrayList<>();
        if (query == null || text == null) return out;
        String hay = text.toLowerCase(Locale.US);
        for (String word : query.trim().toLowerCase(Locale.US).split("\\s+")) {
            if (word.isEmpty()) continue;
            int i = 0;
            while ((i = hay.indexOf(word, i)) >= 0) {
                out.add(new int[]{i, i + word.length()});
                i += word.length();
            }
        }
        out.sort((x, y) -> Integer.compare(x[0], y[0]));
        return out;
    }
    /** Filter kategori pencarian global: "all" menampilkan semua. */
    public static boolean searchCategoryVisible(String filter, String category) {
        return filter == null || "all".equals(filter) || filter.equals(category);
    }

    // ===== v1.6.0: logika murni audit menyeluruh =====

    /** Jeda sesudah gagal PIN beruntun (A2): 3x=5dtk, lalu dobel, maks 15 menit. */
    public static long pinLockoutMillis(int consecutiveFailures) {
        if (consecutiveFailures < 3) return 0;
        long delay = 5_000L << Math.min(8, consecutiveFailures - 3);
        return Math.min(900_000L, delay);
    }
    /** Iterasi KDF dari berkas tidak dipercaya mentah (A16): clamp 10rb..2jt. */
    public static int clampIterations(int iterations) {
        return Math.max(10_000, Math.min(2_000_000, iterations));
    }
    /** Backoff backup otomatis sesudah gagal (A6): 15mnt, 1jam, 3jam, maks 6jam. */
    public static long backupBackoffMillis(int consecutiveFailures) {
        if (consecutiveFailures <= 0) return 0;
        long[] steps = {900_000L, 3_600_000L, 10_800_000L, 21_600_000L};
        return steps[Math.min(steps.length - 1, consecutiveFailures - 1)];
    }
    /** Bentuk jamak sederhana ID/EN (B12): EN 1=singular, selain itu plural. */
    public static String plural(long n, boolean en, String singular, String pluralForm) {
        if (!en) return singular; // Bahasa Indonesia tidak mengubah bentuk kata benda.
        return n == 1 ? singular : pluralForm;
    }
    /** Derajat rotasi dari nilai orientasi EXIF (A20); 0 bila normal/tak dikenal. */
    public static int exifRotationDegrees(int orientation) {
        switch (orientation) {
            case 3: return 180;
            case 6: return 90;
            case 8: return 270;
            default: return 0;
        }
    }
    // ===== v1.7.0 jalur A: privasi, jeda acak, kuota, variabel dinamis, ekspor =====

    /** Nama samaran mode privasi: slot 1..20 -> "Akun A".."Akun T" / "Account A".. (clamp). */
    public static String maskedName(int slot, boolean en) {
        int s = Math.max(1, Math.min(20, slot));
        return (en ? "Account " : "Akun ") + (char) ('A' + s - 1);
    }

    /**
     * Jeda acak milidetik dalam [minSec,maxSec] detik. min>max ditukar,
     * negatif dianggap 0, rand01 di-clamp 0..1 (NaN = 0).
     */
    public static long randomDelayMillis(int minSec, int maxSec, double rand01) {
        int lo = Math.max(0, Math.min(minSec, maxSec));
        int hi = Math.max(0, Math.max(minSec, maxSec));
        double r = Double.isNaN(rand01) ? 0 : Math.max(0, Math.min(1, rand01));
        return lo * 1000L + Math.round(r * (hi - lo) * 1000.0);
    }

    /** Kuota kiriman harian tercapai? limit<=0 = tanpa kuota (tidak pernah tercapai). */
    public static boolean quotaReached(int usedToday, int limit) {
        return limit > 0 && usedToday >= limit;
    }

    /** Kunci hari lokal "yyyy-MM-dd" untuk reset harian (kuota/ringkasan). */
    public static String dayKey(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static final String[] DAYS_ID = {"Minggu", "Senin", "Selasa", "Rabu",
            "Kamis", "Jumat", "Sabtu"};
    private static final String[] DAYS_EN = {"Sunday", "Monday", "Tuesday", "Wednesday",
            "Thursday", "Friday", "Saturday"};

    /** Tanggal saja tanpa jam: "13 Des" (ID) / "13 Dec" (EN); tahun bila beda tahun. */
    public static String formatDateOnly(long at, boolean en, long now) {
        if (at <= 0) return "-";
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(at);
        Calendar n = Calendar.getInstance(); n.setTimeInMillis(now);
        String date = c.get(Calendar.DAY_OF_MONTH) + " "
                + (en ? MONTHS_EN : MONTHS_ID)[c.get(Calendar.MONTH)];
        if (c.get(Calendar.YEAR) != n.get(Calendar.YEAR)) date += " " + c.get(Calendar.YEAR);
        return date;
    }

    /**
     * Isi variabel dinamis waktu: {hari}/{day} nama hari lokal,
     * {jam}/{time} "HH.mm" (ID) / "HH:mm" (EN),
     * {kemarin}/{yesterday} TANGGAL kemarin saja tanpa jam (A17).
     * Variabel lain dibiarkan apa adanya.
     */
    public static String fillDynamicVars(String text, long now, boolean en) {
        if (text == null) return "";
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        String day = (en ? DAYS_EN : DAYS_ID)[c.get(Calendar.DAY_OF_WEEK) - 1];
        Calendar y = Calendar.getInstance();
        y.setTimeInMillis(now);
        y.add(Calendar.DAY_OF_YEAR, -1); // aman lintas DST/bulan/tahun
        String yesterday = formatDateOnly(y.getTimeInMillis(), en, now);
        return text.replace("{hari}", day).replace("{day}", day)
                .replace("{jam}", formatClock(c, en)).replace("{time}", formatClock(c, en))
                .replace("{kemarin}", yesterday).replace("{yesterday}", yesterday);
    }

    /**
     * Satu-satunya urutan pengisian variabel untuk pratinjau DAN kiriman
     * (A17): variabel dinamis waktu dulu, lalu template per akun — nama
     * akun yang kebetulan memuat pola variabel tidak ikut terisi.
     * Pratinjau dan kiriman wajib memakai fungsi ini agar hasilnya sama.
     */
    public static String fillAllVars(String text, String name, String date, String group,
                                     long now, boolean en, boolean variablesEnabled) {
        if (text == null) return "";
        if (!variablesEnabled) return text;
        return fillTemplate(fillDynamicVars(text, now, en), name, date, group);
    }

    /**
     * Satu baris ringkasan harian per akun, mis. "Akun A: 3 kiriman hari ini
     * (kuota 10)"; kuota<=0 = bagian kuota tidak ditampilkan.
     */
    public static String summaryLine(String name, int sendsToday, int quota, boolean en) {
        StringBuilder sb = new StringBuilder();
        sb.append(name == null ? "" : name).append(": ").append(Math.max(0, sendsToday)).append(' ')
                .append(en ? plural(sendsToday, true, "send", "sends") + " today"
                        : "kiriman hari ini");
        if (quota > 0) sb.append(en ? " (quota " : " (kuota ").append(quota).append(')');
        return sb.toString();
    }

    /**
     * Allowlist kunci settings.json yang aman diekspor/diimpor sebagai
     * pengaturan. Apa pun berbau PIN/password/token/cookie/sesi/proxy
     * ditolak lebih dulu, walau cocok awalan yang diizinkan.
     * Kunci baru jalur lain: pakai awalan delay_/jeda_/quota_/kuota_/
     * summary_/ringkasan_/threshold_/ambang_/daily_/privacy_ agar ikut.
     */
    public static boolean settingsKeyAllowed(String key) {
        if (key == null || key.isEmpty()) return false;
        String k = key.toLowerCase(Locale.US);
        String[] denied = {"pin", "password", "passwd", "_pw", "token", "cookie",
                "session", "secret", "proxy", "auth", "credential", "salt", "hash",
                "backup_tree", "backup_last", "backup_next", "background_at"};
        for (String d : denied) if (k.contains(d)) return false;
        String[] exact = {"theme", "lang", "layout", "wallpaper", "privacy_mode", "liquid_glass",
                "template_vars", "ram_saver", "ram_idle_min", "keepalive",
                "usage_auto", "usage_auto_min", "acc_notify", "backup_interval",
                "bc_delay_min", "bc_delay_max", "send_limit_day", "offline_retry_max", "send_mode"};
        for (String e : exact) if (e.equals(k)) return true;
        String[] prefixes = {"delay_", "jeda_", "quota_", "kuota_", "summary_",
                "ringkasan_", "threshold_", "ambang_", "daily_", "privacy_"};
        for (String p : prefixes) if (k.startsWith(p)) return true;
        return false;
    }

    /** Kunci dedup job (A34): mode+pesan+target terurut+lampiran. */
    public static String jobDedupKey(String mode, String message, List<Integer> targets,
                                     String attach) {
        List<Integer> sorted = targets == null ? new ArrayList<>() : new ArrayList<>(targets);
        sorted.sort(Integer::compareTo);
        return (mode == null ? "" : mode) + "\u0001" + (message == null ? "" : message)
                + "\u0001" + sorted + "\u0001" + (attach == null ? "" : attach);
    }

    // ===== v1.9.2: logika murni audit KMB (A1-A20 jalur inti) =====

    /**
     * A1: slot hanya boleh dipulihkan flag tertautnya bila ada BUKTI
     * pernah login (flag everLogin yang dihapus saat reset). Metadata
     * semata (nama/grup/tag/catatan/avatar) bukan bukti: slot yang
     * direset memang masih bermetadata.
     */
    public static boolean slotRecoverable(boolean used, boolean resetPending,
                                          boolean everLoggedIn) {
        return !used && !resetPending && everLoggedIn;
    }

    /** A2/A4: target job dibersihkan — dedup, rentang 1..slotTotal, urutan asli. */
    public static List<Integer> dedupTargets(List<Integer> targets, int slotTotal) {
        List<Integer> out = new ArrayList<>();
        if (targets != null) for (Integer s : targets)
            if (s != null && s >= 1 && s <= slotTotal && !out.contains(s)) out.add(s);
        return out;
    }

    public static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
    public static long clampLong(long v, long lo, long hi) {
        return Math.max(lo, Math.min(hi, v));
    }
    /** Potong teks ke maks max karakter; null = "". */
    public static String capText(String text, int max) {
        if (text == null) return "";
        return text.length() > max ? text.substring(0, Math.max(0, max)) : text;
    }

    // A4/A20: batas impor pengaturan.
    public static final int IMPORT_GROUPS_MAX = 50;
    public static final int IMPORT_SCHEDULES_MAX = 50;
    public static final int IMPORT_NAME_MAX = 80;
    public static final int IMPORT_MESSAGE_MAX = 20_000;
    public static final int DELAY_MAX_SEC = 600;

    /**
     * A20: array impor kosong/tak-valid tidak boleh menghapus data yang
     * ada. Penggantian hanya bila ada entri valid, atau data lama memang
     * kosong (tidak ada yang hilang).
     */
    public static boolean importArrayShouldReplace(int existingCount, int incomingValidCount) {
        return incomingValidCount > 0 || existingCount <= 0;
    }

    /** Nama berkas lampiran pola aplikasi sendiri: attach_<angka>_<hex>.jpg. */
    public static boolean isAttachFileName(String name) {
        return name != null && name.matches("attach_[0-9]+_[0-9a-fA-F]+\\.jpg");
    }

    /**
     * A4: sanitasi satu nilai pengaturan dari berkas impor. Kembalikan
     * nilai bersih yang aman diterapkan, atau null bila harus ditolak.
     * Angka di-clamp ke rentang waras (jeda raksasa tidak mengunci
     * antrean), enum tak dikenal ditolak, boolean dinormalkan 0/1, dan
     * impor tidak pernah mematikan mode privasi yang sedang aktif.
     */
    public static String sanitizeImportedSetting(String key, String value, String currentValue) {
        if (!settingsKeyAllowed(key) || value == null) return null;
        String k = key.toLowerCase(Locale.US);
        String v = value.trim();
        // Angka dengan rentang eksplisit per kunci.
        int[] range = null;
        switch (k) {
            case "bc_delay_min": case "bc_delay_max": range = new int[]{0, DELAY_MAX_SEC}; break;
            case "send_limit_day": range = new int[]{0, 1000}; break;
            case "offline_retry_max": range = new int[]{0, 10}; break;
            case "ram_idle_min": range = new int[]{1, 1440}; break;
            case "usage_auto_min": range = new int[]{5, 1440}; break;
            case "daily_summary_hour": range = new int[]{0, 23}; break;
            case "daily_summary_minute": range = new int[]{0, 59}; break;
            default:
                if (k.startsWith("delay_") || k.startsWith("jeda_"))
                    range = new int[]{0, DELAY_MAX_SEC};
                else if (k.startsWith("quota_") || k.startsWith("kuota_"))
                    range = new int[]{0, 1000};
                else if (k.startsWith("threshold_") || k.startsWith("ambang_"))
                    range = new int[]{0, 1_000_000_000};
        }
        if (range != null) {
            try {
                long n = Long.parseLong(v);
                return String.valueOf(clampLong(n, range[0], range[1]));
            } catch (Exception e) { return null; }
        }
        // Enum tertutup.
        if (k.equals("lang")) return (v.equals("id") || v.equals("en")) ? v : null;
        if (k.equals("send_mode"))
            return (v.equals("reliable") || v.equals("background")) ? v : null;
        if (k.equals("backup_interval"))
            return (v.equals("off") || v.equals("daily") || v.equals("weekly")) ? v : null;
        if (k.equals("theme") || k.equals("layout"))
            return v.matches("[A-Za-z0-9_\\-]{1,32}") ? v : null;
        // Saklar boolean.
        boolean boolKey = k.equals("privacy_mode") || k.equals("liquid_glass")
                || k.equals("template_vars") || k.equals("ram_saver")
                || k.equals("keepalive") || k.equals("usage_auto")
                || k.equals("acc_notify") || k.equals("daily_summary_on")
                || k.startsWith("privacy_");
        if (boolKey) {
            String norm = v.equals("1") || v.equalsIgnoreCase("true") ? "1"
                    : v.equals("0") || v.equalsIgnoreCase("false") ? "0" : null;
            if (norm == null) return null;
            // Impor tidak boleh melemahkan privasi yang sedang aktif.
            if (k.equals("privacy_mode") && "1".equals(currentValue) && norm.equals("0"))
                return null;
            return norm;
        }
        // Sisanya (mis. wallpaper): teks pendek tanpa karakter kontrol.
        int max = k.equals("wallpaper") ? 2000 : 200;
        if (v.length() > max) return null;
        for (int i = 0; i < v.length(); i++)
            if (v.charAt(i) < 0x20) return null;
        return v;
    }

    // --- A7: klasifikasi jaringan ---
    public static final int NET_OFFLINE = 0;     // tidak ada jaringan
    public static final int NET_UNVALIDATED = 1; // ada internet, belum tervalidasi
    public static final int NET_VALIDATED = 2;   // internet terbukti jalan
    public static final int NET_UNKNOWN = 3;     // keadaan tak terbaca sistem
    public static final int NET_CAPTIVE = 4;     // captive portal (login Wi-Fi)

    /** Klasifikasi dari kapabilitas NetworkCapabilities. */
    public static int classifyNetwork(boolean hasNetwork, boolean hasInternet,
                                      boolean validated, boolean captivePortal) {
        if (!hasNetwork || !hasInternet) return NET_OFFLINE;
        if (captivePortal) return NET_CAPTIVE;
        return validated ? NET_VALIDATED : NET_UNVALIDATED;
    }
    /**
     * Boleh mencoba kirim sekarang? Captive/belum-tervalidasi TIDAK:
     * kiriman masuk antrean offline, bukan dibakar ke portal login.
     * Keadaan tak terbaca tidak memblokir (pemeriksaan gagal bukan bukti
     * offline; kegagalan nyata tetap dilaporkan jalur kirim).
     */
    public static boolean networkUsableForSend(int state) {
        return state == NET_VALIDATED || state == NET_UNKNOWN;
    }
    /**
     * Hasil gagal ini layak antre ulang karena jaringan? Hanya bila belum
     * terklik, tidak tidak-pasti, tidak dilewati, dan jaringan memang
     * tidak usable (offline/captive/belum tervalidasi) saat diperiksa.
     */
    public static boolean networkFailureRetryable(boolean ok, boolean clicked,
                                                  boolean uncertain, boolean skipped,
                                                  int netState) {
        return !ok && !clicked && !uncertain && !skipped
                && (netState == NET_OFFLINE || netState == NET_CAPTIVE
                        || netState == NET_UNVALIDATED);
    }

    // --- A8: jurnal inflight flush antrean offline ---
    public static final int INFLIGHT_DROP = 0;    // job sudah ada: buang jurnal
    public static final int INFLIGHT_WAIT = 1;    // klaim segar: tunggu flush berikut
    public static final int INFLIGHT_REQUEUE = 2; // klaim basi tanpa job: antre ulang
    public static final long INFLIGHT_STALE_MS = 120_000;

    /**
     * Keputusan pemulihan entri inflight sesudah proses mati di tengah
     * flush: job identik masih antre/berjalan = sudah terantre (buang
     * jurnal, anti-dobel); klaim segar tanpa job = mungkin flush lain
     * sedang jalan (tunggu); klaim basi tanpa job = proses mati sebelum
     * job masuk antrean (antre ulang, anti-hilang).
     */
    public static int inflightOfflineAction(boolean hasDuplicateJob, long claimAgeMs) {
        if (hasDuplicateJob) return INFLIGHT_DROP;
        return claimAgeMs >= INFLIGHT_STALE_MS ? INFLIGHT_REQUEUE : INFLIGHT_WAIT;
    }

    // --- A9: urutan langkah rantai ---
    public static final int STEP_PENDING = 0;
    public static final int STEP_OK = 1;
    public static final int STEP_FAILED = 2;
    public static final int STEP_SKIPPED = 3;

    /** Indeks langkah pertama yang gagal/dilewati; -1 bila semua ok/belum jalan. */
    public static int chainFirstBlockedStep(int[] outcomes) {
        if (outcomes == null) return -1;
        for (int i = 0; i < outcomes.length; i++)
            if (outcomes[i] == STEP_FAILED || outcomes[i] == STEP_SKIPPED) return i;
        return -1;
    }
    /**
     * Langkah boleh jalan hanya bila SEMUA langkah sebelumnya untuk akun
     * itu ok. Sesudah satu langkah gagal (mis. offline), langkah berikut
     * ditahan walau koneksi pulih — kalau tidak, urutan rantai terbalik.
     */
    public static boolean chainStepMayRun(int[] outcomes, int stepIndex) {
        if (outcomes == null || stepIndex < 0) return false;
        for (int i = 0; i < stepIndex && i < outcomes.length; i++)
            if (outcomes[i] != STEP_OK) return false;
        return true;
    }
    /**
     * Indeks langkah yang harus masuk antrean coba-ulang, berurutan: dari
     * langkah terblokir pertama sampai langkah terakhir rantai.
     */
    public static List<Integer> chainRetryStepIndices(int[] outcomes, int totalSteps) {
        List<Integer> out = new ArrayList<>();
        int first = chainFirstBlockedStep(outcomes);
        if (first < 0) return out;
        for (int i = first; i < totalSteps; i++) out.add(i);
        return out;
    }

    // --- A12: kuota kiriman harian ---
    /**
     * Kiriman ini menghitung kuota? Terverifikasi, sudah terklik, atau
     * tidak-pasti (pesan kemungkinan terkirim) semuanya menghitung —
     * bukan hanya yang terverifikasi. Gagal sebelum klik dan dilewati
     * tidak menghitung.
     */
    public static boolean sendCountsTowardQuota(boolean ok, boolean clicked,
                                                boolean uncertain, boolean skipped) {
        return !skipped && (ok || clicked || uncertain);
    }

    // --- A13: kesehatan selector dua probe + kedaluwarsa ---
    public static final int SELECTOR_UNKNOWN = 0;
    public static final int SELECTOR_HEALTHY = 1; // detect + send probe ok, segar
    public static final int SELECTOR_PARTIAL = 2; // detect ok, send belum terbukti
    public static final int SELECTOR_BROKEN = 3;  // salah satu probe gagal
    public static final int SELECTOR_STALE = 4;   // catatan kedaluwarsa
    public static final long SELECTOR_FRESH_MS = 24L * 3600_000;

    /**
     * Keadaan kesehatan selector dari dua probe (detectState/sendState:
     * 1 ok, 0 gagal, -1 belum diprobe) dan umur catatan. Sehat penuh
     * butuh KEDUA probe ok — kolom chat terdeteksi saja bukan bukti
     * tombol kirim bekerja (positif palsu A13). Catatan >24 jam basi.
     */
    public static int selectorHealthState(int detectState, int sendState, long ageMs) {
        if (detectState < 0 && sendState < 0) return SELECTOR_UNKNOWN;
        if (ageMs > SELECTOR_FRESH_MS) return SELECTOR_STALE;
        if (detectState == 0 || sendState == 0) return SELECTOR_BROKEN;
        if (detectState == 1 && sendState == 1) return SELECTOR_HEALTHY;
        return SELECTOR_PARTIAL;
    }

    // --- A15: catatan + riwayat event per akun ---
    public static final int NOTE_MAX = 500;
    public static final int SLOT_EVENTS_PER_SLOT_MAX = 50;
    public static final int EVENT_DETAIL_MAX = 300;

    /** Label manusiawi tipe event slot; kode internal tidak tampil mentah. */
    public static String slotEventLabel(String type, boolean en) {
        if (type == null) type = "";
        switch (type) {
            case "reset": return en ? "Account reset" : "Akun direset";
            case "auth": return en ? "Sign-in started" : "Login dimulai";
            case "auth_fail": return en ? "Sign-in problem" : "Login bermasalah";
            case "login": return en ? "Signed in" : "Login terdeteksi";
            case "expired": return en ? "Session expired" : "Sesi kedaluwarsa";
            case "proxy_fail": return en ? "Proxy failed" : "Proxy gagal";
            case "proxy_ok": return en ? "Proxy OK" : "Proxy sehat";
            case "send": return en ? "Message sent" : "Pesan terkirim";
            case "send_fail": return en ? "Send failed" : "Kirim gagal";
            case "quota": return en ? "Daily quota reached" : "Kuota harian tercapai";
            case "selector": return en ? "Page check" : "Pemeriksaan halaman";
            default: return en ? "Other event" : "Kejadian lain";
        }
    }

    // --- v1.9.3 jalur login: klasifikasi navigasi slot akun ---
    // Frame utama WebView slot hanya boleh memuat Muse sendiri atau host
    // OAuth resmi penyedia login Muse; sisanya browser eksternal, dan
    // skema berbahaya diblokir (bukan diteruskan jadi intent).
    public static final int NAV_MUSE = 1;     // muse.ai / www.muse.ai
    public static final int NAV_AUTH = 2;     // host OAuth resmi (tanpa bridge)
    public static final int NAV_EXTERNAL = 3; // browser eksternal / aplikasi lain
    public static final int NAV_BLOCKED = 4;  // skema berbahaya: jangan ke mana-mana

    /** Normalisasi host: huruf kecil, titik akhir dibuang; "" bila bentuknya tak sah. */
    public static String normalizeHost(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase(Locale.US);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        // Bentuk tak sah tidak pernah dipercaya: userinfo, spasi, persen,
        // label kosong, atau karakter di luar [a-z0-9.-].
        if (h.isEmpty() || h.startsWith(".") || h.startsWith("-")
                || h.contains("..") || !h.matches("[a-z0-9][a-z0-9.-]*[a-z0-9]|[a-z0-9]"))
            return "";
        for (String label : h.split("\\."))
            if (label.isEmpty() || label.startsWith("-") || label.endsWith("-")) return "";
        return h;
    }

    /** Host Muse sendiri — satu-satunya yang boleh memakai bridge JS. */
    public static boolean isMuseHost(String host) {
        String h = normalizeHost(host);
        return h.equals("muse.ai") || h.equals("www.muse.ai");
    }

    /** Bridge JS hanya di https muse.ai/www.muse.ai; host auth tidak pernah. */
    public static boolean bridgeAllowed(String scheme, String host) {
        return scheme != null && scheme.equalsIgnoreCase("https") && isMuseHost(host);
    }

    /**
     * Host OAuth resmi penyedia login Muse (https saja, dicek pemanggil).
     * Facebook: apex + subdomain *.facebook.com karena alur dialog/redirect/
     * checkpoint berpindah antar www/m/web/l/lm/accountscenter/business dan
     * facebook.com/aymh/redirect — semuanya domain terdaftar milik Meta,
     * bridge dicabut dan izin kamera/mikrofon tetap ditolak di sana.
     * Google: accounts.google.com + accounts.youtube.com (SetSID lintas
     * properti Google) + www.google.com khusus path /accounts/ saja;
     * subdomain google.com lain (mail, drive, search) tetap eksternal.
     * Apple persis appleid.apple.com. Clerk/auth Muse yang sudah ada
     * (auth/login/clerk.muse.ai) + Microsoft/GitHub-login lama dipertahankan.
     * Pencocokan subdomain memakai batas titik: evilfacebook.com dan
     * facebook.com.evil.com tidak pernah lolos.
     */
    public static boolean isAuthHost(String host, String path) {
        String h = normalizeHost(host);
        if (h.isEmpty()) return false;
        String p = path == null ? "" : path;
        if (h.equals("facebook.com") || h.endsWith(".facebook.com")) return true;
        if (h.equals("facebook.net") || h.endsWith(".facebook.net")) return true;
        if (h.equals("meta.com") || h.endsWith(".meta.com")) return true;
        if (h.equals("instagram.com") || h.endsWith(".instagram.com")) return true;
        // Subdomain Muse lain (accounts./auth./clerk.) = alur login, bukan bridge.
        if (h.endsWith(".muse.ai")) return true;
        // Hosted pages Clerk yang dipakai tombol login Muse.
        if (h.endsWith(".clerk.accounts.dev") || h.equals("clerk.accounts.dev")) return true;
        if (h.equals("accounts.google.com") || h.equals("accounts.youtube.com")) return true;
        if (h.equals("www.google.com") && (p.equals("/accounts") || p.startsWith("/accounts/")))
            return true;
        if (h.equals("appleid.apple.com")) return true;
        if (h.equals("auth.muse.ai") || h.equals("login.muse.ai")
                || h.equals("clerk.muse.ai")) return true;
        if (h.equals("login.microsoftonline.com") || h.equals("login.live.com")) return true;
        if (h.equals("github.com") && (p.equals("/login") || p.startsWith("/login/")))
            return true;
        return false;
    }

    /**
     * Klasifikasi navigasi frame utama/popup slot dari skema+host+path
     * (sudah dipisah pemanggil dari Uri, jadi logika ini murni teruji).
     * http hanya untuk muse.ai sendiri (redirect ke https); host auth
     * lewat http adalah downgrade dan dilempar ke browser eksternal.
     */
    public static int classifyNav(String scheme, String host, String path) {
        String s = scheme == null ? "" : scheme.trim().toLowerCase(Locale.US);
        if (s.equals("javascript") || s.equals("data") || s.equals("file")
                || s.equals("content") || s.equals("blob") || s.equals("about")
                || s.equals("vbscript") || s.isEmpty())
            return NAV_BLOCKED;
        if (!s.equals("https") && !s.equals("http")) return NAV_EXTERNAL;
        if (isMuseHost(host)) return NAV_MUSE;
        if (s.equals("https") && isAuthHost(host, path)) return NAV_AUTH;
        return NAV_EXTERNAL;
    }

    /**
     * Cookie pihak ketiga hanya selama alur auth: di host OAuth, di
     * muse.ai selagi slot belum tertaut (iframe Clerk di halaman login),
     * dan sesaat sesudah kembali dari auth sampai login terbukti.
     * Slot tertaut yang diam di muse.ai: mati seperti sebelumnya.
     */
    public static boolean thirdPartyCookiesWanted(int navClass, boolean slotLinked,
                                                  boolean authFlowActive) {
        // v1.9.5: selalu aktif di WebView slot (logika terbukti Musenatix).
        // Sesi Clerk/Facebook hidup di iframe lintas origin; mematikan
        // cookie pihak ketiga saat slot terbaca "tertaut" padahal sesi
        // kedaluwarsa membuat login redirect berputar. Bridge JS dan izin
        // kamera/mikrofon tetap hanya muse.ai, jadi permukaan serangan
        // tidak ikut melebar.
        return true;
    }

    /**
     * Navigasi frame utama tetap di dalam slot? (v1.9.5)
     * Muse/auth selalu di dalam. Host https lain tetap di dalam selama
     * konteksnya login (slot belum tertaut atau alur auth berjalan):
     * rantai redirect OAuth melewati host perantara yang tidak bisa
     * didaftar satu-satu (Clerk, Meta, SetSID Google); melempar satu hop
     * ke browser eksternal/memuat ulang HOME memutus rantai dan membuat
     * redirect berputar — persis bug lapangan. Slot tertaut yang sedang
     * browsing biasa: tautan eksternal tetap ke browser eksternal.
     * Skema non-https tidak pernah ditahan di dalam oleh aturan ini.
     */
    public static boolean navStaysInside(int navClass, boolean https,
                                         boolean slotLinked, boolean authFlowActive) {
        if (navClass == NAV_MUSE || navClass == NAV_AUTH) return https || navClass == NAV_MUSE;
        if (navClass == NAV_EXTERNAL)
            return https && (!slotLinked || authFlowActive);
        return false;
    }

    /** Halaman selesai dimuat tapi praktis kosong (putih diam ala bug login). */
    public static boolean isBlankPage(int textLength, int elementCount) {
        return textLength <= 1 && elementCount <= 2;
    }

    public static final long LOAD_TIMEOUT_MS = 30_000;
    /** Memuat melewati batas tanpa selesai: tampilkan timeout jujur, bukan diam. */
    public static boolean loadTimedOut(long startedAtMs, long nowMs, boolean finished) {
        return !finished && startedAtMs > 0 && nowMs - startedAtMs >= LOAD_TIMEOUT_MS;
    }

    // --- v1.9.6 deteksi tertaut dari bukti halaman muse.ai ---
    public static final int LINK_UNKNOWN = 0; // memuat / belum cukup bukti
    public static final int LINK_LOGIN = 1;   // halaman login/landing masuk
    public static final int LINK_LINKED = 2;  // sudah masuk (chat aplikasi)

    /**
     * Putusan tertaut dari bukti DOM halaman muse.ai (probe Js.LINK_PROBE).
     * Akar bug v1.9.5: probe lama hanya menebak dari path/password dan
     * berjalan 3 dtk sesudah muat + tiap 60 dtk lewat bridge yang dicabut
     * selama OAuth, jadi transisi SPA login->chat tidak tertangkap dan
     * slot yang sudah masuk tetap terbaca "belum tertaut" (0/20).
     * Aturan: komposer pesan + (isi chat atau chrome aplikasi) = tertaut;
     * isi chat + chrome tanpa komposer juga tertaut (komposer bisa
     * tertutup keyboard/modal). Komposer sendirian TIDAK cukup (landing
     * tamu bisa punya kotak prompt). Bukti login (path login, input
     * password, tombol Masuk) tanpa bukti chat = halaman login — slot
     * yang sebelumnya tertaut berarti sesi kedaluwarsa. Selain itu
     * UNKNOWN: jangan tandai apa pun, probe lagi sebentar lagi.
     */
    public static int linkState(boolean composer, boolean chatContent,
                                boolean appChrome, boolean loginPath,
                                boolean passwordInput, boolean signInButton) {
        if (composer && (chatContent || appChrome)) return LINK_LINKED;
        if (chatContent && appChrome) return LINK_LINKED;
        if (loginPath || passwordInput || signInButton) return LINK_LOGIN;
        return LINK_UNKNOWN;
    }


    // --- v1.9.7 Muse Talk: putusan balasan + lebar bubble ---
    public static final int REPLY_WAIT = 0, REPLY_DONE = 1;

    private static String normSpace(String x) {
        return x == null ? "" : x.replaceAll("\\s+", " ").trim();
    }

    /**
     * Baris penanda status muse.ai ("Still sending", "Thinking",
     * "Phoenix is responding", versi ID) bukan isi balasan. Bukti
     * lapangan v1.10.0: kandidat "Still sending" (13 karakter) stabil
     * 2 polling selagi working=true lalu ditampilkan sebagai jawaban.
     * Pencocokan persis per baris (sesudah tanda baca ekor dibuang)
     * agar jawaban asli yang memuat kata itu di kalimat tidak terbuang.
     */
    public static boolean isReplyPlaceholder(String line) {
        String s = normSpace(line).toLowerCase(Locale.US);
        while (!s.isEmpty() && ".…:;!".indexOf(s.charAt(s.length() - 1)) >= 0)
            s = s.substring(0, s.length() - 1).trim();
        switch (s) {
            case "still sending": case "sending": case "thinking":
            case "responding": case "is responding": case "is thinking":
            case "typing": case "is typing": case "writing":
            case "is writing": case "working": case "loading":
            case "please wait": case "mengirim": case "masih mengirim":
            case "sedang mengirim": case "berpikir": case "sedang berpikir":
            case "mengetik": case "sedang mengetik": case "menulis":
            case "sedang menulis": case "merespons": case "sedang merespons":
            case "memuat": case "tunggu sebentar": case "bekerja":
            case "sedang bekerja":
                return true;
            default:
                // "Phoenix is responding" / "Akun 1 sedang menulis"
                return s.endsWith(" is responding") || s.endsWith(" is thinking")
                        || s.endsWith(" is typing") || s.endsWith(" is writing")
                        || s.endsWith(" sedang menulis")
                        || s.endsWith(" sedang berpikir")
                        || s.endsWith(" sedang mengetik")
                        || s.endsWith(" sedang merespons");
        }
    }

    /**
     * Kandidat yang isinya hanya emoji (mis. reaksi 🔥 yang ditempel
     * muse.ai di pesan pengguna). Bukti lapangan v1.10.5: Talk
     * menangkap "🔥" sebagai jawaban utuh padahal jawaban utama
     * "Gas! 🔥 Caranya..." ada di halaman — 🔥 adalah surrogate pair
     * (length 2) sehingga lolos syarat panjang minimum lama.
     * Balasan sah yang memang hanya emoji tetap mungkin, jadi ini
     * bukan penanda yang dibuang selamanya: replyVerdict menahannya
     * sampai Muse berhenti menulis + stabil wajar.
     */
    public static boolean isEmojiOnlyReply(String text) {
        String s = text == null ? "" : text.trim();
        if (s.isEmpty()) return false;
        boolean anyEmoji = false;
        int count = 0;
        for (int i = 0; i < s.length();) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp) || cp == 0xFE0F || cp == 0x200D
                    || (cp >= 0x1F3FB && cp <= 0x1F3FF)) continue;
            if (Character.isLetterOrDigit(cp)) return false;
            int type = Character.getType(cp);
            if (type == Character.OTHER_SYMBOL || type == Character.MODIFIER_SYMBOL
                    || (cp >= 0x1F000 && cp <= 0x1FAFF)
                    || (cp >= 0x2600 && cp <= 0x27BF)) {
                anyEmoji = true;
                if (++count > 8) return false;
            } else if (type != Character.OTHER_PUNCTUATION
                    && type != Character.FINAL_QUOTE_PUNCTUATION) {
                return false;
            }
        }
        return anyEmoji;
    }

    private static boolean hasLetterOrDigit(String t) {
        for (int i = 0; i < t.length(); i++)
            if (Character.isLetterOrDigit(t.charAt(i))) return true;
        return false;
    }

    /**
     * Buang baris reaksi emoji di awal kandidat bila sesudahnya ada
     * isi pesan utama berhuruf: diff sesudah gema pesan pengguna
     * memuat reaksi yang ditempel di pesan itu sebelum jawaban
     * asisten. Kandidat yang seluruhnya emoji dibiarkan utuh agar
     * balasan sah hanya-emoji tetap bisa diterima replyVerdict.
     */
    private static String stripLeadingReactionLines(String t) {
        String[] lines = t.split("\n");
        int start = 0;
        while (start < lines.length && isEmojiOnlyReply(lines[start])) start++;
        if (start == 0 || start >= lines.length) return t;
        StringBuilder rest = new StringBuilder();
        for (int i = start; i < lines.length; i++) {
            if (rest.length() > 0) rest.append('\n');
            rest.append(lines[i].trim());
        }
        return hasLetterOrDigit(rest.toString()) ? rest.toString().trim() : t;
    }

    /**
     * Kandidat berisi dump script halaman (bukti lapangan v1.12.0:
     * balasan tertangkap "Phoenix requestAnimationFrame... TURBOPACK
     * __next_f static/immutable/chunks"). Itu bukan jawaban asisten;
     * pembaca JS kini mengecualikan script/style/noscript/template,
     * ini pertahanan kedua di Java agar tidak pernah selesai prematur.
     */
    private static final String[] SCRIPT_JUNK_MARKERS = {
            "turbopack", "__next_f", "requestanimationframe(function",
            "static/immutable/chunks", "self.__next", "(globalthis["};

    public static boolean isScriptJunkReply(String text) {
        String s = text == null ? "" : text.toLowerCase(Locale.US);
        for (String m : SCRIPT_JUNK_MARKERS) if (s.contains(m)) return true;
        return false;
    }

    /** Potong kandidat di baris dump script pertama; sisa jawaban
     *  asli sebelumnya dipertahankan, sisa satu kata nama saja
     *  (mis. "Phoenix") dibuang agar penantian lanjut. */
    private static String stripScriptJunk(String t) {
        if (!isScriptJunkReply(t)) return t;
        StringBuilder out = new StringBuilder();
        for (String line : t.split("\n")) {
            if (isScriptJunkReply(line)) break;
            if (out.length() > 0) out.append('\n');
            out.append(line.trim());
        }
        String rest = out.toString().trim();
        if (!rest.contains("\n") && !rest.contains(" ")
                && !rest.endsWith(".") && !rest.endsWith("!")
                && !rest.endsWith("?")) return "";
        return rest;
    }

    private static String stripPlaceholderLines(String t) {
        StringBuilder out = new StringBuilder();
        for (String line : t.split("\n")) {
            if (isReplyPlaceholder(line)) continue;
            if (out.length() > 0) out.append('\n');
            out.append(line.trim());
        }
        return out.toString().trim();
    }

    /**
     * Bersihkan kandidat balasan DOM: buang baseline lama di awal dan
     * gema pesan pengguna (baris yang persis pesan terkirim). Kandidat
     * dari selector terstruktur muse.ai kerap berupa wadah percakapan
     * yang memuat pesan pengguna + balasan; gema itu bukan alasan
     * menolak balasan (akar Talk macet "menunggu balasan" v1.9.6:
     * syarat lama !text.contains(pesan) tidak pernah lolos pada
     * fallback teks seluruh halaman).
     */
    public static String extractReply(String baseline, String text, String needle) {
        String t = text == null ? "" : text.trim();
        String base = baseline == null ? "" : baseline.trim();
        if (!base.isEmpty() && t.startsWith(base)) t = t.substring(base.length()).trim();
        String n = normSpace(needle);
        if (!n.isEmpty()) {
            StringBuilder out = new StringBuilder();
            for (String line : t.split("\n")) {
                if (normSpace(line).equalsIgnoreCase(n)) continue;
                if (out.length() > 0) out.append('\n');
                out.append(line.trim());
            }
            t = out.toString().trim();
            // Gema sebaris di awal kandidat satu baris: "halo halo Halo juga!"
            if (normSpace(t).toLowerCase(Locale.US)
                    .startsWith(n.toLowerCase(Locale.US) + " ")
                    && normSpace(t).length() > n.length() + 1) {
                // Hanya potong bila sisa sesudah gema tampak kalimat baru
                // (huruf besar/tanda baca), agar balasan yang memang
                // diawali kata sama tidak terpotong membabi buta.
                String rest = normSpace(t).substring(n.length()).trim();
                if (!rest.isEmpty() && (Character.isUpperCase(rest.charAt(0))
                        || rest.charAt(0) == '"' || rest.charAt(0) == '('))
                    t = rest;
            }
        }
        // v1.10.1: baris penanda status bukan isi balasan.
        // v1.10.6: baris reaksi emoji sebelum jawaban utama dibuang.
        // v1.12.1: dump script halaman dipotong, bukan balasan.
        return stripLeadingReactionLines(
                stripPlaceholderLines(stripScriptJunk(t.trim())));
    }

    /**
     * Putusan polling balasan Talk/Broadcast-rantai: selesai hanya bila
     * ada isi baru sesudah baseline+gema+penanda dibuang, dan halaman
     * tidak lagi menulis. Pengaman label stop yang menetap: teks sama
     * persis stabil >= 6 polling (polling balasan 2 dtk, jadi ~12 dtk)
     * tetap selesai walau working terbaca — 2 polling terbukti terlalu
     * agresif di lapangan ("Still sending" kepotong jadi jawaban).
     */
    /** Polling balasan Talk (v1.10.3): 900 ms ala interval Musenatix. */
    public static final long REPLY_POLL_MS = 900L;

    public static int replyVerdict(String baseline, String text, String needle,
                                   boolean working, int stablePolls) {
        return replyVerdict(baseline, text, needle, working, stablePolls, false);
    }

    /**
     * v1.10.3: selesai dari sinyal nyata muse.ai. Bukti lapangan:
     * balasan utuh 693 karakter sejak +11 dtk tetapi selesai +23 dtk
     * karena label stop/"responding" menetap (working=true) dan
     * pengaman lama 6 polling x 2 dtk. Kini polling 900 ms, dan
     * komposer aktif+kosong (halaman siap menerima pesan berikut)
     * + teks stabil 2 polling = selesai walau label stop menetap.
     * Placeholder ("Still sending") sudah dibuang extractReply
     * sehingga tidak pernah selesai; tanpa komposer aktif pengaman
     * stabil 5 polling (~4,5 dtk).
     */
    public static int replyVerdict(String baseline, String text, String needle,
                                   boolean working, int stablePolls,
                                   boolean composerReady) {
        String reply = extractReply(baseline, text, needle);
        if (reply.length() < 2) return REPLY_WAIT;
        // v1.12.1: sisa dump script tidak pernah dianggap selesai.
        if (isScriptJunkReply(reply)) return REPLY_WAIT;
        // v1.10.6: kandidat hanya emoji bisa reaksi di pesan pengguna
        // yang muncul sebelum jawaban utama. Selagi menulis tidak
        // pernah selesai; sesudah berhenti pun tunggu stabil wajar
        // (8 polling x 900 ms ~7,2 dtk) agar jawaban utama yang
        // menyusul sempat menggantikannya. Balasan sah hanya emoji
        // tetap diterima sesudah itu.
        if (isEmojiOnlyReply(reply))
            return (!working && stablePolls >= 8) ? REPLY_DONE : REPLY_WAIT;
        if (normSpace(reply).equalsIgnoreCase(normSpace(baseline)) && stablePolls < 2)
            return REPLY_WAIT;
        if (!working) return REPLY_DONE;
        if (composerReady && stablePolls >= 2) return REPLY_DONE;
        if (stablePolls >= 5) return REPLY_DONE;
        return REPLY_WAIT;
    }

    // --- v1.10.4 eskalasi balasan kosong di latar ---
    public static final int REPLY_RECOVER_NONE = 0, REPLY_RECOVER_WAKE = 1,
            REPLY_RECOVER_RELOAD = 2, REPLY_RECOVER_FOREGROUND = 3,
            REPLY_RECOVER_GIVE_UP = 4;

    /**
     * Eskalasi pemulihan bila balasan kosong dan Muse tidak terbaca
     * menulis sesudah kirim terverifikasi. Bukti lapangan 2026-12-15:
     * working=false composerReady=true textLen=0 dari +12 dtk sampai
     * +234 dtk — halaman slot latar tidak memperbarui DOM/innerText
     * yang dibaca, jadi menunggu deadline global hanya membuang waktu.
     * Bertahap: bangunkan WebView (15 dtk) -> muat ulang halaman
     * tanpa mengirim ulang (30 dtk) -> bawa halaman ke depan sampai
     * balasan mulai masuk (50 dtk) -> gagal jujur (90 dtk). Ada
     * kandidat balasan atau Muse masih menulis = tidak eskalasi,
     * agar jawaban panjang yang sah tidak diganggu.
     */
    public static int replyRecoveryStep(long emptyMs, boolean candidateEmpty,
                                        boolean working) {
        if (!candidateEmpty || working) return REPLY_RECOVER_NONE;
        if (emptyMs >= 90_000L) return REPLY_RECOVER_GIVE_UP;
        if (emptyMs >= 50_000L) return REPLY_RECOVER_FOREGROUND;
        if (emptyMs >= 30_000L) return REPLY_RECOVER_RELOAD;
        if (emptyMs >= 15_000L) return REPLY_RECOVER_WAKE;
        return REPLY_RECOVER_NONE;
    }

    /**
     * Verifikasi terkirim multi-sinyal (pola Musenatix clean-room):
     * "found" saja bisa gema pesan lama identik di sidebar/judul,
     * "komposer kosong" saja bisa draft terhapus. Terkirim hanya
     * bila found + (halaman berubah / komposer kosong), atau klik +
     * kosong + berubah.
     */
    public static boolean verifySent(boolean found, boolean changed,
                                     boolean clear, boolean clicked, int foundStreak) {
        if (found && (changed || clear)) return true;
        if (clicked && clear && changed) return true;
        return found && clear && foundStreak >= 2;
    }

    /** Watchdog per fase job (ms); 0 = hanya deadline global (fase balasan). */
    public static long phaseWatchdogMillis(int phase) {
        switch (phase) {
            case 0: return 45_000L;   // detect halaman/komposer
            case 1: return 30_000L;   // baseline + insert
            case 2: return 35_000L;   // send
            case 3: return 40_000L;   // verify
            case 5: return 60_000L;   // lampiran
            default: return 0L;
        }
    }

    // --- v1.9.9: dispatch job di latar ---
    public static final int ROUTE_WAIT_ACK = 0;
    public static final int ROUTE_BACKGROUND = 1;
    public static final int ROUTE_LAUNCH_THEN_BACK = 2;
    /** Batas tunggu ack broadcast slot hangat sebelum fallback buka halaman. */
    public static final long WARM_ACK_WAIT_MS = 2_500L;

    /**
     * Rute dispatch job ke slot: slot hangat menerima job lewat
     * broadcast berkas dan bekerja di latar (halaman akun tidak dibuka
     * ke depan); ack tak datang melewati batas = slot ternyata mati,
     * fallback membuka Activity, ditunggu siap di depan, baru kembali
     * ke Talk. Slot dingin langsung fallback yang sama.
     */
    public static int dispatchRoute(boolean warm, boolean acked, long waitedMs) {
        if (acked) return ROUTE_BACKGROUND;
        if (warm && waitedMs < WARM_ACK_WAIT_MS) return ROUTE_WAIT_ACK;
        return ROUTE_LAUNCH_THEN_BACK;
    }

    // --- v1.10.5: mode kirim andal (halaman depan) vs latar ---
    public static final int ROUTE_FOREGROUND = 3;
    /**
     * Mode kirim pengguna: "background" = latar (eskalasi v1.10.4,
     * bisa gagal di sebagian HP karena DOM WebView latar membeku —
     * bukti lapangan textLen=0 234 dtk). Selain itu (termasuk kosong/
     * tak dikenal) = ANDAL, default: halaman akun dibawa ke depan
     * selama job seperti broadcast Musenatix yang terbukti, balasan
     * dibaca dari halaman yang benar-benar ter-render.
     */
    public static boolean sendModeReliable(String sendMode) {
        return !"background".equals(sendMode);
    }
    /** Job kirim yang dijalankan di halaman depan pada mode andal. */
    public static boolean reliableForeground(String mode, String sendMode) {
        return sendModeReliable(sendMode)
                && ("talk".equals(mode) || "broadcast".equals(mode));
    }
    /** Rute dispatch memperhitungkan mode kirim (andal selalu depan). */
    public static int dispatchRouteMode(String sendMode, boolean warm,
                                        boolean acked, long waitedMs) {
        if (sendModeReliable(sendMode)) return ROUTE_FOREGROUND;
        return dispatchRoute(warm, acked, waitedMs);
    }
    /** Tahap overlay halaman akun mode andal dari fase job. */
    public static String jobOverlayStage(int phase, boolean sentVerified,
                                         boolean clicked) {
        if (phase >= 4) return "menulis";
        if (sentVerified || phase == 3) return "terkirim";
        if (clicked || phase == 2) return "mengirim";
        if (phase == 1) return "menyiapkan";
        return "menyiapkan";
    }
    /** Label overlay: progres n/total hanya multi-akun. */
    public static String jobOverlayLabel(int index, int total,
                                         String stage, boolean en) {
        String s;
        switch (stage == null ? "" : stage) {
            case "mengirim": s = en ? "Sending…" : "Mengirim…"; break;
            case "terkirim": s = en ? "Sent, waiting for reply…"
                    : "Terkirim, menunggu balasan…"; break;
            case "menulis": s = en ? "Muse is writing…" : "Muse menulis…"; break;
            default: s = en ? "Preparing account page…"
                    : "Menyiapkan halaman akun…"; break;
        }
        if (total > 1) {
            int n = Math.max(1, Math.min(total, index + 1));
            return (en ? "Account " + n + " of " + total
                    : "Akun " + n + " dari " + total) + " · " + s;
        }
        return s;
    }

    /**
     * Halaman slot dingin siap ditinggal ke latar: job kirim
     * (talk/broadcast) harus melewati fase detect (komposer terbukti
     * terdeteksi, fase >= 1) selagi halaman di depan — v1.9.9 yang
     * langsung kembali membuat WebView tak termuat/ter-render di
     * latar dan detect unknown selamanya (bukti lapangan). Job
     * non-kirim tidak ditahan di depan.
     */
    public static boolean coldJobPageReady(String mode, int phase) {
        if ("talk".equals(mode) || "broadcast".equals(mode)) return phase >= 1;
        return true;
    }

    /**
     * Activity slot yang dibuka untuk job tersembunyi kembali ke
     * latar hanya sesudah halaman siap (coldJobPageReady); sebelum
     * itu tetap di depan menyiapkan halaman. Sesudah dikembalikan,
     * membuka manual tidak dilawan, dan job di halaman yang sedang
     * dilihat pengguna tidak dipindah.
     */
    public static boolean shouldAutoBackground(boolean hiddenJob,
                                               boolean alreadyBackgrounded,
                                               boolean jobRunning,
                                               boolean pageReadyForJob) {
        return hiddenJob && !alreadyBackgrounded && jobRunning && pageReadyForJob;
    }

    /** Lebar maks bubble Talk: 85% lebar layar (apple-design/iOS chat),
     *  bubble sendiri mengikuti isi sampai batas ini. */
    public static int bubbleMaxWidthDp(int screenDp) {
        int w = Math.max(280, screenDp);
        return Math.round(w * 0.85f);
    }

    // --- v1.10.2: hapus riwayat Talk (lokal saja) ---
    /**
     * Teks konfirmasi hapus riwayat Talk: menyebut jumlah pesan/ruangan,
     * pesan berbintang yang ikut terhapus, ruangan tetap ada, dan jujur
     * hanya riwayat lokal aplikasi — chat akun Muse tidak disentuh.
     */
    public static String talkClearConfirm(boolean all, int rooms, int messages,
                                          int starred, boolean en) {
        if (messages <= 0) return en
                ? (all ? "Talk has no message history yet."
                       : "This room has no message history yet.")
                : (all ? "Talk belum punya riwayat pesan."
                       : "Ruangan ini belum punya riwayat pesan.");
        StringBuilder sb = new StringBuilder();
        if (en) {
            sb.append(messages).append(' ')
              .append(plural(messages, true, "message", "messages"));
            if (all) sb.append(" in ").append(rooms).append(' ')
                    .append(plural(rooms, true, "room", "rooms"));
            else sb.append(" in this room");
            sb.append(" will be permanently deleted");
            if (starred > 0) sb.append(", including ").append(starred)
                    .append(" starred ").append(plural(starred, true, "message", "messages"));
            sb.append(all ? ". The rooms stay. " : ". The room stays. ");
            sb.append("Only the local history in this app is deleted; chats in your "
                    + "Muse accounts are not touched.");
        } else {
            sb.append(messages).append(" pesan ");
            sb.append(all ? "di " + rooms + " ruangan" : "di ruangan ini");
            sb.append(" dihapus permanen");
            if (starred > 0) sb.append(", termasuk ").append(starred)
                    .append(" pesan berbintang");
            sb.append(all ? ". Ruangan tetap ada. " : ". Ruangan tetap ada. ");
            sb.append("Hanya riwayat lokal di aplikasi yang dihapus; chat di akun "
                    + "Muse tidak disentuh.");
        }
        return sb.toString();
    }

    /** Toast selesai hapus riwayat Talk. */
    public static String talkClearDone(boolean all, int messages, boolean en) {
        if (en) return (all ? "All Talk history deleted (" : "Room history deleted (")
                + messages + " " + plural(messages, true, "message", "messages") + ")";
        return (all ? "Semua riwayat Talk dihapus (" : "Riwayat ruangan dihapus (")
                + messages + " pesan)";
    }

    /**
     * Nama profil dari probe avatar (alt/aria-label gambar profil):
     * hanya nama manusiawi bersih 2..40 karakter; email, URL, dan label
     * generik ("Profile picture", "avatar") ditolak jadi "".
     */
    public static String cleanProfileName(String raw) {
        if (raw == null) return "";
        String n = raw.replaceAll("\\s+", " ").trim();
        if (n.length() < 2 || n.length() > 40) return "";
        String low = n.toLowerCase(Locale.US);
        if (low.contains("@") || low.contains("://") || low.startsWith("www.")) return "";
        if (!n.matches("[\\p{L}][\\p{L} .'-]*")) return "";
        String[] generic = {"profile", "profile picture", "profile photo", "avatar",
                "account", "user", "menu", "settings", "pengaturan", "akun", "profil",
                "foto profil", "gambar profil", "muse", "logo"};
        for (String g : generic) if (low.equals(g)) return "";
        return n;
    }

    // ===== v1.11.0 paket rekomendasi (logika murni) =====
    /** Slot kosong pertama (1-based) untuk Quick Create; -1 bila penuh. */
    public static int nextEmptySlot(boolean[] used) {
        if (used == null) return -1;
        for (int i = 0; i < used.length; i++) if (!used[i]) return i + 1;
        return -1;
    }
    /** Auto-Relay boleh jalan? Batas putaran, kuota harian, berhenti manual. */
    public static boolean relayAllowed(int round, int maxRound, int sendsToday,
                                       int dailyLimit, boolean stopped) {
        if (stopped) return false;
        if (round < 0 || maxRound <= 0 || round >= maxRound) return false;
        return dailyLimit <= 0 || sendsToday < dailyLimit;
    }
    /**
     * Slot yang disebut @Nama di teks balasan (batas kata: sesudah nama
     * bukan huruf/angka), urutan kemunculan, tanpa pengirim sendiri/dobel.
     * names[i] = nama slot i+1 (kosong = lewati).
     */
    public static java.util.List<Integer> relayMentionSlots(String text,
            java.util.List<String> names, int fromSlot) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        if (text == null || names == null) return out;
        // Urut per posisi kemunculan agar relay mengikuti urutan sebutan.
        java.util.List<int[]> hits = new java.util.ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (name == null || name.trim().isEmpty() || i + 1 == fromSlot) continue;
            String needle = "@" + name.trim();
            int at = text.indexOf(needle);
            while (at >= 0) {
                int after = at + needle.length();
                if (after >= text.length()
                        || !Character.isLetterOrDigit(text.charAt(after))) {
                    hits.add(new int[]{at, i + 1});
                    break;
                }
                at = text.indexOf(needle, at + 1);
            }
        }
        hits.sort((a, b) -> Integer.compare(a[0], b[0]));
        for (int[] h : hits) if (!out.contains(h[1])) out.add(h[1]);
        return out;
    }
    /** Nilai audit: 2 sehat, 1 perhatian, 0 bermasalah. */
    public static int auditGrade(int score, boolean expired, int selectorState) {
        if (expired || score < 40 || selectorState == 0) return 0;
        if (score >= 75 && selectorState > 0) return 2;
        return 1;
    }
    /**
     * VPN Leak Guard: 2 bocor (VPN/proxy diharapkan aktif tetapi IP akun
     * sama dengan IP langsung), 1 aman (beda), 0 tidak dinilai.
     */
    public static int leakVerdict(boolean vpnActive, boolean proxyActive,
                                  String directIp, String accountIp) {
        if (!vpnActive && !proxyActive) return 0;
        if (directIp == null || accountIp == null
                || directIp.trim().isEmpty() || accountIp.trim().isEmpty()) return 0;
        return directIp.trim().equals(accountIp.trim()) ? 2 : 1;
    }
    /** URL webhook/WebDAV sah: HTTPS, ada host, tanpa kredensial tertanam. */
    public static boolean httpsUrlOk(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (!u.toLowerCase(Locale.US).startsWith("https://")) return false;
        String rest = u.substring(8);
        if (rest.isEmpty() || rest.contains(" ") || rest.contains("@")) return false;
        String host = rest.split("[/:?#]", 2)[0];
        return host.contains(".") || host.equals("localhost");
    }
    /** Konflik WebDAV: remote berubah sejak sinkron terakhir + lokal berubah. */
    public static boolean webdavConflict(long remoteMtime, long lastSyncAt,
                                         boolean localChanged) {
        return localChanged && remoteMtime > 0 && lastSyncAt > 0
                && remoteMtime > lastSyncAt;
    }

    // ===== v1.12.0 adopsi pelajaran token + klien Bridge (logika murni) =====
    private static boolean hasAny(String low, String... words) {
        for (String w : words) if (low.contains(w)) return true;
        return false;
    }
    /** Skor sinyal kandidat Usage: kepala, paket, persen, reset, ekstra, sisa, kedaluwarsa. */
    public static int usageCandidateScore(String text) {
        if (text == null || text.trim().isEmpty()) return 0;
        String low = text.toLowerCase(Locale.US);
        int score = 0;
        if (hasAny(low, "usage", "penggunaan", "pemakaian", "sisa token", "batas mingguan", "weekly limit")) score++;
        if (hasAny(low, "plan", "paket", "pro", "free", "gratis", "premium")) score++;
        if (Pattern.compile("[0-9]+(?:[.,][0-9]+)?\\s*%").matcher(low).find()) score++;
        if (hasAny(low, "reset", "mingguan", "weekly")) score++;
        if (hasExtraAnchor(low)) score++;
        if (hasAny(low, "tokens left", "token tersisa", "tersisa", "remaining", "sisa")) score++;
        if (hasAny(low, "never expires", "tidak kedaluwarsa", "berlaku selamanya", "expires", "kedaluwarsa", "berlaku sampai")) score++;
        if (low.contains("token")) score++;
        return score;
    }
    public static boolean hasExtraAnchor(String low) {
        return hasAny(low, "additional token", "extra token", "bonus token",
                "token tambahan", "token ekstra", "token bonus", "token kredit",
                "token cadangan", "saldo token", "saldo kredit", "kuota token tambahan",
                "kuota tambahan", "kredit token", "additional tokens", "extra tokens");
    }
    private static final String NUM = "([0-9](?:[0-9.,]| (?=[0-9]))*)\\s*(miliar|milyar|billion|juta|million|ribu|thousand|jt|rb|b|m|k)?\\b";
    /** Sisa token ekstra dari teks usage dwibahasa; -1 bila tidak terbaca. */
    public static long extraTokensLeft(String text) {
        if (text == null) return -1;
        String low = text.toLowerCase(Locale.US);
        // 1) angka dalam kurung / sesudah anchor ekstra
        String[] pats = {
            "(?:additional|extra|bonus)\\s+tokens?[^0-9]{0,40}\\(?\\s*" + NUM + "\\s*(?:tokens?\\s+)?(?:left|remaining|tersisa)?",
            "(?:token\\s+(?:tambahan|ekstra|bonus|kredit|cadangan)|saldo\\s+(?:token|kredit(?:\\s+token)?)|kuota\\s+(?:token\\s+)?tambahan|kredit\\s+token)[^0-9]{0,40}\\(?\\s*" + NUM,
            "\\(\\s*" + NUM + "\\s*tokens?\\s+(?:left|remaining)\\)",
            NUM + "\\s*(?:tokens?\\s+left|token\\s+tersisa|tersisa)"
        };
        for (String pat : pats) {
            Matcher m = Pattern.compile(pat).matcher(low);
            if (m.find()) {
                long v = parseTokens(m.group(1).trim() + (m.group(2) == null ? "" : " " + m.group(2)));
                if (v >= 0) return v;
            }
        }
        return -1;
    }
    private static double percentNear(String text, boolean extra) {
        if (text == null) return -1;
        for (String line : text.split("\n")) {
            String low = line.toLowerCase(Locale.US);
            boolean isExtra = hasExtraAnchor(low) || low.contains("tambahan") || low.contains("ekstra");
            boolean isWeekly = hasAny(low, "weekly", "mingguan", "batas", "limit");
            if (extra != isExtra && !(extra && !isWeekly && hasAny(low, "% used", "% terpakai", "% dipakai"))) {
                // persen ekstra boleh di baris sendiri sesudah seksi ekstra; ditangani pemanggil via konteks
                if (extra) continue;
                if (isExtra) continue;
            }
            if (!extra && !isWeekly) continue;
            Matcher m = Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*%").matcher(low);
            if (m.find()) {
                try { return Double.parseDouble(m.group(1).replace(",", ".")); }
                catch (Exception ignored) {}
            }
        }
        return -1;
    }
    /** Persen terpakai token ekstra (baris ekstra / persen sesudah anchor ekstra). */
    public static double extraUsedPercent(String text) {
        if (text == null) return -1;
        double v = percentNear(text, true);
        if (v >= 0) return v;
        String low = text.toLowerCase(Locale.US);
        int idx = -1;
        for (String a : new String[]{"additional", "extra token", "token tambahan", "token ekstra", "saldo"}) {
            int i = low.indexOf(a); if (i >= 0 && (idx < 0 || i < idx)) idx = i;
        }
        if (idx < 0) return -1;
        Matcher m = Pattern.compile("([0-9]+(?:[.,][0-9]+)?)\\s*%\\s*(?:used|terpakai|dipakai)?")
                .matcher(low.substring(idx));
        if (m.find()) {
            try { return Double.parseDouble(m.group(1).replace(",", ".")); }
            catch (Exception ignored) {}
        }
        return -1;
    }
    public static double weeklyUsedPercent(String text) { return percentNear(text, false); }

    /** Jenis kunci Supabase: 1 anon/publishable, 2 service-role/secret (tolak), 0 tidak dikenal. */
    public static int bridgeKeyKind(String key) {
        if (key == null) return 0;
        String k = key.trim();
        if (k.startsWith("sb_publishable_")) return 1;
        if (k.startsWith("sb_secret_")) return 2;
        String[] parts = k.split("\\.");
        if (parts.length == 3) {
            try {
                String payload = new String(java.util.Base64.getUrlDecoder().decode(parts[1]),
                        java.nio.charset.StandardCharsets.UTF_8);
                if (payload.contains("\"service_role\"")) return 2;
                if (payload.contains("\"anon\"")) return 1;
            } catch (Exception ignored) {}
        }
        return 0;
    }
    /** Pesan Bridge yang tampil: kind chat, ruangan umum/kosong. */
    public static boolean bridgeVisible(String kind, String room) {
        return "chat".equals(kind) && (room == null || room.isEmpty() || "umum".equals(room));
    }
    /** Toggle reaksi satu pengguna; daftar baru, urutan dipertahankan. */
    public static List<String> toggleReactionUsers(List<String> users, String name) {
        List<String> out = new ArrayList<>();
        if (users != null) for (String u : users) if (u != null && !u.equals(name)) out.add(u);
        boolean had = users != null && users.contains(name);
        if (!had && name != null && !name.isEmpty()) out.add(name);
        return out;
    }
    public static int announcementUnread(List<String> ids, String readCsv) {
        java.util.Set<String> read = new java.util.HashSet<>();
        if (readCsv != null) for (String r : readCsv.split(",")) if (!r.trim().isEmpty()) read.add(r.trim());
        int n = 0;
        if (ids != null) for (String id : ids) if (!read.contains(id)) n++;
        return n;
    }
    /** Jeda frame yang layak dicatat diagnostik (di atas ~6 frame 60Hz). */
    public static boolean frameGapWorthLogging(long gapMs) { return gapMs >= 100; }
}
