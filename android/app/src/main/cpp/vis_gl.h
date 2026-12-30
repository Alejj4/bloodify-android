#pragma once

#include <GLES3/gl3.h>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

class AudioEngine;

class VisGlRenderer {
public:
    VisGlRenderer();
    ~VisGlRenderer();

    void onSurfaceCreated();
    void onSurfaceChanged(int width, int height);
    void onDrawFrame(AudioEngine *audio);
    void release();

    // Thread-safe requests from UI thread (applied on GL thread).
    void requestVisual(const std::string &id_or_src, bool is_source);
    void requestSlidersJson(const std::string &json);
    void requestTokensJson(const std::string &json);
    void requestForget();

    std::string lastError() const;

private:
    bool compileProgram(const std::string &frag_src, GLuint &out_prog, std::string &err);
    void createTargets(int w, int h);
    void destroyTargets();
    void ensureBasePrograms();

    mutable std::mutex req_mu_;
    bool pending_visual_ = true;
    std::string req_visual_id_ = "melt";
    bool req_visual_is_src_ = false;
    bool pending_sliders_ = false;
    std::string req_sliders_json_;
    bool pending_tokens_ = false;
    std::string req_tokens_json_;
    bool pending_forget_ = false;
    std::string last_error_;

    // GL state (owned exclusively by GL thread)
    GLuint vao_ = 0;
    GLuint vis_prog_ = 0;
    GLuint show_prog_ = 0;
    GLint loc_frame_ = -1;
    GLint loc_params_ = -1;
    GLint loc_last_ = -1;
    GLint loc_heard_ = -1;
    GLint loc_show_pic_ = -1;
    GLint loc_show_cnt_ = -1;

    GLuint fbo_[2] = {0, 0};
    GLuint tex_[2] = {0, 0};
    GLuint heard_tex_ = 0;
    int ping_ = 0;
    bool use_rgba16f_ = false;
    bool cur_blurs_ = true;
    bool cur_crisp_ = false;

    int surf_w_ = 0;
    int surf_h_ = 0;
    int fb_w_ = 0;
    int fb_h_ = 0;
    float render_scale_ = 0.72f;

    uint64_t frame_count_ = 0;
    double start_time_s_ = 0.0;
    double last_frame_s_ = 0.0;

    std::vector<float> pcm_scratch_;
    std::vector<float> heard_scratch_;     // 64 * 35 * 4 = 8960 floats (>= 8832)
    std::vector<uint8_t> uniform_scratch_; // 32 (Frame) + 1024 (Params)
};
