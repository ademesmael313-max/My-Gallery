# Release shrinking is enabled. Keep framework entry points explicitly; do not disable R8.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# The official JSONJava binding is loaded by JNI and its native methods are looked up by name.
-keep class org.drinkless.tdlib.JsonClient { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }

# Room generates database/DAO implementations at compile time and accesses entities reflectively.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }

# WorkManager instantiates workers by class name from persisted work requests.
-keep class * extends androidx.work.ListenableWorker { *; }
-keep class * extends androidx.work.CoroutineWorker { *; }

# Kotlin serialization generates companion serializers and reflects over annotated members.
-keep,includedescriptorclasses class **$$serializer { *; }
-keepclassmembers class ** {
    @kotlinx.serialization.Serializer public *;
}

# TensorFlow Lite loads its own native/JNI entry points. ML Kit supplies its own consumer rules.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# Native library loading failures are handled by the controller; no broad app keep is needed.
-dontwarn org.drinkless.tdlib.**
