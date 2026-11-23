package com.fxstudio.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.fxstudio.app.AppGraph
import com.fxstudio.app.ui.theme.Fx

/**
 * The library outside the DJ Mode: the same panel, the same data (one controller, one file).
 * Tracks can be organised here; A / B or a swipe to the right put one on a deck that is not playing,
 * ready when the DJ Mode opens.
 */
@Composable
fun LibraryScreen(graph: AppGraph, actions: UiActions) {
    val dj = graph.dj
    val loads by dj.loads.collectAsState()
    Box(Modifier.fillMaxSize().background(Fx.Bg).testTag("library_screen")) {
        DjLibraryPanel(dj, actions, loads, onClose = null, onLoad = { d, id ->
            val name = if (d == 0) "A" else "B"
            val title = dj.entry(id)?.title.orEmpty()
            if (dj.load(d, id)) dj.showMessage("“$title” no deck $name") else dj.showMessage("O deck $name está tocando: pare-o no DJ Mode para trocar")
        })
    }
}
