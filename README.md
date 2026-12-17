# MuseKu Pro

Wrapper multi-akun Muse (https://muse.ai) untuk Android: 20 slot akun
terisolasi proses, Broadcast, Muse Talk, proxy per akun, monitor pemakaian,
notifikasi pesan baru, ekspor/impor sesi (bisa terenkripsi kata sandi), dan pembaruan in-app.
Tampilan krem/violet terang + aurora gelap, ikon Font Awesome Free Solid (subset).

- Package: `id.museku.pro` · minSdk 28 · targetSdk 35
- Java murni, UI programatik, satu dependensi: AndroidX WebKit (ProxyController).
- Login langsung di halaman muse.ai; aplikasi tidak menyentuh kredensial.
- Build rilis hanya lewat GitHub Actions dengan keystore tetap dari secret repo.

Lihat [SPEC.md](SPEC.md) untuk rincian fitur dan batasannya.
