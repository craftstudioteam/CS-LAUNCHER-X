/* Minimal stand-in for AOSP <cutils/trace.h> so Mesa builds against the public NDK (tools/natives/build_osmesa.sh).
 * Apps cannot write to atrace without libcutils, so tracing compiles to nothing. */
#pragma once
#include <stdint.h>
#define ATRACE_TAG_GRAPHICS (1 << 1)
static inline void atrace_begin(uint64_t tag, const char *name) { (void)tag; (void)name; }
static inline void atrace_end(uint64_t tag) { (void)tag; }
static inline void atrace_int(uint64_t tag, const char *name, int32_t value) { (void)tag; (void)name; (void)value; }
