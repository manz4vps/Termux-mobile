plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ghRepo = (project.findProperty("ghRepo") as String?) ?: ""
val vCode = (project.findProperty("vCode") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.vsmobile"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vsmobile.app"
        minSdk = 26
        targetSdk = 34
        versionCode = vCode
        versionName = "b$vCode"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        buildConfigField("String", "GH_REPO", "\"$ghRepo\"")
    }

    buildFeatures { buildConfig = true }

    signingConfigs {
        create("rel") {
            storeFile = file("${rootDir}/release.keystore")
            storePassword = "android123"
            keyAlias = "vsmobile"
            keyPassword = "android123"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("rel")
            isMinifyEnabled = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true          // .so diekstrak ke nativeLibraryDir (bisa di-exec)
            keepDebugSymbols += "**/*.so"      // jangan strip proot
        }
    }

    androidResources { noCompress += listOf("xz", "gz") }

    lint { checkReleaseBuilds = false; abortOnError = false }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.apache.commons:commons-compress:1.26.2")
    implementation("org.tukaani:xz:1.9")
    implementation("com.github.termux.termux-app:terminal-view:v0.118.0")
    implementation("com.github.termux.termux-app:terminal-emulator:v0.118.0")
}
