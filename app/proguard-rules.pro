# Remove unused code, but keep real names so crash reports stay readable
# (saved settings and widgets also refer to classes by name).
-dontobfuscate

# Native code (JNI) looks these up by name.
-keep class ai.onnxruntime.** { *; }
-keep class com.google.android.filament.** { *; }

# Home-screen widget buttons and background jobs are created by class name.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }

# Annotations referenced by the encryption library that aren't shipped.
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
