package com.fatix.draw.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.fatix.animation.AnimState
import com.fatix.animation.OnionSettings
import com.fatix.brush.BrushPresets
import com.fatix.brush.BrushSettings
import com.fatix.brush.BrushType
import com.fatix.brush.SymmetryMode
import com.fatix.color.ColorHistory
import com.fatix.draw.PaletteStore
import com.fatix.drawing.AnimationExporter
import com.fatix.drawing.DrawingView
import com.fatix.drawing.LayerInfo
import com.fatix.drawing.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.sqrt

internal suspend fun decodeBitmap(context: android.content.Context, uri: Uri, maxDim: Int): Bitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

@Composable
fun DrawScreen() {
    var mode3d by remember { mutableStateOf(false) }
    val studioModel = remember { com.fatix.threed.studio.StudioModel() }
    androidx.activity.compose.BackHandler(enabled = mode3d) { mode3d = false }
    Box(Modifier.fillMaxSize()) {
        Draw2D(onOpen3D = { mode3d = true })
        if (mode3d) Studio3DScreen(studioModel, onExit = { mode3d = false })
    }
}

@Composable
fun Draw2D(onOpen3D: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val wide = LocalConfiguration.current.screenWidthDp >= 720
    val store = remember { PaletteStore(context) }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    var drawingView by remember { mutableStateOf<DrawingView?>(null) }
    var canUndo by remember { mutableStateOf(false) }
    var canRedo by remember { mutableStateOf(false) }
    val settings = remember {
        mutableStateMapOf<BrushType, BrushSettings>().apply {
            BrushType.values().forEach { put(it, BrushPresets.default(it)) }
        }
    }
    var activeType by remember { mutableStateOf(BrushType.PENCIL) }
    var primary by remember { mutableIntStateOf(0xFF1B1B1F.toInt()) }
    var secondary by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
    var tool by remember { mutableStateOf(Tool.BRUSH) }
    var radial by remember { mutableStateOf(false) }
    var fade by remember { mutableStateOf(false) }
    var symmetry by remember { mutableStateOf(SymmetryMode.NONE) }
    var grid by remember { mutableStateOf(false) }

    var layers by remember { mutableStateOf<List<LayerInfo>>(emptyList()) }
    var activeLayerId by remember { mutableIntStateOf(-1) }
    var editMask by remember { mutableStateOf(false) }
    var hasSelection by remember { mutableStateOf(false) }
    var transforming by remember { mutableStateOf(false) }

    var palettes by remember { mutableStateOf(store.loadPalettes()) }
    var colorHistory by remember { mutableStateOf(store.loadHistory()) }

    var brushOpen by remember { mutableStateOf(true) }
    var layersOpen by remember { mutableStateOf(false) }
    var studioOpen by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<LayerInfo?>(null) }
    var renameText by remember { mutableStateOf("") }

    var animState by remember {
        mutableStateOf(AnimState(false, emptyList(), 0, 12, true, false, -1, OnionSettings()))
    }
    var animOpen by remember { mutableStateOf(false) }
    var exitConfirm by remember { mutableStateOf(false) }
    var exportDialog by remember { mutableStateOf(false) }
    var expFormat by remember { mutableStateOf(AnimationExporter.Format.GIF) }
    var expSide by remember { mutableIntStateOf(720) }
    var exportProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val current = settings.getValue(activeType)
    val active = current.copy(color = primary)

    fun commitColor(c: Int) {
        colorHistory = ColorHistory.push(colorHistory, c)
        store.saveHistory(colorHistory)
    }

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
                toast(if (ok) "Saved PNG" else "Export failed")
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val dv = drawingView
        if (uri != null && dv != null) {
            scope.launch {
                val bmp = decodeBitmap(context, uri, dv.canvasSize)
                if (bmp == null) toast("Could not read image")
                else { dv.importImage(bmp); bmp.recycle() }
            }
        }
    }

    fun runExport(uri: Uri) {
        val dv = drawingView ?: return
        val isGif = expFormat == AnimationExporter.Format.GIF
        val tmp = File(context.cacheDir, "export_" + System.currentTimeMillis() + if (isGif) ".gif" else ".mp4")
        exportProgress = Pair(0, 1)
        dv.exportAnimation(expFormat, expSide, tmp,
            onProgress = { i, n -> exportProgress = Pair(i, n) },
            onDone = { err ->
                if (err != null) {
                    exportProgress = null
                    tmp.delete()
                    toast("Export failed: $err")
                } else {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openOutputStream(uri)?.use { o -> tmp.inputStream().use { it.copyTo(o) } } != null
                            }.getOrDefault(false)
                        }
                        tmp.delete()
                        exportProgress = null
                        toast(if (ok) "Animation saved" else "Could not save the file")
                    }
                }
            })
    }

    val gifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/gif")) { uri ->
        if (uri != null) runExport(uri)
    }
    val mp4Launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        if (uri != null) runExport(uri)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolButton("Undo", enabled = canUndo) { drawingView?.undo() }
            ToolButton("Redo", enabled = canRedo) { drawingView?.redo() }
            ToolButton("Draw", selected = tool == Tool.BRUSH) { tool = Tool.BRUSH }
            ToolButton("Pick", selected = tool == Tool.EYEDROPPER) { tool = Tool.EYEDROPPER }
            ToolButton("Gradient", selected = tool == Tool.GRADIENT) { tool = Tool.GRADIENT }
            ToolButton("Select", selected = tool == Tool.SELECT_RECT) { tool = Tool.SELECT_RECT }
            ToolButton("Lasso", selected = tool == Tool.SELECT_LASSO) { tool = Tool.SELECT_LASSO }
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
            ToolButton("Brushes", selected = brushOpen) { brushOpen = !brushOpen; if (brushOpen) { animOpen = false; if (!wide) layersOpen = false } }
            ToolButton("Layers", selected = layersOpen) { layersOpen = !layersOpen; if (layersOpen && !wide) { brushOpen = false; animOpen = false } }
            ToolButton("3D") { onOpen3D() }
            ToolButton("Animate", selected = animOpen) { animOpen = !animOpen; if (animOpen) { brushOpen = false; if (!wide) layersOpen = false } }
            ToolButton("Colors") { studioOpen = true }
        }

        if (transforming) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Drag to move, pinch to scale and rotate", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                ToolButton("Apply", selected = true) { drawingView?.applyTransform() }
                ToolButton("Cancel") { drawingView?.cancelTransform() }
            }
        } else if (tool == Tool.GRADIENT || tool == Tool.SELECT_RECT || tool == Tool.SELECT_LASSO || hasSelection) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (tool == Tool.GRADIENT) {
                    ToolButton(if (radial) "Radial" else "Linear", selected = true) { radial = !radial }
                    ToolButton("Fade out", selected = fade) { fade = !fade }
                    Text("End color", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp, end = 6.dp))
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(secondary))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { studioOpen = true }
                    )
                }
                if (tool == Tool.SELECT_RECT || tool == Tool.SELECT_LASSO) ToolButton("Select all") { drawingView?.selectAll() }
                if (hasSelection) {
                    ToolButton("Transform") { drawingView?.beginTransform() }
                    ToolButton("Deselect") { drawingView?.clearSelection() }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    DrawingView(ctx).also { dv ->
                        dv.onHistoryChanged = { u, r -> canUndo = u; canRedo = r }
                        dv.onLayersChanged = { l, id, em -> layers = l; activeLayerId = id; editMask = em }
                        dv.onAnimationChanged = { st -> animState = st }
                        dv.onSelectionChanged = { sel, tr -> hasSelection = sel; transforming = tr }
                        dv.onColorPicked = { c, final -> primary = c; if (final) commitColor(c) }
                        dv.onMessage = { m -> toast(m) }
                    }
                },
                update = { dv ->
                    if (drawingView !== dv) drawingView = dv
                    dv.brush = active
                    dv.tool = tool
                    dv.gradientRadial = radial
                    dv.gradientFade = fade
                    dv.secondaryColor = secondary
                    dv.symmetry = symmetry
                    dv.showGrid = grid
                    dv.workspaceColor = if (dark) 0xFF1A1426.toInt() else 0xFFE5E1EE.toInt()
                }
            )
            if (brushOpen) {
                BrushPanel(
                    modifier = (if (wide) Modifier.align(Alignment.BottomStart).width(440.dp)
                    else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).padding(8.dp),
                    activeType = activeType,
                    current = current,
                    color = primary,
                    onType = { activeType = it; tool = Tool.BRUSH },
                    onChange = { settings[activeType] = it },
                    onPickColor = { studioOpen = true }
                )
            }
            if (animOpen) {
                AnimationPanel(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
                    state = animState,
                    view = drawingView,
                    onExport = { exportDialog = true },
                    onExit = { exitConfirm = true }
                )
            }
            if (layersOpen) {
                LayerPanel(
                    modifier = (if (wide) Modifier.align(Alignment.CenterEnd).width(340.dp)
                    else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).padding(8.dp),
                    layers = layers,
                    activeId = activeLayerId,
                    editMask = editMask,
                    view = drawingView,
                    onImport = { importer.launch("image/*") },
                    onRename = { renameTarget = it; renameText = it.name }
                )
            }
        }
    }

    if (studioOpen) {
        ColorStudio(
            primary = primary,
            secondary = secondary,
            palettes = palettes,
            history = colorHistory,
            onPrimary = { primary = it },
            onSecondary = { secondary = it },
            onPalettes = { palettes = it; store.savePalettes(it) },
            onCommit = { commitColor(it) },
            onDismiss = { studioOpen = false }
        )
    }

    if (exitConfirm) {
        AlertDialog(
            onDismissRequest = { exitConfirm = false },
            title = { Text("Exit animation?") },
            text = { Text("Only the current frame is kept in its layer. All other frames are discarded. Export first if you want to keep them.") },
            confirmButton = { TextButton(onClick = { exitConfirm = false; drawingView?.exitAnimation() }) { Text("Exit") } },
            dismissButton = { TextButton(onClick = { exitConfirm = false }) { Text("Cancel") } }
        )
    }

    if (exportDialog) {
        AlertDialog(
            onDismissRequest = { exportDialog = false },
            title = { Text("Export animation") },
            text = {
                Column {
                    Text("Format", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = expFormat == AnimationExporter.Format.GIF, onClick = { expFormat = AnimationExporter.Format.GIF }, label = { Text("GIF") })
                        FilterChip(selected = expFormat == AnimationExporter.Format.MP4, onClick = { expFormat = AnimationExporter.Format.MP4 }, label = { Text("MP4") })
                    }
                    Text("Size (longest side)", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(480, 720, 1080).forEach { s ->
                            FilterChip(selected = expSide == s, onClick = { expSide = s }, label = { Text("$s px") })
                        }
                    }
                    Text(
                        "Background is white. Large GIFs can take a while to encode.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportDialog = false
                    if (expFormat == AnimationExporter.Format.GIF) gifLauncher.launch("fatix-animation.gif")
                    else mp4Launcher.launch("fatix-animation.mp4")
                }) { Text("Export") }
            },
            dismissButton = { TextButton(onClick = { exportDialog = false }) { Text("Cancel") } }
        )
    }

    exportProgress?.let { p ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Exporting") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    CircularProgressIndicator()
                    Text("Frame ${p.first} of ${p.second}")
                }
            },
            confirmButton = {}
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename layer") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it.take(32) }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { drawingView?.renameLayer(target.id, renameText); renameTarget = null }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
internal fun ToolButton(label: String, selected: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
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
