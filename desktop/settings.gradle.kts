// FX Studio for Windows (desktop). Separate Gradle build so the Android build is not affected:
//   ./gradlew -p desktop run            (development, needs the native library: see desktop/README.md)
//   ./gradlew -p desktop packageMsi     (Windows installer, on Windows)
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google()
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}
rootProject.name = "FXStudioDesktop"
