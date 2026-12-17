@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.delay

@JestSuite("AppleBackend")
val appleBackendSuite = jestSuite("AppleBackend") {
    describe("AppleBackend") {
        it("appleRuntimeProcessBackendAndSecureRandomOperate") {
            AppleRuntime.install()
            expect(AppleRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.platform == "darwin" || KNodeProcess.platform == "ios").toBe(true)
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)
            expect(KNodeProcess.memoryUsage().rss).toBeGreaterThan(0L)

            val randomA = AppleSecureRandom.nextBytes(32)
            val randomB = AppleSecureRandom.nextBytes(32)
            expect(randomA.size).toBe(32)
            expect(randomA.contentEquals(randomB)).toBe(false)

            expect(KNodeProcess.stdin is AppleFdReadable).toBe(true)
            expect(KNodeProcess.stdout is AppleFdWritable).toBe(true)
            expect(KNodeProcess.stderr is AppleFdWritable).toBe(true)
            expect(KNodeProcess.stdout.isWritable).toBe(true)
            var drainCount = 0
            val disp = KNodeProcess.stdout.onDrain { drainCount++ }
            KNodeProcess.stdout.flush()
            expect(drainCount).toBe(1)
            disp.dispose()
        }

        it("appleEventLoopHookHandlesTimersAndWakeups") {
            val hook = AppleEventLoopHook()
            try {
                val loop = KNodeEventLoop(hook = hook)
                var fired = false
                loop.withCurrent {
                    loop.setTimeout(5L) {
                        fired = true
                        loop.stop(0)
                    }
                }
                expect(loop.run()).toBe(0)
                expect(fired).toBe(true)
            } finally {
                hook.close()
            }
        }

        it("appleEventLoopHookWakeUpIncrementsWakeCountExactlyOnce") {
            val hook = AppleEventLoopHook()
            try {
                expect(hook.wakeCount).toBe(0L)
                hook.wakeUp()
                expect(hook.wakeCount).toBe(1L)
                hook.wakeUp()
                hook.wakeUp()
                expect(hook.wakeCount).toBe(3L)
                delay(50L)
                expect(hook.wakeCount).toBe(3L)
            } finally {
                hook.close()
            }
        }
    }
}
