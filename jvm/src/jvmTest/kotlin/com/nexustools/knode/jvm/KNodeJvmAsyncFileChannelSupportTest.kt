package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KNodeJvmAsyncFileChannelSupportTest {
    @Test
    fun asyncFileChannelReadsWritesAndPropagatesClosedChannelErrors() {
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
                    buffer = KNodeBuffer.from("async-io-payload"),
                    eventLoop = loop
                ).thenCompose { written ->
                    bytesWritten = written
                    KNodeJvmAsyncFileChannelSupport.readAsync(ch, position = 0L, length = 32, eventLoop = loop)
                }.thenCompose { buf ->
                    readBack = buf
                    KNodeJvmAsyncFileChannelSupport.readAsync(ch, position = 1024L, length = 16, eventLoop = loop)
                }.then { eofBuf ->
                    pastEof = eofBuf
                    loop.stop(0)
                }
            }
            loop.run()

            assertEquals(16, bytesWritten)
            assertEquals("async-io-payload", readBack?.toString())
            assertEquals(0, pastEof?.length)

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
            assertEquals("EIO", (readErr as? KNodeSystemException)?.code)
            assertEquals("EIO", (writeErr as? KNodeSystemException)?.code)
            assertTrue(readErr?.cause != null)
        } finally {
            Files.deleteIfExists(tempFile)
        }
    }
}
