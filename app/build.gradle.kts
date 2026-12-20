plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val empireBeta = providers.gradleProperty("empireBeta").orNull == "true"

android {
    namespace = "app.sideline.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = if (empireBeta) "app.sideline.tv.beta" else "app.sideline.tv"
        buildConfigField("boolean", "EMPIRE_BETA", empireBeta.toString())
        manifestPlaceholders["launcherName"] = if (empireBeta) "Empire TV Beta" else "@string/app_name"
        manifestPlaceholders["launcherIcon"] = if (empireBeta) "@drawable/empire_beta" else "@drawable/ic_launcher"
        manifestPlaceholders["launcherBanner"] = if (empireBeta) "@drawable/empire_beta_banner" else "@drawable/banner"
        minSdk = 22
        targetSdk = 34
        // CI passes the run number so every build installs as an update.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        create("sideline") {
            // Fixed key so new builds install over old ones without losing your settings.
            storeFile = file("sideline.keystore")
            storePassword = "sideline123"
            keyAlias = "sideline"
            keyPassword = "sideline123"
        }
    }

    buildTypes {
        release {
            // R8: shrinks and optimises the app (and the Compose/Media3 libraries) for noticeably smoother UI.
            if (empireBeta) versionNameSuffix = "-beta"
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (!empireBeta) signingConfig = signingConfigs.getByName("sideline")
        }
        debug {
            signingConfig = signingConfigs.getByName(if (empireBeta) "debug" else "sideline")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.13.1")

    val media3 = "1.4.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // Secure DNS lookups for TMDB, which some internet providers (e.g. in India) block at the DNS level.
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    // QR codes (backup page address) — ZXing's core encoder only, no camera code.
    implementation("com.google.zxing:core:3.5.3")
    // Lets Android pre-compile the UI libraries' hot code at install time (they ship baseline profiles).
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")
}
