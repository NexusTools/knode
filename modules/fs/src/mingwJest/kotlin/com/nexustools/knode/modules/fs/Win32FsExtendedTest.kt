package com.nexustools.knode.modules.fs

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("Win32FsExtended")
val win32FsExtendedSuite = jestSuite("Win32FsExtended") {
    describe("Win32FsExtended") {
        it("realpathAndReadDirectoryChangesWatchOperate") {
            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-w32-fs-${KNodeProcess.pid}-"))
            try {
                val filePath = KNodePath.join(workDir, "watched.txt")
                KNodeFs.writeTextFileSync(filePath, "initial")
                val resolved = KNodeFs.realpathSync(filePath)
                expect(resolved.endsWith("watched.txt")).toBe(true)

                val events = mutableListOf<KNodeFsWatchEvent>()
                val loop = KNodeEventLoop()
                val prevLoop = KNodeEventLoop.setCurrent(loop)
                try {
                    val watcher = KNodeFs.watch(workDir) { ev ->
                        events.add(ev)
                    }
                    watcher.unref()
                    loop.withCurrent {
                        loop.setTimeout(100L) {
                            KNodeFs.writeTextFileSync(filePath, "updated")
                        }
                        loop.setTimeout(600L) {
                            watcher.close()
                        }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevLoop)
                }
                expect(KNodeFs.readTextFileSync(filePath)).toBe("updated")
                expect(events.isNotEmpty()).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
