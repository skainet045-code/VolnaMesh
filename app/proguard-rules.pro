# Room entities, DAOs and generated database implementation.
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keepclassmembers class * {
    @androidx.room.* <methods>;
    @androidx.room.* <fields>;
}

# Preserve protocol and cryptographic metadata used by the app.
-keep class com.volnamesh.app.domain.mesh.** { *; }
-keep class com.volnamesh.app.core.crypto.** { *; }
-keep class org.eclipse.paho.** { *; }
-keep class org.bouncycastle.** { *; }

# AndroidX and Kotlin metadata used by reflection/serialization integrations.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
