package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FsExtendedTest {
    private fun withTempWorkDir(block: (workDir: String, pathSep: String) -> Unit) {
        val baseDir = try {
            KNodeOs.tmpdir()
        } catch (_: KNodeModuleNotEnabledException) {
            return
        }
        if (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) == null && KNodeFs.resolveBackend() == null) {
            return
        }
        val pathMod = if (baseDir.contains('\\') || (baseDir.length >= 2 && baseDir[1] == ':')) KNodePath.win32 else KNodePath.posix
        val workDir = KNodeFs.mkdtempSync("${baseDir.trimEnd('/', '\\')}${pathMod.sep}knode-fs-ext-${KNodeProcess.pid}-")
        try {
            block(workDir, pathMod.sep)
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }

    @Test
    fun openFlagsParsesAllModesAndRejectsInvalidFlag() {
        val cases = listOf(
            "r" to listOf(true, false, false, false, false, false),
            "rs" to listOf(true, false, false, false, false, false),
            "sr" to listOf(true, false, false, false, false, false),
            "r+" to listOf(true, true, false, false, false, false),
            "rs+" to listOf(true, true, false, false, false, false),
            "sr+" to listOf(true, true, false, false, false, false),
            "w" to listOf(false, true, true, false, true, false),
            "wx" to listOf(false, true, true, true, true, false),
            "xw" to listOf(false, true, true, true, true, false),
            "w+" to listOf(true, true, true, false, true, false),
            "wx+" to listOf(true, true, true, true, true, false),
            "xw+" to listOf(true, true, true, true, true, false),
            "a" to listOf(false, true, true, false, false, true),
            "ax" to listOf(false, true, true, true, false, true),
            "xa" to listOf(false, true, true, true, false, true),
            "a+" to listOf(true, true, true, false, false, true),
            "ax+" to listOf(true, true, true, true, false, true),
            "xa+" to listOf(true, true, true, true, false, true)
        )
        for ((flag, expected) in cases) {
            val parsed = FsOpenFlags.parse(flag)
            assertEquals(
                expected,
                listOf(parsed.read, parsed.write, parsed.create, parsed.exclusive, parsed.truncate, parsed.append),
                "Flag '$flag' mismatch"
            )
        }
        val invalidErr = assertFailsWith<KNodeException> { FsOpenFlags.parse("rw") }
        assertEquals("ERR_INVALID_ARG_VALUE", invalidErr.code)
    }

    @Test
    fun fileHandleOperationsTruncateSyncCloseAndErrorsWork() = withTempWorkDir { workDir, sep ->
        val path = "$workDir${sep}handle.bin"
        val emptyPath = "$workDir${sep}empty.bin"
        KNodeFs.writeFileSync(emptyPath, KNodeBuffer.EMPTY)

        val loop = KNodeEventLoop()
        var readBack = ""
        var emptyReadLen = -1
        var statSize = -1L
        var errAfterClose: Throwable? = null
        var asyncErr: Throwable? = null

        loop.nextTick {
            KNodeFsPromises.open(emptyPath, "r").thenCompose { emptyHandle ->
                emptyHandle.readFile().thenCompose { buf ->
                    emptyReadLen = buf.length
                    emptyHandle.close()
                }
            }.catchError { asyncErr = it }

            KNodeFsPromises.open(path, "w+").thenCompose { fh ->
                fh.writeString("0123456789", 0L, KNodeBufferEncoding.UTF8).thenCompose { written ->
                    assertEquals(10, written)
                    fh.sync()
                }.thenCompose {
                    fh.datasync()
                }.thenCompose {
                    fh.truncate(16L)
                }.thenCompose {
                    fh.stat()
                }.thenCompose { st ->
                    statSize = st.size
                    fh.truncate(5L)
                }.thenCompose {
                    val buf = KNodeBuffer.alloc(5)
                    fh.read(buf, 0, 5, 0L).then { n ->
                        assertEquals(5, n)
                        readBack = buf.toString()
                    }
                }.thenCompose {
                    fh.write(KNodeBuffer.from("XY"), 0, 2, 1L)
                }.thenCompose {
                    fh.readFile()
                }.thenCompose { full ->
                    assertEquals("0XY34", full.toString())
                    fh.close()
                }.thenCompose {
                    // Double close is idempotent
                    fh.close()
                }.then {
                    assertTrue(fh.isDisposed)
                    try {
                        fh.stat()
                    } catch (err: Throwable) {
                        errAfterClose = err
                    }
                }
            }.catchError { asyncErr = it }
        }
        loop.run()
        assertNull(asyncErr)
        assertEquals(0, emptyReadLen)
        assertEquals(16L, statSize)
        assertEquals("01234", readBack)
        assertEquals("ERR_INVALID_STATE", (errAfterClose as? KNodeException)?.code)

        // Sync fd EBADF & out-of-range buffer errors
        val fd = KNodeFs.openSync(path, "r")
        KNodeFs.closeSync(fd)
        assertEquals("EBADF", assertFailsWith<KNodeSystemException> { KNodeFs.closeSync(fd) }.code)
        assertEquals("EBADF", assertFailsWith<KNodeSystemException> { KNodeFs.readSync(fd, KNodeBuffer.alloc(4)) }.code)
        assertEquals("EBADF", assertFailsWith<KNodeSystemException> { KNodeFs.writeSync(fd, KNodeBuffer.from("a")) }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            KNodeFs.readSync(fd, KNodeBuffer.alloc(4), offset = 3, length = 2)
        }.code)
    }

    @Test
    fun readAndWriteStreamsSupportRangeChunkingBackpressureAndErrors() = withTempWorkDir { workDir, sep ->
        val srcPath = "$workDir${sep}stream-src.txt"
        val bigText = "ABCDEFGHIJ".repeat(250) // 2500 bytes (> 1024 highWaterMark)
        KNodeFs.writeTextFileSync(srcPath, bigText)

        val loop = KNodeEventLoop()
        val slicedChunks = mutableListOf<KNodeBuffer>()
        var openFd = -1
        var bigRead: KNodeBuffer? = null
        var missingErr: Throwable? = null
        var wxErr: Throwable? = null
        var streamErr: Throwable? = null

        val destPath = "$workDir${sep}stream-dest.txt"
        val existingPath = "$workDir${sep}existing.txt"
        KNodeFs.writeTextFileSync(existingPath, "exists")

        loop.nextTick {
            // Range read [start=5, end=16] with small highWaterMark=4 forces multiple chunks
            val rangeRs = KNodeFs.createReadStream(
                srcPath,
                KNodeFsReadStreamOptions(start = 5L, end = 16L, highWaterMark = 4)
            )
            (rangeRs as FsReadStream).subscribe("open", KNodeEventListener { args ->
                openFd = args.firstOrNull() as? Int ?: -1
            })
            rangeRs.onData { slicedChunks.add(it) }
            rangeRs.onError { streamErr = it }

            // Multi-chunk read without end (exercises highWaterMark >= 1024 path)
            val fullRs = KNodeFs.createReadStream(srcPath, KNodeFsReadStreamOptions(highWaterMark = 1024))
            fullRs.readAll().then { bigRead = it }.catchError { streamErr = it }

            // Missing file error event
            val missingRs = KNodeFs.createReadStream("$workDir${sep}missing.txt")
            missingRs.onError { missingErr = it }
            missingRs.resume()

            // WriteStream with small highWaterMark (triggers backpressure false + drain) & start offset
            val ws = KNodeFs.createWriteStream(
                destPath,
                KNodeFsWriteStreamOptions(flags = "w", highWaterMark = 8)
            )
            var sawDrain = false
            ws.onDrain { sawDrain = true }
            val acceptedFirst = ws.write(KNodeBuffer.from("0123456789ABCDEF"))
            assertFalse(acceptedFirst)
            ws.end(KNodeBuffer.from("!")).then {
                assertTrue(sawDrain || ws.isFinished)
            }.catchError { streamErr = it }

            // Exclusive write stream on existing file fails with EEXIST
            val wxWs = KNodeFs.createWriteStream(existingPath, KNodeFsWriteStreamOptions(flags = "wx"))
            wxWs.onError { wxErr = it }
            wxWs.write(KNodeBuffer.from("fail"))
            wxWs.end().catchError { if (wxErr == null) wxErr = it }
        }
        loop.run()

        assertNull(streamErr)
        assertTrue(openFd >= 0)
        assertEquals(bigText.substring(5, 17), KNodeBuffer.concat(slicedChunks).toString())
        assertEquals(bigText, bigRead?.toString())
        assertEquals("ENOENT", (missingErr as? KNodeSystemException)?.code)
        assertEquals("0123456789ABCDEF!", KNodeFs.readTextFileSync(destPath))
        assertNotNull(wxErr)

        // Append writeStream + start offset writeStream
        val startPath = "$workDir${sep}offset.txt"
        KNodeFs.writeTextFileSync(startPath, "hello world")
        val offsetLoop = KNodeEventLoop()
        offsetLoop.nextTick {
            val offsetWs = KNodeFs.createWriteStream(startPath, KNodeFsWriteStreamOptions(flags = "r+", start = 6L))
            offsetWs.end(KNodeBuffer.from("KNODE")).catchError { streamErr = it }
        }
        offsetLoop.run()
        assertNull(streamErr)
        assertEquals("hello KNODE", KNodeFs.readTextFileSync(startPath))
    }

    @Test
    fun fsPromisesDirectoryOpsErrorsAndWatcherAbortWork() = withTempWorkDir { workDir, sep ->
        // Error codes: ENOENT, EEXIST, ENOTDIR, EISDIR
        val missing = "$workDir${sep}no-such-file.txt"
        assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.statSync(missing) }.code)
        assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.accessSync(missing) }.code)
        assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.unlinkSync(missing) }.code)
        assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.rmdirSync(missing) }.code)
        assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.rmSync(missing) }.code)
        assertFalse(KNodeFs.existsSync(missing))

        // rmSync(force = true) ignores ENOENT
        KNodeFs.rmSync(missing, KNodeFsRmOptions(force = true))

        val fileA = "$workDir${sep}fileA.txt"
        KNodeFs.writeTextFileSync(fileA, "hello")
        assertEquals("ENOTDIR", assertFailsWith<KNodeSystemException> { KNodeFs.readdirSync(fileA) }.code)
        assertEquals("ENOTDIR", assertFailsWith<KNodeSystemException> { KNodeFs.rmdirSync(fileA) }.code)
        assertEquals("ENOTDIR", assertFailsWith<KNodeSystemException> {
            KNodeFs.mkdirSync("$fileA${sep}child", KNodeFsMkdirOptions(recursive = true))
        }.code)

        val dirA = "$workDir${sep}dirA"
        assertNull(KNodeFs.mkdirSync(dirA))
        assertEquals("EEXIST", assertFailsWith<KNodeSystemException> { KNodeFs.mkdirSync(dirA) }.code)
        assertNull(KNodeFs.mkdirSync(dirA, KNodeFsMkdirOptions(recursive = true)))
        assertEquals("EISDIR", assertFailsWith<KNodeSystemException> { KNodeFs.rmSync(dirA) }.code)

        // copyFile COPYFILE_EXCL fails with EEXIST
        val fileB = "$workDir${sep}fileB.txt"
        KNodeFs.copyFileSync(fileA, fileB, KNodeFsConstants.COPYFILE_EXCL)
        assertEquals("EEXIST", assertFailsWith<KNodeSystemException> {
            KNodeFs.copyFileSync(fileA, fileB, KNodeFsConstants.COPYFILE_EXCL)
        }.code)

        // truncateSync shrink & grow
        KNodeFs.truncateSync(fileB, 2L)
        assertEquals("he", KNodeFs.readTextFileSync(fileB))
        KNodeFs.truncateSync(fileB, 5L)
        assertEquals(5L, KNodeFs.statSync(fileB).size)

        // chmodSync & chownSync
        KNodeFs.chmodSync(fileB, 0x1A4)
        KNodeFs.chownSync(fileB, -1, -1)

        // readdirWithFileTypesSync recursive
        val subFile = "$dirA${sep}nested.txt"
        KNodeFs.writeTextFileSync(subFile, "sub")
        val dirents = KNodeFs.readdirWithFileTypesSync(workDir, KNodeFsReaddirOptions(recursive = true))
        assertTrue(dirents.any { it.name == "dirA" && it.isDirectory })
        assertTrue(dirents.any { it.name == "nested.txt" && it.isFile })

        // KNodeFsPromises async operations
        val loop = KNodeEventLoop()
        var promiseDir: String? = null
        var promiseText: String? = null
        var promiseDirents: List<KNodeFsDirent>? = null
        var promiseReal: String? = null
        var promiseErr: Throwable? = null
        loop.nextTick {
            KNodeFsPromises.mkdtemp("$workDir${sep}p-").thenCompose { tmp ->
                promiseDir = tmp
                val pFile = "$tmp${sep}async.txt"
                KNodeFsPromises.mkdir("$tmp${sep}sub", KNodeFsMkdirOptions(recursive = true)).thenCompose {
                    KNodeFsPromises.writeTextFile(pFile, "A")
                }.thenCompose {
                    KNodeFsPromises.appendFile(pFile, KNodeBuffer.from("B"))
                }.thenCompose {
                    KNodeFsPromises.access(pFile, KNodeFsConstants.R_OK or KNodeFsConstants.W_OK)
                }.thenCompose {
                    KNodeFsPromises.readTextFile(pFile)
                }.thenCompose { txt ->
                    promiseText = txt
                    KNodeFsPromises.lstat(pFile)
                }.thenCompose {
                    KNodeFsPromises.realpath(pFile)
                }.thenCompose { rp ->
                    promiseReal = rp
                    KNodeFsPromises.readdirWithFileTypes(tmp, KNodeFsReaddirOptions(recursive = true))
                }.thenCompose { entries ->
                    promiseDirents = entries
                    KNodeFsPromises.truncate(pFile, 1L)
                }.thenCompose {
                    KNodeFsPromises.chmod(pFile, 0x1A4)
                }.thenCompose {
                    KNodeFsPromises.copyFile(pFile, "$tmp${sep}copy.txt")
                }.thenCompose {
                    KNodeFsPromises.rename("$tmp${sep}copy.txt", "$tmp${sep}moved.txt")
                }.thenCompose {
                    KNodeFsPromises.unlink("$tmp${sep}moved.txt")
                }.thenCompose {
                    KNodeFsPromises.rmdir("$tmp${sep}sub")
                }.thenCompose {
                    KNodeFsPromises.rm(tmp, KNodeFsRmOptions(recursive = true, force = true))
                }
            }.catchError { promiseErr = it }
        }
        loop.run()
        assertNull(promiseErr)
        assertNotNull(promiseDir)
        assertEquals("AB", promiseText)
        assertNotNull(promiseReal)
        assertTrue(promiseDirents?.any { it.name == "async.txt" } == true)
        assertFalse(KNodeFs.existsSync(promiseDir!!))

        // Watcher: ENOENT on missing path must not leak an active loop ref, pre-aborted signal, active abort signal
        val missingWatchLoop = KNodeEventLoop()
        missingWatchLoop.withCurrent {
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { KNodeFs.watch(missing) }.code)
            missingWatchLoop.run()
        }

        val preAborted = KNodeAbortController().apply { abort() }
        val deadWatcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(signal = preAborted.signal))
        assertTrue(deadWatcher.isDisposed)

        val liveCtrl = KNodeAbortController()
        var closeCount = 0
        val events = mutableListOf<KNodeFsWatchEvent>()
        val watchLoop = KNodeEventLoop()
        watchLoop.withCurrent {
            val watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(persistent = true, recursive = true, signal = liveCtrl.signal)) {
                events.add(it)
            }
            try {
                watcher.onClose { closeCount++ }
                watcher.unref().ref()
                watchLoop.setTimeout(100L) {
                    KNodeFs.writeTextFileSync("$workDir${sep}watch-trigger.txt", "1")
                }
                watchLoop.setTimeout(350L) {
                    liveCtrl.abort()
                }
                watchLoop.run()
            } finally {
                watcher.close()
            }
            assertTrue(watcher.isDisposed)
        }
        assertEquals(1, closeCount)
    }
}
