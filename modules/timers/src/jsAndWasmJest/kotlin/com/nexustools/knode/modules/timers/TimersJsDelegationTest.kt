package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeImmediateHandle
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeTimerHandle(val tag: String) : KNodeTimerHandle {
    var cancelled = false
    override val isActive: Boolean get() = !cancelled
    override fun cancel() { cancelled = true }
    override fun ref(): KNodeTimerHandle = this
    override fun unref(): KNodeTimerHandle = this
    override fun refresh(): KNodeTimerHandle = this
    override fun dispose() { cancel() }
}

private class FakeImmediateHandle(val tag: String) : KNodeImmediateHandle {
    var cancelled = false
    override val isActive: Boolean get() = !cancelled
    override fun cancel() { cancelled = true }
    override fun ref(): KNodeImmediateHandle = this
    override fun unref(): KNodeImmediateHandle = this
    override fun dispose() { cancel() }
}

private class FakeTimersModule : KNodeTimersModule {
    var clearedTimeoutTag: String? = null
    var clearedIntervalTag: String? = null
    var clearedImmediateTag: String? = null
    var timeoutPromiseCalled = false
    var immediatePromiseCalled = false

    override fun setTimeout(delayMs: Long, callback: () -> Unit): KNodeTimerHandle {
        callback()
        return FakeTimerHandle("to:$delayMs")
    }

    override fun clearTimeout(handle: KNodeTimerHandle) {
        clearedTimeoutTag = (handle as? FakeTimerHandle)?.tag
    }

    override fun setInterval(intervalMs: Long, callback: () -> Unit): KNodeTimerHandle {
        callback()
        return FakeTimerHandle("iv:$intervalMs")
    }

    override fun clearInterval(handle: KNodeTimerHandle) {
        clearedIntervalTag = (handle as? FakeTimerHandle)?.tag
    }

    override fun setImmediate(callback: () -> Unit): KNodeImmediateHandle {
        callback()
        return FakeImmediateHandle("imm")
    }

    override fun clearImmediate(handle: KNodeImmediateHandle) {
        clearedImmediateTag = (handle as? FakeImmediateHandle)?.tag
    }

    override fun setTimeoutPromise(delayMs: Long, signal: KNodeAbortSignal?): KNodePromise<Unit> {
        timeoutPromiseCalled = true
        return KNodePromise.resolve(Unit)
    }

    override fun setImmediatePromise(signal: KNodeAbortSignal?): KNodePromise<Unit> {
        immediatePromiseCalled = true
        return KNodePromise.resolve(Unit)
    }
}

@JestSuite("TimersJsDelegation")
val timersJsDelegationSuite = jestSuite("TimersJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("TimersJsDelegation") {
        it("fallsBackToEventLoopWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            val loop = KNodeEventLoop()
            var fallbackRan = false
            loop.withCurrent {
                val h = KNodeTimers.setTimeout(1L) { fallbackRan = true }
                expect(h.isActive).toBe(true)
            }
            loop.runAsync()
            expect(fallbackRan).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeTimersModuleProvider)
            expect(KNodeTimers.promises).toBe(KNodeTimersPromises)

            val fake = FakeTimersModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.TIMERS, fake)
            var toHit = false
            val to = KNodeTimers.setTimeout(5L) { toHit = true }
            expect(toHit).toBe(true)
            KNodeTimers.clearTimeout(to)
            expect(fake.clearedTimeoutTag).toBe("to:5")

            var ivHit = false
            val iv = KNodeTimers.setInterval(9L) { ivHit = true }
            expect(ivHit).toBe(true)
            KNodeTimers.clearInterval(iv)
            expect(fake.clearedIntervalTag).toBe("iv:9")

            var imHit = false
            val im = KNodeTimers.setImmediate { imHit = true }
            expect(imHit).toBe(true)
            KNodeTimers.clearImmediate(im)
            expect(fake.clearedImmediateTag).toBe("imm")

            KNodeTimers.setTimeoutPromise(1L, null)
            KNodeTimers.setImmediatePromise(null)
            expect(fake.timeoutPromiseCalled).toBe(true)
            expect(fake.immediatePromiseCalled).toBe(true)
        }
    }
}
