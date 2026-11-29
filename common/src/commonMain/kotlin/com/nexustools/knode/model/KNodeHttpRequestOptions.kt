package com.nexustools.knode.model

import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Request options for `http.request` and `http.get`.
 */
data class KNodeHttpRequestOptions(
    val method: String = "GET",
    val host: String? = null,
    val hostname: String? = null,
    val port: Int? = null,
    val path: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val timeoutMs: Long? = null,
    val signal: KNodeAbortSignal? = null
)
