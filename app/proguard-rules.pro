# Rules for the release build. Compose, Media3, Room and OkHttp ship their own.

# NewPipeExtractor runs YouTube's player JavaScript in Rhino, which finds its
# classes by reflection, and loads its "time ago" patterns by class name.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# Optional JVM pieces Rhino and jsoup can use, absent on Android
-dontwarn org.mozilla.javascript.tools.**
-dontwarn javax.script.**
-dontwarn java.beans.**
-dontwarn javax.lang.model.**
-dontwarn jdk.dynalink.**
-dontwarn org.ietf.jgss.**
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.annotations.**

# PO tokens: the BotGuard page calls these methods by name
-keepclassmembers class com.nimaa.hidara.data.stream.potoken.PoTokenWebView {
    @android.webkit.JavascriptInterface <methods>;
}
