package com.nexustools.knode.system.io

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.system.loop.KNodeSystemEventLoopDriver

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

            loop.withCurrent {
                dispatcher.submit<String>(loop) {
                    throw IllegalStateException("io-boom")
                }.catchError { err ->
                    submitErr = err
                    "recovered"
                }

                dispatcher.execute(
                    eventLoop = loop,
                    work = { },
                    onComplete = { err -> execSuccessErr = err }
                )

                dispatcher.execute(
                    eventLoop = loop,
                    work = { throw IllegalArgumentException("exec-fail") },
                    onComplete = { err ->
                        execFailErr = err
                        loop.stop(0)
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
        }
    }
}
