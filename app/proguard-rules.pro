# Keep line numbers & source file names for readable crash diagnostics (no remote crash SDK).
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*

# SQLCipher (AES-256 encrypted Room persistence)
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

# Argon2kt + JNA native KDF bridge (isolated inside :core:vault)
-keep class com.lambdapioneer.argon2kt.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

# Room database, entities, DAOs and generated implementations
-keep class br.com.jotta.core.data.local.** { *; }

# ML Kit on-device Text Recognition & Barcode Scanning (NFC-e QR Code)
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# Google Play Services Auth (opt-in drive.appdata OAuth only, isolated in :app)
-keep class com.google.android.gms.auth.** { *; }

# Kotlin Coroutines
-dontwarn kotlinx.coroutines.**
