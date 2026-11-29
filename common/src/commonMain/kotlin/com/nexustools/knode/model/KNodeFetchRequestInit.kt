package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Request initialization options for `fetch`.
 */
data class KNodeFetchRequestInit(
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val body: KNodeBuffer? = null,
    val redirect: String = "follow",
    val signal: KNodeAbortSignal? = null
)
