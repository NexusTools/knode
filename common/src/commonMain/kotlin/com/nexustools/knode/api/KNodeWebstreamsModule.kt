package com.nexustools.knode.api

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:stream/web` (`webstreams`) module contract for WHATWG streams.
 */
interface KNodeWebstreamsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.WEBSTREAMS

    fun createReadableStream(underlyingSource: KNodeWebReadableSource? = null): KNodeWebReadableStream
    fun createWritableStream(underlyingSink: KNodeWebWritableSink? = null): KNodeWebWritableStream
    fun createTransformStream(transformer: KNodeWebTransformer? = null): KNodeWebTransformStream
    fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy
    fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy
}
