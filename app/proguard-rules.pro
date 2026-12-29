# Release minification remains disabled until the full app and native integration are tested.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod
-keepclassmembers class ** {
    @kotlinx.serialization.Serializer public *;
}

# JNI looks up these methods by name on the official JSONJava binding.
-keep class org.drinkless.tdlib.JsonClient { *; }
-keepclasseswithmembernames class org.drinkless.tdlib.JsonClient {
    native <methods>;
}
