#ifndef READER_NETWORK_H
#define READER_NETWORK_H
#include <stddef.h>
typedef int (*ReaderNetworkCancelled)(void *opaque);
/* Connect to an IP while keeping the original TLS server name and certificate validation. */
int reader_network_request(const char *ip, const char *host, int port, int tls,
    const unsigned char *request, size_t request_length, int timeout_ms,
    ReaderNetworkCancelled cancelled, void *opaque, unsigned char **output, size_t *length, char **error);
void reader_network_free(void *value);
#endif
