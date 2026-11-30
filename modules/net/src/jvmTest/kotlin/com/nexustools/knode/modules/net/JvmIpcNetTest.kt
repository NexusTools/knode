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
}
