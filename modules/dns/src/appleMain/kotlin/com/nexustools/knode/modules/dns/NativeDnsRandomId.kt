package com.nexustools.knode.modules.dns

import com.nexustools.knode.apple.AppleSecureRandom

internal actual fun randomDnsQueryId(): Int {
    while (true) {
        val bytes = AppleSecureRandom.nextBytes(2)
        val id = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (id != 0) return id
    }
}
