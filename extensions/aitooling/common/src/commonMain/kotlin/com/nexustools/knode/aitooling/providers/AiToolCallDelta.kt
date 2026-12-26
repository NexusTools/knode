package com.nexustools.knode.aitooling.providers

/**
 * Incremental tool-call delta emitted inside [AiStreamEvent.Delta].
 */
data class AiToolCallDelta(
    val index: Int = 0,
    val id: String? = null,
    val function: AiToolCallDeltaFunction? = null
)
