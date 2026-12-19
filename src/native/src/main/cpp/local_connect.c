#include "extend.h"

int __real_connect_hook(struct poolhd *, struct eval *, const union sockaddr_u *, evcb_t);

// Only the pending upstream connect is timed. Once connected, let
// ByeDPI reuse this timer slot for TLS and packet scheduling.
static int finish_connect(struct poolhd *pool, struct eval *remote, int events) {
    if (events == POLLTIMEOUT) return -1;
    remove_timer(pool, remote);
    remote->cb = on_connect;
    return on_connect(pool, remote, events);
}

// Cronet calls connect on its event loop. Once ByeDPI has queued the
// upstream socket, let the local client queue its TLS hello immediately.
// create_conn disables client reads until the upstream socket is ready.
// Later upstream failures close the tunnel instead of sending SOCKS bytes
// into the TLS stream.
int __wrap_connect_hook(struct poolhd *pool, struct eval *client,
                        const union sockaddr_u *dst, evcb_t next) {
    int rc = __real_connect_hook(pool, client, dst, next);
    if (rc || next != on_connect || client->flag != FLAG_S5 || !client->pair ||
        client->pair->cb != on_connect || client->buff) return rc;

    unsigned port = ntohs(dst->in.sin_port); // Same offset for IPv4 and IPv6.
    if (port != 443 && port != 80) return rc;

    client->pair->cb = finish_connect;
    set_timer(pool, client->pair, 5000, TV_TIMEOUT);
    client->flag = 0; // Suppress the second reply in on_connect.
    return resp_error(client->fd, 0, FLAG_S5) == sizeof(struct s5_rep) ? 0 : -1;
}
