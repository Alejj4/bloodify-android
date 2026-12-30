#include "vis_gl.h"
#include "audio_engine.h"
#include "bloodify_core.h"

#include <android/log.h>
#include <cmath>
#include <cstring>
#include <ctime>

#define LOG_TAG "BloodifyVisGL"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static double mono_seconds() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double)ts.tv_sec + (double)ts.tv_nsec * 1e-9;
}

static bool has_gl_extension(const char *ext) {
    GLint n = 0;
    glGetIntegerv(GL_NUM_EXTENSIONS, &n);
    for (GLint i = 0; i < n; ++i) {
        const char *e = reinterpret_cast<const char *>(glGetStringi(GL_EXTENSIONS, (GLuint)i));
        if (e && std::strcmp(e, ext) == 0) return true;
    }
    return false;
}

static GLuint compile_stage(GLenum stage, const std::string &src, std::string &err) {
    GLuint sh = glCreateShader(stage);
    const char *p = src.c_str();
    GLint len = (GLint)src.size();
    glShaderSource(sh, 1, &p, &len);
    glCompileShader(sh);
    GLint ok = 0;
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        GLint logLen = 0;
        glGetShaderiv(sh, GL_INFO_LOG_LENGTH, &logLen);
        std::string log(logLen > 0 ? logLen : 1, '\0');
        glGetShaderInfoLog(sh, logLen, nullptr, log.data());
        err = log;
        glDeleteShader(sh);
        return 0;
    }
    return sh;
}

VisGlRenderer::VisGlRenderer()
    : pcm_scratch_(8192, 0.0f),
      heard_scratch_(64 * 35 * 4, 0.0f),
      uniform_scratch_(32 + 1024, 0) {}

VisGlRenderer::~VisGlRenderer() {
    release();
}

void VisGlRenderer::requestVisual(const std::string &id_or_src, bool is_source) {
    std::lock_guard<std::mutex> lk(req_mu_);
    req_visual_id_ = id_or_src;
    req_visual_is_src_ = is_source;
    pending_visual_ = true;
}

void VisGlRenderer::requestSlidersJson(const std::string &json) {
    std::lock_guard<std::mutex> lk(req_mu_);
    req_sliders_json_ = json;
    pending_sliders_ = true;
}

void VisGlRenderer::requestTokensJson(const std::string &json) {
    std::lock_guard<std::mutex> lk(req_mu_);
    req_tokens_json_ = json;
    pending_tokens_ = true;
}

void VisGlRenderer::requestForget() {
    std::lock_guard<std::mutex> lk(req_mu_);
    pending_forget_ = true;
}

std::string VisGlRenderer::lastError() const {
    std::lock_guard<std::mutex> lk(req_mu_);
    return last_error_;
}

bool VisGlRenderer::compileProgram(const std::string &frag_src, GLuint &out_prog, std::string &err) {
    char vs_buf[1024];
    uint64_t vs_len = bf_vis_shader_vs(reinterpret_cast<uint8_t *>(vs_buf), sizeof(vs_buf));
    std::string vs_src(vs_buf, (size_t)vs_len);

    GLuint vs = compile_stage(GL_VERTEX_SHADER, vs_src, err);
    if (!vs) return false;
    GLuint fs = compile_stage(GL_FRAGMENT_SHADER, frag_src, err);
    if (!fs) { glDeleteShader(vs); return false; }

    GLuint prog = glCreateProgram();
    glAttachShader(prog, vs);
    glAttachShader(prog, fs);
    glLinkProgram(prog);
    glDeleteShader(vs);
    glDeleteShader(fs);

    GLint ok = 0;
    glGetProgramiv(prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        GLint logLen = 0;
        glGetProgramiv(prog, GL_INFO_LOG_LENGTH, &logLen);
        std::string log(logLen > 0 ? logLen : 1, '\0');
        glGetProgramInfoLog(prog, logLen, nullptr, log.data());
        err = log;
        glDeleteProgram(prog);
        return false;
    }
    out_prog = prog;
    return true;
}

void VisGlRenderer::ensureBasePrograms() {
    if (vao_ == 0) {
        glGenVertexArrays(1, &vao_);
    }
    if (heard_tex_ == 0) {
        glGenTextures(1, &heard_tex_);
        glBindTexture(GL_TEXTURE_2D, heard_tex_);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA32F, 64, 35, 0, GL_RGBA, GL_FLOAT, heard_scratch_.data());
        glBindTexture(GL_TEXTURE_2D, 0);
    }
    if (show_prog_ == 0) {
        char fs_buf[4096];
        uint64_t fs_len = bf_vis_show_fs(reinterpret_cast<uint8_t *>(fs_buf), sizeof(fs_buf));
        std::string err;
        if (compileProgram(std::string(fs_buf, (size_t)fs_len), show_prog_, err)) {
            loc_show_pic_ = glGetUniformLocation(show_prog_, "u_picture");
            loc_show_cnt_ = glGetUniformLocation(show_prog_, "u_count");
        } else {
            LOGE("Failed to compile show_fs: %s", err.c_str());
        }
    }
}

void VisGlRenderer::destroyTargets() {
    if (fbo_[0] || fbo_[1]) {
        glDeleteFramebuffers(2, fbo_);
        fbo_[0] = fbo_[1] = 0;
    }
    if (tex_[0] || tex_[1]) {
        glDeleteTextures(2, tex_);
        tex_[0] = tex_[1] = 0;
    }
    fb_w_ = fb_h_ = 0;
}

void VisGlRenderer::createTargets(int w, int h) {
    destroyTargets();
    if (w < 16 || h < 16) return;
    fb_w_ = w;
    fb_h_ = h;
    glGenFramebuffers(2, fbo_);
    glGenTextures(2, tex_);

    GLenum internalFmt = use_rgba16f_ ? GL_RGBA16F : GL_RGBA8;
    GLenum pixType = use_rgba16f_ ? GL_HALF_FLOAT : GL_UNSIGNED_BYTE;

    for (int i = 0; i < 2; ++i) {
        glBindTexture(GL_TEXTURE_2D, tex_[i]);
        glTexImage2D(GL_TEXTURE_2D, 0, internalFmt, w, h, 0, GL_RGBA, pixType, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glGenerateMipmap(GL_TEXTURE_2D);

        glBindFramebuffer(GL_FRAMEBUFFER, fbo_[i]);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex_[i], 0);
        GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (st != GL_FRAMEBUFFER_COMPLETE && use_rgba16f_) {
            LOGE("RGBA16F FBO incomplete (0x%x), falling back to RGBA8", st);
            use_rgba16f_ = false;
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            createTargets(w, h);
            return;
        }
        glViewport(0, 0, w, h);
        glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
        glClear(GL_COLOR_BUFFER_BIT);
    }
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glBindTexture(GL_TEXTURE_2D, 0);
    ping_ = 0;
}

void VisGlRenderer::onSurfaceCreated() {
    blood_thread_enter();
    use_rgba16f_ = has_gl_extension("GL_EXT_color_buffer_float") ||
                   has_gl_extension("GL_EXT_color_buffer_half_float");
    LOGI("GL_RENDERER=%s GL_VERSION=%s RGBA16F=%d",
         glGetString(GL_RENDERER), glGetString(GL_VERSION), use_rgba16f_ ? 1 : 0);

    vao_ = 0;
    vis_prog_ = 0;
    show_prog_ = 0;
    heard_tex_ = 0;
    fbo_[0] = fbo_[1] = 0;
    tex_[0] = tex_[1] = 0;
    fb_w_ = fb_h_ = 0;
    frame_count_ = 0;
    start_time_s_ = mono_seconds();
    last_frame_s_ = start_time_s_;

    ensureBasePrograms();
    {
        std::lock_guard<std::mutex> lk(req_mu_);
        pending_visual_ = true;
    }
}

void VisGlRenderer::onSurfaceChanged(int width, int height) {
    surf_w_ = width;
    surf_h_ = height;
    float s = cur_crisp_ ? 1.0f : render_scale_;
    int tw = std::max(64, (int)std::lround(width * s));
    int th = std::max(64, (int)std::lround(height * s));
    createTargets(tw, th);
}

void VisGlRenderer::onDrawFrame(AudioEngine *audio) {
    ensureBasePrograms();

    bool do_visual = false, is_src = false, do_sliders = false, do_tokens = false, do_forget = false;
    std::string vis_id, sliders_json, tokens_json;
    {
        std::lock_guard<std::mutex> lk(req_mu_);
        if (pending_visual_) {
            do_visual = true;
            vis_id = req_visual_id_;
            is_src = req_visual_is_src_;
            pending_visual_ = false;
        }
        if (pending_sliders_) {
            do_sliders = true;
            sliders_json = req_sliders_json_;
            pending_sliders_ = false;
        }
        if (pending_tokens_) {
            do_tokens = true;
            tokens_json = req_tokens_json_;
            pending_tokens_ = false;
        }
        if (pending_forget_) {
            do_forget = true;
            pending_forget_ = false;
        }
    }

    if (do_forget) {
        bf_vis_forget();
    }
    if (do_sliders) {
        bf_vis_set_sliders(reinterpret_cast<const uint8_t *>(sliders_json.data()), sliders_json.size());
    }
    if (do_tokens) {
        bf_vis_set_tokens(reinterpret_cast<const uint8_t *>(tokens_json.data()), tokens_json.size());
    }
    if (do_visual) {
        std::vector<uint8_t> glsl_buf(131072, 0);
        std::vector<uint8_t> meta_buf(16384, 0);
        std::vector<uint8_t> err_buf(2048, 0);
        int32_t glsl_len = bf_vis_compile(
            reinterpret_cast<const uint8_t *>(vis_id.data()), vis_id.size(),
            is_src ? 1 : 0,
            glsl_buf.data(), glsl_buf.size(),
            meta_buf.data(), meta_buf.size(),
            err_buf.data(), err_buf.size());
        if (glsl_len > 0) {
            std::string frag_src(reinterpret_cast<const char *>(glsl_buf.data()), (size_t)glsl_len);
            std::string meta_str(reinterpret_cast<const char *>(meta_buf.data()));
            GLuint prog = 0;
            std::string gl_err;
            if (compileProgram(frag_src, prog, gl_err)) {
                if (vis_prog_) glDeleteProgram(vis_prog_);
                vis_prog_ = prog;
                loc_frame_ = glGetUniformLocation(vis_prog_, "_cb_frame");
                loc_params_ = glGetUniformLocation(vis_prog_, "_cb_params");
                loc_last_ = glGetUniformLocation(vis_prog_, "vis_last");
                loc_heard_ = glGetUniformLocation(vis_prog_, "vis_heard");
                bf_vis_select(reinterpret_cast<const uint8_t *>(vis_id.data()), vis_id.size(), is_src ? 1 : 0);

                cur_blurs_ = meta_str.find("\"blurs\":true") != std::string::npos;
                bool crisp = meta_str.find("\"crisp\":true") != std::string::npos;
                cur_crisp_ = crisp;
                render_scale_ = crisp ? 1.0f : 0.72f;
                int tw = std::max(64, (int)std::lround(surf_w_ * render_scale_));
                int th = std::max(64, (int)std::lround(surf_h_ * render_scale_));
                createTargets(tw, th);
                {
                    std::lock_guard<std::mutex> lk(req_mu_);
                    last_error_.clear();
                }
                LOGI("Loaded visualizer %s (blurs=%d crisp=%d %dx%d)", vis_id.c_str(), cur_blurs_, cur_crisp_, tw, th);
            } else {
                LOGE("GL compile error for %s: %s", vis_id.c_str(), gl_err.c_str());
                std::lock_guard<std::mutex> lk(req_mu_);
                last_error_ = "GPU shader error: " + gl_err;
            }
        } else {
            std::string err(reinterpret_cast<const char *>(err_buf.data()));
            LOGE("Blood visual compile error: %s", err.c_str());
            std::lock_guard<std::mutex> lk(req_mu_);
            last_error_ = err;
        }
    }

    if (!vis_prog_ || !show_prog_ || fb_w_ <= 0 || fb_h_ <= 0) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, surf_w_, surf_h_);
        glClearColor(0.039f, 0.027f, 0.031f, 1.0f);
        glClear(GL_COLOR_BUFFER_BIT);
        return;
    }

    double now = mono_seconds();
    float dt = (float)(now - last_frame_s_);
    last_frame_s_ = now;
    if (dt < 0.002f) dt = 0.002f;
    if (dt > 0.1f) dt = 0.1f;
    float pace = dt * 60.0f;
    float elapsed = (float)(now - start_time_s_);

    size_t pcm_got = 0;
    if (audio) {
        pcm_got = audio->popVisPcm(pcm_scratch_.data(), pcm_scratch_.size());
    }

    std::memset(uniform_scratch_.data(), 0, uniform_scratch_.size());
    uint64_t params_len = 0;
    bf_vis_step(
        pcm_scratch_.data(), pcm_got,
        (uint64_t)fb_w_, (uint64_t)fb_h_, elapsed, frame_count_, pace,
        heard_scratch_.data(), 8832,
        uniform_scratch_.data(), uniform_scratch_.size(),
        &params_len);

    // Upload audio spectrum + waveform + 3s spectrogram texture (64x35 RGBA32F)
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, heard_tex_);
    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 64, 35, GL_RGBA, GL_FLOAT, heard_scratch_.data());

    int src_idx = ping_;
    int dst_idx = 1 - ping_;

    // Pass 1: Render visualizer into dst FBO reading src FBO as `vis_last`
    glBindFramebuffer(GL_FRAMEBUFFER, fbo_[dst_idx]);
    glViewport(0, 0, fb_w_, fb_h_);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_BLEND);

    glUseProgram(vis_prog_);
    glBindVertexArray(vao_);
    if (loc_frame_ >= 0) {
        glUniform4fv(loc_frame_, 2, reinterpret_cast<const float *>(uniform_scratch_.data()));
    }
    if (loc_params_ >= 0) {
        glUniform4fv(loc_params_, 64, reinterpret_cast<const float *>(uniform_scratch_.data() + 32));
    }
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex_[src_idx]);
    if (loc_last_ >= 0) glUniform1i(loc_last_, 0);
    if (loc_heard_ >= 0) glUniform1i(loc_heard_, 1);

    glDrawArrays(GL_TRIANGLES, 0, 3);

    // Generate mipmaps on dst texture for next frame's `glow()`
    if (cur_blurs_) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, tex_[dst_idx]);
        glGenerateMipmap(GL_TEXTURE_2D);
    }

    // Pass 2: Dithered 8-bit blit to display surface
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, surf_w_, surf_h_);
    glUseProgram(show_prog_);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, tex_[dst_idx]);
    if (loc_show_pic_ >= 0) glUniform1i(loc_show_pic_, 0);
    if (loc_show_cnt_ >= 0) glUniform1ui(loc_show_cnt_, (GLuint)(frame_count_ & 0xffffffffu));
    glDrawArrays(GL_TRIANGLES, 0, 3);

    glBindVertexArray(0);
    ping_ = dst_idx;
    frame_count_++;
}

void VisGlRenderer::release() {
    destroyTargets();
    if (vis_prog_) { glDeleteProgram(vis_prog_); vis_prog_ = 0; }
    if (show_prog_) { glDeleteProgram(show_prog_); show_prog_ = 0; }
    if (heard_tex_) { glDeleteTextures(1, &heard_tex_); heard_tex_ = 0; }
    if (vao_) { glDeleteVertexArrays(1, &vao_); vao_ = 0; }
}
