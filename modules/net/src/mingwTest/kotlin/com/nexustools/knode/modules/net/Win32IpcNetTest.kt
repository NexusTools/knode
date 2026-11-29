package com.nexustools.knode.modules.net

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.windows.DeleteFileW
import platform.windows.GetTempPathW
import kotlin.test.Test
import kotlin.test.assertEquals

class Win32IpcNetTest {
    @Test
    fun namedPipeIpcEchoWorks() {
        val pipePath = "\\\\.\\pipe\\knode-net-ipc-test-${KNodeProcess.pid}"
        val loop = KNodeEventLoop.current()
        var received = ""
        var failure: Throwable? = null
        val server = KNodeNet.createServer { conn ->
            conn.onData { chunk ->
                conn.write("pipe:" + chunk.toString())
                conn.end().then {
                    // Win32 Named Pipes do not have half-close FIN; destroy server handle once reply is flushed.
                    conn.destroy()
                    Unit
                }
            }
        }
        server.onError { failure = it }
        server.onListening {
            val client = KNodeNet.connect(KNodeNetConnectOptions(path = pipePath))
            client.onError { failure = it }
            client.onConnect { client.write("win32") }
            client.onData { received += it.toString() }
            client.onEnd { server.close() }
        }
        loop.withCurrent {
            server.listen(KNodeNetListenOptions(path = pipePath))
        }
        loop.run()
        if (failure != null) throw failure!!
        assertEquals("pipe:win32", received)
    }

    @OptIn(ExperimentalForeignApi::class)
    @Test
    fun windowsAfUnixIpcEchoSupportsHalfClose() {
        val tempDir = memScoped {
            val buf = allocArray<UShortVar>(512)
            val n = GetTempPathW(512u, buf)
            if (n > 0u) buf.toKString().trimEnd('\\') else "C:\\Windows\\Temp"
        }
        val sockPath = "$tempDir\\knode-net-afunix-${KNodeProcess.pid}.sock"
        val loop = KNodeEventLoop.current()
        var received = ""
        var failure: Throwable? = null
        val server = KNodeNet.createServer { conn ->
            conn.onData { chunk ->
                conn.write("afunix:" + chunk.toString())
                conn.end()
            }
        }
        server.onError { failure = it }
        server.onListening {
            val client = KNodeNet.connect(KNodeNetConnectOptions(path = sockPath))
            client.onError { failure = it }
            client.onConnect { client.write("hello") }
            client.onData { received += it.toString() }
            client.onEnd { server.close() }
        }
        try {
            loop.withCurrent {
                server.listen(KNodeNetListenOptions(path = sockPath))
            }
            loop.run()
            if (failure != null) throw failure!!
            assertEquals("afunix:hello", received)
        } finally {
            DeleteFileW(sockPath)
        }
    }
}
