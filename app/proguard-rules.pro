# Keep JNI entry points for jouleon-android-core
-keep class org.jouleon.android.bridge.JouleonNative {
    public static native <methods>;
}

# Keep kotlinx.serialization DTOs used across the Rust JNI boundary
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class org.jouleon.android.bridge.** {
    *** Companion;
}
-keepclasseswithmembers class org.jouleon.android.bridge.** {
    kotlinx.serialization.KSerializer serializer(...);
}
