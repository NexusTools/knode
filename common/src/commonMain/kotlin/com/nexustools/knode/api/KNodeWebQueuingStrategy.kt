package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Queuing strategy sizing contract for WHATWG web streams.
 */
interface KNodeWebQueuingStrategy {
    val highWaterMark: Int

    fun size(chunk: KNodeBuffer): Int
}
