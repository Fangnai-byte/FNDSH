-keepattributes SourceFile,LineNumberTable,Signature
# 入口：Activity / Service 由系统反射创建
-keep class com.dsh.app.MainActivity { *; }
-keep class com.dsh.app.ShellActivity { *; }
-keep class com.dsh.app.KeepAliveService { *; }
-keep class com.dsh.app.DshApp { *; }
# WebView 的 JS 接口方法必须保留
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn android.webkit.**
