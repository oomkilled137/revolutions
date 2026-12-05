import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared Kotlin that the Android app and the server both run (#23): plain JVM, no Android
// dependencies, so it builds and tests without the Android SDK. Compiled for Java 17, the
// app's target, so the same classes run on the phone and on the server.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.serialization.json)
}
