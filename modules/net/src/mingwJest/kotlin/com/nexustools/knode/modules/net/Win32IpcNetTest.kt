package com.nexustools.knode.modules.net

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import platform.windows.DeleteFileW
import platform.windows.GetTempPathW

@OptIn(ExperimentalForeignApi::class)
@JestSuite("Win32IpcNet")
val win32IpcNetSuite = jestSuite("Win32IpcNet") {
    it("named pipe IPC echo works") {
        val pipePath = "\\\\.\\pipe\\knode-net-ipc-test-${KNodeProcess.pid}"
        var received = ""
        val done = CompletableDeferred<Unit>()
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
        server.onError { err ->
            if (!done.isCompleted) done.completeExceptionally(err)
        }
        server.onListening {
            val client = KNodeNet.connect(KNodeNetConnectOptions(path = pipePath))
            client.onError { err ->
                if (!done.isCompleted) done.completeExceptionally(err)
            }
            client.onConnect { client.write("win32") }
            client.onData { received += it.toString() }
            client.onEnd {
                server.close()
                    .then { if (!done.isCompleted) done.complete(Unit) }
                    .catchError { err -> if (!done.isCompleted) done.completeExceptionally(err) }
            }
        }
        try {
            server.listen(KNodeNetListenOptions(path = pipePath))
            withTimeout(15_000L) { done.await() }
            expect(received).toBe("pipe:win32")
        } finally {
            server.close()
        }
    }

    it("windows AF_UNIX IPC echo supports half-close") {
        val tempDir = memScoped {
            val buf = allocArray<UShortVar>(512)
            val n = GetTempPathW(512u, buf)
            if (n > 0u) buf.toKString().trimEnd('\\') else "C:\\Windows\\Temp"
        }
        val sockPath = "$tempDir\\knode-net-afunix-${KNodeProcess.pid}.sock"
        var received = ""
        val done = CompletableDeferred<Unit>()
        val server = KNodeNet.createServer { conn ->
            conn.onData { chunk ->
                conn.write("afunix:" + chunk.toString())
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
            expect(received).toBe("afunix:hello")
        } finally {
            server.close()
            DeleteFileW(sockPath)
        }
    }
}
