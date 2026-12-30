package com.bloodify.android

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.bloodify.android.ui.BloodifyUiState
import com.bloodify.android.ui.BloodifyViewModel
import com.bloodify.android.ui.NavTab
import com.bloodify.android.ui.screens.*
import com.bloodify.android.ui.theme.BloodifyColors
import com.bloodify.android.ui.theme.BloodifyTheme
import com.bloodify.android.ui.theme.Geist

class MainActivity : ComponentActivity() {
    private val vm: BloodifyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)

        setContent {
            BloodifyTheme {
                BloodifyRoot(vm)
            }
        }
    }
}

@Composable
private fun BloodifyRoot(vm: BloodifyViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    val audioPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        vm.onAudioPermissionResult(results[audioPerm] == true)
    }

    LaunchedEffect(Unit) {
        val hasAudio = ContextCompat.checkSelfPermission(ctx, audioPerm) == PackageManager.PERMISSION_GRANTED
        if (hasAudio) {
            vm.onAudioPermissionResult(true)
        } else {
            val perms = buildList {
                add(audioPerm)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permLauncher.launch(perms)
        }
    }

    val requestAudioPerm = {
        permLauncher.launch(arrayOf(audioPerm))
    }

    val visPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.ensureVisualizerTapActive()
    }

    LaunchedEffect(state.showVisualizer) {
        if (state.showVisualizer) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                vm.ensureVisualizerTapActive()
            } else {
                visPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    BackHandler(enabled = state.showVisualizer || state.showNowPlaying || state.openDetail != null) {
        when {
            state.showVisualizer -> vm.setShowVisualizer(false)
            state.showNowPlaying -> vm.setShowNowPlaying(false)
            state.openDetail != null -> vm.closeDetail()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BloodifyColors.Back)
    ) {
        // Headless 1dp attached WebView hosting Spotify's Widevine Web Playback SDK engine
        AndroidView(
            factory = { context ->
                vm.webPlayerEngine.getOrCreateWebView(context).also { wv ->
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                }
            },
            modifier = Modifier
                .size(1.dp)
                .alpha(0.01f)
        )

        // Main Scaffold (Tabs + Floating Mini-Player + Bottom Nav)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.openDetail != null) {
                    ListDetailScreen(state = state, vm = vm)
                } else {
                    when (state.tab) {
                        NavTab.HOME -> HomeScreen(state, vm, requestAudioPerm)
                        NavTab.SEARCH -> SearchScreen(state, vm)
                        NavTab.LIBRARY -> LibraryScreen(state, vm, requestAudioPerm)
                        NavTab.EQUALIZER -> EqualizerScreen(state, vm)
                        NavTab.SETTINGS -> SettingsScreen(state, vm, requestAudioPerm)
                    }
                }
            }
        }

        // Bottom Dock: Bloodify Mini-Player (with crimson Vein) + Navigation Bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(BloodifyColors.Bar)
                .navigationBarsPadding()
        ) {
            if (state.currentTrack != null) {
                MiniPlayerBar(state = state, vm = vm)
            }
            BloodifyBottomNav(current = state.tab, onSelect = { vm.selectTab(it) })
        }

        // Full-screen Now Playing Sheet
        AnimatedVisibility(
            visible = state.showNowPlaying && state.currentTrack != null,
            enter = slideInVertically(initialOffsetY = { it }),
            exit = slideOutVertically(targetOffsetY = { it })
        ) {
            NowPlayingSheet(
                state = state,
                vm = vm,
                onDismiss = { vm.setShowNowPlaying(false) }
            )
        }

        // Full-screen OpenGL ES 3.00 Blood Visualizer Stage
        AnimatedVisibility(
            visible = state.showVisualizer,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            VisualizerStage(
                state = state,
                vm = vm,
                onClose = { vm.setShowVisualizer(false) }
            )
        }
    }
}

@Composable
private fun MiniPlayerBar(state: BloodifyUiState, vm: BloodifyViewModel) {
    val track = state.currentTrack ?: return
    val progress = if (state.durationMs > 0L) (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF130E10))
            .clickable { vm.setShowNowPlaying(true) }
    ) {
        // Signature Bloodify Vein running edge-to-edge along the top of the player bar
        BloodVeinSlider(
            progress = progress,
            onSeek = {},
            interactive = false,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(BloodifyColors.Raised),
                contentAlignment = Alignment.Center
            ) {
                if (track.coverUrl.isNotBlank()) {
                    AsyncImage(model = track.coverUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.MusicNote, null, tint = BloodifyColors.Faint, modifier = Modifier.size(20.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    track.name,
                    fontFamily = Geist,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.5.sp,
                    color = BloodifyColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    track.artist,
                    fontFamily = Geist,
                    fontSize = 12.sp,
                    color = BloodifyColors.Dim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = { vm.setShowVisualizer(true) },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Rounded.AutoAwesome, "Visualizer", tint = BloodifyColors.Bright, modifier = Modifier.size(20.dp))
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .clickable { vm.togglePlayPause() },
                contentAlignment = Alignment.Center
            ) {
                if (state.isLoadingTrack) {
                    CircularProgressIndicator(color = BloodifyColors.Back, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (state.isPlaying) "Pause" else "Play",
                        tint = BloodifyColors.Back,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BloodifyBottomNav(current: NavTab, onSelect: (NavTab) -> Unit) {
    val items = listOf(
        Triple(NavTab.HOME, "Home", Icons.Rounded.Home),
        Triple(NavTab.SEARCH, "Search", Icons.Rounded.Search),
        Triple(NavTab.LIBRARY, "Library", Icons.Rounded.LibraryMusic),
        Triple(NavTab.EQUALIZER, "EQ", Icons.Rounded.GraphicEq),
        Triple(NavTab.SETTINGS, "Settings", Icons.Rounded.Settings)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(width = 0.5.dp, color = BloodifyColors.Border)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        items.forEach { (tab, label, icon) ->
            val selected = current == tab
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) BloodifyColors.Bright else BloodifyColors.Faint,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = label,
                    fontFamily = Geist,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 10.5.sp,
                    color = if (selected) Color.White else BloodifyColors.Faint
                )
            }
        }
    }
}
