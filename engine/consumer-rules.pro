# Keep rules the app needs for engine classes (reflection, JNI, serialization) go here. They travel with the engine
# into every app build that runs R8.

-keepattributes Signature,InnerClasses,EnclosingMethod,Exceptions,*Annotation*

# ---- Script engines and extractors --------------------------------------------------------------------------------
# Rhino compiles and runs YouTube's player JavaScript and binds Java classes into it reflectively; NewPipe and
# innertubex drive it and parse with nanojson and jsoup; innertubex also runs scripts in QuickJS (called from JNI).
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.metrolist.** { *; }
-keep class com.dokar.quickjs.** { *; }

# ---- Serialization ------------------------------------------------------------------------------------------------
# protobuf-lite reads its generated messages' fields reflectively.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
# Ktor resolves serializers and engine pieces by type at runtime.
-keep class io.ktor.** { *; }
# OneMusic's own @Serializable models, whole. kotlinx.serialization's bundled rules cover the generated serializers.
-keep @kotlinx.serialization.Serializable class com.fahadali.onemusic.** { *; }

# ---- JVM-only APIs ------------------------------------------------------------------------------------------------
# Referenced by desktop-only paths in Rhino (JSR-223 in rhino-engine, java.beans, dynalink) and Ktor's debugger probe.
# None of them exist on Android and none of those paths run there. R8 fails the release build on each of these
# packages without its line (missing classes). Add a line only when R8's missing_rules.txt names the package.
-dontwarn java.beans.**
-dontwarn java.lang.management.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# ---- OneMusic's native code ---------------------------------------------------------------------------------------
# The libraries find these classes by name and register their functions on them by name (src/main/cpp/register.h).
-keepclasseswithmembers class com.fahadali.onemusic.engine.** { native <methods>; }
# FFmpeg's wrapper, from Media3: its library calls this one back by name, and its own functions are found by name.
-keep,includedescriptorclasses class androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder {
    private java.nio.ByteBuffer growOutputBuffer(androidx.media3.decoder.SimpleDecoderOutputBuffer, int);
}
-keepclasseswithmembernames,includedescriptorclasses class androidx.media3.decoder.ffmpeg.** { native <methods>; }
