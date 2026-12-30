-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class app.glasstavern.**$$serializer { *; }
-keepclassmembers class app.glasstavern.** {
    *** Companion;
}
-keepclasseswithmembers class app.glasstavern.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-allowaccessmodification
-repackageclasses ''
-optimizationpasses 5
-assumenosideeffects class android.util.Log { public static int d(...); public static int v(...); }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
