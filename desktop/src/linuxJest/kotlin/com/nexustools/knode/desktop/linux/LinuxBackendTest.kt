@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.linux

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("LinuxBackend")
val linuxBackendSuite = jestSuite("LinuxBackend") {
    describe("LinuxBackend") {
        it("posixBackendAndEpollEventLoopHookOperate") {
            LinuxDesktopRuntime.install()
            expect(LinuxDesktopRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.platform).toBe("linux")
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)
            expect(KNodeProcess.memoryUsage().rss).toBeGreaterThan(0L)

            KNodeProcess.env["KNODE_LINUX_TEST"] = "active"
            expect(KNodeProcess.env["KNODE_LINUX_TEST"]).toBe("active")
            KNodeProcess.env.remove("KNODE_LINUX_TEST")

            expect(PosixErrnoTranslator.translate(platform.posix.ENOENT)).toBe("ENOENT")
            expect {
                KNodeProcess.chdir("/definitely_missing_knode_dir_987654")
            }.toThrow(KNodeSystemException::class)

            expect(KNodeProcess.stdin is PosixFdReadable).toBe(true)
            expect(KNodeProcess.stdout is PosixFdWritable).toBe(true)
            expect(KNodeProcess.stderr is PosixFdWritable).toBe(true)
            expect(KNodeProcess.stdout.isWritable).toBe(true)
            var drainCount = 0
            val disp = KNodeProcess.stdout.onDrain { drainCount++ }
            KNodeProcess.stdout.flush()
            expect(drainCount).toBe(1)
            disp.dispose()

            val hook = LinuxEpollEventLoopHook()
            try {
                hook.wakeUp()
                expect(hook.pollOnce(timeoutMs = 500)).toBeGreaterThanOrEqual(1)
                hook.armTimer(5L)
                expect(hook.pollOnce(timeoutMs = 1000)).toBeGreaterThanOrEqual(1)

                val loop = KNodeEventLoop(hook = hook)
                var ran = false
                loop.withCurrent {
                    loop.setTimeout(5L) {
                        ran = true
                        loop.stop(0)
                    }
                }
                expect(loop.run()).toBe(0)
                expect(ran).toBe(true)
            } finally {
                hook.close()
            }
        }
    }
}
