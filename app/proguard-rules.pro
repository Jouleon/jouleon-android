# Keep JNI entry points for jouleon-android-core
-keep class org.jouleon.android.bridge.JouleonNative {
    public static native <methods>;
}

# Keep kotlinx.serialization DTOs used across Rust JNI, Gemini Nano, and Photo draft
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keep class org.jouleon.android.bridge.** { *; }
-keep class org.jouleon.android.voice.NanoCommandJson** { *; }
-keep class org.jouleon.android.photo.** { *; }
-keepclassmembers class org.jouleon.android.** {
    *** Companion;
}
-keepclasseswithmembers class org.jouleon.android.** {
    kotlinx.serialization.KSerializer serializer(...);
}
