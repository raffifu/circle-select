/*
 * The on-device engine: text recognition (PP-OCRv4 through ONNX Runtime), the
 * MobileSAM cutout, model downloads and the selection rules.
 *
 * A plain JVM module, so everything here is unit-tested on a desktop JVM, including
 * runs of the real models in CI. ONNX Runtime is compile-only: the app ships
 * onnxruntime-android, which provides the same ai.onnxruntime classes.
 */
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(libs.onnxruntime.jvm)
    testImplementation(libs.onnxruntime.jvm)
    testImplementation(libs.junit)
}

tasks.test {
    // Folder for the real models. When set, the real-model tests download anything
    // missing into it (checking size and SHA-256) and run; without it they are skipped.
    systemProperty("models.dir", System.getenv("MODELS_DIR") ?: "")
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
