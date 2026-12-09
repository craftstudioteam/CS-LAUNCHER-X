/* Minimal stand-in for AOSP <cutils/native_handle.h> (tools/natives/build_osmesa.sh). Mesa's Vulkan headers only
 * need the type for the VK_ANDROID_native_buffer structs; OSMesa + Zink never create or import gralloc buffers. */
#pragma once
typedef struct native_handle {
    int version;   /* sizeof(native_handle_t) */
    int numFds;
    int numInts;
    int data[0];
} native_handle_t;
