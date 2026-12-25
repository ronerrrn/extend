plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.extend.android"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.extend.android"
        minSdk = 26
        targetSdk = 37
        versionCode = 301
        versionName = "0.3.1"
    }

    // Keep an all-in-one APK for sideloading, plus smaller single-ABI builds.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    val keystorePath = System.getenv("EXTEND_KEYSTORE_PATH")
    val useDebugSigningForRelease = providers.gradleProperty("extend.useDebugSigning")
        .map { it.equals("true", ignoreCase = true) }
        .getOrElse(false)

    signingConfigs {
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("EXTEND_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("EXTEND_KEY_ALIAS")
                keyPassword = System.getenv("EXTEND_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            when {
                !keystorePath.isNullOrBlank() -> signingConfig = signingConfigs.getByName("release")
                useDebugSigningForRelease -> signingConfig = signingConfigs.getByName("debug")
            }
        }
        // Install beside a published app without its signing key or data.
        create("local") {
            initWith(getByName("release"))
            applicationIdSuffix = ".local"
            matchingFallbacks += "release"
            signingConfig = signingConfigs.getByName("debug")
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
        // AGP's universal split otherwise also includes unsupported 32-bit x86.
        jniLibs.excludes += "lib/x86/**"
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
            )
        }
    }
}

dependencies {
    implementation(project(":core:protocol"))
    implementation(project(":core:diagnostics"))
    implementation(project(":core:storage"))
    implementation(project(":feature:webrtc"))
    implementation(project(":feature:qr"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)

    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
