# SPEC Remuse

Dokumen ini menggambarkan fitur Remuse versi 1.13.0.

## Fondasi
- 20 slot akun muse.ai; tiap slot Activity + proses sendiri (`:acc1`..`:acc20`),
  taskAffinity sendiri, singleTask, `WebView.setDataDirectorySuffix("accN")`
  sebelum WebView dibuat sehingga cookie/storage terisolasi total.
- Tab hangat maks 5 (heartbeat file; slot ke-6 menutup yang paling lama lewat
  broadcast internal; menutup tab tidak menghapus cookie).
- KeepAlive foreground service opt-in (specialUse + wake lock).

## UI 4 tab
Akun (grid/list, edit nama, avatar otomatis probe JS + custom galeri),
Monitor (usage per slot, status kerja, toggle notifikasi pesan baru, diagnostik,
log unduhan), Sesi (tab hangat, cookie tersimpan, tutup tab, export/import),
Pengaturan (tema terang/gelap/sistem, wallpaper gradasi bawaan + custom,
bahasa ID/EN, layout grid/list, proxy global, VPN/IP).

## Broadcast & Muse Talk
Satu pesan ke banyak akun terpilih, satu per satu, foreground service,
injeksi JS detect-insert-send-verify, anti-dobel (timeout sesudah kirim tidak
diulang), progres dan hasil per akun. Muse Talk: ruangan chat lokal, dukungan
sebutan NamaSlot untuk target tertentu, balasan dibaca dengan polling DOM
(teks asisten terakhir yang berubah), riwayat tersimpan lokal, timeout jujur.
Keduanya bergantung pada struktur DOM muse.ai dan tidak real-time.

## Monitor
Probe usage menavigasi/membaca seksi Usage (token tersisa, reset mingguan),
hasil disimpan per slot, log diagnostik tersedia; kegagalan ditampilkan apa
adanya. Probe berkala 60 detik pada slot hangat untuk notifikasi pesan baru
dan status kerja.

## Unduhan & unggahan
HTTP native (dengan cookie slot), data:, blob chunked per 256 KB lewat hook
createObjectURL + bridge (batas 500 MB), simpan ke Downloads via MediaStore,
log 30 terakhir beserta sebab gagal. File chooser, izin kamera/mikrofon,
popup window untuk OAuth.

## Pro
Proxy per akun + global (ProxyController per proses; password tidak ikut
export), cek VPN dan IP keluar (utama + per akun berproxy), update in-app
dari GitHub Releases repo ini, export/import cookie muse.ai per slot via SAF.
