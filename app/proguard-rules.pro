# Keep only JNI / reflection entrypoints actually required at runtime
-keepclassmembers class io.github.muntashirakon.adb.AdbStream {
    private volatile boolean mPendingClose;
}
-keepclasseswithmembers class io.github.muntashirakon.adb.** {
    native <methods>;
}

-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
