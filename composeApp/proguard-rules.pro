# =============================================================================
# Homesteader Android Release R8 / ProGuard Rules
# =============================================================================

# Preserve line numbers and source file info for Firebase Crashlytics stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# -----------------------------------------------------------------------------
# Kotlinx Serialization
# -----------------------------------------------------------------------------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Keep `Companion` object fields of serializable classes (needed for serializer() lookup)
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep generated serializers and Companion.serializer() on @Serializable classes
-keep,includedescriptorclasses class com.markduenas.homesteader.**$$serializer { *; }
-keepclassmembers class com.markduenas.homesteader.** {
    *** Companion;
}
-keepclasseswithmembers class com.markduenas.homesteader.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable class * {
    static *** Companion;
}

# -----------------------------------------------------------------------------
# Voyager Navigation (Screens implement java.io.Serializable for Android Bundle state)
# -----------------------------------------------------------------------------
-keepnames class * implements cafe.adriel.voyager.core.screen.Screen
-keepclassmembers class * implements cafe.adriel.voyager.core.screen.Screen {
    private static final long serialVersionUID;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# -----------------------------------------------------------------------------
# WorkManager Workers (instantiated via reflection by WorkerFactory)
# -----------------------------------------------------------------------------
-keep class com.markduenas.homesteader.domain.notification.ReminderNotificationWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
