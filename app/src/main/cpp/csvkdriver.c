/*
 * CS Launcher X — libcsvkdriver.so
 *
 *  1. Opens the Vulkan loader the game uses (cs_vk_open_loader):
 *       - "system": the platform loader libvulkan.so with the vendor driver,
 *       - "turnip": a private copy of the platform loader whose driver lookup is redirected to the bundled Mesa Turnip
 *         driver (libvulkan_freedreno.so) through libadrenotools. The platform loader still provides
 *         VK_KHR_android_surface / VK_KHR_swapchain on top of the driver, exactly as with the vendor driver.
 *  2. Probes what a loader really offers (JNI VulkanProbe.nativeProbe): instance version, the device's apiVersion,
 *     driver version/name, device extensions and the features Minecraft's Vulkan backend and VulkanMod enable.
 *     The result is JSON; the requirement rules live in Kotlin (core/renderer/Vulkan.kt) so they are unit tested.
 *
 * libadrenotools is loaded with dlopen from the app's native library directory (arm64-v8a only); other ABIs report
 * Turnip as unavailable.
 */
#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <vulkan/vulkan.h>
#include <android/api-level.h>
#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define EXPORT __attribute__((visibility("default")))
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "CSVkDriver", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "CSVkDriver", __VA_ARGS__)

#define TURNIP_SONAME "libvulkan_freedreno.so"
#define ADRENOTOOLS_DRIVER_CUSTOM (1 << 0)
typedef void *(*PFN_adrenotools_open_libvulkan)(int, int, const char *, const char *, const char *, const char *, const char *, void **);

static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static void *g_handles[2];

static void set_err(char *err, size_t n, const char *fmt, ...) {
    if (!err || !n) return;
    va_list ap; va_start(ap, fmt); vsnprintf(err, n, fmt, ap); va_end(ap);
}

static void dir_with_slash(char *out, size_t n, const char *dir) {
    size_t l = strlen(dir);
    snprintf(out, n, "%s%s", dir, (l && dir[l - 1] == '/') ? "" : "/");
}

static void *open_turnip(const char *hookDir, const char *turnipDir, char *err, size_t n) {
    if (android_get_device_api_level() < 29) { set_err(err, n, "Turnip needs Android 10 or newer"); return NULL; }
    if (!hookDir || !*hookDir) { set_err(err, n, "the app's native library directory is unknown"); return NULL; }
    if (!turnipDir || !*turnipDir) { set_err(err, n, "the Turnip component is not installed"); return NULL; }
    char hook[1024], drvDir[1024], path[1200];
    dir_with_slash(hook, sizeof hook, hookDir); dir_with_slash(drvDir, sizeof drvDir, turnipDir);
    struct stat st;
    snprintf(path, sizeof path, "%s%s", drvDir, TURNIP_SONAME);
    if (stat(path, &st) != 0) { set_err(err, n, "%s is missing", path); return NULL; }
    snprintf(path, sizeof path, "%slibadrenotools.so", hook);
    void *at = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!at) { set_err(err, n, "libadrenotools could not be loaded: %s", dlerror()); return NULL; }
    PFN_adrenotools_open_libvulkan open = (PFN_adrenotools_open_libvulkan)dlsym(at, "adrenotools_open_libvulkan");
    if (!open) { set_err(err, n, "adrenotools_open_libvulkan missing"); return NULL; }
    void *h = open(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM, NULL, hook, drvDir, TURNIP_SONAME, NULL, NULL);
    if (!h) { set_err(err, n, "adrenotools could not open a Vulkan loader for Turnip"); return NULL; }
    return h;
}

/* driver: 0 = system, 1 = Turnip. Returns a dlopen handle exporting vkGetInstanceProcAddr, or NULL with err set. */
EXPORT void *cs_vk_open_loader(int driver, const char *hookDir, const char *turnipDir, char *err, size_t n) {
    if (driver < 0 || driver > 1) { set_err(err, n, "unknown driver %d", driver); return NULL; }
    pthread_mutex_lock(&g_mu);
    void *h = g_handles[driver];
    if (!h) {
        if (driver == 0) {
            h = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
            if (!h) set_err(err, n, "libvulkan.so: %s", dlerror());
        } else {
            h = open_turnip(hookDir, turnipDir, err, n);
        }
        if (h && !dlsym(h, "vkGetInstanceProcAddr")) { set_err(err, n, "vkGetInstanceProcAddr missing in the loader"); h = NULL; }
        g_handles[driver] = h;   /* never dlclose'd: drivers do not support being unloaded */
    }
    pthread_mutex_unlock(&g_mu);
    return h;
}

/* ------------------------------------------------------------------------------------------------ JSON writer */
typedef struct { char *buf; size_t len, cap; } sb;
static void sb_put(sb *s, const char *t, size_t n) {
    if (s->len + n + 1 > s->cap) {
        size_t c = s->cap ? s->cap : 4096; while (c < s->len + n + 1) c *= 2;
        char *b = realloc(s->buf, c); if (!b) return; s->buf = b; s->cap = c;
    }
    memcpy(s->buf + s->len, t, n); s->len += n; s->buf[s->len] = 0;
}
static void sb_raw(sb *s, const char *t) { sb_put(s, t, strlen(t)); }
static void sb_fmt(sb *s, const char *fmt, ...) { char t[256]; va_list ap; va_start(ap, fmt); vsnprintf(t, sizeof t, fmt, ap); va_end(ap); sb_raw(s, t); }
static void sb_str(sb *s, const char *v) {
    sb_raw(s, "\"");
    for (const unsigned char *p = (const unsigned char *)(v ? v : ""); *p; p++) {
        if (*p == '"' || *p == '\\') { char e[3] = { '\\', (char)*p, 0 }; sb_raw(s, e); }
        else if (*p < 0x20) sb_fmt(s, "\\u%04x", *p);
        else sb_put(s, (const char *)p, 1);
    }
    sb_raw(s, "\"");
}
static void sb_key(sb *s, const char *k) { if (s->len > 1) sb_raw(s, ","); sb_str(s, k); sb_raw(s, ":"); }
static void sb_kstr(sb *s, const char *k, const char *v) { sb_key(s, k); sb_str(s, v); }
static void sb_kint(sb *s, const char *k, long long v) { sb_key(s, k); sb_fmt(s, "%lld", v); }
static void sb_kbool(sb *s, const char *k, int v) { sb_key(s, k); sb_raw(s, v ? "true" : "false"); }
static void ver_str(char *out, size_t n, uint32_t v) { snprintf(out, n, "%u.%u.%u", VK_API_VERSION_MAJOR(v), VK_API_VERSION_MINOR(v), VK_API_VERSION_PATCH(v)); }

static int has_ext(const VkExtensionProperties *e, uint32_t n, const char *name) {
    for (uint32_t i = 0; i < n; i++) if (strcmp(e[i].extensionName, name) == 0) return 1;
    return 0;
}

/* Probes the loader opened for `driver`; always returns a JSON object (with "error" when something failed). */
static char *probe_json(int driver, const char *hookDir, const char *turnipDir) {
    sb s = { 0 }; sb_raw(&s, "{");
    sb_kstr(&s, "driver", driver == 1 ? "turnip" : "system");
    char err[512] = { 0 };
    void *h = cs_vk_open_loader(driver, hookDir, turnipDir, err, sizeof err);
    if (!h) { sb_kstr(&s, "error", err); sb_raw(&s, "}"); return s.buf; }
    PFN_vkGetInstanceProcAddr gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vkGetInstanceProcAddr");
    PFN_vkEnumerateInstanceVersion eiv = (PFN_vkEnumerateInstanceVersion)gipa(NULL, "vkEnumerateInstanceVersion");
    PFN_vkCreateInstance ci = (PFN_vkCreateInstance)gipa(NULL, "vkCreateInstance");
    uint32_t iv = VK_API_VERSION_1_0; if (eiv) eiv(&iv);
    char v[32]; ver_str(v, sizeof v, iv); sb_kstr(&s, "instanceVersion", v);
    if (!ci) { sb_kstr(&s, "error", "vkCreateInstance missing"); sb_raw(&s, "}"); return s.buf; }

    VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO };
    app.pApplicationName = "CS Launcher X Vulkan probe"; app.apiVersion = iv >= VK_API_VERSION_1_1 ? VK_API_VERSION_1_3 : VK_API_VERSION_1_0;
    VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO }; ici.pApplicationInfo = &app;
    VkInstance inst = VK_NULL_HANDLE;
    VkResult r = ci(&ici, NULL, &inst);
    if (r != VK_SUCCESS) { sb_kstr(&s, "error", "vkCreateInstance failed"); sb_kint(&s, "result", r); sb_raw(&s, "}"); return s.buf; }

#define IFN(name) PFN_##name p_##name = (PFN_##name)gipa(inst, #name)
    IFN(vkDestroyInstance); IFN(vkEnumeratePhysicalDevices); IFN(vkGetPhysicalDeviceProperties); IFN(vkEnumerateDeviceExtensionProperties);
    IFN(vkGetPhysicalDeviceFeatures2); IFN(vkGetPhysicalDeviceProperties2); IFN(vkGetPhysicalDeviceQueueFamilyProperties);
    uint32_t nd = 0;
    if (!p_vkEnumeratePhysicalDevices || p_vkEnumeratePhysicalDevices(inst, &nd, NULL) != VK_SUCCESS || nd == 0) {
        sb_kstr(&s, "error", "no Vulkan device"); if (p_vkDestroyInstance) p_vkDestroyInstance(inst, NULL); sb_raw(&s, "}"); return s.buf;
    }
    VkPhysicalDevice devs[8]; if (nd > 8) nd = 8;
    p_vkEnumeratePhysicalDevices(inst, &nd, devs);
    VkPhysicalDevice pd = devs[0];
    VkPhysicalDeviceProperties pp; memset(&pp, 0, sizeof pp); p_vkGetPhysicalDeviceProperties(pd, &pp);
    ver_str(v, sizeof v, pp.apiVersion); sb_kstr(&s, "apiVersion", v);
    sb_kint(&s, "apiVersionRaw", pp.apiVersion);
    sb_kint(&s, "driverVersionRaw", pp.driverVersion);
    sb_kint(&s, "vendorId", pp.vendorID); sb_kint(&s, "deviceId", pp.deviceID);
    sb_kstr(&s, "deviceName", pp.deviceName);

    uint32_t ne = 0; p_vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, NULL);
    VkExtensionProperties *ex = calloc(ne ? ne : 1, sizeof *ex);
    if (ex && ne) p_vkEnumerateDeviceExtensionProperties(pd, NULL, &ne, ex);
    sb_key(&s, "extensions"); sb_raw(&s, "[");
    for (uint32_t i = 0; ex && i < ne; i++) { if (i) sb_raw(&s, ","); sb_str(&s, ex[i].extensionName); }
    sb_raw(&s, "]");

    const int api11 = pp.apiVersion >= VK_API_VERSION_1_1 && iv >= VK_API_VERSION_1_1;
    const int api12 = api11 && pp.apiVersion >= VK_API_VERSION_1_2, api13 = api11 && pp.apiVersion >= VK_API_VERSION_1_3;
    const int hasDr = ex && has_ext(ex, ne, "VK_KHR_dynamic_rendering"), hasSync2 = ex && has_ext(ex, ne, "VK_KHR_synchronization2");
    const int hasDiv = ex && (has_ext(ex, ne, "VK_EXT_vertex_attribute_divisor") || has_ext(ex, ne, "VK_KHR_vertex_attribute_divisor"));
    const int hasDrvProps = ex && has_ext(ex, ne, "VK_KHR_driver_properties");

    sb_key(&s, "features"); sb_raw(&s, "{");
    size_t mark = s.len;
    if (api11 && p_vkGetPhysicalDeviceFeatures2) {
        VkPhysicalDeviceFeatures2 f2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2 };
        VkPhysicalDeviceShaderDrawParametersFeatures sdp = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_DRAW_PARAMETERS_FEATURES };
        VkPhysicalDeviceVulkan12Features v12 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES };
        VkPhysicalDeviceDynamicRenderingFeatures dr = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES };
        VkPhysicalDeviceSynchronization2Features sy = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SYNCHRONIZATION_2_FEATURES };
        VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT dv = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VERTEX_ATTRIBUTE_DIVISOR_FEATURES_EXT };
        void **next = &f2.pNext;
        *next = &sdp; next = &sdp.pNext;
        if (api12) { *next = &v12; next = &v12.pNext; }
        if (api13 || hasDr) { *next = &dr; next = &dr.pNext; }
        if (api13 || hasSync2) { *next = &sy; next = &sy.pNext; }
        if (hasDiv) { *next = &dv; next = &dv.pNext; }
        p_vkGetPhysicalDeviceFeatures2(pd, &f2);
        s.len = mark; s.buf[s.len] = 0;   /* the object's first key must not get a leading comma */
        sb_raw(&s, "\"multiDrawIndirect\":"); sb_raw(&s, f2.features.multiDrawIndirect ? "true" : "false");
        sb_kbool(&s, "drawIndirectFirstInstance", f2.features.drawIndirectFirstInstance);
        sb_kbool(&s, "samplerAnisotropy", f2.features.samplerAnisotropy);
        sb_kbool(&s, "shaderDrawParameters", sdp.shaderDrawParameters);
        if (api12) { sb_kbool(&s, "timelineSemaphore", v12.timelineSemaphore); sb_kbool(&s, "hostQueryReset", v12.hostQueryReset); }
        if (api13 || hasDr) sb_kbool(&s, "dynamicRendering", dr.dynamicRendering);
        if (api13 || hasSync2) sb_kbool(&s, "synchronization2", sy.synchronization2);
        if (hasDiv) sb_kbool(&s, "vertexAttributeInstanceRateDivisor", dv.vertexAttributeInstanceRateDivisor);
    }
    sb_raw(&s, "}");

    if ((api12 || hasDrvProps) && p_vkGetPhysicalDeviceProperties2) {
        VkPhysicalDeviceProperties2 p2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 };
        VkPhysicalDeviceDriverProperties dp = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES };
        p2.pNext = &dp;
        p_vkGetPhysicalDeviceProperties2(pd, &p2);
        sb_kint(&s, "driverId", dp.driverID);
        sb_kstr(&s, "driverName", dp.driverName);
        sb_kstr(&s, "driverInfo", dp.driverInfo);
    }
    uint32_t nq = 0; int graphics = 0;
    if (p_vkGetPhysicalDeviceQueueFamilyProperties) {
        p_vkGetPhysicalDeviceQueueFamilyProperties(pd, &nq, NULL);
        VkQueueFamilyProperties q[16]; if (nq > 16) nq = 16;
        p_vkGetPhysicalDeviceQueueFamilyProperties(pd, &nq, q);
        for (uint32_t i = 0; i < nq; i++) if (q[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) graphics = 1;
    }
    sb_kbool(&s, "graphicsQueue", graphics);
    free(ex);
    p_vkDestroyInstance(inst, NULL);
    sb_raw(&s, "}");
    return s.buf;
}

EXPORT JNIEXPORT jstring JNICALL Java_pro_cslauncher_app_platform_VulkanProbe_nativeProbe(JNIEnv *env, jclass c, jint driver, jstring jHookDir, jstring jTurnipDir) {
    (void)c;
    const char *hook = jHookDir ? (*env)->GetStringUTFChars(env, jHookDir, NULL) : NULL;
    const char *turnip = jTurnipDir ? (*env)->GetStringUTFChars(env, jTurnipDir, NULL) : NULL;
    char *json = probe_json(driver, hook, turnip);
    if (hook) (*env)->ReleaseStringUTFChars(env, jHookDir, hook);
    if (turnip) (*env)->ReleaseStringUTFChars(env, jTurnipDir, turnip);
    jstring out = (*env)->NewStringUTF(env, json ? json : "{\"error\":\"out of memory\"}");
    free(json);
    return out;
}
