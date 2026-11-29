package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Chunk outcome returned by `ReadableStreamDefaultReader.read`.
 */
data class KNodeWebStreamReadResult(
    val value: KNodeBuffer?,
    val done: Boolean
)
