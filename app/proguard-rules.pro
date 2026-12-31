# Readable stack traces from release builds.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# SESL9 material removed the immersive-scroll classes that oneui-design still references. The app never turns
# immersive scroll on, so R8 may drop the reference.
-dontwarn com.google.android.material.appbar.SeslImmersiveScrollBehavior

# Fragments are created again by class name after the process is gone (their no-argument constructor).
-keepclassmembers class com.fahadali.onemusic.** extends androidx.fragment.app.Fragment { public <init>(); }

# oneui-design's QR scanner screen refers to ML Kit, which the build leaves out (app/build.gradle.kts). The app never opens it.
# Only ML Kit's own packages: a missing Play services class (Cast, sign-in) must stay an R8 error, so there is no rule for
# com.google.android.gms. Check again when Cast or another Play services library is added.
-dontwarn com.google.mlkit.**

# Methods a WebView page calls by name (the YouTube sign-in and token pages).
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
