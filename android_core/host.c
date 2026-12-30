// Synchronous POSIX mailboxes & state hooks bridging Android C++/JNI and Blood ARM64 workers.
#define _GNU_SOURCE
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>

extern void bm_android_configure(const uint8_t *vault_dir, size_t vlen,
                                 const uint8_t *os_ver, size_t olen,
                                 uint64_t hooks_addr);

static char g_cache_dir[512] = "";

void bf_host_configure(const uint8_t *vault_dir, size_t vlen,
                       const uint8_t *cache_dir, size_t clen,
                       const uint8_t *os_ver, size_t olen,
                       uint64_t hooks_addr) {
    if (cache_dir && clen > 0 && clen < sizeof(g_cache_dir)) {
        memcpy(g_cache_dir, cache_dir, clen);
        g_cache_dir[clen] = '\0';
    }
    bm_android_configure(vault_dir, vlen, os_ver, olen, hooks_addr);
}

uint64_t bf_host_cache_dir(uint8_t *out, size_t cap) {
    size_t n = strlen(g_cache_dir);
    if (n > cap) n = cap;
    if (out && n) memcpy(out, g_cache_dir, n);
    return n;
}

// ---- Generic synchronous RPC mailbox (1 client call at a time -> 1 persistent Blood worker thread)

typedef struct Mailbox {
    pthread_mutex_t call_mu;   // serializes callers
    pthread_mutex_t mu;
    pthread_cond_t  cv_req;
    pthread_cond_t  cv_rep;
    bool has_req;
    bool has_rep;
    int32_t op;
    int32_t flag;
    uint64_t a0, a1, a2;
    float f0, f1;
    const uint8_t *in_ptr;
    size_t in_len;
    const float *pcm_ptr;
    size_t pcm_len;
    uint8_t *out_ptr;
    size_t out_cap;
    float *out_f_ptr;
    size_t out_f_cap;
    // Reply fields
    int64_t ret;
    uint64_t r0, r1, r2;
    size_t out_len;
} Mailbox;

static void mb_init(Mailbox *m) {
    pthread_mutex_init(&m->call_mu, NULL);
    pthread_mutex_init(&m->mu, NULL);
    pthread_cond_init(&m->cv_req, NULL);
    pthread_cond_init(&m->cv_rep, NULL);
    m->has_req = false;
    m->has_rep = false;
}

static Mailbox g_vis_mb;
static Mailbox g_vorb_mb;
static Mailbox g_spot_mb;
static pthread_once_t g_mb_once = PTHREAD_ONCE_INIT;

static void init_all_mb(void) {
    mb_init(&g_vis_mb);
    mb_init(&g_vorb_mb);
    mb_init(&g_spot_mb);
}

static Mailbox *mb_for(int32_t kind) {
    pthread_once(&g_mb_once, init_all_mb);
    if (kind == 0) return &g_vis_mb;
    if (kind == 1) return &g_vorb_mb;
    return &g_spot_mb;
}

// Caller side (called from Blood @export wrappers invoked by C++/JNI)
int64_t bf_mb_call_bytes(int32_t kind, int32_t op, int32_t flag,
                         uint64_t a0, uint64_t a1, uint64_t a2, float f0, float f1,
                         const uint8_t *in_p, size_t in_n,
                         uint8_t *out_p, size_t out_cap,
                         uint64_t *r0, uint64_t *r1, uint64_t *r2) {
    Mailbox *m = mb_for(kind);
    pthread_mutex_lock(&m->call_mu);
    pthread_mutex_lock(&m->mu);
    m->op = op; m->flag = flag; m->a0 = a0; m->a1 = a1; m->a2 = a2; m->f0 = f0; m->f1 = f1;
    m->in_ptr = in_p; m->in_len = in_n;
    m->pcm_ptr = NULL; m->pcm_len = 0;
    m->out_ptr = out_p; m->out_cap = out_cap;
    m->out_f_ptr = NULL; m->out_f_cap = 0;
    m->ret = 0; m->r0 = 0; m->r1 = 0; m->r2 = 0; m->out_len = 0;
    m->has_rep = false;
    m->has_req = true;
    pthread_cond_signal(&m->cv_req);
    while (!m->has_rep) pthread_cond_wait(&m->cv_rep, &m->mu);
    int64_t ret = m->ret;
    if (r0) *r0 = m->r0;
    if (r1) *r1 = m->r1;
    if (r2) *r2 = m->r2;
    m->has_rep = false;
    pthread_mutex_unlock(&m->mu);
    pthread_mutex_unlock(&m->call_mu);
    return ret;
}

int64_t bf_mb_call_f32(int32_t kind, int32_t op, int32_t flag,
                       uint64_t a0, uint64_t a1, uint64_t a2, float f0, float f1,
                       const float *pcm_p, size_t pcm_n,
                       float *out_f, size_t out_f_cap,
                       uint8_t *out_b, size_t out_b_cap,
                       uint64_t *r0, uint64_t *r1, uint64_t *r2) {
    Mailbox *m = mb_for(kind);
    pthread_mutex_lock(&m->call_mu);
    pthread_mutex_lock(&m->mu);
    m->op = op; m->flag = flag; m->a0 = a0; m->a1 = a1; m->a2 = a2; m->f0 = f0; m->f1 = f1;
    m->in_ptr = NULL; m->in_len = 0;
    m->pcm_ptr = pcm_p; m->pcm_len = pcm_n;
    m->out_ptr = out_b; m->out_cap = out_b_cap;
    m->out_f_ptr = out_f; m->out_f_cap = out_f_cap;
    m->ret = 0; m->r0 = 0; m->r1 = 0; m->r2 = 0; m->out_len = 0;
    m->has_rep = false;
    m->has_req = true;
    pthread_cond_signal(&m->cv_req);
    while (!m->has_rep) pthread_cond_wait(&m->cv_rep, &m->mu);
    int64_t ret = m->ret;
    if (r0) *r0 = m->r0;
    if (r1) *r1 = m->r1;
    if (r2) *r2 = m->r2;
    m->has_rep = false;
    pthread_mutex_unlock(&m->mu);
    pthread_mutex_unlock(&m->call_mu);
    return ret;
}

// Worker side (called from persistent Blood worker loops)
int32_t bf_mb_wait(int32_t kind, int32_t *flag, uint64_t *a0, uint64_t *a1, uint64_t *a2, float *f0, float *f1) {
    Mailbox *m = mb_for(kind);
    pthread_mutex_lock(&m->mu);
    while (!m->has_req) pthread_cond_wait(&m->cv_req, &m->mu);
    int32_t op = m->op;
    if (flag) *flag = m->flag;
    if (a0) *a0 = m->a0;
    if (a1) *a1 = m->a1;
    if (a2) *a2 = m->a2;
    if (f0) *f0 = m->f0;
    if (f1) *f1 = m->f1;
    pthread_mutex_unlock(&m->mu);
    return op;
}

uint64_t bf_mb_in_bytes_len(int32_t kind) {
    Mailbox *m = mb_for(kind);
    return (uint64_t)m->in_len;
}

uint64_t bf_mb_in_bytes_copy(int32_t kind, uint8_t *dst, size_t cap) {
    Mailbox *m = mb_for(kind);
    size_t n = m->in_len < cap ? m->in_len : cap;
    if (dst && m->in_ptr && n) memcpy(dst, m->in_ptr, n);
    return (uint64_t)n;
}

uint64_t bf_mb_in_f32_len(int32_t kind) {
    Mailbox *m = mb_for(kind);
    return (uint64_t)m->pcm_len;
}

uint64_t bf_mb_in_f32_copy(int32_t kind, float *dst, size_t cap) {
    Mailbox *m = mb_for(kind);
    size_t n = m->pcm_len < cap ? m->pcm_len : cap;
    if (dst && m->pcm_ptr && n) memcpy(dst, m->pcm_ptr, n * sizeof(float));
    return (uint64_t)n;
}

uint64_t bf_mb_out_bytes_cap(int32_t kind) {
    Mailbox *m = mb_for(kind);
    return (uint64_t)m->out_cap;
}

uint64_t bf_mb_out_bytes_write(int32_t kind, const uint8_t *src, size_t len) {
    Mailbox *m = mb_for(kind);
    size_t n = len < m->out_cap ? len : m->out_cap;
    if (m->out_ptr && src && n) memcpy(m->out_ptr, src, n);
    m->out_len = n;
    return (uint64_t)n;
}

uint64_t bf_mb_out_f32_write(int32_t kind, const float *src, size_t len) {
    Mailbox *m = mb_for(kind);
    size_t n = len < m->out_f_cap ? len : m->out_f_cap;
    if (m->out_f_ptr && src && n) memcpy(m->out_f_ptr, src, n * sizeof(float));
    return (uint64_t)n;
}

void bf_mb_reply(int32_t kind, int64_t ret, uint64_t r0, uint64_t r1, uint64_t r2) {
    Mailbox *m = mb_for(kind);
    pthread_mutex_lock(&m->mu);
    m->ret = ret;
    m->r0 = r0;
    m->r1 = r1;
    m->r2 = r2;
    m->has_req = false;
    m->has_rep = true;
    pthread_cond_signal(&m->cv_rep);
    pthread_mutex_unlock(&m->mu);
}
