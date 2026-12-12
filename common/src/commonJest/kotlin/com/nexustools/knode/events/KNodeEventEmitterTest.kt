package com.nexustools.knode.events

import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop

@JestSuite("KNodeEventEmitter")
val knodeEventEmitterSuite = jestSuite("KNodeEventEmitter") {
    describe("KNodeEventEmitter") {
        it("listenerOrderingOncePrependAndMetaEventsWork") {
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

            expect(emitter.listenerCount("data")).toBe(3)
            expect(emitter.listeners("data")).toEqual(listOf(l3, l2, l1))
            expect(emitter.rawListeners("data").size).toBe(3)
            expect(emitter.eventNames()).toContain("data")

            expect(emitter.emit("data", "payload")).toBe(true)
            expect(emitter.listenerCount("data")).toBe(2)

            emitter.off("data", l1)
            expect(emitter.listenerCount("data")).toBe(1)
            emitter.removeAllListeners("data")
            expect(emitter.listenerCount("data")).toBe(0)
            expect(emitter.emit("data", "none")).toBe(false)

            expect(trace).toContain("l3:payload")
            expect(trace).toContain("l2:payload")
            expect(trace).toContain("l1:payload")
            expect(trace.indexOf("l3:payload")).toBeLessThan(trace.indexOf("l2:payload"))
            expect(trace.indexOf("l2:payload")).toBeLessThan(trace.indexOf("l1:payload"))
        }

        it("unhandledErrorEventFailsFastAndOncePromiseResolvesOrAborts") {
            val emitter = KNodeEventEmitter()
            expect {
                emitter.emit("error", KNodeException("unhandled-err"))
            }.toThrow(KNodeException::class)

            emitter.setMaxListeners(25)
            expect(emitter.getMaxListeners()).toBe(25)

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

            expect(onceArgs).toEqual(listOf("a", 42))
            expect(abortedErr is KNodeAbortError).toBe(true)
            expect(abortedErr?.message).toBe("cancelled")
        }

        it("subscribeMaxListenersRemoveAllAndErrorEdgeCasesWork") {
            val emitter = KNodeEventEmitter()
            var count = 0
            val disp = emitter.subscribe("tick") { count++ }
            expect(disp.isDisposed).toBe(false)
            emitter.emit("tick")
            disp.dispose()
            disp.dispose()
            expect(disp.isDisposed).toBe(true)
            emitter.emit("tick")
            expect(count).toBe(1)

            expect { emitter.setMaxListeners(-1) }.toThrow(KNodeException::class)
            val prevDefault = KNodeEventEmitter.defaultMaxListeners
            try {
                expect { KNodeEventEmitter.defaultMaxListeners = -1 }.toThrow(KNodeException::class)
                KNodeEventEmitter.defaultMaxListeners = 42
                expect(KNodeEventEmitter().getMaxListeners()).toBe(42)
            } finally {
                KNodeEventEmitter.defaultMaxListeners = prevDefault
            }

            var err1: KNodeException? = null
            try {
                emitter.emit("error")
            } catch (err: KNodeException) {
                err1 = err
            }
            expect(err1).toBeNotNull()
            expect(err1!!.code).toBe("ERR_UNHANDLED_ERROR")

            var err2: KNodeException? = null
            try {
                emitter.emit("error", "boom-str")
            } catch (err: KNodeException) {
                err2 = err
            }
            expect(err2).toBeNotNull()
            expect(err2!!.message).toContain("boom-str")

            val removedEvents = mutableListOf<String>()
            emitter.on("removeListener") { args -> removedEvents.add(args[0] as String) }
            emitter.on("a") {}
            emitter.once("b") {}
            emitter.removeAllListeners()
            expect(emitter.eventNames()).toEqual(emptyList<String>())
            expect(removedEvents).toContain("a")
            expect(removedEvents).toContain("b")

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
            expect(rejectedFromError?.message).toBe("emitter-failed")
            expect(rejectedNonThrowable is KNodeException).toBe(true)
            expect(resolvedErrorEvent).toEqual(listOf("captured"))
            expect(preAbortedErr is KNodeAbortError).toBe(true)
            expect(emitter.listeners("msg").firstOrNull()).toBeNull()
        }
    }
}
