package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("ChildProcessConformance")
val childProcessConformanceSpec = jestSuite("ChildProcessConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:child_process edge cases mirrored from test-child-process-*.js") {
        it("runs execSync, spawnSync, async exec, and spawn streams or fails fast in sandboxed targets") {
            val cp = KNode.childProcess
            expect(KNode.require(KNodeModuleId.CHILD_PROCESS.specifier)).toBe(cp)

            if (ConformancePlatformSupport.isBrowserSandbox || ConformancePlatformSupport.isIosSandbox) {
                expect {
                    cp.execSync("echo blocked")
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val syncOut = cp.execSync("echo cp-sync-ok", KNodeExecOptions(windowsHide = true))
            expect(syncOut.toString()).toContain("cp-sync-ok")

            val isWin = KNodeProcess.platform == "win32" ||
                (ConformancePlatformSupport.isAndroidHost &&
                    KNodeProcess.env["OS"]?.contains("Windows", ignoreCase = true) == true)
            val shellCmd = if (isWin) "cmd.exe" else "/bin/sh"
            val shellArgs = if (isWin) listOf("/d", "/s", "/c", "echo spawn-sync-val") else listOf("-c", "echo spawn-sync-val")

            val spawnRes = cp.spawnSync(shellCmd, shellArgs, KNodeSpawnOptions(windowsHide = true))
            expect(spawnRes.status).toBe(0)
            expect(spawnRes.stdout.toString()).toContain("spawn-sync-val")

            val execRes = ConformanceLoopHelper.awaitPromise {
                cp.exec("echo cp-async-exec", KNodeExecOptions(windowsHide = true))
            }
            expect(execRes.stdout.toString()).toContain("cp-async-exec")

            var streamOut = ""
            var closeCode: Int? = null
            ConformanceLoopHelper.runCallbacks { _, finish ->
                val args = if (isWin) listOf("/d", "/s", "/c", "echo cp-stream-line") else listOf("-c", "echo cp-stream-line")
                val child = cp.spawn(shellCmd, args, KNodeSpawnOptions(windowsHide = true))
                child.stdout?.onData { chunk -> streamOut += chunk.toString() }
                child.onClose { code, _ ->
                    closeCode = code
                    finish(null)
                }
                child.onError { err -> finish(err) }
            }
            expect(closeCode).toBe(0)
            expect(streamOut).toContain("cp-stream-line")
        }
    }
}
