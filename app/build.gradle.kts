plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.wolf.player"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wolf.player"
        minSdk = 24
        targetSdk = 34
        // رقم البناء من GitHub Actions — يستخدمه التحديث التلقائي
        // +100 عشان يتثبت فوق نسخ main القديمة (versionCode 21)
        val run = System.getenv("BUILD")?.toIntOrNull() ?: ((System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 3) + 100)
        versionCode = run
        versionName = "1.3.$run"
    }

    signingConfigs {
        create("wolf") {
            storeFile = file("wolf.keystore")
            storePassword = "wolf123"
            keyAlias = "wolf"
            keyPassword = "wolf123"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("wolf") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("wolf")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    // فك ترميز صوتيات AC3 / E-AC3 / DTS اللي ما يدعمها الجهاز
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.4.1+1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:4.12.0")
    implementation("io.coil-kt:coil:2.7.0")
}
