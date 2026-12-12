package com.nexustools.knode.fetchcache

/**
 * Parsed RFC 9111 §5.2 `Cache-Control` directive set.
 */
data class CacheControlDirectives(
    val noStore: Boolean = false,
    val noCache: Boolean = false,
    val noCacheFields: List<String> = emptyList(),
    val mustRevalidate: Boolean = false,
    val proxyRevalidate: Boolean = false,
    val public: Boolean = false,
    val private: Boolean = false,
    val onlyIfCached: Boolean = false,
    val immutable: Boolean = false,
    val mustUnderstand: Boolean = false,
    val maxAge: Long? = null,
    val sMaxAge: Long? = null,
    val hasMaxStale: Boolean = false,
    val maxStale: Long? = null,
    val minFresh: Long? = null,
    val staleWhileRevalidate: Long? = null,
    val staleIfError: Long? = null
) {
    companion object {
        val EMPTY: CacheControlDirectives = CacheControlDirectives()

        fun parse(headerValue: String?): CacheControlDirectives {
            if (headerValue.isNullOrBlank()) return EMPTY

            var noStore = false
            var noCache = false
            val noCacheFields = mutableListOf<String>()
            var mustRevalidate = false
            var proxyRevalidate = false
            var isPublic = false
            var isPrivate = false
            var onlyIfCached = false
            var immutable = false
            var mustUnderstand = false
            var maxAge: Long? = null
            var sMaxAge: Long? = null
            var hasMaxStale = false
            var maxStale: Long? = null
            var minFresh: Long? = null
            var staleWhileRevalidate: Long? = null
            var staleIfError: Long? = null

            for (rawToken in splitDirectives(headerValue)) {
                val eqIdx = rawToken.indexOf('=')
                val name: String
                val value: String?
                if (eqIdx < 0) {
                    name = rawToken.trim().lowercase()
                    value = null
                } else {
                    name = rawToken.substring(0, eqIdx).trim().lowercase()
                    value = unquote(rawToken.substring(eqIdx + 1).trim())
                }
                if (name.isEmpty()) continue

                when (name) {
                    "no-store" -> noStore = true
                    "no-cache" -> {
                        noCache = true
                        if (!value.isNullOrBlank()) {
                            for (f in value.split(',')) {
                                val cleaned = f.trim().lowercase()
                                if (cleaned.isNotEmpty()) noCacheFields.add(cleaned)
                            }
                        }
                    }
                    "must-revalidate" -> mustRevalidate = true
                    "proxy-revalidate" -> proxyRevalidate = true
                    "public" -> isPublic = true
                    "private" -> isPrivate = true
                    "only-if-cached" -> onlyIfCached = true
                    "immutable" -> immutable = true
                    "must-understand" -> mustUnderstand = true
                    "max-age" -> parseDeltaSeconds(value)?.let { maxAge = it }
                    "s-maxage" -> parseDeltaSeconds(value)?.let { sMaxAge = it }
                    "max-stale" -> {
                        hasMaxStale = true
                        if (value != null) {
                            parseDeltaSeconds(value)?.let { maxStale = it }
                        }
                    }
                    "min-fresh" -> parseDeltaSeconds(value)?.let { minFresh = it }
                    "stale-while-revalidate" -> parseDeltaSeconds(value)?.let { staleWhileRevalidate = it }
                    "stale-if-error" -> parseDeltaSeconds(value)?.let { staleIfError = it }
                }
            }

            return CacheControlDirectives(
                noStore = noStore,
                noCache = noCache,
                noCacheFields = noCacheFields,
                mustRevalidate = mustRevalidate,
                proxyRevalidate = proxyRevalidate,
                public = isPublic,
                private = isPrivate,
                onlyIfCached = onlyIfCached,
                immutable = immutable,
                mustUnderstand = mustUnderstand,
                maxAge = maxAge,
                sMaxAge = sMaxAge,
                hasMaxStale = hasMaxStale,
                maxStale = maxStale,
                minFresh = minFresh,
                staleWhileRevalidate = staleWhileRevalidate,
                staleIfError = staleIfError
            )
        }

        private fun splitDirectives(input: String): List<String> {
            val out = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            var escaped = false
            for (ch in input) {
                if (escaped) {
                    current.append(ch)
                    escaped = false
                } else if (ch == '\\' && inQuotes) {
                    current.append(ch)
                    escaped = true
                } else if (ch == '"') {
                    inQuotes = !inQuotes
                    current.append(ch)
                } else if (ch == ',' && !inQuotes) {
                    val token = current.toString().trim()
                    if (token.isNotEmpty()) out.add(token)
                    current.setLength(0)
                } else {
                    current.append(ch)
                }
            }
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) out.add(tail)
            return out
        }

        private fun unquote(value: String): String {
            if (value.length >= 2 && value.first() == '"' && value.last() == '"') {
                val inner = value.substring(1, value.length - 1)
                val sb = StringBuilder(inner.length)
                var esc = false
                for (ch in inner) {
                    if (esc) {
                        sb.append(ch)
                        esc = false
                    } else if (ch == '\\') {
                        esc = true
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }
            return value
        }

        private fun parseDeltaSeconds(value: String?): Long? {
            if (value.isNullOrEmpty()) return null
            for (ch in value) {
                if (ch !in '0'..'9') return null
            }
            return value.toLongOrNull()
        }
    }
}
