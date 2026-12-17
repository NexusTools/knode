@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.system.io

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

@JestSuite("KNodeIoDispatcherAndLoopDriver")
val knodeIoDispatcherAndLoopDriverSuite = jestSuite("KNodeIoDispatcherAndLoopDriver") {
    describe("KNodeIoDispatcherAndLoopDriver") {
        it("ioDispatcherExecutesWorkAndDrivesEventLoop") {
            val driver = KNodeSystemEventLoopDriver()
            var wakeups = 0
            val reg = driver.addWakeUpListener { wakeups++ }
            val loop = KNodeEventLoop(hook = driver)
            val dispatcher = KNodeIoDispatcher(maxWorkers = 4)

            var resolvedValue = ""
            loop.withCurrent {
                dispatcher.submit(loop) {
                    "io-result-ok"
                }.then(onFulfilled = { value ->
                    resolvedValue = value
                    loop.stop(0)
                })
            }

            val exitCode = loop.run()
            expect(exitCode).toBe(0)
            expect(resolvedValue).toBe("io-result-ok")
            expect(wakeups).toBeGreaterThan(0)
            expect(dispatcher.completedTasks).toBeGreaterThanOrEqual(1L)

            reg.dispose()
            dispatcher.close()
        }

        it("ioDispatcherRejectsInvalidWorkersHandlesFailuresAndTracksClosedState") {
            expect { KNodeIoDispatcher(maxWorkers = 0) }.toThrow(KNodeException::class)
            expect { KNodeIoDispatcher(maxWorkers = -2) }.toThrow(KNodeException::class)

            val driver = KNodeSystemEventLoopDriver()
            expect(driver.currentTimeMillis()).toBeGreaterThan(0L)
            expect(driver.monotonicNanos()).toBeGreaterThanOrEqual(0L)
            val reg = driver.addWakeUpListener {}
            driver.wakeUp()
            expect(driver.wakeCount).toBeGreaterThanOrEqual(1L)
            reg.dispose()
            reg.dispose()
            expect(reg.isDisposed).toBe(true)

            val loop = KNodeEventLoop(hook = driver)
            val dispatcher = KNodeIoDispatcher(maxWorkers = 2)
            expect(dispatcher.isClosed).toBe(false)
            expect(KNodeIoDispatcher.shared).toBe(KNodeIoDispatcher.shared)

            var submitErr: Throwable? = null
            var execSuccessErr: Throwable? = IllegalStateException("sentinel")
            var execFailErr: Throwable? = null
            var remaining = 3

            fun completeOne() {
                remaining--
                if (remaining == 0) {
                    loop.stop(0)
                }
            }

            loop.withCurrent {
                dispatcher.submit<String>(loop) {
                    throw IllegalStateException("io-boom")
                }.catchError { err ->
                    submitErr = err
                    completeOne()
                    "recovered"
                }

                dispatcher.execute(
                    eventLoop = loop,
                    work = { },
                    onComplete = { err ->
                        execSuccessErr = err
                        completeOne()
                    }
                )

                dispatcher.execute(
                    eventLoop = loop,
                    work = { throw IllegalArgumentException("exec-fail") },
                    onComplete = { err ->
                        execFailErr = err
                        completeOne()
                    }
                )
            }

            loop.run()
            expect(submitErr?.message).toBe("io-boom")
            expect(execSuccessErr).toBeNull()
            expect(execFailErr?.message).toBe("exec-fail")

            dispatcher.close()
            dispatcher.close() // idempotent
            expect(dispatcher.isClosed).toBe(true)
            expect { dispatcher.submit(loop) { 1 } }.toThrow(KNodeException::class)
            expect { dispatcher.execute(loop, {}, {}) }.toThrow(KNodeException::class)

            // Default dispatcher constructor + suspend run() + driver awaitWakeUp
            val defaultDisp = KNodeIoDispatcher()
            expect(defaultDisp.maxWorkers).toBe(KNodeIoDispatcher.DEFAULT_MAX_WORKERS)
            val runOutcome = AtomicInt(0)
            val suspRun: suspend () -> Int = { defaultDisp.run { 42 } }
            suspRun.startCoroutine(object : Continuation<Int> {
                override val context = EmptyCoroutineContext
                override fun resumeWith(result: Result<Int>) { runOutcome.store(result.getOrThrow()) }
            })
            val suspDriver = KNodeSystemEventLoopDriver()
            expect(suspDriver.awaitWakeUp(0L)).toBe(false)
            suspDriver.wakeUp()
            var woken = false
            val suspAwait: suspend () -> Boolean = { suspDriver.awaitWakeUp() }
            suspAwait.startCoroutine(object : Continuation<Boolean> {
                override val context = EmptyCoroutineContext
                override fun resumeWith(result: Result<Boolean>) { woken = result.getOrThrow() }
            })
            expect(woken).toBe(true)
            val timedOut = AtomicBoolean(true)
            val timeoutDone = AtomicBoolean(false)
            val suspTimeout: suspend () -> Boolean = { suspDriver.awaitWakeUp(5L) }
            suspTimeout.startCoroutine(object : Continuation<Boolean> {
                override val context = EmptyCoroutineContext
                override fun resumeWith(result: Result<Boolean>) {
                    timedOut.store(result.getOrThrow())
                    timeoutDone.store(true)
                }
            })
            val waitLoop = KNodeEventLoop()
            waitLoop.runUntil(timeoutMs = 2_000L) { runOutcome.load() == 42 && timeoutDone.load() }
            expect(runOutcome.load()).toBe(42)
            expect(timedOut.load()).toBe(false)
            defaultDisp.close()
        }
    }
}
