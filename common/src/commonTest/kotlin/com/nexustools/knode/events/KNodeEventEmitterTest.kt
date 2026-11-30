package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KNodeEventEmitterTest {
    @Test
    fun listenerOrderingOncePrependAndMetaEventsWork() {
        val emitter = KNodeEventEmitter()
        val trace = mutableListOf<String>()

        emitter.on("newListener") { args ->
            trace.add("new:${args[0]}")
        }
        emitter.on("removeListener") { args ->
            trace.add("remove:${args[0]}")
        }

        val l1 = KNodeEventListener { args -> trace.add("l1:${args[0]}") }
        val l2 = KNodeEventListener { args -> trace.add("l2:${args[0]}") }
        val l3 = KNodeEventListener { args -> trace.add("l3:${args[0]}") }

        emitter.on("data", l1)
        emitter.prependOnceListener("data", l2)
        emitter.prependListener("data", l3)

        assertEquals(3, emitter.listenerCount("data"))
        assertEquals(listOf(l3, l2, l1), emitter.listeners("data"))
        assertEquals(3, emitter.rawListeners("data").size)
        assertTrue(emitter.eventNames().contains("data"))

        assertTrue(emitter.emit("data", "payload"))
        assertEquals(2, emitter.listenerCount("data"))

        emitter.off("data", l1)
        assertEquals(1, emitter.listenerCount("data"))
        emitter.removeAllListeners("data")
        assertEquals(0, emitter.listenerCount("data"))
        assertFalse(emitter.emit("data", "none"))

        assertTrue(trace.contains("l3:payload"))
        assertTrue(trace.contains("l2:payload"))
        assertTrue(trace.contains("l1:payload"))
        assertTrue(trace.indexOf("l3:payload") < trace.indexOf("l2:payload"))
        assertTrue(trace.indexOf("l2:payload") < trace.indexOf("l1:payload"))
    }

    @Test
    fun unhandledErrorEventFailsFastAndOncePromiseResolvesOrAborts() {
        val emitter = KNodeEventEmitter()
        assertFailsWith<KNodeException> {
            emitter.emit("error", KNodeException("unhandled-err"))
        }

        emitter.setMaxListeners(25)
        assertEquals(25, emitter.getMaxListeners())

        val loop = KNodeEventLoop()
        var onceArgs: List<Any?>? = null
        var abortedErr: Throwable? = null

        val controller = KNodeAbortController()
        loop.withCurrent {
            KNodeEventEmitter.once(emitter, "ready", eventLoop = loop).then { args ->
                onceArgs = args
            }
            KNodeEventEmitter.once(emitter, "never", signal = controller.signal, eventLoop = loop).catchError { err ->
                abortedErr = err
                emptyList()
            }
            loop.nextTick {
                emitter.emit("ready", "a", 42)
                controller.abort(KNodeAbortError("cancelled"))
            }
        }
        loop.run()

        assertEquals(listOf("a", 42), onceArgs)
        assertTrue(abortedErr is KNodeAbortError)
        assertEquals("cancelled", abortedErr?.message)
    }

    @Test
    fun subscribeMaxListenersRemoveAllAndErrorEdgeCasesWork() {
        val emitter = KNodeEventEmitter()
        var count = 0
        val disp = emitter.subscribe("tick") { count++ }
        assertFalse(disp.isDisposed)
        emitter.emit("tick")
        disp.dispose()
        disp.dispose()
        assertTrue(disp.isDisposed)
        emitter.emit("tick")
        assertEquals(1, count)

        assertFailsWith<KNodeException> { emitter.setMaxListeners(-1) }
        val prevDefault = KNodeEventEmitter.defaultMaxListeners
        try {
            assertFailsWith<KNodeException> { KNodeEventEmitter.defaultMaxListeners = -1 }
            KNodeEventEmitter.defaultMaxListeners = 42
            assertEquals(42, KNodeEventEmitter().getMaxListeners())
        } finally {
            KNodeEventEmitter.defaultMaxListeners = prevDefault
        }

        val err1 = assertFailsWith<KNodeException> { emitter.emit("error") }
        assertEquals("ERR_UNHANDLED_ERROR", err1.code)
        val err2 = assertFailsWith<KNodeException> { emitter.emit("error", "boom-str") }
        assertTrue(err2.message.contains("boom-str"))

        val removedEvents = mutableListOf<String>()
        emitter.on("removeListener") { args -> removedEvents.add(args[0] as String) }
        emitter.on("a") {}
        emitter.once("b") {}
        emitter.removeAllListeners()
        assertEquals(emptyList(), emitter.eventNames())
        assertTrue(removedEvents.contains("a"))
        assertTrue(removedEvents.contains("b"))

        val loop = KNodeEventLoop()
        var rejectedFromError: Throwable? = null
        var rejectedNonThrowable: Throwable? = null
        var resolvedErrorEvent: List<Any?>? = null
        var preAbortedErr: Throwable? = null
        loop.withCurrent {
            KNodeEventEmitter.once(emitter, "msg", eventLoop = loop).catchError { err ->
                rejectedFromError = err
                emptyList()
            }
            emitter.emit("error", IllegalStateException("emitter-failed"))

            KNodeEventEmitter.once(emitter, "msg2", eventLoop = loop).catchError { err ->
                rejectedNonThrowable = err
                emptyList()
            }
            emitter.emit("error", "string-reason")

            KNodeEventEmitter.once(emitter, "error", eventLoop = loop).then { args ->
                resolvedErrorEvent = args
            }
            emitter.emit("error", "captured")

            KNodeEventEmitter.once(emitter, "x", signal = KNodeAbortSignal.abort(), eventLoop = loop)
                .catchError { err ->
                    preAbortedErr = err
                    emptyList()
                }
        }
        loop.run()
        assertEquals("emitter-failed", rejectedFromError?.message)
        assertTrue(rejectedNonThrowable is KNodeException)
        assertEquals(listOf("captured"), resolvedErrorEvent)
        assertTrue(preAbortedErr is KNodeAbortError)
        assertNull(emitter.listeners("msg").firstOrNull())
    }
}
