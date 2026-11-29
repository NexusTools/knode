package com.nexustools.knode.modules.fs

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Win32FsExtendedTest {
    @Test
    fun realpathAndReadDirectoryChangesWatchOperate() {
        val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-w32-fs-${KNodeProcess.pid}-"))
        try {
            val filePath = KNodePath.join(workDir, "watched.txt")
            KNodeFs.writeTextFileSync(filePath, "initial")
            val resolved = KNodeFs.realpathSync(filePath)
            assertTrue(resolved.endsWith("watched.txt"))

            val events = mutableListOf<KNodeFsWatchEvent>()
            val loop = KNodeEventLoop.current()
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
            assertEquals("updated", KNodeFs.readTextFileSync(filePath))
            assertTrue(events.isNotEmpty(), "Expected ReadDirectoryChangesW event, got empty")
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }
}
