# Personal build only (build.gradle.kts adds this file with NewPipeExtractor). Taken from the NewPipe app's own proguard-rules.pro.
# The extractor loads its time-ago patterns by class name; Rhino generates and loads classes at run time.
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
# Rhino's javax.script engine and its JDK-only helpers are never used on Android.
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**
# The extractor's Protobuf messages are read through their fields.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}
