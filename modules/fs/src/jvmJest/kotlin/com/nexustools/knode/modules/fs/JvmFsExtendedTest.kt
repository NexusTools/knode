package com.nexustools.knode.modules.fs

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
import java.nio.file.Files
import java.nio.file.Paths

@JestSuite("JvmFsExtended")
val jvmFsExtendedSuite = jestSuite("JvmFsExtended") {
    describe("JvmFsExtended") {
        it("realpathAndWatchReceiveEvents") {
            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-${KNodeProcess.pid}-"))
            try {
                val filePath = KNodePath.join(workDir, "watched.txt")
                KNodeFs.writeTextFileSync(filePath, "v1")
                val real = KNodeFs.realpathSync(filePath)
                expect(real).toBe(Paths.get(filePath).toRealPath().toString())

                val loop = KNodeEventLoop()
                val prevLoop = KNodeEventLoop.setCurrent(loop)
                val events = mutableListOf<KNodeFsWatchEvent>()
                try {
                    val watcher = KNodeFs.watch(workDir) { ev ->
                        events.add(ev)
                        if (events.isNotEmpty()) {
                            // Close from loop callback so loop exits promptly after receiving the event
                        }
                    }
                    watcher.unref()
                    loop.withCurrent {
                        loop.setTimeout(150L) {
                            KNodeFs.writeTextFileSync(filePath, "v2")
                        }
                        loop.setTimeout(1200L) {
                            watcher.close()
                        }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevLoop)
                }
                expect(Files.exists(Paths.get(filePath))).toBe(true)

                // Recursive watch catches subdirectory file events via knodeBlockingIoDispatcher
                val subDir = KNodePath.join(workDir, "nested-watch-sub")
                KNodeFs.mkdirSync(subDir, KNodeFsMkdirOptions(recursive = true))
                val nestedFile = KNodePath.join(subDir, "deep.txt")
                val recLoop = KNodeEventLoop()
                val prevRecLoop = KNodeEventLoop.setCurrent(recLoop)
                val recEvents = mutableListOf<KNodeFsWatchEvent>()
                try {
                    recLoop.withCurrent {
                        val recWatcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true)) { ev ->
                            recEvents.add(ev)
                            if (ev.filename?.contains("deep.txt") == true) {
                                // Stop once nested event is observed
                            }
                        }
                        recWatcher.onChange { ev ->
                            if (ev.filename?.contains("deep.txt") == true) {
                                recWatcher.close()
                            }
                        }
                        recLoop.setTimeout(150L) {
                            KNodeFs.writeTextFileSync(nestedFile, "deep-v1")
                        }
                        recLoop.setTimeout(3000L) {
                            recWatcher.close()
                        }
                    }
                    recLoop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevRecLoop)
                }
                expect(recEvents.any { it.filename == "nested-watch-sub/deep.txt" }).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
