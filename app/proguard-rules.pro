# Bridge JS dipanggil dari halaman lewat nama metode (A36).
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
# Kelas yang disebut manifest / Class.forName (Acc1..20Activity di Store):
# nama kelas dijaga, anggota lain boleh diobfuscate.
-keep class id.museku.pro.*Activity
-keep class id.museku.pro.*Service
-keep class id.museku.pro.*Receiver
-keep class id.museku.pro.*Provider
-keep class id.museku.pro.Scheduler$*
