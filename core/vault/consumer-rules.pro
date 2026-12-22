# Argon2kt + JNA native KDF bridge (encapsulated strictly inside :core:vault per OPEN-03).
-keep class com.lambdapioneer.argon2kt.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**
