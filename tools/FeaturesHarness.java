import id.museku.pro.Features;
import java.util.Arrays;
import java.util.List;

/** Harness logika murni Features (A36) — dijalankan CI sebelum build. */
public final class FeaturesHarness {
    static int fail = 0;
    static void eq(Object got, Object want, String name) {
        if (got == null ? want != null : !got.equals(want)) {
            fail++; System.out.println("FAIL " + name + ": got=" + got + " want=" + want);
        }
    }
    public static void main(String[] args) {
        eq(Features.parseTokens("1,2 jt"), 1_200_000L, "parse jt");
        eq(Features.csvCell("=SUM(A1)"), "'=SUM(A1)", "csv formula");
        eq(Features.csvCell("  @cmd"), "'  @cmd", "csv formula spasi");
        eq(Features.pinLockoutMillis(2), 0L, "lockout awal");
        eq(Features.pinLockoutMillis(3), 5_000L, "lockout ke-3");
        eq(Features.clampIterations(1), 10_000, "clamp bawah");
        eq(Features.clampIterations(99_000_000), 2_000_000, "clamp atas");
        eq(Features.backupBackoffMillis(1), 900_000L, "backoff 1");
        eq(Features.plural(1, true, "account", "accounts"), "account", "plural 1");
        eq(Features.plural(2, true, "account", "accounts"), "accounts", "plural 2");
        eq(Features.exifRotationDegrees(6), 90, "exif 6");
        eq(Features.fillTemplate("Halo {nama}", "Budi", "x", "y", false), "Halo {nama}", "variabel mati");
        eq(Features.fillTemplate("Halo {name}", "Budi", "x", "y", true), "Halo Budi", "variabel EN");
        eq(Features.healthScore(false, false, false, false, -1, -1), 0, "skor tak diketahui");
        eq(Features.jobDedupKey("broadcast", "hi", Arrays.asList(1, 2), ""),
           Features.jobDedupKey("broadcast", "hi", Arrays.asList(2, 1), ""), "dedup urutan");
        List<Integer> order = Features.moveInOrder(Arrays.asList(1, 2, 3), 3, -1);
        eq(order.toString(), "[1, 3, 2]", "urut naik");

        // --- v1.7.0 jalur A ---
        eq(Features.maskedName(1, false), "Akun A", "mask 1 ID");
        eq(Features.maskedName(20, true), "Account T", "mask 20 EN");
        eq(Features.maskedName(0, false), "Akun A", "mask clamp bawah");
        eq(Features.maskedName(99, true), "Account T", "mask clamp atas");
        eq(Features.randomDelayMillis(2, 5, 0.0), 2_000L, "jeda rand 0");
        eq(Features.randomDelayMillis(2, 5, 1.0), 5_000L, "jeda rand 1");
        eq(Features.randomDelayMillis(5, 2, 0.5), 3_500L, "jeda min>max ditukar");
        eq(Features.randomDelayMillis(-3, -1, 0.5), 0L, "jeda negatif nol");
        eq(Features.randomDelayMillis(0, 10, 2.0), 10_000L, "jeda rand clamp atas");
        eq(Features.randomDelayMillis(0, 10, -1.0), 0L, "jeda rand clamp bawah");
        eq(Features.quotaReached(0, 0), false, "kuota tanpa batas");
        eq(Features.quotaReached(5, -1), false, "kuota limit negatif");
        eq(Features.quotaReached(4, 5), false, "kuota belum capai");
        eq(Features.quotaReached(5, 5), true, "kuota tercapai");
        eq(Features.quotaReached(6, 5), true, "kuota lewat");
        // Senin 2026-12-14 09:05 lokal (dibangun via Calendar agar bebas zona waktu)
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(2026, java.util.Calendar.DECEMBER, 14, 9, 5, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long now = cal.getTimeInMillis();
        eq(Features.dayKey(now), "2026-12-14", "dayKey");
        eq(Features.fillDynamicVars("{hari} {jam}", now, false), "Senin 09.05", "dinamis ID");
        eq(Features.fillDynamicVars("{day} {time}", now, true), "Monday 09:05", "dinamis EN");
        eq(Features.fillDynamicVars("{kemarin}", now, false),
           "13 Des", "kemarin ID");
        eq(Features.fillDynamicVars("{yesterday}", now, true),
           "13 Dec", "yesterday EN");
        eq(Features.fillDynamicVars(null, now, false), "", "dinamis null");
        eq(Features.hasVariables("x {jam}"), true, "hasVariables jam");
        eq(Features.summaryLine("Akun A", 3, 10, false),
           "Akun A: 3 kiriman hari ini (kuota 10)", "ringkasan ID");
        eq(Features.summaryLine("Account A", 1, 0, true),
           "Account A: 1 send today", "ringkasan EN tanpa kuota");
        eq(Features.settingsKeyAllowed("theme"), true, "allow theme");
        eq(Features.settingsKeyAllowed("lang"), true, "allow lang");
        eq(Features.settingsKeyAllowed("layout"), true, "allow layout");
        eq(Features.settingsKeyAllowed("wallpaper"), true, "allow wallpaper");
        eq(Features.settingsKeyAllowed("privacy_mode"), true, "allow privacy");
        eq(Features.settingsKeyAllowed("delay_min_sec"), true, "allow jeda");
        eq(Features.settingsKeyAllowed("quota_daily"), true, "allow kuota");
        eq(Features.settingsKeyAllowed("summary_enabled"), true, "allow ringkasan");
        eq(Features.settingsKeyAllowed("pin_hash"), false, "tolak pin");
        eq(Features.settingsKeyAllowed("backup_pw_ct"), false, "tolak password backup");
        eq(Features.settingsKeyAllowed("proxy_pass"), false, "tolak proxy pass");
        eq(Features.settingsKeyAllowed("session_token"), false, "tolak token sesi");
        eq(Features.settingsKeyAllowed("cookie_x"), false, "tolak cookie");
        eq(Features.settingsKeyAllowed(""), false, "tolak kosong");
        eq(Features.settingsKeyAllowed(null), false, "tolak null");
        eq(Features.settingsKeyAllowed("acak_unknown"), false, "tolak tak dikenal");
        // --- v1.8.0 Liquid Glass: kontras permukaan kaca kasus terburuk ---
        eq(Features.settingsKeyAllowed("liquid_glass"), true, "allow liquid glass");
        // Terang: teks gelap + muted glass di atas kaca putih 72% di atas wallpaper hitam
        int surfLight = Features.composite(0xFFFFFF, Features.GLASS_LIGHT_ALPHA_MIN, 0x000000);
        eq(Features.contrastRatio(0x2B2320, surfLight) >= 4.5, true, "glass terang teks");
        eq(Features.contrastRatio(Features.GLASS_MUTED_LIGHT, surfLight) >= 4.5, true, "glass terang muted");
        eq(Features.contrastRatio(Features.GLASS_ACCENT_LIGHT, surfLight) >= 4.5, true, "glass terang aksen");
        // Gelap: teks putih + muted 85% di atas kaca gelap 65% di atas wallpaper putih
        int surfDark = Features.composite(0x1B1430, Features.GLASS_DARK_ALPHA_MIN, 0xFFFFFF);
        eq(Features.contrastRatio(0xFFFFFF, surfDark) >= 4.5, true, "glass gelap teks");
        int mutedDark = Features.composite(0xFFFFFF, 0.85, surfDark);
        eq(Features.contrastRatio(mutedDark, surfDark) >= 4.5, true, "glass gelap muted");
        eq(Features.contrastRatio(0x000000, 0xFFFFFF) > 20.0, true, "kontras hitam putih");
        eq(Features.composite(0xFFFFFF, 1.0, 0x000000), 0xFFFFFF, "composite opaque");
        eq(Features.composite(0xFFFFFF, 0.0, 0x123456), 0x123456, "composite transparan");
        // --- v1.9.0 Liquid Glass cair: matematika spring/sheen/jelly ---
        eq(Features.liquidClamp01(-1), 0.0, "clamp01 bawah");
        eq(Features.liquidClamp01(2), 1.0, "clamp01 atas");
        eq(Features.liquidClamp01(0.5), 0.5, "clamp01 tengah");
        // Sheen diam di tengah, geser mengikuti sentuhan/scroll, terbatas 0..1
        eq(Features.sheenPhase(0.5, 0), 0.5, "sheen diam tengah");
        eq(Features.sheenPhase(0.5, 1000) <= 1.0, true, "sheen clamp atas");
        eq(Features.sheenPhase(0.5, -1000) >= 0.0, true, "sheen clamp bawah");
        eq(Features.sheenPhase(0.5, 120) > 0.5, true, "sheen ikut arah");
        // Jelly: tekan memampat Y, melebar X sedikit; lepas kembali 1
        eq(Features.jellyScaleX(true) > 1.0, true, "jelly X melebar");
        eq(Features.jellyScaleY(true) < 1.0, true, "jelly Y memampat");
        eq(Features.jellyScaleX(false), 1.0, "jelly X lepas");
        eq(Features.jellyScaleY(false), 1.0, "jelly Y lepas");
        // Stretch nav di tengah perjalanan >1, di ujung =1 (meleleh lalu menetap)
        eq(Features.navStretch(0), 1.0, "stretch awal");
        eq(Features.navStretch(1), 1.0, "stretch akhir");
        eq(Features.navStretch(0.5) > 1.15, true, "stretch tengah meleleh");
        // v1.9.1 highlight tepi: pita specular tak pernah melintasi permukaan
        eq(Features.liquidSpecularHeight(48, 1) <= 48 * 0.45, true, "specular chip terbatas");
        eq(Features.liquidSpecularHeight(600, 2) <= 112, true, "specular kartu maks 56dp");
        eq(Features.liquidSpecularHeight(0, 2), 0.0, "specular nol");
        eq(Features.liquidInnerEdgeVisible(48), false, "tepi dalam chip mati");
        eq(Features.liquidInnerEdgeVisible(128), true, "tepi dalam kartu hidup");
        eq(Features.navStretch(-1), 1.0, "stretch clamp bawah");
        eq(Features.navStretch(2), 1.0, "stretch clamp atas");
        // Posisi indikator nav: interpolasi antar sel
        eq(Features.navIndicatorX(0, 3, 80, 0), 0.0, "nav x awal");
        eq(Features.navIndicatorX(0, 3, 80, 1), 240.0, "nav x akhir");
        eq(Features.navIndicatorX(1, 2, 80, 0.5), 120.0, "nav x tengah");
        // --- v1.9.2 A1: pemulihan slot hanya dengan bukti pernah login ---
        eq(Features.slotRecoverable(false, false, true), true, "A1 ever-login pulih");
        eq(Features.slotRecoverable(false, false, false), false, "A1 metadata saja tidak pulih");
        eq(Features.slotRecoverable(false, true, true), false, "A1 reset tertunda tidak pulih");
        eq(Features.slotRecoverable(true, false, true), false, "A1 sudah tertaut tidak dihitung");
        // --- v1.9.2 A2/A4: target dedup + validasi rentang ---
        eq(Features.dedupTargets(Arrays.asList(3, 1, 3, 0, 21, 1, -1), 20).toString(),
           "[3, 1]", "A4 target dedup urutan asli");
        eq(Features.dedupTargets(null, 20).toString(), "[]", "A2 target null aman");
        // --- v1.9.2 A4/A20: sanitasi impor pengaturan ---
        eq(Features.sanitizeImportedSetting("bc_delay_max", "999999", "0"), "600", "A4 jeda raksasa clamp");
        eq(Features.sanitizeImportedSetting("bc_delay_min", "-5", "0"), "0", "A4 jeda negatif clamp");
        eq(Features.sanitizeImportedSetting("offline_retry_max", "99", "3"), "10", "A4 retry clamp");
        eq(Features.sanitizeImportedSetting("send_limit_day", "abc", "0"), null, "A4 kuota bukan angka ditolak");
        eq(Features.sanitizeImportedSetting("daily_summary_hour", "25", "7"), "23", "A4 jam clamp");
        eq(Features.sanitizeImportedSetting("lang", "fr", "id"), null, "A4 bahasa tak dikenal ditolak");
        eq(Features.sanitizeImportedSetting("lang", "en", "id"), "en", "A4 bahasa sah");
        eq(Features.sanitizeImportedSetting("backup_interval", "hourly", "off"), null, "A4 interval tak dikenal ditolak");
        eq(Features.sanitizeImportedSetting("privacy_mode", "0", "1"), null, "A4 impor tak mematikan privasi");
        eq(Features.sanitizeImportedSetting("privacy_mode", "1", "0"), "1", "A4 impor boleh menyalakan privasi");
        eq(Features.sanitizeImportedSetting("pin_hash", "x", ""), null, "A4 kunci terlarang ditolak");
        eq(Features.sanitizeImportedSetting("liquid_glass", "true", "1"), "1", "A4 boolean dinormalkan");
        eq(Features.sanitizeImportedSetting("liquid_glass", "maybe", "1"), null, "A4 boolean aneh ditolak");
        eq(Features.importArrayShouldReplace(5, 0), false, "A20 array kosong tak menghapus data");
        eq(Features.importArrayShouldReplace(0, 0), true, "A20 array kosong atas kosong boleh");
        eq(Features.importArrayShouldReplace(5, 3), true, "A20 array berisi menggantikan");
        eq(Features.isAttachFileName("attach_123_ab.jpg"), true, "A4 nama lampiran sah");
        eq(Features.isAttachFileName("../attach_1.jpg"), false, "A4 lampiran traversal ditolak");
        eq(Features.isAttachFileName("foto.jpg"), false, "A4 lampiran bukan pola aplikasi ditolak");
        // --- v1.9.2 A7: klasifikasi jaringan / captive portal ---
        eq(Features.classifyNetwork(false, false, false, false), Features.NET_OFFLINE, "A7 tanpa jaringan");
        eq(Features.classifyNetwork(true, true, true, false), Features.NET_VALIDATED, "A7 tervalidasi");
        eq(Features.classifyNetwork(true, true, false, true), Features.NET_CAPTIVE, "A7 captive portal");
        eq(Features.classifyNetwork(true, true, false, false), Features.NET_UNVALIDATED, "A7 belum tervalidasi");
        eq(Features.networkUsableForSend(Features.NET_VALIDATED), true, "A7 validated boleh kirim");
        eq(Features.networkUsableForSend(Features.NET_CAPTIVE), false, "A7 captive jangan bakar kiriman");
        eq(Features.networkUsableForSend(Features.NET_UNVALIDATED), false, "A7 unvalidated antre dulu");
        eq(Features.networkUsableForSend(Features.NET_UNKNOWN), true, "A7 tak terbaca tidak memblokir");
        eq(Features.networkFailureRetryable(false, false, false, false, Features.NET_CAPTIVE),
           true, "A7 gagal captive antre ulang");
        eq(Features.networkFailureRetryable(false, true, false, false, Features.NET_CAPTIVE),
           false, "A7 sudah terklik tidak diulang");
        eq(Features.networkFailureRetryable(false, false, true, false, Features.NET_OFFLINE),
           false, "A7 tidak-pasti tidak diulang");
        eq(Features.networkFailureRetryable(true, false, false, false, Features.NET_OFFLINE),
           false, "A7 sukses bukan retry");
        eq(Features.networkFailureRetryable(false, false, false, true, Features.NET_OFFLINE),
           false, "A7 dilewati bukan retry jaringan");
        eq(Features.networkFailureRetryable(false, false, false, false, Features.NET_VALIDATED),
           false, "A7 gagal saat validated bukan sebab jaringan");
        // --- v1.9.2 A8: jurnal inflight antrean offline ---
        eq(Features.inflightOfflineAction(true, 999_999), Features.INFLIGHT_DROP, "A8 job sudah ada buang jurnal");
        eq(Features.inflightOfflineAction(false, 1_000), Features.INFLIGHT_WAIT, "A8 klaim segar tunggu");
        eq(Features.inflightOfflineAction(false, 999_999), Features.INFLIGHT_REQUEUE, "A8 klaim basi antre ulang");
        // --- v1.9.2 A9: urutan rantai ---
        int[] chainOutcomes = {Features.STEP_OK, Features.STEP_FAILED,
                Features.STEP_PENDING, Features.STEP_PENDING};
        eq(Features.chainFirstBlockedStep(chainOutcomes), 1, "A9 langkah gagal pertama");
        eq(Features.chainRetryStepIndices(chainOutcomes, 4).toString(), "[1, 2, 3]",
           "A9 retry dari gagal sampai akhir berurutan");
        eq(Features.chainStepMayRun(chainOutcomes, 2), false, "A9 langkah sesudah gagal ditahan");
        eq(Features.chainStepMayRun(new int[]{Features.STEP_OK, Features.STEP_OK,
                Features.STEP_PENDING}, 2), true, "A9 semua sebelumnya ok boleh jalan");
        eq(Features.chainFirstBlockedStep(new int[]{Features.STEP_OK, Features.STEP_OK}), -1,
           "A9 tanpa blokir");
        eq(Features.chainRetryStepIndices(new int[]{Features.STEP_OK}, 1).toString(), "[]",
           "A9 tanpa retry");
        // --- v1.9.2 A12: kuota menghitung kiriman terklik/tidak-pasti juga ---
        eq(Features.sendCountsTowardQuota(true, false, false, false), true, "A12 terverifikasi hitung");
        eq(Features.sendCountsTowardQuota(false, true, false, false), true, "A12 terklik hitung");
        eq(Features.sendCountsTowardQuota(false, false, true, false), true, "A12 tidak-pasti hitung");
        eq(Features.sendCountsTowardQuota(false, false, false, false), false, "A12 gagal sebelum klik tidak hitung");
        eq(Features.sendCountsTowardQuota(false, true, false, true), false, "A12 dilewati tidak hitung");
        // --- v1.9.2 A13: kesehatan selector dua probe + kedaluwarsa ---
        eq(Features.selectorHealthState(1, 1, 1_000), Features.SELECTOR_HEALTHY, "A13 dua probe ok sehat");
        eq(Features.selectorHealthState(1, -1, 1_000), Features.SELECTOR_PARTIAL, "A13 detect saja sebagian");
        eq(Features.selectorHealthState(1, 0, 1_000), Features.SELECTOR_BROKEN, "A13 send rusak bukan sehat");
        eq(Features.selectorHealthState(0, -1, 1_000), Features.SELECTOR_BROKEN, "A13 detect gagal rusak");
        eq(Features.selectorHealthState(1, 1, Features.SELECTOR_FRESH_MS + 1),
           Features.SELECTOR_STALE, "A13 catatan basi kedaluwarsa");
        eq(Features.selectorHealthState(-1, -1, 1_000), Features.SELECTOR_UNKNOWN, "A13 belum diprobe");
        // --- v1.9.2 A15: cap catatan/detail + label event manusiawi ---
        eq(Features.capText("abcdef", 3), "abc", "A15 cap teks");
        eq(Features.capText(null, 3), "", "A15 cap null");
        eq(Features.slotEventLabel("proxy_fail", false), "Proxy gagal", "A15 label proxy ID");
        eq(Features.slotEventLabel("proxy_fail", true), "Proxy failed", "A15 label proxy EN");
        eq(Features.slotEventLabel("reset", false), "Akun direset", "A15 label reset");
        eq(Features.slotEventLabel("kode_aneh", false), "Kejadian lain", "A15 label tak dikenal generik");
        // --- v1.9.2 A17: urutan variabel tunggal + {kemarin} tanpa jam ---
        eq(Features.fillDynamicVars("{kemarin}", now, false), "13 Des", "A17 kemarin tanggal saja ID");
        eq(Features.fillDynamicVars("{yesterday}", now, true), "13 Dec", "A17 yesterday tanggal saja EN");
        eq(Features.fillAllVars("Halo {nama} {hari} {jam}", "Budi {jam}", "x", "y", now, false, true),
           "Halo Budi {jam} Senin 09.05", "A17 nama tak ikut terisi variabel waktu");
        eq(Features.fillTemplate("{nama} di {grup}", "A {grup}", "x", "Tim {nama}"),
           "A {grup} di Tim {nama}", "A17 nilai sisipan tak terisi ulang");
        eq(Features.fillAllVars("{nama} {jam}", "Budi", "x", "y", now, false, false),
           "{nama} {jam}", "A17 variabel mati utuh");
        // --- v1.9.3 jalur login: klasifikasi host navigasi slot ---
        // Muse sendiri (bridge hanya di sini, https saja)
        eq(Features.classifyNav("https", "muse.ai", "/"), Features.NAV_MUSE, "nav muse");
        eq(Features.classifyNav("https", "www.muse.ai", "/chat"), Features.NAV_MUSE, "nav www muse");
        eq(Features.classifyNav("http", "muse.ai", "/"), Features.NAV_MUSE, "nav muse http redirect");
        eq(Features.bridgeAllowed("https", "muse.ai"), true, "bridge muse https");
        eq(Features.bridgeAllowed("https", "www.muse.ai"), true, "bridge www muse");
        eq(Features.bridgeAllowed("http", "muse.ai"), false, "bridge muse http ditolak");
        eq(Features.bridgeAllowed("https", "www.facebook.com"), false, "bridge facebook ditolak");
        eq(Features.bridgeAllowed("https", "auth.muse.ai"), false, "bridge auth muse ditolak");
        // Facebook OAuth: apex + subdomain Meta (dialog/redirect/checkpoint)
        eq(Features.classifyNav("https", "facebook.com", "/aymh/redirect"), Features.NAV_AUTH, "nav fb aymh");
        eq(Features.classifyNav("https", "www.facebook.com", "/dialog/oauth"), Features.NAV_AUTH, "nav fb dialog");
        eq(Features.classifyNav("https", "m.facebook.com", "/login"), Features.NAV_AUTH, "nav fb mobile");
        eq(Features.classifyNav("https", "web.facebook.com", "/"), Features.NAV_AUTH, "nav fb web");
        eq(Features.classifyNav("https", "l.facebook.com", "/l.php"), Features.NAV_AUTH, "nav fb shim");
        eq(Features.classifyNav("https", "accountscenter.facebook.com", "/"), Features.NAV_AUTH, "nav fb accountscenter");
        eq(Features.classifyNav("https", "WWW.FACEBOOK.COM.", "/dialog/oauth"), Features.NAV_AUTH, "nav fb case+titik");
        // Google / Apple / Clerk-muse / penyedia lama
        eq(Features.classifyNav("https", "accounts.google.com", "/o/oauth2/v2/auth"), Features.NAV_AUTH, "nav google");
        eq(Features.classifyNav("https", "accounts.youtube.com", "/accounts/SetSID"), Features.NAV_AUTH, "nav google setsid yt");
        eq(Features.classifyNav("https", "www.google.com", "/accounts/SetSID"), Features.NAV_AUTH, "nav google setsid");
        eq(Features.classifyNav("https", "www.google.com", "/search"), Features.NAV_EXTERNAL, "nav google search keluar");
        eq(Features.classifyNav("https", "mail.google.com", "/"), Features.NAV_EXTERNAL, "nav gmail keluar");
        eq(Features.classifyNav("https", "appleid.apple.com", "/auth/authorize"), Features.NAV_AUTH, "nav apple");
        eq(Features.classifyNav("https", "auth.muse.ai", "/"), Features.NAV_AUTH, "nav auth muse");
        eq(Features.classifyNav("https", "login.muse.ai", "/"), Features.NAV_AUTH, "nav login muse");
        eq(Features.classifyNav("https", "clerk.muse.ai", "/"), Features.NAV_AUTH, "nav clerk muse");
        eq(Features.classifyNav("https", "login.microsoftonline.com", "/"), Features.NAV_AUTH, "nav microsoft");
        eq(Features.classifyNav("https", "github.com", "/login/oauth/authorize"), Features.NAV_AUTH, "nav github login");
        eq(Features.classifyNav("https", "github.com", "/loginxyz"), Features.NAV_EXTERNAL, "nav github bukan login");
        eq(Features.classifyNav("https", "github.com", "/"), Features.NAV_EXTERNAL, "nav github keluar");
        // Host jahat mirip: tidak boleh lolos sebagai auth/muse
        eq(Features.classifyNav("https", "evilfacebook.com", "/"), Features.NAV_EXTERNAL, "nav evilfacebook");
        eq(Features.classifyNav("https", "facebook.com.evil.com", "/"), Features.NAV_EXTERNAL, "nav fb suffix jahat");
        eq(Features.classifyNav("https", "muse.ai.evil.com", "/"), Features.NAV_EXTERNAL, "nav muse suffix jahat");
        eq(Features.classifyNav("https", "evilmuse.ai", "/"), Features.NAV_EXTERNAL, "nav evilmuse");
        eq(Features.classifyNav("https", "accounts.google.com.evil.com", "/"), Features.NAV_EXTERNAL, "nav google suffix jahat");
        eq(Features.classifyNav("https", "appleid.apple.com.evil.com", "/"), Features.NAV_EXTERNAL, "nav apple suffix jahat");
        eq(Features.classifyNav("https", "facebook.com@evil.com", "/"), Features.NAV_EXTERNAL, "nav userinfo jahat");
        eq(Features.classifyNav("https", "xn--fcebook-2ya.com", "/"), Features.NAV_EXTERNAL, "nav punycode mirip");
        eq(Features.classifyNav("https", ".facebook.com", "/"), Features.NAV_EXTERNAL, "nav titik depan");
        eq(Features.classifyNav("https", "face book.com", "/"), Features.NAV_EXTERNAL, "nav spasi host");
        eq(Features.classifyNav("https", "", "/"), Features.NAV_EXTERNAL, "nav host kosong");
        eq(Features.classifyNav("https", null, "/"), Features.NAV_EXTERNAL, "nav host null");
        // Skema: auth http = downgrade keluar; skema berbahaya diblokir, bukan intent
        eq(Features.classifyNav("http", "www.facebook.com", "/dialog/oauth"), Features.NAV_EXTERNAL, "nav fb http keluar");
        eq(Features.classifyNav("http", "accounts.google.com", "/"), Features.NAV_EXTERNAL, "nav google http keluar");
        eq(Features.classifyNav("javascript", "muse.ai", ""), Features.NAV_BLOCKED, "nav javascript blokir");
        eq(Features.classifyNav("data", null, ""), Features.NAV_BLOCKED, "nav data blokir");
        eq(Features.classifyNav("file", null, "/etc/passwd"), Features.NAV_BLOCKED, "nav file blokir");
        eq(Features.classifyNav("content", "com.evil", "/"), Features.NAV_BLOCKED, "nav content blokir");
        eq(Features.classifyNav("blob", "muse.ai", ""), Features.NAV_BLOCKED, "nav blob blokir");
        eq(Features.classifyNav("tel", null, ""), Features.NAV_EXTERNAL, "nav tel keluar");
        eq(Features.classifyNav("mailto", null, ""), Features.NAV_EXTERNAL, "nav mailto keluar");
        eq(Features.classifyNav("https", "example.com", "/artikel"), Features.NAV_EXTERNAL, "nav situs lain keluar");
        // Cookie pihak ketiga hanya selama alur auth / belum tertaut
        eq(Features.thirdPartyCookiesWanted(Features.NAV_AUTH, true, false), true, "cookie auth host");
        eq(Features.thirdPartyCookiesWanted(Features.NAV_MUSE, false, false), true, "cookie belum tertaut");
        eq(Features.thirdPartyCookiesWanted(Features.NAV_MUSE, true, true), true, "cookie kembali dari auth");
        eq(Features.thirdPartyCookiesWanted(Features.NAV_MUSE, true, false), true, "cookie selalu aktif v1.9.5");
        eq(Features.thirdPartyCookiesWanted(Features.NAV_EXTERNAL, false, true), true, "cookie eksternal login aktif");
        // v1.9.5 rantai redirect login tidak diputus (logika Musenatix)
        eq(Features.classifyNav("https", "accounts.muse.ai", "/sign-in"), Features.NAV_AUTH, "nav accounts muse");
        eq(Features.classifyNav("https", "muse.clerk.accounts.dev", "/sign-in"), Features.NAV_AUTH, "nav clerk hosted");
        eq(Features.classifyNav("https", "www.meta.com", "/"), Features.NAV_AUTH, "nav meta");
        eq(Features.classifyNav("https", "connect.facebook.net", "/"), Features.NAV_AUTH, "nav fb net");
        eq(Features.classifyNav("https", "clerk.accounts.dev.evil.com", "/"), Features.NAV_EXTERNAL, "nav clerk suffix jahat");
        eq(Features.navStaysInside(Features.NAV_EXTERNAL, true, false, false), true, "hop asing saat belum tertaut di dalam");
        eq(Features.navStaysInside(Features.NAV_EXTERNAL, true, true, true), true, "hop asing alur auth di dalam");
        eq(Features.navStaysInside(Features.NAV_EXTERNAL, true, true, false), false, "tautan eksternal tertaut keluar");
        eq(Features.navStaysInside(Features.NAV_EXTERNAL, false, false, true), false, "http asing tidak ditahan");
        eq(Features.navStaysInside(Features.NAV_BLOCKED, true, false, true), false, "skema berbahaya tidak di dalam");
        eq(Features.navStaysInside(Features.NAV_AUTH, true, true, false), true, "auth selalu di dalam");
        eq(Features.navStaysInside(Features.NAV_MUSE, false, true, false), true, "muse http redirect di dalam");
        // Halaman kosong + timeout memuat
        eq(Features.isBlankPage(0, 0), true, "kosong total");
        eq(Features.isBlankPage(0, 2), true, "kosong elemen minim");
        eq(Features.isBlankPage(120, 40), false, "berisi bukan kosong");
        eq(Features.isBlankPage(0, 300), false, "aplikasi canvas bukan kosong");
        eq(Features.loadTimedOut(1_000, 1_000 + 29_999, false), false, "timeout belum");
        eq(Features.loadTimedOut(1_000, 1_000 + 30_000, false), true, "timeout 30 dtk");
        eq(Features.loadTimedOut(1_000, 1_000 + 60_000, true), false, "selesai bukan timeout");
        // Nama profil dari probe avatar: hanya nama manusiawi bersih
        eq(Features.cleanProfileName("Budi Santoso"), "Budi Santoso", "nama profil bersih");
        eq(Features.cleanProfileName("  Budi   Santoso "), "Budi Santoso", "nama profil rapikan");
        eq(Features.cleanProfileName("budi@example.com"), "", "nama email ditolak");
        eq(Features.cleanProfileName("Profile picture"), "", "nama generik ditolak");
        eq(Features.cleanProfileName("avatar"), "", "nama avatar ditolak");
        eq(Features.cleanProfileName("https://evil.example/x"), "", "nama url ditolak");
        eq(Features.cleanProfileName(""), "", "nama kosong");
        eq(Features.cleanProfileName(null), "", "nama null");
        eq(Features.cleanProfileName("A"), "", "nama satu huruf ditolak");
        // Label event auth manusiawi
        eq(Features.slotEventLabel("auth", false), "Login dimulai", "label auth ID");
        eq(Features.slotEventLabel("auth", true), "Sign-in started", "label auth EN");
        eq(Features.slotEventLabel("auth_fail", false), "Login bermasalah", "label auth gagal ID");
        // --- v1.9.6 deteksi tertaut: chat vs login vs kedaluwarsa ---
        // linkState(composer, chatContent, appChrome, loginPath, password, signInBtn)
        eq(Features.linkState(true, true, true, false, false, false),
           Features.LINK_LINKED, "chat onboarding tertaut");
        eq(Features.linkState(true, false, true, false, false, false),
           Features.LINK_LINKED, "chat kosong + chrome aplikasi tertaut");
        eq(Features.linkState(false, true, true, false, false, false),
           Features.LINK_LINKED, "isi chat tanpa komposer tertaut");
        eq(Features.linkState(true, false, false, false, false, false),
           Features.LINK_UNKNOWN, "komposer tamu saja belum bukti");
        eq(Features.linkState(false, false, false, true, false, false),
           Features.LINK_LOGIN, "path login");
        eq(Features.linkState(false, false, false, false, true, false),
           Features.LINK_LOGIN, "input password");
        eq(Features.linkState(false, false, false, false, false, true),
           Features.LINK_LOGIN, "tombol masuk saja");
        eq(Features.linkState(false, false, false, false, false, false),
           Features.LINK_UNKNOWN, "halaman memuat belum diketahui");
        eq(Features.linkState(true, true, true, false, true, false),
           Features.LINK_LINKED, "chat menang atas sisa form login");
        eq(Features.linkState(false, false, true, true, true, true),
           Features.LINK_LOGIN, "kedaluwarsa: chrome sisa + login penuh");

        // --- v1.9.7 Talk: putusan balasan + bubble ---
        eq(Features.replyVerdict("lama", "halo halo\nHalo juga!", "halo halo", false, 0),
           Features.REPLY_DONE, "balasan memuat gema pesan tetap selesai");
        eq(Features.replyVerdict("", "halo halo", "halo halo", false, 0),
           Features.REPLY_WAIT, "gema saja bukan balasan");
        eq(Features.replyVerdict("lama", "lama", "halo", false, 0),
           Features.REPLY_WAIT, "baseline sama menunggu");
        eq(Features.replyVerdict("lama", "jawaban baru", "halo", true, 0),
           Features.REPLY_WAIT, "masih menulis menunggu");
        eq(Features.replyVerdict("lama", "jawaban baru", "halo", true, 2),
           Features.REPLY_WAIT, "v1.10.1 stabil 2 polling selagi menulis belum selesai");
        // --- v1.10.1 balasan kepotong "Still sending" (bukti lapangan) ---
        eq(Features.replyVerdict("", "Still sending", "maksudnya?", true, 2),
           Features.REPLY_WAIT, "Still sending bukan jawaban");
        eq(Features.replyVerdict("", "Still sending", "maksudnya?", false, 9),
           Features.REPLY_WAIT, "Still sending tidak pernah selesai");
        eq(Features.extractReply("", "Still sending", "maksudnya?"),
           "", "placeholder dibuang dari kandidat");
        eq(Features.extractReply("", "Phoenix is responding\nHalo juga!", "halo"),
           "Halo juga!", "baris penanda nama+is responding dibuang");
        eq(Features.replyVerdict("lama", "jawaban baru", "halo", true, 6),
           Features.REPLY_DONE, "stabil 6 polling pengaman label stop menetap");
        eq(Features.replyVerdict("lama", "Thinking…", "halo", true, 6),
           Features.REPLY_WAIT, "Thinking bukan jawaban walau stabil lama");
        eq(Features.replyVerdict("lama", "Sedang berpikir", "halo", false, 0),
           Features.REPLY_WAIT, "penanda ID bukan jawaban");
        // --- v1.10.3 percepat balasan: sinyal nyata + polling 900ms ---
        eq(Features.REPLY_POLL_MS, 900L, "polling balasan 900ms");
        eq(Features.replyVerdict("lama", "jawaban utuh panjang sekali", "halo", true, 2, true),
           Features.REPLY_DONE, "stop menetap tapi komposer aktif+stabil 2 selesai cepat");
        eq(Features.replyVerdict("lama", "jawaban utuh panjang sekali", "halo", true, 1, true),
           Features.REPLY_WAIT, "komposer aktif stabil 1 belum selesai");
        eq(Features.replyVerdict("", "Still sending", "halo", true, 9, true),
           Features.REPLY_WAIT, "Still sending tak selesai walau komposer aktif");
        eq(Features.replyVerdict("lama", "jawaban utuh panjang sekali", "halo", true, 5, false),
           Features.REPLY_DONE, "pengaman stabil 5 polling 900ms");
        eq(Features.replyVerdict("lama", "jawaban utuh panjang sekali", "halo", true, 4, false),
           Features.REPLY_WAIT, "stabil 4 tanpa komposer aktif menunggu");
        eq(Features.extractReply("lama", "halo halo\nHalo juga!", "halo halo"),
           "Halo juga!", "ekstrak buang gema");
        eq(Features.extractReply("lama", "lama\nhalo\njawaban", "halo"),
           "jawaban", "ekstrak buang baseline+gema");
        // --- v1.10.6 balasan tertangkap reaksi emoji (bukti lapangan) ---
        eq(Features.isEmojiOnlyReply("\uD83D\uDD25"), true, "api saja emoji-only");
        eq(Features.isEmojiOnlyReply("Gas! \uD83D\uDD25"), false, "kalimat+emoji bukan emoji-only");
        eq(Features.extractReply("", "ayo farming\n\uD83D\uDD25\nGas! \uD83D\uDD25\nCaranya begini",
           "ayo farming"), "Gas! \uD83D\uDD25\nCaranya begini",
           "baris reaksi sebelum jawaban utama dibuang");
        eq(Features.replyVerdict("", "\uD83D\uDD25", "ayo farming", true, 9, true),
           Features.REPLY_WAIT, "reaksi saja selagi menulis tidak selesai");
        eq(Features.replyVerdict("", "\uD83D\uDD25", "ayo farming", false, 2, true),
           Features.REPLY_WAIT, "emoji saja stabil sebentar belum selesai");
        eq(Features.replyVerdict("", "\uD83D\uDD25", "ayo farming", false, 8, true),
           Features.REPLY_DONE, "balasan sah hanya emoji diterima sesudah berhenti+stabil wajar");
        eq(Features.replyVerdict("", "\uD83D\uDD25\nGas! Caranya begini\nFarming skill buat kerja",
           "ayo farming", false, 0, true),
           Features.REPLY_DONE, "jawaban utama+opsi sesudah reaksi selesai utuh");
        // --- v1.12.1 balasan tertangkap script halaman (bukti lapangan) ---
        eq(Features.isScriptJunkReply("Phoenix\nrequestAnimationFrame(function(){$RT=performance.now()});\n(globalThis[\"TURBOPACK\"]||[]).push({})"),
           true, "dump TURBOPACK script junk");
        eq(Features.isScriptJunkReply("self.__next_f.push([1,\"x\"])"), true, "__next_f script junk");
        eq(Features.isScriptJunkReply("static/immutable/chunks/abc.js"), true, "chunk path script junk");
        eq(Features.isScriptJunkReply("Halo juga! Gas farming"), false, "jawaban asli bukan script junk");
        eq(Features.replyVerdict("", "Phoenix\nrequestAnimationFrame(function(){$RT=performance.now()});\nTURBOPACK chunks",
           "halo", false, 9, true), Features.REPLY_WAIT, "script junk tidak pernah selesai");
        eq(Features.extractReply("", "halo\nHalo juga!\nrequestAnimationFrame(function(){});\nTURBOPACK",
           "halo"), "Halo juga!", "script sesudah jawaban asli dipotong");
        // --- v1.9.8 rantai Talk: verifikasi multi-sinyal + balasan sama baseline ---
        eq(Features.replyVerdict("Halo juga!", "halo halo\nHalo juga!", "halo halo", false, 2),
           Features.REPLY_DONE, "balasan sama baseline stabil selesai");
        eq(Features.verifySent(true, false, false, true, 1), false,
           "found lama saja bukan terkirim");
        eq(Features.verifySent(true, true, false, true, 1), true,
           "found+berubah terkirim");
        eq(Features.verifySent(true, false, true, true, 1), true,
           "found+komposer kosong terkirim");
        eq(Features.verifySent(false, true, true, true, 0), true,
           "klik+kosong+berubah terkirim");
        eq(Features.verifySent(false, false, true, true, 0), false,
           "kosong saja belum terkirim");
        eq(Features.phaseWatchdogMillis(0), 45_000L, "watchdog detect");
        eq(Features.phaseWatchdogMillis(4), 0L, "watchdog reply deadline global");
        eq(Features.bubbleMaxWidthDp(320), 272, "bubble maks 320");
        eq(Features.bubbleMaxWidthDp(360), 306, "bubble maks 360");
        eq(Features.bubbleMaxWidthDp(412), 350, "bubble maks 412");
        // --- v1.9.9 Talk/Broadcast di latar ---
        eq(Features.dispatchRoute(true, false, 0), Features.ROUTE_WAIT_ACK,
           "slot hangat tunggu ack broadcast");
        eq(Features.dispatchRoute(true, true, 100), Features.ROUTE_BACKGROUND,
           "ack broadcast = jalan di latar tanpa buka halaman");
        eq(Features.dispatchRoute(true, false, 3000), Features.ROUTE_LAUNCH_THEN_BACK,
           "hangat tapi ack tak datang = buka lalu kembali");
        eq(Features.dispatchRoute(false, false, 0), Features.ROUTE_LAUNCH_THEN_BACK,
           "slot dingin buka lalu kembali");
        // --- v1.10.0 slot dingin ditunggu siap di depan dulu ---
        eq(Features.shouldAutoBackground(true, false, true, false), false,
           "slot dingin belum siap: tetap di depan, jangan kembali dulu");
        eq(Features.shouldAutoBackground(true, false, true, true), true,
           "slot dingin komposer terdeteksi: baru kembali ke Talk");
        eq(Features.shouldAutoBackground(true, true, true, true), false,
           "sudah di latar, buka manual tidak dilawan");
        eq(Features.shouldAutoBackground(false, false, true, true), false,
           "job di halaman yang sedang dilihat tidak dipindah");
        eq(Features.shouldAutoBackground(true, false, false, true), false,
           "job selesai tidak dipindah oleh jalur siap");
        eq(Features.coldJobPageReady("talk", 0), false,
           "talk fase detect belum siap");
        eq(Features.coldJobPageReady("talk", 1), true,
           "talk fase insert = komposer terdeteksi, siap ke latar");
        eq(Features.coldJobPageReady("broadcast", 4), true,
           "broadcast fase balasan siap ke latar");
        eq(Features.coldJobPageReady("usage", 0), true,
           "job non-kirim tidak ditahan di depan");
        // --- v1.10.2 hapus riwayat Talk ---
        eq(Features.talkClearConfirm(false, 1, 5, 2, false),
           "5 pesan di ruangan ini dihapus permanen, termasuk 2 pesan berbintang. "
           + "Ruangan tetap ada. Hanya riwayat lokal di aplikasi yang dihapus; "
           + "chat di akun Muse tidak disentuh.", "konfirmasi hapus ruangan ID");
        eq(Features.talkClearConfirm(true, 3, 1, 0, true),
           "1 message in 3 rooms will be permanently deleted. The rooms stay. "
           + "Only the local history in this app is deleted; chats in your Muse "
           + "accounts are not touched.", "konfirmasi hapus semua EN plural");
        eq(Features.talkClearConfirm(false, 1, 0, 0, false),
           "Ruangan ini belum punya riwayat pesan.", "konfirmasi kosong ID");
        eq(Features.talkClearDone(false, 5, false), "Riwayat ruangan dihapus (5 pesan)",
           "selesai hapus ruangan ID");
        eq(Features.talkClearDone(true, 1, true), "All Talk history deleted (1 message)",
           "selesai hapus semua EN");
        // --- v1.10.4 eskalasi balasan kosong di latar (bukti lapangan) ---
        eq(Features.replyRecoveryStep(14_999, true, false), Features.REPLY_RECOVER_NONE,
           "kosong <15 dtk belum eskalasi");
        eq(Features.replyRecoveryStep(15_000, true, false), Features.REPLY_RECOVER_WAKE,
           "kosong 15 dtk bangunkan WebView");
        eq(Features.replyRecoveryStep(29_999, true, false), Features.REPLY_RECOVER_WAKE,
           "kosong <30 dtk tetap tahap bangunkan");
        eq(Features.replyRecoveryStep(30_000, true, false), Features.REPLY_RECOVER_RELOAD,
           "kosong 30 dtk muat ulang tanpa kirim ulang");
        eq(Features.replyRecoveryStep(50_000, true, false), Features.REPLY_RECOVER_FOREGROUND,
           "kosong 50 dtk bawa halaman ke depan");
        eq(Features.replyRecoveryStep(90_000, true, false), Features.REPLY_RECOVER_GIVE_UP,
           "kosong 90 dtk gagal jujur, bukan 234 dtk");
        eq(Features.replyRecoveryStep(120_000, false, false), Features.REPLY_RECOVER_NONE,
           "ada kandidat balasan tidak eskalasi");
        eq(Features.replyRecoveryStep(120_000, true, true), Features.REPLY_RECOVER_NONE,
           "Muse masih menulis tidak eskalasi");
        // --- v1.10.5 mode kirim andal (halaman depan) vs latar ---
        eq(Features.sendModeReliable(""), true, "mode kosong = andal (default)");
        eq(Features.sendModeReliable(null), true, "mode null = andal (default)");
        eq(Features.sendModeReliable("reliable"), true, "andal eksplisit");
        eq(Features.sendModeReliable("background"), false, "latar eksplisit");
        eq(Features.sendModeReliable("aneh"), true, "mode tak dikenal = andal aman");
        eq(Features.reliableForeground("talk", "reliable"), true, "talk andal di depan");
        eq(Features.reliableForeground("broadcast", ""), true, "broadcast default di depan");
        eq(Features.reliableForeground("talk", "background"), false, "talk latar tetap latar");
        eq(Features.reliableForeground("usage", "reliable"), false, "usage bukan kirim");
        eq(Features.reliableForeground("export", "reliable"), false, "export bukan kirim");
        eq(Features.dispatchRouteMode("reliable", true, false, 0),
           Features.ROUTE_FOREGROUND, "andal slot hangat tetap buka halaman");
        eq(Features.dispatchRouteMode("background", true, false, 0),
           Features.ROUTE_WAIT_ACK, "latar slot hangat tunggu ack");
        eq(Features.dispatchRouteMode("background", false, false, 0),
           Features.ROUTE_LAUNCH_THEN_BACK, "latar slot dingin buka lalu kembali");
        eq(Features.jobOverlayStage(0, false, false), "menyiapkan", "overlay fase detect");
        eq(Features.jobOverlayStage(3, true, false), "terkirim", "overlay terverifikasi");
        eq(Features.jobOverlayStage(4, true, false), "menulis", "overlay fase balasan");
        eq(Features.jobOverlayLabel(1, 3, "menulis", false),
           "Akun 2 dari 3 · Muse menulis…", "overlay progres multi ID");
        eq(Features.jobOverlayLabel(0, 1, "menyiapkan", true),
           "Preparing account page…", "overlay tunggal EN tanpa progres");
        // --- v1.11.0 paket rekomendasi ---
        eq(Features.nextEmptySlot(new boolean[]{true,false,true}), 2, "quick create slot kosong");
        eq(Features.nextEmptySlot(new boolean[]{true,true}), -1, "quick create penuh");
        eq(Features.relayAllowed(0,3,0,0,false), true, "relay putaran awal");
        eq(Features.relayAllowed(3,3,0,0,false), false, "relay batas putaran");
        eq(Features.relayAllowed(0,3,5,5,false), false, "relay kuota harian");
        eq(Features.relayAllowed(0,3,0,0,true), false, "relay berhenti manual");
        eq(Features.relayMentionSlots("halo @Budi dan @Akun 2, @Budiman bukan",
           Arrays.asList("Akun 1","Akun 2","Budi"), 1).toString(), "[3, 2]", "relay mention batas kata");
        eq(Features.auditGrade(90,false,1), 2, "audit sehat");
        eq(Features.auditGrade(90,true,1), 0, "audit kedaluwarsa");
        eq(Features.auditGrade(50,false,-1), 1, "audit perhatian");
        eq(Features.leakVerdict(true,false,"1.2.3.4","1.2.3.4"), 2, "bocor vpn ip sama");
        eq(Features.leakVerdict(false,true,"1.2.3.4","5.6.7.8"), 1, "proxy ip beda aman");
        eq(Features.leakVerdict(false,false,"1.2.3.4","1.2.3.4"), 0, "tanpa vpn proxy tak dinilai");
        eq(Features.httpsUrlOk("https://dav.example.com/museku/"), true, "webdav https ok");
        eq(Features.httpsUrlOk("http://dav.example.com/"), false, "http ditolak");
        eq(Features.httpsUrlOk("https://user:pass@dav.example.com/"), false, "kredensial di url ditolak");
        eq(Features.webdavConflict(2000,1000,true), true, "webdav konflik remote lebih baru");
        eq(Features.webdavConflict(500,1000,true), false, "webdav tanpa konflik");
        // --- v1.12.0 adopsi token + Bridge ---
        eq(Features.parseTokens("1,5 B"), 1_500_000_000L, "parse B");
        eq(Features.parseTokens("2 miliar"), 2_000_000_000L, "parse miliar");
        eq(Features.parseTokens("12.500"), 12_500L, "parse ribuan titik");
        eq(Features.usageCandidateScore("Usage Plan Pro 42,5% used Weekly limit resets Monday Additional tokens 1,2 juta left never expires") >= 6, true, "skor usage penuh");
        eq(Features.usageCandidateScore("Usage"), 1, "skor usage kepala saja");
        eq(Features.extraTokensLeft("Penggunaan Token\nToken tambahan: 1,2 juta tersisa\n42,5% terpakai"), 1_200_000L, "ekstra ID juta");
        eq(Features.extraTokensLeft("Additional tokens (850K tokens left) 12.5% used"), 850_000L, "ekstra EN K kurung");
        eq(Features.extraTokensLeft("Saldo kredit token 12.500"), 12_500L, "ekstra saldo kredit");
        eq(Features.extraUsedPercent("Additional tokens 1,2 juta left\n35,5% used"), 35.5, "persen ekstra desimal");
        eq(Features.weeklyUsedPercent("Weekly limit 42,5% terpakai\nToken tambahan 10% terpakai"), 42.5, "persen mingguan bukan ekstra");
        eq(Features.bridgeKeyKind("sb_publishable_abc"), 1, "bridge publishable anon");
        eq(Features.bridgeKeyKind("sb_secret_abc"), 2, "bridge secret ditolak");
        String jwtAnon = "eyJhbGciOiJIUzI1NiJ9." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"role\":\"anon\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".sig";
        String jwtSvc = "eyJhbGciOiJIUzI1NiJ9." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("{\"role\":\"service_role\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".sig";
        eq(Features.bridgeKeyKind(jwtAnon), 1, "bridge jwt anon");
        eq(Features.bridgeKeyKind(jwtSvc), 2, "bridge jwt service role");
        eq(Features.bridgeKeyKind("bukan-kunci"), 0, "bridge kunci invalid");
        eq(Features.bridgeVisible("chat", ""), true, "bridge umum terlihat");
        eq(Features.bridgeVisible("chat", "umum"), true, "bridge room umum");
        eq(Features.bridgeVisible("system", "umum"), false, "bridge system sembunyi");
        eq(Features.toggleReactionUsers(Arrays.asList("Budi"), "Sari").toString(), "[Budi, Sari]", "reaksi tambah");
        eq(Features.toggleReactionUsers(Arrays.asList("Budi", "Sari"), "Sari").toString(), "[Budi]", "reaksi lepas");
        eq(Features.announcementUnread(Arrays.asList("a","b","c"), "a,c"), 1, "pengumuman belum dibaca");
        eq(Features.frameGapWorthLogging(250), true, "jeda frame dicatat");
        eq(Features.frameGapWorthLogging(16), false, "frame normal tidak dicatat");
        if (fail > 0) { System.out.println(fail + " FAIL"); System.exit(1); }
        System.out.println("FeaturesHarness ALL PASS");
    }
}
