package com.nexustools.knode.promise

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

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

@JestSuite("KNodePromise")
val knodePromiseSuite = jestSuite("KNodePromise") {
    describe("KNodePromise") {
        it("promiseOrderingFollowsPromisesAPlus") {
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
            expect(trace).toEqual(listOf("sync-after-resolve", "then1:4", "then2:5"))
        }

        it("catchComposeAndFinallyDoPreserveAndTransformErrors") {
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

            expect(recoveredValue).toBe("ok")
            expect(preservedError?.message).toBe("primary")
            expect(trace).toContain("caught:boom")
            expect(trace).toContain("finally-ok")
            expect(trace).toContain("finally-err")
        }

        it("allAllSettledRaceAndAnyBehaveAccordingToSpec") {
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

            expect(allResult).toEqual(listOf(10, 20))
            expect(allFailure?.message).toBe("fail-all")
            val settled = settledResult!!
            expect(settled.size).toBe(2)
            expect(settled[0]).toBeInstanceOf(KNodeSettledFulfilled::class)
            expect((settled[0] as KNodeSettledFulfilled<Int>).value).toBe(7)
            expect(settled[1]).toBeInstanceOf(KNodeSettledRejected::class)
            expect((settled[1] as KNodeSettledRejected).reason.message).toBe("bad")
            expect(raceWinner).toBe("fast")
            expect(anyWinner).toBe("any-ok")
            expect(anyAllFailed).toBeInstanceOf(KNodeException::class)
            expect((anyAllFailed as KNodeException).code).toBe("ERR_AGGREGATE_ERROR")
        }

        it("awaitSuspendsAndResumesForFulfilledAndRejectedPromises") {
            val loop = KNodeEventLoop()
            val resolved = runSuspendWithLoop(loop) {
                val resolvers = KNodePromise.withResolvers<Int>(loop)
                loop.nextTick { resolvers.resolve(21) }
                val v = resolvers.promise.await()
                KNodePromise.resolve(v * 2, loop).await()
            }
            expect(resolved).toBe(42)

            val errLoop = KNodeEventLoop()
            var ex: KNodeException? = null
            try {
                runSuspendWithLoop(errLoop) {
                    val resolvers = KNodePromise.withResolvers<Int>(errLoop)
                    errLoop.nextTick { resolvers.reject(KNodeException("rejected-await")) }
                    resolvers.promise.await()
                }
            } catch (err: KNodeException) {
                ex = err
            }
            expect(ex).toBeNotNull()
            expect(ex!!.message).toBe("rejected-await")
        }

        it("unhandledRejectionAndRejectionHandledFireInOrder") {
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

                expect(unhandled).toEqual(listOf("unhandled-boom"))
                expect(handled.size).toBe(1)
                expect(handled[0] === lateRejected).toBe(true)
            } finally {
                uDisp.dispose()
                hDisp.dispose()
            }
        }

        it("constructorExecutorCycleEmptyCombinatorsAndSyncThrowAreHandled") {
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

            expect(execVal).toBe(99)
            expect(execThrowErr?.message).toBe("exec-threw")
            expect((cycleErr as? KNodeException)?.code).toBe("ERR_PROMISE_CYCLE")
            expect(emptyAll).toEqual(emptyList<Int>())
            expect(emptySettled).toEqual(emptyList<KNodeSettledResult<Int>>())
            expect((emptyAnyErr as? KNodeException)?.code).toBe("ERR_AGGREGATE_ERROR")
            expect(raceRejected?.message).toBe("race-fail")
            expect(finallyThrowErr?.message).toBe("finally-boom")

            val fastLoop = KNodeEventLoop()
            val fastVal = runSuspendWithLoop(fastLoop) {
                KNodePromise.resolve("fast", fastLoop).await()
            }
            expect(fastVal).toBe("fast")
            val rejPromise = KNodePromise.reject<Int>(KNodeException("sync-rej"), fastLoop)
            expect(rejPromise.isRejectionHandled).toBe(false)
            expect {
                runSuspendWithLoop(fastLoop) { rejPromise.await() }
            }.toThrow(KNodeException::class)
            expect(rejPromise.isRejectionHandled).toBe(true)
        }

        it("passThroughHandlersThrowsInCallbacksIdempotentSettleAndLateThenAreHandled") {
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

                expect(catchPassThrough).toBe(11)
                expect(catchComposePassThrough).toBe(22)
                expect(composeOnFulfilledErr?.message).toBe("compose-fulfilled-boom")
                expect(composeOnRejectedErr?.message).toBe("compose-rejected-boom")
                expect(thenOnRejectedErr?.message).toBe("then-rej-boom")
                expect((cycleAdoptErr as? KNodeException)?.code).toBe("ERR_PROMISE_CYCLE")
                expect(doubleSettleVal).toBe(77)
                expect(anyFirstWin).toBe("second-first")
                expect(allMultiRejectErr?.message).toBe("first-fail")
                expect(handledLate.size).toBe(1)
                expect(handledLate.single() === lateRej).toBe(true)
            } finally {
                uDisp.dispose()
                uDisp.dispose() // idempotent dispose
                hDisp.dispose()
                hDisp.dispose()
            }
        }

        it("lockFreeStateTransitionsPendingReactionOrderAndCombinatorRacesWork") {
            val loop = KNodeEventLoop()
            val reactionOrder = mutableListOf<String>()
            var allAfterRejectErr: Throwable? = null
            var anyAfterSuccessVal: String? = null
            lateinit var preHandledRej: KNodePromise<Int>

            loop.withCurrent {
                val pending = KNodePromise.withResolvers<Int>(loop)
                expect(pending.promise.state).toBe(com.nexustools.knode.promise.KNodePromiseState.PENDING)
                expect(pending.promise.isRejectionHandled).toBe(false)

                pending.promise.then { reactionOrder.add("r1:$it") }
                expect(pending.promise.isRejectionHandled).toBe(true)
                pending.promise.then { reactionOrder.add("r2:$it") }
                pending.promise.then { reactionOrder.add("r3:$it") }
                pending.resolve(5)
                expect(pending.promise.state).toBe(com.nexustools.knode.promise.KNodePromiseState.FULFILLED)
                expect(pending.promise.isRejectionHandled).toBe(true)

                val fulfilledUnobserved = KNodePromise.resolve(10, loop)
                expect(fulfilledUnobserved.isRejectionHandled).toBe(false)
                fulfilledUnobserved.then { it + 1 }
                expect(fulfilledUnobserved.isRejectionHandled).toBe(true)
                // Attaching a second reaction to already-observed fulfilled promise
                fulfilledUnobserved.then { it + 2 }

                // all() where second fulfillment happens after earlier rejection settled the combinator
                val allRes = KNodePromise.withResolvers<Int>(loop)
                KNodePromise.all(
                    listOf(KNodePromise.reject(KNodeException("early-fail"), loop), allRes.promise),
                    loop
                ).catchError { err ->
                    allAfterRejectErr = err
                    emptyList()
                }
                allRes.resolve(99)

                // any() where second rejection happens after earlier fulfillment settled the combinator
                val anyLaterRej = KNodePromise.withResolvers<String>(loop)
                KNodePromise.any(
                    listOf(KNodePromise.resolve("early-win", loop), anyLaterRej.promise),
                    loop
                ).then { anyAfterSuccessVal = it }
                anyLaterRej.reject(KNodeException("ignored-late-rej"))

                // Repeated await on already-handled rejected promise
                preHandledRej = KNodePromise.reject(KNodeException("already-handled"), loop)
                preHandledRej.catchError { 0 }
                expect(preHandledRej.isRejectionHandled).toBe(true)
            }

            loop.run()

            expect(reactionOrder).toEqual(listOf("r1:5", "r2:5", "r3:5"))
            expect(allAfterRejectErr?.message).toBe("early-fail")
            expect(anyAfterSuccessVal).toBe("early-win")

            val awaitLoop = KNodeEventLoop()
            val repeatedFulfilled = KNodePromise.resolve("ok", awaitLoop)
            expect(runSuspendWithLoop(awaitLoop) { repeatedFulfilled.await() }).toBe("ok")
            expect(runSuspendWithLoop(awaitLoop) { repeatedFulfilled.await() }).toBe("ok")

            var caughtPreHandled: Throwable? = null
            try {
                runSuspendWithLoop(awaitLoop) { preHandledRej.await() }
            } catch (err: Throwable) {
                caughtPreHandled = err
            }
            expect(caughtPreHandled?.message).toBe("already-handled")
        }

        it("coversDefaultEventLoopFactoriesAsyncAwaitCancelPassThroughAndOutsideLoopDispatch") {
            val prevLoop = KNodeEventLoop.currentOrNull()
            KNodeEventLoop.setCurrent(null)
            try {
                // Default eventLoop = null outside an active loop triggers KNodeEventLoop.default.dispatchCallback
                val standaloneUnhandled = CompletableDeferred<Throwable>()
                val uDisp = KNodePromise.addUnhandledRejectionListener { err, _ ->
                    standaloneUnhandled.complete(err)
                }
                val standaloneRej = KNodePromise.reject<Int>(KNodeException("standalone-unhandled"))
                val standaloneVal = KNodePromise.resolve(123).then { it + 1 }.await()
                expect(standaloneVal).toBe(124)

                // Wait for double dispatchCallback hop to deliver unhandled rejection, then handle it cleanly
                val observedErr = withTimeout(2_000L) { standaloneUnhandled.await() }
                expect(observedErr.message).toBe("standalone-unhandled")
                uDisp.dispose()
                expect(uDisp.isDisposed).toBe(true)

                val handledFlag = CompletableDeferred<Boolean>()
                val hDisp = KNodePromise.addRejectionHandledListener { p ->
                    if (p === standaloneRej) handledFlag.complete(true)
                }
                expect(standaloneRej.catchError { -9 }.await()).toBe(-9)
                expect(withTimeout(2_000L) { handledFlag.await() }).toBe(true)
                hDisp.dispose()
                expect(hDisp.isDisposed).toBe(true)

                // KNodePromise { ... } default ctor & all/allSettled/race/any without explicit eventLoop
                val direct = KNodePromise<Int> { resolve, _ -> resolve(7) }
                expect(direct.await()).toBe(7)
                val res = KNodePromise.withResolvers<Int>()
                res.resolve(8)
                expect(KNodePromise.all(listOf(direct, res.promise)).await()).toEqual(listOf(7, 8))
                val settled = KNodePromise.allSettled(
                    listOf(KNodePromise.resolve("ok"), KNodePromise.reject<String>(KNodeException("bad")))
                ).await()
                expect(settled[0].status).toBe("fulfilled")
                expect(settled[1].status).toBe("rejected")
                expect(KNodePromise.race(listOf(direct, res.promise)).await()).toBe(7)
                expect(KNodePromise.any(listOf(direct, res.promise)).await()).toBe(7)

                // KNodePromise.async success and failure with default eventLoop
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val asyncOk = KNodePromise.async(scope) {
                    delay(2L)
                    "async-done"
                }
                expect(asyncOk.await()).toBe("async-done")
                val asyncFail = KNodePromise.async<String>(scope) {
                    throw KNodeException("async-boom")
                }
                expect(asyncFail.catchError { it.message ?: "" }.await()).toBe("async-boom")
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }

            // Cancelled awaiter + then/thenCompose pass-through rejection/cast failure
            val loop = KNodeEventLoop()
            val pending = KNodePromise.withResolvers<Int>(loop)
            coroutineScope {
                val job = launch(Dispatchers.Default) {
                    pending.promise.await()
                }
                delay(10L)
                job.cancel()
                job.join()
            }
            pending.resolve(55)
            loop.run()

            var rethrowCompose: Throwable? = null
            var passThenVal: Int? = null
            var passComposeVal: Int? = null
            loop.withCurrent {
                KNodePromise.reject<Int>(KNodeException("pass-rej"), loop)
                    .thenCompose<Int>(onFulfilled = null, onRejected = null)
                    .catchError { rethrowCompose = it; 0 }

                KNodePromise.resolve(10, loop)
                    .then<Int>(onFulfilled = null, onRejected = null)
                    .then { passThenVal = it }

                KNodePromise.resolve(20, loop)
                    .thenCompose<Int>(onFulfilled = null, onRejected = null)
                    .then { passComposeVal = it }
            }
            loop.run()
            expect(rethrowCompose?.message).toBe("pass-rej")
            expect(passThenVal).toBe(10)
            expect(passComposeVal).toBe(20)
        }
    }
}
