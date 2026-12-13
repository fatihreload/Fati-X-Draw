package com.fatix.draw.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fatix.brush.BrushType
import com.fatix.color.ColorHistory
import com.fatix.draw.PaletteStore
import com.fatix.threed.core.GlbIO
import com.fatix.threed.core.ImportedModel
import com.fatix.threed.core.ObjIO
import com.fatix.threed.core.PrimitiveKind
import com.fatix.threed.core.Vec3
import com.fatix.threed.studio.Studio3DView
import com.fatix.threed.studio.StudioModel
import com.fatix.threed.studio.Tool3D
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

private fun displayName(context: Context, uri: Uri): String {
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: ""
        }
    }
    return uri.lastPathSegment ?: ""
}

@Composable
fun Studio3DScreen(model: StudioModel, onExit: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wide = LocalConfiguration.current.screenWidthDp >= 720
    val store = remember { PaletteStore(context) }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }

    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(model) {
        val l: () -> Unit = { tick++ }
        model.addListener(l)
        onDispose { model.removeListener(l) }
    }
    @Suppress("UNUSED_VARIABLE") val observed = tick

    var viewRef by remember { mutableStateOf<Studio3DView?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    var panelOpen by remember { mutableStateOf(true) }
    var addMenu by remember { mutableStateOf(false) }
    var lockScale by remember { mutableStateOf(true) }
    var primary by remember { mutableIntStateOf(0xFFE53935.toInt()) }
    var secondary by remember { mutableIntStateOf(0xFFFFFFFF.toInt()) }
    var studioOpen by remember { mutableStateOf(false) }
    var palettes by remember { mutableStateOf(store.loadPalettes()) }
    var colorHistory by remember { mutableStateOf(store.loadHistory()) }

    SideEffect { model.paintBrush = model.paintBrush.copy(color = primary) }

    fun commitColor(c: Int) { colorHistory = ColorHistory.push(colorHistory, c); store.saveHistory(colorHistory) }

    // ------------------------------------------------------------ file launchers
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val name = displayName(context, uri)
            val parsed: Result<Pair<ImportedModel, android.graphics.Bitmap?>> = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read file")
                    val base = name.substringBeforeLast('.').ifBlank { "Model" }
                    val m = when (name.substringAfterLast('.', "").lowercase()) {
                        "glb" -> GlbIO.read(bytes, base)
                        "obj" -> ObjIO.parse(String(bytes, Charsets.UTF_8), base)
                        else -> error("Unsupported file type. Use .glb or .obj")
                    }
                    require(m.mesh.triangleCount <= 400_000) { "Model is too large (over 400k triangles)" }
                    val tex = m.textureBytes?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                    m to tex
                }
            }
            parsed.onSuccess { (m, tex) -> model.addImported(m, tex); model.frameAll() }
                .onFailure { toast("Import failed: ${it.message}") }
        }
    }

    fun writeTo(uri: Uri, produce: () -> ByteArray) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val data = produce()
                    context.contentResolver.openOutputStream(uri)?.use { it.write(data) } != null
                }.getOrDefault(false)
            }
            toast(if (ok) "Saved" else "Could not save the file")
        }
    }

    val glbExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) writeTo(uri) { GlbIO.write(model.exportObjects()) }
    }
    val objExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) writeTo(uri) { ObjIO.write(model.exportObjects()).toByteArray(Charsets.UTF_8) }
    }
    val pngExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val v = viewRef
        if (uri != null && v != null) v.capture { bmp ->
            writeTo(uri) {
                val os = java.io.ByteArrayOutputStream()
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, os)
                bmp.recycle()
                os.toByteArray()
            }
        }
    }
    val texturePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val o = model.selected()
        if (uri != null && o != null) scope.launch {
            val bmp = decodeBitmap(context, uri, StudioModel.TEX)
            if (bmp == null) toast("Could not read image") else model.replaceTexture(o, bmp)
        }
    }

    // ------------------------------------------------------------ layout
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures { } }
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolButton("2D") { onExit() }
            ToolButton("Undo", enabled = model.canUndo) { model.undo() }
            ToolButton("Redo", enabled = model.canRedo) { model.redo() }
            ToolButton("Orbit", selected = model.tool == Tool3D.ORBIT) { model.tool = Tool3D.ORBIT; tick++ }
            ToolButton("Move", selected = model.tool == Tool3D.MOVE) { model.tool = Tool3D.MOVE; tick++ }
            ToolButton("Rotate", selected = model.tool == Tool3D.ROTATE) { model.tool = Tool3D.ROTATE; tick++ }
            ToolButton("Scale", selected = model.tool == Tool3D.SCALE) { model.tool = Tool3D.SCALE; tick++ }
            ToolButton("Paint", selected = model.tool == Tool3D.PAINT) { model.tool = Tool3D.PAINT; tab = 4; panelOpen = true; tick++ }
            Box {
                ToolButton("Add") { addMenu = true }
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    PrimitiveKind.values().forEach { k ->
                        DropdownMenuItem(text = { Text(k.label) }, onClick = {
                            addMenu = false
                            model.addPrimitive(k, 0xFFFFFFFF.toInt())
                        })
                    }
                }
            }
            ToolButton("Import") { importer.launch("*/*") }
            ToolButton("Export GLB") { glbExporter.launch("fatix-scene.glb") }
            ToolButton("Export OBJ") { objExporter.launch("fatix-scene.obj") }
            ToolButton("Render PNG") { pngExporter.launch("fatix-render.png") }
            ToolButton("Panel", selected = panelOpen) { panelOpen = !panelOpen }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> Studio3DView(ctx, model) },
                update = { v -> if (viewRef !== v) viewRef = v }
            )
            if (panelOpen) {
                Surface(
                    modifier = (if (wide) Modifier.align(Alignment.BottomStart).width(460.dp) else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).padding(8.dp),
                    shape = RoundedCornerShape(16.dp),
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Object", "Material", "Light", "Camera", "Paint").forEachIndexed { i, n ->
                                FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(n) })
                            }
                        }
                        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                            when (tab) {
                                0 -> ObjectTab(model, lockScale) { lockScale = it }
                                1 -> MaterialTab(model, primary, { texturePicker.launch("image/*") }, { studioOpen = true })
                                2 -> LightTab(model)
                                3 -> CameraTab(model)
                                else -> PaintTab(model, primary) { studioOpen = true }
                            }
                        }
                    }
                }
            }
        }
    }

    if (studioOpen) {
        ColorStudio(
            primary = primary, secondary = secondary, palettes = palettes, history = colorHistory,
            onPrimary = { primary = it }, onSecondary = { secondary = it },
            onPalettes = { palettes = it; store.savePalettes(it) },
            onCommit = { commitColor(it) },
            onDismiss = { studioOpen = false }
        )
    }
}

@Composable
private fun S3(label: String, value: Float, range: ClosedFloatingPointRange<Float>, modifier: Modifier = Modifier, onDone: () -> Unit, onChange: (Float) -> Unit) {
    Column(modifier.padding(horizontal = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange, onValueChangeFinished = onDone, valueRange = range
        )
    }
}

@Composable
private fun ObjectTab(model: StudioModel, lock: Boolean, onLock: (Boolean) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        model.objects.forEach { o ->
            FilterChip(selected = o.id == model.selectedId, onClick = { model.select(o.id) }, label = { Text(o.name) })
        }
    }
    val o = model.selected()
    if (o == null) {
        Text(
            if (model.objects.isEmpty()) "Use Add to create a shape, or Import a .glb / .obj file." else "Tap an object in the viewport or pick one above.",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp)
        )
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ToolButton("Duplicate") { model.duplicateSelected() }
        ToolButton("Delete") { model.deleteSelected() }
        ToolButton(if (o.visible) "Hide" else "Show") { model.edit { o.visible = !o.visible }; model.commit() }
        ToolButton("Lock scale", selected = lock) { onLock(!lock) }
    }
    val done = { model.commit() }
    Text("Position", style = MaterialTheme.typography.titleSmall)
    Row {
        S3("X ${"%.2f".format(o.position.x)}", o.position.x, -8f..8f, Modifier.weight(1f), done) { v -> model.edit { o.position = Vec3(v, o.position.y, o.position.z) } }
        S3("Y ${"%.2f".format(o.position.y)}", o.position.y, -8f..8f, Modifier.weight(1f), done) { v -> model.edit { o.position = Vec3(o.position.x, v, o.position.z) } }
        S3("Z ${"%.2f".format(o.position.z)}", o.position.z, -8f..8f, Modifier.weight(1f), done) { v -> model.edit { o.position = Vec3(o.position.x, o.position.y, v) } }
    }
    Text("Rotation (degrees)", style = MaterialTheme.typography.titleSmall)
    Row {
        S3("X ${o.rotation.x.toInt()}", o.rotation.x, -180f..180f, Modifier.weight(1f), done) { v -> model.edit { o.rotation = Vec3(v, o.rotation.y, o.rotation.z) } }
        S3("Y ${o.rotation.y.toInt()}", o.rotation.y, -90f..90f, Modifier.weight(1f), done) { v -> model.edit { o.rotation = Vec3(o.rotation.x, v, o.rotation.z) } }
        S3("Z ${o.rotation.z.toInt()}", o.rotation.z, -180f..180f, Modifier.weight(1f), done) { v -> model.edit { o.rotation = Vec3(o.rotation.x, o.rotation.y, v) } }
    }
    Text("Scale", style = MaterialTheme.typography.titleSmall)
    Row {
        S3("X ${"%.2f".format(o.scale.x)}", o.scale.x, 0.05f..6f, Modifier.weight(1f), done) { v ->
            model.edit { o.scale = if (lock) Vec3(v, v, v) else Vec3(v, o.scale.y, o.scale.z) }
        }
        S3("Y ${"%.2f".format(o.scale.y)}", o.scale.y, 0.05f..6f, Modifier.weight(1f), done) { v ->
            model.edit { o.scale = if (lock) Vec3(v, v, v) else Vec3(o.scale.x, v, o.scale.z) }
        }
        S3("Z ${"%.2f".format(o.scale.z)}", o.scale.z, 0.05f..6f, Modifier.weight(1f), done) { v ->
            model.edit { o.scale = if (lock) Vec3(v, v, v) else Vec3(o.scale.x, o.scale.y, v) }
        }
    }
}

@Composable
private fun MaterialTab(model: StudioModel, primary: Int, onLoadTexture: () -> Unit, onPickColor: () -> Unit) {
    val o = model.selected()
    if (o == null) { Text("Select an object first.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp)); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Base color", Modifier.padding(end = 8.dp))
        Box(Modifier.size(32.dp).clip(CircleShape).background(Color(o.color)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
        ToolButton("Apply current color") { model.edit { o.color = primary or 0xFF000000.toInt() }; model.commit() }
        ToolButton("Choose color") { onPickColor() }
    }
    val done = { model.commit() }
    Row {
        S3("Metallic ${(o.metallic * 100).toInt()}%", o.metallic, 0f..1f, Modifier.weight(1f), done) { v -> model.edit { o.metallic = v } }
        S3("Roughness ${(o.roughness * 100).toInt()}%", o.roughness, 0.05f..1f, Modifier.weight(1f), done) { v -> model.edit { o.roughness = v } }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ToolButton("Load texture") { onLoadTexture() }
        ToolButton("Clear paint") { model.replaceTexture(o, null) }
    }
    Text(
        "The base color tints the paint texture. Set it to white to see painted colors unchanged.",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun LightTab(model: StudioModel) {
    val l = model.lighting
    val change = { model.lightingChanged() }
    Row {
        S3("Sun ${(l.sunIntensity / 1000).toInt()}k lux", l.sunIntensity, 0f..150000f, Modifier.weight(1f), {}) { l.sunIntensity = it; change() }
        S3("Ambient ${(l.ambient / 1000).toInt()}k", l.ambient, 0f..60000f, Modifier.weight(1f), {}) { l.ambient = it; change() }
    }
    Row {
        S3("Azimuth ${l.sunAzimuth.toInt()}", l.sunAzimuth, 0f..360f, Modifier.weight(1f), {}) { l.sunAzimuth = it; change() }
        S3("Elevation ${l.sunElevation.toInt()}", l.sunElevation, 5f..90f, Modifier.weight(1f), {}) { l.sunElevation = it; change() }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ToolButton("Shadows", selected = l.shadows) { l.shadows = !l.shadows; change() }
        ToolButton("Ground", selected = l.ground) { l.ground = !l.ground; change() }
    }
    Text("Background", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(4.dp)) {
        listOf(0xFF2B2838, 0xFF6B7280, 0xFFE5E7EB, 0xFF93C5FD, 0xFF111111).map { it.toInt() }.forEach { c ->
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color(c))
                    .border(if (l.background == c) 3.dp else 1.dp, if (l.background == c) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { l.background = c; change() }
            )
        }
    }
}

@Composable
private fun CameraTab(model: StudioModel) {
    val c = model.camera
    S3("Field of view ${c.fov.toInt()}", c.fov, 20f..90f, Modifier.fillMaxWidth(), {}) { c.fov = it; model.lightingChanged() }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        ToolButton("Frame all") { model.frameAll() }
        ToolButton("Reset camera") { model.resetCamera() }
    }
    Text(
        "One finger orbits, two fingers pan and pinch to zoom. Tap an object to select it.",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp)
    )
}

@Composable
private fun PaintTab(model: StudioModel, primary: Int, onPickColor: () -> Unit) {
    val b = model.paintBrush
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BrushType.values().forEach { t ->
                FilterChip(selected = b.type == t, onClick = {
                    val d = com.fatix.brush.BrushPresets.default(t)
                    model.paintBrush = d.copy(size = b.size, opacity = b.opacity, color = primary)
                    model.tool = Tool3D.PAINT
                    model.lightingChanged()
                }, label = { Text(t.label) })
            }
        }
        Box(
            Modifier.padding(start = 8.dp).size(36.dp).clip(CircleShape).background(Color(primary))
                .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable(onClick = onPickColor)
        )
    }
    Row {
        S3("Size ${b.size.toInt()}", sqrt(((b.size - 1f) / 199f).coerceIn(0f, 1f)), 0f..1f, Modifier.weight(1f), {}) { t ->
            model.paintBrush = b.copy(size = 1f + t * t * 199f)
            model.lightingChanged()
        }
        S3("Opacity ${(b.opacity * 100).toInt()}%", b.opacity, 0.05f..1f, Modifier.weight(1f), {}) {
            model.paintBrush = b.copy(opacity = it)
            model.lightingChanged()
        }
    }
    Text(
        "Select the Paint tool, then drag on the selected object. Drag outside it to orbit.",
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(4.dp)
    )
}
