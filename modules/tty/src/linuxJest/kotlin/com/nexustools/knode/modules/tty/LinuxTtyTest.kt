@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tty

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.usePinned
import platform.posix.SIGWINCH
import platform.posix.close
import platform.posix.getpid
import platform.posix.kill
import platform.posix.pipe
import platform.posix.read

@JestSuite("LinuxTty")
val linuxTtySuite = jestSuite("LinuxTty") {
    describe("LinuxTty") {
        it("pipeReadCancellationAndSigwinchResizeAndWriteLoopWork") {
            memScoped {
                val rwPipe = allocArray<IntVar>(2)
                expect(pipe(rwPipe)).toBe(0)
                val readFd = rwPipe[0]
                val writeFd = rwPipe[1]
                try {
                    val readLoop = KNodeEventLoop()
                    val chunks = mutableListOf<String>()
                    readLoop.addRef()
                    val timeout = readLoop.setTimeout(2_000L) {
                        readLoop.removeRef()
                    }
                    val readDisp = PlatformTty.startReadFd(readFd) { data ->
                        readLoop.enqueuePendingCallback {
                            if (data != null) {
                                chunks.add(data.decodeToString())
                                timeout.cancel()
                                readLoop.removeRef()
                            }
                        }
                        readLoop.hook.wakeUp()
                    }!!
                    PlatformTty.writeToFd(writeFd, "linux-tty-msg".encodeToByteArray())
                    readLoop.run()
                    readDisp.dispose()
                    expect(readDisp.isDisposed).toBe(true)
                    expect(chunks.joinToString("")).toBe("linux-tty-msg")

                    val outPipe = allocArray<IntVar>(2)
                    expect(pipe(outPipe)).toBe(0)
                    try {
                        PlatformTty.writeToFd(outPipe[1], "hello-linux-pipe".encodeToByteArray())
                        close(outPipe[1])
                        val outBuf = ByteArray(32)
                        val n = outBuf.usePinned { p ->
                            read(outPipe[0], p.addressOf(0), outBuf.size.convert()).toInt()
                        }
                        expect(outBuf.decodeToString(0, n)).toBe("hello-linux-pipe")
                    } finally {
                        close(outPipe[0])
                    }
                } finally {
                    close(readFd)
                    close(writeFd)
                }
            }

            val loop = KNodeEventLoop()
            val ws = NativeTtyWriteStream(1)
            var resized = false
            loop.withCurrent {
                loop.addRef()
                val timer = loop.setTimeout(2_000L) {
                    loop.removeRef()
                }
                val disp = ws.onResize {
                    resized = true
                    timer.cancel()
                    loop.removeRef()
                }
                kill(getpid(), SIGWINCH)
                loop.run()
                disp.dispose()
                expect(disp.isDisposed).toBe(true)
            }
            ws.dispose()
            expect(resized).toBe(true)
        }
    }
}
