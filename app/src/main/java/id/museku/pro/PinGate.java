package id.museku.pro;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Gerbang PIN aplikasi di semua pintu masuk (A2/A3 v1.6.0).
 * Hash PBKDF2-HMAC-SHA256 salt SecureRandom format
 * "pbkdf2$<iterasi>$<salt b64>$<hash b64>"; hash lama SHA-256+salt
 * nanoTime tetap terverifikasi lalu dimigrasi saat PIN benar.
 * Gagal beruntun kena jeda eksponensial persisten (settings).
 * Status kunci global di Store (cap waktu) berlaku lintas proses slot;
 * "unlocked" per proses saja tidak cukup bila kunci global lebih baru.
 */
public final class PinGate {
    private PinGate() {}
    static volatile boolean unlocked = false;
    private static volatile Activity dialogActivity;

    public static final int MIN_PIN_LENGTH = 6;
    public static final int MAX_PIN_LENGTH = 12;
    private static final int PBKDF2_ITERATIONS = 600_000;
    private static final String FORMAT_PREFIX = "pbkdf2$";

    // --- status dasar ---
    static boolean isSet(Context c) { return !Store.setting(c, "pin_hash", "").isEmpty(); }
    static boolean biometricEnabled(Context c) {
        return "1".equals(Store.setting(c, "pin_biometric", "0"));
    }
    /**
     * Biometrik kuat (BIOMETRIC_STRONG) tersedia & terdaftar? (A2/B24)
     * Android < 11 tidak bisa meminta kelas kuat, jadi biometrik
     * dinyatakan tidak tersedia dan PIN yang dipakai.
     */
    static boolean biometricAvailable(Context c) {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            return bm != null && bm.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception | LinkageError e) { return false; }
    }

    /** Kunci lagi sekarang, berlaku global lintas proses (A3). */
    static void lock() { unlocked = false; }
    static void lock(Context c) {
        unlocked = false;
        Store.markGlobalLock(c);
        WidgetProvider.refresh(c);
    }
    private static void markUnlocked(Context c) {
        unlocked = true;
        Store.markGlobalUnlock(c);
        WidgetProvider.refresh(c);
    }
    /** True bila sesi ini boleh dianggap terbuka (proses + cap global). */
    static boolean isUnlocked(Context c) {
        return !isSet(c) || (unlocked && !Store.globallyLocked(c));
    }

    // --- hash PBKDF2 + migrasi lama ---
    private static String pbkdf2(String pin, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt,
                Features.clampIterations(iterations), 256);
        try {
            byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            return Base64.getEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            return "";
        } finally { spec.clearPassword(); }
    }
    private static String newHash(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return FORMAT_PREFIX + PBKDF2_ITERATIONS + "$"
                + Base64.getEncoder().withoutPadding().encodeToString(salt) + "$"
                + pbkdf2(pin, salt, PBKDF2_ITERATIONS);
    }
    /**
     * Kompatibilitas pemanggil lama: salt argumen diabaikan, hasil selalu
     * format PBKDF2 baru dengan salt SecureRandom. Panggil dari utas latar
     * (KDF berat) atau pakai setPin/changePin.
     */
    static String hash(String pin, String salt) { return newHash(pin == null ? "" : pin); }

    private static boolean matchesStored(Context c, String pin) {
        String stored = Store.setting(c, "pin_hash", "");
        if (stored.isEmpty() || pin == null) return false;
        if (stored.startsWith(FORMAT_PREFIX)) {
            String[] parts = stored.split("\\$");
            if (parts.length != 4) return false;
            try {
                int iterations = Features.clampIterations(Integer.parseInt(parts[1]));
                byte[] salt = Base64.getDecoder().decode(parts[2]);
                String candidate = pbkdf2(pin, salt, iterations);
                return MessageDigest.isEqual(candidate.getBytes(StandardCharsets.UTF_8),
                        parts[3].getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) { return false; }
        }
        // Format lama: SHA-256(salt:pin) heksadesimal.
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((Store.setting(c, "pin_salt", "") + ":" + pin)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return MessageDigest.isEqual(sb.toString().getBytes(StandardCharsets.UTF_8),
                    stored.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return false; }
    }
    private static boolean isLegacyHash(Context c) {
        String stored = Store.setting(c, "pin_hash", "");
        return !stored.isEmpty() && !stored.startsWith(FORMAT_PREFIX);
    }

    // --- rate-limit persisten (A2) ---
    static long lockoutRemainingMs(Context c) {
        long until = 0;
        try { until = Long.parseLong(Store.setting(c, "pin_fail_until", "0")); }
        catch (Exception ignored) {}
        long remaining = until - System.currentTimeMillis();
        // Cap jam dinding yang dimundurkan/dimajukan tidak mengunci selamanya.
        return Math.max(0, Math.min(900_000L, remaining));
    }
    private static void recordFailure(Context c) {
        int fails = 0;
        try { fails = Integer.parseInt(Store.setting(c, "pin_fail_count", "0")); }
        catch (Exception ignored) {}
        fails++;
        Store.setSetting(c, "pin_fail_count", String.valueOf(fails));
        long delay = Features.pinLockoutMillis(fails);
        Store.setSetting(c, "pin_fail_until",
                String.valueOf(delay > 0 ? System.currentTimeMillis() + delay : 0));
    }
    private static void recordSuccess(Context c) {
        Store.setSetting(c, "pin_fail_count", "0");
        Store.setSetting(c, "pin_fail_until", "0");
    }

    /**
     * Verifikasi PIN (menghormati jeda rate-limit, memigrasi hash lama).
     * Berat (PBKDF2): panggil dari utas latar, bukan UI.
     */
    static boolean verifyPin(Context c, String pin) {
        if (!isSet(c)) return true;
        if (lockoutRemainingMs(c) > 0) return false;
        boolean ok = matchesStored(c, pin);
        if (ok) {
            recordSuccess(c);
            if (isLegacyHash(c)) { // migrasi diam-diam ke PBKDF2 (A2)
                Store.setSetting(c, "pin_hash", newHash(pin));
                Store.setSetting(c, "pin_salt", "");
            }
        } else {
            recordFailure(c);
        }
        return ok;
    }

    static boolean pinValidFormat(String pin) {
        if (pin == null || pin.length() < MIN_PIN_LENGTH || pin.length() > MAX_PIN_LENGTH)
            return false;
        for (int i = 0; i < pin.length(); i++)
            if (!Character.isDigit(pin.charAt(i))) return false;
        return true;
    }

    /**
     * Pasang PIN pertama kali. Bila PIN sudah ada, wajib changePin
     * (verifikasi PIN lama). Utas latar. True bila terpasang.
     */
    static boolean setPin(Context c, String newPin) {
        if (isSet(c) || !pinValidFormat(newPin)) return false;
        Store.setSetting(c, "pin_hash", newHash(newPin));
        Store.setSetting(c, "pin_salt", "");
        recordSuccess(c);
        markUnlocked(c);
        return true;
    }
    /** Ganti PIN: PIN lama wajib benar (A2). Utas latar. */
    static boolean changePin(Context c, String oldPin, String newPin) {
        if (!pinValidFormat(newPin) || !verifyPin(c, oldPin)) return false;
        Store.setSetting(c, "pin_hash", newHash(newPin));
        Store.setSetting(c, "pin_salt", "");
        markUnlocked(c);
        return true;
    }
    /** Hapus PIN + biometrik: PIN lama wajib benar (A2). Utas latar. */
    static boolean clearPin(Context c, String currentPin) {
        if (!isSet(c)) return true;
        if (!verifyPin(c, currentPin)) return false;
        Store.setSetting(c, "pin_hash", "");
        Store.setSetting(c, "pin_salt", "");
        Store.setSetting(c, "pin_biometric", "0");
        recordSuccess(c);
        markUnlocked(c);
        return true;
    }
    /** Nyalakan/matikan biometrik: PIN lama wajib benar bila PIN terpasang (A2). */
    static boolean setBiometricEnabled(Context c, String currentPin, boolean on) {
        if (isSet(c) && !verifyPin(c, currentPin)) return false;
        if (on && !biometricAvailable(c)) return false;
        Store.setSetting(c, "pin_biometric", on ? "1" : "0");
        return true;
    }

    // --- FLAG_SECURE opsional (A3) ---
    static boolean flagSecureEnabled(Context c) {
        return "1".equals(Store.setting(c, "pin_flag_secure", "0"));
    }
    static void setFlagSecureEnabled(Context c, boolean on) {
        Store.setSetting(c, "pin_flag_secure", on ? "1" : "0");
    }
    /** Terapkan FLAG_SECURE sesuai pengaturan; panggil di onCreate/onResume tiap activity. */
    static void applySecureFlag(Activity a) {
        try {
            if (flagSecureEnabled(a))
                a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            else
                a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } catch (Exception ignored) {}
    }

    /**
     * Gerbang onResume untuk SEMUA activity (A3): cek kunci otomatis dari
     * background_at + pin_autolock_min, cap kunci global, FLAG_SECURE.
     * True = boleh lanjut; false = dialog tampil, onUnlock sesudah benar.
     * Aman dipanggil berulang (dialog tidak dobel).
     */
    static boolean guardOnResume(Activity a, Runnable onUnlock, Runnable onExit) {
        applySecureFlag(a);
        if (!isSet(a)) { unlocked = true; return true; }
        int lockMin = 0;
        try { lockMin = Integer.parseInt(Store.setting(a, "pin_autolock_min", "0")); }
        catch (Exception ignored) {}
        long bgAt = 0;
        try { bgAt = Long.parseLong(Store.setting(a, "background_at", "0")); }
        catch (Exception ignored) {}
        if (Features.autoLockDue(bgAt, System.currentTimeMillis(), lockMin)
                && Store.globalUnlockAt(a) < bgAt) {
            lock(a);
        }
        return guard(a, false, onUnlock, onExit);
    }

    /**
     * True bila boleh lanjut sekarang. fromApp (dibuka dari dalam aplikasi)
     * hanya melewati gerbang bila cap global memang sedang terbuka;
     * kunci global yang lebih baru selalu menang (A3).
     */
    static boolean guard(Activity a, boolean fromApp, Runnable onUnlock, Runnable onExit) {
        applySecureFlag(a);
        if (!isSet(a)) { unlocked = true; return true; }
        if (!Store.globallyLocked(a) && (unlocked || fromApp)) {
            unlocked = true;
            return true;
        }
        if (dialogActivity == a) return false; // dialog sudah tampil
        if (biometricEnabled(a) && biometricAvailable(a)
                && Build.VERSION.SDK_INT >= 30) {
            dialogActivity = a;
            try {
                BiometricPrompt prompt = new BiometricPrompt.Builder(a)
                        .setTitle(Store.t(a, "Buka MuseKu Pro", "Unlock MuseKu Pro"))
                        .setSubtitle(Store.t(a,
                                "Gunakan biometrik perangkat, atau PIN",
                                "Use device biometrics, or PIN"))
                        .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_STRONG)
                        .setNegativeButton(Store.t(a, "Pakai PIN", "Use PIN"),
                                a.getMainExecutor(), (d, w) -> showPin(a, onUnlock, onExit))
                        .build();
                prompt.authenticate(new CancellationSignal(), a.getMainExecutor(),
                        new BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(
                                    BiometricPrompt.AuthenticationResult r) {
                                if (dialogActivity == a) dialogActivity = null;
                                recordSuccess(a);
                                markUnlocked(a);
                                if (onUnlock != null) onUnlock.run();
                            }
                            @Override public void onAuthenticationError(int code, CharSequence msg) {
                                if (code != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                        && code != BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
                                    showPin(a, onUnlock, onExit);
                                else if (onExit != null) onExit.run();
                            }
                        });
                return false;
            } catch (Exception | LinkageError ignored) {
                if (dialogActivity == a) dialogActivity = null;
                /* jatuh ke PIN */
            }
        }
        return showPin(a, onUnlock, onExit);
    }

    /** Dialog PIN gaya aplikasi: label persisten + error inline (C Fase 1, B19/B22). */
    private static boolean showPin(Activity a, Runnable onUnlock, Runnable onExit) {
        if (dialogActivity == a) return false;
        dialogActivity = a;
        LinearLayout form = Ui.col(a);
        form.setPadding(Ui.dp(a, Ui.SP_4), Ui.dp(a, Ui.SP_8), Ui.dp(a, Ui.SP_4), 0);
        TextView label = Ui.text(a, Store.t(a, "PIN aplikasi", "App PIN"), Ui.TYPE_SMALL, true);
        form.addView(label);
        EditText input = new EditText(a);
        input.setHint(Store.t(a, "Masukkan PIN", "Enter PIN"));
        input.setContentDescription(Store.t(a, "PIN aplikasi", "App PIN"));
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        Ui.input(input);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, Ui.dp(a, Ui.SP_8), 0, 0);
        form.addView(input, ilp);
        TextView error = Ui.text(a, "", Ui.TYPE_SMALL, false);
        error.setTextColor(Ui.danger(a));
        error.setVisibility(View.GONE);
        error.setPadding(0, Ui.dp(a, Ui.SP_8), 0, 0);
        form.addView(error);
        TextView note = Ui.muted(a, Store.t(a,
                "Lupa PIN berarti reset data aplikasi (semua sesi login hilang).",
                "Forgetting the PIN means resetting app data (all login sessions are lost)."),
                Ui.TYPE_SMALL);
        note.setPadding(0, Ui.dp(a, Ui.SP_8), 0, 0);
        form.addView(note);

        AlertDialog dialog = Ui.dialog(a)
                .setTitle(Store.t(a, "Masukkan PIN", "Enter PIN"))
                .setView(form).setCancelable(false)
                .setPositiveButton(Store.t(a, "Buka", "Unlock"), null)
                .setNegativeButton(Store.t(a, "Keluar", "Exit"),
                        (d, w) -> { if (onExit != null) onExit.run(); })
                .create();
        dialog.setOnDismissListener(d -> { if (dialogActivity == a) dialogActivity = null; });
        dialog.setOnShowListener(d -> {
            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            long remaining = lockoutRemainingMs(a);
            if (remaining > 0) showLockout(a, error, positive, remaining);
            positive.setOnClickListener(v -> {
                long wait = lockoutRemainingMs(a);
                if (wait > 0) { showLockout(a, error, positive, wait); return; }
                String pin = input.getText().toString();
                positive.setEnabled(false);
                error.setVisibility(View.GONE);
                // PBKDF2 berat: verifikasi di utas latar, UI tetap hidup.
                new Thread(() -> {
                    boolean ok = verifyPin(a, pin);
                    a.runOnUiThread(() -> {
                        if (a.isFinishing() || a.isDestroyed()) return;
                        positive.setEnabled(true);
                        if (ok) {
                            markUnlocked(a);
                            dialog.dismiss();
                            if (onUnlock != null) onUnlock.run();
                        } else {
                            input.setText("");
                            long wait2 = lockoutRemainingMs(a);
                            if (wait2 > 0) showLockout(a, error, positive, wait2);
                            else {
                                error.setText(Store.t(a,
                                        "PIN salah. Coba lagi.",
                                        "Wrong PIN. Try again."));
                                error.setVisibility(View.VISIBLE);
                            }
                            input.requestFocus();
                        }
                    });
                }).start();
            });
            input.requestFocus();
        });
        dialog.show();
        return false;
    }
    private static void showLockout(Activity a, TextView error, Button positive, long ms) {
        long seconds = Math.max(1, (ms + 999) / 1000);
        error.setText(Store.t(a,
                "Terlalu banyak PIN salah. Coba lagi dalam " + seconds + " detik.",
                "Too many wrong PINs. Try again in " + seconds + " seconds."));
        error.setVisibility(View.VISIBLE);
    }
}
