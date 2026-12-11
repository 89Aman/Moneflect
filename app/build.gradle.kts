import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
    alias(libs.plugins.sentry.android)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}
val releaseStoreFileName = localProperties.getProperty("MONEFLECT_RELEASE_STORE_FILE")
val releaseStoreFile = releaseStoreFileName?.let { project.file(it) }?.takeIf { it.exists() }
val releaseStorePassword = localProperties.getProperty("MONEFLECT_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = localProperties.getProperty("MONEFLECT_RELEASE_KEY_ALIAS")
val releaseKeyPassword = localProperties.getProperty("MONEFLECT_RELEASE_KEY_PASSWORD")
val sentryDsn = providers.environmentVariable("SENTRY_DSN").orNull
    ?: localProperties.getProperty("SENTRY_DSN").orEmpty()
val sentryAuthToken = providers.environmentVariable("SENTRY_AUTH_TOKEN").orNull
    ?: localProperties.getProperty("SENTRY_AUTH_TOKEN")

android {
    namespace = "com.moneflect.app"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.moneflect.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "0.2.4"

        buildConfigField("String", "SENTRY_DSN", "\"$sentryDsn\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (
            releaseStoreFile != null &&
            !releaseStorePassword.isNullOrBlank() &&
            !releaseKeyAlias.isNullOrBlank() &&
            !releaseKeyPassword.isNullOrBlank()
        ) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
                "../hardening/proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

sentry {
    org.set("novetra-labs")
    projectName.set("moneflect-p2")
    authToken.set(sentryAuthToken)
    ignoredBuildTypes.set(setOf("debug"))
    includeProguardMapping.set(true)
    autoUploadProguardMapping.set(true)
    includeSourceContext.set(true)
    additionalSourceDirsForSourceContext.set(
        setOf(
            "../core/backup-crypto/src/main/kotlin",
            "../feature/backup-cloud/src/main/kotlin",
            "../feature/ota-update/src/main/kotlin",
            "../feature/settings-backup/src/main/kotlin",
            "../part2/contracts/src/main/kotlin",
            "../part2/reconciliation/src/main/kotlin",
            "../part2/connectors/src/main/kotlin",
            "../part2/local-ai/src/main/kotlin",
        ),
    )
    autoInstallation {
        enabled.set(false)
    }
}

dependencies {
    implementation(project(":part2:contracts"))
    implementation(project(":part2:reconciliation"))
    implementation(project(":part2:connectors"))
    implementation(project(":part2:local-ai"))
    implementation(project(":core:backup-crypto"))
    implementation(project(":feature:backup-cloud"))
    implementation(project(":feature:ota-update"))
    implementation(project(":feature:settings-backup"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.androidx.navigation.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.sqlcipher.android)
    implementation(libs.androidx.sqlite.ktx)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.crashlytics)
    implementation(libs.sentry.android)
    debugImplementation(libs.firebase.appcheck.debug)
    releaseImplementation(libs.firebase.appcheck.playintegrity)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.room.testing)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
