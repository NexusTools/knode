package com.nexustools.knode.modules.fs

import com.nexustools.knode.apple.AppleRuntime
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("AppleFsWatch")
val appleFsWatchSuite = jestSuite("AppleFsWatch") {
    describe("AppleFsWatch") {
        it("recursiveFsWatchAndNanosleepOperateCleanlyOnApple") {
            AppleRuntime.install()
            // Verify sleep >= 1000ms does not fail with EINVAL (usleep limit was < 1_000_000us)
            PlatformFs.sleepMsSync(1005L)

            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-apple-fs-${KNodeProcess.pid}-"))
            try {
                if (KNodeProcess.platform == "ios") {
                    var err: Throwable? = null
                    try {
                        KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true))
                    } catch (e: KNodeUnsupportedCapabilityException) {
                        err = e
                    }
                    expect(err is KNodeUnsupportedCapabilityException).toBe(true)
                    return@it
                }

                val subDir = "$workDir/sub/inner"
                KNodeFs.mkdirSync(subDir, KNodeFsMkdirOptions(recursive = true))
                val nestedFile = "$subDir/fsevents-item.txt"
                val events = mutableListOf<KNodeFsWatchEvent>()
                val loop = KNodeEventLoop()
                val prev = KNodeEventLoop.setCurrent(loop)
                try {
                    loop.withCurrent {
                        val watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true)) { ev ->
                            events.add(ev)
                        }
                        watcher.onChange { ev ->
                            if (ev.filename?.contains("fsevents-item.txt") == true) {
                                watcher.close()
                            }
                        }
                        loop.setTimeout(120L) {
                            KNodeFs.writeTextFileSync(nestedFile, "apple-fsevents-ok")
                        }
                        loop.setTimeout(3000L) {
                            watcher.close()
                        }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
                expect(events.any { it.filename == "sub/inner/fsevents-item.txt" }).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
