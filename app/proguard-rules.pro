# JNI entry points are resolved by name: keep the bridge class and its native methods.
-keep class com.fxstudio.app.engine.NativeEngine { *; }
-keepclasseswithmembernames class * { native <methods>; }

# kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.fxstudio.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.fxstudio.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
