package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

@JestSuite
val jestMockAndTimersSelfTestSuite: JestSuiteNode = jestSuite("JestMockAndTimersSelfTest") {
    describe("mock functions, spies, and module mocking") {
        afterEach {
            jest.restoreAllMocks()
            jest.resetModules()
        }

        it("tracks calls, return values, once queues, and mock assertions") {
            val fn = jest.fn2<Int, Int, Int> { a, b -> a + b }
            fn.mockReturnValueOnce(100)
            expect(fn(1, 2)).toBe(100)
            expect(fn(3, 4)).toBe(7)

            expect(fn).toHaveBeenCalled()
            expect(fn).toHaveBeenCalledTimes(2)
            expect(fn).toHaveBeenCalledWith(1, 2)
            expect(fn).toHaveBeenLastCalledWith(3, 4)
            expect(fn).toHaveBeenNthCalledWith(1, 1, 2)
            expect(fn).toHaveReturned()
            expect(fn).toHaveReturnedTimes(2)
            expect(fn).toHaveReturnedWith(100)
            expect(fn).toHaveLastReturnedWith(7)
            expect(fn).toHaveNthReturnedWith(1, 100)

            fn.mockClear()
            expect(fn).not.toHaveBeenCalled()
        }

        it("supports async resolved/rejected values on mocks") {
            val asyncFn = jest.fn1<String, KNodePromise<String>>()
                .mockResolvedValueOnce("first")
                .mockRejectedValueOnce(IllegalStateException("async-fail"))

            expect(asyncFn("a")).resolves.toBe("first")
            expect(asyncFn("b")).rejects.toThrow("async-fail")
        }

        it("supports spyOn on MutableMap and KMutableProperty0 and restores originals") {
            val bag = mutableMapOf<String, Any?>("greet" to { name: Any? -> "hi $name" })
            val spy = jest.spyOn(bag, "greet")
            expect(spy("ada")).toBe("hi ada")
            spy.mockReturnValue("mocked")
            expect(spy("ada")).toBe("mocked")
            expect(spy).toHaveBeenCalledTimes(2)
            jest.restoreAllMocks()
            expect(bag["greet"]).not.toBe(spy)

            val container = object {
                var compute: (Int) -> Int = { x -> x * 3 }
            }
            val propSpy = jest.spyOn1(container::compute)
            expect(container.compute(4)).toBe(12)
            propSpy.mockImplementation { args -> (args[0] as Int) * 10 }
            expect(container.compute(4)).toBe(40)
            propSpy.mockRestore()
            expect(container.compute(4)).toBe(12)
        }

        it("supports jest.mock, requireMock, and unmock") {
            jest.mock("custom:service") { mapOf("version" to 2) }
            expect(jest.requireMock("custom:service")).toEqual(mapOf("version" to 2))
            jest.unmock("custom:service")
            expect(jest.modules.isMocked("custom:service")).toBe(false)
        }
    }

    describe("fake timers hooked to KNodeEventLoop and async promises") {
        afterEach {
            jest.useRealTimers()
        }

        it("advances timers chronologically and updates virtual clock") {
            jest.useFakeTimers(nowMs = 10_000L)
            val trace = mutableListOf<String>()

            jest.fakeTimers.setTimeout(50) {
                trace.add("t50@${jest.now()}")
                jest.fakeTimers.setTimeout(25) {
                    trace.add("t75@${jest.now()}")
                }
            }
            KNodeEventLoop.current().setTimeout(30) {
                trace.add("loop30@${jest.now()}")
            }

            expect(jest.getTimerCount()).toBeGreaterThan(0)
            jest.advanceTimersByTime(40)
            expect(trace).toEqual(listOf("loop30@10030"))

            jest.advanceTimersByTime(40)
            expect(trace).toEqual(listOf("loop30@10030", "t50@10050", "t75@10075"))
            expect(jest.now()).toBe(10_080L)
        }

        it("supports advanceTimersByTimeAsync with KNodePromise microtask draining") {
            jest.useFakeTimers(nowMs = 0L)
            var result: String? = null

            val loop = KNodeEventLoop.current()
            loop.setTimeout(100) {
                KNodePromise.resolve("done", loop).then { value ->
                    result = value
                }
            }

            jest.advanceTimersByTimeAsync(100)
            expect(result).toBe("done")
        }

        it("supports runOnlyPendingTimers and clearAllTimers on intervals") {
            jest.useFakeTimers(nowMs = 0L)
            var ticks = 0
            jest.fakeTimers.setInterval(10) {
                ticks++
            }
            jest.runOnlyPendingTimers()
            expect(ticks).toBe(1)

            jest.clearAllTimers()
            jest.advanceTimersByTime(100)
            expect(ticks).toBe(1)
        }
    }
}
