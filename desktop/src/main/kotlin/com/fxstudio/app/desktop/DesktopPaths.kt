package com.fxstudio.app.desktop

import java.io.File

/** Where the desktop app keeps its files (Windows: %APPDATA%, %LOCALAPPDATA%, Music). */
class DesktopPaths(val data: File, val cache: File, val recordings: File) {
    init { listOf(data, cache, recordings).forEach { it.mkdirs() } }

    companion object {
        fun default(): DesktopPaths {
            val home = File(System.getProperty("user.home"))
            val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
            val roaming = System.getenv("APPDATA")?.let(::File)?.takeIf { windows } ?: File(home, ".fxstudio")
            val local = System.getenv("LOCALAPPDATA")?.let(::File)?.takeIf { windows } ?: File(home, ".fxstudio")
            val music = File(home, "Music").takeIf { it.isDirectory } ?: home
            return DesktopPaths(
                data = File(roaming, if (windows) "FX Studio" else "data"),
                cache = File(local, if (windows) "FX Studio\\cache" else "cache"),
                recordings = File(music, "FX Studio" + File.separator + "Gravações"),
            )
        }
    }
}
