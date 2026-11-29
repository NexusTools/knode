package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeException

/**
 * Parses `host` / `host:port` / `[ipv6]:port` DNS server strings and constructs RFC 1035/3596
 * reverse lookup domain names.
 */
internal object DnsServerParser {
    data class ServerEndpoint(val host: String, val port: Int)

    fun parseServer(server: String): ServerEndpoint {
        val trimmed = server.trim()
        if (trimmed.isEmpty()) {
            throw KNodeException("DNS server string must not be empty", code = "ERR_INVALID_ARG_VALUE")
        }
        if (trimmed.startsWith('[')) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) {
                throw KNodeException("Invalid IPv6 DNS server '$server'", code = "ERR_INVALID_ARG_VALUE")
            }
            val host = trimmed.substring(1, closeIdx)
            val rest = trimmed.substring(closeIdx + 1)
            val port = if (rest.startsWith(':')) {
                rest.substring(1).toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: throw KNodeException("Invalid DNS port in '$server'", code = "ERR_INVALID_ARG_VALUE")
            } else if (rest.isEmpty()) {
                53
            } else {
                throw KNodeException("Invalid DNS server '$server'", code = "ERR_INVALID_ARG_VALUE")
            }
            return ServerEndpoint(host, port)
        }
        val firstColon = trimmed.indexOf(':')
        val lastColon = trimmed.lastIndexOf(':')
        if (firstColon > 0 && firstColon == lastColon) {
            val host = trimmed.substring(0, lastColon)
            val port = trimmed.substring(lastColon + 1).toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw KNodeException("Invalid DNS port in '$server'", code = "ERR_INVALID_ARG_VALUE")
            return ServerEndpoint(host, port)
        }
        return ServerEndpoint(trimmed, 53)
    }

    fun toReverseArpaName(ip: String): String {
        val trimmed = ip.trim()
        val pctIdx = trimmed.indexOf('%')
        val clean = if (pctIdx >= 0) trimmed.substring(0, pctIdx) else trimmed
        if (!clean.contains(':')) {
            val parts = clean.split('.')
            if (parts.size != 4 || parts.any { p -> p.toIntOrNull()?.let { it !in 0..255 } != false }) {
                throw KNodeException("Invalid IPv4 address for dns.reverse: '$ip'", code = "EINVAL")
            }
            return "${parts[3]}.${parts[2]}.${parts[1]}.${parts[0]}.in-addr.arpa"
        }
        val expanded = expandIpv6Bytes(clean)
            ?: throw KNodeException("Invalid IPv6 address for dns.reverse: '$ip'", code = "EINVAL")
        val nibbles = StringBuilder(64)
        for (i in 15 downTo 0) {
            val b = expanded[i].toInt() and 0xFF
            nibbles.append((b and 0x0F).toString(16)).append('.')
            nibbles.append(((b ushr 4) and 0x0F).toString(16)).append('.')
        }
        nibbles.append("ip6.arpa")
        return nibbles.toString()
    }

    fun parseResolvConfText(text: String): List<String> {
        val servers = mutableListOf<String>()
        for (rawLine in text.lineSequence()) {
            val commentIdx = rawLine.indexOfAny(charArrayOf('#', ';'))
            val line = (if (commentIdx >= 0) rawLine.substring(0, commentIdx) else rawLine).trim()
            if (line.isEmpty()) continue
            val parts = line.split(Regex("\\s+"))
            if (parts.size >= 2 && parts[0] == "nameserver") {
                servers.add(parts[1])
            }
        }
        return servers
    }

    fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                (part.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }

    fun formatIpv4(bytes: ByteArray, offset: Int = 0): String =
        "${bytes[offset].toInt() and 0xFF}.${bytes[offset + 1].toInt() and 0xFF}.${bytes[offset + 2].toInt() and 0xFF}.${bytes[offset + 3].toInt() and 0xFF}"

    fun formatIpv6(bytes: ByteArray, offset: Int = 0): String {
        val hextets = IntArray(8) { i ->
            ((bytes[offset + i * 2].toInt() and 0xFF) shl 8) or (bytes[offset + i * 2 + 1].toInt() and 0xFF)
        }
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
        if (bestLen < 2) return hextets.joinToString(":") { it.toString(16) }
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

    private fun expandIpv6Bytes(ip: String): ByteArray? {
        val parts = ip.split("::")
        if (parts.size > 2) return null
        val left = if (parts[0].isEmpty()) emptyList() else parts[0].split(':')
        val right = if (parts.size == 2 && parts[1].isNotEmpty()) parts[1].split(':') else emptyList()
        val missing = if (parts.size == 2) 8 - (left.size + right.size) else 0
        if (missing < 0 || (parts.size == 1 && left.size != 8)) return null
        val hextets = mutableListOf<Int>()
        for (s in left) {
            hextets.add(s.toIntOrNull(16)?.takeIf { it in 0..0xFFFF } ?: return null)
        }
        repeat(missing) { hextets.add(0) }
        for (s in right) {
            hextets.add(s.toIntOrNull(16)?.takeIf { it in 0..0xFFFF } ?: return null)
        }
        if (hextets.size != 8) return null
        val out = ByteArray(16)
        for (i in 0 until 8) {
            out[i * 2] = ((hextets[i] ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (hextets[i] and 0xFF).toByte()
        }
        return out
    }
}
