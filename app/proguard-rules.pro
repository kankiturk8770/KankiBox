# JNI: the native glue looks these up by name (core/src/glue.rs).
-keep class app.kankibox.core.NativeCore { native <methods>; }
-keep interface app.kankibox.core.FrameReceiver { *; }
-keep interface app.kankibox.core.PlatformHost { *; }
-keep class * implements app.kankibox.core.FrameReceiver { *; }
-keep class * implements app.kankibox.core.PlatformHost { *; }
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class ** { *** Companion; kotlinx.serialization.KSerializer serializer(...); }
-keepclasseswithmembers class app.kankibox.** { kotlinx.serialization.KSerializer serializer(...); }
# Release builds log nothing below warnings.
-assumenosideeffects class android.util.Log { public static int v(...); public static int d(...); public static int i(...); }
