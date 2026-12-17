package id.museku.pro;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Lampiran gambar Broadcast/Talk: bounds+sample (tidak decode penuh, A20),
 * orientasi EXIF diterapkan, disimpan di filesDir aplikasi.
 */
public final class Attach {
    private Attach() {}

    public static final int MAX_DIM = 1600;
    public static final long MAX_BYTES = 4_000_000;

    /**
     * Salin gambar pilihan ke berkas lampiran; kembalikan nama berkas,
     * null bila gagal/bukan gambar/terlalu besar. Panggil dari utas latar.
     */
    public static String savePicked(Context ctx, Uri uri) {
        Bitmap bmp = null;
        try {
            // 1) Bounds dulu: dimensi tanpa mengalokasikan bitmap penuh.
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            // 2) Orientasi EXIF (foto kamera sering miring tanpa ini).
            int rotation = 0;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in != null) {
                    ExifInterface exif = new ExifInterface(in);
                    rotation = Features.exifRotationDegrees(exif.getAttributeInt(
                            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL));
                }
            } catch (Exception ignored) { /* tanpa EXIF tetap jalan */ }
            // 3) Decode ter-sample mendekati MAX_DIM.
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = Ui.sampleSize(bounds.outWidth, bounds.outHeight,
                    MAX_DIM, MAX_DIM);
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            if (rotation != 0) {
                Matrix m = new Matrix();
                m.postRotate(rotation);
                Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0,
                        bmp.getWidth(), bmp.getHeight(), m, true);
                if (rotated != bmp) { bmp.recycle(); bmp = rotated; }
            }
            int w = bmp.getWidth(), h = bmp.getHeight();
            float scale = Math.min(1f, (float) MAX_DIM / Math.max(w, h));
            if (scale < 1f) {
                Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                        Math.max(1, Math.round(w * scale)),
                        Math.max(1, Math.round(h * scale)), true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            String name = "attach_" + System.currentTimeMillis() + "_"
                    + Integer.toHexString(new java.security.SecureRandom().nextInt()) + ".jpg";
            File out = Store.file(ctx, name);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos);
            }
            if (out.length() == 0 || out.length() > MAX_BYTES) { out.delete(); return null; }
            return name;
        } catch (Exception e) {
            return null;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    public static File file(Context ctx, String name) {
        if (name == null || name.isEmpty()) return null;
        // Nama hanya dari aplikasi sendiri; tolak pemisah jalur apa pun.
        if (name.contains("/") || name.contains("\\") || name.contains("..")) return null;
        File f = Store.file(ctx, name);
        return f.exists() ? f : null;
    }

    /**
     * Hapus berkas lampiran (A20). Menolak menghapus berkas yang masih
     * dirujuk antrean/jadwal/riwayat/draft mana pun (A6) — kembalikan
     * false dalam kasus itu, berkas dibiarkan untuk cleanupOrphans
     * sesudah referensinya hilang.
     */
    public static boolean delete(Context ctx, String name) {
        File f = file(ctx, name);
        if (f == null) return false;
        if (referencedAttachNames(ctx).contains(f.getName())) return false;
        return f.delete();
    }

    /** Kumpulkan nilai "attach" dari JSON bersarang apa pun. */
    private static void collectAttachRefs(Object node, java.util.Set<String> out) {
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject o = (org.json.JSONObject) node;
            String attach = o.optString("attach", "");
            if (Features.isAttachFileName(attach)) out.add(attach);
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) collectAttachRefs(o.opt(keys.next()), out);
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectAttachRefs(a.opt(i), out);
        }
    }

    /**
     * A6: semua nama lampiran yang masih dirujuk keadaan aplikasi —
     * antrean job, job berjalan (job.json/job_running.json), antrean
     * offline + jurnal inflight-nya, jadwal, riwayat broadcast, riwayat
     * Talk semua ruangan, progres broadcast, dan draft Broadcast/Talk.
     * Berkas dalam himpunan ini tidak boleh dihapus cleanup.
     */
    public static java.util.Set<String> referencedAttachNames(Context ctx) {
        java.util.Set<String> referenced = new java.util.HashSet<>();
        try {
            collectAttachRefs(Store.jobQueue(ctx), referenced);
            collectAttachRefs(Store.json(ctx, "job.json"), referenced);
            collectAttachRefs(Store.json(ctx, "job_running.json"), referenced);
            collectAttachRefs(Jobs.offlineQueue(ctx), referenced);
            collectAttachRefs(Jobs.offlineInflight(ctx), referenced);
            collectAttachRefs(Store.schedules(ctx), referenced);
            collectAttachRefs(Store.bcHistory(ctx), referenced);
            collectAttachRefs(Store.json(ctx, "bc_progress.json"), referenced);
            collectAttachRefs(Store.json(ctx, "bc_draft.json"), referenced);
            // Berkas per-ruangan/per-job: talk_<room>.json, talk_ui_<room>.json,
            // bc_progress_<jobId>.json — pindai direktori aplikasi.
            File[] jsons = Store.dir(ctx).listFiles((d, n) ->
                    (n.startsWith("talk_") || n.startsWith("bc_progress_"))
                            && n.endsWith(".json"));
            if (jsons != null) for (File f : jsons) {
                String raw = Store.read(ctx, f.getName(), "");
                if (raw == null || raw.trim().isEmpty()) continue;
                try { collectAttachRefs(new org.json.JSONObject(raw), referenced); }
                catch (Exception e1) {
                    try { collectAttachRefs(new org.json.JSONArray(raw), referenced); }
                    catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
        return referenced;
    }

    /**
     * Bersihkan lampiran yatim berumur > maxAgeMillis yang tidak dirujuk
     * keadaan aplikasi mana pun (A6, lihat referencedAttachNames);
     * kembalikan jumlah terhapus.
     */
    public static int cleanupOrphans(Context ctx, long maxAgeMillis) {
        int removed = 0;
        try {
            java.util.Set<String> referenced = referencedAttachNames(ctx);
            long cutoff = System.currentTimeMillis() - maxAgeMillis;
            File[] files = Store.dir(ctx).listFiles((d, n) ->
                    n.startsWith("attach_") && n.endsWith(".jpg"));
            if (files != null) for (File f : files) {
                if (!referenced.contains(f.getName()) && f.lastModified() < cutoff
                        && f.delete()) removed++;
            }
        } catch (Exception ignored) {}
        return removed;
    }
}
