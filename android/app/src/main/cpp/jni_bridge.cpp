#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "bloodify_core.h"
#include "audio_engine.h"
#include "vis_gl.h"

#define LOG_TAG "BloodifyJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// Must match BfAndroidNetHooks in librespot/android/android.c identically.
typedef struct BfAndroidNetHooks {
    uint64_t (*http_start)(const uint8_t *method, size_t mn, const uint8_t *url, size_t un,
                           const uint8_t *headers, size_t hn, const uint8_t *body, size_t bn,
                           uint32_t timeout_ms, int32_t gentle);
    int64_t  (*http_under_way)(void);
    int32_t  (*http_state)(uint64_t h);
    int32_t  (*http_status)(uint64_t h);
    uint64_t (*http_header)(uint64_t h, const uint8_t *name, size_t nn, uint8_t *out, size_t cap);
    uint64_t (*http_why)(uint64_t h, uint8_t *out, size_t cap);
    uint64_t (*http_take)(uint64_t h, uint8_t *out, size_t cap);
    void     (*http_wait)(uint64_t h, uint32_t ms);
    void     (*http_drop)(uint64_t h);
    uint64_t (*ws_start)(const uint8_t *url, size_t un);
    int64_t  (*ws_size)(uint64_t h);
    uint64_t (*ws_take)(uint64_t h, uint8_t *out, size_t cap);
    void     (*ws_send)(uint64_t h, const uint8_t *msg, size_t mn);
    int64_t  (*ws_ping)(uint64_t h, int32_t send);
    void     (*ws_drop)(uint64_t h);
    int32_t  (*key_set)(const uint8_t *s, size_t sn, const uint8_t *a, size_t an, const uint8_t *d, size_t dn);
    int32_t  (*key_get)(const uint8_t *s, size_t sn, const uint8_t *a, size_t an, uint8_t *out, size_t cap, uint64_t *n);
    int32_t  (*key_delete)(const uint8_t *s, size_t sn, const uint8_t *a, size_t an);
} BfAndroidNetHooks;

static JavaVM *g_jvm = nullptr;
static jclass g_net_cls = nullptr;
static jmethodID m_http_start = nullptr;
static jmethodID m_http_under_way = nullptr;
static jmethodID m_http_state = nullptr;
static jmethodID m_http_status = nullptr;
static jmethodID m_http_header = nullptr;
static jmethodID m_http_why = nullptr;
static jmethodID m_http_take = nullptr;
static jmethodID m_http_wait = nullptr;
static jmethodID m_http_drop = nullptr;
static jmethodID m_ws_start = nullptr;
static jmethodID m_ws_size = nullptr;
static jmethodID m_ws_take = nullptr;
static jmethodID m_ws_send = nullptr;
static jmethodID m_ws_ping = nullptr;
static jmethodID m_ws_drop = nullptr;

static std::mutex g_init_mu;
static bool g_core_started = false;
static std::unique_ptr<AudioEngine> g_audio;
static std::unique_ptr<VisGlRenderer> g_vis;
static BfAndroidNetHooks g_hooks{};

static void ensure_blood_thread() {
    struct Guard {
        Guard() { blood_thread_enter(); }
        ~Guard() { blood_thread_leave(); }
    };
    thread_local Guard g;
    (void)g;
}

class JniEnvScope {
public:
    JniEnvScope() {
        if (!g_jvm) return;
        jint rc = g_jvm->GetEnv(reinterpret_cast<void **>(&env_), JNI_VERSION_1_6);
        if (rc == JNI_EDETACHED) {
            if (g_jvm->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
                attached_ = true;
            }
        }
        if (env_) {
            pushed_ = (env_->PushLocalFrame(32) == 0);
        }
    }
    ~JniEnvScope() {
        if (env_) {
            if (env_->ExceptionCheck()) env_->ExceptionClear();
            if (pushed_) env_->PopLocalFrame(nullptr);
        }
        if (attached_ && g_jvm) {
            g_jvm->DetachCurrentThread();
        }
    }
    JNIEnv *env() const { return env_; }
private:
    JNIEnv *env_ = nullptr;
    bool attached_ = false;
    bool pushed_ = false;
};

static jstring bytes_to_jstr(JNIEnv *env, const uint8_t *p, size_t n) {
    std::string s(p && n ? reinterpret_cast<const char *>(p) : "", n);
    return env->NewStringUTF(s.c_str());
}

static size_t copy_jstr_out(JNIEnv *env, jstring js, uint8_t *out, size_t cap) {
    if (!js || !out || cap == 0) return 0;
    const char *utf = env->GetStringUTFChars(js, nullptr);
    if (!utf) return 0;
    size_t len = std::strlen(utf);
    if (len > cap) len = cap;
    std::memcpy(out, utf, len);
    env->ReleaseStringUTFChars(js, utf);
    return len;
}

// ---- NetBridge C callbacks invoked by Blood `librespot`

static uint64_t cb_http_start(const uint8_t *method, size_t mn, const uint8_t *url, size_t un,
                              const uint8_t *headers, size_t hn, const uint8_t *body, size_t bn,
                              uint32_t timeout_ms, int32_t gentle) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    jstring jMethod = bytes_to_jstr(env, method, mn);
    jstring jUrl = bytes_to_jstr(env, url, un);
    jstring jHdrs = bytes_to_jstr(env, headers, hn);
    jbyteArray jBody = env->NewByteArray((jsize)bn);
    if (bn > 0 && body) {
        env->SetByteArrayRegion(jBody, 0, (jsize)bn, reinterpret_cast<const jbyte *>(body));
    }
    jlong id = env->CallStaticLongMethod(g_net_cls, m_http_start, jMethod, jUrl, jHdrs, jBody, (jint)timeout_ms, (jint)gentle);
    return (uint64_t)id;
}

static int64_t cb_http_under_way() {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    return (int64_t)env->CallStaticLongMethod(g_net_cls, m_http_under_way);
}

static int32_t cb_http_state(uint64_t h) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 2;
    return (int32_t)env->CallStaticIntMethod(g_net_cls, m_http_state, (jlong)h);
}

static int32_t cb_http_status(uint64_t h) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    return (int32_t)env->CallStaticIntMethod(g_net_cls, m_http_status, (jlong)h);
}

static uint64_t cb_http_header(uint64_t h, const uint8_t *name, size_t nn, uint8_t *out, size_t cap) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    jstring jName = bytes_to_jstr(env, name, nn);
    auto jVal = static_cast<jstring>(env->CallStaticObjectMethod(g_net_cls, m_http_header, (jlong)h, jName));
    return (uint64_t)copy_jstr_out(env, jVal, out, cap);
}

static uint64_t cb_http_why(uint64_t h, uint8_t *out, size_t cap) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    auto jVal = static_cast<jstring>(env->CallStaticObjectMethod(g_net_cls, m_http_why, (jlong)h));
    return (uint64_t)copy_jstr_out(env, jVal, out, cap);
}

static uint64_t cb_http_take(uint64_t h, uint8_t *out, size_t cap) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls || !out || cap == 0) return 0;
    auto arr = static_cast<jbyteArray>(env->CallStaticObjectMethod(g_net_cls, m_http_take, (jlong)h, (jint)cap));
    if (!arr) return 0;
    jsize len = env->GetArrayLength(arr);
    if (len <= 0) return 0;
    size_t n = (size_t)len < cap ? (size_t)len : cap;
    env->GetByteArrayRegion(arr, 0, (jsize)n, reinterpret_cast<jbyte *>(out));
    return (uint64_t)n;
}

static void cb_http_wait(uint64_t h, uint32_t ms) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return;
    env->CallStaticVoidMethod(g_net_cls, m_http_wait, (jlong)h, (jint)ms);
}

static void cb_http_drop(uint64_t h) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return;
    env->CallStaticVoidMethod(g_net_cls, m_http_drop, (jlong)h);
}

static uint64_t cb_ws_start(const uint8_t *url, size_t un) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    jstring jUrl = bytes_to_jstr(env, url, un);
    return (uint64_t)env->CallStaticLongMethod(g_net_cls, m_ws_start, jUrl);
}

static int64_t cb_ws_size(uint64_t h) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return -2;
    return (int64_t)env->CallStaticLongMethod(g_net_cls, m_ws_size, (jlong)h);
}

static uint64_t cb_ws_take(uint64_t h, uint8_t *out, size_t cap) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls || !out || cap == 0) return 0;
    auto arr = static_cast<jbyteArray>(env->CallStaticObjectMethod(g_net_cls, m_ws_take, (jlong)h));
    if (!arr) return 0;
    jsize len = env->GetArrayLength(arr);
    if (len <= 0) return 0;
    size_t n = (size_t)len < cap ? (size_t)len : cap;
    env->GetByteArrayRegion(arr, 0, (jsize)n, reinterpret_cast<jbyte *>(out));
    return (uint64_t)n;
}

static void cb_ws_send(uint64_t h, const uint8_t *msg, size_t mn) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return;
    jstring jMsg = bytes_to_jstr(env, msg, mn);
    env->CallStaticVoidMethod(g_net_cls, m_ws_send, (jlong)h, jMsg);
}

static int64_t cb_ws_ping(uint64_t h, int32_t send) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return 0;
    return (int64_t)env->CallStaticLongMethod(g_net_cls, m_ws_ping, (jlong)h, (jint)send);
}

static void cb_ws_drop(uint64_t h) {
    JniEnvScope sc;
    JNIEnv *env = sc.env();
    if (!env || !g_net_cls) return;
    env->CallStaticVoidMethod(g_net_cls, m_ws_drop, (jlong)h);
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    g_jvm = vm;
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }
    jclass cls = env->FindClass("com/bloodify/android/core/NetBridge");
    if (!cls) {
        LOGE("Failed to find com/bloodify/android/core/NetBridge");
        return JNI_ERR;
    }
    g_net_cls = static_cast<jclass>(env->NewGlobalRef(cls));
    m_http_start     = env->GetStaticMethodID(g_net_cls, "httpStart", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;[BII)J");
    m_http_under_way = env->GetStaticMethodID(g_net_cls, "httpUnderWay", "()J");
    m_http_state     = env->GetStaticMethodID(g_net_cls, "httpState", "(J)I");
    m_http_status    = env->GetStaticMethodID(g_net_cls, "httpStatus", "(J)I");
    m_http_header    = env->GetStaticMethodID(g_net_cls, "httpHeader", "(JLjava/lang/String;)Ljava/lang/String;");
    m_http_why       = env->GetStaticMethodID(g_net_cls, "httpWhy", "(J)Ljava/lang/String;");
    m_http_take      = env->GetStaticMethodID(g_net_cls, "httpTake", "(JI)[B");
    m_http_wait      = env->GetStaticMethodID(g_net_cls, "httpWait", "(JI)V");
    m_http_drop      = env->GetStaticMethodID(g_net_cls, "httpDrop", "(J)V");
    m_ws_start       = env->GetStaticMethodID(g_net_cls, "wsStart", "(Ljava/lang/String;)J");
    m_ws_size        = env->GetStaticMethodID(g_net_cls, "wsSize", "(J)J");
    m_ws_take        = env->GetStaticMethodID(g_net_cls, "wsTake", "(J)[B");
    m_ws_send        = env->GetStaticMethodID(g_net_cls, "wsSend", "(JLjava/lang/String;)V");
    m_ws_ping        = env->GetStaticMethodID(g_net_cls, "wsPing", "(JI)J");
    m_ws_drop        = env->GetStaticMethodID(g_net_cls, "wsDrop", "(J)V");

    g_hooks.http_start     = cb_http_start;
    g_hooks.http_under_way = cb_http_under_way;
    g_hooks.http_state     = cb_http_state;
    g_hooks.http_status    = cb_http_status;
    g_hooks.http_header    = cb_http_header;
    g_hooks.http_why       = cb_http_why;
    g_hooks.http_take      = cb_http_take;
    g_hooks.http_wait      = cb_http_wait;
    g_hooks.http_drop      = cb_http_drop;
    g_hooks.ws_start       = cb_ws_start;
    g_hooks.ws_size        = cb_ws_size;
    g_hooks.ws_take        = cb_ws_take;
    g_hooks.ws_send        = cb_ws_send;
    g_hooks.ws_ping        = cb_ws_ping;
    g_hooks.ws_drop        = cb_ws_drop;
    g_hooks.key_set        = nullptr; // Use 0600 app-private sandbox file in android.c
    g_hooks.key_get        = nullptr;
    g_hooks.key_delete     = nullptr;

    LOGI("Bloodify JNI loaded cleanly");
    return JNI_VERSION_1_6;
}

static std::string jstr_to_std(JNIEnv *env, jstring s) {
    if (!s) return "";
    const char *p = env->GetStringUTFChars(s, nullptr);
    if (!p) return "";
    std::string out(p);
    env->ReleaseStringUTFChars(s, p);
    return out;
}

extern "C" {

JNIEXPORT jint JNICALL Java_com_bloodify_android_core_BloodifyNative_initCore(
    JNIEnv *env, jobject, jstring jVaultDir, jstring jCacheDir, jstring jOsVer) {
    ensure_blood_thread();
    std::lock_guard<std::mutex> lk(g_init_mu);
    if (g_core_started) return (jint)bf_core_version();

    std::string vault = jstr_to_std(env, jVaultDir);
    std::string cache = jstr_to_std(env, jCacheDir);
    std::string osver = jstr_to_std(env, jOsVer);

    bf_android_configure(
        reinterpret_cast<const uint8_t *>(vault.data()), vault.size(),
        reinterpret_cast<const uint8_t *>(cache.data()), cache.size(),
        reinterpret_cast<const uint8_t *>(osver.data()), osver.size(),
        (uint64_t)(uintptr_t)&g_hooks);

    g_audio = std::make_unique<AudioEngine>();
    g_vis = std::make_unique<VisGlRenderer>();

    // Spawn the 3 persistent Blood ARM64 worker threads
    std::thread([]() {
        blood_thread_enter();
        bf_vis_worker_run();
        blood_thread_leave();
    }).detach();

    std::thread([]() {
        blood_thread_enter();
        bf_vorbis_worker_run();
        blood_thread_leave();
    }).detach();

    std::thread([cache]() {
        blood_thread_enter();
        bf_spot_worker_run(reinterpret_cast<const uint8_t *>(cache.data()), cache.size());
        blood_thread_leave();
    }).detach();

    g_core_started = true;
    uint32_t ver = bf_core_version();
    LOGI("Bloodify ARM64 core initialized (v%u)", ver);
    return (jint)ver;
}

JNIEXPORT jint JNICALL Java_com_bloodify_android_core_BloodifyNative_coreVersion(JNIEnv *, jobject) {
    ensure_blood_thread();
    return (jint)bf_core_version();
}

// ---- Audio Engine

JNIEXPORT jboolean JNICALL Java_com_bloodify_android_core_BloodifyNative_audioStart(JNIEnv *, jobject) {
    return g_audio && g_audio->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioStop(JNIEnv *, jobject) {
    if (g_audio) g_audio->stop();
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioSetPlaying(JNIEnv *, jobject, jboolean playing) {
    if (g_audio) g_audio->setPlaying(playing == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioSetVolume(JNIEnv *, jobject, jfloat vol) {
    if (g_audio) g_audio->setVolume(vol);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioSetGainDb(JNIEnv *, jobject, jfloat db) {
    if (g_audio) g_audio->setGainDb(db);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioClearPcm(JNIEnv *, jobject) {
    if (g_audio) g_audio->clearPcm();
}

JNIEXPORT jint JNICALL Java_com_bloodify_android_core_BloodifyNative_audioPushPcm(
    JNIEnv *env, jobject, jfloatArray arr, jint offset, jint count) {
    if (!g_audio || !arr || count <= 0) return 0;
    jfloat *ptr = env->GetFloatArrayElements(arr, nullptr);
    if (!ptr) return 0;
    size_t pushed = g_audio->pushPcm(ptr + offset, (size_t)count);
    env->ReleaseFloatArrayElements(arr, ptr, JNI_ABORT);
    return (jint)pushed;
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioPushVisPcm(
    JNIEnv *env, jobject, jfloatArray arr, jint count) {
    if (!g_audio || !arr || count <= 0) return;
    jfloat *ptr = env->GetFloatArrayElements(arr, nullptr);
    if (!ptr) return;
    g_audio->pushExternalVisPcm(ptr, (size_t)count);
    env->ReleaseFloatArrayElements(arr, ptr, JNI_ABORT);
}

JNIEXPORT jlong JNICALL Java_com_bloodify_android_core_BloodifyNative_audioBufferedFloats(JNIEnv *, jobject) {
    return g_audio ? (jlong)g_audio->bufferedFloats() : 0;
}

JNIEXPORT jlong JNICALL Java_com_bloodify_android_core_BloodifyNative_audioPlayedFrames(JNIEnv *, jobject) {
    return g_audio ? (jlong)g_audio->playedFrames() : 0;
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_audioResetPlayedFrames(JNIEnv *, jobject, jlong frame) {
    if (g_audio) g_audio->resetPlayedFrames((uint64_t)frame);
}

// ---- Blood Equalizer

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_eqSetEnabled(JNIEnv *, jobject, jboolean enabled) {
    if (g_audio) g_audio->setEqEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_eqSetPreamp(JNIEnv *, jobject, jdouble db) {
    if (g_audio) g_audio->setEqPreamp(db);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_eqSetBand(JNIEnv *, jobject, jint band, jdouble db) {
    if (g_audio && band >= 0 && band < 10) g_audio->setEqBand((uint64_t)band, db);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_eqSetPreset(JNIEnv *, jobject, jint preset) {
    ensure_blood_thread();
    if (g_audio && preset >= 0) g_audio->setEqPreset((uint64_t)preset);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_eqSettle(JNIEnv *, jobject) {
    if (g_audio) g_audio->settleEq();
}

JNIEXPORT jdouble JNICALL Java_com_bloodify_android_core_BloodifyNative_eqResponseDb(
    JNIEnv *env, jobject, jdouble preamp, jdoubleArray bandsArr, jdouble hz) {
    ensure_blood_thread();
    double bands[10] = {0};
    if (bandsArr) {
        jsize n = env->GetArrayLength(bandsArr);
        if (n > 10) n = 10;
        env->GetDoubleArrayRegion(bandsArr, 0, n, bands);
    }
    return (jdouble)bf_eq_response_db(preamp, bands, 10, hz);
}

JNIEXPORT jdoubleArray JNICALL Java_com_bloodify_android_core_BloodifyNative_eqPresetValues(
    JNIEnv *env, jobject, jint preset) {
    ensure_blood_thread();
    double pre = 0.0;
    double bands[10] = {0};
    bf_eq_preset_values((uint64_t)(preset >= 0 ? preset : 0), &pre, bands, 10);
    double out[11];
    out[0] = pre;
    for (int i = 0; i < 10; ++i) out[i + 1] = bands[i];
    jdoubleArray res = env->NewDoubleArray(11);
    env->SetDoubleArrayRegion(res, 0, 11, out);
    return res;
}

// ---- Visualizers & OpenGL ES 3.00

JNIEXPORT jstring JNICALL Java_com_bloodify_android_core_BloodifyNative_visListJson(JNIEnv *env, jobject) {
    ensure_blood_thread();
    std::vector<uint8_t> buf(65536, 0);
    uint64_t n = bf_vis_list_json(buf.data(), buf.size() - 1);
    buf[(size_t)n] = 0;
    return env->NewStringUTF(reinterpret_cast<const char *>(buf.data()));
}

JNIEXPORT jstring JNICALL Java_com_bloodify_android_core_BloodifyNative_visCoverTokensJson(
    JNIEnv *env, jobject, jbyteArray rgbaArr) {
    ensure_blood_thread();
    if (!rgbaArr) return env->NewStringUTF("[]");
    jsize len = env->GetArrayLength(rgbaArr);
    std::vector<uint8_t> rgba((size_t)len);
    env->GetByteArrayRegion(rgbaArr, 0, len, reinterpret_cast<jbyte *>(rgba.data()));
    std::vector<uint8_t> out(2048, 0);
    uint64_t n = bf_vis_cover_tokens(rgba.data(), rgba.size(), out.data(), out.size() - 1);
    out[(size_t)n] = 0;
    return env->NewStringUTF(reinterpret_cast<const char *>(out.data()));
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visGlOnSurfaceCreated(JNIEnv *, jobject) {
    if (g_vis) g_vis->onSurfaceCreated();
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visGlOnSurfaceChanged(JNIEnv *, jobject, jint w, jint h) {
    if (g_vis) g_vis->onSurfaceChanged(w, h);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visGlOnDrawFrame(JNIEnv *, jobject) {
    if (g_vis) g_vis->onDrawFrame(g_audio.get());
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visGlRelease(JNIEnv *, jobject) {
    if (g_vis) g_vis->release();
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visSelect(
    JNIEnv *env, jobject, jstring jIdOrSrc, jboolean isSrc) {
    if (g_vis) g_vis->requestVisual(jstr_to_std(env, jIdOrSrc), isSrc == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visSetSlidersJson(JNIEnv *env, jobject, jstring jJson) {
    if (g_vis) g_vis->requestSlidersJson(jstr_to_std(env, jJson));
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visSetTokensJson(JNIEnv *env, jobject, jstring jJson) {
    if (g_vis) g_vis->requestTokensJson(jstr_to_std(env, jJson));
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_visForget(JNIEnv *, jobject) {
    if (g_vis) g_vis->requestForget();
}

JNIEXPORT jstring JNICALL Java_com_bloodify_android_core_BloodifyNative_visLastError(JNIEnv *env, jobject) {
    std::string err = g_vis ? g_vis->lastError() : "";
    return env->NewStringUTF(err.c_str());
}

// ---- Blood Vorbis decoder

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_vorbisReset(JNIEnv *, jobject) {
    ensure_blood_thread();
    bf_vorbis_reset();
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_vorbisFeed(
    JNIEnv *env, jobject, jbyteArray arr, jint length, jboolean isEof) {
    ensure_blood_thread();
    if (length > 0 && arr) {
        jbyte *p = env->GetByteArrayElements(arr, nullptr);
        bf_vorbis_feed(reinterpret_cast<const uint8_t *>(p), (size_t)length, isEof == JNI_TRUE ? 1 : 0);
        env->ReleaseByteArrayElements(arr, p, JNI_ABORT);
    } else {
        uint8_t dummy = 0;
        bf_vorbis_feed(&dummy, 0, isEof == JNI_TRUE ? 1 : 0);
    }
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_vorbisResync(JNIEnv *, jobject, jlong skipFrame) {
    ensure_blood_thread();
    bf_vorbis_resync((uint64_t)(skipFrame > 0 ? skipFrame : 0));
}

JNIEXPORT jlongArray JNICALL Java_com_bloodify_android_core_BloodifyNative_vorbisNext(
    JNIEnv *env, jobject, jfloatArray outPcm) {
    ensure_blood_thread();
    jlong meta[5] = {0, 0, 44100, 2, 0};
    if (outPcm) {
        jsize cap = env->GetArrayLength(outPcm);
        jfloat *p = env->GetFloatArrayElements(outPcm, nullptr);
        uint64_t floats = 0, pos = 0;
        uint32_t rate = 44100, ch = 2;
        int32_t st = bf_vorbis_next(p, (size_t)cap, &floats, &rate, &ch, &pos);
        env->ReleaseFloatArrayElements(outPcm, p, 0);
        meta[0] = st;
        meta[1] = (jlong)floats;
        meta[2] = rate;
        meta[3] = ch;
        meta[4] = (jlong)pos;
    }
    jlongArray res = env->NewLongArray(5);
    env->SetLongArrayRegion(res, 0, 5, meta);
    return res;
}

// ---- Blood librespot RPC & Ogg stream

JNIEXPORT jstring JNICALL Java_com_bloodify_android_core_BloodifyNative_spotRpc(
    JNIEnv *env, jobject, jstring jReqJson) {
    ensure_blood_thread();
    std::string req = jstr_to_std(env, jReqJson);
    std::vector<uint8_t> out(2 * 1024 * 1024, 0); // 2 MB for large playlists/libraries
    int64_t n = bf_spot_rpc(
        reinterpret_cast<const uint8_t *>(req.data()), req.size(),
        out.data(), out.size() - 1);
    if (n < 0) n = 0;
    out[(size_t)n] = 0;
    return env->NewStringUTF(reinterpret_cast<const char *>(out.data()));
}

JNIEXPORT jint JNICALL Java_com_bloodify_android_core_BloodifyNative_spotSongRead(
    JNIEnv *env, jobject, jbyteArray outOgg) {
    ensure_blood_thread();
    if (!outOgg) return -2;
    jsize cap = env->GetArrayLength(outOgg);
    jbyte *p = env->GetByteArrayElements(outOgg, nullptr);
    uint64_t pos = 0;
    int64_t n = bf_spot_song_read(reinterpret_cast<uint8_t *>(p), (size_t)cap, &pos);
    env->ReleaseByteArrayElements(outOgg, p, 0);
    return (jint)n;
}

JNIEXPORT jlong JNICALL Java_com_bloodify_android_core_BloodifyNative_spotSongSeek(JNIEnv *, jobject, jlong ms) {
    ensure_blood_thread();
    return (jlong)bf_spot_song_seek((uint64_t)(ms > 0 ? ms : 0));
}

JNIEXPORT void JNICALL Java_com_bloodify_android_core_BloodifyNative_spotSongClose(JNIEnv *, jobject) {
    ensure_blood_thread();
    bf_spot_song_close();
}

} // extern "C"
