import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from environment variables (see README.md).
// Without them, release builds are signed with the debug key so they still install.
// takeIf: an environment variable that is set but empty is not the same as unset, and file("")
// fails the whole build with "path may not be null or empty string" - which is what a CI job that
// exports the variable unconditionally ends up doing.
val keystorePath: String? = System.getenv("DDM_KEYSTORE")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.dedseec.ddm"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dedseec.ddm"
        minSdk = 28          // Android 9 (Pie)
        targetSdk = 36       // Android 16, current Play requirement
        versionCode = 9
        versionName = "3.7.0"

        // Phones and tablets only: 32-bit x86 (old emulators) added ~48 MB to the universal APK for nobody.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }

        buildConfigField("boolean", "ALLOW_YOUTUBE", "true")
        buildConfigField("boolean", "HAS_BUBBLE", "true")
        buildConfigField("boolean", "ENGINE_UPDATES", "true")

        // Start.io App ID: the ONE place to put it (portal.start.io > Apps). Used by the manifest and the code.
        // Until it is replaced, debug builds show Start.io test ads and release builds show nothing.
        val startIoAppId = "211727427"
        manifestPlaceholders["startIoAppId"] = startIoAppId
        buildConfigField("String", "START_IO_APP_ID", "\"$startIoAppId\"")
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("DDM_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("DDM_KEY_ALIAS")
                keyPassword = System.getenv("DDM_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8: strips unused code and shrinks the APK. Keep rules live in proguard-rules.pro -
            // the engine, libtorrent and Media3 all reach for classes by name at runtime.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release")
            else signingConfigs.getByName("debug")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        // Required by the video engine (it unpacks Python and FFmpeg at runtime).
        jniLibs { useLegacyPackaging = true }
        // Compress the app's code inside the APK: about 5 MB smaller to download, for a little more space
        // once installed.
        dex { useLegacyPackaging = true }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
            )
            pickFirsts += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
        }
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

val youtubedl = "0.18.1"
val lt4j = "2.1.0-34"

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.0")
    // Page video finder: autoplay script in every frame of a page
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Ads: Start.io. Only ads/StartIoNetwork.kt touches it; everything else goes through the AdNetwork
    // interface, so swapping networks is one new file and one line in DdmApp.
    implementation("com.startapp:inapp-sdk:5.3.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-video:2.7.0")

    // Video / reel engine (yt-dlp + FFmpeg for Android)
    implementation("io.github.junkfood02.youtubedl-android:library:$youtubedl")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:$youtubedl")

    // Torrent engine (libtorrent)
    implementation("org.libtorrent4j:libtorrent4j:$lt4j")
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:$lt4j")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:$lt4j")
    implementation("org.libtorrent4j:libtorrent4j-android-x86_64:$lt4j")

    // Video compression (hardware encoders)
    implementation("androidx.media3:media3-transformer:1.5.1")
    implementation("androidx.media3:media3-effect:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")

    // Built-in player (plays files and streams links, uses DDM's proxy / Tor)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.1")

    // Private vault lock (fingerprint / face / screen lock)
    implementation("androidx.biometric:biometric:1.1.0")

    // QR code scanner
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")

    // ZIP / 7z / TAR archives
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("org.tukaani:xz:1.10")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
