/* Host-side regression tests for the same C implementation compiled into Android. */
#define CSRELAY_NO_JNI
#include "../../app/src/main/jni/csrelay/csrelay.c"
#include <assert.h>

static void check_handshake(const char *reply, const char *expected) {
    int sv[2]; assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sv) == 0);
    relay_t r = {0}; char err[256] = {0};
    assert(write(sv[1], reply, strlen(reply)) == (ssize_t) strlen(reply));
    int rc = relay_handshake(&r, sv[0], "HOST Alex\n", err, sizeof(err));
    if (expected) { assert(rc == 1); assert(strcmp(r.join_address, expected) == 0); }
    else assert(rc == -1);
    close(sv[0]); close(sv[1]);
}
struct delayed { int fd; };
static void *delayed_writer(void *arg) {
    int fd = ((struct delayed *)arg)->fd;
    assert(write(fd, "abcd", 4) == 4);
    usleep(350000); /* exceeds receive timeout, splitting a Yamux header */
    assert(write(fd, "efghijkl", 8) == 8);
    return NULL;
}
int main(void) {
    check_handshake("OK alex.cscloud.cyou\n", "alex.cscloud.cyou");
    check_handshake("OK legacy.example:25210\n", "legacy.example:25210");
    check_handshake("OK\n", NULL);
    check_handshake("OK evil address\n", NULL);
    check_handshake("ERROR refused\n", NULL);
    int sv[2]; assert(socketpair(AF_UNIX, SOCK_STREAM, 0, sv) == 0);
    struct timeval tv = {0, 100000}; assert(setsockopt(sv[0], SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv)) == 0);
    struct delayed d = {sv[1]}; pthread_t t; assert(pthread_create(&t, NULL, delayed_writer, &d) == 0);
    char buf[12]; assert(recv_all(sv[0], (uint8_t *)buf, sizeof(buf)) == 0); assert(memcmp(buf, "abcdefghijkl", 12) == 0);
    pthread_join(t, NULL); close(sv[0]); close(sv[1]);
    relay_t r = {0}; pthread_mutex_init(&r.policy_lock, NULL);
    csrelay_set_policy(&r, 0, "", "not invited");
    assert(r.allowed != NULL && !list_has(r.allowed, "Alex"));
    csrelay_set_policy(&r, 0, NULL, NULL); assert(r.allowed == NULL);
    pthread_mutex_destroy(&r.policy_lock);
    puts("CS Relay native regression tests passed");
    return 0;
}
