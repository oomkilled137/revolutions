import java.util.Properties

// AGP 9 compiles Kotlin itself, so org.jetbrains.kotlin.android is no longer applied.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

/** Commits in HEAD's history (CI checks out the full history for this); 1 if git isn't available. */
val buildNumber: Int = runCatching {
    providers.exec { commandLine("git", "rev-list", "--count", "HEAD") }.standardOutput.asText.get().trim().toInt()
}.getOrDefault(1)

android {
    namespace = "dev.revolutions"
    // Compose 1.13 needs the 37.1+ minor SDK.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.revolutions"
        minSdk = 26
        targetSdk = 37
        // The commit count numbers every build, so each one is newer than the last: Android
        // only installs an update with a higher versionCode, and Obtainium compares the release
        // tag (v0.1.<count>, made by CI from the same count) with versionName. Branch
        // prereleases add "-<branch>" (REVOLUTIONS_VERSION_SUFFIX, set by CI) so the name
        // matches their tag too.
        versionCode = buildNumber
        versionName = "0.1.$buildNumber" + providers.environmentVariable("REVOLUTIONS_VERSION_SUFFIX").getOrElse("")
        buildConfigField("String", "YOUTUBE_API_KEY", "\"${localProps.getProperty("YOUTUBE_API_KEY", "")}\"")
    }

    // One signing key for every build, so APKs from CI and from any machine update each other
    // and match the SHA-1 the YouTube API key is restricted to. Locally that's the default
    // debug keystore (~/.android/debug.keystore). CI decodes the same file from a secret and
    // points REVOLUTIONS_KEYSTORE at it. Never commit the keystore.
    val sharedKeystore = providers.environmentVariable("REVOLUTIONS_KEYSTORE").orNull
    signingConfigs {
        if (sharedKeystore != null) {
            create("shared") {
                storeFile = file(sharedKeystore)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }
    val signing = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")

    buildTypes {
        debug {
            signingConfig = signing
        }
        release {
            isMinifyEnabled = false
            signingConfig = signing // personal sideload build
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

dependencies {
    // Classifier, TrickNamer, Elements, ChapterParser: shared with the server (#23).
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.activity.compose)
    implementation(libs.navigation.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // 13.x sends the app package as the embed origin (fixes YouTube errors 152/153 in WebViews).
    implementation(libs.youtube.player)
    implementation(libs.webkit) // YouTubeOverlayHack

    testImplementation(libs.junit)
}
