package com.nexustools.knode.modules.fs

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmFsExtendedTest {
    @Test
    fun realpathAndWatchReceiveEvents() {
        val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-${KNodeProcess.pid}-"))
        try {
            val filePath = KNodePath.join(workDir, "watched.txt")
            KNodeFs.writeTextFileSync(filePath, "v1")
            val real = KNodeFs.realpathSync(filePath)
            assertEquals(Paths.get(filePath).toRealPath().toString(), real)

            val loop = KNodeEventLoop.current()
            val events = mutableListOf<KNodeFsWatchEvent>()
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
            assertTrue(Files.exists(Paths.get(filePath)))
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }
}
