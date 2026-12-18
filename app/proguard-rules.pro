# ProGuard / R8 规则（Release 代码混淆与资源压缩保护）

# 保留行号以便崩溃堆栈定位
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# org.json
-keep class org.json.** { *; }

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Media3 / ExoPlayer（保护反射加载的 Extractor / Renderer / DataSource）
-keepclasseswithmembers class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# 保留应用数据模型与无障碍/磁贴服务入口
-keep class com.mediagrab.downloader.service.** { *; }
-keep class com.mediagrab.downloader.parser.** { *; }
-keep class com.mediagrab.downloader.update.** { *; }
