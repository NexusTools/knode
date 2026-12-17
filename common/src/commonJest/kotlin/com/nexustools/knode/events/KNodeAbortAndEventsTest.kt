package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop

@JestSuite("KNodeAbortAndEvents")
val knodeAbortAndEventsSuite = jestSuite("KNodeAbortAndEvents") {
    describe("KNodeAbortAndEvents") {
        it("abortControllerSignalListenersAndThrowIfAbortedWork") {
            val controller = KNodeAbortController()
            val signal = controller.signal
            expect(signal.aborted).toBe(false)
            expect(signal.reason).toBeNull()
            signal.throwIfAborted()

            val received = mutableListOf<String>()
            var onAbortEvent: KNodeEvent? = null
            signal.onabort = { evt -> onAbortEvent = evt }
            val removedDisp = signal.addAbortListener { received.add("removed") }
            removedDisp.dispose()
            expect(removedDisp.isDisposed).toBe(true)
            signal.addAbortListener { err -> received.add("l1:${err.message}") }

            val customReason = KNodeAbortError("user-cancelled")
            controller.abort(customReason)
            controller.abort(KNodeAbortError("ignored-second"))

            expect(signal.aborted).toBe(true)
            expect(signal.reason).toBe(customReason)
            expect(onAbortEvent?.type).toBe("abort")
            expect(received).toEqual(listOf("l1:user-cancelled"))

            var thrown: KNodeAbortError? = null
            try {
                signal.throwIfAborted()
            } catch (err: KNodeAbortError) {
                thrown = err
            }
            expect(thrown).toBe(customReason)

            // Attaching listener after abort invokes immediately
            var lateReason: Throwable? = null
            val lateDisp = signal.addAbortListener { lateReason = it }
            expect(lateDisp.isDisposed).toBe(true)
            expect(lateReason).toBe(customReason)
            lateDisp.dispose()

            // Default abort reason when null
            val preAborted = KNodeAbortSignal.abort()
            expect(preAborted.aborted).toBe(true)
            expect(preAborted.reason is KNodeAbortError).toBe(true)
        }

        it("abortSignalAnyAndTimeoutBehaveCorrectly") {
            val already = KNodeAbortSignal.abort(KNodeAbortError("pre-aborted"))
            val c1 = KNodeAbortController()
            val fastComposite = KNodeAbortSignal.any(listOf(c1.signal, already))
            expect(fastComposite.aborted).toBe(true)
            expect(fastComposite.reason?.message).toBe("pre-aborted")

            val a = KNodeAbortController()
            val b = KNodeAbortController()
            val composite = KNodeAbortSignal.any(listOf(a.signal, b.signal))
            expect(composite.aborted).toBe(false)
            b.abort(KNodeAbortError("b-won"))
            expect(composite.aborted).toBe(true)
            expect(composite.reason?.message).toBe("b-won")
            a.abort(KNodeAbortError("a-late"))
            expect(composite.reason?.message).toBe("b-won")

            val emptyComposite = KNodeAbortSignal.any(emptyList())
            expect(emptyComposite.aborted).toBe(false)

            val loop = KNodeEventLoop()
            val timed = KNodeAbortSignal.timeout(0L, loop)
            expect(timed.aborted).toBe(false)
            loop.runAsync()
            expect(timed.aborted).toBe(true)
            expect((timed.reason as? KNodeException)?.code).toBe("TimeoutError")
        }

        it("eventTargetAndEventPropagationAndSignalCleanupWork") {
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
            expect(cancelableEvent.bubbles).toBe(true)
            expect(cancelableEvent.cancelable).toBe(true)
            expect(cancelableEvent.composed).toBe(true)
            expect(cancelableEvent.timeStamp).toBeGreaterThanOrEqual(0L)

            expect(target.dispatchEvent(cancelableEvent)).toBe(false) // preventDefault called
            expect(cancelableEvent.target).toBe(target)
            expect(cancelableEvent.currentTarget).toBe(target)
            expect(cancelableEvent.defaultPrevented).toBe(true)
            expect(trace).toEqual(listOf("dup:ping", "once:ping", "sig"))

            trace.clear()
            ctrl.abort()
            val nonCancelable = KNodeEvent("ping", cancelable = false)
            nonCancelable.preventDefault()
            expect(nonCancelable.defaultPrevented).toBe(false)
            expect(target.dispatchEvent(nonCancelable)).toBe(true)
            expect(trace).toEqual(listOf("dup:ping"))

            trace.clear()
            target.removeEventListener("ping", dupListener)
            target.removeEventListener("missing", dupListener)

            target.addEventListener("stop", { evt ->
                trace.add("first")
                evt.stopPropagation()
                expect(evt.propagationStopped).toBe(true)
                evt.stopImmediatePropagation()
                expect(evt.immediatePropagationStopped).toBe(true)
            })
            target.addEventListener("stop", { trace.add("second-skipped") })
            expect(target.dispatchEvent(KNodeEvent("stop"))).toBe(true)
            expect(trace).toEqual(listOf("first"))
        }

        it("coversTimeoutDefaultLoopAndCancelledAbortDisposable") {
            val loop = KNodeEventLoop()
            lateinit var defaultLoopTimed: KNodeAbortSignal
            loop.withCurrent {
                defaultLoopTimed = KNodeAbortSignal.timeout(1L)
            }
            loop.runAsync()
            expect(defaultLoopTimed.aborted).toBe(true)
            expect((defaultLoopTimed.reason as? KNodeException)?.code).toBe("TimeoutError")

            // Empty removeEventListener and abort with null reason
            val signal = KNodeAbortController()
            signal.abort()
            expect(signal.signal.reason is KNodeAbortError).toBe(true)
            val target = KNodeEventTarget()
            target.addEventListener("x", { })
            target.removeEventListener("x", { })
            expect(target.dispatchEvent(KNodeEvent("x"))).toBe(true)
        }
    }
}
