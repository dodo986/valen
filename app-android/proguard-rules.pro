# SPDX-License-Identifier: GPL-3.0-only
#
# R8 for the release build. The goal is speed (Compose and the other libraries optimised), not a
# small or hidden app, so nothing is renamed and Valen's own code is kept as written: page bridges
# are called from JavaScript by name, serializers and the vendored Orpheon code are reached by
# reflection, and a stack trace from a phone should read like the source.

-dontobfuscate
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable,Exceptions

# Keep Android entry points and manifest components.
-keep public class app.valen.android.ValenApplication
-keep public class app.valen.android.MainActivity
-keep public class app.valen.android.UpdateReceiver
-keep public class app.valen.host.android.PlaybackService
-keep public class app.valen.host.android.DownloadService
-keep public class app.valen.android.widget.ValenWidgetProvider
-keep public class app.valen.android.widget.ValenPosterWidgetProvider

# Keep kotlinx.serialization models and generated serializers.
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations
-keep class app.valen.sync.** { *; }
-keepclassmembers class app.valen.** {
    @kotlinx.serialization.Serializable <fields>;
}
-keep,includedescriptorclasses class app.valen.**$$serializer { *; }
-keepclassmembers class app.valen.** {
    *** Companion;
}
-keepclasseswithmembers class app.valen.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep vendored Orpheon/Myspoti module (reflection & bridge state).
-keep class app.myspoti.** { *; }

# Methods a WebView page calls.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipe Extractor runs YouTube's player code in Rhino, which loads its classes by name.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn jdk.dynalink.**

# libs/audio is the phone's too, and BundledTools looks for the FFmpeg a Windows installer carries:
# one anchor asks the running process where it is, which no Android has. It answers null on the
# os.name check before it ever reaches that, so the reference is never taken.
-dontwarn java.lang.ProcessHandle
-dontwarn java.lang.ProcessHandle$Info

# Strip verbose/debug logging from release builds to reduce string allocations and logcat I/O.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int d(...);
    public static int v(...);
}
