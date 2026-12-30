package com.bloodify.android.ui.screens

import android.opengl.GLSurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.bloodify.android.core.BloodifyNative
import com.bloodify.android.core.formatClock
import com.bloodify.android.ui.BloodifyUiState
import com.bloodify.android.ui.BloodifyViewModel
import com.bloodify.android.ui.theme.BloodifyColors
import com.bloodify.android.ui.theme.Geist
import com.bloodify.android.ui.theme.InstrumentSerif
import kotlinx.coroutines.delay
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

@Composable
fun VisualizerStage(
    state: BloodifyUiState,
    vm: BloodifyViewModel,
    onClose: () -> Unit
) {
    var hudVisible by remember { mutableStateOf(true) }
    var lastTapMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(hudVisible, lastTapMs, state.showVisSettings, state.isPlaying) {
        if (hudVisible && !state.showVisSettings && state.isPlaying) {
            delay(4200)
            hudVisible = false
        }
    }

    val activeVis = state.visuals.getOrNull(state.activeVisualIndex)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                hudVisible = !hudVisible
                lastTapMs = System.currentTimeMillis()
            }
    ) {
        // Real-time OpenGL ES 3.00 Blood Visualizer Surface (Melt, Tunnel, Light show, Blocks, Minimal)
        AndroidView(
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    setEGLContextClientVersion(3)
                    setEGLConfigChooser(8, 8, 8, 8, 0, 0)
                    preserveEGLContextOnPause = true
                    setRenderer(object : GLSurfaceView.Renderer {
                        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                            BloodifyNative.visGlOnSurfaceCreated()
                            val vis = state.visuals.getOrNull(state.activeVisualIndex)
                            if (vis != null) BloodifyNative.visSelect(vis.id, false)
                        }
                        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
                            BloodifyNative.visGlOnSurfaceChanged(width, height)
                        }
                        override fun onDrawFrame(gl: GL10?) {
                            BloodifyNative.visGlOnDrawFrame()
                        }
                    })
                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Synced Lyrics floating overlay over visualizer
        if (state.showVisLyrics) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.68f))
                    .statusBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 72.dp)
            ) {
                if (state.lyrics.lines.isEmpty()) {
                    Text(
                        text = if (state.loadingLyrics) "Loading lyrics…" else "No lyrics available for this track",
                        color = BloodifyColors.Dim,
                        fontFamily = Geist,
                        fontSize = 16.sp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    val activeIdx = remember(state.positionMs, state.lyrics) {
                        if (!state.lyrics.timed) -1
                        else state.lyrics.lines.indexOfLast { it.ms <= state.positionMs }
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = PaddingValues(bottom = 180.dp)
                    ) {
                        itemsIndexed(state.lyrics.lines) { idx, line ->
                            val isActive = idx == activeIdx
                            Text(
                                text = line.words,
                                fontFamily = Geist,
                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                fontSize = if (isActive) 28.sp else 22.sp,
                                lineHeight = if (isActive) 34.sp else 28.sp,
                                color = when {
                                    isActive -> Color.White
                                    idx < activeIdx -> Color.White.copy(alpha = 0.35f)
                                    else -> Color.White.copy(alpha = 0.58f)
                                },
                                modifier = Modifier.clickable {
                                    if (state.lyrics.timed && state.durationMs > 0L) {
                                        vm.seekTo((line.ms.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f))
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        // Top bar & bottom HUD
        AnimatedVisibility(
            visible = hudVisible || state.showVisSettings,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top gradient & controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                            )
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.45f))
                            .border(1.dp, BloodifyColors.Border, RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                lastTapMs = System.currentTimeMillis()
                                vm.selectVisualizer(state.activeVisualIndex - 1)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.ChevronLeft, "Previous look", tint = Color.White)
                        }
                        Text(
                            text = activeVis?.name ?: "Melt",
                            fontFamily = Geist,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                        IconButton(
                            onClick = {
                                lastTapMs = System.currentTimeMillis()
                                vm.selectVisualizer(state.activeVisualIndex + 1)
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Rounded.ChevronRight, "Next look", tint = Color.White)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconButton(
                            onClick = {
                                lastTapMs = System.currentTimeMillis()
                                vm.toggleVisLyrics()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (state.showVisLyrics) BloodifyColors.Blood else Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(Icons.Rounded.Lyrics, "Lyrics", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = {
                                lastTapMs = System.currentTimeMillis()
                                vm.toggleVisSettings()
                            },
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (state.showVisSettings) BloodifyColors.Blood else Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(Icons.Rounded.Tune, "Visualizer sliders", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(Icons.Rounded.Close, "Close visualizer", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                // Bottom track overlay + vein + transport
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.94f))
                            )
                        )
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp)
                ) {
                    val track = state.currentTrack
                    if (track != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            AsyncImage(
                                model = track.coverUrl.ifBlank { null },
                                contentDescription = track.album,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(60.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(BloodifyColors.Raised)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.name,
                                    fontFamily = InstrumentSerif,
                                    fontSize = 30.sp,
                                    lineHeight = 32.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = track.artist,
                                    fontFamily = Geist,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                    color = BloodifyColors.Dim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                    BloodVeinSlider(
                        progress = progress,
                        onSeek = {
                            lastTapMs = System.currentTimeMillis()
                            vm.seekTo(it)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${formatClock(state.positionMs)} / ${formatClock(state.durationMs)}",
                            fontFamily = Geist,
                            fontSize = 12.sp,
                            color = BloodifyColors.Dim,
                            modifier = Modifier.width(86.dp)
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            IconButton(onClick = { lastTapMs = System.currentTimeMillis(); vm.prevTrack() }) {
                                Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .clickable {
                                        lastTapMs = System.currentTimeMillis()
                                        vm.togglePlayPause()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (state.isPlaying) "Pause" else "Play",
                                    tint = BloodifyColors.Back,
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            IconButton(onClick = { lastTapMs = System.currentTimeMillis(); vm.nextTrack() }) {
                                Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }

                        Spacer(modifier = Modifier.width(86.dp))
                    }
                }

                // Floating Visualizer Switcher + Sliders Drawer
                if (state.showVisSettings && activeVis != null) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .statusBarsPadding()
                            .padding(top = 64.dp, end = 16.dp, start = 16.dp, bottom = 140.dp)
                            .widthIn(max = 320.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xEB181213))
                            .border(1.dp, BloodifyColors.Border, RoundedCornerShape(16.dp))
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Visualizer", fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = BloodifyColors.Text)
                        state.visuals.forEachIndexed { idx, vis ->
                            val selected = idx == state.activeVisualIndex
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) BloodifyColors.Blood else BloodifyColors.WhiteGlass)
                                    .clickable { vm.selectVisualizer(idx) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(vis.name, fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color.White)
                                if (selected) {
                                    Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        HorizontalDivider(color = BloodifyColors.Border, modifier = Modifier.padding(vertical = 4.dp))

                        activeVis.sliders.forEach { sl ->
                            val cur = state.sliderValues["${activeVis.id}/${sl.name}"] ?: sl.usual
                            if (sl.options.isNotEmpty()) {
                                val at = cur.toInt().coerceIn(0, sl.options.lastIndex)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(sl.label, fontFamily = Geist, fontSize = 13.5.sp, color = BloodifyColors.Text)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(BloodifyColors.WhiteGlassStrong)
                                            .clickable {
                                                val next = ((at + 1) % sl.options.size).toFloat()
                                                vm.updateVisSlider(activeVis.id, sl.name, next)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text(sl.options[at], fontFamily = Geist, fontSize = 12.5.sp, color = Color.White)
                                    }
                                }
                            } else {
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(sl.label, fontFamily = Geist, fontSize = 13.5.sp, color = BloodifyColors.Text)
                                        Text("%.2f".format(cur), fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Faint)
                                    }
                                    Slider(
                                        value = cur.coerceIn(sl.min, sl.max),
                                        onValueChange = { vm.updateVisSlider(activeVis.id, sl.name, it) },
                                        valueRange = sl.min..sl.max,
                                        colors = SliderDefaults.colors(
                                            thumbColor = Color.White,
                                            activeTrackColor = BloodifyColors.Bright,
                                            inactiveTrackColor = BloodifyColors.WhiteGlassStrong
                                        )
                                    )
                                }
                            }
                        }

                        if (activeVis.sliders.isNotEmpty()) {
                            TextButton(
                                onClick = { vm.resetVisSliders(activeVis.id) },
                                colors = ButtonDefaults.textButtonColors(contentColor = BloodifyColors.Dim)
                            ) {
                                Text("Reset to defaults", fontFamily = Geist, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
