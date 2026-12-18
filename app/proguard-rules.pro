# Preserve stack trace line numbers and generic/inner signatures for R8 release builds
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# Keep Protobuf JavaLite generated messages and enums
-keep class com.example.proto.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
  <fields>;
  <methods>;
}

# Keep BouncyCastle JCA provider, PQC algorithms, & crypto constraint checks loaded reflectively
-keep class org.bouncycastle.** { *; }

# BouncyCastle optional desktop/JVM references not present on Android
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn javax.xml.**

# Keep Google Mobile Ads, UMP, & WebView JavascriptInterface callbacks in R8 release builds
-keep class com.google.android.gms.ads.** { *; }
-keep class com.google.android.ump.** { *; }
-keepclassmembers class * {
  @android.webkit.JavascriptInterface <methods>;
}
