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
import kotlin.test.assertFalse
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
        KNodeInspector.close() // safe no-op without backend
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNodeInspector.open()
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNodeInspector.waitForDebugger()
        }

        val loop = KNodeEventLoop()
        var disconnectedErr: Throwable? = null
        var unsupportedPostErr: Throwable? = null
        var localHandlerErr: Throwable? = null
        var localHandlerRes: String? = null
        loop.withCurrent {
            val unconn = Session()
            unconn.post("Runtime.evaluate").catchError { err ->
                disconnectedErr = err
                null
            }
            unconn.connect()
            assertFailsWith<KNodeException> { unconn.connect() } // already connected
            unconn.post("Unknown.method").catchError { err ->
                unsupportedPostErr = err
                null
            }
            unconn.registerMethodHandler("Local.echo") { params ->
                KNodePromise.resolve("echo:${params.orEmpty()}")
            }
            unconn.registerMethodHandler("Local.boom") { _ ->
                throw IllegalStateException("handler-boom")
            }
            unconn.post("Local.echo", "ping").then { localHandlerRes = it }
            unconn.post("Local.boom").catchError { err ->
                localHandlerErr = err
                null
            }
            unconn.dispose()
            assertTrue(unconn.isDisposed)
            assertFailsWith<KNodeException> { unconn.connect() } // disposed
        }
        loop.run()
        assertEquals("ERR_INSPECTOR_NOT_CONNECTED", (disconnectedErr as? KNodeException)?.code)
        assertTrue(unsupportedPostErr is KNodeUnsupportedCapabilityException)
        assertEquals("echo:ping", localHandlerRes)
        assertEquals("handler-boom", localHandlerErr?.message)

        val backend = StubInspectorBackend()
        KNodeInspector.registerBackend(backend)
        KNodeInspector.open(9229, "127.0.0.1", wait = false)
        assertFalse(backend.waited)
        KNodeInspector.waitForDebugger()
        assertEquals("ws://127.0.0.1:9229/session-1", KNodeInspector.url())
        assertTrue(backend.waited)

        val session = KNodeInspector.createSession() as Session
        val notifications = mutableListOf<Pair<String, String?>>()
        val notifDisp = session.onNotification { method, params -> notifications.add(method to params) }
        session.emitNotification("Ignored.beforeConnect", null)
        assertEquals(0, notifications.size)

        session.connect()
        session.emitNotification("Local.event", "{\"v\":1}")

        var response: String? = null
        loop.withCurrent {
            session.post("Runtime.evaluate", "{\"expression\":\"1+1\"}").then {
                response = it
            }
        }
        loop.run()

        assertEquals("{\"result\":{\"ok\":true}}", response)
        assertEquals<List<Pair<String, String?>>>(
            listOf("Local.event" to "{\"v\":1}", "Runtime.consoleAPICalled" to "{\"method\":\"Runtime.evaluate\"}"),
            notifications.toList()
        )

        notifDisp.dispose()
        assertTrue(notifDisp.isDisposed)
        session.disconnect()
        session.disconnect() // idempotent
        KNodeInspector.close()
        assertNull(KNodeInspector.url())

        KNodeModuleRegistry.registerProvider(KNodeInspectorModuleProvider)
        assertSame(KNodeInspector, KNode.inspector)
        assertSame(KNodeInspector, KNode.require(KNodeModuleId.INSPECTOR.specifier))
    }
}
