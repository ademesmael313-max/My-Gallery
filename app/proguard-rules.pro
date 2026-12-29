# Phase 1 keeps release minification disabled until the full app is tested.
# Keep serialization metadata used by type-safe Navigation Compose routes.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod
-keepclassmembers class ** {
    @kotlinx.serialization.Serializer public *;
}
