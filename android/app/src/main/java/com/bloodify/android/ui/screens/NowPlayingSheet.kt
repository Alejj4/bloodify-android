package com.bloodify.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.bloodify.android.core.PlaybackBackend
import com.bloodify.android.core.RepeatMode
import com.bloodify.android.core.formatClock
import com.bloodify.android.ui.BloodifyUiState
import com.bloodify.android.ui.BloodifyViewModel
import com.bloodify.android.ui.NavTab
import com.bloodify.android.ui.theme.BloodifyColors
import com.bloodify.android.ui.theme.Geist
import com.bloodify.android.ui.theme.InstrumentSerif

/**
 * Bloodify's signature crimson Vein progress bar (#5E0716 -> #FF3550 with glowing blood head).
 */
@Composable
fun BloodVeinSlider(
    progress: Float,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    interactive: Boolean = true
) {
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(progress) }
    val shown = if (dragging) dragPos else progress.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .height(if (interactive) 28.dp else 4.dp)
            .then(
                if (interactive) {
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                onSeek((offset.x / w).coerceIn(0f, 1f))
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    dragging = true
                                    dragPos = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                },
                                onDragEnd = {
                                    dragging = false
                                    onSeek(dragPos)
                                },
                                onDragCancel = { dragging = false },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    dragPos = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                }
                            )
                        }
                } else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val h = if (interactive) (if (dragging) 5.dp else 3.5.dp).toPx() else 2.5.dp.toPx()
            val y = (size.height - h) * 0.5f
            val x = shown * size.width

            drawRoundRect(
                color = Color.White.copy(alpha = 0.12f),
                topLeft = Offset(0f, y),
                size = Size(size.width, h),
                cornerRadius = CornerRadius(h, h)
            )
            if (x > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        listOf(BloodifyColors.VeinFrom, BloodifyColors.VeinTo),
                        startX = 0f,
                        endX = x.coerceAtLeast(1f)
                    ),
                    topLeft = Offset(0f, y),
                    size = Size(x, h),
                    cornerRadius = CornerRadius(h, h)
                )
            }
            if (interactive) {
                val r = (if (dragging) 8.dp else 5.dp).toPx()
                drawCircle(
                    color = BloodifyColors.Bright.copy(alpha = 0.42f),
                    radius = r * 1.8f,
                    center = Offset(x.coerceIn(r, size.width - r), size.height * 0.5f)
                )
                drawCircle(
                    color = if (dragging) Color.White else BloodifyColors.Bright,
                    radius = r,
                    center = Offset(x.coerceIn(r, size.width - r), size.height * 0.5f)
                )
            }
        }
    }
}

@Composable
fun NowPlayingSheet(
    state: BloodifyUiState,
    vm: BloodifyViewModel,
    onDismiss: () -> Unit
) {
    val track = state.currentTrack ?: return
    val ctx = LocalContext.current
    val isLiked = state.likedUris.contains(track.uri)
    var subView by remember { mutableIntStateOf(0) } // 0=Cover, 1=Lyrics, 2=Queue

    val accentColor = remember(state.coverPrimaryColorHex) {
        try {
            Color(android.graphics.Color.parseColor(state.coverPrimaryColorHex))
        } catch (_: Exception) {
            BloodifyColors.Blood
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BloodifyColors.Back)
            .background(
                Brush.verticalGradient(
                    listOf(
                        accentColor.copy(alpha = 0.28f),
                        BloodifyColors.Back,
                        BloodifyColors.Back
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.KeyboardArrowDown, "Minimize", tint = BloodifyColors.Text, modifier = Modifier.size(30.dp))
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = when (state.backend) {
                            PlaybackBackend.LOCAL -> "ON THIS PHONE • BLOOD EQ"
                            PlaybackBackend.DIRECT_SPOTIFY -> "SPOTIFY 320 KBPS • BLOOD VORBIS"
                            PlaybackBackend.WEB_PLAYBACK_SDK -> "SPOTIFY • BLOODIFY ENGINE"
                            PlaybackBackend.SPOTIFY_CONNECT -> "SPOTIFY CONNECT"
                            PlaybackBackend.NONE -> "BLOODIFY"
                        },
                        fontFamily = Geist,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 10.5.sp,
                        letterSpacing = 1.2.sp,
                        color = BloodifyColors.Dim
                    )
                }
                IconButton(onClick = { vm.setShowVisualizer(true) }) {
                    Icon(Icons.Rounded.AutoAwesome, "Visualizer", tint = BloodifyColors.Bright, modifier = Modifier.size(24.dp))
                }
            }

            // Center content: Cover / Lyrics / Queue
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                when (subView) {
                    0 -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(BloodifyColors.Raised)
                                .border(1.dp, BloodifyColors.Border, RoundedCornerShape(18.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (track.coverUrl.isNotBlank()) {
                                AsyncImage(
                                    model = track.coverUrl,
                                    contentDescription = track.album,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(Icons.Rounded.MusicNote, null, tint = BloodifyColors.Faint, modifier = Modifier.size(72.dp))
                            }
                        }
                    }
                    1 -> {
                        if (state.lyrics.lines.isEmpty()) {
                            Text(
                                text = if (state.loadingLyrics) "Loading lyrics…" else "No synced lyrics available for this song.",
                                fontFamily = Geist,
                                color = BloodifyColors.Dim,
                                fontSize = 15.sp
                            )
                        } else {
                            val activeIdx = remember(state.positionMs, state.lyrics) {
                                if (!state.lyrics.timed) -1
                                else state.lyrics.lines.indexOfLast { it.ms <= state.positionMs }
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(vertical = 16.dp)
                            ) {
                                itemsIndexed(state.lyrics.lines) { idx, line ->
                                    val isCur = idx == activeIdx
                                    Text(
                                        text = line.words,
                                        fontFamily = Geist,
                                        fontWeight = if (isCur) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = if (isCur) 23.sp else 18.sp,
                                        color = if (isCur) Color.White else BloodifyColors.Faint,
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
                    2 -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            item {
                                Text("Queue (${state.queue.size})", fontFamily = Geist, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White, modifier = Modifier.padding(bottom = 6.dp))
                            }
                            itemsIndexed(state.queue) { idx, item ->
                                val isNow = idx == state.queueIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isNow) BloodifyColors.Blood.copy(alpha = 0.22f) else Color.Transparent)
                                        .clickable { vm.playFromList(state.queue, idx) }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    AsyncImage(
                                        model = item.coverUrl.ifBlank { null },
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(BloodifyColors.Raised)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            item.name,
                                            fontFamily = Geist,
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 14.5.sp,
                                            color = if (isNow) BloodifyColors.Bright else BloodifyColors.Text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            item.artist,
                                            fontFamily = Geist,
                                            fontSize = 12.5.sp,
                                            color = BloodifyColors.Dim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(formatClock(item.durationMs), fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Faint)
                                }
                            }
                        }
                    }
                }
            }

            // Key-refused / Spotify Connect fallback banner if triggered
            val refused = state.keyRefusedTrack
            if (refused != null || !state.playbackNotice.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(BloodifyColors.Raised)
                        .border(1.dp, BloodifyColors.Blood.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = state.playbackNotice ?: "Spotify won't let this account stream directly here.",
                        fontFamily = Geist,
                        fontSize = 12.5.sp,
                        color = BloodifyColors.Text
                    )
                    if (refused != null) {
                        if (state.connectedAppClientId.isNullOrBlank()) {
                            Button(
                                onClick = {
                                    onDismiss()
                                    vm.selectTab(NavTab.SETTINGS)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BloodifyColors.Blood),
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text("Enable Standalone Engine (No Spotify App)", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = Color.White)
                            }
                        }
                        if (state.connectDevices.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.connectDevices.take(2).forEach { dev ->
                                    Button(
                                        onClick = { vm.playOnConnectDevice(dev.id, refused) },
                                        colors = ButtonDefaults.buttonColors(containerColor = BloodifyColors.Blood),
                                        shape = RoundedCornerShape(999.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("Play on ${dev.name}", fontFamily = Geist, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { vm.playViaSpotifyAppFallback(ctx, refused) },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Play via Spotify app", fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Text)
                            }
                            OutlinedButton(
                                onClick = {
                                    onDismiss()
                                    vm.openLocalSongsDetail()
                                },
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("Local files", fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Text)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            // Title + Artist + Blood Heart
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.name,
                        fontFamily = InstrumentSerif,
                        fontSize = 32.sp,
                        lineHeight = 36.sp,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track.artist,
                        fontFamily = Geist,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                        color = BloodifyColors.Dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!track.isLocal) {
                    IconButton(onClick = { vm.toggleLikeCurrent() }) {
                        Icon(
                            imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) BloodifyColors.Blood else BloodifyColors.Dim,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Vein scrubber + tabular timestamps
            val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f
            BloodVeinSlider(
                progress = progress,
                onSeek = { vm.seekTo(it) },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(formatClock(state.positionMs), fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Faint)
                Text(formatClock(state.durationMs), fontFamily = Geist, fontSize = 12.sp, color = BloodifyColors.Faint)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Main Transport Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { vm.toggleShuffle() }) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        "Shuffle",
                        tint = if (state.shuffle) BloodifyColors.Bright else BloodifyColors.Dim,
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(onClick = { vm.prevTrack() }) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { vm.togglePlayPause() },
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isLoadingTrack) {
                        CircularProgressIndicator(color = BloodifyColors.Back, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                            tint = BloodifyColors.Back,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(onClick = { vm.nextTrack() }) {
                    Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { vm.cycleRepeat() }) {
                    Icon(
                        imageVector = if (state.repeat == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        contentDescription = "Repeat",
                        tint = if (state.repeat != RepeatMode.OFF) BloodifyColors.Bright else BloodifyColors.Dim,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Mode Pills: Visualizer / Lyrics / Queue / Equalizer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                ActionPill("Visualizer", Icons.Rounded.AutoAwesome, false) { vm.setShowVisualizer(true) }
                ActionPill("Lyrics", Icons.Rounded.Lyrics, subView == 1) { subView = if (subView == 1) 0 else 1 }
                ActionPill("Queue", Icons.AutoMirrored.Rounded.QueueMusic, subView == 2) { subView = if (subView == 2) 0 else 2 }
                ActionPill("EQ", Icons.Rounded.GraphicEq, state.eq.enabled) {
                    onDismiss()
                    vm.selectTab(NavTab.EQUALIZER)
                }
            }
        }
    }
}

@Composable
private fun ActionPill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) BloodifyColors.Blood else BloodifyColors.WhiteGlass)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(16.dp))
        Text(label, fontFamily = Geist, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = Color.White)
    }
}
