package com.bloodify.android.core

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Decodes any Android-supported audio format (MP3, FLAC, AAC/M4A, WAV, OPUS, OGG) into
 * 44,100 Hz interleaved stereo f32 PCM and feeds Bloodify's native AAudio + Blood EQ + Ear pipeline.
 */
class LocalAudioDecoder(
    private val context: Context,
    private val onTrackEnded: () -> Unit
) {
    private val stopFlag = AtomicBoolean(false)
    private val seekTargetMs = AtomicLong(-1L)
    private var worker: Thread? = null

    fun start(uri: Uri, startMs: Long = 0L) {
        stop()
        stopFlag.set(false)
        seekTargetMs.set(if (startMs > 0L) startMs else -1L)
        worker = Thread({ decodeLoop(uri) }, "BloodifyLocalDec").apply {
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
        try { worker?.join(600) } catch (_: InterruptedException) {}
        worker = null
    }

    private fun decodeLoop(uri: Uri) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME) ?: return
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var resamplePhase = 0.0
            var prevL = 0f
            var prevR = 0f

            while (!stopFlag.get() && !outputDone) {
                val reqSeek = seekTargetMs.getAndSet(-1L)
                if (reqSeek >= 0L) {
                    extractor.seekTo(reqSeek * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    BloodifyNative.audioClearPcm()
                    BloodifyNative.audioResetPlayedFrames((reqSeek * 44100L) / 1000L)
                    BloodifyNative.visForget()
                    inputDone = false
                    resamplePhase = 0.0
                }

                // Backpressure when native AAudio ring already holds > 1.2s of audio
                if (BloodifyNative.audioBufferedFloats() > 105840L) {
                    try { Thread.sleep(12) } catch (_: InterruptedException) { break }
                    continue
                }

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 8000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val nf = codec.outputFormat
                        if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frames = totalShorts / channels.coerceAtLeast(1)
                            if (frames > 0) {
                                val stereo = FloatArray(frames * 2)
                                for (f in 0 until frames) {
                                    val l = shortBuf.get(f * channels) / 32768f
                                    val r = if (channels >= 2) shortBuf.get(f * channels + 1) / 32768f else l
                                    stereo[f * 2] = l
                                    stereo[f * 2 + 1] = r
                                }
                                val toPush = if (sampleRate == 44100) {
                                    stereo
                                } else {
                                    // Linear stereo resampling to 44,100 Hz for Blood EQ & Ear
                                    val ratio = sampleRate.toDouble() / 44100.0
                                    val outFrames = ((frames - resamplePhase) / ratio).toInt().coerceAtLeast(0)
                                    val resampled = FloatArray(outFrames * 2)
                                    var pos = resamplePhase
                                    for (k in 0 until outFrames) {
                                        val idx = pos.toInt()
                                        val frac = (pos - idx).toFloat()
                                        val l0 = if (idx < 0) prevL else stereo[(idx.coerceAtMost(frames - 1)) * 2]
                                        val r0 = if (idx < 0) prevR else stereo[(idx.coerceAtMost(frames - 1)) * 2 + 1]
                                        val i1 = (idx + 1).coerceAtMost(frames - 1)
                                        val l1 = stereo[i1 * 2]
                                        val r1 = stereo[i1 * 2 + 1]
                                        resampled[k * 2] = l0 + (l1 - l0) * frac
                                        resampled[k * 2 + 1] = r0 + (r1 - r0) * frac
                                        pos += ratio
                                    }
                                    prevL = stereo[(frames - 1) * 2]
                                    prevR = stereo[(frames - 1) * 2 + 1]
                                    resamplePhase = pos - frames
                                    resampled
                                }
                                var pushed = 0
                                while (pushed < toPush.size && !stopFlag.get()) {
                                    val n = BloodifyNative.audioPushPcm(toPush, pushed, toPush.size - pushed)
                                    pushed += n
                                    if (pushed < toPush.size) {
                                        try { Thread.sleep(6) } catch (_: InterruptedException) { break }
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (outputDone && !stopFlag.get()) {
                // Wait for AAudio ring buffer to drain naturally before firing next track
                while (BloodifyNative.audioBufferedFloats() > 1024L && !stopFlag.get()) {
                    try { Thread.sleep(25) } catch (_: InterruptedException) { break }
                }
                if (!stopFlag.get()) onTrackEnded()
            }
        } catch (_: Exception) {
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}
