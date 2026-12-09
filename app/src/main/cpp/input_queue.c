#include "cs_common.h"
#include <pthread.h>
#include <time.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>

#define INITIAL_CAP 4096
/* Dynamic ring: dropping a key-down/key-up pair is what makes keys stick in the game. Cursor and scroll events are
 * coalescable; everything else (keys, chars, buttons, focus, close) is kept, growing the ring when a burst exceeds it. */
static cs_event *ring_buf = NULL;
static int cap = 0, head = 0, tail = 0, count = 0;
static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cv = PTHREAD_COND_INITIALIZER;
static int wake_flag = 0;

/** Called with [mu] held; makes room for at least one more event. */
static void ensure_room(void) {
    if (cap == 0) {
        cap = INITIAL_CAP;
        ring_buf = (cs_event *) calloc((size_t) cap, sizeof(cs_event));
        if (!ring_buf) cap = 0;
        return;
    }
    if (count < cap) return;

    /* First pass: keep only the last queued cursor/scroll event — the older ones carry no new state. */
    int w = 0;
    for (int i = 0, idx = head; i < count; i++, idx = (idx + 1) % cap) {
        cs_event e = ring_buf[idx];
        if ((e.type == CS_EV_CURSOR_POS || e.type == CS_EV_SCROLL) && i + 1 < count) continue;
        ring_buf[w++] = e;
    }
    head = 0; count = w;
    if (count < cap) { tail = count; return; }

    /* Still full: grow instead of losing input. */
    int ncap = cap * 2;
    cs_event *nb = (cs_event *) realloc(ring_buf, (size_t) ncap * sizeof(cs_event));
    if (nb) { ring_buf = nb; cap = ncap; tail = count; }
    else {
        /* Out of memory: last resort, make room by dropping the oldest event. */
        head = (head + 1) % cap; count--;
    }
}

void cs_queue_push(const cs_event *e) {
    pthread_mutex_lock(&mu);
    ensure_room();
    if (ring_buf && cap > 0) {
        ring_buf[tail] = *e; tail = (tail + 1) % cap; count++;
    }
    pthread_cond_signal(&cv);
    pthread_mutex_unlock(&mu);
}

int cs_queue_pop(cs_event *out) {
    pthread_mutex_lock(&mu);
    int ok = 0;
    if (count > 0 && ring_buf) { *out = ring_buf[head]; head = (head + 1) % cap; count--; ok = 1; }
    pthread_mutex_unlock(&mu);
    return ok;
}

int cs_queue_wait(double timeout_s) {
    pthread_mutex_lock(&mu);
    if (count == 0 && !wake_flag) {
        if (timeout_s < 0) pthread_cond_wait(&cv, &mu);
        else {
            struct timespec ts; clock_gettime(CLOCK_REALTIME, &ts);
            long ns = (long)((timeout_s - (long)timeout_s) * 1e9);
            ts.tv_sec += (time_t)timeout_s + (ts.tv_nsec + ns) / 1000000000L;
            ts.tv_nsec = (ts.tv_nsec + ns) % 1000000000L;
            pthread_cond_timedwait(&cv, &mu, &ts);
        }
    }
    wake_flag = 0;
    int r = count > 0;
    pthread_mutex_unlock(&mu);
    return r;
}

void cs_queue_wake(void) { pthread_mutex_lock(&mu); wake_flag = 1; pthread_cond_broadcast(&cv); pthread_mutex_unlock(&mu); }
void cs_queue_clear(void) { pthread_mutex_lock(&mu); head = tail = count = 0; pthread_mutex_unlock(&mu); }
