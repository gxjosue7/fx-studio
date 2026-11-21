package com.fxstudio.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fxstudio.app.AppGraph
import com.fxstudio.app.engine.FxCategory
import com.fxstudio.app.state.Preset
import com.fxstudio.app.ui.components.GlowButton
import com.fxstudio.app.ui.components.Panel
import com.fxstudio.app.ui.components.SectionLabel
import com.fxstudio.app.ui.components.StatusChip
import com.fxstudio.app.ui.theme.Fx

@Composable
fun PresetsScreen(graph: AppGraph) {
    val repo = graph.presets
    var presets by remember { mutableStateOf(repo.list()) }
    var naming by remember { mutableStateOf<Pair<String, String>?>(null) }  // (presetId or "", initial name)
    var confirmDelete by remember { mutableStateOf<Preset?>(null) }
    var applied by remember { mutableStateOf<String?>(null) }
    val haptics = LocalHaptics.current

    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("PRESETS", style = MaterialTheme.typography.titleLarge, color = Fx.Text)
            Text("Um preset liga vários efeitos de uma vez, com seus parâmetros e a ordem da cadeia. Armazenados localmente.",
                color = Fx.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlowButton("Salvar estado atual", false, Fx.Green, Modifier.weight(1f), Icons.Rounded.Save) {
                    naming = "" to repo.uniqueName("Meu preset")
                }
                GlowButton("Restaurar padrões", false, Fx.Amber, Modifier.weight(1f), Icons.Rounded.RestartAlt) {
                    presets = repo.restoreDefaults()
                }
            }
            SectionLabel("${presets.size} presets")
        }
        items(presets, key = { it.id }) { p ->
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (applied == p.id) Fx.Cyan else Fx.Text)
                            Text(if (p.builtIn) "Fábrica" else "Usuário", color = Fx.TextFaint, style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { naming = p.id to p.name }) { Icon(Icons.Rounded.Edit, "Renomear", tint = Fx.TextDim) }
                        IconButton(onClick = { presets = repo.duplicate(p.id) }) { Icon(Icons.Rounded.ContentCopy, "Duplicar", tint = Fx.TextDim) }
                        IconButton(onClick = { confirmDelete = p }) { Icon(Icons.Rounded.Delete, "Excluir", tint = Fx.TextDim) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        p.effects.take(4).forEach { e ->
                            val d = graph.controller.def(e.id)
                            if (d != null) StatusChip(d.name, Fx.category(FxCategory.of(d.category)))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GlowButton(if (applied == p.id) "APLICADO" else "APLICAR", applied == p.id, Fx.Cyan, Modifier.fillMaxWidth(), Icons.Rounded.PlayArrow) {
                        graph.controller.applyPreset(p); applied = p.id; haptics.strong()
                    }
                }
            }
        }
        item { Spacer(Modifier.width(1.dp).height(24.dp)) }
    }

    naming?.let { (id, initial) ->
        var text by remember(id) { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(if (id.isEmpty()) "Salvar preset" else "Renomear preset") },
            text = { OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text("Nome") }) },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) {
                        presets = if (id.isEmpty()) {
                            val snap = graph.controller.snapshot(text.trim(), repo.newId(), System.currentTimeMillis())
                            repo.save(snap)
                        } else repo.rename(id, text)
                    }
                    naming = null
                }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancelar") } },
        )
    }
    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Excluir \"${p.name}\"?") },
            text = { Text(if (p.builtIn) "Presets de fábrica podem ser recriados com \"Restaurar padrões\"." else "Esta ação não pode ser desfeita.") },
            confirmButton = { TextButton(onClick = { presets = repo.delete(p.id); confirmDelete = null }) { Text("Excluir") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } },
        )
    }
}
