# ==============================================================================
# Moneflect Release Hardening — R8 / ProGuard Rules (Part 3)
# ==============================================================================

# Preserve stack trace line numbers for Crashlytics without leaking source paths
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,*Annotation*,EnclosingMethod,InnerClasses

# ------------------------------------------------------------------------------
# 1. Release Log Stripping (Privacy Hardening)
# ------------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# ------------------------------------------------------------------------------
# 2. Room Database & Migrations
# ------------------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class * extends androidx.room.migration.Migration { *; }
-keep class * extends androidx.room.migration.AutoMigrationSpec { *; }
-keep class * implements androidx.room.migration.AutoMigrationSpec { *; }
-dontwarn androidx.room.paging.**

# ------------------------------------------------------------------------------
# 3. SQLCipher (Native JNI Bridges & Cursor Windows)
# ------------------------------------------------------------------------------
-keep class net.zetetic.** { *; }
-keep class net.sqlcipher.** { *; }
-keep class net.sqlcipher.database.** { *; }
-keepclasseswithmembernames class net.zetetic.** {
    native <methods>;
}
-keepclasseswithmembernames class net.sqlcipher.** {
    native <methods>;
}
-dontwarn net.zetetic.**
-dontwarn net.sqlcipher.**

# ------------------------------------------------------------------------------
# 4. Google OAuth / Credential Manager / Google Identity
# ------------------------------------------------------------------------------
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.api.client.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn androidx.credentials.**

# ------------------------------------------------------------------------------
# 5. Firebase SDKs (Auth, Firestore, Cloud Storage, App Check, Crashlytics)
# ------------------------------------------------------------------------------
-keep class com.google.firebase.auth.** { *; }
-keep class com.google.firebase.firestore.** { *; }
-keep class com.google.firebase.storage.** { *; }
-keep class com.google.firebase.appcheck.** { *; }
-dontwarn com.google.firebase.appcheck.debug.**
-keep class com.google.firebase.crashlytics.** { *; }
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Keep Firestore / Backup manifest & metadata DTOs
-keep class com.moneflect.backup.cloud.BackupManifest { *; }
-keep class com.moneflect.backup.cloud.**Manifest* { *; }
-keep class com.moneflect.backup.cloud.**Config* { *; }
-keep class com.moneflect.backup.crypto.**Metadata* { *; }
-keep class com.moneflect.backup.crypto.**Params* { *; }
-keep class com.moneflect.backup.crypto.**Envelope* { *; }
-keep class com.moneflect.backup.crypto.**Artifact* { *; }

# Keep WorkManager Workers instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.moneflect.backup.cloud.**Worker { *; }
-keep class com.moneflect.ota.**Worker { *; }
-keep class com.moneflect.ota.OtaReleaseManifest { *; }
-keep class com.moneflect.ota.**Manifest* { *; }

# ------------------------------------------------------------------------------
# 6. LiteRT-LM / TensorFlow Lite / MediaPipe On-Device Inference
# ------------------------------------------------------------------------------
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class org.tensorflow.lite.** { *; }
-keepclasseswithmembernames class com.google.ai.edge.litertlm.** {
    native <methods>;
}
-keepclasseswithmembernames class com.google.mediapipe.** {
    native <methods>;
}
-keepclasseswithmembernames class org.tensorflow.lite.** {
    native <methods>;
}
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.mediapipe.**
-dontwarn org.tensorflow.lite.**

# ------------------------------------------------------------------------------
# 7. Kotlinx Serialization
# ------------------------------------------------------------------------------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.moneflect.**$$serializer { *; }
-keepclassmembers class com.moneflect.** {
    *** Companion;
}
-keepclasseswithmembers class com.moneflect.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ------------------------------------------------------------------------------
# 8. Argon2id, Ed25519 & BouncyCastle Cryptography
# ------------------------------------------------------------------------------
-keep class org.bouncycastle.crypto.generators.Argon2BytesGenerator { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters { *; }
-keep class org.bouncycastle.crypto.params.Argon2Parameters$Builder { *; }
-keep class org.bouncycastle.crypto.digests.Blake2bDigest { *; }
-keep class org.bouncycastle.crypto.signers.Ed25519Signer { *; }
-keep class org.bouncycastle.crypto.params.Ed25519PublicKeyParameters { *; }
-keep class org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters { *; }
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
