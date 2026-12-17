package id.remuse.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.content.res.ColorStateList;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Switch;
import android.os.Build;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/** Helper UI programatik: biru transparan/kaca (terang) + biru gelap (gelap) + ikon Font Awesome. */
public final class Ui {
    private Ui() {}

    // Kode ikon Font Awesome Free Solid 6.5.2 (subset di assets/fonts).
    public static final String I_USERS = "\uf0c0", I_CHART = "\uf201", I_LAYERS = "\uf5fd", I_GEAR = "\uf013",
            I_BULLHORN = "\uf0a1", I_COMMENTS = "\uf086", I_DOWNLOAD = "\uf019", I_SHIELD = "\uf3ed",
            I_STAR = "\uf005", I_PLUS = "\uf067", I_SEARCH = "\uf002", I_COPY = "\uf0c5", I_RETRY = "\uf2f9",
            I_SEND = "\uf1d8", I_GAUGE = "\uf625", I_CLOCK = "\uf017", I_LOCK = "\uf023", I_DESKTOP = "\uf108",
            I_EXPORT = "\uf56e", I_IMPORT = "\uf56f", I_CHECK = "\uf00c", I_X = "\uf00d", I_WARN = "\uf071",
            I_BELL = "\uf0f3", I_WIFI = "\uf1eb", I_GLOBE = "\uf0ac", I_KEY = "\uf084", I_PIN = "\uf08d",
            I_ELLIPSIS = "\uf141", I_CHEVRON = "\uf054", I_PLUS_CIRCLE = "\uf055", I_SYNC = "\uf021",
            I_CLOUD_DOWN = "\uf0ed", I_FILE = "\uf15c", I_WRENCH = "\uf0ad", I_PALETTE = "\uf53f",
            I_LANG = "\uf1ab", I_MOON = "\uf186", I_SUN = "\uf185", I_TRASH = "\uf1f8", I_PEN = "\uf304",
            I_CAMERA = "\uf030", I_IMAGE = "\uf03e", I_SERVER = "\uf233", I_BOLT = "\uf0e7", I_USER = "\uf007",
            I_LIST = "\uf03a", I_GRID = "\uf009", I_DOT = "\uf192", I_MOBILE = "\uf3ce", I_CALENDAR = "\uf073",
            I_SAVE = "\uf0c7";

    // Font teks Inter 4.1 (rsms/inter, SIL OFL 1.1, lisensi di
    // assets/fonts/Inter-LICENSE.txt), subset Latin+simbol aplikasi.
    // Pengganti bebas terdekat SF Pro iOS (SF asli lisensi Apple, tidak
    // boleh dibundel ke Android). Gagal muat = default sistem, tidak crash.
    public static final int W_REGULAR = 0, W_MEDIUM = 1, W_SEMIBOLD = 2, W_BOLD = 3;
    private static final String[] INTER_FILES = {
            "fonts/Inter-Regular.ttf", "fonts/Inter-Medium.ttf",
            "fonts/Inter-SemiBold.ttf", "fonts/Inter-Bold.ttf"};
    private static final Typeface[] interCache = new Typeface[4];
    public static Typeface inter(Context c, int weight) {
        int w = Math.max(0, Math.min(3, weight));
        if (interCache[w] == null) {
            try { interCache[w] = Typeface.createFromAsset(c.getAssets(), INTER_FILES[w]); }
            catch (Exception e) {
                interCache[w] = w >= W_SEMIBOLD ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
            }
        }
        return interCache[w];
    }
    /**
     * Pasang Inter + tracking ala SF ke satu TextView (better-typography +
     * apple-design): judul >=20sp tracking -0,02em, 17sp -0,01em, teks
     * kecil <=12sp +0,01em, badan 0. Angka tabular (tnum) agar statistik/
     * hitungan tidak bergeser lebar saat berubah.
     */
    public static void applyFont(TextView t, int weight) {
        if (t == null) return;
        t.setTypeface(inter(t.getContext(), weight));
        float sp = t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity;
        t.setLetterSpacing(sp >= 20 ? -0.02f : sp >= 17 ? -0.01f : sp <= 12 ? 0.01f : 0f);
        try { t.setFontFeatureSettings("tnum"); } catch (Exception ignored) {}
    }
    private static boolean isIconText(CharSequence s) {
        if (s == null || s.length() == 0 || s.length() > 2) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0xE000 || ch > 0xF8FF) return false; // bukan glyph FA (PUA)
        }
        return true;
    }
    /**
     * Terapkan Inter ke seluruh pohon view (dialog, layar yang membangun
     * TextView langsung). Ikon FA (teks PUA) dan span ikon di tombol
     * tidak disentuh; bobot ditebak dari typeface lama (bold -> SemiBold,
     * judul besar bold -> Bold).
     */
    public static void applyFonts(View root) {
        if (root instanceof TextView) {
            TextView t = (TextView) root;
            if (!isIconText(t.getText())) {
                Typeface old = t.getTypeface();
                boolean bold = old != null && old.isBold();
                float sp = t.getTextSize() / t.getResources().getDisplayMetrics().scaledDensity;
                applyFont(t, bold ? (sp >= 20 ? W_BOLD : W_SEMIBOLD)
                        : (t instanceof Button ? W_SEMIBOLD : W_REGULAR));
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) applyFonts(g.getChildAt(i));
        }
    }

    private static Typeface faTypeface;
    public static Typeface fa(Context c) {
        if (faTypeface == null) {
            try { faTypeface = Typeface.createFromAsset(c.getAssets(), "fonts/fa-solid-900.ttf"); }
            catch (Exception e) { faTypeface = Typeface.DEFAULT; }
        }
        return faTypeface;
    }
    /** TextView ikon FA. */
    public static TextView icon(Context c, String code, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(code); t.setTextSize(sp); t.setTextColor(color);
        t.setTypeface(fa(c)); t.setGravity(Gravity.CENTER);
        // Glyph FA dekoratif: jangan dibacakan TalkBack (B21). Pemanggil yang
        // menjadikannya satu-satunya label wajib memasang contentDescription.
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return t;
    }
    /** Pasang teks tombol dengan ikon FA di depan label. */
    public static void setIconText(Button b, String code, String label) {
        SpannableString s = new SpannableString(code + "  " + label);
        s.setSpan(new TypefaceSpan(fa(b.getContext())), 0, code.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.setText(s);
        b.setContentDescription(label); // glyph tidak ikut terbaca (B21)
    }

    // Palet terukur gaya Musenatix, digambar ulang dengan kode sendiri.
    public static final int CREAM = 0xFFEAF4FF, CARD_LIGHT = 0xE6FFFFFF, STROKE_LIGHT = 0xFFD6E9FA;
    public static final int TEXT_DARK = 0xFF0B2547, MUTED_LIGHT = 0xFF3D5A80, SUBTITLE = 0xFF35506E;
    public static final int VIOLET = 0xFF0284C7, VIOLET_END = 0xFF2563EB, GLOW = 0xFFDBEAFE;
    public static final int HAIRLINE = 0xFF93C5FD, AVATAR_RING = 0xFFE0F2FE, AURORA_BG = 0xFF030D1F;
    public static final int ACCENT = VIOLET;
    public static final int ACCENT2 = VIOLET_END;
    // Skala radius (D1 v1.9.2): chip pill 28, tombol 16, kartu 24.
    public static final int R_CHIP = 28, R_BUTTON = 16, R_CARD = 24, R_PILL = 28;
    // Padding tetap: tepi layar 16dp, antar kartu 12dp (margin 6+6).
    public static final int PAD_EDGE = 16, PAD_CARD_GAP = 12;
    // Skala spacing 4dp (impeccable layout + ui-ux-pro-max pro-rules):
    // kelompok rapat 4/8, pemisah kelompok 12/16, antar seksi 24.
    // Dipakai sungguhan di helper Ui (C Fase 1), bukan sekadar definisi.
    public static final int SP_4 = 4, SP_8 = 8, SP_12 = 12, SP_16 = 16, SP_24 = 24;
    // Skala tipografi (C Fase 1): caption 12, kecil 13, badan 15,
    // judul kartu 16, judul 17, headline 22.
    public static final int TYPE_CAPTION = 12, TYPE_SMALL = 13, TYPE_BODY = 15,
            TYPE_CARD_TITLE = 17, TYPE_TITLE = 17, TYPE_HEADLINE = 22; // D8: judul kartu 17
    // Token semantik dua tema, kontras terhitung >=4,5:1 di latarnya
    // (krem #FAF7F2 / aurora #14101F dipertahankan, D1).
    public static int warn(Context c) { return dark(c) ? 0xFFFBBF24 : 0xFF9A5B00; }
    public static int warnBg(Context c) { return dark(c) ? 0x33F59E0B : 0xFFFFF3D6; }
    public static int danger(Context c) { return dark(c) ? 0xFFFCA5A5 : 0xFFB3261E; }
    public static int dangerBg(Context c) { return dark(c) ? 0x33EF4444 : 0xFFFDECEA; }
    public static int star(Context c) { return dark(c) ? 0xFFFCD34D : 0xFFB45309; }
    public static int success(Context c) { return dark(c) ? 0xFF6EE7B7 : 0xFF166534; }
    public static int successBg(Context c) { return dark(c) ? 0x3310B981 : 0xFFE3F4E5; }
    public static int onAccent(Context c) { return Color.WHITE; }
    /** Border kartu terang ~1,7:1 terhadap krem (sebelumnya 1,12:1). */
    public static int border(Context c) { return dark(c) ? 0x66BFE3FF : 0xFF7FB3E0; }
    /** Permukaan bertingkat: 0 latar, 1 kartu, 2 inset di dalam kartu. */
    public static int surface(Context c, int tier) {
        if (liquidGlass(c) && tier > 0)
            return dark(c) ? (tier == 1 ? 0xB81E3A5F : 0xC7254E7E)
                           : (tier == 1 ? 0xC7FFFFFF : 0xD9EAF4FF);
        if (dark(c)) return tier <= 0 ? AURORA_BG : (tier == 1 ? 0xFF12294D : 0xFF1B3A66);
        return tier <= 0 ? CREAM : (tier == 1 ? CARD_LIGHT : 0xE6EAF4FF);
    }
    /** Gelembung pesan sendiri: violet muda terang / violet pekat aurora. */
    public static int bubbleOwn(Context c) { return dark(c) ? 0xFF1D4E89 : 0xFFDBEAFE; }
    public static int bubbleOwnText(Context c) { return dark(c) ? Color.WHITE : TEXT_DARK; }
    /** Label nav aktif: token pasti, bukan bergantung posisi radial aurora. */
    public static int navActive(Context c) { return dark(c) ? 0xFF7DD3FC : VIOLET; }
    /** Animasi sistem dimatikan pengguna (reduced motion): lewati gerak, sisakan perubahan keadaan. */
    public static boolean reducedMotion(Context c) {
        try {
            return android.provider.Settings.Global.getFloat(c.getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Exception e) { return false; }
    }
    /**
     * Umpan balik tekan seketika (emil-design-eng + apple-design: respons di touch-down,
     * scale 0.97, 120ms ease-out, tidak menggeser layout). Klik tetap berjalan normal.
     */
    /** Titik sentuh terakhir (raw) — dialog membesar dari titik ini. */
    public static volatile float lastTouchX = -1, lastTouchY = -1;
    /**
     * Umpan balik tekan cair (apple-design + emil-design-eng + better-motion):
     * respons di touch-down, jelly squash (X melebar, Y memampat), lepas
     * memantul spring overshoot; sheen specular mengikuti jari. Klik normal,
     * layout tidak bergeser, reduced motion = tanpa gerak.
     */
    public static void pressFeedback(View v) {
        v.setOnTouchListener((view, e) -> {
            lastTouchX = e.getRawX(); lastTouchY = e.getRawY();
            if (reducedMotion(view.getContext())) return false;
            boolean glass = liquidGlass(view.getContext());
            switch (e.getAction()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    view.animate()
                            .scaleX(glass ? (float) Features.jellyScaleX(true) : 0.97f)
                            .scaleY(glass ? (float) Features.jellyScaleY(true) : 0.97f)
                            .setDuration(110)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start();
                    shiftSheen(view, e.getX(), view.getWidth());
                    break;
                case android.view.MotionEvent.ACTION_MOVE:
                    shiftSheen(view, e.getX(), view.getWidth());
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).setDuration(glass ? 320 : 160)
                            .setInterpolator(glass
                                    ? new android.view.animation.OvershootInterpolator(2.2f)
                                    : new android.view.animation.DecelerateInterpolator())
                            .start();
                    break;
            }
            return false;
        });
    }
    /** Geser sheen kaca view ke posisi sentuh (0..1 selebar view). */
    public static void shiftSheen(View v, float touchX, int width) {
        if (v == null || width <= 0) return;
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg instanceof LiquidDrawable)
            ((LiquidDrawable) bg).setSheen((float) Features.liquidClamp01(touchX / width));
    }
    /** Geser sheen relatif (scroll): kilau bergeser, berhenti saat diam. */
    public static void shiftSheenBy(View v, float deltaPx) {
        if (v == null || deltaPx == 0) return;
        android.graphics.drawable.Drawable bg = v.getBackground();
        if (bg instanceof LiquidDrawable) {
            LiquidDrawable ld = (LiquidDrawable) bg;
            ld.setSheen((float) Features.sheenPhase(ld.sheen(), deltaPx));
        }
    }

    /**
     * Kaca cair ala iOS (v1.9.0, highlight diperbaiki v1.9.1) — pendekatan
     * visual jujur Android: badan translusen alpha teruji kontras v1.8.0,
     * specular gradasi menempel tepi atas mengikuti radius sudut, tepi
     * cahaya gradasi vertikal, fringe kromatik 1dp di tepi kiri/kanan,
     * sheen specular diagonal yang bisa
     * bergeser. Bukan refraksi lensa sungguhan (Android tak punya API-nya)
     * dan bukan blur isi sendiri. Paint dialokasikan sekali, draw tanpa
     * alokasi per frame selain shader gradasi saat ukuran berubah.
     */
    public static class LiquidDrawable extends android.graphics.drawable.Drawable {
        public static final int SURFACE = 0, PRIMARY = 1, BUBBLE = 2, INSET = 3, NAV = 4;
        private final int variant;
        private final boolean dark;
        private final float radiusPx, density;
        private final int[] bodyCols;
        private float sheen = 0.5f;
        private int alpha = 255;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Path path = new android.graphics.Path();
        // A18: shader di-cache; dibuat ulang hanya saat ukuran/sheen berubah,
        // bukan alokasi gradient per draw.
        private int lastW = -1, lastH = -1;
        private float lastSheen = -1f;
        private android.graphics.Shader bodyShader, specShader, sheenShader,
                fringeLShader, fringeRShader, edgeShader;

        public LiquidDrawable(Context c, float radiusDp, int variant) {
            this.variant = variant;
            this.dark = dark(c);
            this.density = c.getResources().getDisplayMetrics().density;
            this.radiusPx = dp(c, (int) radiusDp);
            this.bodyCols = bodyColors();
        }
        public float sheen() { return sheen; }
        public void setSheen(float s) {
            float v = (float) Features.liquidClamp01(s);
            if (Math.abs(v - sheen) < 0.004f) return;
            sheen = v;
            invalidateSelf();
        }
        private int[] bodyColors() {
            switch (variant) {
                case PRIMARY: return new int[]{0xF26C3CE9, 0xE67A45E8};
                case BUBBLE: return dark ? new int[]{0xD93D2A73, 0xC733235F}
                                          : new int[]{0xD9EFE6FF, 0xCCF6F0FF};
                case INSET: return dark ? new int[]{0xC72B2142, 0xB81B1430}
                                        : new int[]{0xD9FFF6EA, 0xCCFFFFFF};
                case NAV: return dark ? new int[]{0x997C4DFF, 0x667A45E8}
                                      : new int[]{0xE6E9DEFF, 0xD9EFE6FF};
                default: return dark ? new int[]{0xB82B2142, 0xA61B1430}
                                     : new int[]{0xC7FFFFFF, 0xB8FFF6EA};
            }
        }
        private void rebuildShaders(float specH, float r) {
            bodyShader = new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    bodyCols[0], bodyCols[1], android.graphics.Shader.TileMode.CLAMP);
            specShader = new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.left, rect.top + specH,
                    dark ? 0x33FFFFFF : 0x59FFFFFF, 0x00FFFFFF,
                    android.graphics.Shader.TileMode.CLAMP);
            float fy0 = rect.top + r * 0.7f, fy1 = rect.bottom - r * 0.7f;
            if (fy1 > fy0) {
                fringeLShader = new android.graphics.LinearGradient(0, fy0, 0, fy1,
                        new int[]{0x0022D3EE, 0x2622D3EE, 0x0022D3EE},
                        new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                fringeRShader = new android.graphics.LinearGradient(0, fy0, 0, fy1,
                        new int[]{0x00E879F9, 0x26E879F9, 0x00E879F9},
                        new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            } else { fringeLShader = null; fringeRShader = null; }
            edgeShader = new android.graphics.LinearGradient(
                    rect.left, rect.top, rect.left, rect.bottom,
                    new int[]{dark ? 0x8CFFFFFF : 0xCCFFFFFF,
                              dark ? 0x26FFFFFF : 0x40B79CED,
                              dark ? 0x407C4DFF : 0x408B5CF6},
                    new float[]{0f, 0.45f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            lastSheen = -1f; // sheen ikut ukuran baru
        }
        private void rebuildSheen() {
            float cx = rect.left + rect.width() * sheen;
            float band = Math.max(rect.width() * 0.40f, 40 * density);
            sheenShader = new android.graphics.LinearGradient(
                    cx - band, rect.top, cx + band, rect.bottom,
                    new int[]{0x00FFFFFF, dark ? 0x1AFFFFFF : 0x33FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP);
            lastSheen = sheen;
        }
        @Override public void draw(android.graphics.Canvas cv) {
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0 || alpha == 0) return;
            float drop = Math.min(3 * density, b.height() * 0.08f);
            rect.set(b.left, b.top, b.right, b.bottom - drop);
            float r = Math.min(radiusPx, rect.height() / 2f);
            float specH = (float) Features.liquidSpecularHeight(rect.height(), density);
            if (b.width() != lastW || b.height() != lastH) {
                lastW = b.width(); lastH = b.height();
                rebuildShaders(specH, r);
            }
            if (sheen != lastSheen) rebuildSheen();
            // Bayangan cair lembut di bawah.
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(dark ? 0x33000000 : 0x2E0284C7);
            paint.setAlpha(alpha * Color.alpha(dark ? 0x33000000 : 0x2E0284C7) / 255);
            cv.drawRoundRect(b.left, b.top + drop, b.right, b.bottom, r, r, paint);
            // Badan kaca (alpha drawable mengalikan alpha shader).
            paint.setShader(bodyShader);
            paint.setAlpha(alpha);
            cv.drawRoundRect(rect, r, r, paint);
            cv.save();
            path.reset();
            path.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW);
            cv.clipPath(path);
            // Specular gradasi menempel tepi atas (v1.9.1, bukan busur elips).
            paint.setShader(specShader);
            paint.setAlpha(alpha);
            cv.drawRect(rect.left, rect.top, rect.right, rect.top + specH, paint);
            paint.setShader(sheenShader);
            paint.setAlpha(alpha);
            cv.drawRect(rect, paint);
            // Fringe kromatik HANYA tepi kiri/kanan 1dp.
            float fy0 = rect.top + r * 0.7f, fy1 = rect.bottom - r * 0.7f;
            if (fy1 > fy0 && fringeLShader != null) {
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1f, density));
                paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                paint.setShader(fringeLShader); paint.setAlpha(alpha);
                cv.drawLine(rect.left + density, fy0, rect.left + density, fy1, paint);
                paint.setShader(fringeRShader); paint.setAlpha(alpha);
                cv.drawLine(rect.right - density, fy0, rect.right - density, fy1, paint);
            }
            cv.restore();
            // D7: SATU garis tepi cahaya mengikuti radius sudut; tepi dalam
            // v1.9.x dihapus agar tidak terbaca bingkai ganda.
            float ei = 0.75f * density;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * density);
            paint.setShader(edgeShader);
            paint.setAlpha(alpha);
            cv.drawRoundRect(rect.left + ei, rect.top + ei, rect.right - ei, rect.bottom - ei,
                    Math.max(0, r - ei), Math.max(0, r - ei), paint);
            paint.setShader(null);
            paint.setAlpha(255);
        }
        @Override public void setAlpha(int alpha) {
            int v = Math.max(0, Math.min(255, alpha));
            if (v == this.alpha) return;
            this.alpha = v;
            invalidateSelf();
        }
        @Override public int getAlpha() { return alpha; }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) {
            paint.setColorFilter(cf);
            invalidateSelf();
        }
        @Override public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    // A31: dark() dipanggil tiap helper render; cache divalidasi
    // mtime+ukuran settings.json dan uiMode sistem.
    private static volatile Boolean cachedDark;
    private static volatile long cachedDarkStamp = -1;
    public static boolean dark(Context c) {
        java.io.File f = Store.file(c, "settings.json");
        int uiMode = c.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        long stamp = (f.exists() ? f.lastModified() * 31 + f.length() : 0) * 31 + uiMode;
        Boolean hit = cachedDark;
        if (hit != null && stamp == cachedDarkStamp) return hit;
        String m = Store.setting(c, "theme", "light"); // default baru: krem terang
        boolean result = "dark".equals(m)
                || (!"light".equals(m) && uiMode == Configuration.UI_MODE_NIGHT_YES);
        cachedDark = result;
        cachedDarkStamp = stamp;
        return result;
    }
    /** Status/navigation bar ikut tema aplikasi (C Fase 1). */
    public static void applySystemBars(android.app.Activity a) {
        try {
            android.view.Window w = a.getWindow();
            boolean d = dark(a);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController ctrl = w.getInsetsController();
                if (ctrl != null) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(d ? 0 : mask, mask);
                }
            } else {
                int flags = w.getDecorView().getSystemUiVisibility();
                if (d) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                w.getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Exception ignored) {}
    }
    public static int bg(Context c) { return dark(c) ? AURORA_BG : CREAM; }
    public static int card(Context c) { return dark(c) ? 0x24FFFFFF : CARD_LIGHT; }
    // --- v1.8.0 Liquid Glass (default ON, saklar Pengaturan) ---
    private static volatile Boolean cachedGlass;
    private static volatile long cachedGlassStamp = -1;
    /** Liquid Glass aktif? Off = tampilan D1 v1.7.0 persis. */
    public static boolean liquidGlass(Context c) {
        java.io.File f = Store.file(c, "settings.json");
        long stamp = f.exists() ? f.lastModified() * 31 + f.length() : 0;
        Boolean hit = cachedGlass;
        if (hit != null && stamp == cachedGlassStamp) return hit;
        boolean result = !"0".equals(Store.setting(c, "liquid_glass", "1"));
        cachedGlass = result;
        cachedGlassStamp = stamp;
        return result;
    }
    /** Tepi cahaya kaca: putih transparan di gelap, violet tipis di terang. */
    public static int glassStroke(Context c) {
        if (!liquidGlass(c)) return border(c);
        return dark(c) ? 0x66FFFFFF : 0x59B79CED;
    }
    public static int text(Context c) { return dark(c) ? 0xFFFFFFFF : TEXT_DARK; }
    public static int muted(Context c) {
        // Di atas kaca terang muted digelapkan agar >=4,5:1 walau wallpaper gelap.
        if (dark(c)) return 0xD9FFFFFF;
        return liquidGlass(c) ? (0xFF000000 | Features.GLASS_MUTED_LIGHT) : MUTED_LIGHT;
    }
    public static int subtitle(Context c) {
        if (dark(c)) return 0xC7FFFFFF;
        return liquidGlass(c) ? 0xFF2F4E73 : SUBTITLE;
    }
    /** Warna teks aksen di atas permukaan kaca/terang. */
    public static int accentText(Context c) {
        // Gelap: violet muda, bukan violet mentah (3,08:1) maupun putih polos.
        if (dark(c)) return 0xFF7DD3FC;
        return liquidGlass(c) ? (0xFF000000 | Features.GLASS_ACCENT_LIGHT) : VIOLET;
    }
    public static int dp(Context c, int v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /** Jam lokal: ID titik (07.00), EN titik dua (07:00). */
    public static String timeLabel(Context c, int hour, int minute) {
        return String.format(java.util.Locale.ROOT,
                Store.en(c) ? "%02d:%02d" : "%02d.%02d",
                Math.max(0, Math.min(23, hour)), Math.max(0, Math.min(59, minute)));
    }
    /** Peran TalkBack untuk permukaan ketuk non-Button (better-accessibility). */
    public static void roleButton(View v) { role(v, "android.widget.Button", null); }
    public static void roleTab(View v, boolean selected) {
        role(v, "android.widget.TabWidget", selected);
    }
    private static void role(View v, String className, Boolean selected) {
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(className);
                info.setClickable(host.isClickable());
                if (selected != null) {
                    info.setSelected(selected);
                    if (Build.VERSION.SDK_INT >= 30)
                        info.setStateDescription(selected
                                ? Store.t(host.getContext(), "terpilih", "selected")
                                : Store.t(host.getContext(), "tidak terpilih", "not selected"));
                }
            }
        });
    }
    /** Tombol positif dialog destruktif berwarna bahaya (bukan violet biasa). */
    public static void styleDestructive(android.app.AlertDialog d) {
        if (d == null) return;
        Button b = d.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
        if (b != null) b.setTextColor(danger(d.getContext()));
    }

    /** Lebar layar saat ini dalam dp (mengikuti rotasi/ukuran jendela). */
    public static int screenWidthDp(Context c) {
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        return Math.round(dm.widthPixels / dm.density);
    }
    /** Kolom grid akun: 2 di HP sempit, 3 mulai 600dp, 4 mulai 840dp. */
    public static int gridColumns(Context c) {
        int w = screenWidthDp(c);
        return w >= 840 ? 4 : (w >= 600 ? 3 : 2);
    }
    /** Lebar konten maksimum agar kartu tidak melar di layar lebar. */
    public static final int CONTENT_MAX_DP = 720;

    /** Kolom vertikal yang lebarnya dibatasi CONTENT_MAX_DP dan rata tengah di induknya. */
    public static class CenteredColumn extends LinearLayout {
        public CenteredColumn(Context c) {
            super(c);
            setOrientation(VERTICAL);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            setLayoutParams(lp);
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int maxW = dp(getContext(), CONTENT_MAX_DP);
            int mode = MeasureSpec.getMode(widthSpec);
            int size = MeasureSpec.getSize(widthSpec);
            if (mode != MeasureSpec.UNSPECIFIED && size > maxW)
                widthSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY);
            super.onMeasure(widthSpec, heightSpec);
        }
    }
    public static CenteredColumn centeredColumn(Context c) { return new CenteredColumn(c); }

    // Cache bitmap kecil (avatar/huruf) agar render daftar 20 akun tidak decode berulang.
    private static final Map<String, Bitmap> BMP_CACHE = new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) { return size() > 48; }
    };
    /** Decode berkas gambar ter-downsample mendekati ukuran tampil (reqPx), dengan cache. */
    public static Bitmap decodeSampled(File f, int reqPx) {
        if (f == null || !f.exists()) return null;
        String key = f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length() + "|" + reqPx;
        synchronized (BMP_CACHE) {
            Bitmap hit = BMP_CACHE.get(key);
            if (hit != null && !hit.isRecycled()) return hit;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, reqPx, reqPx);
        Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        if (bmp != null) synchronized (BMP_CACHE) { BMP_CACHE.put(key, bmp); }
        return bmp;
    }
    public static int sampleSize(int w, int h, int reqW, int reqH) {
        int sample = 1;
        while (w / (sample * 2) >= reqW && h / (sample * 2) >= reqH) sample *= 2;
        return sample;
    }

    public static GradientDrawable rounded(int color, float radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(c, (int) radiusDp));
        return g;
    }
    /**
     * Permukaan kartu/header/nav. Liquid Glass ON (v1.8.0): kaca translusen
     * berlapis — bayangan violet lembut di bawah, badan kaca gradasi alpha
     * (terang 78%->72%, gelap 72%->65%, teruji kontras Features), highlight
     * specular di tepi atas, stroke tepi cahaya. TIDAK PERNAH blur view
     * sendiri (pelajaran v1.1.0): yang tembus adalah latar di belakangnya.
     * OFF: permukaan D1 v1.7.0 persis.
     */
    public static android.graphics.drawable.Drawable glass(Context c, float radiusDp) {
        if (!liquidGlass(c)) {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    dark(c) ? new int[]{0x2BFFFFFF, 0x17FFFFFF} : new int[]{0xFFFFFFFF, 0xFFF2F8FF});
            g.setCornerRadius(dp(c, (int) radiusDp));
            g.setStroke(Math.max(1, dp(c, 1)), glassStroke(c));
            if (dark(c)) return g;
            GradientDrawable glow = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, new int[]{0x2E0284C7, 0x14EFE6FF});
            glow.setCornerRadius(dp(c, (int) radiusDp));
            LayerDrawable layer = new LayerDrawable(new android.graphics.drawable.Drawable[]{glow, g});
            layer.setLayerInset(1, 0, 0, 0, Math.max(1, dp(c, 2)));
            return layer;
        }
        return new LiquidDrawable(c, radiusDp, LiquidDrawable.SURFACE);
    }
    /** Permukaan inset di dalam kartu (tingkat 2): kaca lebih pekat/sunyi. */
    public static android.graphics.drawable.Drawable inset(Context c, float radiusDp) {
        if (liquidGlass(c)) return new LiquidDrawable(c, radiusDp, LiquidDrawable.INSET);
        GradientDrawable g = new GradientDrawable();
        g.setColor(surface(c, 2));
        g.setCornerRadius(dp(c, (int) radiusDp));
        g.setStroke(Math.max(1, dp(c, 1)), glassStroke(c));
        return g;
    }
    /** Gelembung chat Talk radius 20 (lebih rapat dari kartu 24):
     *  sendiri violet kaca, akun lain permukaan kaca biasa. */
    public static android.graphics.drawable.Drawable bubbleDrawable(Context c, boolean own) {
        if (liquidGlass(c)) return new LiquidDrawable(c, 20,
                own ? LiquidDrawable.BUBBLE : LiquidDrawable.SURFACE);
        if (!own) return glass(c, 20);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark(c) ? new int[]{0xFF1D4E89, 0xFF163A6B}
                        : new int[]{GLOW, 0xFFEAF4FF});
        g.setCornerRadius(dp(c, 20));
        g.setStroke(Math.max(1, dp(c, 1)), dark(c) ? 0x66FFFFFF : HAIRLINE);
        return g;
    }
    /** Gelembung pesan sendiri Talk: violet kaca saat Liquid Glass aktif. */
    public static android.graphics.drawable.Drawable bubbleOwnDrawable(Context c) {
        if (liquidGlass(c)) return new LiquidDrawable(c, 20, LiquidDrawable.BUBBLE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark(c) ? new int[]{0xFF1D4E89, 0xFF163A6B}
                        : new int[]{GLOW, 0xFFEAF4FF});
        g.setCornerRadius(dp(c, 20));
        g.setStroke(Math.max(1, dp(c, 1)), dark(c) ? 0x66FFFFFF : HAIRLINE);
        return g;
    }
    /** Empty state satu pola: ikon FA + judul + satu kalimat + tombol aksi bila relevan. */
    public static LinearLayout emptyState(Context c, String iconCode, String title, String message,
                                          String actionLabel, View.OnClickListener action) {
        LinearLayout card = cardView(c);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView ic = icon(c, iconCode, 26, dark(c) ? 0xFF7DD3FC : VIOLET);
        ic.setBackground(rounded(dark(c) ? 0x407C4DFF : GLOW, R_PILL, c));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56));
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        ic.setLayoutParams(ilp);
        card.addView(ic);
        TextView t = text(c, title, TYPE_CARD_TITLE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(c, SP_12), 0, 0);
        card.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView m = muted(c, message, TYPE_SMALL);
        m.setGravity(Gravity.CENTER);
        m.setPadding(0, dp(c, SP_4), 0, 0);
        card.addView(m, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (actionLabel != null && action != null) {
            Button b = button(c, actionLabel, true);
            b.setOnClickListener(action);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.CENTER_HORIZONTAL;
            blp.setMargins(0, dp(c, SP_8), 0, 0);
            b.setLayoutParams(blp);
            card.addView(b);
        }
        return card;
    }
    /** Dialog mengikuti tema aplikasi (bukan tema sistem), dengan animasi pop. */
    public static android.app.AlertDialog.Builder dialog(Context c) {
        return new android.app.AlertDialog.Builder(c, dark(c) ? R.style.DialogDark : R.style.DialogLight) {
            @Override public android.app.AlertDialog.Builder setView(View v) {
                // Isi dialog selalu berpadding: kolom isian tidak nempel tepi dialog.
                if (v != null && v.getParent() == null) {
                    LinearLayout wrap = new LinearLayout(c);
                    wrap.setOrientation(LinearLayout.VERTICAL);
                    int side = v.getPaddingLeft() >= dp(c, SP_12) ? dp(c, SP_4) : dp(c, 20);
                    wrap.setPadding(side, dp(c, SP_8), side, dp(c, SP_4));
                    wrap.addView(v, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    return super.setView(wrap);
                }
                return super.setView(v);
            }
            @Override public android.app.AlertDialog create() {
                android.app.AlertDialog d = super.create();
                d.setOnShowListener(dlg -> { styleDialogWindow(d); styleDialogButtons(d); });
                // A16: pemanggil (PIN/jeda) menimpa OnShowListener untuk logika
                // tombolnya; gaya kaca tetap diterapkan saat decor terpasang,
                // jadi dialog PIN tidak kehilangan Liquid Glass.
                if (d.getWindow() != null) {
                    View decor = d.getWindow().getDecorView();
                    decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                        @Override public void onViewAttachedToWindow(View v) {
                            v.post(() -> { styleDialogWindow(d); styleDialogButtons(d); });
                        }
                        @Override public void onViewDetachedFromWindow(View v) {}
                    });
                }
                return d;
            }
            @Override public android.app.AlertDialog show() {
                android.app.AlertDialog d = create();
                d.show();
                return d;
            }
        };
    }
    /** Terapkan latar membulat krem/violet (terang) atau aurora (gelap) ke dialog yang sudah tampil. */
    public static void styleDialogWindow(android.app.Dialog d) {
        if (d == null || d.getWindow() == null) return;
        Context c = d.getContext();
        boolean glass = liquidGlass(c);
        android.view.Window w = d.getWindow();
        if (glass) {
            w.setBackgroundDrawable(new LiquidDrawable(c, R_CARD, LiquidDrawable.SURFACE));
        } else {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    dark(c) ? new int[]{0xFF10294D, 0xFF0A1E3D}
                            : new int[]{0xFFFFFFFF, 0xFFF2F8FF});
            bg.setCornerRadius(dp(c, R_CARD));
            bg.setStroke(Math.max(1, dp(c, 1)), glassStroke(c));
            w.setBackgroundDrawable(bg);
        }
        // Dialog cair: membesar spring dari titik sentuh terakhir
        // (apple-design: asal gerak dari pemicunya; reduced motion = diam).
        if (glass && !reducedMotion(c)) {
            View decor = w.getDecorView();
            decor.post(() -> {
                int[] loc = new int[2];
                decor.getLocationOnScreen(loc);
                float px = lastTouchX >= 0 ? lastTouchX - loc[0] : decor.getWidth() / 2f;
                float py = lastTouchY >= 0 ? lastTouchY - loc[1] : decor.getHeight() / 2f;
                decor.setPivotX(Math.max(0, Math.min(decor.getWidth(), px)));
                decor.setPivotY(Math.max(0, Math.min(decor.getHeight(), py)));
                decor.setScaleX(0.86f); decor.setScaleY(0.86f); decor.setAlpha(0f);
                decor.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(340)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                        .start();
            });
        }
        // Blur LATAR sungguhan di belakang jendela dialog (Android 12+):
        // yang diburamkan isi di belakang dialog, bukan dialognya sendiri.
        // OEM/perangkat tanpa dukungan: permukaan translusen tetap kontras.
        if (glass && Build.VERSION.SDK_INT >= 31) {
            try {
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                w.setBackgroundBlurRadius(dp(c, 32));
                w.setDimAmount(0.35f);
            } catch (Exception ignored) {}
        }
    }
    /** Tombol aksi dialog: terang kontras di gelap maupun terang, tanpa huruf kapital paksa. */
    public static void styleDialogButtons(android.app.AlertDialog d) {
        Context c = d.getContext();
        if (d.getWindow() != null) applyFonts(d.getWindow().getDecorView());
        int color = dark(c) ? 0xFF7DD3FC : VIOLET;
        int[] which = {android.content.DialogInterface.BUTTON_POSITIVE,
                android.content.DialogInterface.BUTTON_NEGATIVE,
                android.content.DialogInterface.BUTTON_NEUTRAL};
        for (int w : which) {
            Button b = d.getButton(w);
            if (b == null) continue;
            b.setTextColor(color);
            b.setAllCaps(false);
            b.setTextSize(TYPE_BODY);
            applyFont(b, W_SEMIBOLD);
            b.setMinHeight(dp(c, 48));
            b.setPadding(dp(c, SP_16), dp(c, SP_8), dp(c, SP_16), dp(c, SP_8));
        }
    }
    /** Padding root mengikuti status bar + gesture bar sungguhan. */
    public static void applyInsets(View root) {
        final int l = root.getPaddingLeft(), t = root.getPaddingTop();
        final int r = root.getPaddingRight(), b = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + bars.bottom);
            return insets;
        });
        root.requestApplyInsets();
    }
    /** Seperti applyInsets, tetapi padding bawah mengikuti keyboard (IME) agar composer naik. */
    public static void applyInsetsIme(View root) {
        final int l = root.getPaddingLeft(), t = root.getPaddingTop();
        final int r = root.getPaddingRight(), b = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(l + bars.left, t + bars.top, r + bars.right,
                    b + Math.max(bars.bottom, ime.bottom));
            return insets;
        });
        root.requestApplyInsets();
    }
    /** Logo Remuse gambar sendiri: kotak biru transparan membulat + huruf R putih. */
    public static ImageView logo(Context c, int sizeDp) {
        ImageView iv = new ImageView(c);
        int s = dp(c, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        iv.setContentDescription("Remuse");
        int px = 192;
        Bitmap bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(bmp);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.LinearGradient(0, 0, px, px, VIOLET, VIOLET_END,
                android.graphics.Shader.TileMode.CLAMP));
        cv.drawRoundRect(0, 0, px, px, px * 0.30f, px * 0.30f, p);
        p.setShader(null); p.setColor(Color.WHITE);
        p.setTextSize(px * 0.58f); p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(inter(c, W_BOLD));
        cv.drawText("R", px / 2f, px * 0.71f, p);
        iv.setImageBitmap(bmp);
        return iv;
    }
    /** Tombol ikon lingkaran (header): label lewat contentDescription + tooltip. */
    public static Button iconButton(Context c, String code, String description, boolean primary) {
        Button b = new Button(c);
        b.setText(code); b.setTypeface(fa(c)); b.setTextSize(17); b.setAllCaps(false);
        b.setTextColor(primary ? Color.WHITE : accentText(c));
        b.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= 26) b.setTooltipText(description);
        if (primary && liquidGlass(c)) {
            b.setBackground(new LiquidDrawable(c, R_PILL, LiquidDrawable.PRIMARY));
        } else if (primary) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{VIOLET, VIOLET_END});
            g.setCornerRadius(dp(c, R_PILL)); b.setBackground(g);
        } else if (liquidGlass(c)) {
            b.setBackground(new LiquidDrawable(c, R_PILL, LiquidDrawable.SURFACE));
        } else {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    dark(c) ? new int[]{0x24FFFFFF, 0x24FFFFFF}
                            : new int[]{GLOW, GLOW});
            g.setCornerRadius(dp(c, R_PILL));
            g.setStroke(Math.max(1, dp(c, 1)), glassStroke(c));
            b.setBackground(g);
        }
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
        lp.setMargins(dp(c, SP_8), 0, 0, 0); b.setLayoutParams(lp);
        pressFeedback(b);
        return b;
    }
    /**
     * Tombol ikon kecil di bawah bubble Talk (v1.9.7): 40dp transparan,
     * ikon 15sp — aksi tidak lagi mendominasi isi pesan seperti tombol
     * kaca 48dp di dalam bubble. Target sentuh 40dp + jarak antar
     * tombol; ketuk lama bubble tetap jalan pintas yang sama.
     */
    public static Button smallIconButton(Context c, String code, String description,
                                         boolean primary) {
        Button b = new Button(c);
        b.setText(code); b.setTypeface(fa(c)); b.setTextSize(15); b.setAllCaps(false);
        b.setTextColor(primary ? Color.WHITE : muted(c));
        b.setContentDescription(description);
        if (Build.VERSION.SDK_INT >= 26) b.setTooltipText(description);
        if (primary) {
            b.setBackground(liquidGlass(c)
                    ? new LiquidDrawable(c, R_PILL, LiquidDrawable.PRIMARY)
                    : rounded(VIOLET, R_PILL, c));
        } else {
            b.setBackgroundColor(Color.TRANSPARENT);
        }
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setMinHeight(0); b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40));
        lp.setMargins(dp(c, 2), 0, dp(c, 2), 0); b.setLayoutParams(lp);
        pressFeedback(b);
        return b;
    }
    /** Gaya kolom isian: kartu membulat + garis krem/hairline. */
    public static void input(EditText e) {
        Context c = e.getContext();
        e.setBackground(inset(c, R_BUTTON));
        e.setTextColor(text(c));
        e.setHintTextColor(muted(c));
        e.setPadding(dp(c, SP_16), dp(c, SP_12), dp(c, SP_16), dp(c, SP_12));
        e.setMinHeight(dp(c, 48));
        e.setTextSize(TYPE_BODY);
        applyFont(e, W_REGULAR);
    }
    public static void styleCompound(CompoundButton b) {
        Context c = b.getContext();
        ColorStateList tint = new ColorStateList(
                new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{VIOLET, dark(c) ? 0xFF5B7FA6 : 0xFF7FA8C9});
        b.setButtonTintList(tint);
        if (b instanceof Switch) {
            ((Switch) b).setThumbTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{Color.WHITE, dark(c) ? 0xFFBFE3FF : 0xFFFFFFFF}));
            ((Switch) b).setTrackTintList(tint);
        }
        b.setTextColor(text(c));
        b.setTextSize(TYPE_BODY);
        applyFont(b, W_MEDIUM);
        b.setMinHeight(dp(c, 48)); b.setMinWidth(dp(c, 48));
    }
    /** Getaran halus untuk aksi penting. */
    public static void haptic(View v) {
        try { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); }
        catch (Exception ignored) {}
    }
    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    public static TextView text(Context c, String s, int sp, boolean bold) {
        TextView t = new TextView(c); t.setText(s); t.setTextSize(Math.max(12, sp)); t.setTextColor(text(c));
        t.setLineSpacing(0f, sp >= TYPE_BODY ? 1.45f : 1.3f);
        applyFont(t, bold ? (sp >= 20 ? W_BOLD : W_SEMIBOLD) : W_REGULAR);
        return t;
    }
    public static TextView muted(Context c, String s, int sp) {
        TextView t = text(c, s, sp, false); t.setTextColor(muted(c)); return t;
    }
    public static Button button(Context c, String s, boolean primary) {
        Button b = new Button(c); b.setText(s); b.setAllCaps(false); b.setTextSize(TYPE_BODY);
        applyFont(b, W_SEMIBOLD);
        b.setTextColor(primary ? Color.WHITE : accentText(c));
        b.setSingleLine(false);
        b.setEllipsize(null);
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setMinHeight(dp(c, 48));
        if (liquidGlass(c)) {
            b.setBackground(new LiquidDrawable(c, R_BUTTON,
                    primary ? LiquidDrawable.PRIMARY : LiquidDrawable.SURFACE));
        } else if (primary) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{VIOLET, VIOLET_END});
            g.setCornerRadius(dp(c, R_BUTTON));
            b.setBackground(g);
        } else {
            GradientDrawable g = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    dark(c) ? new int[]{0x24FFFFFF, 0x24FFFFFF}
                            : new int[]{GLOW, GLOW});
            g.setCornerRadius(dp(c, R_BUTTON));
            g.setStroke(Math.max(1, dp(c, 1)), glassStroke(c));
            b.setBackground(g);
        }
        b.setPadding(dp(c, SP_16), dp(c, SP_8), dp(c, SP_16), dp(c, SP_8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(c, SP_4), dp(c, SP_8), dp(c, SP_4)); b.setLayoutParams(lp);
        pressFeedback(b);
        return b;
    }
    /** Chip pilihan pill (D1): teks 13, padding rapat; target sentuh tetap 48dp. */
    public static Button chipButton(Context c, String s, boolean primary) {
        Button b = button(c, s, primary);
        b.setSelected(primary);
        b.setContentDescription(s + (primary
                ? Store.t(c, ", terpilih", ", selected") : ""));
        android.graphics.drawable.Drawable bg = b.getBackground();
        if (bg instanceof GradientDrawable) ((GradientDrawable) bg).setCornerRadius(dp(c, R_CHIP));
        else if (bg instanceof LiquidDrawable)
            b.setBackground(new LiquidDrawable(c, R_CHIP,
                    primary ? LiquidDrawable.PRIMARY : LiquidDrawable.SURFACE));
        b.setTextSize(TYPE_SMALL);
        applyFont(b, primary ? W_SEMIBOLD : W_MEDIUM);
        b.setPadding(dp(c, SP_12), dp(c, SP_8), dp(c, SP_12), dp(c, SP_8));
        return b;
    }
    public static LinearLayout cardView(Context c) {
        LinearLayout l = col(c);
        l.setBackground(glass(c, R_CARD));
        l.setPadding(dp(c, SP_16), dp(c, SP_12), dp(c, SP_16), dp(c, SP_12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // Celah antar kartu = PAD_CARD_GAP 12 (6+6), bukan 8.
        lp.setMargins(dp(c, SP_16), dp(c, PAD_CARD_GAP / 2), dp(c, SP_16), dp(c, PAD_CARD_GAP / 2)); l.setLayoutParams(lp);
        l.setElevation(dp(c, liquidGlass(c) ? 4 : (dark(c) ? 1 : 2)));
        l.setOutlineAmbientShadowColor(0xFF0284C7);
        l.setOutlineSpotShadowColor(0xFF0284C7);
        return l;
    }
    public static ImageView avatar(Context c, int slot, int sizeDp) {
        ImageView iv = new ImageView(c);
        int s = dp(c, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(s, s));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(dark(c) ? 0x24FFFFFF : GLOW);
        ring.setStroke(Math.max(2, dp(c, 2)), dark(c) ? 0x40FFFFFF : AVATAR_RING);
        iv.setBackground(ring);
        iv.setPadding(dp(c, 3), dp(c, 3), dp(c, 3), dp(c, 3));
        // Mode privasi (v1.7.0): foto tidak pernah ditampilkan; avatar =
        // inisial huruf nama tersamar (displayName), bukan nama asli.
        if (Store.privacyMode(c)) {
            String masked = Store.displayName(c, slot).trim();
            String[] parts = masked.split("\\s+");
            String initial = parts.length > 1 && parts[parts.length - 1].length() == 1
                    ? parts[parts.length - 1] : masked;
            iv.setImageBitmap(letterBitmap(c, initial));
            iv.setContentDescription(Store.displayName(c, slot));
            return iv;
        }
        File f = Store.displayAvatar(c, slot);
        Bitmap bmp = f != null ? decodeSampled(f, Math.max(96, s * 2)) : null;
        if (bmp != null) {
            iv.setImageBitmap(bmp);
            iv.setClipToOutline(true);
            iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), v.getWidth() / 2f);
                }
            });
        } else {
            iv.setImageBitmap(letterBitmap(c, Store.displayName(c, slot)));
        }
        return iv;
    }
    public static Bitmap letterBitmap(Context c, String name) {
        String ch0 = name.trim().isEmpty() ? "M" : name.trim().substring(0, 1).toUpperCase();
        synchronized (BMP_CACHE) {
            Bitmap hit = BMP_CACHE.get("letter|" + ch0);
            if (hit != null && !hit.isRecycled()) return hit;
        }
        int s = 128; Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setShader(new android.graphics.LinearGradient(0, 0, s, s, VIOLET, VIOLET_END,
                android.graphics.Shader.TileMode.CLAMP));
        cv.drawCircle(s / 2f, s / 2f, s / 2f, p);
        p.setShader(null);
        p.setColor(Color.WHITE); p.setTextSize(64); p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setTypeface(inter(c, W_BOLD));
        cv.drawText(ch0, s / 2f, s / 2f + 22, p);
        synchronized (BMP_CACHE) { BMP_CACHE.put("letter|" + ch0, b); }
        return b;
    }

    // --- v1.7.0 jalur C: mode privasi, kuota kirim, dialog jeda/batas ---
    /** Banner status mode privasi; null bila mati. Ketuk = aksi pemanggil (matikan). */
    public static View privacyBanner(Context c, View.OnClickListener onTap) {
        if (!Store.privacyMode(c)) return null;
        LinearLayout row = row(c);
        row.setBackground(rounded(warnBg(c), R_CARD, c));
        row.setPadding(dp(c, SP_16), dp(c, SP_8), dp(c, SP_16), dp(c, SP_8));
        row.setMinimumHeight(dp(c, 48));
        row.setClickable(onTap != null);
        row.setFocusable(onTap != null);
        TextView ic = icon(c, I_SHIELD, 16, warn(c));
        row.addView(ic, new LinearLayout.LayoutParams(dp(c, 32), dp(c, 48)));
        TextView label = text(c, Store.t(c,
                "Mode privasi aktif — nama & foto tersamar di aplikasi & widget.",
                "Privacy mode on — names & photos masked in app & widgets."), TYPE_SMALL, true);
        label.setTextColor(warn(c));
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (onTap != null) {
            TextView off = text(c, Store.t(c, "Matikan", "Turn off"), TYPE_SMALL, true);
            off.setTextColor(warn(c));
            off.setPadding(dp(c, SP_8), 0, 0, 0);
            row.addView(off);
            row.setContentDescription(Store.t(c,
                    "Mode privasi aktif. Nama dan foto akun tersamar. Ketuk untuk mematikan.",
                    "Privacy mode on. Account names and photos are masked. Tap to turn off."));
            row.setOnClickListener(onTap);
            roleButton(row); // banner = tombol TalkBack, bukan teks diam
            pressFeedback(row);
        } else {
            row.setContentDescription(label.getText());
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(c, SP_16), dp(c, SP_4), dp(c, SP_16), dp(c, SP_4));
        row.setLayoutParams(lp);
        return row;
    }
    public static int settingInt(Context c, String key, int def) {
        try { return Integer.parseInt(Store.setting(c, key, String.valueOf(def)).trim()); }
        catch (Exception e) { return def; }
    }
    /** Batas kirim harian per akun; 0 = tanpa batas. */
    public static int sendLimitDay(Context c) {
        return Math.max(0, settingInt(c, "send_limit_day", 0));
    }
    /** Sisa kuota hari ini; -1 bila batas mati. */
    public static int quotaLeft(Context c, int slot) {
        int limit = sendLimitDay(c);
        if (limit <= 0) return -1;
        return Math.max(0, limit - Math.max(0, Store.sendsToday(c, slot)));
    }
    /** Label sisa kuota untuk pilihan akun; kosong bila batas mati. */
    public static String quotaLabel(Context c, int slot) {
        int limit = sendLimitDay(c);
        if (limit <= 0) return "";
        int left = quotaLeft(c, slot);
        return left <= 0
                ? Store.t(c, "kuota kirim hari ini habis (", "today's send quota used up (")
                        + limit + "/" + limit + ")"
                : Store.t(c, "sisa kuota hari ini ", "quota left today ") + left + "/" + limit;
    }
    /** Ringkasan jeda acak + batas kirim saat ini, untuk kartu Pengaturan/Broadcast. */
    public static String sendSettingsSummary(Context c) {
        int min = Math.max(0, settingInt(c, "bc_delay_min", 0));
        int max = Math.max(min, settingInt(c, "bc_delay_max", 0));
        int limit = sendLimitDay(c);
        String delay = max <= 0
                ? Store.t(c, "Jeda antar akun: tanpa jeda acak.",
                        "Delay between accounts: no random delay.")
                : Store.t(c, "Jeda acak antar akun: ", "Random delay between accounts: ")
                        + min + "–" + max + (max == 1 && min == 1
                                ? Store.t(c, " detik.", " second.")
                                : Store.t(c, " detik.", " seconds."));
        String lim = limit <= 0
                ? Store.t(c, " Batas kirim harian per akun: tanpa batas.",
                        " Daily send limit per account: none.")
                : Store.t(c, " Batas kirim harian per akun: ", " Daily send limit per account: ")
                        + limit + (limit == 1
                                ? Store.t(c, " kiriman.", " send.")
                                : Store.t(c, " kiriman.", " sends."));
        return delay + lim;
    }
    /**
     * Dialog jeda acak (detik) + batas kirim harian (+ percobaan ulang offline
     * bila includeRetry). Validasi saat Simpan, galat tampil di dekat kolom
     * (better-accessibility: jangan nonaktifkan tombol, jelaskan yang salah).
     */
    public static void sendSettingsDialog(android.app.Activity a, boolean includeRetry,
                                          Runnable onSaved) {
        LinearLayout form = col(a);
        form.setPadding(dp(a, SP_16), dp(a, SP_8), dp(a, SP_16), 0);
        EditText minF = numberField(a, form,
                Store.t(a, "Jeda acak minimum (detik)", "Minimum random delay (seconds)"),
                Store.t(a, "mis. 5", "e.g. 5"),
                String.valueOf(Math.max(0, settingInt(a, "bc_delay_min", 0))));
        EditText maxF = numberField(a, form,
                Store.t(a, "Jeda acak maksimum (detik)", "Maximum random delay (seconds)"),
                Store.t(a, "mis. 20", "e.g. 20"),
                String.valueOf(Math.max(0, settingInt(a, "bc_delay_max", 0))));
        EditText limitF = numberField(a, form,
                Store.t(a, "Batas kirim harian per akun (0 = tanpa batas)",
                        "Daily send limit per account (0 = no limit)"),
                Store.t(a, "mis. 30", "e.g. 30"),
                String.valueOf(sendLimitDay(a)));
        EditText retryF = includeRetry ? numberField(a, form,
                Store.t(a, "Percobaan ulang saat offline (0 = mati)",
                        "Offline retry attempts (0 = off)"),
                Store.t(a, "mis. 3", "e.g. 3"),
                String.valueOf(Math.max(0, settingInt(a, "offline_retry_max", 3)))) : null;
        TextView error = muted(a, "", TYPE_SMALL);
        error.setTextColor(danger(a));
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setPadding(dp(a, SP_4), dp(a, SP_8), dp(a, SP_4), 0);
        form.addView(error);
        ScrollViewForm wrap = new ScrollViewForm(a, form);
        android.app.AlertDialog dlg = dialog(a)
                .setTitle(Store.t(a, "Jeda & batas kirim", "Send delay & limit"))
                .setView(wrap)
                .setPositiveButton(Store.t(a, "Simpan", "Save"), null)
                .setNegativeButton(Store.t(a, "Batal", "Cancel"), null).create();
        dlg.setOnShowListener(d -> dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(x -> {
                    Integer min = parseRange(minF, 0, 3600);
                    Integer max = parseRange(maxF, 0, 3600);
                    Integer limit = parseRange(limitF, 0, 10000);
                    Integer retry = retryF == null ? 0 : parseRange(retryF, 0, 10);
                    String err = null;
                    if (min == null) err = Store.t(a,
                            "Jeda minimum harus angka 0–3600 detik.",
                            "Minimum delay must be a number from 0–3600 seconds.");
                    else if (max == null) err = Store.t(a,
                            "Jeda maksimum harus angka 0–3600 detik.",
                            "Maximum delay must be a number from 0–3600 seconds.");
                    else if (max < min) err = Store.t(a,
                            "Jeda maksimum tidak boleh lebih kecil dari jeda minimum.",
                            "Maximum delay cannot be smaller than the minimum delay.");
                    else if (limit == null) err = Store.t(a,
                            "Batas kirim harus angka 0–10000 (0 = tanpa batas).",
                            "Send limit must be a number from 0–10000 (0 = no limit).");
                    else if (retry == null) err = Store.t(a,
                            "Percobaan ulang offline harus angka 0–10 (0 = mati).",
                            "Offline retries must be a number from 0–10 (0 = off).");
                    if (err != null) {
                        error.setText(err);
                        error.setContentDescription(err);
                        error.announceForAccessibility(err);
                        return;
                    }
                    Store.setSetting(a, "bc_delay_min", String.valueOf(min));
                    Store.setSetting(a, "bc_delay_max", String.valueOf(max));
                    Store.setSetting(a, "send_limit_day", String.valueOf(limit));
                    if (retryF != null)
                        Store.setSetting(a, "offline_retry_max", String.valueOf(retry));
                    dlg.dismiss();
                    if (onSaved != null) onSaved.run();
                }));
        dlg.show();
    }
    private static class ScrollViewForm extends android.widget.ScrollView {
        ScrollViewForm(Context c, View child) { super(c); addView(child); }
    }
    private static EditText numberField(Context c, LinearLayout form,
                                        String label, String hint, String value) {
        TextView lab = text(c, label, TYPE_SMALL, true);
        lab.setPadding(dp(c, SP_4), dp(c, SP_12), dp(c, SP_4), dp(c, 2));
        form.addView(lab);
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setContentDescription(label);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input(e);
        form.addView(e);
        return e;
    }
    private static Integer parseRange(EditText e, int lo, int hi) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return v < lo || v > hi ? null : v;
        } catch (Exception ex) { return null; }
    }
    /**
     * Latar: wallpaper khusus, gradasi pilihan, krem terang, atau aurora gelap
     * (dasar #14101F + cahaya radial violet/teal/pink + overlay tipis).
     */
    public static void applyWallpaper(Context c, View root) {
        if (c instanceof android.app.Activity) applySystemBars((android.app.Activity) c);
        String wp = Store.setting(c, "wallpaper", "none");
        if ("custom".equals(wp)) {
            File f = Store.file(c, "wallpaper.jpg");
            android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
            Bitmap bmp = f.exists() ? decodeSampled(f, Math.max(dm.widthPixels, dm.heightPixels)) : null;
            if (bmp != null) {
                android.graphics.drawable.BitmapDrawable bd =
                        new android.graphics.drawable.BitmapDrawable(c.getResources(), bmp);
                if (!liquidGlass(c)) { root.setBackground(bd); return; }
                // Scrim tema tipis di atas foto: kaca di atasnya tetap terbaca
                // tanpa menghilangkan wallpaper pilihan pengguna.
                GradientDrawable scrim = new GradientDrawable();
                scrim.setColor(dark(c) ? 0x38030D1F : 0x2EEAF4FF);
                root.setBackground(new LayerDrawable(
                        new android.graphics.drawable.Drawable[]{bd, scrim}));
                return;
            }
        }
        if ("none".equals(wp)) {
            root.setBackground(dark(c) ? aurora(c) : creamGlow(c));
            return;
        }
        int[] colors;
        switch (wp) {
            case "aurora": root.setBackground(aurora(c)); return;
            case "senja": colors = dark(c) ? new int[]{0xFF2B1220, 0xFF7C2D4E, 0xFF3B1470}
                    : new int[]{0xFFFFF3E6, 0xFFFFE3EC, 0xFFEFE6FF}; break;
            case "hutan": colors = dark(c) ? new int[]{0xFF0C2118, 0xFF14532D, 0xFF123B2A}
                    : new int[]{0xFFF2F8EE, 0xFFE2F2DC, 0xFFFAF7F2}; break;
            case "laut": colors = dark(c) ? new int[]{0xFF0A1B2E, 0xFF0C4A6E, 0xFF123B4F}
                    : new int[]{0xFFEFF7FB, 0xFFDFF1F7, 0xFFEFE6FF}; break;
            default: root.setBackground(dark(c) ? aurora(c) : creamGlow(c)); return;
        }
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors));
    }
    private static GradientDrawable radial(int color, float cx, float cy, int radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(cx, cy);
        g.setGradientRadius(dp(c, radiusDp));
        g.setColors(new int[]{color, color & 0x00FFFFFF});
        return g;
    }
    private static LayerDrawable aurora(Context c) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(AURORA_BG);
        GradientDrawable overlay = new GradientDrawable();
        // Glass aktif: cahaya lebih hidup agar permukaan kaca punya latar
        // untuk dibiaskan; overlay lebih tipis, kontras dijaga alpha kaca.
        overlay.setColor(liquidGlass(c) ? 0x40030D1F : 0x66030D1F);
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{
                base,
                radial(0xE60284C7, 0.08f, 0.0f, 1100, c),
                radial(0xCC0EA5E9, 1.0f, 0.26f, 1050, c),
                radial(0xA62563EB, 0.55f, 1.08f, 1250, c),
                overlay});
    }
    private static LayerDrawable creamGlow(Context c) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(CREAM);
        boolean glass = liquidGlass(c);
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{
                base,
                radial(glass ? 0x9993C5FD : 0x66DBEAFE, 0.05f, 0.0f, 700, c),
                radial(glass ? 0x737DD3FC : 0x40BAE6FD, 1.0f, 0.9f, 800, c),
                radial(glass ? 0x59A5D8F5 : 0x00000000, 0.85f, 0.05f, 650, c)});
    }
}
