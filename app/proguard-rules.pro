# Bridge JS dipanggil dari halaman lewat nama metode (A36).
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
# Kelas yang disebut manifest / Class.forName (Acc1..20Activity di Store):
# nama kelas dijaga, anggota lain boleh diobfuscate.
-keep class id.remuse.app.*Activity
-keep class id.remuse.app.*Service
-keep class id.remuse.app.*Receiver
-keep class id.remuse.app.*Provider
-keep class id.remuse.app.Scheduler$*
