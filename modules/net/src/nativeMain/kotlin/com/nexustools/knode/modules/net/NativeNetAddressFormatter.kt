package com.nexustools.knode.modules.net

internal object NativeNetAddressFormatter {
    fun formatIp(raw: ByteArray, ipv6: Boolean): String {
        if (!ipv6) {
            require(raw.size == 4) { "IPv4 address must be 4 bytes, got ${raw.size}" }
            return "${raw[0].toInt() and 0xFF}.${raw[1].toInt() and 0xFF}.${raw[2].toInt() and 0xFF}.${raw[3].toInt() and 0xFF}"
        }
        require(raw.size == 16) { "IPv6 address must be 16 bytes, got ${raw.size}" }
        val words = IntArray(8) { idx ->
            ((raw[idx * 2].toInt() and 0xFF) shl 8) or (raw[idx * 2 + 1].toInt() and 0xFF)
        }
        var bestStart = -1
        var bestLen = 0
        var curStart = -1
        var curLen = 0
        for (i in 0 until 8) {
            if (words[i] == 0) {
                if (curStart < 0) curStart = i
                curLen++
                if (curLen > bestLen && curLen > 1) {
                    bestStart = curStart
                    bestLen = curLen
                }
            } else {
                curStart = -1
                curLen = 0
            }
        }
        val sb = StringBuilder()
        var i = 0
        while (i < 8) {
            if (i == bestStart) {
                sb.append("::")
                i += bestLen
                continue
            }
            if (i > 0 && i != bestStart + bestLen) {
                sb.append(':')
            }
            sb.append(words[i].toString(16))
            i++
        }
        return sb.toString()
    }
}
