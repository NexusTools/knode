package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeAbortAndEventsTest {
    @Test
    fun abortControllerSignalListenersAndThrowIfAbortedWork() {
        val controller = KNodeAbortController()
        val signal = controller.signal
        assertFalse(signal.aborted)
        assertNull(signal.reason)
        signal.throwIfAborted()

        val received = mutableListOf<String>()
        var onAbortEvent: KNodeEvent? = null
        signal.onabort = { evt -> onAbortEvent = evt }
        val removedDisp = signal.addAbortListener { received.add("removed") }
        removedDisp.dispose()
        assertTrue(removedDisp.isDisposed)
        signal.addAbortListener { err -> received.add("l1:${err.message}") }

        val customReason = KNodeAbortError("user-cancelled")
        controller.abort(customReason)
        controller.abort(KNodeAbortError("ignored-second"))

        assertTrue(signal.aborted)
        assertSame(customReason, signal.reason)
        assertEquals("abort", onAbortEvent?.type)
        assertEquals(listOf("l1:user-cancelled"), received)

        val thrown = assertFailsWith<KNodeAbortError> { signal.throwIfAborted() }
        assertSame(customReason, thrown)

        // Attaching listener after abort invokes immediately
        var lateReason: Throwable? = null
        val lateDisp = signal.addAbortListener { lateReason = it }
        assertTrue(lateDisp.isDisposed)
        assertSame(customReason, lateReason)
        lateDisp.dispose()

        // Default abort reason when null
        val preAborted = KNodeAbortSignal.abort()
        assertTrue(preAborted.aborted)
        assertTrue(preAborted.reason is KNodeAbortError)
    }

    @Test
    fun abortSignalAnyAndTimeoutBehaveCorrectly() {
        val already = KNodeAbortSignal.abort(KNodeAbortError("pre-aborted"))
        val c1 = KNodeAbortController()
        val fastComposite = KNodeAbortSignal.any(listOf(c1.signal, already))
        assertTrue(fastComposite.aborted)
        assertEquals("pre-aborted", fastComposite.reason?.message)

        val a = KNodeAbortController()
        val b = KNodeAbortController()
        val composite = KNodeAbortSignal.any(listOf(a.signal, b.signal))
        assertFalse(composite.aborted)
        b.abort(KNodeAbortError("b-won"))
        assertTrue(composite.aborted)
        assertEquals("b-won", composite.reason?.message)
        a.abort(KNodeAbortError("a-late"))
        assertEquals("b-won", composite.reason?.message)

        val emptyComposite = KNodeAbortSignal.any(emptyList())
        assertFalse(emptyComposite.aborted)

        val loop = KNodeEventLoop()
        val timed = KNodeAbortSignal.timeout(0L, loop)
        assertFalse(timed.aborted)
        loop.run()
        assertTrue(timed.aborted)
        assertEquals("TimeoutError", (timed.reason as? KNodeException)?.code)
    }

    @Test
    fun eventTargetAndEventPropagationAndSignalCleanupWork() {
        val target = KNodeEventTarget()
        val trace = mutableListOf<String>()

        val dupListener: (KNodeEvent) -> Unit = { evt -> trace.add("dup:${evt.type}") }
        target.addEventListener("ping", dupListener)
        target.addEventListener("ping", dupListener) // duplicate ignored

        val onceListener: (KNodeEvent) -> Unit = { evt ->
            trace.add("once:${evt.type}")
            evt.preventDefault()
        }
        target.addEventListener("ping", onceListener, once = true)

        val ctrl = KNodeAbortController()
        target.addEventListener("ping", { trace.add("sig") }, signal = ctrl.signal)
        target.addEventListener("ping", { trace.add("never") }, signal = KNodeAbortSignal.abort())

        val cancelableEvent = KNodeEvent("ping", bubbles = true, cancelable = true, composed = true)
        assertTrue(cancelableEvent.bubbles)
        assertTrue(cancelableEvent.cancelable)
        assertTrue(cancelableEvent.composed)
        assertTrue(cancelableEvent.timeStamp >= 0L)

        assertFalse(target.dispatchEvent(cancelableEvent)) // preventDefault called
        assertSame(target, cancelableEvent.target)
        assertSame(target, cancelableEvent.currentTarget)
        assertTrue(cancelableEvent.defaultPrevented)
        assertEquals(listOf("dup:ping", "once:ping", "sig"), trace)

        trace.clear()
        ctrl.abort()
        val nonCancelable = KNodeEvent("ping", cancelable = false)
        nonCancelable.preventDefault()
        assertFalse(nonCancelable.defaultPrevented)
        assertTrue(target.dispatchEvent(nonCancelable))
        assertEquals(listOf("dup:ping"), trace)

        trace.clear()
        target.removeEventListener("ping", dupListener)
        target.removeEventListener("missing", dupListener)

        target.addEventListener("stop", { evt ->
            trace.add("first")
            evt.stopPropagation()
            assertTrue(evt.propagationStopped)
            evt.stopImmediatePropagation()
            assertTrue(evt.immediatePropagationStopped)
        })
        target.addEventListener("stop", { trace.add("second-skipped") })
        assertTrue(target.dispatchEvent(KNodeEvent("stop")))
        assertEquals(listOf("first"), trace)
    }
}
