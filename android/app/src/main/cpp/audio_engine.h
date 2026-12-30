#pragma once

#include <aaudio/AAudio.h>
#include <atomic>
#include <cstdint>
#include <cstddef>
#include <mutex>
#include <vector>

// Lock-free power-of-two SPSC float ring buffer (interleaved stereo f32 at 44100 Hz).
class FloatRing {
public:
    explicit FloatRing(size_t pow2_floats) : buf_(pow2_floats, 0.0f), mask_(pow2_floats - 1) {}

    void clear() {
        read_.store(0, std::memory_order_release);
        write_.store(0, std::memory_order_release);
    }

    size_t available_read() const {
        size_t w = write_.load(std::memory_order_acquire);
        size_t r = read_.load(std::memory_order_relaxed);
        return w - r;
    }

    size_t available_write() const {
        size_t w = write_.load(std::memory_order_relaxed);
        size_t r = read_.load(std::memory_order_acquire);
        return buf_.size() - (w - r);
    }

    size_t push(const float *src, size_t count) {
        size_t avail = available_write();
        if (count > avail) count = avail;
        count &= ~size_t(1); // keep stereo pairs intact
        size_t w = write_.load(std::memory_order_relaxed);
        for (size_t i = 0; i < count; ++i) {
            buf_[(w + i) & mask_] = src[i];
        }
        write_.store(w + count, std::memory_order_release);
        return count;
    }

    size_t pop(float *dst, size_t count) {
        size_t avail = available_read();
        if (count > avail) count = avail;
        count &= ~size_t(1);
        size_t r = read_.load(std::memory_order_relaxed);
        for (size_t i = 0; i < count; ++i) {
            dst[i] = buf_[(r + i) & mask_] ;
        }
        read_.store(r + count, std::memory_order_release);
        return count;
    }

private:
    std::vector<float> buf_;
    size_t mask_;
    std::atomic<size_t> read_{0};
    std::atomic<size_t> write_{0};
};

class AudioEngine {
public:
    AudioEngine();
    ~AudioEngine();

    bool start();
    void stop();

    void setPlaying(bool playing);
    bool isPlaying() const { return playing_.load(std::memory_order_relaxed); }

    void setVolume(float vol);
    void setGainDb(float db);
    void clearPcm();

    // Push interleaved stereo 44.1 kHz floats from Vorbis or MediaCodec decoder.
    size_t pushPcm(const float *stereo_f32, size_t float_count);
    size_t bufferedFloats() const { return play_ring_.available_read(); }
    uint64_t playedFrames() const { return played_frames_.load(std::memory_order_relaxed); }
    void resetPlayedFrames(uint64_t frame = 0) { played_frames_.store(frame, std::memory_order_relaxed); }

    // Push external visualizer audio (e.g., Android Visualizer waveform tap during Spotify Connect).
    void pushExternalVisPcm(const float *stereo_f32, size_t float_count);
    size_t popVisPcm(float *dst, size_t max_floats);

    // Blood 10-band RBJ Equalizer control (thread-safe updates applied on audio thread).
    void setEqEnabled(bool enabled);
    void setEqPreamp(double db);
    void setEqBand(uint64_t band, double db);
    void setEqPreset(uint64_t preset);
    void settleEq();

private:
    static aaudio_data_callback_result_t onAudioData(
        AAudioStream *stream, void *userData, void *audioData, int32_t numFrames);
    static void onAudioError(AAudioStream *stream, void *userData, aaudio_result_t error);

    aaudio_data_callback_result_t render(float *out, int32_t numFrames);
    void applyPendingEq();

    AAudioStream *stream_ = nullptr;
    FloatRing play_ring_{262144}; // ~3 seconds of stereo 44.1 kHz f32
    FloatRing vis_ring_{32768};   // ~0.37 seconds for OpenGL visualizer thread

    std::atomic<bool> playing_{false};
    std::atomic<float> volume_{1.0f};
    std::atomic<float> track_gain_{1.0f};
    std::atomic<uint64_t> played_frames_{0};
    float cur_gain_ = 0.0f;

    // Blood sound.Eq opaque aligned storage + atomic dirty flags
    alignas(16) std::vector<uint8_t> eq_mem_;
    std::mutex eq_mu_;
    bool eq_enabled_ = false;
    double eq_preamp_ = 0.0;
    double eq_bands_[10] = {0};
    std::atomic<bool> eq_dirty_{false};
    std::atomic<bool> eq_settle_{false};
    std::atomic<bool> eq_active_flag_{false};
};
