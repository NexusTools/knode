package com.nexustools.knode.promise

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodePromiseTest {
    private fun <T> runSuspendWithLoop(loop: KNodeEventLoop, block: suspend () -> T): T {
        var outcome: Result<T>? = null
        block.startCoroutine(object : Continuation<T> {
            override val context: CoroutineContext = EmptyCoroutineContext
            override fun resumeWith(result: Result<T>) {
                outcome = result
            }
        })
        loop.run()
        return outcome?.getOrThrow()
            ?: error("Coroutine did not complete during event loop run")
    }

    @Test
    fun promiseOrderingFollowsPromisesAPlus() {
        val loop = KNodeEventLoop()
        val trace = mutableListOf<String>()
        loop.withCurrent {
            val resolvers = KNodePromise.withResolvers<Int>(loop)
            resolvers.promise
                .then { value ->
                    trace.add("then1:$value")
                    value + 1
                }
                .then { value ->
                    trace.add("then2:$value")
                    value * 10
                }
            resolvers.resolve(4)
            trace.add("sync-after-resolve")
        }
        loop.run()
        assertEquals(listOf("sync-after-resolve", "then1:4", "then2:5"), trace)
    }

    @Test
    fun catchComposeAndFinallyDoPreserveAndTransformErrors() {
        val loop = KNodeEventLoop()
        val trace = mutableListOf<String>()
        var recoveredValue: String? = null
        var preservedError: Throwable? = null

        loop.withCurrent {
            KNodePromise.reject<String>(IllegalStateException("boom"), loop)
                .then { "unreachable" }
                .catchCompose { err ->
                    trace.add("caught:${err.message}")
                    KNodePromise.resolve("ok", loop)
                }
                .finallyDo {
                    trace.add("finally-ok")
                }
                .then { value ->
                    recoveredValue = value
                }

            KNodePromise.reject<Int>(KNodeException("primary"), loop)
                .finallyDo {
                    trace.add("finally-err")
                }
                .catchError { err ->
                    preservedError = err
                    -1
                }
        }
        loop.run()

        assertEquals("ok", recoveredValue)
        assertEquals("primary", preservedError?.message)
        assertTrue(trace.contains("caught:boom"))
        assertTrue(trace.contains("finally-ok"))
        assertTrue(trace.contains("finally-err"))
    }

    @Test
    fun allAllSettledRaceAndAnyBehaveAccordingToSpec() {
        val loop = KNodeEventLoop()
        var allResult: List<Int>? = null
        var allFailure: Throwable? = null
        var settledResult: List<KNodeSettledResult<Int>>? = null
        var raceWinner: String? = null
        var anyWinner: String? = null
        var anyAllFailed: Throwable? = null

        loop.withCurrent {
            val p1 = KNodePromise.withResolvers<Int>(loop)
            val p2 = KNodePromise.withResolvers<Int>(loop)
            KNodePromise.all(listOf(p1.promise, p2.promise), loop).then { allResult = it }
            p2.resolve(20)
            p1.resolve(10)

            KNodePromise.all(
                listOf(KNodePromise.resolve(1, loop), KNodePromise.reject(KNodeException("fail-all"), loop)),
                loop
            ).catchError { err ->
                allFailure = err
                emptyList()
            }

            KNodePromise.allSettled(
                listOf(KNodePromise.resolve(7, loop), KNodePromise.reject(KNodeException("bad"), loop)),
                loop
            ).then { settledResult = it }

            val slow = KNodePromise.withResolvers<String>(loop)
            val fast = KNodePromise.withResolvers<String>(loop)
            KNodePromise.race(listOf(slow.promise, fast.promise), loop).then { raceWinner = it }
            fast.resolve("fast")
            slow.resolve("slow")

            KNodePromise.any(
                listOf(
                    KNodePromise.reject(KNodeException("err1"), loop),
                    KNodePromise.resolve("any-ok", loop)
                ),
                loop
            ).then { anyWinner = it }

            KNodePromise.any(
                listOf<KNodePromise<String>>(
                    KNodePromise.reject(KNodeException("e1"), loop),
                    KNodePromise.reject(KNodeException("e2"), loop)
                ),
                loop
            ).catchError { err ->
                anyAllFailed = err
                "fallback"
            }
        }
        loop.run()

        assertEquals(listOf(10, 20), allResult)
        assertEquals("fail-all", allFailure?.message)
        val settled = settledResult!!
        assertEquals(2, settled.size)
        assertIs<KNodeSettledFulfilled<Int>>(settled[0])
        assertEquals(7, (settled[0] as KNodeSettledFulfilled<Int>).value)
        assertIs<KNodeSettledRejected>(settled[1])
        assertEquals("bad", (settled[1] as KNodeSettledRejected).reason.message)
        assertEquals("fast", raceWinner)
        assertEquals("any-ok", anyWinner)
        assertIs<KNodeException>(anyAllFailed)
        assertEquals("ERR_AGGREGATE_ERROR", (anyAllFailed as KNodeException).code)
    }

    @Test
    fun awaitSuspendsAndResumesForFulfilledAndRejectedPromises() {
        val loop = KNodeEventLoop()
        val resolved = runSuspendWithLoop(loop) {
            val resolvers = KNodePromise.withResolvers<Int>(loop)
            loop.nextTick { resolvers.resolve(21) }
            val v = resolvers.promise.await()
            KNodePromise.resolve(v * 2, loop).await()
        }
        assertEquals(42, resolved)

        val errLoop = KNodeEventLoop()
        val ex = assertFailsWith<KNodeException> {
            runSuspendWithLoop(errLoop) {
                val resolvers = KNodePromise.withResolvers<Int>(errLoop)
                errLoop.nextTick { resolvers.reject(KNodeException("rejected-await")) }
                resolvers.promise.await()
            }
        }
        assertEquals("rejected-await", ex.message)
    }

    @Test
    fun unhandledRejectionAndRejectionHandledFireInOrder() {
        val loop = KNodeEventLoop()
        val unhandled = mutableListOf<String>()
        val handled = mutableListOf<KNodePromise<*>>()

        val uDisp = KNodePromise.addUnhandledRejectionListener { reason, _ ->
            unhandled.add(reason.message ?: "")
        }
        val hDisp = KNodePromise.addRejectionHandledListener { promise ->
            handled.add(promise)
        }

        try {
            var lateRejected: KNodePromise<Int>? = null
            loop.withCurrent {
                val p = KNodePromise.reject<Int>(KNodeException("unhandled-boom"), loop)
                lateRejected = p
                loop.setTimeout(0) {
                    p.catchError { 0 }
                }
            }
            loop.run()

            assertEquals(listOf("unhandled-boom"), unhandled)
            assertEquals(1, handled.size)
            assertSame<Any?>(lateRejected, handled[0])
        } finally {
            uDisp.dispose()
            hDisp.dispose()
        }
    }
}
