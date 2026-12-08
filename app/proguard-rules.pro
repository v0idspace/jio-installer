# Keep Conscrypt & libadb-android JNI / reflection entrypoints
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-keep class io.github.muntashirakon.adb.** { *; }
-dontwarn javax.naming.**
-dontwarn org.bouncycastle.**
