# Keep line numbers & source file names for readable crash diagnostics (no remote crash SDK).
-keepattributes SourceFile,LineNumberTable,Signature,*Annotation*

# SQLCipher (AES-256 encrypted Room persistence)
-keep class net.zetetic.** { *; }
-dontwarn net.zetetic.**

# Note: Argon2id/JNA consumer keep rules are encapsulated in core/vault/consumer-rules.pro.

# Room database, entities, DAOs and generated implementations
-keep class br.com.cido.core.data.local.** { *; }

# ML Kit on-device Text Recognition & Barcode Scanning (NFC-e QR Code)
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# Google Play Services Auth (opt-in drive.appdata OAuth only, isolated in :app)
-keep class com.google.android.gms.auth.** { *; }

# Android home screen widget (RemoteViews / AppWidgetProvider)
-keep class br.com.cido.widget.** { *; }

# Kotlin Coroutines
-dontwarn kotlinx.coroutines.**
