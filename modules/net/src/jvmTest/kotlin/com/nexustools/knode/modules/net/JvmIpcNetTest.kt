package com.nexustools.knode.modules.net

import com.nexustools.knode.jvm.KNodeJvmIoSupport
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class JvmIpcNetTest {
    @Test
    fun unixDomainSocketIpcEchoWorksOnJdk16Plus() {
        if (!KNodeJvmIoSupport.isUnixDomainSocketSupported()) return
        val dir = Files.createTempDirectory("knode-net-ipc-")
        val sockPath = dir.resolve("test.sock").toString()
        val loop = KNodeEventLoop.current()
        var received = ""
        var failure: Throwable? = null
        val server = KNodeNet.createServer { conn ->
            conn.onData { chunk ->
                conn.write("ipc:" + chunk.toString())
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
            assertEquals("ipc:hello", received)
        } finally {
            Files.deleteIfExists(dir.resolve("test.sock"))
            Files.deleteIfExists(dir)
        }
    }
}
