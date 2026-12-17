package com.nexustools.knode.modules.dgram

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramRemoteInfo
import com.nexustools.knode.model.KNodeDgramSocketType

@JestSuite("JvmDgramCoverage")
val jvmDgramCoverageSuite = jestSuite("JvmDgramCoverage") {
    describe("JvmDgramCoverage") {
        it("coversBufferSizesReuseAddrConflictDoubleBindSliceSendMulticastOptionsAndUdp6") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Socket options, reuseAddr=false EADDRINUSE, slice send, double bind, ref/unref, double close
                val s1 = KNodeDgram.createSocket(
                    KNodeDgramSocketType.UDP4,
                    KNodeDgramOptions(
                        type = KNodeDgramSocketType.UDP4,
                        reuseAddr = false,
                        recvBufferSize = 16384,
                        sendBufferSize = 16384
                    )
                )
                val s2 = KNodeDgram.createSocket(
                    KNodeDgramSocketType.UDP4,
                    KNodeDgramOptions(
                        type = KNodeDgramSocketType.UDP4,
                        reuseAddr = false
                    )
                )
                var receivedMsg = ""
                var receivedInfo: KNodeDgramRemoteInfo? = null
                var emptyDatagramSeen = false
                var dupBindErr: KNodeSystemException? = null
                var emptySent = -1
                var sliceSent = -1

                loop.withCurrent {
                    s1.onMessage { msg, rinfo ->
                        if (msg.length == 0) {
                            emptyDatagramSeen = true
                        } else {
                            receivedMsg = msg.toString()
                            receivedInfo = rinfo
                            s1.close()
                            s2.close()
                        }
                    }
                    s1.bind(0, "127.0.0.1").thenCompose { bound ->
                        s1.setBroadcast(true)
                        s1.setTTL(64)
                        s1.setMulticastTTL(1)
                        s1.setMulticastLoopback(false)
                        s1.unref().ref()

                        // Binding s2 to s1's occupied port with reuseAddr=false fails with EADDRINUSE
                        s2.onError { }
                        s2.bind(bound.port, "127.0.0.1").catchError { err ->
                            dupBindErr = err as? KNodeSystemException
                            bound
                        }.thenCompose {
                            // Empty buffer send & sliced offset+length send
                            s2.send(KNodeBuffer.EMPTY, 0, 0, bound.port, "127.0.0.1").thenCompose { n0 ->
                                emptySent = n0
                                s2.send(KNodeBuffer.from("--ping--"), 2, 4, bound.port, "127.0.0.1")
                            }
                        }.then { n ->
                            sliceSent = n
                            Unit
                        }
                    }
                }
                loop.run()

                expect(emptySent).toBe(0)
                expect(sliceSent).toBe(4)
                expect(receivedMsg).toBe("ping")
                expect(receivedInfo?.family).toBe("IPv4")
                expect(dupBindErr?.code).toBe("EADDRINUSE")

                // Idempotent double close
                loop.withCurrent {
                    s1.close()
                    s2.close()
                }
                loop.run()

                // 2. UDP6 loopback send/receive when IPv6 loopback is active on host
                val v6Recv = KNodeDgram.createSocket(KNodeDgramSocketType.UDP6)
                val v6Send = KNodeDgram.createSocket(KNodeDgramSocketType.UDP6)
                var v6Supported = true
                var v6Msg = ""
                var v6Fam = ""
                loop.withCurrent {
                    v6Recv.onError { }
                    v6Send.onError { }
                    v6Recv.onMessage { msg, rinfo ->
                        v6Msg = msg.toString()
                        v6Fam = rinfo.family
                        v6Recv.close()
                        v6Send.close()
                    }
                    v6Recv.bind(0, "::1").catchError { _ ->
                        v6Supported = false
                        v6Recv.close()
                        v6Send.close()
                        com.nexustools.knode.model.KNodeSocketAddress("::1", "IPv6", 0)
                    }.thenCompose { addr ->
                        if (addr.port > 0) {
                            v6Send.send(KNodeBuffer.from("v6ok"), 0, 4, addr.port, "::1").then { Unit }
                        } else {
                            com.nexustools.knode.promise.KNodePromise.resolve(Unit, loop)
                        }
                    }
                }
                loop.run()
                if (v6Supported) {
                    expect(v6Msg).toBe("v6ok")
                    expect(v6Fam).toBe("IPv6")
                }

                // 3. KNodeDgram.createSocket post-close bind/send errors
                var listenerHit = false
                val cbSock = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
                cbSock.onMessage { _, _ -> listenerHit = true }
                expect(listenerHit).toBe(false)
                var postCloseBindCode: String? = null
                var postCloseSendCode: String? = null
                loop.withCurrent {
                    cbSock.close().thenCompose {
                        cbSock.bind(0, "127.0.0.1").catchError { err ->
                            postCloseBindCode = (err as? com.nexustools.knode.exception.KNodeException)?.code
                            com.nexustools.knode.model.KNodeSocketAddress("0.0.0.0", "IPv4", 0)
                        }
                    }.thenCompose {
                        cbSock.send(KNodeBuffer.from("x"), 0, 1, 1234, "127.0.0.1").catchError { err ->
                            postCloseSendCode = (err as? com.nexustools.knode.exception.KNodeException)?.code
                            -1
                        }
                    }
                }
                loop.run()
                expect(postCloseBindCode).toBe("ERR_SOCKET_DGRAM_NOT_RUNNING")
                expect(postCloseSendCode).toBe("ERR_SOCKET_DGRAM_NOT_RUNNING")
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }
    }
}
