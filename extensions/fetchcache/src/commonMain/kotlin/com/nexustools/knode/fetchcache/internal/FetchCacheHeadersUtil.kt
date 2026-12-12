package com.nexustools.knode.fetchcache.internal

internal object FetchCacheHeadersUtil {
    fun normalizeMap(headers: Map<String, String>): Map<String, String> {
        if (headers.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(headers.size)
        for ((k, v) in headers) {
            val key = k.trim().lowercase()
            if (key.isEmpty()) continue
            val cleanVal = v.trim()
            val prev = out[key]
            out[key] = if (prev == null) cleanVal else "$prev, $cleanVal"
        }
        return out
    }

    fun getIgnoreCase(headers: Map<String, String>, name: String): String? {
        headers[name]?.let { return it }
        val lower = name.lowercase()
        headers[lower]?.let { return it }
        for ((k, v) in headers) {
            if (k.equals(lower, ignoreCase = true)) return v
        }
        return null
    }

    fun stripSetCookie(headers: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>(headers.size)
        for ((k, v) in headers) {
            val lower = k.trim().lowercase()
            if (lower != "set-cookie" && lower != "set-cookie2") {
                out[lower] = v.trim()
            }
        }
        return out
    }
}
