# FrameAI Pro ProGuard / R8 rules
-keepattributes *Annotation*
-keep class androidx.camera.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.frameai.pro.core.model.** { *; }
-dontwarn com.google.android.gms.**
