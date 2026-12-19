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

/** A build setting from local.properties, else the environment (CI); "" when neither has it. */
fun setting(name: String): String = localProps.getProperty(name) ?: providers.environmentVariable(name).getOrElse("")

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
        // The client build's server and Google sign-in (#26). Not in the repository: from
        // local.properties, or in CI from the repository's variables. The web client ID is the
        // ID token's audience; the Android client (package + signing SHA-1) only has to exist.
        buildConfigField("String", "SERVER_URL", "\"${setting("REVOLUTIONS_SERVER_URL")}\"")
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${setting("GOOGLE_WEB_CLIENT_ID")}\"")
        // Local development only: a build without SERVER_URL talks to YouTube itself with this
        // key from local.properties. CI and releases always set SERVER_URL, so it stays empty there.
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

    // Sign in with Google for the client build (#26).
    implementation(libs.credentials)
    implementation(libs.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.play.services.base) // GoogleApiAvailability: why Play services is unusable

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
