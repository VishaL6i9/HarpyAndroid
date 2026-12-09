#ifndef HARPY_PLATFORM_COMPAT_H
#define HARPY_PLATFORM_COMPAT_H

#ifdef _WIN32

#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif

#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <basetsd.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <chrono>
#include <thread>

typedef SSIZE_T ssize_t;

// Logging macros for Windows console
#define HARPY_LOGD(tag, ...) do { fprintf(stdout, "[D/%s] ", tag); fprintf(stdout, __VA_ARGS__); fprintf(stdout, "\n"); fflush(stdout); } while(0)
#define HARPY_LOGI(tag, ...) do { fprintf(stdout, "[I/%s] ", tag); fprintf(stdout, __VA_ARGS__); fprintf(stdout, "\n"); fflush(stdout); } while(0)
#define HARPY_LOGE(tag, ...) do { fprintf(stderr, "[E/%s] ", tag); fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); fflush(stderr); } while(0)

// POSIX compatibility
#define strcasecmp _stricmp
#define strncasecmp _strnicmp
#define popen _popen
#define pclose _pclose

inline void harpy_usleep(unsigned int usec) {
    std::this_thread::sleep_for(std::chrono::microseconds(usec));
}

inline void harpy_sleep(unsigned int sec) {
    std::this_thread::sleep_for(std::chrono::seconds(sec));
}

#define usleep(x) harpy_usleep(static_cast<unsigned int>(x))
#define sleep(x) harpy_sleep(static_cast<unsigned int>(x))

inline int harpy_close_socket(SOCKET s) {
    return closesocket(s);
}

inline int harpy_inet_aton(const char* cp, struct in_addr* inp) {
    return inet_pton(AF_INET, cp, inp) == 1 ? 1 : 0;
}
#define inet_aton(cp, inp) harpy_inet_aton(cp, inp)

inline const char* harpy_last_sock_err() {
    static thread_local char buf[256];
    int err = WSAGetLastError();
    FormatMessageA(FORMAT_MESSAGE_FROM_SYSTEM | FORMAT_MESSAGE_IGNORE_INSERTS,
                   NULL, err, MAKELANGID(LANG_NEUTRAL, SUBLANG_DEFAULT),
                   buf, sizeof(buf), NULL);
    // Strip trailing newline
    size_t len = strlen(buf);
    while (len > 0 && (buf[len - 1] == '\n' || buf[len - 1] == '\r')) {
        buf[--len] = '\0';
    }
    return buf;
}

inline bool platform_net_init() {
    static bool initialized = false;
    if (!initialized) {
        WSADATA wsa;
        if (WSAStartup(MAKEWORD(2, 2), &wsa) != 0) {
            return false;
        }
        initialized = true;
    }
    return true;
}

// Ethernet / ARP / IP / UDP / TCP / ICMP definitions for Windows
#ifndef ETH_ALEN
#define ETH_ALEN 6
#endif
#ifndef ETH_P_IP
#define ETH_P_IP 0x0800
#endif
#ifndef ETH_P_ARP
#define ETH_P_ARP 0x0806
#endif
#ifndef ETHERTYPE_IP
#define ETHERTYPE_IP 0x0800
#endif
#ifndef ETHERTYPE_ARP
#define ETHERTYPE_ARP 0x0806
#endif
#ifndef ARPHRD_ETHER
#define ARPHRD_ETHER 1
#endif
#ifndef ARPOP_REQUEST
#define ARPOP_REQUEST 1
#endif
#ifndef ARPOP_REPLY
#define ARPOP_REPLY 2
#endif

#pragma pack(push, 1)

struct ethhdr {
    uint8_t h_dest[ETH_ALEN];
    uint8_t h_source[ETH_ALEN];
    uint16_t h_proto;
};

struct ether_header {
    uint8_t ether_dhost[ETH_ALEN];
    uint8_t ether_shost[ETH_ALEN];
    uint16_t ether_type;
};

struct arphdr {
    uint16_t ar_hrd;
    uint16_t ar_pro;
    uint8_t ar_hln;
    uint8_t ar_pln;
    uint16_t ar_op;
};

struct ether_arp {
    struct arphdr ea_hdr;
    uint8_t arp_sha[ETH_ALEN];
    uint8_t arp_spa[4];
    uint8_t arp_tha[ETH_ALEN];
    uint8_t arp_tpa[4];
};

struct iphdr {
    uint8_t ihl:4;
    uint8_t version:4;
    uint8_t tos;
    uint16_t tot_len;
    uint16_t id;
    uint16_t frag_off;
    uint8_t ttl;
    uint8_t protocol;
    uint16_t check;
    uint32_t saddr;
    uint32_t daddr;
};

struct udphdr {
    uint16_t source;
    uint16_t dest;
    uint16_t len;
    uint16_t check;
};

struct tcphdr {
    uint16_t source;
    uint16_t dest;
    uint32_t seq;
    uint32_t ack_seq;
    uint16_t res1:4;
    uint16_t doff:4;
    uint16_t fin:1;
    uint16_t syn:1;
    uint16_t rst:1;
    uint16_t psh:1;
    uint16_t ack:1;
    uint16_t urg:1;
    uint16_t ece:1;
    uint16_t cwr:1;
    uint16_t window;
    uint16_t check;
    uint16_t urg_ptr;
};

struct icmphdr {
    uint8_t type;
    uint8_t code;
    uint16_t checksum;
    union {
        struct {
            uint16_t id;
            uint16_t sequence;
        } echo;
        uint32_t gateway;
        struct {
            uint16_t __unused;
            uint16_t mtu;
        } frag;
    } un;
};

#pragma pack(pop)

#ifdef _MSC_VER
#define HARPY_PACKED_BEGIN __pragma(pack(push, 1))
#define HARPY_PACKED_END __pragma(pack(pop))
#define HARPY_PACKED_ATTR
#else
#define HARPY_PACKED_BEGIN
#define HARPY_PACKED_END
#define HARPY_PACKED_ATTR __attribute__((packed))
#endif

#else // POSIX / Android

#include <android/log.h>
#include <unistd.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <errno.h>

#define HARPY_LOGD(tag, fmt, ...) __android_log_print(ANDROID_LOG_DEBUG, tag, fmt, ##__VA_ARGS__)
#define HARPY_LOGI(tag, fmt, ...) __android_log_print(ANDROID_LOG_INFO, tag, fmt, ##__VA_ARGS__)
#define HARPY_LOGE(tag, fmt, ...) __android_log_print(ANDROID_LOG_ERROR, tag, fmt, ##__VA_ARGS__)

inline bool platform_net_init() { return true; }
inline int harpy_close_socket(int s) { return close(s); }
inline const char* harpy_last_sock_err() { return strerror(errno); }

#define HARPY_PACKED_BEGIN
#define HARPY_PACKED_END
#define HARPY_PACKED_ATTR __attribute__((packed))

#endif // _WIN32

#endif // HARPY_PLATFORM_COMPAT_H
