package com.nexustools.knode.modules.dgram

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeDgram")
val knodeDgramSuite = jestSuite("KNodeDgram") {
    describe("KNodeDgram") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("dgramIpParserHandlesIpv4Ipv6ZoneIdsAndInvalidInputs") {
            expect(DgramIpParser.parseIpv4("127.0.0.1")).toEqual(byteArrayOf(127, 0, 0, 1))
            expect(DgramIpParser.parseIpv4("01.0.0.1")).toBeNull()
            expect(DgramIpParser.parseIpv4("256.0.0.1")).toBeNull()
            expect(DgramIpParser.parseIpv4("1.2.3")).toBeNull()

            val loopbackV6 = DgramIpParser.parseIpv6("::1%lo0")
            expect(loopbackV6).toBeNotNull()
            expect(loopbackV6!!.size).toBe(16)
            expect(loopbackV6[15]).toBe(1.toByte())

            val mapped = DgramIpParser.parseIpv6("::ffff:192.0.2.128")
            expect(mapped).toBeNotNull()
            expect(mapped!![12]).toBe(192.toByte())
            expect(mapped[15]).toBe(128.toByte())

            val fullV6 = DgramIpParser.parseIpv6("2001:db8:0:0:0:0:2:1")
            expect(fullV6).toBeNotNull()
            expect(DgramIpParser.parseIpv6("")).toBeNull()
            expect(DgramIpParser.parseIpv6("1::2::3")).toBeNull()
            expect(DgramIpParser.parseIpv6("1:2:3")).toBeNull()
            expect(DgramIpParser.parseIpv6("gggg::1")).toBeNull()
        }

        it("udp4SocketSendReceiveOptionsSliceAndErrorPathsWork") {
            KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
            expect(KNode.dgram).toBe(KNodeDgram)
            expect(KNode.isModuleLoaded(KNodeModuleId.DGRAM)).toBe(true)

            val loop = KNodeEventLoop()
            var reply = ""
            var remotePortSeen = -1
            var boundPortSeen = -1
            var bytesSent = -1
            var listeningCount = 0
            var closeCount = 0
            var failure: Throwable? = null
            var unsupported = false

            lateinit var server: KNodeDgramSocket
            lateinit var client: KNodeDgramSocket
            loop.withCurrent {
                try {
                    server = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                    client = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                } catch (_: KNodeUnsupportedCapabilityException) {
                    unsupported = true
                    return@withCurrent
                }

                expect { server.address() }.toThrow(KNodeException::class) // not bound yet
                expect {
                    client.send(KNodeBuffer.from("abc"), offset = 2, length = 5, port = 1234, address = "127.0.0.1")
                }.toThrow(KNodeException::class)

                server.onListening { listeningCount++ }
                server.onClose { closeCount++ }
                server.onMessage { msg, rinfo ->
                    server.send(KNodeBuffer.from("udp-pong:" + msg.toString()), port = rinfo.port, address = "127.0.0.1")
                        .catchError {
                            failure = it
                            0
                        }
                }
                server.onError { failure = it }
                client.onError { failure = it }
                client.onMessage { msg, rinfo ->
                    reply = msg.toString()
                    remotePortSeen = rinfo.port
                    client.close()
                    server.close()
                }

                server.bind(0, "127.0.0.1").thenCompose { bound ->
                    boundPortSeen = bound.port
                    expect(server.address().port).toBe(bound.port)
                    client.setBroadcast(true)
                    client.setTTL(64)
                    client.setMulticastTTL(1)
                    client.setMulticastLoopback(true)
                    client.unref().ref()
                    client.send(KNodeBuffer.from("--ping--"), offset = 2, length = 4, port = bound.port, address = "127.0.0.1")
                        .then { sent -> bytesSent = sent }
                }.catchError {
                    failure = it
                    0
                }
            }
            if (unsupported) return@it
            loop.run()
            failure?.let { throw it }
            expect(reply).toBe("udp-pong:ping")
            expect(remotePortSeen).toBeGreaterThan(0)
            expect(boundPortSeen).toBeGreaterThan(0)
            expect(bytesSent).toBe(4)
            expect(listeningCount).toBe(1)
            expect(closeCount).toBe(1)
            expect(server.isDisposed).toBe(true)
            expect(client.isDisposed).toBe(true)

            // Operations on closed socket reject / throw ERR_SOCKET_DGRAM_NOT_RUNNING
            var closedBindErr: Throwable? = null
            var closedSendErr: Throwable? = null
            loop.withCurrent {
                client.bind(0, "127.0.0.1").catchError {
                    closedBindErr = it
                    KNodeSocketAddress("0.0.0.0", "IPv4", 0)
                }
                client.send(KNodeBuffer.from("x"), port = 9999, address = "127.0.0.1").catchError { closedSendErr = it; 0 }
            }
            loop.run()
            expect((closedBindErr as? KNodeException)?.code).toBe("ERR_SOCKET_DGRAM_NOT_RUNNING")
            expect((closedSendErr as? KNodeException)?.code).toBe("ERR_SOCKET_DGRAM_NOT_RUNNING")
            expect { client.setTTL(10) }.toThrow(KNodeException::class)

            // Pre-aborted signal creates closed socket
            val ctrl = KNodeAbortController().apply { abort() }
            val abortedSock = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4, KNodeDgramOptions(signal = ctrl.signal))
            expect(abortedSock.isDisposed).toBe(true)
        }

        it("multicastOptionsAbortSignalAddressConflictAndIpv6ParserBranches") {
            // Direct DgramIpParser coverage including non-empty left group in ::, IPv4 tail in IPv6, invalid total >= 8
            expect(DgramIpParser.parseIpv6("2001:db8::1"))
                .toEqual(byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1))
            expect(DgramIpParser.parseIpv6("::ffff:192.0.2.128"))
                .toEqual(byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff.toByte(), 0xff.toByte(), 192.toByte(), 0, 2, 128.toByte()))
            expect(DgramIpParser.parseIpv6("1:2:3:4:5:6:7:8::9")).toBeNull()
            expect(DgramIpParser.parseIpv6("2001:db8::192.0.2.999")).toBeNull()

            val loop = KNodeEventLoop()
            var liveAbortClosed = false
            var conflictErrorSeen: Throwable? = null
            var conflictPromiseErr: Throwable? = null
            var invalidSendErr: Throwable? = null
            var multicastInvalidErr: Throwable? = null
            var membershipRoundtripOk = false
            var unsupported = false

            loop.withCurrent {
                // Buffer size options + live AbortSignal close + unref when refHeld + idempotent dispose/close
                val ctrl = KNodeAbortController()
                val liveSock = try {
                    KNodeDgram.createSocket(
                        KNodeDgramSocketType.UDP4,
                        KNodeDgramOptions(
                            reuseAddr = true,
                            recvBufferSize = 8192,
                            sendBufferSize = 8192,
                            signal = ctrl.signal
                        )
                    )
                } catch (_: KNodeModuleNotEnabledException) {
                    unsupported = true
                    return@withCurrent
                } catch (_: KNodeUnsupportedCapabilityException) {
                    unsupported = true
                    return@withCurrent
                }
                liveSock.onClose { liveAbortClosed = true }
                liveSock.bind(0, "127.0.0.1").then {
                    val port = liveSock.address().port
                    expect(port).toBeGreaterThan(0)
                    // unref while refHeld, then ref again
                    liveSock.unref().ref()

                    // Join and drop multicast on loopback interface
                    liveSock.setBroadcast(true)
                    liveSock.setTTL(16)
                    liveSock.setMulticastTTL(1)
                    liveSock.setMulticastLoopback(true)
                    liveSock.addMembership("224.0.0.251", "127.0.0.1")
                    liveSock.dropMembership("224.0.0.251", "127.0.0.1")
                    membershipRoundtripOk = true

                    // Non-multicast address fails in JvmDgramBackend.addMembership -> mapError
                    try {
                        liveSock.addMembership("127.0.0.1")
                    } catch (err: Throwable) {
                        multicastInvalidErr = err
                    }

                    // Conflicting exclusive bind to already bound port triggers error event & rejected promise;
                    // close liveSock only after conflictSock completes so the port remains occupied during bind.
                    val conflictSock = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4, KNodeDgramOptions(reuseAddr = false))
                    conflictSock.onError { err -> conflictErrorSeen = err }
                    conflictSock.bind(port, "127.0.0.1").then {
                        conflictSock.dispose()
                        ctrl.abort()
                        liveSock.close()
                        liveSock.dispose()
                        Unit
                    }.catchError { err ->
                        conflictPromiseErr = err
                        conflictSock.dispose()
                        ctrl.abort()
                        liveSock.close()
                        liveSock.dispose()
                        Unit
                    }
                    Unit
                }

                // Send to invalid / closed socket error path
                val errSock = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                errSock.onError { err -> invalidSendErr = err }
                errSock.send(KNodeBuffer.from("bad"), 0, 3, 99999, "127.0.0.1").catchError { err ->
                    if (invalidSendErr == null) invalidSendErr = err
                    errSock.close()
                    -1
                }

                loop.run()
            }
            if (unsupported) return@it

            expect(liveAbortClosed).toBe(true)
            expect(membershipRoundtripOk).toBe(true)
            expect(multicastInvalidErr).toBeNotNull()
            expect(conflictErrorSeen ?: conflictPromiseErr).toBeNotNull()
            expect(invalidSendErr).toBeNotNull()
        }

        it("sendWithoutErrorListenerRejectsPromiseWithoutUnhandledException") {
            val loop = KNodeEventLoop()
            var rejectedErr: Throwable? = null
            var sendResult: Int? = null
            var unsupported = false
            loop.withCurrent {
                val sock = try {
                    KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                } catch (_: KNodeModuleNotEnabledException) {
                    unsupported = true
                    return@withCurrent
                } catch (_: KNodeUnsupportedCapabilityException) {
                    unsupported = true
                    return@withCurrent
                }
                sock.send(KNodeBuffer.from("bad"), 0, 3, 99999, "127.0.0.1").catchError { err ->
                    rejectedErr = err
                    -1
                }.then { value ->
                    sendResult = value
                    sock.close()
                }
                loop.run()
            }
            if (unsupported) return@it

            expect(rejectedErr).toBeNotNull()
            expect(sendResult).toBe(-1)
        }

        it("validatesSendSliceRangeUnboundAddressAndClosedSocketGuards") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                val sock = try {
                    KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                } catch (_: KNodeModuleNotEnabledException) {
                    return@it
                } catch (_: KNodeUnsupportedCapabilityException) {
                    return@it
                }

                // Out-of-bounds slice throws ERR_OUT_OF_RANGE
                var rangeCode1: String? = null
                var rangeCode2: String? = null
                try {
                    sock.send(KNodeBuffer.from("ab"), -1, 1, 8080, "127.0.0.1")
                } catch (err: KNodeException) {
                    rangeCode1 = err.code
                }
                try {
                    sock.send(KNodeBuffer.from("ab"), 1, 5, 8080, "127.0.0.1")
                } catch (err: KNodeException) {
                    rangeCode2 = err.code
                }
                expect(rangeCode1).toBe("ERR_OUT_OF_RANGE")
                expect(rangeCode2).toBe("ERR_OUT_OF_RANGE")

                // Unbound address() throws EBADF
                var unboundCode: String? = null
                try {
                    sock.address()
                } catch (err: KNodeException) {
                    unboundCode = err.code
                }
                expect(unboundCode).toBe("EBADF")

                // Close & verify all closed-socket setters throw ERR_SOCKET_DGRAM_NOT_RUNNING
                loop.withCurrent { sock.close() }
                loop.run()
                val closedCodes = listOf(
                    try { sock.setBroadcast(true); null } catch (e: KNodeException) { e.code },
                    try { sock.setTTL(10); null } catch (e: KNodeException) { e.code },
                    try { sock.setMulticastTTL(1); null } catch (e: KNodeException) { e.code },
                    try { sock.setMulticastLoopback(false); null } catch (e: KNodeException) { e.code },
                    try { sock.addMembership("224.0.0.251"); null } catch (e: KNodeException) { e.code },
                    try { sock.dropMembership("224.0.0.251"); null } catch (e: KNodeException) { e.code }
                )
                expect(closedCodes).toEqual(List(6) { "ERR_SOCKET_DGRAM_NOT_RUNNING" })
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }
    }
}
