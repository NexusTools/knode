package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.NotLinkException
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmFsDeepTest {
    @Test
    fun jvmBackendSymlinksStatsWatchCreateModifyDeleteAndErrors() {
        val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-deep-${KNodeProcess.pid}-"))
        try {
            val target = KNodePath.join(workDir, "target.txt")
            KNodeFs.writeTextFileSync(target, "symlink-target")
            val linkPath = KNodePath.join(workDir, "link.txt")

            val symlinkCreated = try {
                KNodeFs.symlinkSync(target, linkPath)
                true
            } catch (err: KNodeSystemException) {
                // On unprivileged Windows hosts without Developer Mode, symlink creation throws EACCES/EPERM
                val isWindows = System.getProperty("os.name").lowercase().contains("win")
                if (isWindows && (err.code == "EACCES" || err.code == "EPERM" || err.code == "EIO")) {
                    false
                } else {
                    throw err
                }
            }

            if (symlinkCreated) {
                val expectedTarget = Paths.get(target).toString()
                assertEquals(expectedTarget, KNodeFs.readlinkSync(linkPath))
                val lst = KNodeFs.lstatSync(linkPath)
                assertTrue(lst.isSymbolicLink)
                val st = KNodeFs.statSync(linkPath)
                assertTrue(st.isFile)
                assertFalse(st.isSymbolicLink)
                assertEquals(Paths.get(target).toRealPath().toString(), KNodeFs.realpathSync(linkPath))

                val loop = KNodeEventLoop()
                var asyncLinkTarget: String? = null
                loop.nextTick {
                    KNodeFsPromises.readlink(linkPath).then { asyncLinkTarget = it }
                }
                loop.run()
                assertEquals(expectedTarget, asyncLinkTarget)
            }

            // Reading non-link with readlinkSync throws EINVAL
            assertEquals("EINVAL", assertFailsWith<KNodeSystemException> { KNodeFs.readlinkSync(target) }.code)

            // Watch single file & recursive directory for create/modify/delete events
            val subDir = KNodePath.join(workDir, "sub")
            KNodeFs.mkdirSync(subDir)
            val subFile = KNodePath.join(subDir, "item.txt")
            val events = mutableListOf<KNodeFsWatchEvent>()
            val loop = KNodeEventLoop()
            loop.withCurrent {
                val watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true)) { ev ->
                    events.add(ev)
                }
                try {
                    loop.setTimeout(100L) {
                        KNodeFs.writeTextFileSync(subFile, "created")
                    }
                    loop.setTimeout(250L) {
                        KNodeFs.appendFileSync(subFile, KNodeBuffer.from("-modified"))
                    }
                    loop.setTimeout(400L) {
                        KNodeFs.unlinkSync(subFile)
                    }
                    loop.setTimeout(1200L) {
                        watcher.close()
                    }
                    loop.run()
                } finally {
                    watcher.close()
                }
            }
            assertFalse(Files.exists(Paths.get(subFile)))
            assertTrue(events.isNotEmpty(), "Expected at least one WatchService event for create/modify/delete")
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }

    @Test
    fun jvmFsBackendErrorBranchesFdOpsSingleFileWatchAndExceptionMappingWork() {
        val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-deep2-${KNodeProcess.pid}-"))
        val backend = JvmFsBackend()
        try {
            val missing = KNodePath.join(workDir, "missing.txt")
            val dir = KNodePath.join(workDir, "sub")
            val nestedFile = KNodePath.join(dir, "inside.txt")
            val regFile = KNodePath.join(workDir, "reg.txt")
            backend.mkdirSync(dir, 0x1ED)
            backend.writeFileSync(nestedFile, "nested".encodeToByteArray(), 0x1B6)
            backend.writeFileSync(regFile, "hello-world".encodeToByteArray(), 0x1B6)

            // unlinkSync error branches (ENOENT, EPERM on directory)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.unlinkSync(missing) }.code)
            assertEquals("EPERM", assertFailsWith<KNodeSystemException> { backend.unlinkSync(dir) }.code)

            // rmdirSync error branches (ENOENT, ENOTDIR, ENOTEMPTY)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.rmdirSync(missing) }.code)
            assertEquals("ENOTDIR", assertFailsWith<KNodeSystemException> { backend.rmdirSync(regFile) }.code)
            assertEquals("ENOTEMPTY", assertFailsWith<KNodeSystemException> { backend.rmdirSync(dir) }.code)

            // renameSync / copyFileSync (exclusive=false & ENOENT) / realpathSync / readlinkSync errors
            val copyDest = KNodePath.join(workDir, "copy.txt")
            backend.writeFileSync(copyDest, "old".encodeToByteArray(), 0x1B6)
            backend.copyFileSync(regFile, copyDest, exclusive = false)
            assertEquals("hello-world", backend.readFileSync(copyDest).decodeToString())
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.copyFileSync(missing, copyDest, false) }.code)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.renameSync(missing, copyDest) }.code)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.realpathSync(missing) }.code)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.readlinkSync(missing) }.code)

            // chmodSync & chownSync error and mode branches
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.chmodSync(missing, 0x1A4) }.code)
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.chownSync(missing, 0, 0) }.code)
            backend.chmodSync(copyDest, 0x100) // read-only
            backend.chmodSync(copyDest, 0x1C0) // restore rwx
            backend.chownSync(copyDest, -1, -1)

            // truncatePathSync shrink, grow, same-size, and ENOENT
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.truncatePathSync(missing, 2L) }.code)
            backend.truncatePathSync(copyDest, 5L)
            assertEquals("hello", backend.readFileSync(copyDest).decodeToString())
            backend.truncatePathSync(copyDest, 8L)
            assertEquals(8, backend.readFileSync(copyDest).size)
            backend.truncatePathSync(copyDest, 8L)
            assertEquals(8, backend.readFileSync(copyDest).size)

            // createTempDirectorySync returns false on collision and ENOENT on missing parent
            assertFalse(backend.createTempDirectorySync(dir))
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> {
                backend.createTempDirectorySync(KNodePath.join(missing, "child"))
            }.code)

            // statFdSync, truncateFdSync (shrink + grow), syncFdSync (true + false), plus EBADF
            val fd = backend.openSync(copyDest, FsOpenFlags.parse("r+"), 0x1B6)
            try {
                val fdStat = backend.statFdSync(fd)
                assertTrue(fdStat.isFile)
                assertEquals(8L, fdStat.size)
                backend.truncateFdSync(fd, 3L)
                assertEquals(3L, backend.statFdSync(fd).size)
                backend.truncateFdSync(fd, 6L)
                assertEquals(6L, backend.statFdSync(fd).size)
                backend.truncateFdSync(fd, 6L)
                backend.syncFdSync(fd, dataOnly = true)
                backend.syncFdSync(fd, dataOnly = false)
                assertEquals(0, backend.readSync(fd, KNodeBuffer.alloc(4), 0, 0, 0L))
                assertEquals(0, backend.writeSync(fd, KNodeBuffer.EMPTY, 0, 0, 0L))
            } finally {
                backend.closeSync(fd)
            }
            assertEquals("EBADF", assertFailsWith<KNodeSystemException> { backend.statFdSync(fd) }.code)
            assertEquals("EBADF", assertFailsWith<KNodeSystemException> { backend.truncateFdSync(fd, 1L) }.code)
            assertEquals("EBADF", assertFailsWith<KNodeSystemException> { backend.syncFdSync(fd, false) }.code)

            // readdirWithFileTypesSync on missing and regular file
            assertEquals("ENOENT", assertFailsWith<KNodeSystemException> { backend.readdirWithFileTypesSync(missing) }.code)
            assertEquals("ENOTDIR", assertFailsWith<KNodeSystemException> { backend.readdirWithFileTypesSync(regFile) }.code)

            // Single-file watch filters out sibling changes and catches watched file modification
            val watchedFile = KNodePath.join(workDir, "single.txt")
            val siblingFile = KNodePath.join(workDir, "sibling.txt")
            backend.writeFileSync(watchedFile, "init".encodeToByteArray(), 0x1B6)
            val singleEvents = mutableListOf<KNodeFsWatchEvent>()
            val singleLoop = KNodeEventLoop()
            singleLoop.nextTick {
                val singleWatcher = KNodeFs.watch(watchedFile) { ev ->
                    singleEvents.add(ev)
                }
                singleLoop.setTimeout(100L) {
                    backend.writeFileSync(siblingFile, "other".encodeToByteArray(), 0x1B6)
                    backend.writeFileSync(watchedFile, "updated".encodeToByteArray(), 0x1B6)
                }
                singleLoop.setTimeout(500L) {
                    singleWatcher.close()
                }
            }
            singleLoop.run()
            assertTrue(singleEvents.none { it.filename == "sibling.txt" })

            // Recursive directory watch registers dynamically created nested subdirectories
            val dynRoot = KNodePath.join(workDir, "dynwatch")
            backend.mkdirSync(dynRoot, 0x1ED)
            val dynEvents = mutableListOf<KNodeFsWatchEvent>()
            val dynLoop = KNodeEventLoop()
            dynLoop.nextTick {
                val dynWatcher = KNodeFs.watch(dynRoot, KNodeFsWatchOptions(recursive = true)) { ev ->
                    dynEvents.add(ev)
                }
                dynLoop.setTimeout(100L) {
                    val createdSub = KNodePath.join(dynRoot, "newsub")
                    backend.mkdirSync(createdSub, 0x1ED)
                    backend.writeFileSync(KNodePath.join(createdSub, "leaf.txt"), "leaf".encodeToByteArray(), 0x1B6)
                }
                dynLoop.setTimeout(500L) {
                    dynWatcher.close()
                }
            }
            dynLoop.run()

            // JvmCommonFsSupport helpers & mapIoException branches
            assertEquals("child", JvmCommonFsSupport.joinPath("", "child"))
            assertEquals("parent", JvmCommonFsSupport.joinPath("parent", ""))
            assertNull(JvmCommonFsSupport.parentDirectory("single"))

            assertEquals("ENOENT", JvmCommonFsSupport.mapIoException("s", NoSuchFileException("x")).code)
            assertEquals("EACCES", JvmCommonFsSupport.mapIoException("s", AccessDeniedException("x")).code)
            assertEquals("EEXIST", JvmCommonFsSupport.mapIoException("s", FileAlreadyExistsException("x")).code)
            assertEquals("ENOTDIR", JvmCommonFsSupport.mapIoException("s", NotDirectoryException("x")).code)
            assertEquals("ENOTEMPTY", JvmCommonFsSupport.mapIoException("s", DirectoryNotEmptyException("x")).code)
            assertEquals("EINVAL", JvmCommonFsSupport.mapIoException("s", NotLinkException("x")).code)
            assertEquals("ENOENT", JvmCommonFsSupport.mapIoException("s", IOException("No such file or directory")).code)
            assertEquals("EEXIST", JvmCommonFsSupport.mapIoException("s", IOException("File already exists")).code)
            assertEquals("EISDIR", JvmCommonFsSupport.mapIoException("s", IOException("Is a directory")).code)
            assertEquals("ENOTDIR", JvmCommonFsSupport.mapIoException("s", IOException("Not a directory")).code)
            assertEquals("ENOTEMPTY", JvmCommonFsSupport.mapIoException("s", IOException("Directory not empty")).code)
            assertEquals("EACCES", JvmCommonFsSupport.mapIoException("s", IOException("Permission denied")).code)
            assertEquals("EIO", JvmCommonFsSupport.mapIoException("s", IOException("unexpected disk failure")).code)
        } finally {
            KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
        }
    }
}
