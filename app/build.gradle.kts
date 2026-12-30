import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val tgApiId: Int = System.getenv("TG_API_ID")?.trim()?.toIntOrNull() ?: 0
val tgApiHash: String = System.getenv("TG_API_HASH")?.trim() ?: ""
val tgChannel: String = (System.getenv("TG_CHANNEL")?.trim() ?: "").removePrefix("@")
val tgAdminUserId: Long = System.getenv("TG_ADMIN_USER_ID")?.trim()?.toLongOrNull() ?: 0L
val tgConfigChannelId: Long = System.getenv("TG_CONFIG_CHANNEL_ID")?.trim()?.toLongOrNull() ?: 0L
val tgConfigChannelUsername: String = (System.getenv("TG_CONFIG_CHANNEL_USERNAME")?.trim() ?: "").removePrefix("https://t.me/").removePrefix("@")

// New release signing key (replaces the old one that was committed to the repo). Needed only for
// the "release" build type below; a local debug build with none of these secrets set still works,
// it just will not match RELEASE_CERT_SHA256, which only disables the self-check, not the build.
val releaseKeystoreBase64: String = System.getenv("RELEASE_KEYSTORE_BASE64")?.trim() ?: ""
val releaseKeystorePassword: String = System.getenv("RELEASE_KEYSTORE_PASSWORD")?.trim() ?: ""
val releaseKeyAlias: String = System.getenv("RELEASE_KEY_ALIAS")?.trim() ?: ""
val releaseKeyPassword: String = System.getenv("RELEASE_KEY_PASSWORD")?.trim() ?: ""
val releaseCertSha256: String = System.getenv("RELEASE_CERT_SHA256")?.trim() ?: ""
val releaseKeystoreFile: File? = if (releaseKeystoreBase64.isNotEmpty()) {
    File(layout.buildDirectory.get().asFile, "release.keystore").apply {
        parentFile?.mkdirs()
        writeBytes(Base64.getDecoder().decode(releaseKeystoreBase64))
    }
} else null

android {
    namespace = "com.tgmedia.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.tgmedia.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 10
        versionName = "0.10.0"

        buildConfigField("int", "TG_API_ID", tgApiId.toString())
        buildConfigField("String", "TG_API_HASH", "\"" + tgApiHash + "\"")
        buildConfigField("String", "TG_CHANNEL", "\"" + tgChannel + "\"")
        buildConfigField("long", "TG_ADMIN_USER_ID", tgAdminUserId.toString() + "L")
        buildConfigField("long", "TG_CONFIG_CHANNEL_ID", tgConfigChannelId.toString() + "L")
        buildConfigField("String", "TG_CONFIG_CHANNEL_USERNAME", "\"" + tgConfigChannelUsername + "\"")
        buildConfigField("String", "RELEASE_CERT_SHA256", "\"" + releaseCertSha256 + "\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    flavorDimensions += "role"
    productFlavors {
        create("standard") {
            dimension = "role"
            resValue("string", "app_name", "TG Media")
        }
        create("admin") {
            dimension = "role"
            applicationIdSuffix = ".admin"
            resValue("string", "app_name", "TG Media Admin")
        }
    }

    signingConfigs {
        create("stableDebug") {
            storeFile = file("../keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Only configured when the GitHub Actions secrets are present (see build.yml).
        if (releaseKeystoreFile != null) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    lint {
        checkReleaseBuilds = false
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("stableDebug")
        }
        release {
            // R8 removes unused code; resource shrinking removes unused resources.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // The new private key. In GitHub Actions a missing key stops the build instead of
            // silently using the old public one.
            signingConfig = signingConfigs.findByName("release")
                ?: if (System.getenv("GITHUB_ACTIONS") == "true") {
                    error("RELEASE_KEYSTORE_BASE64 is missing")
                } else {
                    signingConfigs.getByName("stableDebug")
                }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-extractor:1.5.1")

    // Phase 2: stable storage for the download list (replaces the SharedPreferences/JSON list)
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
