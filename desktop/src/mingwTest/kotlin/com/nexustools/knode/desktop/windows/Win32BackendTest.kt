@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Win32BackendTest {
    @Test
    fun processBackendAndErrorTranslatorWorkAgainstRealWin32Apis() {
        Win32DesktopRuntime.install()
        assertTrue(Win32DesktopRuntime.isInstalled)
        assertEquals("win32", KNodeProcess.platform)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.execPath.isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)

        val mem = KNodeProcess.memoryUsage()
        assertTrue(mem.rss > 0L)

        KNodeProcess.env["KNODE_WIN32_TEST"] = "active"
        assertEquals("active", KNodeProcess.env["KNODE_WIN32_TEST"])
        KNodeProcess.env.remove("KNODE_WIN32_TEST")

        assertEquals("ENOENT", Win32ErrorTranslator.translate(2))
        assertEquals("EACCES", Win32ErrorTranslator.translate(5))
        assertFailsWith<KNodeSystemException> {
            KNodeProcess.chdir("Z:\\definitely_missing_knode_dir_987654")
        }

        assertTrue(KNodeProcess.stdin is Win32StdReadable)
        assertTrue(KNodeProcess.stdout is Win32StdWritable)
        assertTrue(KNodeProcess.stderr is Win32StdWritable)
        assertTrue(KNodeProcess.stdout.isWritable)
        var drainCount = 0
        val disp = KNodeProcess.stdout.onDrain { drainCount++ }
        KNodeProcess.stdout.flush()
        assertEquals(1, drainCount)
        disp.dispose()
    }

    @Test
    fun dynamicLibraryLoaderAndIocpEventLoopHookOperate() {
        val kernel32 = Win32DynamicLibraryLoader.getModuleHandle("kernel32.dll")
        assertNotNull(kernel32)
        val proc = Win32DynamicLibraryLoader.getProcAddress(kernel32, "GetCurrentProcessId")
        assertNotNull(proc)

        val hook = Win32EventLoopHook()
        try {
            hook.wakeUp()
            assertTrue(hook.awaitIocpCompletion(500L))
            hook.armWaitableTimer(5L)
            assertTrue(hook.waitForTimer(1000L))

            val loop = KNodeEventLoop(hook = hook)
            var ran = false
            loop.withCurrent {
                loop.setTimeout(5L) {
                    ran = true
                    loop.stop(0)
                }
            }
            assertEquals(0, loop.run())
            assertTrue(ran)
        } finally {
            hook.close()
        }
    }

    @Test
    fun errorTranslatorProcessStreamsDynamicLoaderAndHookBranchesAreCovered() {
        // Win32ErrorTranslator mappings
        assertEquals("OK", Win32ErrorTranslator.translate(0u))
        assertEquals("ENOENT", Win32ErrorTranslator.translate(3))
        assertEquals("ENOENT", Win32ErrorTranslator.translate(203))
        assertEquals("EMFILE", Win32ErrorTranslator.translate(4))
        assertEquals("EBADF", Win32ErrorTranslator.translate(6))
        assertEquals("ENOMEM", Win32ErrorTranslator.translate(8))
        assertEquals("EINVAL", Win32ErrorTranslator.translate(87))
        assertEquals("EPIPE", Win32ErrorTranslator.translate(109))
        assertEquals("EBUSY", Win32ErrorTranslator.translate(231))
        assertEquals("ENOTEMPTY", Win32ErrorTranslator.translate(145))
        assertEquals("EEXIST", Win32ErrorTranslator.translate(183))
        assertEquals("ENOTDIR", Win32ErrorTranslator.translate(267))
        assertEquals("EFAULT", Win32ErrorTranslator.translate(10014))
        assertEquals("EAGAIN", Win32ErrorTranslator.translate(10035))
        assertEquals("EINPROGRESS", Win32ErrorTranslator.translate(10036))
        assertEquals("EADDRINUSE", Win32ErrorTranslator.translate(10048))
        assertEquals("EADDRNOTAVAIL", Win32ErrorTranslator.translate(10049))
        assertEquals("ENETUNREACH", Win32ErrorTranslator.translate(10051))
        assertEquals("ECONNABORTED", Win32ErrorTranslator.translate(10053))
        assertEquals("ECONNRESET", Win32ErrorTranslator.translate(10054))
        assertEquals("EISCONN", Win32ErrorTranslator.translate(10056))
        assertEquals("ENOTCONN", Win32ErrorTranslator.translate(10057))
        assertEquals("ETIMEDOUT", Win32ErrorTranslator.translate(10060))
        assertEquals("ECONNREFUSED", Win32ErrorTranslator.translate(10061))
        assertEquals("EHOSTUNREACH", Win32ErrorTranslator.translate(10065))
        assertEquals("WIN32_999999", Win32ErrorTranslator.translate(999999))
        assertTrue(Win32ErrorTranslator.formatMessage(2u).isNotBlank())
        val exWithPaths = Win32ErrorTranslator.toSystemException("rename", 5u, path = "C:\\a", dest = "C:\\b")
        assertEquals("EACCES", exWithPaths.code)
        assertTrue(exWithPaths.message.contains("'C:\\a' -> 'C:\\b'"))

        // Win32ProcessBackend additional methods
        val backend = Win32ProcessBackend()
        assertTrue(backend.ppid >= 0)
        assertTrue(backend.arch.isNotBlank())
        assertTrue(backend.argv.isNotEmpty())
        assertEquals(emptyList(), backend.execArgv)
        backend.setEnv("KNODE_WIN32_TMP", "123")
        assertEquals("123", backend.getEnv("KNODE_WIN32_TMP"))
        assertEquals("123", backend.envSnapshot()["KNODE_WIN32_TMP"])
        backend.unsetEnv("KNODE_WIN32_TMP")
        backend.unsetEnv("KNODE_WIN32_TMP") // already unset (ERROR_ENVVAR_NOT_FOUND)
        assertNull(backend.getEnv("KNODE_WIN32_TMP"))
        assertFailsWith<KNodeSystemException> { backend.chdir("") }
        assertFailsWith<KNodeSystemException> { backend.kill(-1, "0") }
        assertTrue(backend.kill(backend.pid, "0"))

        // Win32StdReadable & Win32StdWritable non-blocking state/listener/error paths
        val stdIn = Win32StdReadable(STD_INPUT_HANDLE, closeUnderlyingOnDispose = false)
        assertTrue(stdIn.isReadable)
        assertFalse(stdIn.isPaused)
        assertFalse(stdIn.isEnded)
        assertEquals(0L, stdIn.bytesRead)
        stdIn.byteOrder = KNodeByteOrder.BIG_ENDIAN
        assertEquals(KNodeByteOrder.BIG_ENDIAN, stdIn.byteOrder)
        stdIn.pause()
        assertTrue(stdIn.isPaused)
        stdIn.resume()
        assertFalse(stdIn.isPaused)
        stdIn.unshift(KNodeBuffer.EMPTY)
        stdIn.unshift(KNodeBuffer.from("buf"))
        val loop = KNodeEventLoop()
        var popped: KNodeBuffer? = null
        var zeroRead: KNodeBuffer? = KNodeBuffer.from("x")
        loop.withCurrent {
            stdIn.read(0).then { zeroRead = it }
            stdIn.read(8).then { popped = it }
        }
        loop.run()
        assertNull(zeroRead)
        assertEquals("buf", popped?.toString())
        var stdInClosed = 0
        val d1 = stdIn.onData {}
        val d2 = stdIn.onEnd {}
        val d3 = stdIn.onError {}
        val d4 = stdIn.onClose { stdInClosed++ }
        d1.dispose(); d2.dispose(); d3.dispose()
        stdIn.dispose()
        stdIn.dispose()
        assertTrue(stdIn.isDisposed)
        assertEquals(1, stdInClosed)
        d4.dispose()

        val stdOut = Win32StdWritable(STD_OUTPUT_HANDLE, closeUnderlyingOnDispose = false)
        assertTrue(stdOut.isWritable)
        assertTrue(stdOut.write(KNodeBuffer.EMPTY))
        var finished = 0
        var closed = 0
        stdOut.onFinish { finished++ }
        stdOut.onClose { closed++ }
        stdOut.end(null)
        assertEquals(1, finished)
        assertTrue(stdOut.isFinished)
        assertFailsWith<KNodeSystemException> { stdOut.write(KNodeBuffer.from("after")) }
        stdOut.dispose()
        assertTrue(stdOut.isDisposed)
        assertEquals(1, closed)
        var flushErr: Throwable? = null
        loop.withCurrent {
            stdOut.flush().catchError { flushErr = it }
        }
        loop.run()
        assertEquals("EBADF", (flushErr as? KNodeSystemException)?.code)

        // Win32DynamicLibraryLoader edge cases
        Win32DynamicLibraryLoader.registerHook()
        assertNull(Win32DynamicLibraryLoader.openLibraryOrNull(""))
        assertFailsWith<KNodeSystemException> {
            Win32DynamicLibraryLoader.openLibrary("definitely_missing_knode_lib_xyz")
        }
        assertFalse(Win32DynamicLibraryLoader.loadModuleSymbol("", "Sym"))
        assertFalse(Win32DynamicLibraryLoader.loadModuleSymbol("definitely_missing_knode_lib_xyz", "Sym"))
        assertFalse(Win32DynamicLibraryLoader.loadModuleSymbol("kernel32.dll", "DefinitelyMissingSymbolXYZ"))
        assertTrue(Win32DynamicLibraryLoader.isLibraryLoaded("kernel32.dll"))
        assertNotNull(Win32DynamicLibraryLoader.openLibrary("ucrtbase.dll"))
        assertTrue(Win32DynamicLibraryLoader.freeLibrary("ucrtbase.dll"))
        assertFalse(Win32DynamicLibraryLoader.freeLibrary("ucrtbase.dll"))

        // Win32EventLoopHook timeout & closed paths
        val hook = Win32EventLoopHook()
        assertFalse(hook.isClosed)
        assertTrue(hook.currentTimeMillis() > 0L)
        assertTrue(hook.monotonicNanos() > 0L)
        assertFalse(hook.awaitIocpCompletion(0L))
        assertFalse(hook.waitForTimer(0L))
        assertFailsWith<KNodeSystemException> {
            hook.pollSocketReady(ULong.MAX_VALUE, Win32EventLoopHook.POLLIN_MASK, 0)
        }
        hook.close()
        assertTrue(hook.isClosed)
        hook.close()
        assertFalse(hook.awaitIocpCompletion(10L))
        assertFalse(hook.waitForTimer(10L))
    }
}
