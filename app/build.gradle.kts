plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

/** Commits on the branch, so every newer build has a higher version and installs as an update. */
val commitCount: Int = runCatching {
    val p = ProcessBuilder("git", "rev-list", "--count", "HEAD").directory(rootDir).redirectErrorStream(true).start()
    p.inputStream.bufferedReader().readText().trim().toInt().also { p.waitFor() }
}.getOrDefault(1)

android {
    namespace = "app.circleselect"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.circleselect"
        minSdk = 30
        targetSdk = 36
        versionCode = commitCount
        versionName = "0.1.$commitCount"
        // ONNX Runtime ships these ABIs; phones are arm64.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    signingConfigs {
        // One test key kept in the repo, so every build (CI, nix run .#apk, your
        // machine) has the same signature and installs over the last one. Replace
        // it with a private key before publishing anywhere.
        create("test") {
            storeFile = file("signing/test.keystore")
            storePassword = "circleselect"
            keyAlias = "circleselect"
            keyPassword = "circleselect"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("test")
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("test")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = false } }
    lint {
        abortOnError = true
        checkReleaseBuilds = false
        warningsAsErrors = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.onnxruntime.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
}
