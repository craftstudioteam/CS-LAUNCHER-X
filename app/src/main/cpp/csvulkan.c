/*
 * CS Launcher X — libcsvulkan.so: the Vulkan library LWJGL loads for Vulkan renderer mods on Android
 * (-Dorg.lwjgl.vulkan.libname). Every call goes to the system loader (libvulkan.so) unchanged, except the surface
 * capability queries:
 *
 * Android reports the display rotation of a landscape game on a portrait-native phone as the surface's currentTransform
 * (ROTATE_90/270). Desktop renderers such as VulkanMod copy currentTransform into VkSwapchainCreateInfoKHR.preTransform
 * without rotating their rendering, which shows the game sideways. Reporting IDENTITY (always supported on Android) with
 * the game's real landscape size makes them create an ordinary swapchain; the system compositor rotates it.
 *
 * Driver: CS_VK_DRIVER=turnip (set by the launcher when the profile uses the bundled Mesa Turnip driver) opens the loader
 * through libcsvkdriver.so / libadrenotools with CS_TURNIP_DIR as the driver directory; anything else, or a Turnip load
 * failure (reported on stderr so it reaches the game log), uses the system loader and the vendor driver.
 */
#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <vulkan/vulkan.h>
#include <android/log.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define EXPORT __attribute__((visibility("default")))
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "CSVulkan", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "CSVulkan", __VA_ARGS__)

extern void cs_render_size(int *w, int *h);   /* libcsglfw.so: the size the game renders at */

static pthread_once_t g_once = PTHREAD_ONCE_INIT;
static PFN_vkGetInstanceProcAddr real_gipa;
static PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR real_caps;
static PFN_vkGetPhysicalDeviceSurfaceCapabilities2KHR real_caps2;
static int g_logged;

extern void *cs_vk_open_loader(int driver, const char *hookDir, const char *turnipDir, char *err, size_t n);   /* libcsvkdriver.so */

/* The directory holding this library = the app's nativeLibraryDir (legacy packaging), where adrenotools' hooks live. */
static void own_dir(char *out, size_t n) {
    Dl_info di; out[0] = 0;
    if (dladdr((void *)own_dir, &di) && di.dli_fname) {
        snprintf(out, n, "%s", di.dli_fname);
        char *slash = strrchr(out, '/'); if (slash) *slash = 0; else out[0] = 0;
    }
}

static void load(void) {
    char err[512] = { 0 };
    void *h = NULL;
    const char *drv = getenv("CS_VK_DRIVER");
    if (drv && strcmp(drv, "turnip") == 0) {
        char dir[1024]; own_dir(dir, sizeof dir);
        h = cs_vk_open_loader(1, dir, getenv("CS_TURNIP_DIR"), err, sizeof err);
        if (h) { fprintf(stderr, "[CS Vulkan] driver: Mesa Turnip (bundled), loaded through adrenotools\n"); LOGI("Turnip loader opened"); }
        else { fprintf(stderr, "[CS Vulkan] Turnip could not be loaded (%s); using the system Vulkan driver\n", err); LOGW("Turnip: %s", err); }
    }
    if (!h) {
        h = cs_vk_open_loader(0, NULL, NULL, err, sizeof err);
        if (h) fprintf(stderr, "[CS Vulkan] driver: system (vendor) Vulkan driver\n");
    }
    if (h) real_gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vkGetInstanceProcAddr");
    if (!real_gipa) { LOGW("Vulkan loader not available: %s", err); fprintf(stderr, "[CS Vulkan] no Vulkan loader: %s\n", err); }
}

static void present_unrotated(VkSurfaceCapabilitiesKHR *c) {
    const VkSurfaceTransformFlagsKHR rotated = VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR | VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR |
        VK_SURFACE_TRANSFORM_HORIZONTAL_MIRROR_ROTATE_90_BIT_KHR | VK_SURFACE_TRANSFORM_HORIZONTAL_MIRROR_ROTATE_270_BIT_KHR;
    int canIdentity = (c->supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) != 0;
    int isRotated = (c->currentTransform & rotated) != 0;
    if (isRotated && !canIdentity) return;
    /* Apply the launcher's render size on landscape-native tablets too, so swapchain extent always matches GLFW/SDL window size. */
    int w = 0, h = 0; cs_render_size(&w, &h);
    if (c->currentExtent.width != 0xFFFFFFFFu && w > 0 && h > 0) {
        c->currentExtent.width = (uint32_t)w; c->currentExtent.height = (uint32_t)h;
        if (c->minImageExtent.width > (uint32_t)w) c->minImageExtent.width = (uint32_t)w;
        if (c->minImageExtent.height > (uint32_t)h) c->minImageExtent.height = (uint32_t)h;
        uint32_t m = (uint32_t)(w > h ? w : h);
        if (c->maxImageExtent.width < m || c->maxImageExtent.height < m) {
            uint32_t big = c->maxImageExtent.width > c->maxImageExtent.height ? c->maxImageExtent.width : c->maxImageExtent.height;
            if (big < m) big = m;
            c->maxImageExtent.width = big; c->maxImageExtent.height = big;
        }
    }
    if (isRotated) {
        if (!g_logged) { g_logged = 1; LOGI("surface transform 0x%x reported as IDENTITY, extent %ux%u", c->currentTransform, c->currentExtent.width, c->currentExtent.height); }
        c->currentTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    }
}

static VKAPI_ATTR VkResult VKAPI_CALL hook_caps(VkPhysicalDevice pd, VkSurfaceKHR s, VkSurfaceCapabilitiesKHR *c) {
    VkResult r = real_caps(pd, s, c);
    if (r == VK_SUCCESS && c) present_unrotated(c);
    return r;
}
static VKAPI_ATTR VkResult VKAPI_CALL hook_caps2(VkPhysicalDevice pd, const VkPhysicalDeviceSurfaceInfo2KHR *i, VkSurfaceCapabilities2KHR *c) {
    VkResult r = real_caps2(pd, i, c);
    if (r == VK_SUCCESS && c) present_unrotated(&c->surfaceCapabilities);
    return r;
}

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance instance, const char *name) {
    pthread_once(&g_once, load);
    if (!real_gipa || !name) return NULL;
    if (strcmp(name, "vkGetInstanceProcAddr") == 0) return (PFN_vkVoidFunction)vkGetInstanceProcAddr;
    PFN_vkVoidFunction f = real_gipa(instance, name);
    if (!f) return NULL;
    if (strcmp(name, "vkGetPhysicalDeviceSurfaceCapabilitiesKHR") == 0) { real_caps = (PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR)f; return (PFN_vkVoidFunction)hook_caps; }
    if (strcmp(name, "vkGetPhysicalDeviceSurfaceCapabilities2KHR") == 0) { real_caps2 = (PFN_vkGetPhysicalDeviceSurfaceCapabilities2KHR)f; return (PFN_vkVoidFunction)hook_caps2; }
    return f;
}
