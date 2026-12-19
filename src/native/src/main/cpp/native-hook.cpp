#include <jni.h>
#include <stdio.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <unistd.h>
#include <errno.h>
#include <poll.h>
#include <string.h>
#include <atomic>
#include <android/log.h>
#include <shadowhook.h>

#define LOG_TAG "CronetHook"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" int is_byedpi_thread(void);

typedef int (*connect_t)(int, const struct sockaddr *, socklen_t);
static connect_t orig_connect = nullptr;
static std::atomic<bool> g_bypass_enabled{false};
extern "C" int byedpi_ready(void);

static int send_all(int fd, const void *buf, size_t n) {
    const uint8_t *p = (const uint8_t *)buf;
    while (n) {
        struct pollfd pf = { fd, POLLOUT, 0 };
        if (poll(&pf, 1, 5000) <= 0) return -1;
        ssize_t w = send(fd, p, n, MSG_NOSIGNAL);
        if (w == 0) return -1;
        if (w < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
            return -1;
        }
        p += w;
        n -= (size_t)w;
    }
    return 0;
}

static int recv_all(int fd, void *buf, size_t n) {
    uint8_t *p = (uint8_t *)buf;
    while (n) {
        struct pollfd pf = { fd, POLLIN, 0 };
        if (poll(&pf, 1, 5000) <= 0) return -1;
        ssize_t r = recv(fd, p, n, 0);
        if (r < 0) {
            if (errno == EINTR || errno == EAGAIN || errno == EWOULDBLOCK) continue;
            return -1;
        }
        if (r == 0) return -1;
        p += r;
        n -= (size_t)r;
    }
    return 0;
}

static int wait_connect(int fd) {
    struct pollfd pf = { fd, POLLOUT, 0 };
    if (poll(&pf, 1, 3000) <= 0) return -1;
    int err = 0;
    socklen_t len = sizeof(err);
    if (getsockopt(fd, SOL_SOCKET, SO_ERROR, &err, &len) < 0 || err != 0) {
        return -1;
    }
    return 0;
}

static int socks5_handshake(int fd, const struct sockaddr *target) {
    const uint8_t greet[3] = { 0x05, 0x01, 0x00 };
    if (send_all(fd, greet, 3) < 0) return -1;

    uint8_t r1[2];
    if (recv_all(fd, r1, 2) < 0) return -1;
    if (r1[0] != 0x05 || r1[1] != 0x00) return -1;

    uint8_t req[22];
    size_t reqlen;
    req[0] = 0x05; req[1] = 0x01; req[2] = 0x00;

    if (target->sa_family == AF_INET) {
        const struct sockaddr_in *sa = (const struct sockaddr_in *)target;
        req[3] = 0x01;
        memcpy(req + 4, &sa->sin_addr.s_addr, 4);
        memcpy(req + 8, &sa->sin_port, 2);
        reqlen = 10;
    } else if (target->sa_family == AF_INET6) {
        const struct sockaddr_in6 *sa = (const struct sockaddr_in6 *)target;
        req[3] = 0x04;
        memcpy(req + 4, sa->sin6_addr.s6_addr, 16);
        memcpy(req + 20, &sa->sin6_port, 2);
        reqlen = 22;
    } else {
        return -1;
    }

    if (send_all(fd, req, reqlen) < 0) return -1;

    uint8_t header[4], tail[257];
    if (recv_all(fd, header, 4) < 0 || header[0] != 5 || header[1] || header[2]) return -1;
    size_t n;
    switch (header[3]) {
        case 1: n = 4; break;
        case 4: n = 16; break;
        case 3:
            if (recv_all(fd, tail, 1) < 0 || !tail[0]) return -1;
            n = tail[0]; break;
        default: return -1;
    }
    if (recv_all(fd, tail, n + 2) < 0) return -1;

    return 0;
}

static inline uint16_t port_of(const struct sockaddr *a) {
    return (a->sa_family == AF_INET)
        ? ntohs(((const struct sockaddr_in *)a)->sin_port)
        : ntohs(((const struct sockaddr_in6 *)a)->sin6_port);
}

static bool is_loopback_addr(const struct sockaddr *a) {
    if (a->sa_family == AF_INET) {
        uint32_t ip = ntohl(((const struct sockaddr_in *)a)->sin_addr.s_addr);
        return (ip >> 24) == 127;
    } else if (a->sa_family == AF_INET6) {
        const uint8_t *b = ((const struct sockaddr_in6 *)a)->sin6_addr.s6_addr;
        for (int i = 0; i < 15; i++) if (b[i] != 0) return false;
        return b[15] == 1;
    }
    return false;
}

static std::atomic<bool> ipv4_only{false};
static std::atomic<int> tunnels{0};
#include <initializer_list>
#include "youtube_dns.h"

extern "C" JNIEXPORT void JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_setCloudflare(JNIEnv *, jclass, jboolean value) {
    cloudflare.store(value == JNI_TRUE);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_stats(JNIEnv *env, jclass) {
    char text[256];
    snprintf(text,sizeof(text),"DNS 1.1.1.1: %d · резерв: %d\nUDP 443 отклонено: %d · TCP напрямую (IPv6): %d",
        dns_hits.load(),dns_fallback.load(),udp_rejected.load(),direct_tcp.load());
    return env->NewStringUTF(text);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_resolveProbe(JNIEnv *env,jclass,jstring host) {
    const char *name=env->GetStringUTFChars(host,nullptr);
    if (!name) return nullptr;
    addrinfo hints{}, *list=nullptr;
    hints.ai_socktype=SOCK_STREAM;
    hints.ai_family=ipv4_only ? AF_INET : AF_UNSPEC;
    int rc=getaddrinfo(name,nullptr,&hints,&list);
    env->ReleaseStringUTFChars(host,name);
    if (rc || !list) return nullptr;
    bool v4=list->ai_family==AF_INET;
    const void *addr=v4 ? (void*)&((sockaddr_in*)list->ai_addr)->sin_addr :
                          (void*)&((sockaddr_in6*)list->ai_addr)->sin6_addr;
    int size=v4 ? 4 : 16;
    jbyteArray bytes=env->NewByteArray(size);
    if (bytes) env->SetByteArrayRegion(bytes,0,size,(const jbyte*)addr);
    freeaddrinfo(list);
    return bytes;
}

extern "C" JNIEXPORT void JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_setIpv4Only(JNIEnv *, jclass, jboolean value) {
    ipv4_only.store(value == JNI_TRUE);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_tunnelCount(JNIEnv *, jclass) {
    return tunnels.load();
}

static int my_connect(int fd, const struct sockaddr *addr, socklen_t addrlen) {
    if (!g_bypass_enabled.load() || !byedpi_ready() || is_byedpi_thread() || !addr ||
            addrlen < sizeof(sa_family_t) ||
            !((addr->sa_family == AF_INET && addrlen >= sizeof(sockaddr_in)) ||
              (addr->sa_family == AF_INET6 && addrlen >= sizeof(sockaddr_in6))) ||
            is_loopback_addr(addr) || (port_of(addr) != 80 && port_of(addr) != 443)) {
        return orig_connect(fd, addr, addrlen);
    }
    int type = 0;
    socklen_t len = sizeof(type);
    if (getsockopt(fd, SOL_SOCKET, SO_TYPE, &type, &len))
        return orig_connect(fd, addr, addrlen);
    // Let clients retry HTTPS over TCP instead of waiting for QUIC to time out.
    if (type == SOCK_DGRAM && port_of(addr) == 443) {
        ++udp_rejected;
        errno = ENETUNREACH;
        return -1;
    }
    if (type != SOCK_STREAM)
        return orig_connect(fd, addr, addrlen);

    sockaddr_in local{};
    local.sin_family = AF_INET;
    local.sin_port = htons(18080);
    local.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    sockaddr_in6 mapped{};
    const sockaddr *proxy = reinterpret_cast<const sockaddr *>(&local);
    socklen_t size = sizeof(local);
    if (addr->sa_family == AF_INET6) {
        const auto *v6 = reinterpret_cast<const sockaddr_in6 *>(addr);
        if (ipv4_only.load() && !IN6_IS_ADDR_V4MAPPED(&v6->sin6_addr)) {
            errno = ENETUNREACH;
            return -1;
        }
        int v6only = 0;
        len = sizeof(v6only);
        if (getsockopt(fd, IPPROTO_IPV6, IPV6_V6ONLY, &v6only, &len) || v6only) {
            ++direct_tcp;
            return orig_connect(fd, addr, addrlen);
        }
        mapped.sin6_family = AF_INET6;
        mapped.sin6_port = local.sin_port;
        mapped.sin6_addr.s6_addr[10] = mapped.sin6_addr.s6_addr[11] = 0xff;
        memcpy(mapped.sin6_addr.s6_addr + 12, &local.sin_addr, 4);
        proxy = reinterpret_cast<const sockaddr *>(&mapped);
        size = sizeof(mapped);
    }
    // Once connect has been attempted the fd cannot safely be reused for another peer.
    int rc = orig_connect(fd, proxy, size);
    if (rc < 0 && errno != EINPROGRESS) return -1;
    if (rc < 0 && wait_connect(fd) < 0) {
        LOGE("Local proxy connection failed");
        errno = ECONNREFUSED;
        return -1;
    }
    if (socks5_handshake(fd, addr) < 0) {
        LOGE("Local SOCKS5 handshake failed");
        errno = ECONNABORTED;
        return -1;
    }
    ++tunnels;
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_setEnabled(JNIEnv *, jclass, jboolean enabled) {
    g_bypass_enabled.store(enabled == JNI_TRUE);
    LOGI("ByeDPI bypass enabled = %d", enabled == JNI_TRUE ? 1 : 0);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_revanced_patches_youtube_network_dpi_ByeDpiNative_initHooks(JNIEnv *, jclass) {
    int ret = shadowhook_init(SHADOWHOOK_MODE_UNIQUE, false);
    if (ret != 0) {
        LOGE("shadowhook_init failed: %d", ret);
        return -1;
    }

    void *h = shadowhook_hook_sym_name(
        "libc.so", "connect", (void *)my_connect, (void **)&orig_connect);
    if (h == nullptr) {
        LOGE("hook connect failed: %d", shadowhook_get_errno());
        return -2;
    }

    shadowhook_hook_sym_name("libc.so","getaddrinfo",(void*)local_lookup,(void**)&system_lookup);
    shadowhook_hook_sym_name("libandroid.so","android_getaddrinfofornetwork",
                             (void*)local_network_lookup,(void**)&network_lookup);
    LOGI("connect hook installed successfully (universal mode, port 18080)");
    return 0;
}
