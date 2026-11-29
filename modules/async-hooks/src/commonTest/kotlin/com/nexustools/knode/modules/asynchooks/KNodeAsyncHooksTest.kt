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
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeAsyncHooksTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun asyncLocalStoragePropagatesAcrossSyncLoopAndCoroutines() {
        val als = AsyncLocalStorage<String>()
        val loop = KNodeEventLoop()
        KNodeAsyncHooks.installLoopContextPropagation(loop)

        var seenInRun: String? = null
        var seenInExit: String? = "non-null"
        var seenInTimer: String? = null
        var seenAfterRun: String? = "non-null"

        als.run("req-42") {
            seenInRun = als.getStore()
            als.exit {
                seenInExit = als.getStore()
            }
            KNodeAsyncHooks.setTimeout(0L, loop) {
                seenInTimer = als.getStore()
            }
        }
        seenAfterRun = als.getStore()
        loop.run()

        assertEquals("req-42", seenInRun)
        assertNull(seenInExit)
        assertEquals("req-42", seenInTimer)
        assertNull(seenAfterRun)

        var seenInCoroutine: String? = null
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
        assertEquals("req-coro", seenInCoroutine)
        assertNull(als.getStore())
    }

    @Test
    fun asyncResourceAndHookTrackExecutionAndTriggerIds() {
        val events = mutableListOf<String>()
        val hook = KNodeAsyncHooks.createHook(
            KNodeAsyncHookCallbacks(
                init = { id, type, trigger, _ -> events.add("init:$id:$type:$trigger") },
                before = { id -> events.add("before:$id") },
                after = { id -> events.add("after:$id") },
                destroy = { id -> events.add("destroy:$id") }
            )
        ).enable()

        try {
            val resource = AsyncResource("CustomJob")
            val expectedId = resource.asyncId()
            var insideExecId = -1L
            var insideTriggerId = -1L
            resource.runInAsyncScope {
                insideExecId = KNodeAsyncHooks.executionAsyncId()
                insideTriggerId = KNodeAsyncHooks.triggerAsyncId()
            }
            resource.emitDestroy()

            assertEquals(expectedId, insideExecId)
            assertEquals(1L, insideTriggerId)
            assertTrue(events.contains("init:$expectedId:CustomJob:1"))
            assertTrue(events.contains("before:$expectedId"))
            assertTrue(events.contains("after:$expectedId"))
            assertTrue(events.contains("destroy:$expectedId"))
        } finally {
            hook.dispose()
        }

        KNodeModuleRegistry.registerProvider(KNodeAsyncHooksModuleProvider)
        assertSame(KNodeAsyncHooks, KNode.asyncHooks)
        assertSame(KNodeAsyncHooks, KNode.require(KNodeModuleId.ASYNC_HOOKS.specifier))
    }
}
