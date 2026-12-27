plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.panzane.iptv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.panzane.iptv"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "1.0.0"

        // Also kept outside the repo. Without it, the app asks for a key in its settings.
        val tmdbKey = providers.gradleProperty("IPTVPLAYER_TMDB_KEY").getOrElse("")
        buildConfigField("String", "TMDB_KEY", "\"$tmdbKey\"")
    }

    // Release signing credentials live outside the repo, in ~/.gradle/gradle.properties
    // (or as ORG_GRADLE_PROJECT_* env vars). Without them, release builds are unsigned.
    val releaseKeystore = providers.gradleProperty("IPTVPLAYER_KEYSTORE").orNull
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.gradleProperty("IPTVPLAYER_KEYSTORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("IPTVPLAYER_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("IPTVPLAYER_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    testOptions {
        unitTests.isReturnDefaultValues = true // android.util.Log in unit tests
    }
}

base {
    archivesName = "iptv-player-${android.defaultConfig.versionName}"
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.okhttp)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg) // GPL-3.0
    implementation(libs.coil.compose)
    implementation(libs.cast.framework)
    implementation(libs.androidx.mediarouter)

    testImplementation(libs.junit)
    testImplementation(libs.org.json) // android.jar only has stubs of it
}
