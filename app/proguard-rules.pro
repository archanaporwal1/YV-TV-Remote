# Preserve stack trace line numbers for Play Console R8 mapping symbolication
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep Protobuf JavaLite generated messages and enums
-keep class com.example.proto.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
  <fields>;
  <methods>;
}

# Keep BouncyCastle JCA provider & X.509 certificate generation classes instantiated dynamically
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.cert.** { *; }
-keep class org.bouncycastle.operator.** { *; }
-keep class org.bouncycastle.asn1.** { *; }

# BouncyCastle optional desktop/JVM references not present on Android
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn javax.xml.**

# Keep Google Mobile Ads & UMP reflection callbacks in R8 release builds
-keep class com.google.android.gms.ads.** { *; }
-keep class com.google.android.ump.** { *; }
