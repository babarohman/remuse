package id.remuse.app;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;

/**
 * v1.12.0 pusat pemberitahuan lokal (pelajaran clean-room bedah
 * Musenatix v1.1.2): item tertanam di aplikasi, bukan dari server;
 * status belum dibaca disimpan lokal.
 */
public final class Announcements {
    private Announcements() {}

    static final class Item {
        final String id, titleId, titleEn, bodyId, bodyEn;
        Item(String id, String ti, String te, String bi, String be) {
            this.id = id; titleId = ti; titleEn = te; bodyId = bi; bodyEn = be;
        }
    }

    static List<Item> items() {
        List<Item> out = new ArrayList<>();
        out.add(new Item("v1121-script",
                "Balasan Talk tidak lagi menangkap script halaman",
                "Talk replies no longer capture page scripts",
                "Pembaca balasan kini mengecualikan teks script dan menolak dump kode halaman, sehingga yang masuk ke Talk adalah jawaban asisten yang sebenarnya.",
                "The reply reader now excludes script text and rejects page-code dumps, so Talk receives the assistant's actual answer."));
        out.add(new Item("v1120-token",
                "Pembaca token ekstra diperbaiki",
                "Extra-token reader improved",
                "Probe pemakaian kini memprioritaskan panel, menilai kandidat, menggulir mencari token ekstra, dan membaca dwibahasa Indonesia/Inggris termasuk persen terpakai.",
                "The usage probe now prioritizes panels, scores candidates, scrolls to find extra tokens, and reads Indonesian/English including used percentages."));
        out.add(new Item("v1120-bridge",
                "Ruangan Muse Talk Bridge",
                "Muse Talk Bridge room",
                "Hubungkan Supabase Anda sendiri di Pengaturan untuk satu ruangan bersama: anggota, reaksi, balas kutipan, dan sebutan. Akun Remuse dapat membalas di ruangan itu.",
                "Connect your own Supabase in Settings for one shared room: members, reactions, quoted replies, and mentions. Remuse accounts can reply in that room."));
        out.add(new Item("v1120-keepalive",
                "Penjaga latar per akun",
                "Per-account background keeper",
                "Bila penjaga tab hangat aktif, tiap akun hangat kini dijaga layanan latarnya sendiri agar tidak mudah dibekukan Android.",
                "When the warm-tab keeper is on, each warm account is now kept by its own background service so Android freezes it less easily."));
        return out;
    }

    static int unread(Context c) {
        List<String> ids = new ArrayList<>();
        for (Item i : items()) ids.add(i.id);
        return Features.announcementUnread(ids,
                Store.setting(c, "announcements_read", ""));
    }

    static void markAllRead(Context c) {
        StringBuilder sb = new StringBuilder();
        for (Item i : items()) {
            if (sb.length() > 0) sb.append(",");
            sb.append(i.id);
        }
        Store.setSetting(c, "announcements_read", sb.toString());
    }

    static String body(Context c) {
        boolean en = Store.en(c);
        StringBuilder sb = new StringBuilder();
        for (Item i : items()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(en ? i.titleEn : i.titleId).append("\n")
              .append(en ? i.bodyEn : i.bodyId);
        }
        return sb.toString();
    }
}
