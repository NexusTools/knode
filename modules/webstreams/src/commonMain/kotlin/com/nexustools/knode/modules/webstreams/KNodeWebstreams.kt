package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.api.KNodeWebstreamsModule

/**
 * Built-in `node:stream/web` (`webstreams`) module implementation.
 */
object KNodeWebstreams : KNodeWebstreamsModule {
    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream =
        ReadableStream(underlyingSource)

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream =
        WritableStream(underlyingSink)

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream =
        TransformStream(transformer)

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy =
        ByteLengthQueuingStrategy(highWaterMark)

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy =
        CountQueuingStrategy(highWaterMark)
}
