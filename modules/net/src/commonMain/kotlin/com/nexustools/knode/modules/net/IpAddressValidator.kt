package com.nexustools.knode.modules.net

/**
 * Pure Kotlin strict IPv4 and IPv6 validator matching Node.js `net.isIP`, `net.isIPv4`, and `net.isIPv6`.
 */
internal object IpAddressValidator {
    fun isIP(input: String): Int = when {
        isIPv4(input) -> 4
        isIPv6(input) -> 6
        else -> 0
    }

    fun isIPv4(input: String): Boolean {
        if (input.isEmpty() || input.length > 15) return false
        val parts = input.split('.')
        if (parts.size != 4) return false
        for (part in parts) {
            if (part.isEmpty() || part.length > 3) return false
            if (part.length > 1 && part[0] == '0') return false
            if (!part.all { it in '0'..'9' }) return false
            val v = part.toIntOrNull() ?: return false
            if (v !in 0..255) return false
        }
        return true
    }

    fun isIPv6(input: String): Boolean {
        if (input.isEmpty()) return false
        val pctIdx = input.indexOf('%')
        val addr = if (pctIdx >= 0) {
            if (pctIdx == input.length - 1) return false
            input.substring(0, pctIdx)
        } else {
            input
        }
        val dblIdx = addr.indexOf("::")
        if (dblIdx >= 0) {
            if (addr.indexOf("::", dblIdx + 2) >= 0) return false
        }
        val halves = if (dblIdx >= 0) {
            listOf(addr.substring(0, dblIdx), addr.substring(dblIdx + 2))
        } else {
            listOf(addr)
        }

        val leftGroups = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val rightGroups = if (halves.size > 1 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()

        // Optional trailing IPv4 mapped address in last group
        var totalWords = 0
        fun checkGroups(groups: List<String>, allowTrailingIpv4: Boolean): Boolean {
            for (idx in groups.indices) {
                val g = groups[idx]
                if (g.isEmpty()) return false
                if (allowTrailingIpv4 && idx == groups.lastIndex && g.contains('.')) {
                    if (!isIPv4(g)) return false
                    totalWords += 2
                } else {
                    if (g.length > 4 || !g.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return false
                    totalWords += 1
                }
            }
            return true
        }

        val leftOk = checkGroups(leftGroups, allowTrailingIpv4 = halves.size == 1)
        if (!leftOk) return false
        val rightOk = checkGroups(rightGroups, allowTrailingIpv4 = halves.size > 1)
        if (!rightOk) return false

        return if (dblIdx >= 0) totalWords < 8 else totalWords == 8
    }
}
