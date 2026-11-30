package com.nexustools.knode.modules.dgram

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeDgramSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramOptions
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeDgramTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun dgramIpParserHandlesIpv4Ipv6ZoneIdsAndInvalidInputs() {
        assertContentEquals(byteArrayOf(127, 0, 0, 1), DgramIpParser.parseIpv4("127.0.0.1"))
        assertNull(DgramIpParser.parseIpv4("01.0.0.1"))
        assertNull(DgramIpParser.parseIpv4("256.0.0.1"))
        assertNull(DgramIpParser.parseIpv4("1.2.3"))

        val loopbackV6 = DgramIpParser.parseIpv6("::1%lo0")
        assertNotNull(loopbackV6)
        assertEquals(16, loopbackV6.size)
        assertEquals(1.toByte(), loopbackV6[15])

        val mapped = DgramIpParser.parseIpv6("::ffff:192.0.2.128")
        assertNotNull(mapped)
        assertEquals(192.toByte(), mapped[12])
        assertEquals(128.toByte(), mapped[15])

        val fullV6 = DgramIpParser.parseIpv6("2001:db8:0:0:0:0:2:1")
        assertNotNull(fullV6)
        assertNull(DgramIpParser.parseIpv6(""))
        assertNull(DgramIpParser.parseIpv6("1::2::3"))
        assertNull(DgramIpParser.parseIpv6("1:2:3"))
        assertNull(DgramIpParser.parseIpv6("gggg::1"))
    }

    @Test
    fun udp4SocketSendReceiveOptionsSliceAndErrorPathsWork() {
        KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
        assertSame(KNodeDgram, KNode.dgram)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.DGRAM))

        if (KNodeDgram.resolveBackend() == null) {
            assertFailsWith<KNodeUnsupportedCapabilityException> {
                KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
            }
            return
        }

        val loop = KNodeEventLoop()
        var reply = ""
        var remotePortSeen = -1
        var boundPortSeen = -1
        var bytesSent = -1
        var listeningCount = 0
        var closeCount = 0
        var failure: Throwable? = null

        lateinit var server: KNodeDgramSocket
        lateinit var client: KNodeDgramSocket
        loop.withCurrent {
            server = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
            client = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)

            assertFailsWith<KNodeException> { server.address() } // not bound yet
            assertFailsWith<KNodeException> {
                client.send(KNodeBuffer.from("abc"), offset = 2, length = 5, port = 1234, address = "127.0.0.1")
            }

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
                assertEquals(bound.port, server.address().port)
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
        loop.run()
        failure?.let { throw it }
        assertEquals("udp-pong:ping", reply)
        assertTrue(remotePortSeen > 0)
        assertTrue(boundPortSeen > 0)
        assertEquals(4, bytesSent)
        assertEquals(1, listeningCount)
        assertEquals(1, closeCount)
        assertTrue(server.isDisposed)
        assertTrue(client.isDisposed)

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
        assertEquals("ERR_SOCKET_DGRAM_NOT_RUNNING", (closedBindErr as? KNodeException)?.code)
        assertEquals("ERR_SOCKET_DGRAM_NOT_RUNNING", (closedSendErr as? KNodeException)?.code)
        assertFailsWith<KNodeException> { client.setTTL(10) }

        // Pre-aborted signal creates closed socket
        val ctrl = KNodeAbortController().apply { abort() }
        val abortedSock = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4, KNodeDgramOptions(signal = ctrl.signal))
        assertTrue(abortedSock.isDisposed)
    }

    @Test
    fun multicastOptionsAbortSignalAddressConflictAndIpv6ParserBranches() {
        val backend = KNodeDgram.resolveBackend()
        if (backend == null) {
            val s = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
            assertFailsWith<KNodeUnsupportedCapabilityException> { s.setBroadcast(true) }
            s.close()
            return
        }

        // Direct DgramIpParser coverage including non-empty left group in ::, IPv4 tail in IPv6, invalid total >= 8
        assertContentEquals(
            byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            DgramIpParser.parseIpv6("2001:db8::1")
        )
        assertContentEquals(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff.toByte(), 0xff.toByte(), 192.toByte(), 0, 2, 128.toByte()),
            DgramIpParser.parseIpv6("::ffff:192.0.2.128")
        )
        assertNull(DgramIpParser.parseIpv6("1:2:3:4:5:6:7:8::9"))
        assertNull(DgramIpParser.parseIpv6("2001:db8::192.0.2.999"))

        val loop = KNodeEventLoop()
        var liveAbortClosed = false
        var conflictErrorSeen: Throwable? = null
        var conflictPromiseErr: Throwable? = null
        var invalidSendErr: Throwable? = null
        var multicastInvalidErr: Throwable? = null
        var membershipRoundtripOk = false

        loop.withCurrent {
            // Buffer size options + live AbortSignal close + unref when refHeld + idempotent dispose/close
            val ctrl = KNodeAbortController()
            val liveSock = KNodeDgram.createSocket(
                KNodeDgramSocketType.UDP4,
                KNodeDgramOptions(
                    reuseAddr = true,
                    recvBufferSize = 8192,
                    sendBufferSize = 8192,
                    signal = ctrl.signal
                )
            )
            liveSock.onClose { liveAbortClosed = true }
            liveSock.bind(0, "127.0.0.1").then {
                val port = liveSock.address().port
                assertTrue(port > 0)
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

        assertTrue(liveAbortClosed)
        assertTrue(membershipRoundtripOk)
        assertNotNull(multicastInvalidErr)
        assertNotNull(conflictErrorSeen ?: conflictPromiseErr)
        assertNotNull(invalidSendErr)
    }
}
