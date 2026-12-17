@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    com.nexustools.knode.runtime.KNodeInternalNativeSpi::class
)

package com.nexustools.knode.desktop.windows

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import platform.windows.STD_INPUT_HANDLE
import platform.windows.STD_OUTPUT_HANDLE

@JestSuite("Win32Backend")
val win32BackendSuite = jestSuite("Win32Backend") {
    describe("Win32Backend") {
        it("processBackendAndErrorTranslatorWorkAgainstRealWin32Apis") {
            Win32DesktopRuntime.install()
            expect(Win32DesktopRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.platform).toBe("win32")
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
            expect(KNodeProcess.execPath.isNotEmpty()).toBe(true)
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)

            val mem = KNodeProcess.memoryUsage()
            expect(mem.rss).toBeGreaterThan(0L)

            KNodeProcess.env["KNODE_WIN32_TEST"] = "active"
            expect(KNodeProcess.env["KNODE_WIN32_TEST"]).toBe("active")
            KNodeProcess.env.remove("KNODE_WIN32_TEST")

            expect(Win32ErrorTranslator.translate(2)).toBe("ENOENT")
            expect(Win32ErrorTranslator.translate(5)).toBe("EACCES")
            expect {
                KNodeProcess.chdir("Z:\\definitely_missing_knode_dir_987654")
            }.toThrow(KNodeSystemException::class)

            expect(KNodeProcess.stdin is Win32StdReadable).toBe(true)
            expect(KNodeProcess.stdout is Win32StdWritable).toBe(true)
            expect(KNodeProcess.stderr is Win32StdWritable).toBe(true)
            expect(KNodeProcess.stdout.isWritable).toBe(true)
            var drainCount = 0
            val disp = KNodeProcess.stdout.onDrain { drainCount++ }
            KNodeProcess.stdout.flush()
            expect(drainCount).toBe(1)
            disp.dispose()
        }

        it("dynamicLibraryLoaderAndIocpEventLoopHookOperate") {
            val kernel32 = Win32DynamicLibraryLoader.getModuleHandle("kernel32.dll")
            expect(kernel32).toBeNotNull()
            val proc = Win32DynamicLibraryLoader.getProcAddress(kernel32!!, "GetCurrentProcessId")
            expect(proc).toBeNotNull()

            val hook = Win32EventLoopHook()
            try {
                hook.wakeUp()
                expect(hook.awaitIocpCompletion(500L)).toBe(true)
                hook.armWaitableTimer(5L)
                expect(hook.waitForTimer(1000L)).toBe(true)

                val loop = KNodeEventLoop(hook = hook)
                var ran = false
                loop.withCurrent {
                    loop.setTimeout(5L) {
                        ran = true
                        loop.stop(0)
                    }
                }
                expect(loop.run()).toBe(0)
                expect(ran).toBe(true)
            } finally {
                hook.close()
            }
        }

        it("errorTranslatorProcessStreamsDynamicLoaderAndHookBranchesAreCovered") {
            // Win32ErrorTranslator mappings
            expect(Win32ErrorTranslator.translate(0u)).toBe("OK")
            expect(Win32ErrorTranslator.translate(3)).toBe("ENOENT")
            expect(Win32ErrorTranslator.translate(203)).toBe("ENOENT")
            expect(Win32ErrorTranslator.translate(4)).toBe("EMFILE")
            expect(Win32ErrorTranslator.translate(6)).toBe("EBADF")
            expect(Win32ErrorTranslator.translate(8)).toBe("ENOMEM")
            expect(Win32ErrorTranslator.translate(87)).toBe("EINVAL")
            expect(Win32ErrorTranslator.translate(109)).toBe("EPIPE")
            expect(Win32ErrorTranslator.translate(231)).toBe("EBUSY")
            expect(Win32ErrorTranslator.translate(145)).toBe("ENOTEMPTY")
            expect(Win32ErrorTranslator.translate(183)).toBe("EEXIST")
            expect(Win32ErrorTranslator.translate(267)).toBe("ENOTDIR")
            expect(Win32ErrorTranslator.translate(10014)).toBe("EFAULT")
            expect(Win32ErrorTranslator.translate(10035)).toBe("EAGAIN")
            expect(Win32ErrorTranslator.translate(10036)).toBe("EINPROGRESS")
            expect(Win32ErrorTranslator.translate(10048)).toBe("EADDRINUSE")
            expect(Win32ErrorTranslator.translate(10049)).toBe("EADDRNOTAVAIL")
            expect(Win32ErrorTranslator.translate(10051)).toBe("ENETUNREACH")
            expect(Win32ErrorTranslator.translate(10053)).toBe("ECONNABORTED")
            expect(Win32ErrorTranslator.translate(10054)).toBe("ECONNRESET")
            expect(Win32ErrorTranslator.translate(10056)).toBe("EISCONN")
            expect(Win32ErrorTranslator.translate(10057)).toBe("ENOTCONN")
            expect(Win32ErrorTranslator.translate(10060)).toBe("ETIMEDOUT")
            expect(Win32ErrorTranslator.translate(10061)).toBe("ECONNREFUSED")
            expect(Win32ErrorTranslator.translate(10065)).toBe("EHOSTUNREACH")
            expect(Win32ErrorTranslator.translate(999999)).toBe("WIN32_999999")
            expect(Win32ErrorTranslator.formatMessage(2u).isNotBlank()).toBe(true)
            val exWithPaths = Win32ErrorTranslator.toSystemException("rename", 5u, path = "C:\\a", dest = "C:\\b")
            expect(exWithPaths.code).toBe("EACCES")
            expect(exWithPaths.message).toContain("'C:\\a' -> 'C:\\b'")

            // Win32ProcessBackend additional methods
            val backend = Win32ProcessBackend()
            expect(backend.ppid).toBeGreaterThanOrEqual(0)
            expect(backend.arch.isNotBlank()).toBe(true)
            expect(backend.argv.isNotEmpty()).toBe(true)
            expect(backend.execArgv).toEqual(emptyList<String>())
            backend.setEnv("KNODE_WIN32_TMP", "123")
            expect(backend.getEnv("KNODE_WIN32_TMP")).toBe("123")
            expect(backend.envSnapshot()["KNODE_WIN32_TMP"]).toBe("123")
            backend.unsetEnv("KNODE_WIN32_TMP")
            backend.unsetEnv("KNODE_WIN32_TMP") // already unset (ERROR_ENVVAR_NOT_FOUND)
            expect(backend.getEnv("KNODE_WIN32_TMP")).toBeNull()
            expect { backend.chdir("") }.toThrow(KNodeSystemException::class)
            expect { backend.kill(-1, "0") }.toThrow(KNodeSystemException::class)
            expect(backend.kill(backend.pid, "0")).toBe(true)
            var badSigCode: String? = null
            try {
                backend.kill(backend.pid, "SIGBOGUS")
            } catch (err: KNodeException) {
                badSigCode = err.code
            }
            expect(badSigCode).toBe("ERR_UNKNOWN_SIGNAL")
            expect { backend.kill(backend.pid, "SIGUSR1") }.toThrow(KNodeUnsupportedCapabilityException::class)

            // Win32StdReadable & Win32StdWritable non-blocking state/listener/error paths
            val stdIn = Win32StdReadable(STD_INPUT_HANDLE, closeUnderlyingOnDispose = false)
            expect(stdIn.isReadable).toBe(true)
            expect(stdIn.isPaused).toBe(false)
            expect(stdIn.isEnded).toBe(false)
            expect(stdIn.bytesRead).toBe(0L)
            stdIn.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(stdIn.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
            stdIn.pause()
            expect(stdIn.isPaused).toBe(true)
            stdIn.resume()
            expect(stdIn.isPaused).toBe(false)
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
            expect(zeroRead).toBeNull()
            expect(popped?.toString()).toBe("buf")
            var stdInClosed = 0
            val d1 = stdIn.onData {}
            val d2 = stdIn.onEnd {}
            val d3 = stdIn.onError {}
            val d4 = stdIn.onClose { stdInClosed++ }
            d1.dispose(); d2.dispose(); d3.dispose()
            stdIn.dispose()
            stdIn.dispose()
            expect(stdIn.isDisposed).toBe(true)
            expect(stdInClosed).toBe(1)
            d4.dispose()

            val stdOut = Win32StdWritable(STD_OUTPUT_HANDLE, closeUnderlyingOnDispose = false)
            expect(stdOut.isWritable).toBe(true)
            expect(stdOut.write(KNodeBuffer.EMPTY)).toBe(true)
            var finished = 0
            var closed = 0
            stdOut.onFinish { finished++ }
            stdOut.onClose { closed++ }
            stdOut.end(null)
            expect(finished).toBe(1)
            expect(stdOut.isFinished).toBe(true)
            expect { stdOut.write(KNodeBuffer.from("after")) }.toThrow(KNodeSystemException::class)
            stdOut.dispose()
            expect(stdOut.isDisposed).toBe(true)
            expect(closed).toBe(1)
            var flushErr: Throwable? = null
            loop.withCurrent {
                stdOut.flush().catchError { flushErr = it }
            }
            loop.run()
            expect((flushErr as? KNodeSystemException)?.code).toBe("EBADF")

            // Win32DynamicLibraryLoader edge cases
            Win32DynamicLibraryLoader.registerHook()
            expect(Win32DynamicLibraryLoader.openLibraryOrNull("")).toBeNull()
            expect {
                Win32DynamicLibraryLoader.openLibrary("definitely_missing_knode_lib_xyz")
            }.toThrow(KNodeSystemException::class)
            expect(Win32DynamicLibraryLoader.loadModuleSymbol("", "Sym")).toBe(false)
            expect(Win32DynamicLibraryLoader.loadModuleSymbol("definitely_missing_knode_lib_xyz", "Sym")).toBe(false)
            expect(Win32DynamicLibraryLoader.loadModuleSymbol("kernel32.dll", "DefinitelyMissingSymbolXYZ")).toBe(false)
            expect(Win32DynamicLibraryLoader.isLibraryLoaded("kernel32.dll")).toBe(true)
            expect(Win32DynamicLibraryLoader.openLibrary("ucrtbase.dll")).toBeNotNull()
            expect(Win32DynamicLibraryLoader.freeLibrary("ucrtbase.dll")).toBe(true)
            expect(Win32DynamicLibraryLoader.freeLibrary("ucrtbase.dll")).toBe(false)

            // Win32EventLoopHook timeout & closed paths
            val hook = Win32EventLoopHook()
            expect(hook.isClosed).toBe(false)
            expect(hook.currentTimeMillis()).toBeGreaterThan(0L)
            expect(hook.monotonicNanos()).toBeGreaterThan(0L)
            expect(hook.awaitIocpCompletion(0L)).toBe(false)
            expect(hook.waitForTimer(0L)).toBe(false)
            expect {
                hook.pollSocketReady(ULong.MAX_VALUE, Win32EventLoopHook.POLLIN_MASK, 0)
            }.toThrow(KNodeSystemException::class)
            hook.close()
            expect(hook.isClosed).toBe(true)
            hook.close()
            expect(hook.awaitIocpCompletion(10L)).toBe(false)
            expect(hook.waitForTimer(10L)).toBe(false)
        }
    }
}
