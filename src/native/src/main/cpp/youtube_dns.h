#pragma once
#include <netdb.h>
#include <stdlib.h>
#include <strings.h>

static std::atomic<bool> cloudflare{false};
static std::atomic<int> dns_hits{0}, dns_fallback{0}, udp_rejected{0}, direct_tcp{0};

static bool youtube_host(const char *host) {
    if (!host) return false;
    size_t n = strlen(host);
    for (const char *domain : {"youtube.com","youtu.be","googlevideo.com","ytimg.com",
                               "ggpht.com","googleapis.com","googleusercontent.com"}) {
        size_t len = strlen(domain);
        if (n >= len && (n == len || host[n-len-1] == '.') &&
            !strcasecmp(host+n-len, domain)) return true;
    }
    return false;
}

// Only accept complete A responses matching the transaction and question.
// Skip compressed names without following pointers.
static bool read_answer(const uint8_t *buf, size_t size, const uint8_t *query,
                        size_t length, in_addr *ip) {
    if (size < length || memcmp(buf, query, 2) || (buf[2] & 0xfa) != 0x80 ||
        (buf[3] & 15) || buf[4] || buf[5] != 1 ||
        memcmp(buf+12, query+12, length-12)) return false;
    size_t pos = length;
    for (int count = buf[6]*256 + buf[7]; count > 0; --count) {
        while (pos < size) {
            unsigned len = buf[pos++];
            if (!len) break;
            if ((len & 192) == 192) { ++pos; break; }
            if (len > 63) return false;
            pos += len;
        }
        if (pos+10 > size) return false;
        unsigned len = buf[pos+8]*256 + buf[pos+9];
        bool a = !memcmp(buf+pos,"\0\1\0\1",4);
        pos += 10;
        if (pos+len > size) return false;
        if (a && len == 4) {
            memcpy(ip,buf+pos,4);
            return true;
        }
        pos += len;
    }
    return false;
}

static bool lookup_a(const char *name, in_addr *ip) {
    uint8_t query[272] = {};
    arc4random_buf(query,2);
    query[2]=1;
    query[5]=1;
    size_t pos=12;
    while (*name) {
        size_t len=strcspn(name,".");
        if (!len || len>63 || pos+len+6>sizeof(query)) return false;
        query[pos++]=len;
        memcpy(query+pos,name,len);
        pos+=len;
        name+=len;
        if (*name) ++name;
    }
    pos+=5;
    query[pos-3]=query[pos-1]=1;
    sockaddr_in server{};
    server.sin_family=AF_INET;
    server.sin_port=htons(53);
    server.sin_addr.s_addr=htonl(0x01010101);
    int fd=socket(AF_INET,SOCK_DGRAM|SOCK_CLOEXEC,0);
    if (fd<0) return false;
    uint8_t reply[513];
    pollfd event{fd,POLLIN,0};
    ssize_t n=-1;
    if (!orig_connect(fd,reinterpret_cast<sockaddr*>(&server),sizeof(server)) &&
        send(fd,query,pos,0)==(ssize_t)pos && poll(&event,1,850)>0)
        n=recv(fd,reply,sizeof(reply),MSG_DONTWAIT);
    close(fd);
    return n>0 && n<=512 && read_answer(reply,n,query,pos,ip);
}

static decltype(&getaddrinfo) system_lookup;
using NetworkLookup = int (*)(uint64_t,const char*,const char*,const addrinfo*,addrinfo**);
static NetworkLookup network_lookup;
static thread_local bool resolving=false;

template<class Lookup>
static int resolve_youtube(const char *host,const addrinfo *hints,Lookup lookup) {
    if (resolving || !g_bypass_enabled.load() || (!cloudflare && !ipv4_only) ||
        (hints && (hints->ai_flags & AI_NUMERICHOST)) || !youtube_host(host))
        return lookup(host,hints);
    addrinfo options{};
    if (hints) options=*hints;
    if (options.ai_family == AF_INET6)
        return ipv4_only ? EAI_NONAME : lookup(host,hints);
    if (ipv4_only) options.ai_family=AF_INET;
    resolving=true;
    if (cloudflare) {
        in_addr ip{};
        char text[INET_ADDRSTRLEN];
        if (lookup_a(host,&ip) && inet_ntop(AF_INET,&ip,text,sizeof(text))) {
            int rc=lookup(text,&options);
            if (!rc) {
                ++dns_hits;
                resolving=false;
                return rc;
            }
        }
        ++dns_fallback;
    }
    int rc=lookup(host,&options);
    resolving=false;
    return rc;
}

static int local_lookup(const char *host,const char *port,const addrinfo *h,addrinfo **out) {
    return resolve_youtube(host,h,[&](const char *n,const addrinfo *opts){
        return system_lookup(n,port,opts,out);
    });
}
static int local_network_lookup(uint64_t net,const char *host,const char *port,const addrinfo *h,addrinfo **out) {
    return resolve_youtube(host,h,[&](const char *n,const addrinfo *opts){
        return network_lookup(net,n,port,opts,out);
    });
}
