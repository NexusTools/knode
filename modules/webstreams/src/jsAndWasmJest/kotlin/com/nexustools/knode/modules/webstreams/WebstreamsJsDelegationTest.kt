package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.api.KNodeWebstreamsModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeWebstreamsModule : KNodeWebstreamsModule {
    var readableCalls = 0
    var writableCalls = 0
    var transformCalls = 0
    var byteStrategyCalls = 0
    var countStrategyCalls = 0

    override fun createReadableStream(underlyingSource: KNodeWebReadableSource?): KNodeWebReadableStream {
        readableCalls++
        return ReadableStream(underlyingSource)
    }

    override fun createWritableStream(underlyingSink: KNodeWebWritableSink?): KNodeWebWritableStream {
        writableCalls++
        return WritableStream(underlyingSink)
    }

    override fun createTransformStream(transformer: KNodeWebTransformer?): KNodeWebTransformStream {
        transformCalls++
        return TransformStream(transformer)
    }

    override fun createByteLengthQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        byteStrategyCalls++
        return ByteLengthQueuingStrategy(highWaterMark)
    }

    override fun createCountQueuingStrategy(highWaterMark: Int): KNodeWebQueuingStrategy {
        countStrategyCalls++
        return CountQueuingStrategy(highWaterMark)
    }
}

@JestSuite("WebstreamsJsDelegation")
val webstreamsJsDelegationSuite = jestSuite("WebstreamsJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("WebstreamsJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeWebstreams.createCountQueuingStrategy(4).highWaterMark).toBe(4)

            KNodeModuleRegistry.registerProvider(KNodeWebstreamsModuleProvider)
            expect(KNodeWebstreams.createByteLengthQueuingStrategy(8).highWaterMark).toBe(8)

            val fake = FakeWebstreamsModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.WEBSTREAMS, fake)
            KNodeWebstreams.createReadableStream(null)
            KNodeWebstreams.createWritableStream(null)
            KNodeWebstreams.createTransformStream(null)
            KNodeWebstreams.createByteLengthQueuingStrategy(16)
            KNodeWebstreams.createCountQueuingStrategy(2)
            expect(fake.readableCalls).toBe(1)
            expect(fake.writableCalls).toBe(1)
            expect(fake.transformCalls).toBe(1)
            expect(fake.byteStrategyCalls).toBe(1)
            expect(fake.countStrategyCalls).toBe(1)
        }
    }
}
