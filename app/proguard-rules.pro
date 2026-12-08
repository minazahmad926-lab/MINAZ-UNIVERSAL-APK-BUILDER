# Keep stack trace line numbers cleanly deobfuscable if minification is enabled
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Room Database entities and DAOs
-keep class com.example.core.database.** { *; }
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Domain models & Build Service
-keep class com.example.core.domain.** { *; }
-keep class com.example.platform.BuildExecutionService { *; }

# Firebase AI Logic & App Check
-keepattributes Signature,InnerClasses,EnclosingMethod
-dontwarn okhttp3.**
-dontwarn okio.**
