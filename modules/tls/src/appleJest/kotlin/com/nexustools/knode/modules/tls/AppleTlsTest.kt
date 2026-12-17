@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.net.KNodeNet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import platform.Network.nw_error_domain_dns
import platform.Network.nw_error_domain_posix
import platform.Network.nw_error_domain_tls
import platform.Network.nw_path_status_invalid
import platform.Network.nw_path_status_satisfiable
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_status_unsatisfied
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.Security.errSSLClosedGraceful
import platform.Security.errSSLClosedNoNotify
import platform.posix.ECONNREFUSED
import platform.posix.ECONNRESET
import platform.posix.ENOTCONN
import kotlin.concurrent.atomics.AtomicBoolean

@JestSuite("AppleTls")
val appleTlsSuite = jestSuite("AppleTls") {
    it("shouldFailFastOnWaitingState classifies transient waiting vs terminal handshake errors") {
        // Transient waiting states should NOT fail fast
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = null,
                errorCode = 0,
                pathStatus = null
            )
        ).toBe(false)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_dns,
                errorCode = -65554,
                pathStatus = nw_path_status_unsatisfied
            )
        ).toBe(false)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNRESET,
                pathStatus = nw_path_status_satisfied
            )
        ).toBe(false)

        // verifyRejected or TLS domain errors MUST fail fast
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = true,
                errorDomain = null,
                errorCode = 0,
                pathStatus = null
            )
        ).toBe(true)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_tls,
                errorCode = -9807,
                pathStatus = nw_path_status_unsatisfied
            )
        ).toBe(true)

        // ECONNREFUSED fails fast ONLY when path status is satisfied
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = nw_path_status_satisfied
            )
        ).toBe(true)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = nw_path_status_unsatisfied
            )
        ).toBe(false)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = nw_path_status_satisfiable
            )
        ).toBe(false)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = nw_path_status_invalid
            )
        ).toBe(false)
        expect(
            shouldFailFastOnWaitingState(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = null
            )
        ).toBe(false)
    }

    it("AppleTlsBackend connectTls cancel hook aborts in-flight handshake immediately") {
        withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val accepted = CompletableDeferred<com.nexustools.knode.api.KNodeNetSocket>()
                    val tcpServer = KNodeNet.createServer { raw ->
                        raw.onError { }
                        if (!accepted.isCompleted) accepted.complete(raw)
                    }
                    val portDeferred = CompletableDeferred<Int>()
                    tcpServer.onError { err ->
                        if (!portDeferred.isCompleted) portDeferred.completeExceptionally(err)
                    }
                    tcpServer.listen(0, "127.0.0.1") {
                        portDeferred.complete(tcpServer.address()!!.port)
                    }
                    val port = portDeferred.await()

                    try {
                        val cancelHookDeferred = CompletableDeferred<() -> Unit>()
                        val connectDeferred = async {
                            try {
                                PlatformTls.connectTls(
                                    KNodeTlsConnectOptions(
                                        port = port,
                                        host = "127.0.0.1",
                                        servername = "localhost",
                                        timeoutMs = 15_000L
                                    )
                                ) { hook ->
                                    if (!cancelHookDeferred.isCompleted) cancelHookDeferred.complete(hook)
                                }
                                null
                            } catch (err: Throwable) {
                                err
                            }
                        }

                        accepted.await()
                        val cancelHook = cancelHookDeferred.await()
                        val startMs = KNodeEventLoop.current().hook.currentTimeMillis()
                        cancelHook()
                        val err = connectDeferred.await()
                        val elapsedMs = KNodeEventLoop.current().hook.currentTimeMillis() - startMs

                        expect(err).toBeNotNull()
                        expect(err is KNodeException).toBe(true)
                        expect((err as KNodeException).code).toBe("ERR_TLS_HANDSHAKE")
                        expect(elapsedMs < 3_000L).toBe(true)
                    } finally {
                        if (accepted.isCompleted) {
                            accepted.await().destroy()
                        }
                        tcpServer.close().await()
                    }
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }
    }

    it("TLSSocket.destroy() invokes onCancelHook during blocked connectTls without hanging") {
        withTimeout(10_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val accepted = CompletableDeferred<com.nexustools.knode.api.KNodeNetSocket>()
                    val tcpServer = KNodeNet.createServer { raw ->
                        raw.onError { }
                        if (!accepted.isCompleted) accepted.complete(raw)
                    }
                    val portDeferred = CompletableDeferred<Int>()
                    tcpServer.onError { err ->
                        if (!portDeferred.isCompleted) portDeferred.completeExceptionally(err)
                    }
                    tcpServer.listen(0, "127.0.0.1") {
                        portDeferred.complete(tcpServer.address()!!.port)
                    }
                    val port = portDeferred.await()

                    try {
                        val sock = TLSSocket()
                        sock.onError { }
                        sock.connectTls(
                            KNodeTlsConnectOptions(port = port, host = "127.0.0.1", servername = "localhost", timeoutMs = 10_000L),
                            null
                        )
                        accepted.await()

                        val startMs = KNodeEventLoop.current().hook.currentTimeMillis()
                        sock.destroy()
                        val elapsedMs = KNodeEventLoop.current().hook.currentTimeMillis() - startMs

                        expect(sock.destroyed).toBe(true)
                        expect(sock.connecting).toBe(false)
                        expect(elapsedMs < 2_000L).toBe(true)
                    } finally {
                        if (accepted.isCompleted) {
                            accepted.await().destroy()
                        }
                        tcpServer.close().await()
                    }
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }
    }

    it("classifyWaitingStateAction restarts once on satisfied recoverable error and fails fast on repeat") {
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNRESET,
                pathStatus = nw_path_status_satisfied,
                restartAttempts = 0
            )
        ).toEqual(WaitingStateAction.RESTART_ONCE)
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNRESET,
                pathStatus = nw_path_status_satisfied,
                restartAttempts = 1
            )
        ).toEqual(WaitingStateAction.FAIL_FAST)
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_dns,
                errorCode = -65554,
                pathStatus = nw_path_status_satisfied,
                restartAttempts = 0
            )
        ).toEqual(WaitingStateAction.RESTART_ONCE)
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_dns,
                errorCode = -65554,
                pathStatus = nw_path_status_unsatisfied,
                restartAttempts = 0
            )
        ).toEqual(WaitingStateAction.CONTINUE_WAITING)
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_posix,
                errorCode = ECONNREFUSED,
                pathStatus = nw_path_status_satisfied,
                restartAttempts = 0
            )
        ).toEqual(WaitingStateAction.FAIL_FAST)
        expect(
            classifyWaitingStateAction(
                verifyRejected = false,
                errorDomain = nw_error_domain_tls,
                errorCode = -9807,
                pathStatus = nw_path_status_unsatisfied,
                restartAttempts = 0
            )
        ).toEqual(WaitingStateAction.FAIL_FAST)
    }

    it("isGracefulEofReadError rejects POSIX socket resets and accepts graceful TLS close") {
        expect(isGracefulEofReadError(nw_error_domain_posix, ECONNRESET)).toBe(false)
        expect(isGracefulEofReadError(nw_error_domain_posix, ENOTCONN)).toBe(false)
        expect(isGracefulEofReadError(nw_error_domain_tls, errSSLClosedGraceful)).toBe(true)
        expect(isGracefulEofReadError(nw_error_domain_tls, errSSLClosedNoNotify)).toBe(true)
    }

    it("classifyAppleNwReceive distinguishes non-final complete events from true EOF and errors") {
        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 0,
                    isComplete = true,
                    isFinal = false,
                    hasError = false,
                    errorDomain = 0,
                    errorCode = 0
                )
            )
        ).toEqual(AppleNwReceiveAction.CONTINUE)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 512,
                    isComplete = true,
                    isFinal = false,
                    hasError = false,
                    errorDomain = 0,
                    errorCode = 0
                )
            )
        ).toEqual(AppleNwReceiveAction.DATA_CONTINUE)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 512,
                    isComplete = true,
                    isFinal = true,
                    hasError = false,
                    errorDomain = 0,
                    errorCode = 0
                )
            )
        ).toEqual(AppleNwReceiveAction.DATA_AND_EOF)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 0,
                    isComplete = true,
                    isFinal = true,
                    hasError = false,
                    errorDomain = 0,
                    errorCode = 0
                )
            )
        ).toEqual(AppleNwReceiveAction.EOF)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 0,
                    isComplete = false,
                    isFinal = false,
                    hasError = true,
                    errorDomain = nw_error_domain_posix.toInt(),
                    errorCode = ECONNRESET
                )
            )
        ).toEqual(AppleNwReceiveAction.ERROR)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 64,
                    isComplete = false,
                    isFinal = false,
                    hasError = true,
                    errorDomain = nw_error_domain_posix.toInt(),
                    errorCode = ECONNRESET
                )
            )
        ).toEqual(AppleNwReceiveAction.DATA_AND_ERROR)

        expect(
            classifyAppleNwReceive(
                AppleNwReceiveResult(
                    bytesRead = 0,
                    isComplete = true,
                    isFinal = true,
                    hasError = true,
                    errorDomain = nw_error_domain_tls.toInt(),
                    errorCode = errSSLClosedGraceful
                )
            )
        ).toEqual(AppleNwReceiveAction.EOF)
    }

    it("multi-chunk TLS loopback transfers all chunks intact using default send context") {
        val (certPem, keyPem) = generateSelfSignedRsaCertSuspend("multi-chunk.local")
        val expected = "chunk-1|" + "chunk-2|".repeat(256) + "|chunk-3"
        val received = withTimeout(15_000L) {
            CoroutineScope(Dispatchers.Default).async {
                val prev = KNodeEventLoop.setCurrent(KNodeEventLoop.default)
                try {
                    val server = KNodeTls.createServer(
                        KNodeTlsOptions(
                            cert = KNodeBuffer.from(certPem),
                            key = KNodeBuffer.from(keyPem)
                        )
                    ) { socket ->
                        socket.onError { }
                        socket.onData {
                            val part1 = "chunk-1|"
                            val part2 = "chunk-2|".repeat(256)
                            val part3 = "|chunk-3"
                            socket.write(KNodeBuffer.from(part1))
                            socket.write(KNodeBuffer.from(part2))
                            socket.end(KNodeBuffer.from(part3))
                        }
                    }
                    val portDef = CompletableDeferred<Int>()
                    server.listen(0, "127.0.0.1") { portDef.complete(server.address()!!.port) }
                    val port = portDef.await()
                    try {
                        val done = CompletableDeferred<String>()
                        val acc = StringBuilder()
                        val client = TLSSocket()
                        client.onData { buf -> acc.append(buf.toString()) }
                        client.onEnd {
                            client.destroy()
                            if (!done.isCompleted) done.complete(acc.toString())
                        }
                        client.onError { err ->
                            client.destroy()
                            if (!done.isCompleted) done.completeExceptionally(err)
                        }
                        client.connectTls(
                            KNodeTlsConnectOptions(
                                port = port,
                                host = "127.0.0.1",
                                servername = "multi-chunk.local",
                                ca = listOf(KNodeBuffer.from(certPem)),
                                rejectUnauthorized = true
                            )
                        ) {
                            client.write(KNodeBuffer.from("go"))
                        }
                        done.await()
                    } finally {
                        server.close().await()
                    }
                } finally {
                    KNodeEventLoop.setCurrent(prev)
                }
            }.await()
        }
        expect(received).toBe(expected)
    }
}
