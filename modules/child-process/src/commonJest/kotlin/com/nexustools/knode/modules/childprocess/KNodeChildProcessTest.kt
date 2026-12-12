package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("KNodeChildProcess")
val knodeChildProcessSuite = jestSuite("KNodeChildProcess") {
    describe("KNodeChildProcess") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("spawnExecAndExecSyncOperateWithExitCodeAndStdout") {
            val backend = KNodeChildProcessModuleImpl.resolveBackend()
            if (KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS) == null && backend == null) {
                return@it
            }
            val cmdLine = "echo knode-cp-ok"
            val outSync = try {
                KNodeChildProcessModuleImpl.execSync(cmdLine, KNodeExecOptions(windowsHide = true))
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            expect(outSync.toString()).toContain("knode-cp-ok")

            val syncRes = if (backend!!.isWindows) {
                KNodeChildProcessModuleImpl.spawnSync(
                    "cmd.exe",
                    listOf("/d", "/s", "/c", "echo spawn-sync-123"),
                    KNodeSpawnOptions(windowsHide = true)
                )
            } else {
                KNodeChildProcessModuleImpl.spawnSync(
                    "/bin/sh",
                    listOf("-c", "echo spawn-sync-123"),
                    KNodeSpawnOptions()
                )
            }
            expect(syncRes.pid > 0 || KNodeProcess.platform == "android").toBe(true)
            expect(syncRes.status).toBe(0)
            expect(syncRes.stdout.toString()).toContain("spawn-sync-123")

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var asyncStdout = ""
            var spawnOut = ""
            var exitCode: Int? = null
            var failure: Throwable? = null
            try {
                loop.withCurrent {
                    KNodeChildProcessModuleImpl.exec("echo exec-async-456", KNodeExecOptions(windowsHide = true))
                        .then { res -> asyncStdout = res.stdout.toString() }
                        .catchError { failure = it }

                    val child = if (backend.isWindows) {
                        KNodeChildProcessModuleImpl.spawn(
                            "cmd.exe",
                            listOf("/d", "/s", "/c", "echo stream-out-789"),
                            KNodeSpawnOptions(windowsHide = true)
                        )
                    } else {
                        KNodeChildProcessModuleImpl.spawn(
                            "/bin/sh",
                            listOf("-c", "echo stream-out-789"),
                            KNodeSpawnOptions()
                        )
                    }
                    expect(child.stdout).toBeNotNull()
                    child.stdout?.onData { chunk -> spawnOut += chunk.toString() }
                    child.onClose { code, _ -> exitCode = code }
                    child.onError { failure = it }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            failure?.let { throw it }
            expect(asyncStdout).toContain("exec-async-456")
            expect(exitCode).toBe(0)
            expect(spawnOut).toContain("stream-out-789")

            KNodeModuleRegistry.registerProvider(KNodeChildProcessModuleProvider)
            expect(KNode.childProcess).toBe(KNodeChildProcessModuleImpl)
            expect(KNode.isModuleLoaded(KNodeModuleId.CHILD_PROCESS)).toBe(true)
        }
    }
}
