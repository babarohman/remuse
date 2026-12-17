# Remuse

Wrapper multi-akun Muse (https://muse.ai) untuk Android: 20 slot akun
terisolasi proses, Broadcast, Muse Talk, proxy per akun, monitor pemakaian,
notifikasi pesan baru, dan ekspor/impor sesi (bisa terenkripsi kata sandi).
Tampilan biru transparan/kaca (terang dan gelap), ikon Font Awesome Free
Solid (subset).

- Package: `id.remuse.app` · minSdk 28 · targetSdk 35 · versi 1.13.0
- Java murni, UI programatik, satu dependensi: AndroidX WebKit (ProxyController).
- Login langsung di halaman muse.ai; aplikasi tidak menyentuh kredensial.
- Cek pembaruan in-app dari repo GitHub `babarohman/remuse`
  (konstanta `UPDATE_REPO` di `MainActivity.java`).
- Build rilis lewat GitHub Actions; keystore tetap dibaca dari secret repo
  `REMUSE_*`. Tanpa secret tersebut, workflow membangun APK optimized
  bertanda tangan debug untuk pengujian pribadi.

Lihat [SPEC.md](SPEC.md) untuk rincian fitur dan batasannya.
# remuse
# remuse
