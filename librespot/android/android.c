// Android backend for librespot: POSIX LRU disk cache, app-private secure vault,
// and pluggable HTTP/WebSocket hooks driven by Android OkHttp over JNI.
#define _GNU_SOURCE
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <errno.h>
#include <fcntl.h>
#include <unistd.h>
#include <dirent.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <pthread.h>
#include <stdatomic.h>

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

static pthread_mutex_t g_env_mu = PTHREAD_MUTEX_INITIALIZER;
static BfAndroidNetHooks g_hooks;
static bool g_hooks_ready = false;
static char g_vault_dir[512] = "";
static char g_os_ver[64] = "Android 15";

void bm_android_configure(const uint8_t *vault_dir, size_t vlen,
                          const uint8_t *os_ver, size_t olen,
                          uint64_t hooks_addr) {
    pthread_mutex_lock(&g_env_mu);
    if (vault_dir && vlen > 0 && vlen < sizeof(g_vault_dir)) {
        memcpy(g_vault_dir, vault_dir, vlen);
        g_vault_dir[vlen] = '\0';
    }
    if (os_ver && olen > 0 && olen < sizeof(g_os_ver)) {
        memcpy(g_os_ver, os_ver, olen);
        g_os_ver[olen] = '\0';
    }
    if (hooks_addr != 0) {
        memcpy(&g_hooks, (const void *)(uintptr_t)hooks_addr, sizeof(BfAndroidNetHooks));
        g_hooks_ready = true;
    }
    pthread_mutex_unlock(&g_env_mu);
}

// ---- HTTP & WebSocket forwarding to Kotlin OkHttp hooks

uint64_t bm_http_start(const uint8_t *method, size_t mn, const uint8_t *url, size_t un,
                       const uint8_t *headers, size_t hn, const uint8_t *body, size_t bn,
                       uint32_t timeout_ms, int32_t gentle) {
    if (!g_hooks_ready || !g_hooks.http_start) return 0;
    return g_hooks.http_start(method, mn, url, un, headers, hn, body, bn, timeout_ms, gentle);
}

int64_t bm_http_under_way(void) {
    if (!g_hooks_ready || !g_hooks.http_under_way) return 0;
    return g_hooks.http_under_way();
}

int32_t bm_http_state(uint64_t h) {
    if (!g_hooks_ready || !g_hooks.http_state) return 2;
    return g_hooks.http_state(h);
}

int32_t bm_http_status(uint64_t h) {
    if (!g_hooks_ready || !g_hooks.http_status) return 0;
    return g_hooks.http_status(h);
}

uint64_t bm_http_header(uint64_t h, const uint8_t *name, size_t nn, uint8_t *out, size_t cap) {
    if (!g_hooks_ready || !g_hooks.http_header) return 0;
    return g_hooks.http_header(h, name, nn, out, cap);
}

uint64_t bm_http_why(uint64_t h, uint8_t *out, size_t cap) {
    if (!g_hooks_ready || !g_hooks.http_why) {
        const char *msg = "network bridge not initialized";
        size_t n = strlen(msg);
        if (n > cap) n = cap;
        if (out && n) memcpy(out, msg, n);
        return n;
    }
    return g_hooks.http_why(h, out, cap);
}

uint64_t bm_http_take(uint64_t h, uint8_t *out, size_t cap) {
    if (!g_hooks_ready || !g_hooks.http_take) return 0;
    return g_hooks.http_take(h, out, cap);
}

void bm_http_wait(uint64_t h, uint32_t ms) {
    if (g_hooks_ready && g_hooks.http_wait) g_hooks.http_wait(h, ms);
}

void bm_http_drop(uint64_t h) {
    if (g_hooks_ready && g_hooks.http_drop) g_hooks.http_drop(h);
}

uint64_t bm_ws_start(const uint8_t *url, size_t un) {
    if (!g_hooks_ready || !g_hooks.ws_start) return 0;
    return g_hooks.ws_start(url, un);
}

int64_t bm_ws_size(uint64_t h) {
    if (!g_hooks_ready || !g_hooks.ws_size) return -2;
    return g_hooks.ws_size(h);
}

uint64_t bm_ws_take(uint64_t h, uint8_t *out, size_t cap) {
    if (!g_hooks_ready || !g_hooks.ws_take) return 0;
    return g_hooks.ws_take(h, out, cap);
}

void bm_ws_send(uint64_t h, const uint8_t *msg, size_t mn) {
    if (g_hooks_ready && g_hooks.ws_send) g_hooks.ws_send(h, msg, mn);
}

int64_t bm_ws_ping(uint64_t h, int32_t send) {
    if (!g_hooks_ready || !g_hooks.ws_ping) return 0;
    return g_hooks.ws_ping(h, send);
}

void bm_ws_drop(uint64_t h) {
    if (g_hooks_ready && g_hooks.ws_drop) g_hooks.ws_drop(h);
}

// ---- Vault (delegates to Android Keystore hook when present, fallback to 0600 private file)

static void make_dirs_recursive(const char *path) {
    char tmp[1024];
    size_t len = strlen(path);
    if (len == 0 || len >= sizeof(tmp)) return;
    memcpy(tmp, path, len + 1);
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') {
            *p = '\0';
            mkdir(tmp, 0700);
            *p = '/';
        }
    }
    mkdir(tmp, 0700);
}

static bool vault_path(char *dst, size_t cap, const uint8_t *s, size_t sn, const uint8_t *a, size_t an) {
    if (g_vault_dir[0] == '\0') return false;
    make_dirs_recursive(g_vault_dir);
    uint64_t h = 1469598103934665603ULL;
    for (size_t i = 0; i < sn; i++) { h ^= s[i]; h *= 1099511628211ULL; }
    h ^= 0xff; h *= 1099511628211ULL;
    for (size_t i = 0; i < an; i++) { h ^= a[i]; h *= 1099511628211ULL; }
    int w = snprintf(dst, cap, "%s/vault_%016llx.bin", g_vault_dir, (unsigned long long)h);
    return w > 0 && (size_t)w < cap;
}

int32_t bm_key_set(const uint8_t *s, size_t sn, const uint8_t *a, size_t an,
                   const uint8_t *d, size_t dn, int32_t quiet) {
    (void)quiet;
    if (g_hooks_ready && g_hooks.key_set) return g_hooks.key_set(s, sn, a, an, d, dn);
    char p[1024], tp[1040];
    if (!vault_path(p, sizeof(p), s, sn, a, an)) return -1;
    snprintf(tp, sizeof(tp), "%s.tmp", p);
    int fd = open(tp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return -errno;
    size_t written = 0;
    while (written < dn) {
        ssize_t n = write(fd, d + written, dn - written);
        if (n <= 0) { close(fd); unlink(tp); return -errno; }
        written += (size_t)n;
    }
    fsync(fd);
    close(fd);
    if (rename(tp, p) != 0) { unlink(tp); return -errno; }
    return 0;
}

int32_t bm_key_get(const uint8_t *s, size_t sn, const uint8_t *a, size_t an,
                   uint8_t *out, size_t cap, uint64_t *n, int32_t quiet) {
    (void)quiet;
    if (g_hooks_ready && g_hooks.key_get) return g_hooks.key_get(s, sn, a, an, out, cap, n);
    char p[1024];
    if (!vault_path(p, sizeof(p), s, sn, a, an)) return -25300;
    int fd = open(p, O_RDONLY);
    if (fd < 0) return (errno == ENOENT) ? -25300 : -errno;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < 0) { close(fd); return -25300; }
    size_t sz = (size_t)st.st_size;
    if (sz > cap) { close(fd); return -50; }
    size_t got = 0;
    while (got < sz) {
        ssize_t r = read(fd, out + got, sz - got);
        if (r <= 0) break;
        got += (size_t)r;
    }
    close(fd);
    if (n) *n = got;
    return 0;
}

int32_t bm_key_delete(const uint8_t *s, size_t sn, const uint8_t *a, size_t an, int32_t quiet) {
    (void)quiet;
    if (g_hooks_ready && g_hooks.key_delete) return g_hooks.key_delete(s, sn, a, an);
    char p[1024];
    if (!vault_path(p, sizeof(p), s, sn, a, an)) return -25300;
    if (unlink(p) != 0 && errno != ENOENT) return -errno;
    return 0;
}

uint64_t bm_os_version(uint8_t *out, size_t cap) {
    size_t n = strlen(g_os_ver);
    if (n > cap) n = cap;
    if (out && n) memcpy(out, g_os_ver, n);
    return n;
}

// ---- POSIX LRU disk cache

typedef struct BMDiskFile {
    int fd;
    char *folder;
    char *name;
    uint64_t most;
    _Atomic bool shut;
} BMDiskFile;

static bool is_ours(const char *n) {
    size_t len = strlen(n);
    if (len != 45) return false;
    if (strspn(n, "0123456789abcdef") != 40) return false;
    return !strcmp(n + 40, ".song") || !strcmp(n + 40, ".fact") || !strcmp(n + 40, ".temp");
}

typedef struct { char name[46]; uint64_t size; time_t mtime; } KeptFile;

static int cmp_older(const void *a, const void *b) {
    const KeptFile *x = (const KeptFile *)a;
    const KeptFile *y = (const KeptFile *)b;
    return (x->mtime < y->mtime) ? -1 : (x->mtime > y->mtime ? 1 : 0);
}

static char *dup_bytes(const uint8_t *p, size_t n) {
    char *s = (char *)malloc(n + 1);
    if (!s) return NULL;
    if (n) memcpy(s, p, n);
    s[n] = '\0';
    return s;
}

static uint64_t disk_scan_trim(const char *folder, uint64_t most, const char *spare) {
    DIR *d = opendir(folder);
    if (!d) return 0;
    KeptFile *all = NULL;
    size_t n = 0, cap = 0;
    uint64_t sum = 0;
    struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        if (!is_ours(e->d_name)) continue;
        struct stat st;
        if (fstatat(dirfd(d), e->d_name, &st, AT_SYMLINK_NOFOLLOW) != 0 || !S_ISREG(st.st_mode)) continue;
        if (n == cap) {
            cap = cap ? cap * 2 : 64;
            KeptFile *m = (KeptFile *)realloc(all, cap * sizeof(KeptFile));
            if (!m) break;
            all = m;
        }
        strcpy(all[n].name, e->d_name);
        all[n].size = (uint64_t)st.st_size;
        all[n].mtime = st.st_mtime;
        sum += all[n].size;
        n++;
    }
    if (most < UINT64_MAX && sum > most && all) {
        qsort(all, n, sizeof(KeptFile), cmp_older);
        for (size_t i = 0; i < n && sum > most; i++) {
            if (spare && strcmp(spare, all[i].name) == 0) continue;
            if (unlinkat(dirfd(d), all[i].name, 0) == 0) sum -= all[i].size;
        }
    }
    free(all);
    closedir(d);
    return sum;
}

uint64_t bm_disk_open(const uint8_t *folder, size_t fn, const uint8_t *name, size_t nn,
                      uint64_t most, int32_t afresh) {
    if (!folder || fn == 0 || !name || nn == 0) return 0;
    char *f = dup_bytes(folder, fn);
    char *nm = dup_bytes(name, nn);
    if (!f || !nm) { free(f); free(nm); return 0; }
    make_dirs_recursive(f);
    char path[1024];
    int w = snprintf(path, sizeof(path), "%s/%s", f, nm);
    if (w <= 0 || (size_t)w >= sizeof(path)) { free(f); free(nm); return 0; }
    if (afresh) unlink(path);
    int fd = open(path, O_RDWR | O_CREAT, 0600);
    if (fd < 0) { free(f); free(nm); return 0; }
    if (most > 0) disk_scan_trim(f, most, nm);
    BMDiskFile *df = (BMDiskFile *)calloc(1, sizeof(BMDiskFile));
    if (!df) { close(fd); free(f); free(nm); return 0; }
    df->fd = fd;
    df->folder = f;
    df->name = nm;
    df->most = most;
    atomic_store(&df->shut, false);
    return (uint64_t)(uintptr_t)df;
}

uint64_t bm_disk_length(uint64_t h) {
    BMDiskFile *df = (BMDiskFile *)(uintptr_t)h;
    if (!df || df->fd < 0) return 0;
    struct stat st;
    if (fstat(df->fd, &st) != 0 || st.st_size < 0) return 0;
    return (uint64_t)st.st_size;
}

int32_t bm_disk_get(uint64_t h, uint64_t at, uint8_t *out, size_t cap) {
    BMDiskFile *df = (BMDiskFile *)(uintptr_t)h;
    if (!df || df->fd < 0 || !out) return 0;
    size_t got = 0;
    while (got < cap) {
        ssize_t r = pread(df->fd, out + got, cap - got, (off_t)(at + got));
        if (r <= 0) return 0;
        got += (size_t)r;
    }
    return 1;
}

int32_t bm_disk_put(uint64_t h, uint64_t at, const uint8_t *data, size_t dn,
                    uint64_t mark_at, const uint8_t *mark, size_t mn) {
    BMDiskFile *df = (BMDiskFile *)(uintptr_t)h;
    if (!df || df->fd < 0 || atomic_load(&df->shut)) return 0;
    size_t w = 0;
    while (w < dn) {
        ssize_t n = pwrite(df->fd, data + w, dn - w, (off_t)(at + w));
        if (n <= 0) { atomic_store(&df->shut, true); return 0; }
        w += (size_t)n;
    }
    w = 0;
    while (w < mn) {
        ssize_t n = pwrite(df->fd, mark + w, mn - w, (off_t)(mark_at + w));
        if (n <= 0) { atomic_store(&df->shut, true); return 0; }
        w += (size_t)n;
    }
    return 1;
}

int32_t bm_disk_state(uint64_t h) {
    BMDiskFile *df = (BMDiskFile *)(uintptr_t)h;
    if (!df || df->fd < 0 || atomic_load(&df->shut)) return 2;
    return 0;
}

void bm_disk_close(uint64_t h) {
    BMDiskFile *df = (BMDiskFile *)(uintptr_t)h;
    if (!df) return;
    if (df->fd >= 0) close(df->fd);
    free(df->folder);
    free(df->name);
    free(df);
}

uint64_t bm_disk_note(const uint8_t *folder, size_t fn, const uint8_t *name, size_t nn,
                      uint8_t *out, size_t cap) {
    if (!folder || fn == 0 || !name || nn == 0 || !out) return 0;
    char *f = dup_bytes(folder, fn);
    char *nm = dup_bytes(name, nn);
    if (!f || !nm) { free(f); free(nm); return 0; }
    char path[1024];
    int w = snprintf(path, sizeof(path), "%s/%s", f, nm);
    free(f); free(nm);
    if (w <= 0 || (size_t)w >= sizeof(path)) return 0;
    int fd = open(path, O_RDONLY);
    if (fd < 0) return 0;
    size_t got = 0;
    while (got < cap) {
        ssize_t r = read(fd, out + got, cap - got);
        if (r <= 0) break;
        got += (size_t)r;
    }
    close(fd);
    return got;
}

void bm_disk_note_put(const uint8_t *folder, size_t fn, const uint8_t *name, size_t nn,
                      const uint8_t *data, size_t dn) {
    if (!folder || fn == 0 || !name || nn == 0) return;
    char *f = dup_bytes(folder, fn);
    char *nm = dup_bytes(name, nn);
    if (!f || !nm) { free(f); free(nm); return; }
    make_dirs_recursive(f);
    char path[1024], tp[1040];
    int w = snprintf(path, sizeof(path), "%s/%s", f, nm);
    free(f); free(nm);
    if (w <= 0 || (size_t)w >= sizeof(path)) return;
    snprintf(tp, sizeof(tp), "%s.tmp", path);
    int fd = open(tp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return;
    size_t written = 0;
    while (written < dn) {
        ssize_t n = write(fd, data + written, dn - written);
        if (n <= 0) { close(fd); unlink(tp); return; }
        written += (size_t)n;
    }
    close(fd);
    rename(tp, path);
}

uint64_t bm_disk_size(const uint8_t *folder, size_t fn) {
    if (!folder || fn == 0) return 0;
    char *f = dup_bytes(folder, fn);
    if (!f) return 0;
    uint64_t sz = disk_scan_trim(f, UINT64_MAX, NULL);
    free(f);
    return sz;
}

void bm_disk_clear(const uint8_t *folder, size_t fn) {
    if (!folder || fn == 0) return;
    char *f = dup_bytes(folder, fn);
    if (!f) return;
    disk_scan_trim(f, 0, NULL);
    free(f);
}
