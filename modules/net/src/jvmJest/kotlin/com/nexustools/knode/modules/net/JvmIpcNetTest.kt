package com.nexustools.knode.modules.net

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jvm.KNodeJvmIoSupport
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import java.nio.file.Files

@JestSuite("JvmIpcNet")
val jvmIpcNetSuite = jestSuite("JvmIpcNet") {
    it("unix domain socket IPC echo works on JDK 16+") {
        if (!KNodeJvmIoSupport.isUnixDomainSocketSupported()) return@it
        val dir = Files.createTempDirectory("knode-net-ipc-")
        val sockPath = dir.resolve("test.sock").toString()
        var received = ""
        val done = CompletableDeferred<Unit>()
        val server = KNodeNet.createServer { conn ->
            conn.onData { chunk ->
                conn.write("ipc:" + chunk.toString())
                conn.end()
            }
        }
        server.onError { err ->
            if (!done.isCompleted) done.completeExceptionally(err)
        }
        server.onListening {
            val client = KNodeNet.connect(KNodeNetConnectOptions(path = sockPath))
            client.onError { err ->
                if (!done.isCompleted) done.completeExceptionally(err)
            }
            client.onConnect { client.write("hello") }
            client.onData { received += it.toString() }
            client.onEnd {
                server.close()
                    .then { if (!done.isCompleted) done.complete(Unit) }
                    .catchError { err -> if (!done.isCompleted) done.completeExceptionally(err) }
            }
        }
        try {
            server.listen(KNodeNetListenOptions(path = sockPath))
            withTimeout(15_000L) { done.await() }
            expect(received).toBe("ipc:hello")
        } finally {
            server.close()
            Files.deleteIfExists(dir.resolve("test.sock"))
            Files.deleteIfExists(dir)
        }
    }

    it("covers JvmCommonNetSupport ip formatting, mapIoException, localAddress bind, and socket options") {
        expect(JvmCommonNetSupport.formatIpFromBytes(byteArrayOf(127, 0, 0, 1))).toBe("127.0.0.1")
        val v6Bytes = ByteArray(16).apply { this[15] = 1 }
        expect(JvmCommonNetSupport.formatIpFromBytes(v6Bytes)).toBe("0:0:0:0:0:0:0:1")

        expect(JvmCommonNetSupport.mapIoException("bind", java.net.BindException("in use")).code).toBe("EADDRINUSE")
        expect(JvmCommonNetSupport.mapIoException("connect", java.net.ConnectException("refused")).code).toBe("ECONNREFUSED")
        expect(JvmCommonNetSupport.mapIoException("connect", java.net.SocketTimeoutException("slow")).code).toBe("ETIMEDOUT")
        expect(JvmCommonNetSupport.mapIoException("lookup", java.net.UnknownHostException("nx")).code).toBe("ENOTFOUND")
        expect(JvmCommonNetSupport.mapIoException("open", java.io.FileNotFoundException("nope")).code).toBe("ENOENT")
        expect(JvmCommonNetSupport.mapIoException("read", java.io.EOFException("eof")).code).toBe("EOF")
        expect(JvmCommonNetSupport.mapIoException("read", java.io.IOException("Connection reset by peer")).code).toBe("ECONNRESET")
        expect(JvmCommonNetSupport.mapIoException("write", java.io.IOException("Broken pipe")).code).toBe("EPIPE")
        expect(JvmCommonNetSupport.mapIoException("bind", java.io.IOException("Address already in use")).code).toBe("EADDRINUSE")
        expect(JvmCommonNetSupport.mapIoException("connect", java.io.IOException("Connection refused")).code).toBe("ECONNREFUSED")
        expect(JvmCommonNetSupport.mapIoException("open", java.io.IOException("No such file")).code).toBe("ENOENT")
        expect(JvmCommonNetSupport.mapIoException("open", java.io.IOException("Permission denied")).code).toBe("EACCES")
        expect(JvmCommonNetSupport.mapIoException("io", java.io.IOException("other error")).code).toBe("EIO")

        val listener = PlatformNet.listenTcp(KNodeNetListenOptions(host = "127.0.0.1", port = 0))
        try {
            val port = listener.boundAddress.port
            val client = PlatformNet.connectTcp(
                "127.0.0.1",
                port,
                KNodeNetConnectOptions(
                    host = "127.0.0.1",
                    port = port,
                    localAddress = "127.0.0.1",
                    localPort = 0,
                    timeoutMs = 2000L
                )
            )
            val peer = listener.acceptNext()!!
            try {
                expect(client.localAddress).toBe("127.0.0.1")
                expect((client.localPort ?: 0) > 0).toBe(true)
                expect(client.remoteAddress).toBe("127.0.0.1")
                expect(client.remotePort).toBe(port)
                expect(client.remoteFamily).toBe("IPv4")
                client.setNoDelay(true)
                client.setKeepAlive(true, 1000L)
                client.writeBytes("jvm-net".encodeToByteArray())
                client.shutdownWrite()
                val read = peer.readChunk(64)?.decodeToString()
                expect(read).toBe("jvm-net")
            } finally {
                client.close()
                peer.close()
            }
        } finally {
            listener.close()
        }
    }
}
