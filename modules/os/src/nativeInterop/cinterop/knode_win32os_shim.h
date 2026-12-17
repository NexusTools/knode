#pragma once

#include <winsock2.h>
#include <ws2tcpip.h>
#include <iphlpapi.h>
#include <winternl.h>
#include <stdint.h>
#include <string.h>

static inline uint32_t knode_win32_get_adapters_addresses(void *buf, uint32_t *size_bytes) {
    ULONG sz = size_bytes != NULL ? (ULONG)(*size_bytes) : 0;
    ULONG rc = GetAdaptersAddresses(AF_UNSPEC, GAA_FLAG_INCLUDE_PREFIX, NULL, (PIP_ADAPTER_ADDRESSES)buf, &sz);
    if (size_bytes != NULL) {
        *size_bytes = (uint32_t)sz;
    }
    return (uint32_t)rc;
}

static inline void *knode_win32_adapter_next(void *cur) {
    return cur != NULL ? (void *)((const IP_ADAPTER_ADDRESSES *)cur)->Next : NULL;
}

static inline int knode_win32_adapter_is_up(void *cur) {
    return (cur != NULL && ((const IP_ADAPTER_ADDRESSES *)cur)->OperStatus == IfOperStatusUp) ? 1 : 0;
}

static inline int knode_win32_adapter_is_loopback(void *cur) {
    return (cur != NULL && ((const IP_ADAPTER_ADDRESSES *)cur)->IfType == IF_TYPE_SOFTWARE_LOOPBACK) ? 1 : 0;
}

static inline const uint16_t *knode_win32_adapter_friendly_name(void *cur) {
    return cur != NULL ? (const uint16_t *)((const IP_ADAPTER_ADDRESSES *)cur)->FriendlyName : NULL;
}

static inline int knode_win32_adapter_copy_mac(void *cur, uint8_t *out_mac, int max_len) {
    if (cur == NULL || out_mac == NULL || max_len <= 0) {
        return 0;
    }
    const IP_ADAPTER_ADDRESSES *adapter = (const IP_ADAPTER_ADDRESSES *)cur;
    int alen = (int)adapter->PhysicalAddressLength;
    if (alen <= 0) {
        return 0;
    }
    if (alen > 8) {
        alen = 8;
    }
    if (alen > max_len) {
        alen = max_len;
    }
    memcpy(out_mac, adapter->PhysicalAddress, (size_t)alen);
    return alen;
}

static inline void *knode_win32_adapter_first_unicast(void *cur) {
    return cur != NULL ? (void *)((const IP_ADAPTER_ADDRESSES *)cur)->FirstUnicastAddress : NULL;
}

static inline void *knode_win32_unicast_next(void *cur) {
    return cur != NULL ? (void *)((const IP_ADAPTER_UNICAST_ADDRESS *)cur)->Next : NULL;
}

static inline int knode_win32_unicast_prefix_len(void *cur) {
    return cur != NULL ? (int)((const IP_ADAPTER_UNICAST_ADDRESS *)cur)->OnLinkPrefixLength : 0;
}

static inline int knode_win32_unicast_addr_family(void *cur) {
    if (cur == NULL) {
        return 0;
    }
    const SOCKET_ADDRESS *addr = &((const IP_ADAPTER_UNICAST_ADDRESS *)cur)->Address;
    if (addr->lpSockaddr == NULL) {
        return 0;
    }
    switch (addr->lpSockaddr->sa_family) {
        case AF_INET: return 1;
        case AF_INET6: return 2;
        default: return 0;
    }
}

static inline int knode_win32_unicast_copy_ipv4(void *cur, uint8_t *out_addr4) {
    if (cur == NULL || out_addr4 == NULL) {
        return 0;
    }
    const SOCKET_ADDRESS *addr = &((const IP_ADAPTER_UNICAST_ADDRESS *)cur)->Address;
    if (addr->lpSockaddr == NULL || addr->lpSockaddr->sa_family != AF_INET) {
        return 0;
    }
    const struct sockaddr_in *in_addr = (const struct sockaddr_in *)(const void *)addr->lpSockaddr;
    memcpy(out_addr4, &in_addr->sin_addr, 4);
    return 1;
}

static inline int knode_win32_unicast_copy_ipv6(void *cur, uint8_t *out_addr6, uint32_t *out_scope_id) {
    if (cur == NULL || out_addr6 == NULL) {
        return 0;
    }
    const SOCKET_ADDRESS *addr = &((const IP_ADAPTER_UNICAST_ADDRESS *)cur)->Address;
    if (addr->lpSockaddr == NULL || addr->lpSockaddr->sa_family != AF_INET6) {
        return 0;
    }
    const struct sockaddr_in6 *in6_addr = (const struct sockaddr_in6 *)(const void *)addr->lpSockaddr;
    memcpy(out_addr6, &in6_addr->sin6_addr, 16);
    if (out_scope_id != NULL) {
        *out_scope_id = (uint32_t)in6_addr->sin6_scope_id;
    }
    return 1;
}

static inline int knode_win32_cpu_perf_entry_size(void) {
    return (int)sizeof(SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION);
}

static inline void knode_win32_cpu_perf_read(
    const void *entries_buf,
    int index,
    int64_t *out_idle_100ns,
    int64_t *out_kernel_100ns,
    int64_t *out_user_100ns
) {
    if (entries_buf == NULL || index < 0) {
        return;
    }
    const SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION *arr =
        (const SYSTEM_PROCESSOR_PERFORMANCE_INFORMATION *)entries_buf;
    if (out_idle_100ns != NULL) {
        *out_idle_100ns = (int64_t)arr[index].IdleTime.QuadPart;
    }
    if (out_kernel_100ns != NULL) {
        *out_kernel_100ns = (int64_t)arr[index].KernelTime.QuadPart;
    }
    if (out_user_100ns != NULL) {
        *out_user_100ns = (int64_t)arr[index].UserTime.QuadPart;
    }
}
