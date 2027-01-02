import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

// 署名鍵はリポジトリに置かず、ルートの keystore.properties(gitignore済み)から読む。
val keystore = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "jp.nippo.unko"
    compileSdk = 36

    defaultConfig {
        applicationId = "jp.nippo.unko"
        minSdk = 29
        targetSdk = 36
        versionCode = 10
        versionName = "0.5.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (!keystore.isEmpty) create("release") {
            storeFile = file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // CIの動作確認用。配布には使わない。
            if (project.hasProperty("debugSign")) ndk.abiFilters += "x86_64"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName(if (project.hasProperty("debugSign")) "debug" else "release")
        }
    }

    // 実機はほぼすべて arm。x86_64 はエミュレーター用で、デバッグ版だけに含める。
    buildTypes.configureEach {
        ndk.abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        if (name == "debug") ndk.abiFilters += "x86_64"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")
    // OpenGL版(android-sdk-opengl)はエミュレーターでOpenFreeMapの地名が描かれないため、Vulkan版を使う。
    implementation("org.maplibre.gl:android-sdk-vulkan:13.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
