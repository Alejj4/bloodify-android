package com.bloodify.android.core

object BloodifyNative {
    init {
        System.loadLibrary("bloodify_core")
        System.loadLibrary("bloodify_jni")
    }

    // Core lifecycle
    external fun initCore(vaultDir: String, cacheDir: String, osVersion: String): Int
    external fun coreVersion(): Int

    // AAudio + Blood 10-band EQ
    external fun audioStart(): Boolean
    external fun audioStop()
    external fun audioSetPlaying(playing: Boolean)
    external fun audioSetVolume(volume: Float)
    external fun audioSetGainDb(db: Float)
    external fun audioClearPcm()
    external fun audioPushPcm(samples: FloatArray, offset: Int, count: Int): Int
    external fun audioPushVisPcm(samples: FloatArray, count: Int)
    external fun audioBufferedFloats(): Long
    external fun audioPlayedFrames(): Long
    external fun audioResetPlayedFrames(frame: Long)

    // Blood 10-band RBJ Equalizer
    external fun eqSetEnabled(enabled: Boolean)
    external fun eqSetPreamp(db: Double)
    external fun eqSetBand(band: Int, db: Double)
    external fun eqSetPreset(preset: Int)
    external fun eqSettle()
    external fun eqResponseDb(preamp: Double, bands: DoubleArray, hz: Double): Double
    external fun eqPresetValues(preset: Int): DoubleArray // [preamp, b0..b9]

    // Blood Visualizers + OpenGL ES 3.00 renderer
    external fun visListJson(): String
    external fun visCoverTokensJson(rgbaBytes: ByteArray): String
    external fun visGlOnSurfaceCreated()
    external fun visGlOnSurfaceChanged(width: Int, height: Int)
    external fun visGlOnDrawFrame()
    external fun visGlRelease()
    external fun visSelect(idOrSource: String, isSource: Boolean)
    external fun visSetSlidersJson(json: String)
    external fun visSetTokensJson(json: String)
    external fun visForget()
    external fun visLastError(): String

    // Blood Ogg Vorbis 320 kbps decoder + Spotify stream bridge
    external fun vorbisReset()
    external fun vorbisFeed(bytes: ByteArray, length: Int, isEof: Boolean)
    external fun vorbisResync(skipFrame: Long)
    // Returns packed [status, floatsWritten, rate, channels, posFrame]
    external fun vorbisNext(outPcm: FloatArray): LongArray

    // Blood librespot JSON RPC + direct song stream
    external fun spotRpc(reqJson: String): String
    external fun spotSongRead(outOgg: ByteArray): Int // >0 bytes, 0 waiting, -1 eof, -2 error
    external fun spotSongSeek(ms: Long): Long
    external fun spotSongClose()
}
