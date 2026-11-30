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
import kotlin.test.assertFalse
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

    @Test
    fun constructorExecutorCycleEmptyCombinatorsAndSyncThrowAreHandled() {
        val loop = KNodeEventLoop()
        var execVal: Int? = null
        var execThrowErr: Throwable? = null
        var cycleErr: Throwable? = null
        var emptyAll: List<Int>? = null
        var emptySettled: List<KNodeSettledResult<Int>>? = null
        var emptyAnyErr: Throwable? = null
        var raceRejected: Throwable? = null
        var finallyThrowErr: Throwable? = null

        loop.withCurrent {
            KNodePromise<Int>(loop) { resolve, _ -> resolve(99) }.then { execVal = it }
            KNodePromise<Int>(loop) { _, _ -> throw IllegalStateException("exec-threw") }
                .catchError { err -> execThrowErr = err; -1 }

            val resolvers = KNodePromise.withResolvers<Any?>(loop)
            resolvers.promise.catchError { err -> cycleErr = err; null }
            resolvers.resolve(resolvers.promise)

            KNodePromise.all(emptyList<KNodePromise<Int>>(), loop).then { emptyAll = it }
            KNodePromise.allSettled(emptyList<KNodePromise<Int>>(), loop).then { emptySettled = it }
            KNodePromise.any(emptyList<KNodePromise<Int>>(), loop).catchError { err -> emptyAnyErr = err; 0 }

            val loseSlow = KNodePromise.withResolvers<Int>(loop)
            val failFast = KNodePromise.withResolvers<Int>(loop)
            KNodePromise.race(listOf(loseSlow.promise, failFast.promise), loop)
                .catchError { err -> raceRejected = err; 0 }
            failFast.reject(KNodeException("race-fail"))
            loseSlow.resolve(1)

            KNodePromise.resolve(1, loop)
                .finallyDo { throw KNodeException("finally-boom") }
                .catchError { err -> finallyThrowErr = err; 0 }
        }
        loop.run()

        assertEquals(99, execVal)
        assertEquals("exec-threw", execThrowErr?.message)
        assertEquals("ERR_PROMISE_CYCLE", (cycleErr as? KNodeException)?.code)
        assertEquals(emptyList(), emptyAll)
        assertEquals(emptyList(), emptySettled)
        assertEquals("ERR_AGGREGATE_ERROR", (emptyAnyErr as? KNodeException)?.code)
        assertEquals("race-fail", raceRejected?.message)
        assertEquals("finally-boom", finallyThrowErr?.message)

        val fastLoop = KNodeEventLoop()
        val fastVal = runSuspendWithLoop(fastLoop) {
            KNodePromise.resolve("fast", fastLoop).await()
        }
        assertEquals("fast", fastVal)
        val rejPromise = KNodePromise.reject<Int>(KNodeException("sync-rej"), fastLoop)
        assertFalse(rejPromise.isRejectionHandled)
        assertFailsWith<KNodeException> {
            runSuspendWithLoop(fastLoop) { rejPromise.await() }
        }
        assertTrue(rejPromise.isRejectionHandled)
    }

    @Test
    fun passThroughHandlersThrowsInCallbacksIdempotentSettleAndLateThenAreHandled() {
        val loop = KNodeEventLoop()
        var catchPassThrough: Int? = null
        var catchComposePassThrough: Int? = null
        var composeOnFulfilledErr: Throwable? = null
        var composeOnRejectedErr: Throwable? = null
        var thenOnRejectedErr: Throwable? = null
        var cycleAdoptErr: Throwable? = null
        var doubleSettleVal: Int? = null
        var anyFirstWin: String? = null
        var allMultiRejectErr: Throwable? = null
        val handledLate = mutableListOf<KNodePromise<*>>()

        val uDisp = KNodePromise.addUnhandledRejectionListener { _, _ -> }
        val hDisp = KNodePromise.addRejectionHandledListener { handledLate.add(it) }

        try {
            lateinit var lateRej: KNodePromise<Int>
            loop.withCurrent {
                // catchError & catchCompose pass through on fulfilled promises (onFulfilled == null)
                KNodePromise.resolve(11, loop).catchError { -1 }.then { catchPassThrough = it }
                KNodePromise.resolve(22, loop).catchCompose { KNodePromise.resolve(-1, loop) }
                    .then { catchComposePassThrough = it }

                // Exceptions thrown inside thenCompose handlers
                KNodePromise.resolve(1, loop)
                    .thenCompose<Int> { throw IllegalStateException("compose-fulfilled-boom") }
                    .catchError { composeOnFulfilledErr = it; 0 }
                KNodePromise.reject<Int>(IllegalStateException("orig"), loop)
                    .thenCompose<Int>(
                        onFulfilled = null,
                        onRejected = { throw IllegalArgumentException("compose-rejected-boom") }
                    )
                    .catchError { composeOnRejectedErr = it; 0 }

                // Exception thrown inside then(onRejected)
                KNodePromise.reject<Int>(IllegalStateException("orig2"), loop)
                    .then<Int>(onFulfilled = null, onRejected = { throw IllegalStateException("then-rej-boom") })
                    .catchError { thenOnRejectedErr = it; 0 }

                // Cycle via thenCompose returning self
                lateinit var selfPromise: KNodePromise<Int>
                selfPromise = KNodePromise.resolve(1, loop).thenCompose { selfPromise }
                selfPromise.catchError { cycleAdoptErr = it; 0 }

                // Double resolve / reject idempotency
                val r = KNodePromise.withResolvers<Int>(loop)
                r.resolve(77)
                r.resolve(88)
                r.reject(IllegalStateException("ignored"))
                r.promise.then { doubleSettleVal = it }

                // Multiple fulfillments in any() & multiple rejections in all()
                val a1 = KNodePromise.withResolvers<String>(loop)
                val a2 = KNodePromise.withResolvers<String>(loop)
                KNodePromise.any(listOf(a1.promise, a2.promise), loop).then { anyFirstWin = it }
                a2.resolve("second-first")
                a1.resolve("first-second")

                KNodePromise.all(
                    listOf(
                        KNodePromise.reject<Int>(KNodeException("first-fail"), loop),
                        KNodePromise.reject<Int>(KNodeException("second-fail"), loop)
                    ),
                    loop
                ).catchError { allMultiRejectErr = it; emptyList() }

                // Late .then() after unhandled rejection fires rejectionHandled
                lateRej = KNodePromise.reject(KNodeException("late-handled"), loop)
                loop.setTimeout(0L) {
                    lateRej.then(onFulfilled = { it }, onRejected = { -1 })
                }
            }
            loop.run()

            assertEquals(11, catchPassThrough)
            assertEquals(22, catchComposePassThrough)
            assertEquals("compose-fulfilled-boom", composeOnFulfilledErr?.message)
            assertEquals("compose-rejected-boom", composeOnRejectedErr?.message)
            assertEquals("then-rej-boom", thenOnRejectedErr?.message)
            assertEquals("ERR_PROMISE_CYCLE", (cycleAdoptErr as? KNodeException)?.code)
            assertEquals(77, doubleSettleVal)
            assertEquals("second-first", anyFirstWin)
            assertEquals("first-fail", allMultiRejectErr?.message)
            assertEquals(1, handledLate.size)
            assertSame<Any?>(lateRej, handledLate.single())
        } finally {
            uDisp.dispose()
            uDisp.dispose() // idempotent dispose
            hDisp.dispose()
            hDisp.dispose()
        }
    }
}
