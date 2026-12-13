package com.fatix.draw.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fatix.drawing.DrawingView
import com.fatix.drawing.LayerInfo
import com.fatix.layer.LayerBlend

@Composable
fun LayerPanel(
    modifier: Modifier,
    layers: List<LayerInfo>,
    activeId: Int,
    editMask: Boolean,
    view: DrawingView?,
    onImport: () -> Unit,
    onRename: (LayerInfo) -> Unit
) {
    val active = layers.firstOrNull { it.id == activeId }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
    ) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("Layers (${layers.count { !it.isGroup }})", style = MaterialTheme.typography.titleSmall)
            layers.forEach { info ->
                val bg = if (info.id == activeId) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                Row(
                    Modifier.fillMaxWidth().background(bg, RoundedCornerShape(8.dp))
                        .clickable { view?.selectLayer(info.id) }
                        .padding(start = (info.depth * 20).dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (info.visible) "●" else "○",
                        Modifier.clickable { view?.setVisible(info.id, !info.visible) }.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                    if (info.isGroup) Text(
                        if (info.expanded) "▾" else "▸",
                        Modifier.clickable { view?.toggleExpanded(info.id) }.padding(end = 8.dp)
                    )
                    Text(info.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (info.isAnimated) Text("\u25B6 ", style = MaterialTheme.typography.labelMedium)
                    if (info.alphaLock) Text("α ", style = MaterialTheme.typography.labelMedium)
                    if (info.clipped) Text("C ", style = MaterialTheme.typography.labelMedium)
                    if (info.hasMask) Text("M ", style = MaterialTheme.typography.labelMedium)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ToolButton("+ Layer") { view?.addLayer() }
                ToolButton("Duplicate") { view?.duplicateLayer() }
                ToolButton("Delete") { view?.deleteLayer() }
                ToolButton("Up") { view?.moveLayer(true) }
                ToolButton("Down") { view?.moveLayer(false) }
                ToolButton("Merge down") { view?.mergeDown() }
                ToolButton("Flatten") { view?.flatten() }
                ToolButton("Import") { onImport() }
            }
            if (active != null) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    ToolButton("Rename") { onRename(active) }
                    ToolButton("Group") { view?.groupLayer() }
                    ToolButton("Ungroup") { view?.ungroupLayer() }
                    ToolButton("Alpha lock", selected = active.alphaLock) { view?.setAlphaLock(active.id, !active.alphaLock) }
                    ToolButton("Clip", selected = active.clipped) { view?.setClipped(active.id, !active.clipped) }
                    if (active.hasMask) ToolButton("Remove mask") { view?.removeMask(active.id) }
                    else ToolButton("Add mask") { view?.addMask(active.id) }
                    ToolButton("Edit mask", selected = editMask) { view?.setEditMask(!editMask) }
                }
                if (editMask) Text(
                    "Mask editing: brush reveals, eraser hides.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp)
                )
                var op by remember(active.id, active.opacity) { mutableFloatStateOf(active.opacity) }
                Text("Opacity ${(op * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp))
                Slider(
                    value = op,
                    onValueChange = { op = it; view?.previewOpacity(active.id, it) },
                    onValueChangeFinished = { view?.commitOpacity(active.id) }
                )
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { menu = true }) { Text("Blend: ${active.blend.label} ▾") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        LayerBlend.values().forEach { b ->
                            DropdownMenuItem(text = { Text(b.label) }, onClick = { view?.setBlend(active.id, b); menu = false })
                        }
                    }
                }
            }
        }
    }
}
