package com.nexustools.knode.modules.dgram

/**
 * Pure-Kotlin numeric IPv4/IPv6 literal parser yielding network-byte-order address bytes.
 */
internal object DgramIpParser {
    fun parseIpv4(address: String): ByteArray? {
        val parts = address.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || (part.length > 1 && part[0] == '0')) return null
            val v = part.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    fun parseIpv6(rawAddress: String): ByteArray? {
        val addr = rawAddress.substringBefore('%')
        if (addr.isEmpty()) return null
        val doubleColon = addr.indexOf("::")
        if (doubleColon != -1 && addr.indexOf("::", doubleColon + 2) != -1) return null

        val out = ByteArray(16)
        if (doubleColon == -1) {
            val groups = addr.split(':')
            val expanded = expandTailIpv4(groups) ?: return null
            if (expanded.size != 8) return null
            for (i in 0 until 8) {
                writeU16(out, i * 2, expanded[i])
            }
            return out
        }

        val leftRaw = addr.substring(0, doubleColon)
        val rightRaw = addr.substring(doubleColon + 2)
        val left = if (leftRaw.isEmpty()) emptyList() else parseHexGroups(leftRaw.split(':')) ?: return null
        val right = if (rightRaw.isEmpty()) emptyList() else expandTailIpv4(rightRaw.split(':')) ?: return null
        val total = left.size + right.size
        if (total >= 8) return null
        for (i in left.indices) {
            writeU16(out, i * 2, left[i])
        }
        val rightStart = 8 - right.size
        for (i in right.indices) {
            writeU16(out, (rightStart + i) * 2, right[i])
        }
        return out
    }

    private fun parseHexGroups(groups: List<String>): List<Int>? {
        val list = ArrayList<Int>(groups.size)
        for (g in groups) {
            if (g.isEmpty() || g.length > 4) return null
            val v = g.toIntOrNull(16) ?: return null
            if (v !in 0..0xFFFF) return null
            list.add(v)
        }
        return list
    }

    private fun expandTailIpv4(groups: List<String>): List<Int>? {
        if (groups.isEmpty()) return emptyList()
        val last = groups.last()
        if ('.' in last) {
            val v4 = parseIpv4(last) ?: return null
            val prefix = if (groups.size > 1) parseHexGroups(groups.subList(0, groups.size - 1)) ?: return null else emptyList()
            val out = ArrayList<Int>(prefix.size + 2)
            out.addAll(prefix)
            out.add(((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF))
            out.add(((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF))
            return out
        }
        return parseHexGroups(groups)
    }

    private fun writeU16(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 1] = (value and 0xFF).toByte()
    }
}
