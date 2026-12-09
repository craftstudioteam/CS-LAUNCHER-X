// Discord Rich Presence through the official Discord Social SDK (C API, cdiscord.h).
//
// On Android (SDK 1.10+) a client with only an application ID publishes Rich Presence through the Discord app
// installed and signed in on the phone: no account linking, no OAuth, no token in the launcher.
//
// libdiscord_partner_sdk.so comes from the SDK's AAR and is loaded by Java (System.loadLibrary) first, so its
// JNI_OnLoad runs; this file resolves the few C functions it needs with dlsym. That way the launcher's own native
// build needs neither the SDK binary nor a C++ runtime.
#include <jni.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <android/log.h>
#include "discord/cdiscord.h"

#define TAG "CsDiscord"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)

#define DISCORD_FUNCTIONS(X) \
    X(void, Discord_Client_Init, (Discord_Client*)) \
    X(void, Discord_Client_Drop, (Discord_Client*)) \
    X(void, Discord_Client_SetApplicationId, (Discord_Client*, uint64_t)) \
    X(void, Discord_Client_UpdateRichPresence, (Discord_Client*, Discord_Activity*, Discord_Client_UpdateRichPresenceCallback, Discord_FreeFn, void*)) \
    X(void, Discord_Client_ClearRichPresence, (Discord_Client*)) \
    X(void, Discord_RunCallbacks, (void)) \
    X(void, Discord_Free, (void*)) \
    X(bool, Discord_ClientResult_Successful, (Discord_ClientResult*)) \
    X(void, Discord_ClientResult_ToString, (Discord_ClientResult*, Discord_String*)) \
    X(void, Discord_Activity_Init, (Discord_Activity*)) \
    X(void, Discord_Activity_Drop, (Discord_Activity*)) \
    X(void, Discord_Activity_SetType, (Discord_Activity*, Discord_ActivityTypes)) \
    X(void, Discord_Activity_SetName, (Discord_Activity*, Discord_String)) \
    X(void, Discord_Activity_SetDetails, (Discord_Activity*, Discord_String*)) \
    X(void, Discord_Activity_SetState, (Discord_Activity*, Discord_String*)) \
    X(void, Discord_Activity_SetStatusDisplayType, (Discord_Activity*, Discord_StatusDisplayTypes*)) \
    X(void, Discord_Activity_SetSupportedPlatforms, (Discord_Activity*, Discord_ActivityGamePlatforms)) \
    X(void, Discord_Activity_SetAssets, (Discord_Activity*, Discord_ActivityAssets*)) \
    X(void, Discord_Activity_SetTimestamps, (Discord_Activity*, Discord_ActivityTimestamps*)) \
    X(void, Discord_Activity_AddButton, (Discord_Activity*, Discord_ActivityButton const*)) \
    X(void, Discord_ActivityAssets_Init, (Discord_ActivityAssets*)) \
    X(void, Discord_ActivityAssets_Drop, (Discord_ActivityAssets*)) \
    X(void, Discord_ActivityAssets_SetLargeImage, (Discord_ActivityAssets*, Discord_String*)) \
    X(void, Discord_ActivityAssets_SetLargeText, (Discord_ActivityAssets*, Discord_String*)) \
    X(void, Discord_ActivityAssets_SetLargeUrl, (Discord_ActivityAssets*, Discord_String*)) \
    X(void, Discord_ActivityAssets_SetSmallImage, (Discord_ActivityAssets*, Discord_String*)) \
    X(void, Discord_ActivityAssets_SetSmallText, (Discord_ActivityAssets*, Discord_String*)) \
    X(void, Discord_ActivityTimestamps_Init, (Discord_ActivityTimestamps*)) \
    X(void, Discord_ActivityTimestamps_Drop, (Discord_ActivityTimestamps*)) \
    X(void, Discord_ActivityTimestamps_SetStart, (Discord_ActivityTimestamps*, uint64_t)) \
    X(void, Discord_ActivityTimestamps_SetEnd, (Discord_ActivityTimestamps*, uint64_t)) \
    X(void, Discord_ActivityButton_Init, (Discord_ActivityButton*)) \
    X(void, Discord_ActivityButton_Drop, (Discord_ActivityButton*)) \
    X(void, Discord_ActivityButton_SetLabel, (Discord_ActivityButton*, Discord_String)) \
    X(void, Discord_ActivityButton_SetUrl, (Discord_ActivityButton*, Discord_String)) \
    X(void, Discord_ActivityParty_Init, (Discord_ActivityParty*)) \
    X(void, Discord_ActivityParty_Drop, (Discord_ActivityParty*)) \
    X(void, Discord_ActivityParty_SetId, (Discord_ActivityParty*, Discord_String)) \
    X(void, Discord_ActivityParty_SetCurrentSize, (Discord_ActivityParty*, int32_t)) \
    X(void, Discord_ActivityParty_SetMaxSize, (Discord_ActivityParty*, int32_t)) \
    X(void, Discord_Activity_SetParty, (Discord_Activity*, Discord_ActivityParty*))

#define DECLARE(ret, name, args) static ret (*p_##name) args;
DISCORD_FUNCTIONS(DECLARE)

static pthread_mutex_t g_lock = PTHREAD_RECURSIVE_MUTEX_INITIALIZER_NP;
static int g_resolved;
static int g_ready;
static Discord_Client g_client;
/* "" = nothing sent yet, "ok" = accepted by the Discord app, otherwise the SDK's error text. */
static char g_result[320];

static int resolve(void) {
    if (g_resolved) return g_resolved > 0;
    void* h = dlopen("libdiscord_partner_sdk.so", RTLD_NOW | RTLD_NOLOAD);
    if (!h) h = dlopen("libdiscord_partner_sdk.so", RTLD_NOW);
    if (!h) { LOGW("libdiscord_partner_sdk.so: %s", dlerror()); g_resolved = -1; return 0; }
#define RESOLVE(ret, name, args) \
    p_##name = (ret (*) args) dlsym(h, #name); \
    if (!p_##name) { LOGW("missing %s", #name); g_resolved = -1; return 0; }
    DISCORD_FUNCTIONS(RESOLVE)
    g_resolved = 1;
    return 1;
}

static Discord_String str(const char* s) {
    Discord_String d;
    d.ptr = (uint8_t*) s;
    d.size = s ? strlen(s) : 0;
    return d;
}

/* Java string → UTF chars, or NULL for null/empty. Release with done(). */
static const char* chars(JNIEnv* env, jstring s) {
    if (!s) return NULL;
    const char* c = (*env)->GetStringUTFChars(env, s, NULL);
    if (c && !*c) { (*env)->ReleaseStringUTFChars(env, s, c); return NULL; }
    return c;
}
static void done(JNIEnv* env, jstring s, const char* c) { if (s && c) (*env)->ReleaseStringUTFChars(env, s, c); }

static void on_presence(Discord_ClientResult* result, void* user) {
    (void) user;
    if (!result) return;
    pthread_mutex_lock(&g_lock);
    if (p_Discord_ClientResult_Successful(result)) {
        strcpy(g_result, "ok");
    } else {
        Discord_String e = {NULL, 0};
        p_Discord_ClientResult_ToString(result, &e);
        size_t n = e.size < sizeof(g_result) - 1 ? e.size : sizeof(g_result) - 1;
        if (e.ptr && n) { memcpy(g_result, e.ptr, n); g_result[n] = 0; } else strcpy(g_result, "Discord did not accept the presence");
        if (e.ptr) p_Discord_Free(e.ptr);
        LOGW("UpdateRichPresence: %s", g_result);
    }
    pthread_mutex_unlock(&g_lock);
}

JNIEXPORT jboolean JNICALL
Java_pro_cslauncher_app_discord_DiscordRpc_nativeInit(JNIEnv* env, jclass cls, jlong applicationId) {
    (void) env; (void) cls;
    pthread_mutex_lock(&g_lock);
    int ok = resolve();
    if (ok && !g_ready) {
        p_Discord_Client_Init(&g_client);
        p_Discord_Client_SetApplicationId(&g_client, (uint64_t) applicationId);
        g_ready = 1;
        g_result[0] = 0;
        LOGI("Discord client ready for application %llu", (unsigned long long) applicationId);
    }
    pthread_mutex_unlock(&g_lock);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_pro_cslauncher_app_discord_DiscordRpc_nativeUpdate(JNIEnv* env, jclass cls,
        jstring jName, jstring jDetails, jstring jState,
        jstring jLargeImage, jstring jLargeText, jstring jLargeUrl, jstring jSmallImage, jstring jSmallText,
        jlong startEpochSec, jlong endEpochSec, jint activityType, jint statusDisplayType,
        jstring jButton1Label, jstring jButton1Url, jstring jButton2Label, jstring jButton2Url,
        jstring jPartyId, jint partySize, jint partyMax) {
    (void) cls;
    pthread_mutex_lock(&g_lock);
    if (!g_ready) { pthread_mutex_unlock(&g_lock); return JNI_FALSE; }

    const char *name = chars(env, jName), *details = chars(env, jDetails), *state = chars(env, jState);
    const char *li = chars(env, jLargeImage), *lt = chars(env, jLargeText), *lu = chars(env, jLargeUrl);
    const char *si = chars(env, jSmallImage), *st = chars(env, jSmallText);
    const char *b1l = chars(env, jButton1Label), *b1u = chars(env, jButton1Url), *b2l = chars(env, jButton2Label), *b2u = chars(env, jButton2Url);
    const char *pid = chars(env, jPartyId);

    Discord_Activity a;
    p_Discord_Activity_Init(&a);
    Discord_ActivityTypes type = (activityType == (jint) Discord_ActivityTypes_Listening)
        ? Discord_ActivityTypes_Listening : Discord_ActivityTypes_Playing;
    p_Discord_Activity_SetType(&a, type);
    p_Discord_Activity_SetSupportedPlatforms(&a, Discord_ActivityGamePlatforms_Android);
    if (name) p_Discord_Activity_SetName(&a, str(name));
    if (details) { Discord_String s = str(details); p_Discord_Activity_SetDetails(&a, &s); }
    if (state) { Discord_String s = str(state); p_Discord_Activity_SetState(&a, &s); }
    if (statusDisplayType >= 0 && statusDisplayType <= 2) {
        Discord_StatusDisplayTypes t = (Discord_StatusDisplayTypes) statusDisplayType;
        p_Discord_Activity_SetStatusDisplayType(&a, &t);
    }

    Discord_ActivityAssets assets;
    p_Discord_ActivityAssets_Init(&assets);
    if (li) { Discord_String s = str(li); p_Discord_ActivityAssets_SetLargeImage(&assets, &s); }
    if (lt) { Discord_String s = str(lt); p_Discord_ActivityAssets_SetLargeText(&assets, &s); }
    if (lu) { Discord_String s = str(lu); p_Discord_ActivityAssets_SetLargeUrl(&assets, &s); }
    if (si) { Discord_String s = str(si); p_Discord_ActivityAssets_SetSmallImage(&assets, &s); }
    if (st) { Discord_String s = str(st); p_Discord_ActivityAssets_SetSmallText(&assets, &s); }
    if (li || lt || si || st) p_Discord_Activity_SetAssets(&a, &assets);

    Discord_ActivityTimestamps ts;
    p_Discord_ActivityTimestamps_Init(&ts);
    if (startEpochSec > 0) {
        p_Discord_ActivityTimestamps_SetStart(&ts, (uint64_t) startEpochSec);
        if (endEpochSec > startEpochSec) {
            p_Discord_ActivityTimestamps_SetEnd(&ts, (uint64_t) endEpochSec);
        }
        p_Discord_Activity_SetTimestamps(&a, &ts);
    }

    const char* labels[2] = {b1l, b2l};
    const char* urls[2] = {b1u, b2u};
    for (int i = 0; i < 2; i++) {
        if (!labels[i] || !urls[i]) continue;
        Discord_ActivityButton b;
        p_Discord_ActivityButton_Init(&b);
        p_Discord_ActivityButton_SetLabel(&b, str(labels[i]));
        p_Discord_ActivityButton_SetUrl(&b, str(urls[i]));
        p_Discord_Activity_AddButton(&a, &b);
        p_Discord_ActivityButton_Drop(&b);
    }

    /* Party: Discord shows "(size of max)" after the state, e.g. a server's live player count. */
    Discord_ActivityParty party;
    p_Discord_ActivityParty_Init(&party);
    if (pid && partyMax > 0 && partySize > 0) {
        p_Discord_ActivityParty_SetId(&party, str(pid));
        p_Discord_ActivityParty_SetCurrentSize(&party, (int32_t) partySize);
        p_Discord_ActivityParty_SetMaxSize(&party, (int32_t) partyMax);
        p_Discord_Activity_SetParty(&a, &party);
    }

    p_Discord_Client_UpdateRichPresence(&g_client, &a, on_presence, NULL, NULL);
    p_Discord_ActivityParty_Drop(&party);
    p_Discord_ActivityTimestamps_Drop(&ts);
    p_Discord_ActivityAssets_Drop(&assets);
    p_Discord_Activity_Drop(&a);
    p_Discord_RunCallbacks();

    done(env, jName, name); done(env, jDetails, details); done(env, jState, state);
    done(env, jLargeImage, li); done(env, jLargeText, lt); done(env, jLargeUrl, lu);
    done(env, jSmallImage, si); done(env, jSmallText, st);
    done(env, jButton1Label, b1l); done(env, jButton1Url, b1u); done(env, jButton2Label, b2l); done(env, jButton2Url, b2u);
    done(env, jPartyId, pid);
    pthread_mutex_unlock(&g_lock);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_pro_cslauncher_app_discord_DiscordRpc_nativeRunCallbacks(JNIEnv* env, jclass cls) {
    (void) env; (void) cls;
    pthread_mutex_lock(&g_lock);
    if (g_ready) p_Discord_RunCallbacks();
    pthread_mutex_unlock(&g_lock);
}

JNIEXPORT jstring JNICALL
Java_pro_cslauncher_app_discord_DiscordRpc_nativeLastResult(JNIEnv* env, jclass cls) {
    (void) cls;
    char copy[sizeof(g_result)];
    pthread_mutex_lock(&g_lock);
    memcpy(copy, g_result, sizeof(copy));
    pthread_mutex_unlock(&g_lock);
    return (*env)->NewStringUTF(env, copy);
}

/* Clears the presence and drops the client so the other process (launcher or game) can own the connection. */
JNIEXPORT void JNICALL
Java_pro_cslauncher_app_discord_DiscordRpc_nativeShutdown(JNIEnv* env, jclass cls) {
    (void) env; (void) cls;
    pthread_mutex_lock(&g_lock);
    if (g_ready) {
        p_Discord_Client_ClearRichPresence(&g_client);
        p_Discord_RunCallbacks();
        p_Discord_Client_Drop(&g_client);
        memset(&g_client, 0, sizeof(g_client));
        g_ready = 0;
        g_result[0] = 0;
    }
    pthread_mutex_unlock(&g_lock);
}
