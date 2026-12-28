plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.syncdeck"
    compileSdk = 34

    buildFeatures { buildConfig = true }

    // Two apps from one code base: the phone app and the TV app (same look, different layout).
    flavorDimensions += "device"
    productFlavors {
        create("mobile") {
            dimension = "device"
            applicationId = "app.syncdeck"
            buildConfigField("boolean", "TV", "false")
        }
        create("tv") {
            dimension = "device"
            applicationId = "app.syncdeck.tv"
            buildConfigField("boolean", "TV", "true")
        }
    }

    defaultConfig {
        minSdk = 22
        targetSdk = 34
        versionCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("APP_VERSION") ?: "0.1.0"
    }

    // One fixed signing key for every release, so updates install over older versions.
    val ks = file("syncdeck.jks")
    if (ks.exists() && System.getenv("SYNCDECK_KS_PASS") != null) {
        signingConfigs {
            create("release") {
                storeFile = ks
                storePassword = System.getenv("SYNCDECK_KS_PASS") ?: ""
                keyAlias = "syncdeck"
                keyPassword = System.getenv("SYNCDECK_KS_PASS") ?: ""
            }
        }
    }

    // One small APK per processor type, plus one that fits all (older installs keep updating with it).
    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            if (System.getenv("EMULATOR_BUILD") != null) include("x86", "x86_64")
            isUniversalApk = true
        }
    }

    // no emulator processors in the all-in-one APK
    if (System.getenv("EMULATOR_BUILD") == null) packaging { jniLibs { excludes += setOf("lib/x86/**", "lib/x86_64/**") } }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ks.exists() && System.getenv("SYNCDECK_KS_PASS") != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkOnly += "NewApi"; error += "NewApi"; abortOnError = true; checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core:1.12.0") // FileProvider for in-app updates
    implementation("org.nanohttpd:nanohttpd:2.3.1") // tiny local web server (no cloud)
    implementation("org.videolan.android:libvlc-all:3.6.0") // plays almost every video/audio format with sound, subtitles and tracks
}
