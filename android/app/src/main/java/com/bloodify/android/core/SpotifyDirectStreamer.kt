package com.bloodify.android.core

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Streams AES-CTR decrypted Ogg Vorbis 320 kbps bytes directly from Blood `librespot`
 * through Blood's pure-Blood `vorbis.Decoder` into AAudio + Blood EQ + Blood Ear.
 */
class SpotifyDirectStreamer(
    private val onTrackEnded: () -> Unit,
    private val onStreamError: (String) -> Unit
) {
    private val stopFlag = AtomicBoolean(false)
    private val seekTargetMs = AtomicLong(-1L)
    private var worker: Thread? = null

    fun start(startMs: Long = 0L) {
        stop()
        stopFlag.set(false)
        seekTargetMs.set(if (startMs > 0L) startMs else -1L)
        worker = Thread({ streamLoop() }, "BloodifyVorbisDec").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    fun seekTo(ms: Long) {
        seekTargetMs.set(ms.coerceAtLeast(0L))
    }

    fun stop() {
        stopFlag.set(true)
        worker?.interrupt()
        try { worker?.join(700) } catch (_: InterruptedException) {}
        worker = null
        try { BloodifyNative.spotSongClose() } catch (_: Exception) {}
    }

    private fun streamLoop() {
        try {
            BloodifyNative.vorbisReset()
            val oggBuf = ByteArray(32768)
            val pcmBuf = FloatArray(16384)
            var eofSent = false
            var ended = false

            while (!stopFlag.get() && !ended) {
                val reqSeek = seekTargetMs.getAndSet(-1L)
                if (reqSeek >= 0L) {
                    BloodifyNative.spotSongSeek(reqSeek)
                    val targetFrame = (reqSeek * 44100L) / 1000L
                    BloodifyNative.vorbisResync(targetFrame)
                    BloodifyNative.audioClearPcm()
                    BloodifyNative.audioResetPlayedFrames(targetFrame)
                    BloodifyNative.visForget()
                    eofSent = false
                }

                // Backpressure when AAudio ring holds > 1.2s of audio
                if (BloodifyNative.audioBufferedFloats() > 105840L) {
                    try { Thread.sleep(12) } catch (_: InterruptedException) { break }
                    continue
                }

                val meta = BloodifyNative.vorbisNext(pcmBuf)
                val status = meta[0].toInt()
                val floatsWritten = meta[1].toInt()

                when (status) {
                    0 -> { // NeedMore
                        if (!eofSent) {
                            val n = BloodifyNative.spotSongRead(oggBuf)
                            when {
                                n > 0 -> BloodifyNative.vorbisFeed(oggBuf, n, false)
                                n == 0 -> try { Thread.sleep(15) } catch (_: InterruptedException) { break }
                                n == -1 -> {
                                    BloodifyNative.vorbisFeed(oggBuf, 0, true)
                                    eofSent = true
                                }
                                else -> {
                                    onStreamError("Spotify stream interrupted")
                                    return
                                }
                            }
                        } else {
                            ended = true
                        }
                    }
                    1 -> { // Started
                        // Stream headers parsed
                    }
                    2 -> { // Frames
                        var off = 0
                        while (off < floatsWritten && !stopFlag.get()) {
                            val pushed = BloodifyNative.audioPushPcm(pcmBuf, off, floatsWritten - off)
                            off += pushed
                            if (off < floatsWritten) {
                                try { Thread.sleep(6) } catch (_: InterruptedException) { break }
                            }
                        }
                    }
                    3 -> { // End
                        ended = true
                    }
                    else -> {
                        if (eofSent) ended = true
                    }
                }
            }

            if (ended && !stopFlag.get()) {
                while (BloodifyNative.audioBufferedFloats() > 1024L && !stopFlag.get()) {
                    try { Thread.sleep(25) } catch (_: InterruptedException) { break }
                }
                if (!stopFlag.get()) onTrackEnded()
            }
        } catch (e: Exception) {
            if (!stopFlag.get()) onStreamError(e.message ?: "Vorbis stream error")
        }
    }
}
