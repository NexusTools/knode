package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `PRIORITY` frame event.
 */
data class KNodeHttp2PriorityEvent(
    val streamId: Int,
    val exclusive: Boolean,
    val streamDependency: Int,
    val weight: Int
) : KNodeHttp2Event
