/*
 * CS Launcher X — in-process Java VM launcher.
 * The Android process (":game") hosts a second, full OpenJDK VM loaded from an imported runtime. This file
 *   - redirects stdout/stderr into the session log file and the launcher's log view,
 *   - starts the VM on a thread with a large stack (Minecraft's world generation recurses deeply),
 *   - reports the exit code back to the activity through the exit/abort hooks, instead of killing the process silently.
 */
#include "cs_common.h"
#include <dlfcn.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <unistd.h>
#include <fcntl.h>
#include <malloc.h>

#ifndef JNI_VERSION_1_8
#define JNI_VERSION_1_8 0x00010008 /* the NDK jni.h stops at 1.6; OpenJDK accepts 1.8 */
#endif
typedef jint (*CreateJavaVM_t)(JavaVM **, void **, void *);

/* ---------------------------------------------------------------- stdio redirection */
static int g_logFd = -1;
static pthread_t g_logThread;

/* Log lines may contain arbitrary bytes; JNI NewStringUTF only accepts modified UTF-8 (no 4-byte sequences). */
static void sanitize_utf8(char *s) {
    unsigned char *p = (unsigned char *)s;
    while (*p) {
        int len = (*p < 0x80) ? 1 : ((*p & 0xE0) == 0xC0) ? 2 : ((*p & 0xF0) == 0xE0) ? 3 : 0;
        int ok = len > 0;
        for (int i = 1; ok && i < len; i++) if ((p[i] & 0xC0) != 0x80) ok = 0;
        if (!ok) { *p = '?'; p++; continue; }
        p += len;
    }
}

static void *log_reader(void *arg) {
    int fd = (int)(intptr_t)arg;
    char buf[4096], line[8192]; size_t used = 0;
    for (;;) {
        ssize_t n = read(fd, buf, sizeof buf);
        if (n <= 0) break;
        if (g_logFd >= 0) { ssize_t off = 0; while (off < n) { ssize_t w = write(g_logFd, buf + off, n - off); if (w <= 0) break; off += w; } }
        for (ssize_t i = 0; i < n; i++) {
            char c = buf[i];
            if (c == '\n' || used == sizeof line - 1) {
                line[used] = 0; sanitize_utf8(line);
                __android_log_write(ANDROID_LOG_INFO, "CSGame", line);
                cs_host_log_line(line);
                used = 0;
                if (c == '\n') continue;
            }
            if (c != '\r') line[used++] = c;
        }
    }
    return NULL;
}

CS_EXPORT JNIEXPORT jboolean JNICALL Java_pro_cslauncher_app_game_NativeBridge_redirectStdio(JNIEnv *env, jclass c, jstring logPath) {
    const char *path = (*env)->GetStringUTFChars(env, logPath, NULL);
    g_logFd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    (*env)->ReleaseStringUTFChars(env, logPath, path);
    if (g_logFd < 0) { LOGE("cannot open game log"); return JNI_FALSE; }
    int p[2];
    if (pipe(p) != 0) return JNI_FALSE;
    setvbuf(stdout, NULL, _IOLBF, 0); setvbuf(stderr, NULL, _IONBF, 0);
    dup2(p[1], STDOUT_FILENO); dup2(p[1], STDERR_FILENO); close(p[1]);
    if (pthread_create(&g_logThread, NULL, log_reader, (void *)(intptr_t)p[0]) != 0) return JNI_FALSE;
    pthread_detach(g_logThread);
    return JNI_TRUE;
}

/* ---------------------------------------------------------------- VM launch */
typedef struct {
    char *libjvm; char *mainClass;
    char **options; int nOptions;
    char **args; int nArgs;
} LaunchSpec;

static void JNICALL on_vm_exit(jint code) {
    fflush(stdout); fflush(stderr);
    cs_host_jvm_exit(code);
    /* System.exit() must not return; the ":game" process ends here and the launcher process records the result. */
    _exit(code);
}
static void JNICALL on_vm_abort(void) {
    fflush(stdout); fflush(stderr);
    cs_host_jvm_exit(134);
    _exit(134);
}

static char **copy_array(JNIEnv *env, jobjectArray arr, int *n) {
    *n = arr ? (*env)->GetArrayLength(env, arr) : 0;
    char **out = calloc((size_t)*n + 1, sizeof(char *));
    for (int i = 0; i < *n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, arr, i);
        const char *u = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = strdup(u);
        (*env)->ReleaseStringUTFChars(env, s, u);
        (*env)->DeleteLocalRef(env, s);
    }
    return out;
}

/*
 * Android 11+ tags heap pointers (a non-zero top byte, checked by free()). HotSpot, LWJGL and other desktop native
 * code may strip or rebuild pointer bits, and the next free() then aborts the whole process with "Pointer tag for 0x...
 * was truncated". The manifest already opts out (allowNativeHeapPointerTagging="false"). This call is the runtime
 * fallback for builds or devices where that opt-out is not applied. Lowering TBI to NONE is allowed at any time;
 * pointers that are already tagged stay valid. Allocators that do not support the option return 0, which is harmless.
 */
static void disable_heap_pointer_tagging(void) {
#if defined(__aarch64__) && defined(M_BIONIC_SET_HEAP_TAGGING_LEVEL)
    int ok = mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    fprintf(stderr, "[CSLauncher] Heap pointer tagging %s\n", ok ? "disabled" : "unchanged (not supported or already off)");
#endif
}

/* The running game VM (NULL before JNI_CreateJavaVM returns and after DestroyJavaVM). */
static JavaVM *volatile g_game_vm;

static int run_vm(LaunchSpec *s) {
    disable_heap_pointer_tagging();
    void *h = dlopen(s->libjvm, RTLD_NOW | RTLD_GLOBAL);
    if (!h) { fprintf(stderr, "[CSLauncher] Cannot load libjvm: %s\n", dlerror()); return 201; }
    CreateJavaVM_t create = (CreateJavaVM_t)dlsym(h, "JNI_CreateJavaVM");
    if (!create) { fprintf(stderr, "[CSLauncher] libjvm has no JNI_CreateJavaVM\n"); return 202; }

    JavaVMOption *opts = calloc((size_t)s->nOptions + 2, sizeof(JavaVMOption));
    int n = 0;
    for (int i = 0; i < s->nOptions; i++) opts[n++].optionString = s->options[i];
    opts[n].optionString = "exit"; opts[n++].extraInfo = (void *)on_vm_exit;
    opts[n].optionString = "abort"; opts[n++].extraInfo = (void *)on_vm_abort;
    JavaVMInitArgs init = { .version = JNI_VERSION_1_8, .nOptions = n, .options = opts, .ignoreUnrecognized = JNI_FALSE };

    JavaVM *vm = NULL; JNIEnv *env = NULL;
    jint rc = create(&vm, (void **)&env, &init);
    if (rc != JNI_OK) { fprintf(stderr, "[CSLauncher] JNI_CreateJavaVM failed (%d)\n", rc); free(opts); return 203; }
    g_game_vm = vm;

    int exitCode = 0;
    char *cls = strdup(s->mainClass);
    for (char *p = cls; *p; p++) if (*p == '.') *p = '/';
    jclass main = (*env)->FindClass(env, cls);
    free(cls);
    if (!main) { (*env)->ExceptionDescribe(env); exitCode = 204; goto done; }
    jmethodID mid = (*env)->GetStaticMethodID(env, main, "main", "([Ljava/lang/String;)V");
    if (!mid) { (*env)->ExceptionDescribe(env); exitCode = 205; goto done; }
    jclass strCls = (*env)->FindClass(env, "java/lang/String");
    jobjectArray jargs = (*env)->NewObjectArray(env, s->nArgs, strCls, NULL);
    for (int i = 0; i < s->nArgs; i++) {
        jstring a = (*env)->NewStringUTF(env, s->args[i]);
        (*env)->SetObjectArrayElement(env, jargs, i, a);
        (*env)->DeleteLocalRef(env, a);
    }
    fprintf(stderr, "[CSLauncher] Entering %s.main\n", s->mainClass);
    (*env)->CallStaticVoidMethod(env, main, mid, jargs);
    if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionDescribe(env); exitCode = 1; }
done:
    /* Waits for non-daemon threads (the game's render thread) like the java launcher does. */
    (*vm)->DestroyJavaVM(vm);
    g_game_vm = NULL;
    free(opts);
    return exitCode;
}

static void *vm_thread(void *arg) {
    LaunchSpec *s = arg;
    int code = run_vm(s);
    fflush(stdout); fflush(stderr);
    cs_host_jvm_exit(code);
    return NULL;
}

/* Returns 0 when the VM thread was started; the result arrives later through NativeBridge.onJvmExit. */
CS_EXPORT JNIEXPORT jint JNICALL Java_pro_cslauncher_app_game_NativeBridge_launchJvm(JNIEnv *env, jclass c, jstring libjvm, jobjectArray options,
                                                                                   jstring mainClass, jobjectArray args, jint stackMb) {
    LaunchSpec *s = calloc(1, sizeof(LaunchSpec));
    const char *u = (*env)->GetStringUTFChars(env, libjvm, NULL); s->libjvm = strdup(u); (*env)->ReleaseStringUTFChars(env, libjvm, u);
    u = (*env)->GetStringUTFChars(env, mainClass, NULL); s->mainClass = strdup(u); (*env)->ReleaseStringUTFChars(env, mainClass, u);
    s->options = copy_array(env, options, &s->nOptions);
    s->args = copy_array(env, args, &s->nArgs);
    pthread_attr_t attr; pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, (size_t)(stackMb > 0 ? stackMb : 8) * 1024 * 1024);
    pthread_t t;
    int rc = pthread_create(&t, &attr, vm_thread, s);
    pthread_attr_destroy(&attr);
    if (rc != 0) return rc;
    pthread_detach(t);
    return 0;
}

/* Sets an environment variable in this process (read by the VM, GL4ES and Mesa before they initialise). */
CS_EXPORT JNIEXPORT void JNICALL Java_pro_cslauncher_app_game_NativeBridge_setEnv(JNIEnv *env, jclass c, jstring k, jstring v) {
    const char *ks = (*env)->GetStringUTFChars(env, k, NULL), *vs = (*env)->GetStringUTFChars(env, v, NULL);
    setenv(ks, vs, 1);
    (*env)->ReleaseStringUTFChars(env, k, ks); (*env)->ReleaseStringUTFChars(env, v, vs);
}

/* The game resolves relative paths (logs/, crash-reports/) against the working directory, like a desktop launcher sets it. */
CS_EXPORT JNIEXPORT jboolean JNICALL Java_pro_cslauncher_app_game_NativeBridge_chdir(JNIEnv *env, jclass c, jstring dir) {
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    int rc = chdir(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}

/*
 * Android's dynamic linker does not honour LD_LIBRARY_PATH changes made after process start and the
 * app linker namespace does not know about the JRE / LWJGL / renderer directories. Two things make
 * the in-process JVM work:
 *  1. extend the namespace search path via android_update_LD_LIBRARY_PATH (exported by libdl on all
 *     supported Android versions; looked up dynamically because it is not part of the public NDK);
 *  2. preload every runtime library by absolute path, in dependency order, with RTLD_GLOBAL so that
 *     later dlopen("libjava.so") calls made by HotSpot resolve to the already-loaded instance.
 */
typedef void (*update_ld_path_fn)(const char *);

CS_EXPORT JNIEXPORT jboolean JNICALL Java_pro_cslauncher_app_game_NativeBridge_updateLinkerPath(JNIEnv *env, jclass c, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    update_ld_path_fn fn = (update_ld_path_fn) dlsym(RTLD_DEFAULT, "android_update_LD_LIBRARY_PATH");
    if (!fn) fn = (update_ld_path_fn) dlsym(RTLD_DEFAULT, "__loader_android_update_LD_LIBRARY_PATH");
    if (!fn) {
        void *libdl = dlopen("libdl.so", RTLD_NOW);
        if (libdl) {
            fn = (update_ld_path_fn) dlsym(libdl, "android_update_LD_LIBRARY_PATH");
            if (!fn) fn = (update_ld_path_fn) dlsym(libdl, "__loader_android_update_LD_LIBRARY_PATH");
        }
    }
    if (fn) { fn(p); LOGI("linker search path updated"); }
    else LOGE("android_update_LD_LIBRARY_PATH unavailable; relying on absolute-path preloading");
    setenv("LD_LIBRARY_PATH", p, 1);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return fn ? JNI_TRUE : JNI_FALSE;
}

/* Returns null on success or "path: dlerror" for the first REQUIRED library that failed. Optional
 * libraries (required[i] == false) are attempted and failures only logged. */
CS_EXPORT JNIEXPORT jstring JNICALL Java_pro_cslauncher_app_game_NativeBridge_preloadLibraries(JNIEnv *env, jclass c, jobjectArray paths, jbooleanArray required) {
    jsize n = (*env)->GetArrayLength(env, paths);
    jboolean *req = (*env)->GetBooleanArrayElements(env, required, NULL);
    jstring result = NULL;
    for (jsize i = 0; i < n && result == NULL; i++) {
        jstring js = (jstring) (*env)->GetObjectArrayElement(env, paths, i);
        const char *p = (*env)->GetStringUTFChars(env, js, NULL);
        if (access(p, R_OK) != 0) {
            if (req[i]) { char buf[1200]; snprintf(buf, sizeof buf, "%s: file missing", p); result = (*env)->NewStringUTF(env, buf); }
        } else if (!dlopen(p, RTLD_NOW | RTLD_GLOBAL)) {
            const char *err = dlerror();
            LOGE("preload failed %s: %s", p, err ? err : "?");
            if (req[i]) { char buf[1600]; snprintf(buf, sizeof buf, "%s: %s", p, err ? err : "unknown dlopen error"); result = (*env)->NewStringUTF(env, buf); }
        } else LOGI("preloaded %s", p);
        (*env)->ReleaseStringUTFChars(env, js, p);
        (*env)->DeleteLocalRef(env, js);
    }
    (*env)->ReleaseBooleanArrayElements(env, required, req, JNI_ABORT);
    return result;
}

/* ------------------------------------------------------------------------------------------------ thread dump
 * Prints every Java thread of the game VM with its stack (like jstack) to stderr, which is the session log. Used when
 * the game seems stuck: before "Force stop", or when it writes nothing for a long time while starting, so the report
 * shows where it waits. Runs on its own new thread: Android threads are already attached to ART, and attaching one of
 * them to HotSpot as well would let HotSpot place its stack guard pages on a stack it does not own.
 */
static jobject dump_call(JNIEnv *e, jobject o, const char *cls, const char *name, const char *sig) {
    jclass c = (*e)->FindClass(e, cls); if (!c) return NULL;
    jmethodID m = (*e)->GetMethodID(e, c, name, sig);
    jobject r = m ? (*e)->CallObjectMethod(e, o, m) : NULL;
    (*e)->DeleteLocalRef(e, c);
    if ((*e)->ExceptionCheck(e)) { (*e)->ExceptionClear(e); return NULL; }
    return r;
}

static void dump_print(JNIEnv *e, const char *prefix, jobject str) {
    if (!str) return;
    const char *u = (*e)->GetStringUTFChars(e, (jstring)str, NULL);
    if (u) { fprintf(stderr, "%s%s\n", prefix, u); (*e)->ReleaseStringUTFChars(e, (jstring)str, u); }
}

static void *dump_thread(void *arg) {
    int *result = arg;
    JavaVM *vm = g_game_vm;
    if (!vm) { *result = -1; return NULL; }
    JNIEnv *e = NULL;
    JavaVMAttachArgs aa = { JNI_VERSION_1_6, "CSLauncher thread dump", NULL };
    if ((*vm)->AttachCurrentThreadAsDaemon(vm, &e, &aa) != JNI_OK || !e) { *result = -2; return NULL; }
    int count = 0;
    jclass thr = (*e)->FindClass(e, "java/lang/Thread");
    jmethodID all = thr ? (*e)->GetStaticMethodID(e, thr, "getAllStackTraces", "()Ljava/util/Map;") : NULL;
    jobject map = all ? (*e)->CallStaticObjectMethod(e, thr, all) : NULL;
    if ((*e)->ExceptionCheck(e)) { (*e)->ExceptionClear(e); map = NULL; }
    jobject set = map ? dump_call(e, map, "java/util/Map", "entrySet", "()Ljava/util/Set;") : NULL;
    jobjectArray entries = set ? (jobjectArray)dump_call(e, set, "java/util/Set", "toArray", "()[Ljava/lang/Object;") : NULL;
    fprintf(stderr, "[CSLauncher] ===== Java thread dump =====\n");
    if (entries) {
        jsize n = (*e)->GetArrayLength(e, entries);
        for (jsize i = 0; i < n; i++) {
            (*e)->PushLocalFrame(e, 64);
            jobject en = (*e)->GetObjectArrayElement(e, entries, i);
            jobject t = dump_call(e, en, "java/util/Map$Entry", "getKey", "()Ljava/lang/Object;");
            jobjectArray st = (jobjectArray)dump_call(e, en, "java/util/Map$Entry", "getValue", "()Ljava/lang/Object;");
            if (t) {
                jobject name = dump_call(e, t, "java/lang/Thread", "getName", "()Ljava/lang/String;");
                jobject state = dump_call(e, t, "java/lang/Thread", "getState", "()Ljava/lang/Thread$State;");
                jobject stateStr = state ? dump_call(e, state, "java/lang/Object", "toString", "()Ljava/lang/String;") : NULL;
                const char *nu = name ? (*e)->GetStringUTFChars(e, (jstring)name, NULL) : NULL;
                const char *su = stateStr ? (*e)->GetStringUTFChars(e, (jstring)stateStr, NULL) : NULL;
                fprintf(stderr, "\"%s\" %s\n", nu ? nu : "?", su ? su : "");
                if (nu) (*e)->ReleaseStringUTFChars(e, (jstring)name, nu);
                if (su) (*e)->ReleaseStringUTFChars(e, (jstring)stateStr, su);
                count++;
            }
            if (st) {
                jsize m = (*e)->GetArrayLength(e, st);
                for (jsize k = 0; k < m && k < 80; k++) {
                    jobject el = (*e)->GetObjectArrayElement(e, st, k);
                    dump_print(e, "\tat ", el ? dump_call(e, el, "java/lang/Object", "toString", "()Ljava/lang/String;") : NULL);
                    (*e)->DeleteLocalRef(e, el);
                }
                if (m > 80) fprintf(stderr, "\t... %d more\n", (int)(m - 80));
            }
            (*e)->PopLocalFrame(e, NULL);
        }
    } else fprintf(stderr, "[CSLauncher] (the VM did not return its threads)\n");
    fprintf(stderr, "[CSLauncher] ===== end of thread dump (%d threads) =====\n", count);
    fflush(stderr);
    (*vm)->DetachCurrentThread(vm);
    *result = count;
    return NULL;
}

/* Returns the number of threads printed, -1 when no game VM is running, -2 if it could not be reached. Blocks. */
CS_EXPORT JNIEXPORT jint JNICALL Java_pro_cslauncher_app_game_NativeBridge_dumpJavaThreads(JNIEnv *env, jclass c) {
    (void)env; (void)c;
    if (!g_game_vm) return -1;
    int result = -2;
    pthread_attr_t a; pthread_attr_init(&a); pthread_attr_setstacksize(&a, 2 * 1024 * 1024);
    pthread_t t;
    int rc = pthread_create(&t, &a, dump_thread, &result);
    pthread_attr_destroy(&a);
    if (rc != 0) return -2;
    pthread_join(t, NULL);
    return result;
}

/*
 * Linker-namespace fix for LWJGL (Android 8 - 10).
 * LWJGL's DynamicLinkLoader.ndlopen is compiled as a tail call ("b dlopen"), so the return address bionic's dlopen
 * sees belongs to the JVM's generated native-call stub, not to liblwjgl.so. The linker cannot attribute such an
 * address to any library and uses the "(anonymous)" namespace. On Android 8 - 10 that namespace is separate from the
 * app's class-loader namespace and may only open libraries from the APK's lib folder. Two things then break:
 *   - org.lwjgl.glfw.libname (libcsglfw.so in the APK) is loaded a SECOND time into "(anonymous)"; that copy never
 *     receives the game surface from the activity, so the game waits for a window forever;
 *   - renderer, OpenAL and other libraries under files/ are "not accessible for the namespace (anonymous)".
 * Fix: load liblwjgl.so ourselves before the JVM does (HotSpot's System.load then reuses this instance) and point its
 * dlopen import at a wrapper here that calls dlopen normally, so the caller is libcsbridge in the app namespace.
 */
#include <link.h>
#include <sys/mman.h>
#include <elf.h>

__attribute__((noinline)) static void *cs_dlopen_app_ns(const char *file, int flags) {
    void *h = dlopen(file, flags);
    __asm__ volatile("" : : "r"(h) : "memory");   /* keeps this a real call (not a tail call): the caller is this library */
    return h;
}

#if defined(__aarch64__)
#define CS_R_JUMP_SLOT 1026
#define CS_R_GLOB_DAT 1025
#define CS_R_ABS64 257
#elif defined(__x86_64__)
#define CS_R_JUMP_SLOT 7
#define CS_R_GLOB_DAT 6
#define CS_R_ABS64 1
#endif

/* Protection of the page holding addr, from /proc/self/maps (-1 if unknown). */
static int page_prot(uintptr_t addr) {
    FILE *f = fopen("/proc/self/maps", "re");
    if (!f) return -1;
    char line[512]; int prot = -1;
    while (fgets(line, sizeof line, f)) {
        unsigned long lo, hi; char perm[5] = {0};
        if (sscanf(line, "%lx-%lx %4s", &lo, &hi, perm) != 3) continue;
        if (addr >= lo && addr < hi) {
            prot = (perm[0] == 'r' ? PROT_READ : 0) | (perm[1] == 'w' ? PROT_WRITE : 0) | (perm[2] == 'x' ? PROT_EXEC : 0);
            break;
        }
    }
    fclose(f);
    return prot;
}

typedef struct { uintptr_t probe; int found; int patched; int failed; } got_ctx;

#if defined(CS_R_JUMP_SLOT)
static void patch_relocs(uintptr_t bias, const ElfW(Rela) *rel, size_t size, const ElfW(Sym) *symtab, const char *strtab, got_ctx *c) {
    long page = sysconf(_SC_PAGESIZE);
    for (size_t i = 0; rel && i < size / sizeof(ElfW(Rela)); i++) {
        unsigned long type = ELF64_R_TYPE(rel[i].r_info), sym = ELF64_R_SYM(rel[i].r_info);
        if ((type != CS_R_JUMP_SLOT && type != CS_R_GLOB_DAT && type != CS_R_ABS64) || sym == 0) continue;
        if (strcmp(strtab + symtab[sym].st_name, "dlopen") != 0) continue;
        void **slot = (void **)(bias + rel[i].r_offset);
        uintptr_t pg = (uintptr_t)slot & ~(uintptr_t)(page - 1);
        int prot = page_prot((uintptr_t)slot);
        if (prot < 0) prot = PROT_READ;
        if (!(prot & PROT_WRITE) && mprotect((void *)pg, page, prot | PROT_WRITE) != 0) { c->failed++; continue; }
        *slot = (void *)cs_dlopen_app_ns;
        if (!(prot & PROT_WRITE)) mprotect((void *)pg, page, prot);
        c->patched++;
    }
}
#endif

static int got_cb(struct dl_phdr_info *info, size_t size, void *data) {
    got_ctx *c = (got_ctx *)data;
    const ElfW(Phdr) *dynph = NULL; int contains = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type == PT_LOAD && c->probe >= info->dlpi_addr + ph->p_vaddr && c->probe < info->dlpi_addr + ph->p_vaddr + ph->p_memsz) contains = 1;
        if (ph->p_type == PT_DYNAMIC) dynph = ph;
    }
    if (!contains) return 0;
    c->found = 1;
#if defined(CS_R_JUMP_SLOT)
    if (!dynph) return 1;
    uintptr_t bias = info->dlpi_addr;
    const ElfW(Dyn) *d = (const ElfW(Dyn) *)(bias + dynph->p_vaddr);
    /* bionic leaves d_ptr values as offsets; glibc rewrites them to addresses. Accept both. */
#define CS_DPTR(v) ((uintptr_t)(v) < bias ? bias + (uintptr_t)(v) : (uintptr_t)(v))
    const ElfW(Sym) *symtab = NULL; const char *strtab = NULL;
    const ElfW(Rela) *jmprel = NULL, *rela = NULL; size_t jmpsz = 0, relasz = 0;
    for (; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB: symtab = (const ElfW(Sym) *)CS_DPTR(d->d_un.d_ptr); break;
            case DT_STRTAB: strtab = (const char *)CS_DPTR(d->d_un.d_ptr); break;
            case DT_JMPREL: jmprel = (const ElfW(Rela) *)CS_DPTR(d->d_un.d_ptr); break;
            case DT_PLTRELSZ: jmpsz = d->d_un.d_val; break;
            case DT_RELA: rela = (const ElfW(Rela) *)CS_DPTR(d->d_un.d_ptr); break;
            case DT_RELASZ: relasz = d->d_un.d_val; break;
        }
    }
    if (!symtab || !strtab) return 1;
    patch_relocs(bias, jmprel, jmpsz, symtab, strtab, c);
    patch_relocs(bias, rela, relasz, symtab, strtab, c);
#undef CS_DPTR
#endif
    return 1;
}

/* Returns a one-line status for the game log. */
CS_EXPORT JNIEXPORT jstring JNICALL Java_pro_cslauncher_app_game_NativeBridge_fixLwjglLinker(JNIEnv *env, jclass c, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    char msg[700];
    void *h = dlopen(p, RTLD_NOW);   /* local: liblwjgl's own exports must not interpose other libraries */
    if (!h) {
        const char *e = dlerror();
        snprintf(msg, sizeof msg, "could not load %s (%s)", p, e ? e : "?");
    } else {
        void *probe = dlsym(h, "Java_org_lwjgl_system_linux_DynamicLinkLoader_ndlopen");
        if (!probe) snprintf(msg, sizeof msg, "%s has no DynamicLinkLoader; nothing to do", p);
        else {
            got_ctx ctx = { (uintptr_t)probe, 0, 0, 0 };
            dl_iterate_phdr(got_cb, &ctx);
            if (ctx.patched > 0) snprintf(msg, sizeof msg, "ok (%d import%s routed through the app namespace)", ctx.patched, ctx.patched == 1 ? "" : "s");
            else snprintf(msg, sizeof msg, "not applied (found=%d, failed=%d)", ctx.found, ctx.failed);
        }
    }
    (*env)->ReleaseStringUTFChars(env, path, p);
    LOGI("LWJGL linker fix: %s", msg);
    return (*env)->NewStringUTF(env, msg);
}
