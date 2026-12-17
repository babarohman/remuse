package id.museku.pro;

import android.util.Base64;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Enkripsi berkas ekspor sesi: PBKDF2-HMAC-SHA256 (600rb iterasi, A16)
 * + AES-256-GCM, amplop JSON. Iterasi dari berkas di-clamp, kata sandi
 * baru wajib minimal MIN_PASSWORD_LENGTH. Panggil dari utas latar:
 * KDF 600rb memang sengaja berat.
 */
public final class SessionCrypto {
    public static final int ITERATIONS = 600_000;
    public static final int MIN_PASSWORD_LENGTH = 8;
    private SessionCrypto() {}

    /** Kata sandi ekspor/backup cukup panjang untuk dipasang baru? */
    public static boolean passwordStrongEnough(char[] password) {
        return password != null && password.length >= MIN_PASSWORD_LENGTH;
    }
    public static boolean passwordStrongEnough(String password) {
        return password != null && password.length() >= MIN_PASSWORD_LENGTH;
    }

    private static SecretKeySpec key(char[] password, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, Features.clampIterations(iterations), 256);
        try {
            byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded();
            return new SecretKeySpec(raw, "AES");
        } finally { spec.clearPassword(); }
    }

    public static JSONObject encrypt(String plainJson, char[] password) throws Exception {
        if (!passwordStrongEnough(password))
            throw new IllegalArgumentException(
                    "password-too-short:min-" + MIN_PASSWORD_LENGTH);
        SecureRandom rnd = new SecureRandom();
        byte[] salt = new byte[16]; rnd.nextBytes(salt);
        byte[] iv = new byte[12]; rnd.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt, ITERATIONS),
                new GCMParameterSpec(128, iv));
        byte[] data = cipher.doFinal(plainJson.getBytes(StandardCharsets.UTF_8));
        JSONObject o = new JSONObject();
        o.put("app", "MuseKu Pro");
        o.put("version", 2);
        o.put("encrypted", true);
        o.put("kdf", "PBKDF2WithHmacSHA256");
        o.put("iterations", ITERATIONS);
        o.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
        o.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
        o.put("data", Base64.encodeToString(data, Base64.NO_WRAP));
        return o;
    }

    public static String decrypt(JSONObject envelope, char[] password) throws Exception {
        byte[] salt = Base64.decode(envelope.optString("salt", ""), Base64.DEFAULT);
        byte[] iv = Base64.decode(envelope.optString("iv", ""), Base64.DEFAULT);
        byte[] data = Base64.decode(envelope.optString("data", ""), Base64.DEFAULT);
        // Amplop rusak/bermusuhan ditolak sebelum KDF berat berjalan (A16).
        if (salt.length < 8 || salt.length > 64 || iv.length < 12 || iv.length > 16
                || data.length == 0 || data.length > 12_000_000)
            throw new IllegalArgumentException("envelope-invalid");
        int iterations = Features.clampIterations(envelope.optInt("iterations", ITERATIONS));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(password, salt, iterations),
                new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(data), StandardCharsets.UTF_8);
    }
}
