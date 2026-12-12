plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.verticaldl.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.verticaldl.app"
        minSdk = 29          // Android 10+
        targetSdk = 34
        versionCode = 16
        versionName = "1.6.0"

        // Celulares atuais (64 e 32 bits). Deixa o APK bem menor.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    flavorDimensions += "install"
    productFlavors {
        create("normal") {
            dimension = "install"
            resValue("string", "app_name", "VerticalDL")
        }
        create("secondcopy") {
            dimension = "install"
            applicationIdSuffix = ".second"
            versionNameSuffix = "-2"
            resValue("string", "app_name", "VerticalDL 2")
        }
    }

    buildTypes {
        debug {
            externalNativeBuild {
                cmake { arguments += "-DCMAKE_BUILD_TYPE=Release" }
            }
        }
        release { isMinifyEnabled = false }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Obrigatório para o yt-dlp/ffmpeg rodarem (extrai as libs nativas)
    packaging {
        jniLibs { useLegacyPackaging = true }
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Exportação acelerada com MediaCodec/Media3; outros recursos mantêm FFmpeg como fallback.
    implementation("androidx.media3:media3-transformer:1.4.1")
    implementation("androidx.media3:media3-effect:1.4.1")

    // yt-dlp + ffmpeg empacotados para Android
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
