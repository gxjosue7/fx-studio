package com.fxstudio.app.desktop

import com.fxstudio.app.AppGraph
import com.fxstudio.app.audio.DesktopFormats
import com.fxstudio.app.ui.UiActions
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser

private val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")

/** Windows dialogs and Explorer for the screens' actions. */
fun desktopActions(graph: AppGraph, owner: Frame) = UiActions(
    startSource = graph::startSource,
    stopEngine = graph::stopEngine,
    pickAudio = { cb -> chooseFiles(owner, "Escolher áudio", multiple = false).firstOrNull()?.let(cb) },
    pickAudioFiles = { cb -> chooseFiles(owner, "Adicionar faixas", multiple = true).takeIf { it.isNotEmpty() }?.let(cb) },
    pickFolder = { cb -> chooseFolder(owner)?.let(cb) },
    shareFile = { path -> reveal(File(path)) },
    saveToMusic = { path, msg -> reveal(File(path)); msg("Gravação na pasta Música › FX Studio › Gravações") },
)

private fun chooseFiles(owner: Frame, title: String, multiple: Boolean): List<File> {
    val d = FileDialog(owner, title, FileDialog.LOAD)
    d.isMultipleMode = multiple
    d.file = DesktopFormats.EXTENSIONS.joinToString(";") { "*.$it" }  // Windows filter
    d.setFilenameFilter { _, name -> DesktopFormats.EXTENSIONS.any { name.lowercase().endsWith(".$it") } }
    d.isVisible = true
    return d.files.orEmpty().filter { it.isFile }
}

private fun chooseFolder(owner: Frame): File? {
    val c = JFileChooser().apply {
        dialogTitle = "Adicionar pasta de músicas"
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        isAcceptAllFileFilterUsed = false
    }
    return if (c.showOpenDialog(owner) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
}

private fun reveal(f: File) {
    runCatching {
        if (windows) ProcessBuilder("explorer.exe", "/select,", f.absolutePath).start()
        else Desktop.getDesktop().open(f.parentFile ?: f)
    }
}
