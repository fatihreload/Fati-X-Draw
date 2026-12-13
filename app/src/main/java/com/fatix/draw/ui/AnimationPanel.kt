package com.fatix.draw.ui

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fatix.animation.AnimState
import com.fatix.drawing.DrawingView
import kotlin.math.roundToInt

@Composable
fun AnimationPanel(
    modifier: Modifier,
    state: AnimState,
    view: DrawingView?,
    onExport: () -> Unit,
    onExit: () -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f)
    ) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("Animation", style = MaterialTheme.typography.titleSmall)
            if (!state.enabled) {
                Text(
                    "Turns the selected layer into frame 1. Layers below it become the background and layers above it the foreground. Starting an animation clears the undo history.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)
                )
                ToolButton("Start animation", selected = true) { view?.startAnimation() }
                return@Column
            }

            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                ToolButton(if (state.playing) "Stop" else "Play", selected = state.playing) {
                    if (state.playing) view?.pausePlayback() else view?.playAnimation()
                }
                ToolButton("Loop", selected = state.loop) { view?.setLoop(!state.loop) }
                ToolButton("Onion", selected = state.onion.enabled) { view?.setOnion(state.onion.copy(enabled = !state.onion.enabled)) }
                ToolButton("Before ${state.onion.before}") { view?.setOnion(state.onion.copy(before = (state.onion.before + 1) % 3)) }
                ToolButton("After ${state.onion.after}") { view?.setOnion(state.onion.copy(after = (state.onion.after + 1) % 3)) }
            }
            Text("Speed: ${state.fps} fps", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp))
            Slider(
                value = state.fps.toFloat(),
                onValueChange = { view?.setFps(it.roundToInt()) },
                valueRange = 1f..30f, steps = 28
            )

            val listState = rememberLazyListState()
            LaunchedEffect(state.current, state.frames.size) {
                if (state.current in state.frames.indices) listState.animateScrollToItem(state.current)
            }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                itemsIndexed(state.frames) { _, info ->
                    val highlight = if (state.playing) info.index == state.playingIndex else info.current
                    val shape = RoundedCornerShape(8.dp)
                    Box(
                        Modifier.size(64.dp).clip(shape).background(Color.White)
                            .border(if (highlight) 3.dp else 1.dp, if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape)
                            .clickable { view?.selectFrame(info.index) }
                    ) {
                        info.thumb?.let { t ->
                            val img = remember(info.thumbVersion, t) { t.asImageBitmap() }
                            Image(bitmap = img, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                        Text(
                            "${info.index + 1}", color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.BottomStart).background(Color(0x99000000)).padding(horizontal = 4.dp)
                        )
                        if (info.hold > 1) Text(
                            "x${info.hold}", color = Color.White, fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.TopEnd).background(Color(0x99000000)).padding(horizontal = 4.dp)
                        )
                    }
                }
            }
            Text(
                "Frame ${state.current + 1} of ${state.frames.size}",
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 4.dp)
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ToolButton("+ Frame") { view?.addFrame() }
                ToolButton("Duplicate") { view?.duplicateFrame() }
                ToolButton("Delete") { view?.deleteFrame() }
                ToolButton("Move left") { view?.moveFrame(-1) }
                ToolButton("Move right") { view?.moveFrame(1) }
                ToolButton("Hold -") { view?.changeHold(-1) }
                ToolButton("Hold +") { view?.changeHold(1) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                ToolButton("Export GIF / MP4", selected = true) { onExport() }
                ToolButton("Exit animation") { onExit() }
            }
        }
    }
}
