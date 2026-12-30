package com.bloodify.android.core

import android.media.audiofx.Visualizer

/**
 * Optional Android audio output tap for Spotify Connect mode so Bloodify's 5 GPU visualizers
 * still dance live to the music when Spotify plays through its own app on the phone.
 */
class AudioVisualizerTap {
    private var vis: Visualizer? = null

    fun start(): Boolean {
        stop()
        return try {
            val v = Visualizer(0)
            val sizes = Visualizer.getCaptureSizeRange()
            v.captureSize = sizes[1].coerceAtMost(1024)
            v.setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        if (waveform == null || waveform.isEmpty()) return
                        // Convert unsigned 8-bit mono waveform into stereo f32 and feed Blood Ear
                        val stereo = FloatArray(waveform.size * 2)
                        for (i in waveform.indices) {
                            val s = ((waveform[i].toInt() and 0xFF) - 128) / 128f
                            stereo[i * 2] = s
                            stereo[i * 2 + 1] = s
                        }
                        BloodifyNative.audioPushVisPcm(stereo, stereo.size)
                    }
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {}
                },
                Visualizer.getMaxCaptureRate(),
                true,
                false
            )
            v.enabled = true
            vis = v
            true
        } catch (_: Exception) {
            false
        }
    }

    fun stop() {
        try {
            vis?.enabled = false
            vis?.release()
        } catch (_: Exception) {}
        vis = null
    }
}
