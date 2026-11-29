package com.nexustools.knode.modules.inspector

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeInspectorSession
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeInspectorTest {
    private class StubInspectorBackend : KNodeInspectorBackend {
        private var currentUrl: String? = null
        var waited: Boolean = false

        override fun open(port: Int, host: String, wait: Boolean): String {
            val u = "ws://$host:$port/session-1"
            currentUrl = u
            if (wait) waited = true
            return u
        }

        override fun close() {
            currentUrl = null
        }

        override fun url(): String? = currentUrl

        override fun waitForDebugger() {
            waited = true
        }

        override fun createSession(): KNodeInspectorSession = object : KNodeInspectorSession {
            private val listeners = mutableListOf<(String, String?) -> Unit>()
            override val isDisposed: Boolean = false

            override fun connect() {}
            override fun disconnect() {}
            override fun post(method: String, paramsJson: String?): KNodePromise<String?> {
                for (l in listeners.toList()) {
                    l("Runtime.consoleAPICalled", "{\"method\":\"$method\"}")
                }
                return KNodePromise.resolve("{\"result\":{\"ok\":true}}")
            }

            override fun onNotification(listener: (String, String?) -> Unit): KNodeDisposable {
                listeners.add(listener)
                return object : KNodeDisposable { override fun dispose() { listeners.remove(listener) } }
            }

            override fun dispose() {
                listeners.clear()
            }
        }
    }

    @AfterTest
    fun tearDown() {
        KNodeInspector.clearBackend()
        KNodeModuleRegistry.clear()
    }

    @Test
    fun inspectorFailsFastWithoutBackendAndRoutesSessionWithBackend() {
        assertNull(KNodeInspector.url())
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNodeInspector.open()
        }

        val loop = KNodeEventLoop()
        var disconnectedErr: Throwable? = null
        loop.withCurrent {
            val unconn = Session()
            unconn.post("Runtime.evaluate").catchError { err ->
                disconnectedErr = err
                null
            }
        }
        loop.run()
        assertEquals("ERR_INSPECTOR_NOT_CONNECTED", (disconnectedErr as? KNodeException)?.code)

        val backend = StubInspectorBackend()
        KNodeInspector.registerBackend(backend)
        KNodeInspector.open(9229, "127.0.0.1", wait = true)
        assertEquals("ws://127.0.0.1:9229/session-1", KNodeInspector.url())
        assertTrue(backend.waited)

        val session = KNodeInspector.createSession()
        val notifications = mutableListOf<String>()
        val notifDisp = session.onNotification { method, _ -> notifications.add(method) }
        session.connect()

        var response: String? = null
        loop.withCurrent {
            session.post("Runtime.evaluate", "{\"expression\":\"1+1\"}").then {
                response = it
            }
        }
        loop.run()

        assertEquals("{\"result\":{\"ok\":true}}", response)
        assertEquals(listOf("Runtime.consoleAPICalled"), notifications)

        notifDisp.dispose()
        session.disconnect()
        KNodeInspector.close()
        assertNull(KNodeInspector.url())

        KNodeModuleRegistry.registerProvider(KNodeInspectorModuleProvider)
        assertSame(KNodeInspector, KNode.inspector)
        assertSame(KNodeInspector, KNode.require(KNodeModuleId.INSPECTOR.specifier))
    }
}
