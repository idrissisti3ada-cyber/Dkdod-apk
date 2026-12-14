-keepattributes Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.example.service.FloatingBrowserManager$** {
    <methods>;
}
-keep class com.example.data.security.** { *; }
