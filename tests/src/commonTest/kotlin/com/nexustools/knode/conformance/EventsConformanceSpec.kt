package com.nexustools.knode.conformance

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("EventsConformance")
val eventsConformanceSpec = jestSuite("EventsConformance") {
    describe("events edge cases mirrored from test-events-*.js") {
        it("preserves listener ordering, prepend/once semantics, and newListener/removeListener meta-events") {
            val emitter = KNodeEventEmitter()
            val log = mutableListOf<String>()

            emitter.on("newListener") { args -> log.add("new:${args[0]}") }
            emitter.on("removeListener") { args -> log.add("rem:${args[0]}") }

            val a = KNodeEventListener { args -> log.add("a:${args[0]}") }
            val b = KNodeEventListener { args -> log.add("b:${args[0]}") }
            val c = KNodeEventListener { args -> log.add("c:${args[0]}") }

            emitter.on("tick", a)
            emitter.prependOnceListener("tick", b)
            emitter.prependListener("tick", c)

            expect(emitter.listenerCount("tick")).toBe(3)
            expect(emitter.listeners("tick")).toEqual(listOf(c, b, a))
            expect(emitter.eventNames()).toContain("tick")

            expect(emitter.emit("tick", "v1")).toBe(true)
            expect(emitter.listenerCount("tick")).toBe(2)

            emitter.off("tick", c)
            expect(emitter.listenerCount("tick")).toBe(1)
            emitter.removeAllListeners("tick")
            expect(emitter.emit("tick", "v2")).toBe(false)

            val idxC = log.indexOf("c:v1")
            val idxB = log.indexOf("b:v1")
            val idxA = log.indexOf("a:v1")
            expect(idxC).toBeLessThan(idxB)
            expect(idxB).toBeLessThan(idxA)
            expect(log).toContain("rem:tick")
        }

        it("throws on unhandled 'error' event and supports events.once with AbortSignal") {
            val emitter = KNodeEventEmitter()
            expect {
                emitter.emit("error", KNodeException("unhandled-event-error"))
            }.toThrow("unhandled-event-error")

            emitter.setMaxListeners(42)
            expect(emitter.getMaxListeners()).toBe(42)

            val args = ConformanceLoopHelper.awaitPromise { loop ->
                val p = KNodeEventEmitter.once(emitter, "ready", eventLoop = loop)
                loop.nextTick {
                    emitter.emit("ready", "x", 99)
                }
                p
            }
            expect(args).toEqual(listOf("x", 99))

            val ctrl = KNodeAbortController()
            var aborted: Throwable? = null
            ConformanceLoopHelper.awaitPromise { loop ->
                val p = KNodeEventEmitter.once(emitter, "never", signal = ctrl.signal, eventLoop = loop)
                    .catchError { err ->
                        aborted = err
                        emptyList()
                    }
                loop.nextTick {
                    ctrl.abort(KNodeAbortError("stop-once"))
                }
                p
            }
            expect(aborted).toBeInstanceOf(KNodeAbortError::class)
        }
    }
}
