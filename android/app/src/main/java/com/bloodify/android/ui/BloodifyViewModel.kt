package com.bloodify.android.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.bloodify.android.audio.BloodifyPlaybackService
import com.bloodify.android.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import kotlin.random.Random

enum class NavTab { HOME, SEARCH, LIBRARY, EQUALIZER, SETTINGS }

data class BloodifyUiState(
    val tab: NavTab = NavTab.HOME,
    val signedInUser: String? = null,
    val signingIn: Boolean = false,
    val authError: String? = null,
    val loadingHome: Boolean = false,
    val loadingLibrary: Boolean = false,

    // Home & Library
    val recent: List<CardItem> = emptyList(),
    val madeForYou: List<CardItem> = emptyList(),
    val newReleases: List<CardItem> = emptyList(),
    val playlists: List<ShelfItem> = emptyList(),
    val savedAlbums: List<CardItem> = emptyList(),
    val savedArtists: List<CardItem> = emptyList(),
    val likedCount: Long = 0L,
    val likedUris: Set<String> = emptySet(),
    val localTracks: List<TrackItem> = emptyList(),
    val hasAudioPermission: Boolean = false,
    val openDetail: ListDetail? = null,
    val loadingDetail: Boolean = false,

    // Search
    val searchQuery: String = "",
    val searching: Boolean = false,
    val searchResults: SearchResults = SearchResults(),

    // Playback & Queue
    val currentTrack: TrackItem? = null,
    val queue: List<TrackItem> = emptyList(),
    val queueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isLoadingTrack: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.OFF,
    val volume: Float = 1.0f,
    val backend: PlaybackBackend = PlaybackBackend.NONE,
    val playbackNotice: String? = null,
    val keyRefusedTrack: TrackItem? = null,

    // Spotify Connect devices & Standalone Web Playback SDK engine
    val connectDevices: List<ConnectDevice> = emptyList(),
    val activeConnectDeviceId: String? = null,
    val connectedAppClientId: String? = null,
    val connectingApp: Boolean = false,
    val appAuthError: String? = null,
    val webEngineReady: Boolean = false,
    val webEngineStatus: String? = null,

    // Lyrics
    val lyrics: LyricsData = LyricsData(),
    val loadingLyrics: Boolean = false,

    // Overlays
    val showNowPlaying: Boolean = false,
    val showVisualizer: Boolean = false,
    val showVisLyrics: Boolean = false,
    val showVisSettings: Boolean = false,
    val showQueueSheet: Boolean = false,
    val showLyricsSheet: Boolean = false,

    // Visualizers
    val visuals: List<VisInfo> = emptyList(),
    val activeVisualIndex: Int = 0,
    val sliderValues: Map<String, Float> = emptyMap(),
    val coverPrimaryColorHex: String = "#E0122F",

    // Equalizer
    val eq: EqState = EqState(),

    // Settings
    val cacheBytes: Long = 0L,
    val coreVersion: Int = 240
)

class BloodifyViewModel(application: Application) : AndroidViewModel(application) {
    private val appCtx: Context = application.applicationContext
    private val _state = MutableStateFlow(BloodifyUiState())
    val state: StateFlow<BloodifyUiState> = _state.asStateFlow()

    private val imageLoader = ImageLoader(appCtx)
    private val localDecoder = LocalAudioDecoder(appCtx) { onTrackNaturallyEnded() }
    private val spotStreamer = SpotifyDirectStreamer(
        onTrackEnded = { onTrackNaturallyEnded() },
        onStreamError = { msg ->
            viewModelScope.launch {
                _state.update { it.copy(playbackNotice = msg, isPlaying = false, isLoadingTrack = false) }
            }
        }
    )
    private val visTap = AudioVisualizerTap()
    private val httpClient = OkHttpClient()

    val webPlayerEngine: SpotifyWebPlayerEngine = SpotifyWebPlayerEngine(
        appContext = appCtx,
        tokenProvider = { force -> fetchBearerTokenSync(force) },
        onReady = { devId ->
            Log.i("BloodifyVM", "Embedded Web Playback SDK ready as device $devId")
            _state.update { it.copy(webEngineReady = true, webEngineStatus = "Widevine DRM Ready") }
        },
        onStateUpdate = { ws ->
            val st = _state.value
            if (st.backend == PlaybackBackend.WEB_PLAYBACK_SDK) {
                webBasePosMs = ws.positionMs
                webStartWallMs = System.currentTimeMillis()
                val prevPlaying = st.isPlaying
                _state.update {
                    it.copy(
                        isPlaying = ws.isPlaying,
                        isLoadingTrack = ws.isLoading && !ws.isPlaying,
                        positionMs = ws.positionMs,
                        durationMs = if (ws.durationMs > 0L) ws.durationMs else it.durationMs
                    )
                }
                if (prevPlaying != ws.isPlaying) {
                    st.currentTrack?.let { tr ->
                        BloodifyPlaybackService.syncNotification(appCtx, tr.name, tr.artist, ws.isPlaying)
                    }
                }
            }
        },
        onTrackEnded = { onTrackNaturallyEnded() },
        onError = { msg ->
            Log.w("BloodifyVM", "Web Playback SDK error: $msg")
            _state.update {
                it.copy(
                    webEngineReady = false,
                    webEngineStatus = msg,
                    playbackNotice = if (it.backend == PlaybackBackend.WEB_PLAYBACK_SDK) "Spotify engine: $msg" else it.playbackNotice
                )
            }
        }
    )

    private var positionTicker: Job? = null
    private var dealerTicker: Job? = null
    private var searchJob: Job? = null
    private var connectStartWallMs: Long = 0L
    private var connectBasePosMs: Long = 0L
    private var webStartWallMs: Long = 0L
    private var webBasePosMs: Long = 0L
    private var webPollTicks: Int = 0

    init {
        BloodifyPlaybackService.onToggle = { togglePlayPause() }
        BloodifyPlaybackService.onNext = { nextTrack() }
        BloodifyPlaybackService.onPrev = { prevTrack() }

        BloodifyNative.audioStart()
        val ver = BloodifyNative.coreVersion()
        val visList = parseVisList(BloodifyNative.visListJson())
        _state.update { it.copy(visuals = visList, coreVersion = ver) }

        startPositionTicker()
        startDealerTicker()
        checkExistingSession()
        refreshCacheSize()
    }

    override fun onCleared() {
        super.onCleared()
        positionTicker?.cancel()
        dealerTicker?.cancel()
        localDecoder.stop()
        spotStreamer.stop()
        visTap.stop()
        webPlayerEngine.destroy()
        BloodifyNative.audioStop()
    }

    fun ensureVisualizerTapActive() {
        val b = _state.value.backend
        if ((b == PlaybackBackend.WEB_PLAYBACK_SDK || b == PlaybackBackend.SPOTIFY_CONNECT) && _state.value.isPlaying) {
            visTap.start()
        }
    }

    private fun startPositionTicker() {
        positionTicker?.cancel()
        positionTicker = viewModelScope.launch {
            while (isActive) {
                delay(250)
                val st = _state.value
                if (!st.isPlaying || st.currentTrack == null) continue
                when (st.backend) {
                    PlaybackBackend.LOCAL, PlaybackBackend.DIRECT_SPOTIFY -> {
                        val frames = BloodifyNative.audioPlayedFrames()
                        val ms = (frames * 1000L) / 44100L
                        _state.update { it.copy(positionMs = ms.coerceAtMost(it.durationMs.coerceAtLeast(ms))) }
                    }
                    PlaybackBackend.WEB_PLAYBACK_SDK -> {
                        val elapsed = (System.currentTimeMillis() - webStartWallMs).coerceAtLeast(0L)
                        val ms = (webBasePosMs + elapsed).coerceAtMost(st.durationMs.coerceAtLeast(1L))
                        _state.update { it.copy(positionMs = ms) }
                        webPollTicks++
                        if (webPollTicks % 8 == 0) {
                            webPlayerEngine.pollState()
                        }
                    }
                    PlaybackBackend.SPOTIFY_CONNECT -> {
                        val elapsed = (System.currentTimeMillis() - connectStartWallMs).coerceAtLeast(0L)
                        val ms = (connectBasePosMs + elapsed).coerceAtMost(st.durationMs.coerceAtLeast(1L))
                        _state.update { it.copy(positionMs = ms) }
                    }
                    PlaybackBackend.NONE -> {}
                }
            }
        }
    }

    // Continuously pumps Blood librespot's Dealer WebSocket so Spotify Connect devices stay discovered live.
    private fun startDealerTicker() {
        dealerTicker?.cancel()
        dealerTicker = viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(2000)
                if (_state.value.signedInUser != null) {
                    refreshDevicesSync()
                }
            }
        }
    }

    private fun checkExistingSession() {
        viewModelScope.launch(Dispatchers.IO) {
            val res = rpcJson(JSONObject().put("op", "signed_in_as"))
            val user = res.optString("user", "")
            if (user.isNotBlank()) {
                _state.update { it.copy(signedInUser = user, loadingHome = true, loadingLibrary = true) }
                val open = rpcJson(JSONObject().put("op", "open_session"))
                if (open.optBoolean("ok", false)) {
                    refreshAppStatusSync()
                    loadHomeAndLibrary()
                } else {
                    _state.update { it.copy(loadingHome = false, loadingLibrary = false, authError = open.optString("error")) }
                }
            }
        }
    }

    fun onAudioPermissionResult(granted: Boolean) {
        _state.update { it.copy(hasAudioPermission = granted) }
        if (granted) scanLocalMusic()
    }

    fun scanLocalMusic() {
        viewModelScope.launch {
            val tracks = LocalMusicScanner.scanDeviceAudio(appCtx)
            _state.update { it.copy(localTracks = tracks, hasAudioPermission = true) }
        }
    }

    fun selectTab(tab: NavTab) {
        _state.update { it.copy(tab = tab, openDetail = null) }
        if (tab == NavTab.SETTINGS) refreshCacheSize()
    }

    fun closeDetail() {
        _state.update { it.copy(openDetail = null) }
    }

    fun openLocalSongsDetail() {
        val tracks = _state.value.localTracks
        _state.update {
            it.copy(
                tab = NavTab.LIBRARY,
                openDetail = ListDetail(
                    uri = "bloodify:local",
                    name = "On This Phone",
                    by = "${tracks.size} local songs",
                    about = "Played offline through Blood 10-band EQ, Blood Ear & AAudio",
                    tracks = tracks
                )
            )
        }
    }

    fun openLikedSongsDetail() {
        _state.update { it.copy(loadingDetail = true, openDetail = ListDetail("bloodify:liked", "Liked Songs", "Loading…")) }
        viewModelScope.launch(Dispatchers.IO) {
            val res = rpcJson(JSONObject().put("op", "liked"))
            val detail = parseListDetail(res, "Liked Songs")
            val likedSet = detail.tracks.map { it.uri }.toSet()
            _state.update { it.copy(loadingDetail = false, openDetail = detail, likedUris = it.likedUris + likedSet) }
        }
    }

    fun openSpotifyCard(uri: String, fallbackName: String = "", fallbackCover: String = "") {
        val op = when {
            uri.startsWith("spotify:playlist:") -> "playlist"
            uri.startsWith("spotify:album:") -> "album"
            uri.startsWith("spotify:artist:") -> "artist"
            else -> return
        }
        _state.update {
            it.copy(
                loadingDetail = true,
                openDetail = ListDetail(uri = uri, name = fallbackName.ifBlank { "Loading…" }, coverUrl = fallbackCover)
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = rpcJson(JSONObject().put("op", op).put("uri", uri))
            val detail = parseListDetail(res, fallbackName)
            _state.update { it.copy(loadingDetail = false, openDetail = detail) }
        }
    }

    // ---- Spotify OAuth via Chrome Custom Tabs -> Blood PKCE loopback

    fun signInWithSpotify(activityContext: Context) {
        if (_state.value.signingIn) return
        _state.update { it.copy(signingIn = true, authError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val begin = rpcJson(JSONObject().put("op", "login_begin"))
            val url = begin.optString("url", "")
            if (!begin.optBoolean("ok", false) || url.isBlank()) {
                _state.update { it.copy(signingIn = false, authError = begin.optString("error", "Could not start sign-in")) }
                return@launch
            }
            withContext(Dispatchers.Main) {
                try {
                    val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
                    customTabs.launchUrl(activityContext, Uri.parse(url))
                } catch (_: Exception) {
                    val browser = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    activityContext.startActivity(browser)
                }
            }
            val waited = rpcJson(JSONObject().put("op", "login_wait"))
            if (waited.optBoolean("ok", false)) {
                val user = waited.optString("user", "Spotify User")
                _state.update { it.copy(signingIn = false, signedInUser = user, authError = null, loadingHome = true, loadingLibrary = true) }
                refreshAppStatusSync()
                loadHomeAndLibrary()
            } else {
                _state.update { it.copy(signingIn = false, authError = waited.optString("error", "Sign-in cancelled")) }
            }
        }
    }

    fun cancelSignIn() {
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", "login_cancel"))
            _state.update { it.copy(signingIn = false) }
        }
    }

    fun signOut() {
        stopPlaybackInternal()
        webPlayerEngine.disconnect()
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", "sign_out"))
            _state.update {
                it.copy(
                    signedInUser = null,
                    connectedAppClientId = null,
                    webEngineReady = false,
                    webEngineStatus = null,
                    recent = emptyList(),
                    madeForYou = emptyList(),
                    newReleases = emptyList(),
                    playlists = emptyList(),
                    savedAlbums = emptyList(),
                    savedArtists = emptyList(),
                    likedCount = 0L,
                    likedUris = emptySet(),
                    connectDevices = emptyList(),
                    openDetail = null
                )
            }
        }
    }

    private fun refreshAppStatusSync() {
        val st = rpcJson(JSONObject().put("op", "app_status"))
        val cid = st.optString("client_id", "").ifBlank { null }
        _state.update {
            it.copy(
                connectedAppClientId = cid,
                webEngineStatus = if (cid != null) "Initializing Widevine…" else null
            )
        }
        if (cid != null) {
            webPlayerEngine.start()
        }
    }

    fun connectSpotifyApp(activityContext: Context, clientId: String, port: Int = 8989, path: String = "/login") {
        val clean = clientId.trim().lowercase()
        if (clean.length != 32 || !clean.all { it in '0'..'9' || it in 'a'..'f' }) {
            _state.update { it.copy(appAuthError = "Client ID must be 32 hex characters (0-9, a-f)") }
            return
        }
        if (_state.value.connectingApp) return
        _state.update { it.copy(connectingApp = true, appAuthError = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val begin = rpcJson(
                JSONObject()
                    .put("op", "app_login_begin")
                    .put("query", clean)
                    .put("val", port)
                    .put("uri", path)
            )
            val url = begin.optString("url", "")
            if (!begin.optBoolean("ok", false) || url.isBlank()) {
                _state.update {
                    it.copy(connectingApp = false, appAuthError = begin.optString("error", "Could not start app sign-in"))
                }
                return@launch
            }
            withContext(Dispatchers.Main) {
                try {
                    val customTabs = CustomTabsIntent.Builder().setShowTitle(true).build()
                    customTabs.launchUrl(activityContext, Uri.parse(url))
                } catch (_: Exception) {
                    val browser = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    activityContext.startActivity(browser)
                }
            }
            val waited = rpcJson(JSONObject().put("op", "app_login_wait"))
            if (waited.optBoolean("ok", false)) {
                val cid = waited.optString("client_id", clean)
                _state.update {
                    it.copy(
                        connectingApp = false,
                        connectedAppClientId = cid,
                        appAuthError = null,
                        webEngineReady = false,
                        webEngineStatus = "Initializing Widevine…"
                    )
                }
                webPlayerEngine.restart()
            } else {
                _state.update {
                    it.copy(connectingApp = false, appAuthError = waited.optString("error", "Authorization cancelled"))
                }
            }
        }
    }

    fun cancelAppConnect() {
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", "login_cancel"))
            _state.update { it.copy(connectingApp = false) }
        }
    }

    fun disconnectSpotifyApp() {
        if (_state.value.backend == PlaybackBackend.WEB_PLAYBACK_SDK) {
            stopPlaybackInternal()
            _state.update { it.copy(backend = PlaybackBackend.NONE, isPlaying = false) }
        }
        webPlayerEngine.disconnect()
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", "app_disconnect"))
            _state.update {
                it.copy(
                    connectedAppClientId = null,
                    webEngineReady = false,
                    webEngineStatus = null,
                    appAuthError = null
                )
            }
        }
    }

    fun restartWebEngine() {
        if (_state.value.connectedAppClientId != null) {
            _state.update { it.copy(webEngineReady = false, webEngineStatus = "Reconnecting Widevine…") }
            webPlayerEngine.restart()
        }
    }

    fun loadHomeAndLibrary() {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(loadingHome = true, loadingLibrary = true) }
            val home = rpcJson(JSONObject().put("op", "home"))
            if (home.optBoolean("ok", false)) {
                _state.update {
                    it.copy(
                        loadingHome = false,
                        recent = parseCards(home.optJSONArray("recent")),
                        madeForYou = parseCards(home.optJSONArray("made_for_you")),
                        newReleases = parseCards(home.optJSONArray("new_releases"))
                    )
                }
            } else {
                _state.update { it.copy(loadingHome = false) }
            }

            val lib = rpcJson(JSONObject().put("op", "library"))
            if (lib.optBoolean("ok", false)) {
                _state.update {
                    it.copy(
                        loadingLibrary = false,
                        playlists = parseShelves(lib.optJSONArray("playlists")),
                        savedAlbums = parseCards(lib.optJSONArray("albums")),
                        savedArtists = parseCards(lib.optJSONArray("artists")),
                        likedCount = lib.optLong("liked_count", 0L)
                    )
                }
            } else {
                _state.update { it.copy(loadingLibrary = false) }
            }
            refreshDevices()
        }
    }

    fun refreshDevices() {
        viewModelScope.launch(Dispatchers.IO) {
            val res = rpcJson(JSONObject().put("op", "devices"))
            if (res.optBoolean("ok", false)) {
                val arr = res.optJSONArray("devices")
                val devs = ArrayList<ConnectDevice>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        devs.add(
                            ConnectDevice(
                                id = o.optString("id"),
                                name = o.optString("name"),
                                kind = o.optString("kind"),
                                active = o.optBoolean("active"),
                                volume = o.optInt("volume"),
                                isMe = o.optBoolean("is_me")
                            )
                        )
                    }
                }
                val activeId = devs.firstOrNull { it.active }?.id ?: devs.firstOrNull()?.id
                _state.update { it.copy(connectDevices = devs, activeConnectDeviceId = activeId) }
            }
        }
    }

    // ---- Search

    fun updateSearchQuery(q: String) {
        _state.update { it.copy(searchQuery = q) }
        searchJob?.cancel()
        if (q.isBlank()) {
            _state.update { it.copy(searching = false, searchResults = SearchResults()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(280)
            // Always match local songs instantaneously, plus Spotify search when signed in!
            val localMatches = _state.value.localTracks.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.album.contains(q, ignoreCase = true)
            }
            if (_state.value.signedInUser == null) {
                _state.update { it.copy(searching = false, searchResults = SearchResults(songs = localMatches)) }
                return@launch
            }
            _state.update { it.copy(searching = true) }
            val res = withContext(Dispatchers.IO) {
                rpcJson(JSONObject().put("op", "search").put("query", q))
            }
            if (res.optBoolean("ok", false)) {
                val spotSongs = parseTracks(res.optJSONArray("songs"))
                _state.update {
                    it.copy(
                        searching = false,
                        searchResults = SearchResults(
                            songs = spotSongs + localMatches,
                            albums = parseCards(res.optJSONArray("albums")),
                            artists = parseCards(res.optJSONArray("artists")),
                            playlists = parseCards(res.optJSONArray("playlists"))
                        )
                    )
                }
            } else {
                _state.update { it.copy(searching = false, searchResults = SearchResults(songs = localMatches)) }
            }
        }
    }

    // ---- Playback control

    fun playFromList(tracks: List<TrackItem>, index: Int, shuffled: Boolean = false) {
        if (tracks.isEmpty()) return
        val startIdx = if (shuffled) Random.nextInt(tracks.size) else index.coerceIn(0, tracks.lastIndex)
        _state.update {
            it.copy(
                queue = tracks,
                queueIndex = startIdx,
                shuffle = shuffled || it.shuffle,
                playbackNotice = null,
                keyRefusedTrack = null
            )
        }
        playTrackInternal(tracks[startIdx])
    }

    fun playSingleTrack(track: TrackItem) {
        playFromList(listOf(track), 0, shuffled = false)
    }

    fun addToQueue(track: TrackItem) {
        _state.update { st ->
            if (st.queue.isEmpty()) st.copy(queue = listOf(track), queueIndex = 0)
            else st.copy(queue = st.queue + track)
        }
    }

    private fun stopPlaybackInternal() {
        if (_state.value.backend == PlaybackBackend.WEB_PLAYBACK_SDK) {
            webPlayerEngine.pause()
        }
        localDecoder.stop()
        spotStreamer.stop()
        visTap.stop()
        BloodifyNative.audioSetPlaying(false)
        BloodifyNative.audioClearPcm()
        BloodifyNative.audioResetPlayedFrames(0L)
        BloodifyNative.visForget()
    }

    private fun playTrackInternal(track: TrackItem) {
        stopPlaybackInternal()
        _state.update {
            it.copy(
                currentTrack = track,
                isLoadingTrack = true,
                isPlaying = false,
                positionMs = 0L,
                durationMs = track.durationMs,
                lyrics = LyricsData(),
                playbackNotice = null,
                keyRefusedTrack = null
            )
        }

        extractCoverArtAndTokens(track)

        if (track.isLocal && track.localContentUri != null) {
            BloodifyNative.audioSetGainDb(0f)
            BloodifyNative.eqSettle()
            BloodifyNative.audioSetPlaying(true)
            localDecoder.start(track.localContentUri, 0L)
            _state.update {
                it.copy(
                    backend = PlaybackBackend.LOCAL,
                    isLoadingTrack = false,
                    isPlaying = true
                )
            }
            BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, true)
            return
        }

        // Spotify track -> Try native Blood 320 kbps Ogg Vorbis streaming first!
        viewModelScope.launch(Dispatchers.IO) {
            loadLyricsForTrack(track)
            val opened = rpcJson(JSONObject().put("op", "song_open").put("uri", track.uri))
            if (opened.optBoolean("ok", false)) {
                val gainDb = opened.optDouble("gain_db", 0.0).toFloat()
                BloodifyNative.audioSetGainDb(gainDb)
                BloodifyNative.eqSettle()
                BloodifyNative.audioSetPlaying(true)
                spotStreamer.start(0L)
                _state.update {
                    it.copy(
                        backend = PlaybackBackend.DIRECT_SPOTIFY,
                        isLoadingTrack = false,
                        isPlaying = true,
                        playbackNotice = null,
                        keyRefusedTrack = null
                    )
                }
                BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, true)
                return@launch
            }

            val kind = opened.optString("error_kind", "error")
            if (kind == "key_refused") {
                // 1) Primary standalone path: Bloodify's embedded Spotify Web Playback SDK (Widevine DRM)
                if (!_state.value.connectedAppClientId.isNullOrBlank()) {
                    if (startEmbeddedWebPlayerTrack(track)) {
                        return@launch
                    }
                }

                // 2) Secondary fallback: external Spotify Connect devices if available
                repeat(4) {
                    refreshDevicesSync()
                    if (_state.value.connectDevices.isNotEmpty()) return@repeat
                    delay(300)
                }
                val selfWebId = webPlayerEngine.deviceId
                val targetId = _state.value.connectDevices.firstOrNull { it.id != selfWebId && it.kind == "phone" }?.id
                    ?: _state.value.connectDevices.firstOrNull { it.id != selfWebId }?.id
                if (!targetId.isNullOrBlank()) {
                    val ok = startSpotifyConnectTrack(targetId, track)
                    if (ok) return@launch
                }
                val notice = if (_state.value.connectedAppClientId.isNullOrBlank()) {
                    "Spotify blocks direct librespot keys on this account. Connect your Spotify App Client ID once in Settings to play independently inside Bloodify (no Spotify app needed)."
                } else {
                    val detailErr = webPlayerEngine.lastError?.let { " ($it)" } ?: ""
                    "Could not start embedded Spotify engine$detailErr. Check Web Playback SDK is enabled on your Spotify App, or tap 'Play via Spotify app'."
                }
                _state.update {
                    it.copy(
                        backend = PlaybackBackend.NONE,
                        isLoadingTrack = false,
                        isPlaying = false,
                        keyRefusedTrack = track,
                        playbackNotice = notice
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        backend = PlaybackBackend.NONE,
                        isLoadingTrack = false,
                        isPlaying = false,
                        playbackNotice = opened.optString("error", "Could not open track")
                    )
                }
            }
        }
    }

    private fun fetchBearerTokenSync(forceRefresh: Boolean): String? {
        val res = rpcJson(JSONObject().put("op", "access_token").put("val", if (forceRefresh) 1 else 0))
        if (!res.optBoolean("ok", false)) return null
        return res.optString("token", "").ifBlank { null }
    }

    private suspend fun startEmbeddedWebPlayerTrack(track: TrackItem): Boolean {
        val webDevId = webPlayerEngine.ensureReady(timeoutMs = 15_000L)
        if (webDevId.isNullOrBlank()) {
            Log.w("BloodifyVM", "Embedded Web Playback SDK did not become ready: ${webPlayerEngine.lastError}")
            return false
        }
        webPlayerEngine.notifyTrackStarting(track.uri)
        webPlayerEngine.setVolume(_state.value.volume)

        // 1) Primary official Spotify Web API play command targeting our embedded Widevine Web SDK device
        var started = false
        for (attempt in 0 until 3) {
            if (playViaWebApiFallback(webDevId, track.uri)) {
                started = true
                Log.i("BloodifyVM", "Started ${track.name} on embedded Web SDK device $webDevId via Web API")
                break
            }
            delay(450)
        }

        // 2) Fallback: Blood librespot Connect command
        if (!started) {
            val req = JSONObject()
                .put("op", "connect_play")
                .put("device_id", webDevId)
                .put("uri", track.uri)
                .put("songs", JSONArray().put(track.uri))
            val res = rpcJson(req)
            if (res.optBoolean("ok", false)) {
                started = true
                Log.i("BloodifyVM", "Started ${track.name} on embedded Web SDK device $webDevId via librespot Connect")
            } else {
                Log.w("BloodifyVM", "connect_play fallback failed: ${res.optString("error")}")
            }
        }

        if (!started) return false

        webBasePosMs = 0L
        webStartWallMs = System.currentTimeMillis()
        webPollTicks = 0
        visTap.start()
        _state.update {
            it.copy(
                backend = PlaybackBackend.WEB_PLAYBACK_SDK,
                isLoadingTrack = false,
                isPlaying = true,
                keyRefusedTrack = null,
                playbackNotice = null
            )
        }
        BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, true)
        return true
    }

    private fun playViaWebApiFallback(deviceId: String, trackUri: String): Boolean {
        val tok = fetchBearerTokenSync(false) ?: return false
        return try {
            val bodyJson = JSONObject().put("uris", JSONArray().put(trackUri)).toString()
            val req = Request.Builder()
                .url("https://api.spotify.com/v1/me/player/play?device_id=$deviceId")
                .header("Authorization", "Bearer $tok")
                .put(bodyJson.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                Log.i("BloodifyVM", "Web API /me/player/play status=${resp.code}")
                resp.isSuccessful
            }
        } catch (e: Exception) {
            Log.w("BloodifyVM", "Web API /me/player/play error: ${e.message}")
            false
        }
    }

    private fun refreshDevicesSync() {
        val res = rpcJson(JSONObject().put("op", "devices"))
        if (res.optBoolean("ok", false)) {
            val arr = res.optJSONArray("devices")
            val devs = ArrayList<ConnectDevice>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    devs.add(
                        ConnectDevice(
                            id = o.optString("id"),
                            name = o.optString("name"),
                            kind = o.optString("kind"),
                            active = o.optBoolean("active"),
                            volume = o.optInt("volume"),
                            isMe = o.optBoolean("is_me")
                        )
                    )
                }
            }
            val activeId = devs.firstOrNull { it.active }?.id ?: devs.firstOrNull()?.id
            _state.update { it.copy(connectDevices = devs, activeConnectDeviceId = activeId) }
        }
    }

    private fun startSpotifyConnectTrack(deviceId: String, track: TrackItem): Boolean {
        val songsArr = JSONArray().put(track.uri)
        val req = JSONObject()
            .put("op", "connect_play")
            .put("device_id", deviceId)
            .put("uri", track.uri)
            .put("songs", songsArr)
        val res = rpcJson(req)
        if (res.optBoolean("ok", false)) {
            connectStartWallMs = System.currentTimeMillis()
            connectBasePosMs = 0L
            visTap.start()
            val devName = _state.value.connectDevices.firstOrNull { it.id == deviceId }?.name ?: "Spotify Connect"
            _state.update {
                it.copy(
                    backend = PlaybackBackend.SPOTIFY_CONNECT,
                    isLoadingTrack = false,
                    isPlaying = true,
                    keyRefusedTrack = null,
                    playbackNotice = "Playing via Spotify Connect ($devName)"
                )
            }
            BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, true)
            return true
        }
        return false
    }

    fun playOnConnectDevice(deviceId: String, track: TrackItem) {
        viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(activeConnectDeviceId = deviceId) }
            startSpotifyConnectTrack(deviceId, track)
        }
    }

    fun playViaSpotifyAppFallback(context: Context, track: TrackItem) {
        viewModelScope.launch(Dispatchers.IO) {
            refreshDevicesSync()
            val devId = _state.value.activeConnectDeviceId
            if (!devId.isNullOrBlank() && startSpotifyConnectTrack(devId, track)) {
                return@launch
            }
            // Open Spotify Android app directly on the track URI so Spotify activates as Connect target
            withContext(Dispatchers.Main) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(track.uri)).apply {
                        setPackage("com.spotify.music")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    val webId = track.uri.substringAfterLast(':')
                    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://open.spotify.com/track/$webId"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(web)
                }
            }
        }
    }

    fun togglePlayPause() {
        val st = _state.value
        val track = st.currentTrack ?: return
        val nextPlaying = !st.isPlaying
        when (st.backend) {
            PlaybackBackend.LOCAL, PlaybackBackend.DIRECT_SPOTIFY -> {
                BloodifyNative.audioSetPlaying(nextPlaying)
                _state.update { it.copy(isPlaying = nextPlaying) }
                BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, nextPlaying)
            }
            PlaybackBackend.WEB_PLAYBACK_SDK -> {
                if (nextPlaying) {
                    webStartWallMs = System.currentTimeMillis()
                    webPlayerEngine.resume()
                    visTap.start()
                } else {
                    webBasePosMs = st.positionMs
                    webPlayerEngine.pause()
                }
                _state.update { it.copy(isPlaying = nextPlaying) }
                BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, nextPlaying)
            }
            PlaybackBackend.SPOTIFY_CONNECT -> {
                val devId = st.activeConnectDeviceId ?: return
                if (nextPlaying) {
                    connectStartWallMs = System.currentTimeMillis()
                } else {
                    connectBasePosMs = st.positionMs
                }
                _state.update { it.copy(isPlaying = nextPlaying) }
                viewModelScope.launch(Dispatchers.IO) {
                    rpcJson(
                        JSONObject().put("op", "connect_cmd")
                            .put("device_id", devId)
                            .put("cmd", if (nextPlaying) "resume" else "pause")
                    )
                }
                BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, nextPlaying)
            }
            PlaybackBackend.NONE -> playTrackInternal(track)
        }
    }

    fun seekTo(fraction: Float) {
        val st = _state.value
        val dur = st.durationMs.coerceAtLeast(1L)
        val ms = (fraction.coerceIn(0f, 1f) * dur).toLong()
        _state.update { it.copy(positionMs = ms) }
        when (st.backend) {
            PlaybackBackend.LOCAL -> localDecoder.seekTo(ms)
            PlaybackBackend.DIRECT_SPOTIFY -> spotStreamer.seekTo(ms)
            PlaybackBackend.WEB_PLAYBACK_SDK -> {
                webBasePosMs = ms
                webStartWallMs = System.currentTimeMillis()
                webPlayerEngine.seek(ms)
            }
            PlaybackBackend.SPOTIFY_CONNECT -> {
                connectBasePosMs = ms
                connectStartWallMs = System.currentTimeMillis()
                val devId = st.activeConnectDeviceId ?: return
                viewModelScope.launch(Dispatchers.IO) {
                    rpcJson(
                        JSONObject().put("op", "connect_cmd")
                            .put("device_id", devId)
                            .put("cmd", "seek")
                            .put("val", ms)
                    )
                }
            }
            PlaybackBackend.NONE -> {}
        }
    }

    fun nextTrack() {
        val st = _state.value
        if (st.queue.isEmpty()) return
        val nextIdx = when {
            st.shuffle && st.queue.size > 1 -> {
                var r = Random.nextInt(st.queue.size)
                if (r == st.queueIndex) r = (r + 1) % st.queue.size
                r
            }
            st.queueIndex + 1 < st.queue.size -> st.queueIndex + 1
            st.repeat == RepeatMode.ALL -> 0
            else -> return
        }
        _state.update { it.copy(queueIndex = nextIdx) }
        playTrackInternal(st.queue[nextIdx])
    }

    fun prevTrack() {
        val st = _state.value
        if (st.positionMs > 3500L) {
            seekTo(0f)
            return
        }
        if (st.queue.isEmpty()) return
        val prevIdx = if (st.queueIndex > 0) st.queueIndex - 1 else if (st.repeat == RepeatMode.ALL) st.queue.lastIndex else 0
        _state.update { it.copy(queueIndex = prevIdx) }
        playTrackInternal(st.queue[prevIdx])
    }

    private fun onTrackNaturallyEnded() {
        viewModelScope.launch(Dispatchers.Main) {
            val st = _state.value
            if (st.repeat == RepeatMode.ONE && st.currentTrack != null) {
                playTrackInternal(st.currentTrack)
            } else {
                nextTrack()
            }
        }
    }

    fun toggleShuffle() = _state.update { it.copy(shuffle = !it.shuffle) }

    fun cycleRepeat() = _state.update {
        val next = when (it.repeat) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        it.copy(repeat = next)
    }

    fun setVolume(vol: Float) {
        val v = vol.coerceIn(0f, 1f)
        BloodifyNative.audioSetVolume(v)
        webPlayerEngine.setVolume(v)
        _state.update { it.copy(volume = v) }
    }

    fun toggleLikeCurrent() {
        val track = _state.value.currentTrack ?: return
        if (track.isLocal || _state.value.signedInUser == null) return
        val isLiked = _state.value.likedUris.contains(track.uri)
        _state.update {
            val next = if (isLiked) it.likedUris - track.uri else it.likedUris + track.uri
            it.copy(likedUris = next)
        }
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", if (isLiked) "unlike" else "like").put("uri", track.uri))
        }
    }

    private suspend fun loadLyricsForTrack(track: TrackItem) {
        _state.update { it.copy(loadingLyrics = true) }
        val res = rpcJson(JSONObject().put("op", "lyrics").put("uri", track.uri))
        val lines = ArrayList<LyricLine>()
        val arr = res.optJSONArray("lines")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                lines.add(LyricLine(o.optLong("ms", 0L), o.optString("words", "")))
            }
        }
        _state.update {
            it.copy(
                loadingLyrics = false,
                lyrics = LyricsData(
                    timed = res.optBoolean("timed", false),
                    source = res.optString("source", ""),
                    lines = lines
                )
            )
        }
    }

    private fun extractCoverArtAndTokens(track: TrackItem) {
        if (track.coverUrl.isBlank()) {
            BloodifyNative.visSetTokensJson("[]")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val req = ImageRequest.Builder(appCtx)
                    .data(track.coverUrl)
                    .size(128, 128)
                    .allowHardware(false)
                    .build()
                val result = imageLoader.execute(req)
                val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                if (bmp != null) {
                    BloodifyPlaybackService.syncNotification(appCtx, track.name, track.artist, _state.value.isPlaying, bmp)
                    val rgbaBmp = if (bmp.config != Bitmap.Config.ARGB_8888) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
                    val buf = ByteBuffer.allocate(rgbaBmp.byteCount)
                    rgbaBmp.copyPixelsToBuffer(buf)
                    val tokensJson = BloodifyNative.visCoverTokensJson(buf.array())
                    if (tokensJson.isNotBlank()) {
                        BloodifyNative.visSetTokensJson(tokensJson)
                        val arr = JSONArray(tokensJson)
                        for (i in 0 until arr.length()) {
                            val o = arr.getJSONObject(i)
                            if (o.optString("name") == "--cover-1") {
                                _state.update { it.copy(coverPrimaryColorHex = o.optString("value", "#E0122F")) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    // ---- Overlays & Visualizer controls

    fun setShowNowPlaying(show: Boolean) = _state.update { it.copy(showNowPlaying = show) }
    fun setShowVisualizer(show: Boolean) = _state.update { it.copy(showVisualizer = show, showVisSettings = false) }
    fun toggleVisLyrics() = _state.update { it.copy(showVisLyrics = !it.showVisLyrics) }
    fun toggleVisSettings() = _state.update { it.copy(showVisSettings = !it.showVisSettings) }
    fun setShowQueueSheet(show: Boolean) = _state.update { it.copy(showQueueSheet = show) }
    fun setShowLyricsSheet(show: Boolean) = _state.update { it.copy(showLyricsSheet = show) }

    fun selectVisualizer(index: Int) {
        val list = _state.value.visuals
        if (list.isEmpty()) return
        val idx = ((index % list.size) + list.size) % list.size
        val vis = list[idx]
        _state.update { it.copy(activeVisualIndex = idx) }
        BloodifyNative.visSelect(vis.id, false)
        pushCurrentVisualSliders(vis)
    }

    fun updateVisSlider(visId: String, sliderName: String, value: Float) {
        val key = "$visId/$sliderName"
        _state.update { it.copy(sliderValues = it.sliderValues + (key to value)) }
        val vis = _state.value.visuals.firstOrNull { it.id == visId } ?: return
        pushCurrentVisualSliders(vis)
    }

    fun resetVisSliders(visId: String) {
        _state.update { st ->
            st.copy(sliderValues = st.sliderValues.filterKeys { !it.startsWith("$visId/") })
        }
        val vis = _state.value.visuals.firstOrNull { it.id == visId } ?: return
        pushCurrentVisualSliders(vis)
    }

    private fun pushCurrentVisualSliders(vis: VisInfo) {
        val arr = JSONArray()
        val vals = _state.value.sliderValues
        for (sl in vis.sliders) {
            val v = vals["${vis.id}/${sl.name}"] ?: sl.usual
            val strVal = if (sl.options.isNotEmpty() && sl.name != "__cover") {
                val idx = v.toInt().coerceIn(0, sl.options.lastIndex)
                sl.options[idx]
            } else if (sl.name == "__cover") {
                if (v >= 0.5f) "1" else "0"
            } else {
                v.toString()
            }
            arr.put(JSONObject().put("name", sl.name).put("value", strVal))
        }
        BloodifyNative.visSetSlidersJson(arr.toString())
    }

    // ---- Equalizer (powered directly by Blood `sound.Eq`)

    fun setEqEnabled(enabled: Boolean) {
        BloodifyNative.eqSetEnabled(enabled)
        _state.update { it.copy(eq = it.eq.copy(enabled = enabled)) }
    }

    fun setEqPreset(index: Int) {
        val vals = BloodifyNative.eqPresetValues(index)
        if (vals.size >= 11) {
            val pre = vals[0].toFloat()
            val bands = (0 until 10).map { vals[it + 1].toFloat() }
            BloodifyNative.eqSetPreset(index)
            if (!_state.value.eq.enabled) BloodifyNative.eqSetEnabled(true)
            _state.update {
                it.copy(eq = EqState(enabled = true, presetIndex = index, preamp = pre, bands = bands))
            }
        }
    }

    fun setEqBand(band: Int, db: Float) {
        val clamped = db.coerceIn(-12f, 12f)
        BloodifyNative.eqSetBand(band, clamped.toDouble())
        if (!_state.value.eq.enabled) BloodifyNative.eqSetEnabled(true)
        _state.update { st ->
            val next = st.eq.bands.toMutableList()
            next[band] = clamped
            st.copy(eq = st.eq.copy(enabled = true, presetIndex = -1, bands = next))
        }
    }

    fun setEqPreamp(db: Float) {
        val clamped = db.coerceIn(-12f, 12f)
        BloodifyNative.eqSetPreamp(clamped.toDouble())
        if (!_state.value.eq.enabled) BloodifyNative.eqSetEnabled(true)
        _state.update { st ->
            st.copy(eq = st.eq.copy(enabled = true, presetIndex = -1, preamp = clamped))
        }
    }

    fun eqCurveResponseDb(hz: Double): Float {
        val eq = _state.value.eq
        val bands = DoubleArray(10) { eq.bands[it].toDouble() }
        return (BloodifyNative.eqResponseDb(eq.preamp.toDouble(), bands, hz) - eq.preamp).toFloat()
    }

    // ---- Cache management

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val res = rpcJson(JSONObject().put("op", "cache_size"))
            _state.update { it.copy(cacheBytes = res.optLong("value", 0L)) }
        }
    }

    fun clearSongCache() {
        viewModelScope.launch(Dispatchers.IO) {
            rpcJson(JSONObject().put("op", "cache_clear"))
            _state.update { it.copy(cacheBytes = 0L) }
        }
    }

    // ---- JSON helpers

    private fun rpcJson(obj: JSONObject): JSONObject {
        val raw = BloodifyNative.spotRpc(obj.toString())
        return try {
            if (raw.isBlank()) JSONObject().put("ok", false) else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject().put("ok", false).put("error", "invalid response")
        }
    }

    private fun parseVisList(json: String): List<VisInfo> {
        val out = ArrayList<VisInfo>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sliders = ArrayList<VisSlider>()
                val sArr = o.optJSONArray("sliders")
                if (sArr != null) {
                    for (j in 0 until sArr.length()) {
                        val s = sArr.getJSONObject(j)
                        val opts = ArrayList<String>()
                        val oArr = s.optJSONArray("options")
                        if (oArr != null) {
                            for (k in 0 until oArr.length()) opts.add(oArr.getString(k))
                        }
                        sliders.add(
                            VisSlider(
                                name = s.optString("name"),
                                label = s.optString("label"),
                                min = s.optDouble("min", 0.0).toFloat(),
                                max = s.optDouble("max", 1.0).toFloat(),
                                step = s.optDouble("step", 0.05).toFloat(),
                                usual = s.optDouble("usual", 0.0).toFloat(),
                                options = opts
                            )
                        )
                    }
                }
                out.add(
                    VisInfo(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        about = o.optString("about"),
                        blurs = o.optBoolean("blurs"),
                        keeps = o.optBoolean("keeps"),
                        crisp = o.optBoolean("crisp"),
                        sliders = sliders
                    )
                )
            }
        } catch (_: Exception) {}
        return out
    }

    private fun parseCards(arr: JSONArray?): List<CardItem> {
        val out = ArrayList<CardItem>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(CardItem(o.optString("uri"), o.optString("name"), o.optString("by"), o.optString("note"), o.optString("cover")))
        }
        return out
    }

    private fun parseShelves(arr: JSONArray?): List<ShelfItem> {
        val out = ArrayList<ShelfItem>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                ShelfItem(
                    uri = o.optString("uri"),
                    name = o.optString("name"),
                    owner = o.optString("owner"),
                    length = o.optLong("length"),
                    folder = o.optString("folder"),
                    coverUrl = o.optString("cover"),
                    canEdit = o.optBoolean("can_edit")
                )
            )
        }
        return out
    }

    private fun parseTracks(arr: JSONArray?): List<TrackItem> {
        val out = ArrayList<TrackItem>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(
                TrackItem(
                    uri = o.optString("uri"),
                    name = o.optString("name"),
                    artist = o.optString("artist"),
                    artistUri = o.optString("artist_uri"),
                    album = o.optString("album"),
                    albumUri = o.optString("album_uri"),
                    durationMs = o.optLong("ms"),
                    coverUrl = o.optString("cover"),
                    explicit = o.optBoolean("explicit"),
                    hasLyrics = o.optBoolean("has_lyrics"),
                    isLocal = false
                )
            )
        }
        return out
    }

    private fun parseListDetail(o: JSONObject, fallbackName: String): ListDetail = ListDetail(
        uri = o.optString("uri"),
        name = o.optString("name").ifBlank { fallbackName },
        by = o.optString("by"),
        about = o.optString("about"),
        coverUrl = o.optString("cover"),
        tracks = parseTracks(o.optJSONArray("tracks")),
        albums = parseCards(o.optJSONArray("albums"))
    )
}
