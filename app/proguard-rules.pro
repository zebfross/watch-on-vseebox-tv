# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Heat VOD reads this parcel by class name and field order: keep it as is.
-keep class com.chuangkevideo.bean.Movie { *; }
