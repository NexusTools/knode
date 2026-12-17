package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.api.KNodeWebstreamsModule
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:stream/web` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultWebstreamsModule].
 */
actual object KNodeWebstreams : KNodeWebstreamsModule {
    private fun target(): KNodeWebstreamsModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.WEBSTREAMS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.WEBSTREAMS)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeWebstreamsModule
        } else {
            DefaultWebstreamsModule
        }
    }

    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream =
        target().createReadableStream(underlyingSource)

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream =
        target().createWritableStream(underlyingSink)

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream =
        target().createTransformStream(transformer)

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy =
        target().createByteLengthQueuingStrategy(highWaterMark)

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy =
        target().createCountQueuingStrategy(highWaterMark)
}
