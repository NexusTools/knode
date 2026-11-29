package com.nexustools.knode.modules.dgram

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDgramSocketType
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeDgramTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun udp4SocketSendReceiveAndOptionsWork() {
        KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
        assertSame(KNodeDgram, KNode.dgram)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.DGRAM))

        if (KNodeDgram.resolveBackend() == null) {
            return
        }

        val loop = KNodeEventLoop.current()
        val server = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
        val client = KNodeDgram.createSocket(KNodeDgramSocketType.UDP4)
        var reply = ""
        var remotePortSeen = -1
        var failure: Throwable? = null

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

        loop.withCurrent {
            server.bind(0, "127.0.0.1").thenCompose { bound ->
                client.setBroadcast(true)
                client.setTTL(64)
                client.send(KNodeBuffer.from("ping"), port = bound.port, address = "127.0.0.1")
            }.catchError {
                failure = it
                0
            }
        }
        loop.run()
        failure?.let { throw it }
        assertEquals("udp-pong:ping", reply)
        assertTrue(remotePortSeen > 0)
    }
}
