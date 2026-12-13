# kotlinx.serialization: conserva i serializer generati
-keepattributes *Annotation*, InnerClasses
-keepclassmembers @kotlinx.serialization.Serializable class com.myhome.app.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.myhome.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
