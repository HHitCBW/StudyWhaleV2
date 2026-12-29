# R8 规则（构建期由 build.ps1 调用）
# Manifest 中声明的组件：只需保留类名与无参构造函数（生命周期方法重写自框架，R8 会自动保留）
-keep class com.whale.studyhelper.MainActivity { <init>(); }
-keep class com.whale.studyhelper.StudyWebService { <init>(); }
-keep class com.whale.studyhelper.StudyTileService { <init>(); }
-keep class com.whale.studyhelper.ApkUpdateProvider { <init>(); }

# WebView 运行时通过反射按名字调用 @JavascriptInterface 方法：保留注解与这些方法的名字
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# 其他类全部允许重命名/压缩；类名压到包 a 下，方法名与字段名混淆
-repackageclasses 'a'
-allowaccessmodification
-renamesourcefileattribute S

# 不因为可选依赖产生警告
-dontwarn org.json.**
-dontwarn javax.crypto.**
