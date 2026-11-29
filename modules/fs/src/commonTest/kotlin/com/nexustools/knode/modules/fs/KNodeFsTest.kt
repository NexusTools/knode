package com.nexustools.knode.modules.fs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeFsTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun fileDirectoryFdStreamsAndPromisesOperateEndToEnd() {
        val baseDir = try {
            KNodeOs.tmpdir()
        } catch (_: KNodeModuleNotEnabledException) {
            return
        }
        if (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) == null && KNodeFs.resolveBackend() == null) {
            return
        }
        val pathMod = if (baseDir.contains('\\') || (baseDir.length >= 2 && baseDir[1] == ':')) KNodePath.win32 else KNodePath.posix
        val workDir = KNodeFs.mkdtempSync("${baseDir.trimEnd('/', '\\')}${pathMod.sep}knode-fs-test-${KNodeProcess.pid}-")
        try {
            val nested = pathMod.join(workDir, "a", "b")
            val createdRoot = KNodeFs.mkdirSync(nested, KNodeFsMkdirOptions(recursive = true))
            assertEquals(pathMod.join(workDir, "a"), createdRoot)

            val filePath = pathMod.join(nested, "hello.txt")
            KNodeFs.writeTextFileSync(filePath, "hello ", KNodeBufferEncoding.UTF8)
            KNodeFs.appendFileSync(filePath, KNodeBuffer.from("knode"))
            assertTrue(KNodeFs.existsSync(filePath))
            assertEquals("hello knode", KNodeFs.readTextFileSync(filePath))

            val st = KNodeFs.statSync(filePath)
            assertTrue(st.isFile)
            assertEquals(11L, st.size)

            val copied = pathMod.join(nested, "copied.txt")
            KNodeFs.copyFileSync(filePath, copied)
            assertEquals("hello knode", KNodeFs.readTextFileSync(copied))

            val renamed = pathMod.join(nested, "renamed.txt")
            KNodeFs.renameSync(copied, renamed)
            assertFalse(KNodeFs.existsSync(copied))
            assertTrue(KNodeFs.existsSync(renamed))

            val entries = KNodeFs.readdirSync(workDir, KNodeFsReaddirOptions(recursive = true))
            assertTrue(entries.any { it.endsWith("hello.txt") })
            assertTrue(entries.any { it.endsWith("renamed.txt") })

            val fd = KNodeFs.openSync(renamed, "r+")
            try {
                val readBuf = KNodeBuffer.alloc(5)
                val n = KNodeFs.readSync(fd, readBuf, 0, 5, 6L)
                assertEquals(5, n)
                assertEquals("knode", readBuf.toString())
                KNodeFs.writeSync(fd, KNodeBuffer.from("WORLD"), 0, 5, 6L)
            } finally {
                KNodeFs.closeSync(fd)
            }
            assertEquals("hello WORLD", KNodeFs.readTextFileSync(renamed))

            // Async promises + FileHandle + streams
            val loop = KNodeEventLoop.current()
            val streamedOutPath = pathMod.join(workDir, "streamed.txt")
            var asyncRead = ""
            var handleSize = -1L
            var err: Throwable? = null
            loop.withCurrent {
                KNodeFs.promises.readTextFile(renamed)
                    .then { text ->
                        asyncRead = text
                    }.catchError { err = it }

                KNodeFs.promises.open(renamed, "r").thenCompose { fh ->
                    fh.stat().thenCompose { fstat ->
                        handleSize = fstat.size
                        fh.close()
                    }
                }.catchError { err = it }

                val rs = KNodeFs.createReadStream(renamed)
                val ws = KNodeFs.createWriteStream(streamedOutPath)
                rs.pipe(ws, endDestination = true).catchError {
                    err = it
                    0L
                }
            }
            loop.run()
            err?.let { throw it }
            assertEquals("hello WORLD", asyncRead)
            assertEquals(11L, handleSize)
            assertEquals("hello WORLD", KNodeFs.readTextFileSync(streamedOutPath))

            KNodeModuleRegistry.registerProvider(KNodeFsModuleProvider)
            assertSame(KNodeFs, KNode.fs)
            assertTrue(KNode.isModuleLoaded(KNodeModuleId.FS))
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }
}
