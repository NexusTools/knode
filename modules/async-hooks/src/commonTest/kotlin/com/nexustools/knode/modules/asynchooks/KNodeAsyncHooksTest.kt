package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.KNode
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeAsyncHooksTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun asyncLocalStoragePropagatesAcrossSyncLoopWrapBindAndCoroutines() {
        val als = AsyncLocalStorage<String>()
        val loop = KNodeEventLoop()
        KNodeAsyncHooks.installLoopContextPropagation(loop)

        var seenInRun: String? = null
        var seenInExit: String? = "non-null"
        var seenInTimer: String? = null
        var seenInNextTick: String? = null
        var seenInImmediate: String? = null
        var seenInWrapped: String? = null
        var seenInBound: String? = null
        var seenAfterRun: String? = "non-null"
        var wrappedCallback: (() -> Unit)? = null
        var boundAlsFn: (() -> String?)? = null

        als.run("req-42") {
            seenInRun = als.getStore()
            wrappedCallback = KNodeAsyncHooks.wrapCallback {
                seenInWrapped = als.getStore()
            }
            boundAlsFn = als.bind { als.getStore() }
            val snap = AsyncLocalStorage.snapshot()
            assertEquals("req-42", snap().stores[als])

            als.exit {
                seenInExit = als.getStore()
            }
            KNodeAsyncHooks.nextTick(loop) {
                seenInNextTick = als.getStore()
            }
            KNodeAsyncHooks.setImmediate(loop) {
                seenInImmediate = als.getStore()
            }
            KNodeAsyncHooks.setTimeout(0L, loop) {
                seenInTimer = als.getStore()
            }
        }
        seenAfterRun = als.getStore()
        wrappedCallback?.invoke()
        seenInBound = boundAlsFn?.invoke()
        loop.run()

        assertEquals("req-42", seenInRun)
        assertNull(seenInExit)
        assertEquals("req-42", seenInTimer)
        assertEquals("req-42", seenInNextTick)
        assertEquals("req-42", seenInImmediate)
        assertEquals("req-42", seenInWrapped)
        assertEquals("req-42", seenInBound)
        assertNull(seenAfterRun)

        // enterWith & disable
        als.enterWith("entered")
        assertEquals("entered", als.getStore())
        als.disable()
        assertNull(als.getStore())

        // asContextElement & runSuspending
        var seenInCoroutine: String? = null
        var seenViaElement: String? = null
        val ctxEl = als.asContextElement("el-store")
        val suspendBlock: suspend () -> Unit = {
            als.runSuspending("req-coro") {
                seenInCoroutine = als.getStoreSuspending()
            }
        }
        suspendBlock.startCoroutine(object : Continuation<Unit> {
            override val context: CoroutineContext = EmptyCoroutineContext
            override fun resumeWith(result: Result<Unit>) {
                result.getOrThrow()
            }
        })
        val elemBlock: suspend () -> Unit = {
            seenViaElement = als.getStoreSuspending()
        }
        elemBlock.startCoroutine(object : Continuation<Unit> {
            override val context: CoroutineContext = ctxEl
            override fun resumeWith(result: Result<Unit>) {
                result.getOrThrow()
            }
        })
        assertEquals("req-coro", seenInCoroutine)
        assertEquals("el-store", seenViaElement)
        als.disable()
        assertNull(als.getStore())
    }

    @Test
    fun asyncResourceAndHookTrackExecutionTriggerAndPromiseResolve() {
        val events = mutableListOf<String>()
        val hook = KNodeAsyncHooks.createHook(
            KNodeAsyncHookCallbacks(
                init = { id, type, trigger, _ -> events.add("init:$id:$type:$trigger") },
                before = { id -> events.add("before:$id") },
                after = { id -> events.add("after:$id") },
                destroy = { id -> events.add("destroy:$id") },
                promiseResolve = { id -> events.add("resolve:$id") }
            )
        )
        assertFalse(hook.isDisposed)
        hook.enable()

        try {
            val resource = AsyncResource("CustomJob")
            val expectedId = resource.asyncId()
            assertEquals(1L, resource.triggerAsyncId())
            var insideExecId = -1L
            var insideTriggerId = -1L
            var insideRes: Any? = null
            val bound = resource.bind {
                insideExecId = KNodeAsyncHooks.executionAsyncId()
                insideTriggerId = KNodeAsyncHooks.triggerAsyncId()
                insideRes = KNodeAsyncHooks.executionAsyncResource()
                42
            }
            assertEquals(42, bound())
            KNodeAsyncHooks.notifyPromiseResolve(expectedId)
            // emitDestroy is idempotent
            resource.emitDestroy()
            resource.emitDestroy()

            assertEquals(expectedId, insideExecId)
            assertEquals(1L, insideTriggerId)
            assertSame(resource, insideRes)
            assertTrue(events.contains("init:$expectedId:CustomJob:1"))
            assertTrue(events.contains("before:$expectedId"))
            assertTrue(events.contains("after:$expectedId"))
            assertTrue(events.contains("resolve:$expectedId"))
            assertEquals(1, events.count { it == "destroy:$expectedId" })

            hook.disable()
            val afterDisable = AsyncResource("AfterDisable")
            afterDisable.emitDestroy()
            assertFalse(events.any { it.contains("AfterDisable") })
        } finally {
            hook.dispose()
            assertTrue(hook.isDisposed)
        }

        KNodeModuleRegistry.registerProvider(KNodeAsyncHooksModuleProvider)
        assertSame(KNodeAsyncHooks, KNode.asyncHooks)
        assertSame(KNodeAsyncHooks, KNode.require(KNodeModuleId.ASYNC_HOOKS.specifier))
    }
}
