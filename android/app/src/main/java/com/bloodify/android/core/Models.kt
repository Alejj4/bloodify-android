package com.bloodify.android.core

import android.net.Uri

enum class RepeatMode { OFF, ALL, ONE }

enum class PlaybackBackend { NONE, LOCAL, DIRECT_SPOTIFY, WEB_PLAYBACK_SDK, SPOTIFY_CONNECT }

data class TrackItem(
    val uri: String,
    val name: String,
    val artist: String,
    val artistUri: String = "",
    val album: String = "",
    val albumUri: String = "",
    val durationMs: Long = 0L,
    val coverUrl: String = "",
    val localContentUri: Uri? = null,
    val explicit: Boolean = false,
    val hasLyrics: Boolean = false,
    val isLocal: Boolean = false
)

data class CardItem(
    val uri: String,
    val name: String,
    val by: String = "",
    val note: String = "",
    val coverUrl: String = ""
)

data class ShelfItem(
    val uri: String,
    val name: String,
    val owner: String = "",
    val length: Long = 0L,
    val folder: String = "",
    val coverUrl: String = "",
    val canEdit: Boolean = false
)

data class ListDetail(
    val uri: String,
    val name: String,
    val by: String = "",
    val about: String = "",
    val coverUrl: String = "",
    val tracks: List<TrackItem> = emptyList(),
    val albums: List<CardItem> = emptyList()
)

data class SearchResults(
    val songs: List<TrackItem> = emptyList(),
    val albums: List<CardItem> = emptyList(),
    val artists: List<CardItem> = emptyList(),
    val playlists: List<CardItem> = emptyList()
)

data class LyricLine(
    val ms: Long,
    val words: String
)

data class LyricsData(
    val timed: Boolean = false,
    val source: String = "",
    val lines: List<LyricLine> = emptyList()
)

data class VisSlider(
    val name: String,
    val label: String,
    val min: Float,
    val max: Float,
    val step: Float,
    val usual: Float,
    val options: List<String> = emptyList()
)

data class VisInfo(
    val id: String,
    val name: String,
    val about: String,
    val blurs: Boolean,
    val keeps: Boolean,
    val crisp: Boolean,
    val sliders: List<VisSlider> = emptyList()
)

data class ConnectDevice(
    val id: String,
    val name: String,
    val kind: String,
    val active: Boolean,
    val volume: Int,
    val isMe: Boolean
)

data class EqState(
    val enabled: Boolean = false,
    val presetIndex: Int = 0, // 0..11 or -1 for custom
    val preamp: Float = 0f,
    val bands: List<Float> = List(10) { 0f }
)

val EQ_BAND_NAMES = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
val EQ_BAND_HZ = doubleArrayOf(31.25, 62.5, 125.0, 250.0, 500.0, 1000.0, 2000.0, 4000.0, 8000.0, 16000.0)
val EQ_PRESET_NAMES = listOf(
    "Flat", "Bass", "Less bass", "Vocal", "Treble", "Loud",
    "Rock", "Electronic", "Acoustic", "Classical", "Podcast", "Night"
)

fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
}
