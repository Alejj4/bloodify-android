#include "audio_engine.h"
#include "bloodify_core.h"

#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstring>

#define LOG_TAG "BloodifyAudio"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

AudioEngine::AudioEngine() {
    uint64_t sz = bf_eq_size();
    if (sz < 64) sz = 1024;
    eq_mem_.assign((size_t)sz, 0);
    bf_eq_init(reinterpret_cast<sound_Eq *>(eq_mem_.data()));
}

AudioEngine::~AudioEngine() {
    stop();
}

bool AudioEngine::start() {
    if (stream_) return true;
    AAudioStreamBuilder *builder = nullptr;
    aaudio_result_t r = AAudio_createStreamBuilder(&builder);
    if (r != AAUDIO_OK || !builder) {
        LOGE("AAudio_createStreamBuilder failed: %s", AAudio_convertResultToText(r));
        return false;
    }

    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_FLOAT);
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setSampleRate(builder, 44100);
    AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_MEDIA);
    AAudioStreamBuilder_setContentType(builder, AAUDIO_CONTENT_TYPE_MUSIC);
    AAudioStreamBuilder_setDataCallback(builder, &AudioEngine::onAudioData, this);
    AAudioStreamBuilder_setErrorCallback(builder, &AudioEngine::onAudioError, this);

    r = AAudioStreamBuilder_openStream(builder, &stream_);
    AAudioStreamBuilder_delete(builder);
    if (r != AAUDIO_OK || !stream_) {
        LOGE("AAudioStreamBuilder_openStream failed: %s", AAudio_convertResultToText(r));
        stream_ = nullptr;
        return false;
    }

    int32_t burst = AAudioStream_getFramesPerBurst(stream_);
    if (burst > 0) {
        AAudioStream_setBufferSizeInFrames(stream_, burst * 3);
    }

    r = AAudioStream_requestStart(stream_);
    if (r != AAUDIO_OK) {
        LOGE("AAudioStream_requestStart failed: %s", AAudio_convertResultToText(r));
        AAudioStream_close(stream_);
        stream_ = nullptr;
        return false;
    }
    LOGI("AAudio started: rate=%d ch=%d burst=%d",
         AAudioStream_getSampleRate(stream_),
         AAudioStream_getChannelCount(stream_),
         burst);
    return true;
}

void AudioEngine::stop() {
    if (!stream_) return;
    AAudioStream_requestStop(stream_);
    AAudioStream_close(stream_);
    stream_ = nullptr;
}

void AudioEngine::setPlaying(bool playing) {
    playing_.store(playing, std::memory_order_release);
}

void AudioEngine::setVolume(float vol) {
    volume_.store(std::clamp(vol, 0.0f, 1.0f), std::memory_order_release);
}

void AudioEngine::setGainDb(float db) {
    float g = std::pow(10.0f, std::clamp(db, -18.0f, 12.0f) / 20.0f);
    track_gain_.store(g, std::memory_order_release);
}

void AudioEngine::clearPcm() {
    play_ring_.clear();
}

size_t AudioEngine::pushPcm(const float *stereo_f32, size_t float_count) {
    return play_ring_.push(stereo_f32, float_count);
}

void AudioEngine::pushExternalVisPcm(const float *stereo_f32, size_t float_count) {
    vis_ring_.push(stereo_f32, float_count);
}

size_t AudioEngine::popVisPcm(float *dst, size_t max_floats) {
    return vis_ring_.pop(dst, max_floats);
}

void AudioEngine::setEqEnabled(bool enabled) {
    {
        std::lock_guard<std::mutex> lk(eq_mu_);
        eq_enabled_ = enabled;
    }
    eq_active_flag_.store(enabled, std::memory_order_release);
    eq_dirty_.store(true, std::memory_order_release);
}

void AudioEngine::setEqPreamp(double db) {
    {
        std::lock_guard<std::mutex> lk(eq_mu_);
        eq_preamp_ = db;
    }
    eq_dirty_.store(true, std::memory_order_release);
}

void AudioEngine::setEqBand(uint64_t band, double db) {
    if (band >= 10) return;
    {
        std::lock_guard<std::mutex> lk(eq_mu_);
        eq_bands_[band] = db;
    }
    eq_dirty_.store(true, std::memory_order_release);
}

void AudioEngine::setEqPreset(uint64_t preset) {
    double pre = 0.0;
    double bands[10] = {0};
    bf_eq_preset_values(preset, &pre, bands, 10);
    {
        std::lock_guard<std::mutex> lk(eq_mu_);
        eq_preamp_ = pre;
        for (int i = 0; i < 10; ++i) eq_bands_[i] = bands[i];
    }
    eq_dirty_.store(true, std::memory_order_release);
}

void AudioEngine::settleEq() {
    eq_settle_.store(true, std::memory_order_release);
}

void AudioEngine::applyPendingEq() {
    if (!eq_dirty_.exchange(false, std::memory_order_acq_rel)) {
        if (eq_settle_.exchange(false, std::memory_order_acq_rel)) {
            bf_eq_settle(reinterpret_cast<sound_Eq *>(eq_mem_.data()));
        }
        return;
    }
    bool en = false;
    double pre = 0.0;
    double bands[10] = {0};
    if (eq_mu_.try_lock()) {
        en = eq_enabled_;
        pre = eq_preamp_;
        for (int i = 0; i < 10; ++i) bands[i] = eq_bands_[i];
        eq_mu_.unlock();
    } else {
        eq_dirty_.store(true, std::memory_order_release);
        return;
    }
    auto *eq = reinterpret_cast<sound_Eq *>(eq_mem_.data());
    if (en) {
        bf_eq_set_preamp(eq, pre);
        for (uint64_t i = 0; i < 10; ++i) bf_eq_set_band(eq, i, bands[i]);
    } else {
        bf_eq_set_preamp(eq, 0.0);
        for (uint64_t i = 0; i < 10; ++i) bf_eq_set_band(eq, i, 0.0);
    }
    if (eq_settle_.exchange(false, std::memory_order_acq_rel)) {
        bf_eq_settle(eq);
    }
}

aaudio_data_callback_result_t AudioEngine::onAudioData(
    AAudioStream *stream, void *userData, void *audioData, int32_t numFrames) {
    auto *self = static_cast<AudioEngine *>(userData);
    return self->render(static_cast<float *>(audioData), numFrames);
}

void AudioEngine::onAudioError(AAudioStream *stream, void *userData, aaudio_result_t error) {
    LOGE("AAudio stream error: %s", AAudio_convertResultToText(error));
    if (error == AAUDIO_ERROR_DISCONNECTED) {
        auto *self = static_cast<AudioEngine *>(userData);
        self->stop();
        self->start();
    }
}

aaudio_data_callback_result_t AudioEngine::render(float *out, int32_t numFrames) {
    if (numFrames <= 0) return AAUDIO_CALLBACK_RESULT_CONTINUE;
    size_t total_floats = (size_t)numFrames * 2;
    bool playing = playing_.load(std::memory_order_acquire);

    applyPendingEq();

    if (!playing) {
        std::memset(out, 0, total_floats * sizeof(float));
        cur_gain_ = 0.0f;
        return AAUDIO_CALLBACK_RESULT_CONTINUE;
    }

    size_t got = play_ring_.pop(out, total_floats);
    if (got < total_floats) {
        std::memset(out + got, 0, (total_floats - got) * sizeof(float));
    }

    if (got > 0) {
        played_frames_.fetch_add(got / 2, std::memory_order_relaxed);
    }

    // Apply Blood 10-band RBJ Equalizer + limiter directly in-place on real-time audio thread!
    bf_eq_process(reinterpret_cast<sound_Eq *>(eq_mem_.data()), out, total_floats);

    // Feed visualizer pre-volume so visualizers stay lively even at quiet listening volumes.
    if (got > 0) {
        vis_ring_.push(out, got);
    }

    // Smooth volume + ReplayGain ramp (zero clicks on pause/volume changes)
    float target = volume_.load(std::memory_order_relaxed) * track_gain_.load(std::memory_order_relaxed);
    float g = cur_gain_;
    float step = (target - g) / (float)numFrames;
    for (int32_t f = 0; f < numFrames; ++f) {
        g += step;
        out[f * 2] *= g;
        out[f * 2 + 1] *= g;
    }
    cur_gain_ = target;

    return AAUDIO_CALLBACK_RESULT_CONTINUE;
}
