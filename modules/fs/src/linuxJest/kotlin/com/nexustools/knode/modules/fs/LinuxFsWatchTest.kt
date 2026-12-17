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

@JestSuite("LinuxFsWatch")
val linuxFsWatchSuite = jestSuite("LinuxFsWatch") {
    describe("LinuxFsWatch") {
        it("recursiveInotifyWatchAndNanosleepOperateCleanlyOnLinux") {
            PlatformFs.sleepMsSync(1005L)

            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-linux-fs-${KNodeProcess.pid}-"))
            try {
                val existingSub = "$workDir/existing-sub"
                KNodeFs.mkdirSync(existingSub, KNodeFsMkdirOptions(recursive = true))
                val events = mutableListOf<KNodeFsWatchEvent>()
                val loop = KNodeEventLoop()
                val prev = KNodeEventLoop.setCurrent(loop)
                try {
                    loop.withCurrent {
                        val watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true)) { ev ->
                            events.add(ev)
                        }
                        watcher.onChange { ev ->
                            if (ev.filename == "existing-sub/deep.txt") {
                                watcher.close()
                            }
                        }
                        loop.setTimeout(100L) {
                            KNodeFs.writeTextFileSync("$existingSub/deep.txt", "linux-inotify-ok")
                        }
                        loop.setTimeout(3000L) {
                            watcher.close()
                        }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
                expect(events.any { it.filename == "existing-sub/deep.txt" }).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
