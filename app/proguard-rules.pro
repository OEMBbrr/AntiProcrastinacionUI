# ProGuard rules for AntiProcrastinacion
# Add project specific ProGuard rules here.

# Keep Gson serialized classes
-keep class com.antiprocrastinacion.lock.** { *; }

# Firebase
-keep class com.google.firebase.** { *; }

# ZXing QR
-dontwarn com.google.zxing.**
