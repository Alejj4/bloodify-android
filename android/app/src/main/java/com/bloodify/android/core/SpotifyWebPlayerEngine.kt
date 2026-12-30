package com.bloodify.android.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream

data class WebPlayerState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val trackUri: String = "",
    val isLoading: Boolean = false
)

/**
 * Embedded Spotify Web Playback SDK engine running inside a headless Android WebView
 * with hardware Widevine DRM (RESOURCE_PROTECTED_MEDIA_ID) so Bloodify plays Spotify Premium
 * audio independently without requiring the official Spotify Android app.
 */
class SpotifyWebPlayerEngine(
    private val appContext: Context,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String?,
    private val onReady: (deviceId: String) -> Unit,
    private val onStateUpdate: (WebPlayerState) -> Unit,
    private val onTrackEnded: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val logTag = "BloodifyWebSDK"
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var deviceId: String? = null
        private set

    @Volatile var isReady: Boolean = false
        private set

    @Volatile var lastError: String? = null
        private set

    @Volatile private var started = false
    @Volatile private var fatalError = false
    @Volatile private var authRetried = false

    private var webView: WebView? = null

    // Track-end detection state
    @Volatile private var lastUri: String = ""
    @Volatile private var lastPosMs: Long = 0L
    @Volatile private var lastDurMs: Long = 0L
    @Volatile private var wasPlaying: Boolean = false
    @Volatile private var endedFiredForUri: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(hostContext: Context = appContext): WebView {
        webView?.let { return it }
        val wv = WebView(hostContext.applicationContext).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                javaScriptCanOpenWindowsAutomatically = false
                cacheMode = WebSettings.LOAD_DEFAULT
                // Strip Android/wv/Mobile tokens so Spotify Web Playback SDK treats this
                // Chromium engine as a full Widevine-capable Chrome desktop client.
                val rawUa = userAgentString ?: ""
                val chromeMatch = Regex("Chrome/[0-9.]+").find(rawUa)?.value ?: "Chrome/132.0.0.0"
                userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chromeMatch Safari/537.36"
                Log.i(logTag, "Configured WebView UA: $userAgentString")
            }

            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    val res = request.resources ?: emptyArray()
                    Log.i(logTag, "PermissionRequest origin=${request.origin} resources=${res.joinToString()}")
                    val grantable = res.filter {
                        it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
                    }.toTypedArray()
                    if (grantable.isNotEmpty()) {
                        mainHandler.post {
                            try {
                                request.grant(grantable)
                                Log.i(logTag, "Granted RESOURCE_PROTECTED_MEDIA_ID for Widevine EME")
                            } catch (e: Exception) {
                                Log.e(logTag, "Failed to grant Widevine permission: ${e.message}")
                            }
                        }
                    } else {
                        request.deny()
                    }
                }

                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    Log.i(logTag, "[JS ${cm.messageLevel()}] ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})")
                    return true
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest,
                    errorResponse: WebResourceResponse
                ) {
                    Log.e(logTag, "HTTP ${errorResponse.statusCode} ${request.method} ${request.url}")
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    Log.e(logTag, "NetErr ${error.errorCode} (${error.description}) ${request.method} ${request.url}")
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val uri = request.url ?: return null
                    if (uri.host == HOST_DOMAIN) {
                        if (uri.path == "/player.html" || uri.path == "/") {
                            val bytes = PLAYER_HTML.toByteArray(Charsets.UTF_8)
                            return WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                200,
                                "OK",
                                mapOf(
                                    "Cache-Control" to "no-store",
                                    "Permissions-Policy" to "encrypted-media=(self \"https://sdk.scdn.co\")"
                                ),
                                ByteArrayInputStream(bytes)
                            )
                        }
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            204,
                            "No Content",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    return null
                }
            }

            addJavascriptInterface(JsBridge(), "BloodifyBridge")
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        webView = wv
        return wv
    }

    fun start() {
        mainHandler.post {
            val wv = getOrCreateWebView()
            if (!started) {
                started = true
                fatalError = false
                authRetried = false
                lastError = null
                Log.i(logTag, "Loading embedded Spotify Web Playback SDK host page")
                wv.loadUrl("https://$HOST_DOMAIN/player.html")
            }
        }
    }

    fun restart() {
        mainHandler.post {
            started = false
            isReady = false
            deviceId = null
            fatalError = false
            authRetried = false
            lastError = null
            start()
        }
    }

    suspend fun ensureReady(timeoutMs: Long = 15_000L): String? {
        deviceId?.let { if (isReady) return it }
        if (fatalError) {
            restart()
        } else {
            start()
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            deviceId?.let { if (isReady) return it }
            if (fatalError) return null
            delay(150)
        }
        return deviceId
    }

    fun notifyTrackStarting(uri: String) {
        lastUri = uri
        lastPosMs = 0L
        lastDurMs = 0L
        wasPlaying = false
        endedFiredForUri = null
        evalJs("window.bfActivate && window.bfActivate();")
    }

    fun pause() = evalJs("window.bfPause && window.bfPause();")
    fun resume() = evalJs("window.bfResume && window.bfResume();")
    fun seek(ms: Long) = evalJs("window.bfSeek && window.bfSeek(${ms.coerceAtLeast(0L)});")
    fun setVolume(vol: Float) = evalJs("window.bfSetVolume && window.bfSetVolume(${vol.coerceIn(0f, 1f)});")
    fun pollState() = evalJs("window.bfPollState && window.bfPollState();")

    fun disconnect() {
        isReady = false
        deviceId = null
        started = false
        evalJs("window.bfDisconnect && window.bfDisconnect();")
    }

    fun destroy() {
        scope.cancel()
        mainHandler.post {
            try {
                webView?.evaluateJavascript("window.bfDisconnect && window.bfDisconnect();", null)
                webView?.destroy()
            } catch (_: Exception) {}
            webView = null
        }
    }

    private fun evalJs(js: String) {
        mainHandler.post {
            try {
                webView?.evaluateJavascript(js, null)
            } catch (e: Exception) {
                Log.w(logTag, "evalJs failed: ${e.message}")
            }
        }
    }

    inner class JsBridge {
        @JavascriptInterface
        fun requestToken(forceRefresh: Boolean) {
            Log.i(logTag, "JS requested Spotify bearer token (forceRefresh=$forceRefresh)")
            scope.launch {
                val tok = try {
                    tokenProvider(forceRefresh)
                } catch (e: Exception) {
                    Log.e(logTag, "tokenProvider exception: ${e.message}")
                    null
                }
                if (!tok.isNullOrBlank()) {
                    Log.i(logTag, "Delivering bearer token to Web Playback SDK (len=${tok.length})")
                    val quoted = JSONObject.quote(tok)
                    evalJs("window.__deliverToken && window.__deliverToken($quoted);")
                } else {
                    Log.e(logTag, "No Spotify bearer token available")
                    lastError = "No Spotify bearer token available"
                    fatalError = true
                    onError("Could not obtain Spotify access token")
                }
            }
        }

        @JavascriptInterface
        fun onSdkReady(id: String) {
            Log.i(logTag, "Spotify Web Playback SDK READY! device_id=$id")
            deviceId = id
            isReady = true
            fatalError = false
            lastError = null
            onReady(id)
        }

        @JavascriptInterface
        fun onSdkNotReady(id: String) {
            Log.w(logTag, "Spotify Web Playback SDK NOT READY: device_id=$id")
            isReady = false
        }

        @JavascriptInterface
        fun onSdkError(kind: String, message: String) {
            Log.e(logTag, "Spotify Web Playback SDK error [$kind]: $message")
            lastError = "$kind: $message"
            if (kind == "auth" && !authRetried) {
                authRetried = true
                Log.i(logTag, "Retrying Web Playback SDK connection with forced fresh bearer token...")
                evalJs("window.bfReconnectWithFreshToken && window.bfReconnectWithFreshToken();")
                return
            }
            if (kind == "init" || kind == "account" || kind == "auth") {
                fatalError = true
                isReady = false
            }
            onError("$kind: $message")
        }

        @JavascriptInterface
        fun onStateChanged(jsonStr: String) {
            try {
                val o = JSONObject(jsonStr)
                val paused = o.optBoolean("paused", true)
                val pos = o.optLong("position", 0L)
                val dur = o.optLong("duration", 0L)
                val uri = o.optString("trackUri", "")
                val loading = o.optBoolean("loading", false)
                val playing = !paused

                if (playing && pos > 0L) {
                    wasPlaying = true
                    endedFiredForUri = null
                }
                if (pos > 0L) lastPosMs = pos
                if (dur > 0L) lastDurMs = dur
                if (uri.isNotBlank()) lastUri = uri

                val justEnded = paused && pos == 0L && wasPlaying &&
                    lastDurMs > 5000L && lastPosMs >= (lastDurMs - 4500L) &&
                    endedFiredForUri != lastUri

                onStateUpdate(
                    WebPlayerState(
                        isPlaying = playing,
                        positionMs = pos,
                        durationMs = dur,
                        trackUri = uri,
                        isLoading = loading
                    )
                )

                if (justEnded) {
                    endedFiredForUri = lastUri
                    wasPlaying = false
                    Log.i(logTag, "Detected natural track completion for $lastUri")
                    onTrackEnded()
                }
            } catch (e: Exception) {
                Log.w(logTag, "Failed to parse player_state_changed: ${e.message}")
            }
        }
    }

    companion object {
        private const val HOST_DOMAIN = "bloodify.local"

        private const val PLAYER_HTML = """<!doctype html>
<html>
<head>
<meta charset="utf-8">
<title>Bloodify Audio Engine</title>
</head>
<body style="margin:0;background:#000">
<script>
(function() {
  window.__tokenCbs = [];
  window.__forceRefresh = false;
  window.__player = null;

  // Diagnostic check for hardware Widevine EME availability in Android WebView
  if (navigator.requestMediaKeySystemAccess) {
    navigator.requestMediaKeySystemAccess('com.widevine.alpha', [{
      initDataTypes: ['cenc'],
      audioCapabilities: [
        { contentType: 'audio/mp4; codecs="mp4a.40.2"', robustness: 'SW_SECURE_CRYPTO' },
        { contentType: 'audio/mp4; codecs="mp4a.40.2"' }
      ]
    }]).then(function(access) {
      console.log('Widevine EME probe OK: keySystem=' + access.keySystem);
    }).catch(function(err) {
      console.error('Widevine EME probe failed: ' + (err && err.message ? err.message : err));
    });
  } else {
    console.error('navigator.requestMediaKeySystemAccess is unavailable (isSecureContext=' + window.isSecureContext + ')');
  }

  window.__deliverToken = function(tok) {
    var cbs = window.__tokenCbs.splice(0, window.__tokenCbs.length);
    for (var i = 0; i < cbs.length; i++) {
      try { cbs[i](tok); } catch (e) { console.error('token cb error: ' + e); }
    }
  };

  function emitState(state) {
    if (!state) return;
    var track = state.track_window && state.track_window.current_track;
    var payload = {
      paused: !!state.paused,
      position: state.position || 0,
      duration: state.duration || (track ? track.duration_ms : 0) || 0,
      trackUri: track ? (track.uri || '') : '',
      loading: !!state.loading
    };
    BloodifyBridge.onStateChanged(JSON.stringify(payload));
  }

  window.bfActivate = function() {
    if (window.__player && window.__player.activateElement) {
      try { window.__player.activateElement(); } catch (e) {}
    }
  };
  window.bfPause = function() {
    if (window.__player) window.__player.pause().catch(function(e){ console.error('pause err: ' + e); });
  };
  window.bfResume = function() {
    if (window.__player) {
      try { window.__player.activateElement(); } catch (e) {}
      window.__player.resume().catch(function(e){ console.error('resume err: ' + e); });
    }
  };
  window.bfSeek = function(ms) {
    if (window.__player) window.__player.seek(ms).catch(function(e){ console.error('seek err: ' + e); });
  };
  window.bfSetVolume = function(v) {
    if (window.__player) window.__player.setVolume(v).catch(function(e){ console.error('vol err: ' + e); });
  };
  window.bfPollState = function() {
    if (window.__player) {
      window.__player.getCurrentState().then(function(st) {
        if (st) emitState(st);
      }).catch(function(){});
    }
  };
  window.bfDisconnect = function() {
    if (window.__player) {
      try { window.__player.disconnect(); } catch (e) {}
    }
  };
  window.bfReconnectWithFreshToken = function() {
    window.__forceRefresh = true;
    if (window.__player) {
      try { window.__player.disconnect(); } catch (e) {}
      setTimeout(function() {
        if (window.__player) window.__player.connect();
      }, 400);
    }
  };

  window.onSpotifyWebPlaybackSDKReady = function() {
    console.log('Spotify Web Playback SDK script loaded, instantiating player...');
    var player = new Spotify.Player({
      name: 'Bloodify Android',
      getOAuthToken: function(cb) {
        window.__tokenCbs.push(cb);
        var force = !!window.__forceRefresh;
        window.__forceRefresh = false;
        BloodifyBridge.requestToken(force);
      },
      volume: 1.0,
      enableMediaSession: false
    });
    window.__player = player;

    player.addListener('ready', function(ev) {
      console.log('Spotify.Player ready device_id=' + ev.device_id);
      try { player.activateElement(); } catch (e) {}
      BloodifyBridge.onSdkReady(ev.device_id);
    });
    player.addListener('not_ready', function(ev) {
      console.warn('Spotify.Player not_ready device_id=' + ev.device_id);
      BloodifyBridge.onSdkNotReady(ev.device_id);
    });
    player.addListener('initialization_error', function(ev) {
      BloodifyBridge.onSdkError('init', ev.message || 'initialization_error');
    });
    player.addListener('authentication_error', function(ev) {
      BloodifyBridge.onSdkError('auth', ev.message || 'authentication_error');
    });
    player.addListener('account_error', function(ev) {
      BloodifyBridge.onSdkError('account', ev.message || 'account_error');
    });
    player.addListener('playback_error', function(ev) {
      BloodifyBridge.onSdkError('playback', ev.message || 'playback_error');
    });
    player.addListener('autoplay_failed', function() {
      console.warn('Spotify.Player autoplay_failed, retrying activateElement+resume');
      try { player.activateElement(); } catch (e) {}
      player.resume().catch(function(){});
    });
    player.addListener('player_state_changed', emitState);

    player.connect().then(function(ok) {
      console.log('Spotify.Player.connect() resolved: ' + ok);
    }).catch(function(err) {
      BloodifyBridge.onSdkError('connect', String(err));
    });
  };
})();
</script>
<script src="https://sdk.scdn.co/spotify-player.js"></script>
</body>
</html>
"""
    }
}
