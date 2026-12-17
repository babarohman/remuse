package id.museku.pro;

import org.json.JSONObject;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parser teks Usage halaman Muse (v1.12.0, pelajaran clean-room bedah
 * Musenatix v1.1.2): dwibahasa ID/EN, anchor token ekstra luas, angka
 * sufiks B/M/K/juta/ribu + pemisah ribuan, persen desimal mingguan &
 * ekstra, pesan jujur bila seksi terbaca tapi angka tidak terparse.
 */
public final class UsageParser {
    private UsageParser() {}

    /** null bila teks bukan seksi usage sama sekali. */
    static JSONObject parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String low = text.toLowerCase(Locale.US);
        boolean head = low.contains("usage") || low.contains("penggunaan")
                || low.contains("pemakaian") || low.contains("weekly limit")
                || low.contains("batas mingguan") || Features.hasExtraAnchor(low);
        if (!head) return null;
        int score = Features.usageCandidateScore(text);
        if (score < 2) return null;
        JSONObject o = new JSONObject();
        try {
            long extra = Features.extraTokensLeft(text);
            double extraPct = Features.extraUsedPercent(text);
            double weeklyPct = Features.weeklyUsedPercent(text);
            boolean anyNumber = extra >= 0 || extraPct >= 0 || weeklyPct >= 0;
            o.put("ok", anyNumber);
            o.put("score", score);
            if (extra >= 0) {
                o.put("tokensLeft", Features.formatTokens(extra, false));
                o.put("tokensLeftRaw", extra);
            }
            if (extraPct >= 0) o.put("extraUsedPct", extraPct);
            if (weeklyPct >= 0) o.put("weeklyUsedPct", weeklyPct);
            Matcher m = Pattern.compile(
                    "(?:weekly limit resets(?: on)?|batas mingguan[^\\n]*?reset[^\\n]*?|reset mingguan|resets on)\\s*[:]?\\s*([^\\n]{3,48})",
                    Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) o.put("weeklyReset", m.group(1).trim());
            m = Pattern.compile(
                    "(?:plan|paket)\\s*[:\\-]?\\s*([A-Za-z][A-Za-z0-9 +]{1,30})",
                    Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) o.put("plan", m.group(1).trim());
            m = Pattern.compile(
                    "(never expires|tidak kedaluwarsa|berlaku selamanya|(?:expires|kedaluwarsa|berlaku sampai)\\s*[:]?\\s*[^\\n]{3,40})",
                    Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) o.put("extraExpiry", m.group(1).trim());
            StringBuilder sb = new StringBuilder();
            for (String line : text.split("\n")) {
                String l = line.trim();
                String ll = l.toLowerCase(Locale.US);
                if (l.isEmpty() || l.length() > 140) continue;
                if (ll.contains("usage") || ll.contains("penggunaan") || ll.contains("pemakaian")
                        || ll.contains("token") || ll.contains("weekly") || ll.contains("mingguan")
                        || ll.contains("limit") || ll.contains("batas") || ll.contains("reset")
                        || ll.contains("%") || ll.contains("plan") || ll.contains("paket")
                        || ll.contains("saldo") || ll.contains("kredit"))
                    sb.append(l).append("\n");
                if (sb.length() > 700) break;
            }
            o.put("summary", sb.toString().trim());
            if (!anyNumber) {
                o.put("detail", "usage-terbaca-tidak-terparse");
                if (o.optString("summary", "").isEmpty()) return null;
            }
        } catch (Exception e) { return null; }
        return o;
    }
}
