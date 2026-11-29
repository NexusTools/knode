package com.nexustools.knode.model

/**
 * UDP socket address family for `dgram.createSocket`.
 */
enum class KNodeDgramSocketType(val value: String) {
    UDP4("udp4"),
    UDP6("udp6")
}
