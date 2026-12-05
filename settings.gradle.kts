pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Revolutions"

// The monorepo layout (#20, #35): the Android client, the shared Kotlin core it and the
// server both run, and the server. The web app (web/) has its own package.json and isn't
// part of the Gradle build.
include(":app")
include(":core")
include(":server")
