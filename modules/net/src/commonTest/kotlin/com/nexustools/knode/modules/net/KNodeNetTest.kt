package com.nexustools.knode.modules.net

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeNetTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun ipValidationAndRegistryProviderMatchContract() {
        KNodeModuleRegistry.registerProvider(KNodeNetModuleProvider)
        assertSame(KNodeNet, KNode.net)
        assertSame(KNodeNet, KNodeModuleRegistry.getOrLoad(KNodeModuleId.NET))
        assertEquals(4, KNodeNet.isIP("127.0.0.1"))
        assertEquals(6, KNodeNet.isIP("::1"))
        assertEquals(6, KNodeNet.isIP("2001:db8::1"))
        assertEquals(0, KNodeNet.isIP("999.999.999.999"))
        assertTrue(KNodeNet.isIPv4("192.168.1.1"))
        assertFalse(KNodeNet.isIPv4("::1"))
        assertTrue(KNodeNet.isIPv6("fe80::1"))
    }

    @Test
    fun tcpServerAndSocketRoundTrip() {
        if (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) == null && KNodeNet.resolveBackend() == null) {
            return
        }
        val loop = KNodeEventLoop.current()
        var echoed = ""
        var serverErr: Throwable? = null
        var clientErr: Throwable? = null
        val server = KNodeNet.createServer { conn ->
            conn.onData { buf ->
                conn.write("echo:" + buf.toString())
                conn.end()
            }
        }
        server.onError { serverErr = it }
        server.onListening {
            val bound = server.address()
            assertNotNull(bound)
            assertTrue(bound.port > 0)
            val client = KNodeNet.connect(KNodeNetConnectOptions(port = bound.port, host = "127.0.0.1"))
            client.onError { clientErr = it }
            client.onConnect {
                client.setNoDelay(true)
                client.write("ping", KNodeBufferEncoding.UTF8)
            }
            client.onData { buf ->
                echoed += buf.toString()
            }
            client.onEnd {
                server.close()
            }
        }
        loop.withCurrent {
            server.listen(KNodeNetListenOptions(port = 0, host = "127.0.0.1"))
        }
        loop.run()
        if (serverErr != null) throw serverErr!!
        if (clientErr != null) throw clientErr!!
        assertEquals("echo:ping", echoed)
    }
}
