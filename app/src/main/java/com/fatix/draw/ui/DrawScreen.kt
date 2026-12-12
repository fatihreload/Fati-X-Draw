package com.fatix.draw.ui

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fatix.brush.BrushPresets
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.brush.SymmetryMode
import com.fatix.drawing.DrawingView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

@Composable
fun DrawScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val wide = LocalConfiguration.current.screenWidthDp >= 720

    var drawingView by remember { mutableStateOf<DrawingView?>(null) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    val settings = remember {
        mutableStateMapOf<BrushType, BrushSettings>().apply {
            BrushType.values().forEach { put(it, BrushPresets.default(it)) }
        }
    }
    var activeType by remember { mutableStateOf(BrushType.PENCIL) }
    var color by remember { mutableIntStateOf(0xFF1B1B1F.toInt()) }
    var symmetry by remember { mutableStateOf(SymmetryMode.NONE) }
    var grid by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(true) }
    var showColor by remember { mutableStateOf(false) }

    val current = settings.getValue(activeType)
    val active = current.copy(color = color)

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bmp: Bitmap? = if (uri != null) drawingView?.exportBitmap() else null
        if (uri != null && bmp != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
                    }.getOrDefault(false)
                }
                bmp.recycle()
                Toast.makeText(context, if (ok) "Saved PNG" else "Export failed", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolButton("Undo", enabled = canUndo) { drawingView?.undo() }
            ToolButton("Redo", enabled = canRedo) { drawingView?.redo() }
            ToolButton("Grid", selected = grid) { grid = !grid }
            ToolButton("Sym: " + when (symmetry) {
                SymmetryMode.NONE -> "Off"
                SymmetryMode.VERTICAL -> "Vertical"
                SymmetryMode.HORIZONTAL -> "Horizontal"
                SymmetryMode.QUAD -> "Quad"
            }, selected = symmetry != SymmetryMode.NONE) {
                symmetry = SymmetryMode.values()[(symmetry.ordinal + 1) % SymmetryMode.values().size]
            }
            ToolButton("Fit") { drawingView?.resetView() }
            ToolButton("Clear") { drawingView?.clearCanvas() }
            ToolButton("Export") { exporter.launch("fatix-draw.png") }
            ToolButton("Panel", selected = panelOpen) { panelOpen = !panelOpen }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    DrawingView(ctx).also { dv ->
                        dv.onHistoryChanged = { u, r -> canUndo = u; canRedo = r }
                    }
                },
                update = { dv ->
                    if (drawingView !== dv) drawingView = dv
                    dv.brush = active
                    dv.symmetry = symmetry
                    dv.showGrid = grid
                    dv.workspaceColor = if (dark) 0xFF1A1426.toInt() else 0xFFE5E1EE.toInt()
                }
            )
            if (panelOpen) {
                BrushPanel(
                    modifier = (if (wide) Modifier.align(Alignment.BottomStart).width(440.dp)
                    else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).padding(8.dp),
                    activeType = activeType,
                    current = current,
                    color = color,
                    onType = { activeType = it },
                    onChange = { settings[activeType] = it },
                    onPickColor = { showColor = true }
                )
            }
        }
    }

    if (showColor) {
        ColorDialog(initial = color, onDismiss = { showColor = false }, onPick = { color = it; showColor = false })
    }
}

@Composable
private fun ToolButton(label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val pad = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    if (selected) FilledTonalButton(onClick = onClick, enabled = enabled, contentPadding = pad) { Text(label) }
    else TextButton(onClick = onClick, enabled = enabled, contentPadding = pad) { Text(label) }
}

@Composable
private fun BrushPanel(
    modifier: Modifier,
    activeType: BrushType,
    current: BrushSettings,
    color: Int,
    onType: (BrushType) -> Unit,
    onChange: (BrushSettings) -> Unit,
    onPickColor: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(BrushType.values().toList()) { t ->
                        FilterChip(selected = t == activeType, onClick = { onType(t) }, label = { Text(t.label) })
                    }
                }
                Box(
                    Modifier.padding(start = 8.dp).size(40.dp).clip(CircleShape).background(Color(color))
                        .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable(onClick = onPickColor)
                )
            }
            Row {
                LabeledSlider(
                    "Size ${current.size.toInt()} px",
                    sqrt(((current.size - 1f) / 299f).coerceIn(0f, 1f)),
                    { t -> onChange(current.copy(size = 1f + t * t * 299f)) },
                    Modifier.weight(1f)
                )
                LabeledSlider(
                    "Opacity ${(current.opacity * 100).toInt()}%", current.opacity,
                    { onChange(current.copy(opacity = it.coerceAtLeast(0.02f))) }, Modifier.weight(1f)
                )
            }
            Row {
                LabeledSlider(
                    "Spacing ${(current.spacing * 100).toInt()}%", current.spacing,
                    { onChange(current.copy(spacing = it)) }, Modifier.weight(1f), 0.01f..0.6f
                )
                LabeledSlider(
                    "Stabilization ${(current.stabilization * 100).toInt()}%", current.stabilization,
                    { onChange(current.copy(stabilization = it)) }, Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f
) {
    Column(modifier.padding(horizontal = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}
