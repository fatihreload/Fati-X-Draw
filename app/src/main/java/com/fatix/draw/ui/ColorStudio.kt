package com.fatix.draw.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.fatix.color.ColorMath
import com.fatix.color.Harmony
import com.fatix.color.Palette
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
fun HsvWheel(h: Float, s: Float, v: Float, onChange: (Float, Float, Float) -> Unit, modifier: Modifier = Modifier) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    var ring by remember { mutableStateOf(true) }
    val ch by rememberUpdatedState(h)
    val cs by rememberUpdatedState(s)
    val cv by rememberUpdatedState(v)
    val cb by rememberUpdatedState(onChange)

    val handle: (Offset, Boolean) -> Unit = { p, start ->
        val r = min(box.width, box.height) / 2f
        val half = (r - r * 0.18f) * 0.68f
        val dx = p.x - box.width / 2f
        val dy = p.y - box.height / 2f
        if (start) ring = abs(dx) > half || abs(dy) > half
        if (ring) {
            var a = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            if (a < 0f) a += 360f
            cb(a, cs, cv)
        } else {
            cb(ch, ((dx + half) / (2f * half)).coerceIn(0f, 1f), 1f - ((dy + half) / (2f * half)).coerceIn(0f, 1f))
        }
    }

    Canvas(
        modifier = modifier
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    handle(down.position, true)
                    down.consume()
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        handle(c.position, false)
                        c.consume()
                    }
                }
            }
    ) {
        val r = size.minDimension / 2f
        val ringW = r * 0.18f
        val half = (r - ringW) * 0.68f
        val c = center
        val hues = listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { Color(ColorMath.hsvToRgb(it, 1f, 1f)) }
        drawCircle(brush = Brush.sweepGradient(hues, center = c), radius = r - ringW / 2f, center = c, style = Stroke(width = ringW))
        val tl = Offset(c.x - half, c.y - half)
        val sz = Size(2f * half, 2f * half)
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.White, Color(ColorMath.hsvToRgb(h, 1f, 1f))), startX = tl.x, endX = tl.x + sz.width),
            topLeft = tl, size = sz
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = tl.y, endY = tl.y + sz.height),
            topLeft = tl, size = sz
        )
        val a = Math.toRadians(h.toDouble())
        val mr = r - ringW / 2f
        val rp = Offset(c.x + cos(a).toFloat() * mr, c.y + sin(a).toFloat() * mr)
        drawCircle(Color.White, ringW / 2.3f, rp, style = Stroke(4f))
        drawCircle(Color.Black, ringW / 2.3f + 2f, rp, style = Stroke(1.5f))
        val sp = Offset(tl.x + s * sz.width, tl.y + (1f - v) * sz.height)
        drawCircle(Color.White, 11f, sp, style = Stroke(4f))
        drawCircle(Color.Black, 13f, sp, style = Stroke(1.5f))
    }
}

@Composable
fun Swatch(color: Int, selected: Boolean = false, onTap: () -> Unit, onLong: (() -> Unit)? = null) {
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(Color(color))
            .border(
                if (selected) 3.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                CircleShape
            )
            .pointerInput(color) { detectTapGestures(onTap = { onTap() }, onLongPress = { onLong?.invoke() }) }
    )
}

@Composable
private fun SwatchGrid(colors: List<Int>, onTap: (Int) -> Unit, onLong: ((Int) -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.chunked(8).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { c -> Swatch(c, onTap = { onTap(c) }, onLong = onLong?.let { f -> { f(c) } }) }
            }
        }
    }
}

@Composable
fun ColorStudio(
    primary: Int,
    secondary: Int,
    palettes: List<Palette>,
    history: List<Int>,
    onPrimary: (Int) -> Unit,
    onSecondary: (Int) -> Unit,
    onPalettes: (List<Palette>) -> Unit,
    onCommit: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var editSecondary by remember { mutableStateOf(false) }
    val current = if (editSecondary) secondary else primary
    val start = ColorMath.rgbToHsv(current)
    var h by remember(editSecondary) { mutableFloatStateOf(start[0]) }
    var s by remember(editSecondary) { mutableFloatStateOf(start[1]) }
    var v by remember(editSecondary) { mutableFloatStateOf(start[2]) }
    val cur = ColorMath.hsvToRgb(h, s, v)

    fun emit(c: Int) { if (editSecondary) onSecondary(c) else onPrimary(c) }
    fun setColor(c: Int) {
        val a = ColorMath.rgbToHsv(c)
        h = a[0]; s = a[1]; v = a[2]
        emit(c)
    }

    var harmony by remember { mutableStateOf(Harmony.COMPLEMENTARY) }
    var selPal by remember { mutableIntStateOf(0) }
    var showNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val palIndex = selPal.coerceIn(0, (palettes.size - 1).coerceAtLeast(0))

    Dialog(onDismissRequest = { onCommit(primary); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).widthIn(max = 560.dp).fillMaxHeight(0.92f),
            shape = RoundedCornerShape(20.dp), tonalElevation = 6.dp
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Color Studio", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onCommit(primary); onDismiss() }) { Text("Done") }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Swatch(primary, selected = !editSecondary, onTap = { editSecondary = false })
                    Text("Primary")
                    Swatch(secondary, selected = editSecondary, onTap = { editSecondary = true })
                    Text("Secondary")
                    TextButton(onClick = {
                        val p = primary; val sc = secondary
                        onPrimary(sc); onSecondary(p)
                        val a = ColorMath.rgbToHsv(if (editSecondary) p else sc)
                        h = a[0]; s = a[1]; v = a[2]
                    }) { Text("Swap") }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    HsvWheel(h, s, v, { nh, ns, nv ->
                        h = nh; s = ns; v = nv
                        emit(ColorMath.hsvToRgb(nh, ns, nv))
                    }, Modifier.size(260.dp))
                }
                Text("H ${h.toInt()}°  S ${(s * 100).toInt()}%  V ${(v * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                var hex by remember(cur) { mutableStateOf(ColorMath.toHex(cur)) }
                OutlinedTextField(
                    value = hex,
                    onValueChange = { t ->
                        hex = t.take(7)
                        ColorMath.parseHex(hex)?.let { setColor(it) }
                    },
                    label = { Text("HEX") }, singleLine = true
                )
                val r = (cur shr 16) and 0xFF
                val g = (cur shr 8) and 0xFF
                val b = cur and 0xFF
                Text("R $r", style = MaterialTheme.typography.labelMedium)
                Slider(value = r.toFloat(), onValueChange = { setColor(ColorMath.rgb(it.toInt(), g, b)) }, valueRange = 0f..255f)
                Text("G $g", style = MaterialTheme.typography.labelMedium)
                Slider(value = g.toFloat(), onValueChange = { setColor(ColorMath.rgb(r, it.toInt(), b)) }, valueRange = 0f..255f)
                Text("B $b", style = MaterialTheme.typography.labelMedium)
                Slider(value = b.toFloat(), onValueChange = { setColor(ColorMath.rgb(r, g, it.toInt())) }, valueRange = 0f..255f)

                Text("Harmony", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Harmony.values().forEach { hm ->
                        FilterChip(selected = hm == harmony, onClick = { harmony = hm }, label = { Text(hm.label) })
                    }
                }
                SwatchGrid(listOf(cur) + harmony.colors(cur), onTap = { setColor(it) })

                Text("Palettes", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    palettes.forEachIndexed { i, p ->
                        FilterChip(selected = i == palIndex, onClick = { selPal = i }, label = { Text(p.name) })
                    }
                    FilterChip(selected = false, onClick = { newName = ""; showNew = true }, label = { Text("+ New") })
                }
                if (palettes.isNotEmpty()) {
                    val pal = palettes[palIndex]
                    if (pal.colors.isEmpty()) Text("Empty palette. Add the current color below.", style = MaterialTheme.typography.bodySmall)
                    else SwatchGrid(
                        pal.colors,
                        onTap = { setColor(it); onCommit(it) },
                        onLong = { c ->
                            val nl = palettes.toMutableList()
                            nl[palIndex] = pal.copy(colors = pal.colors.filter { it != c })
                            onPalettes(nl)
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            if (cur !in pal.colors) {
                                val nl = palettes.toMutableList()
                                nl[palIndex] = pal.copy(colors = pal.colors + cur)
                                onPalettes(nl)
                            }
                        }) { Text("Add current color") }
                        if (palettes.size > 1) TextButton(onClick = {
                            val nl = palettes.toMutableList()
                            nl.removeAt(palIndex)
                            onPalettes(nl)
                            selPal = 0
                        }) { Text("Delete palette") }
                    }
                    Text("Long-press a swatch to remove it.", style = MaterialTheme.typography.bodySmall)
                }

                Text("Recent colors", style = MaterialTheme.typography.titleSmall)
                if (history.isEmpty()) Text("Colors you use will appear here.", style = MaterialTheme.typography.bodySmall)
                else SwatchGrid(history, onTap = { setColor(it) })
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New palette") },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it.take(24) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val n = newName.trim().ifEmpty { "Palette ${palettes.size + 1}" }
                    onPalettes(palettes + Palette(n, emptyList()))
                    selPal = palettes.size
                    showNew = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("Cancel") } }
        )
    }
}
