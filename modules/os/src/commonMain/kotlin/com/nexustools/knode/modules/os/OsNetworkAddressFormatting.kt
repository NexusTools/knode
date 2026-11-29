package com.nexustools.knode.modules.os

/**
 * Shared netmask, MAC address, and CIDR formatting utilities for network interface enumeration.
 */
internal object OsNetworkAddressFormatting {
    fun ipv4PrefixToNetmask(prefixLength: Int): String {
        val clamped = prefixLength.coerceIn(0, 32)
        val mask = if (clamped == 0) 0 else (-1 shl (32 - clamped))
        return "${(mask ushr 24) and 0xFF}.${(mask ushr 16) and 0xFF}.${(mask ushr 8) and 0xFF}.${mask and 0xFF}"
    }

    fun ipv4NetmaskToPrefix(bytes: ByteArray): Int {
        var prefix = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            for (bit in 7 downTo 0) {
                if (((v ushr bit) and 1) == 1) prefix++ else return prefix
            }
        }
        return prefix
    }

    fun ipv6PrefixToNetmask(prefixLength: Int): String {
        val clamped = prefixLength.coerceIn(0, 128)
        val hextets = IntArray(8)
        var remaining = clamped
        for (i in 0 until 8) {
            val take = minOf(16, maxOf(0, remaining))
            hextets[i] = if (take == 0) 0 else (0xFFFF shl (16 - take)) and 0xFFFF
            remaining -= take
        }
        return formatIpv6Hextets(hextets)
    }

    fun formatMac(bytes: ByteArray?, length: Int = bytes?.size ?: 0): String {
        if (bytes == null || length <= 0) return "00:00:00:00:00:00"
        val limit = minOf(length, bytes.size, 8)
        val sb = StringBuilder(limit * 3)
        for (i in 0 until limit) {
            if (i > 0) sb.append(':')
            val hex = (bytes[i].toInt() and 0xFF).toString(16).padStart(2, '0')
            sb.append(hex)
        }
        return sb.toString()
    }

    fun formatIpv4Bytes(bytes: ByteArray, offset: Int = 0): String =
        "${bytes[offset].toInt() and 0xFF}.${bytes[offset + 1].toInt() and 0xFF}.${bytes[offset + 2].toInt() and 0xFF}.${bytes[offset + 3].toInt() and 0xFF}"

    fun formatIpv6Bytes(bytes: ByteArray, offset: Int = 0): String {
        val hextets = IntArray(8)
        for (i in 0 until 8) {
            val hi = bytes[offset + i * 2].toInt() and 0xFF
            val lo = bytes[offset + i * 2 + 1].toInt() and 0xFF
            hextets[i] = (hi shl 8) or lo
        }
        return formatIpv6Hextets(hextets)
    }

    fun formatIpv6Hextets(hextets: IntArray): String {
        var bestStart = -1
        var bestLen = 0
        var curStart = -1
        var curLen = 0
        for (i in 0 until 8) {
            if (hextets[i] == 0) {
                if (curStart == -1) {
                    curStart = i
                    curLen = 1
                } else {
                    curLen++
                }
                if (curLen > bestLen) {
                    bestStart = curStart
                    bestLen = curLen
                }
            } else {
                curStart = -1
                curLen = 0
            }
        }
        if (bestLen < 2) {
            return hextets.joinToString(":") { it.toString(16) }
        }
        val sb = StringBuilder()
        var i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::")
                i += bestLen
                if (i >= 8) break
            } else {
                if (i > 0 && i != bestStart + bestLen) sb.append(':')
                sb.append(hextets[i].toString(16))
                i++
            }
        }
        return sb.toString()
    }
}
