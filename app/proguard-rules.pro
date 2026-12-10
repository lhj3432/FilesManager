# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Native methods
# https://www.guardsquare.com/en/products/proguard/manual/examples#native
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# App
-keep class com.files.manager.** implements androidx.appcompat.view.CollapsibleActionView { *; }
-keep class com.files.manager.provider.common.ByteString { *; }
-keep class com.files.manager.provider.linux.syscall.** { *; }
-keepnames class * extends java.lang.Exception
# For Class.getEnumConstants()
-keepclassmembers enum * {
    public static **[] values();
}
-keepnames class com.files.manager.** implements android.os.Parcelable


# JNI 通过字段名访问这些结构体（GetFieldID("st_mode") 等），必须完全防混淆，
# 否则启动加载目录时 native 层反射失败会导致进程崩溃（打开即闪退）。
-keep class com.files.manager.provider.linux.syscall.** { *; }
-keep class com.files.manager.provider.common.ByteString { *; }
-keep class com.files.manager.provider.content.** { *; }

# Imaging 图片编辑：布局中的自定义 View、android:onClick 反射调用与样式属性需保留
-keep class me.minetsh.imaging.** { *; }
