package com.nexustools.knode.fetchcache

/**
 * Synchronous fresh cache hit returned by [FetchCache.peekFreshSync].
 */
data class FetchCacheSnapshot(
    val url: String,
    val status: Int,
    val statusText: String,
    val headers: Map<String, String>,
    val contentType: String?,
    val body: ByteArray,
    val storedAtMs: Long,
    val ageSeconds: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FetchCacheSnapshot) return false
        return url == other.url &&
            status == other.status &&
            statusText == other.statusText &&
            headers == other.headers &&
            contentType == other.contentType &&
            body.contentEquals(other.body) &&
            storedAtMs == other.storedAtMs &&
            ageSeconds == other.ageSeconds
    }

    override fun hashCode(): Int {
        var result = url.hashCode()
        result = 31 * result + status
        result = 31 * result + statusText.hashCode()
        result = 31 * result + headers.hashCode()
        result = 31 * result + (contentType?.hashCode() ?: 0)
        result = 31 * result + body.contentHashCode()
        result = 31 * result + storedAtMs.hashCode()
        result = 31 * result + ageSeconds.hashCode()
        return result
    }
}
