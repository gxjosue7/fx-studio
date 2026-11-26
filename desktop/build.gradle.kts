import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

val appVersion = "1.7.0"
val shared = "../app/src/main/java/com/fxstudio/app"

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The desktop app compiles the SAME controllers and screens as the phone app (DJ Mode, Library,
// Studio): only the platform pieces (audio files, MIDI, storage, window) live in this module.
sourceSets {
    main {
        kotlin {
            srcDir("src/main/kotlin")
            srcDir("../app/src/main/java")
            val sharedFiles = listOf(
                "NativeBridges.kt",
                "audio/TrackPcm.kt",
                "engine/**", "state/**", "midi/MidiParser.kt", "midi/MidiMapping.kt", "midi/MidiController.kt",
                "studio/StudioBridge.kt", "studio/NativeStudioBridge.kt", "studio/SoundPacks.kt", "studio/SoundLibrary.kt",
                "studio/SfxBanks.kt", "studio/RemixController.kt",
                "ui/DjScreen.kt", "ui/DjPanels.kt", "ui/DjCueMidiPanels.kt", "ui/DjSfxPanels.kt", "ui/DjLibraryScreen.kt",
                "ui/LibraryScreen.kt", "ui/StudioScreen.kt", "ui/components/**", "ui/theme/**",
            )
            include { el ->
                val p = el.file.invariantSeparatorsPath
                if (!p.contains("/app/src/main/java/")) true
                else el.isDirectory || sharedFiles.any { f ->
                    val rel = p.substringAfter("/app/src/main/java/com/fxstudio/app/")
                    if (f.endsWith("/**")) rel.startsWith(f.removeSuffix("**")) else rel == f
                }
            }
        }
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

tasks.test {
    useJUnit()
    // real native library (same DSP as the phone) on a silent null audio device
    val os = org.gradle.internal.os.OperatingSystem.current()
    val lib = if (os.isWindows) "resources/windows-x64/fxstudio.dll" else "resources/linux-x64/libfxstudio.so"
    systemProperty("fxstudio.library", file(lib).absolutePath)
    environment("FXSTUDIO_NULL_AUDIO", "1")
    systemProperty("java.awt.headless", "true")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL; showStandardStreams = false }
}

compose.desktop {
    application {
        mainClass = "com.fxstudio.app.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-Xss4m")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "FX Studio"
            packageVersion = appVersion
            description = "FX Studio — DJ, Biblioteca e Estúdio"
            vendor = "FX Studio"
            appResourcesRootDir.set(project.layout.projectDirectory.dir("resources"))
            modules("java.desktop", "jdk.unsupported")
            windows {
                menuGroup = "FX Studio"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "6b0f3c8e-2f7d-4f43-9d8a-5a6a0d1c7e21"
            }
        }
    }
}
