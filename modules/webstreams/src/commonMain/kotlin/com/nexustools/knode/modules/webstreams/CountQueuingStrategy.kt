package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException

/**
 * WHATWG `CountQueuingStrategy` sizing every chunk as `1`.
 */
class CountQueuingStrategy(
    override val highWaterMark: Int = 1
) : KNodeWebQueuingStrategy {
    init {
        if (highWaterMark < 0) {
            throw KNodeException(
                message = "highWaterMark must be non-negative, got $highWaterMark",
                code = "ERR_OUT_OF_RANGE"
            )
        }
    }

    override fun size(chunk: KNodeBuffer): Int = 1
}
