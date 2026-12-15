# Keep JNA and UniFFI generated FFI bridge classes intact.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class miso.core.** { *; }
-dontwarn java.awt.**
