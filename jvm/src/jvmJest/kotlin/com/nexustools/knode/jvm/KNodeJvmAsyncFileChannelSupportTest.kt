package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import java.nio.file.Files
import java.nio.file.StandardOpenOption

@JestSuite("KNodeJvmAsyncFileChannelSupport")
val knodeJvmAsyncFileChannelSupportSuite = jestSuite("KNodeJvmAsyncFileChannelSupport") {
    describe("KNodeJvmAsyncFileChannelSupport") {
        it("asyncFileChannelReadsWritesAndPropagatesClosedChannelErrors") {
            val tempFile = Files.createTempFile("knode-afc", ".dat")
            val loop = KNodeEventLoop()
            try {
                val ch = KNodeJvmAsyncFileChannelSupport.open(
                    tempFile,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.READ,
                    StandardOpenOption.WRITE
                )
                var bytesWritten = -1
                var readBack: KNodeBuffer? = null
                var pastEof: KNodeBuffer? = null

                loop.withCurrent {
                    KNodeJvmAsyncFileChannelSupport.writeAsync(
                        ch,
                        position = 0L,
                        buffer = KNodeBuffer.from("async-io-payload")
                    ).thenCompose { written ->
                        bytesWritten = written
                        KNodeJvmAsyncFileChannelSupport.readAsync(ch, position = 0L, length = 32)
                    }.thenCompose { buf ->
                        readBack = buf
                        KNodeJvmAsyncFileChannelSupport.readAsync(ch, position = 1024L, length = 16, eventLoop = loop)
                    }.then { eofBuf ->
                        pastEof = eofBuf
                        loop.stop(0)
                    }
                }
                loop.run()

                expect(bytesWritten).toBe(16)
                expect(readBack?.toString()).toBe("async-io-payload")
                expect(pastEof?.length).toBe(0)

                ch.close()
                var readErr: Throwable? = null
                var writeErr: Throwable? = null
                loop.withCurrent {
                    KNodeJvmAsyncFileChannelSupport.readAsync(ch, 0L, 4, loop).catchError {
                        readErr = it
                        KNodeBuffer.EMPTY
                    }
                    KNodeJvmAsyncFileChannelSupport.writeAsync(ch, 0L, KNodeBuffer.from("x"), loop).catchError {
                        writeErr = it
                        0
                    }
                }
                loop.run()
                expect((readErr as? KNodeSystemException)?.code).toBe("EIO")
                expect((writeErr as? KNodeSystemException)?.code).toBe("EIO")
                expect(readErr?.cause).toBeNotNull()
            } finally {
                Files.deleteIfExists(tempFile)
            }
        }

        it("killsChildProcessWithPosixSignalsOnUnix") {
            if (!System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                val p1 = ProcessBuilder("/bin/sleep", "5").start()
                try {
                    expect(KNodeJvmPlatformRuntime.killProcess(p1.pid().toInt(), "SIGTERM")).toBe(true)
                    p1.waitFor()
                } finally {
                    p1.destroyForcibly()
                }
                val p2 = ProcessBuilder("/bin/sleep", "5").start()
                try {
                    expect(KNodeJvmPlatformRuntime.killProcess(p2.pid().toInt(), "SIGKILL")).toBe(true)
                    p2.waitFor()
                } finally {
                    p2.destroyForcibly()
                }
            }
        }
    }
}
