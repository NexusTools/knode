package com.nexustools.knode.io

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * Duplex stream transforming input chunks into output chunks (codecs, compression, encryption).
 */
interface KNodeTransform : KNodeDuplex {
    fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?>
    fun flushTransform(): KNodePromise<KNodeBuffer?>

    fun fail(error: Throwable): KNodeTransform {
        dispose()
        return this
    }
}
