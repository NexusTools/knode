package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.jest.mock.JestController
import com.nexustools.knode.jest.mock.ModuleMockRegistry
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.jest.snapshot.SnapshotSerializer
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite
val jestMockTimersAndSnapshotDeepTestSuite: JestSuiteNode = jestSuite("JestMockTimersAndSnapshotDeepTest") {
    describe("FakeTimersController full timer lifecycle") {
        afterEach {
            jest.useRealTimers()
        }

        it("requires fake timers before advancing and tracks system time, performanceNow, and hrtimeNanos") {
            val ctrl = FakeTimersController()
            expect(ctrl.isFakeTimersEnabled).toBe(false)
            expect { ctrl.advanceTimersByTime(10) }.toThrow(IllegalStateException::class)

            val realNow = ctrl.getRealSystemTime()
            expect(realNow).toBeGreaterThan(0L)

            ctrl.useFakeTimers(nowMs = 5_000L)
            expect(ctrl.isFakeTimersEnabled).toBe(true)
            expect(ctrl.now()).toBe(5_000L)
            expect(ctrl.performanceNow()).toBe(0.0)
            expect(ctrl.hrtimeNanos()).toBe(0L)

            ctrl.setSystemTime(9_000L)
            expect(ctrl.now()).toBe(9_000L)

            ctrl.advanceTimersByTime(25)
            expect(ctrl.now()).toBe(9_025L)
            expect(ctrl.performanceNow()).toBe(25.0)
            expect(ctrl.hrtimeNanos()).toBe(25_000_000L)

            ctrl.useRealTimers()
            expect(ctrl.isFakeTimersEnabled).toBe(false)
        }

        it("handles clearTimeout, setInterval ref/unref/refresh/clear, setImmediate, nextTick, and queueMicrotask") {
            jest.useFakeTimers(nowMs = 0L)
            val trace = mutableListOf<String>()

            val cancelledTimeout = jest.fakeTimers.setTimeout(10) { trace.add("should-not-run") }
            jest.fakeTimers.clearTimeout(cancelledTimeout)

            val cancelledImm = jest.fakeTimers.setImmediate { trace.add("imm-cancelled") }
            jest.fakeTimers.clearImmediate(cancelledImm)

            jest.fakeTimers.setImmediate { trace.add("imm") }
            jest.fakeTimers.nextTick { trace.add("nextTick") }
            jest.fakeTimers.queueMicrotask { trace.add("microtask") }

            val interval = jest.fakeTimers.setInterval(20) { trace.add("tick") }
            expect(interval.isInterval).toBe(true)
            expect(interval.delayMs).toBe(20L)
            expect(interval.isCancelled).toBe(false)
            interval.unref()
            expect(interval.isRef).toBe(false)
            interval.ref()
            expect(interval.isRef).toBe(true)
            interval.refresh()

            jest.advanceTimersToNextTimer(2)
            expect(trace).toContain("nextTick")
            expect(trace).toContain("microtask")
            expect(trace).toContain("imm")
            expect(trace).toContain("tick")
            expect(trace).not.toContain("should-not-run")
            expect(trace).not.toContain("imm-cancelled")

            jest.fakeTimers.clearInterval(interval)
            expect(interval.isCancelled).toBe(true)
        }

        it("supports runAllTimers, runAllTimersAsync, runOnlyPendingTimersAsync, and advanceTimersToNextTimerAsync") {
            jest.useFakeTimers(nowMs = 0L)
            val fired = mutableListOf<String>()

            jest.fakeTimers.setTimeout(10) {
                fired.add("t10")
                jest.fakeTimers.setTimeout(15) {
                    fired.add("t25")
                }
            }
            jest.runAllTimers()
            expect(fired).toEqual(listOf("t10", "t25"))
            expect(jest.now()).toBe(25L)

            fired.clear()
            jest.fakeTimers.setTimeout(30) {
                fired.add("pending30")
                jest.fakeTimers.setTimeout(40) {
                    fired.add("nested70")
                }
            }
            jest.runOnlyPendingTimersAsync()
            expect(fired).toEqual(listOf("pending30"))

            jest.advanceTimersToNextTimerAsync()
            expect(fired).toEqual(listOf("pending30", "nested70"))

            jest.fakeTimers.setTimeout(5) { fired.add("asyncAll") }
            jest.runAllTimersAsync()
            expect(fired).toContain("asyncAll")

            // Infinite interval triggers maxTicks safety guard
            jest.fakeTimers.setInterval(5) { }
            expect { jest.fakeTimers.runAllTimers(maxTicks = 3) }.toThrow(IllegalStateException::class)
        }
    }

    describe("JestController mocks, spies, and ModuleMockRegistry") {
        it("supports fn0/fn1/fn2/fnN, mockImplementationOnce, mockName, throw tracking, reset, and restore") {
            val ctrl = JestController()

            val f0 = ctrl.fn { "default0" }.mockName("zeroFn")
            expect(f0.getMockName()).toBe("zeroFn")
            f0.mockImplementationOnce { "once0" }
            expect(f0()).toBe("once0")
            expect(f0()).toBe("default0")

            val f1 = ctrl.fn1<Int, Int> { it * 2 }
            f1.mockImplementationOnce { it + 100 }
            expect(f1(5)).toBe(105)
            expect(f1(5)).toBe(10)
            f1.mockImplementation { throw IllegalStateException("fn-boom") }
            expect { f1(1) }.toThrow("fn-boom")
            expect(f1).not.toHaveLastReturnedWith(10)

            val fN = ctrl.fnN<String?> { args -> args.joinToString("-") }
            fN.mockReturnValueOnce("override")
            expect(fN("a", 1)).toBe("override")
            expect(fN("a", 1)).toBe("a-1")

            val mapTarget = mutableMapOf<String, Any?>()
            val addedSpy = ctrl.spyOn(mapTarget, "dynamicKey")
            addedSpy.mockReturnValue("spy-val")
            expect(addedSpy("x")).toBe("spy-val")
            ctrl.restoreAllMocks()
            expect(mapTarget.containsKey("dynamicKey")).toBe(false)

            val host = object {
                var zeroProp: () -> String = { "origZero" }
            }
            val prop0Spy = ctrl.spyOn(host::zeroProp)
            expect(host.zeroProp()).toBe("origZero")
            prop0Spy.mockReturnValue("patchedZero")
            expect(host.zeroProp()).toBe("patchedZero")

            val targetObj = Any()
            val m0Impl: () -> String = { "m0-orig" }
            val mNImpl: (Array<out Any?>) -> Int = { args -> args.size }
            val directSpy0 = ctrl.spyOn(targetObj, "m0", m0Impl)
            val directSpyN = ctrl.spyOn(targetObj, "mN", mNImpl)
            expect(directSpy0()).toBe("m0-orig")
            expect(directSpyN("a", "b")).toBe(2)

            ctrl.clearAllMocks()
            expect(f0).not.toHaveBeenCalled()
            ctrl.resetAllMocks()
            expect(fN("z")).toBeNull()
            ctrl.restoreAllMocks()
            expect(host.zeroProp()).toBe("origZero")
        }

        it("supports ModuleMockRegistry mock, doMock, dontMock, requireMock, requireActual, and isolateModules") {
            val ctrl = JestController()
            var factoryRuns = 0
            ctrl.doMock("pkg:svc") {
                factoryRuns++
                mapOf("run" to factoryRuns)
            }
            expect(ctrl.modules.isMocked("pkg:svc")).toBe(true)
            expect(ctrl.requireMock("pkg:svc")).toEqual(mapOf("run" to 1))
            expect(ctrl.requireMock("pkg:svc")).toEqual(mapOf("run" to 1))
            expect(factoryRuns).toBe(1)

            ctrl.isolateModules {
                expect(ctrl.requireMock("pkg:svc")).toEqual(mapOf("run" to 2))
            }
            expect(ctrl.requireActual("pkg:svc")).toEqual(mapOf("run" to 1))

            ctrl.dontMock("pkg:svc")
            expect(ctrl.modules.isMocked("pkg:svc")).toBe(false)
            expect(ctrl.requireActual("pkg:svc")).toBeNull()
        }
    }

    describe("SnapshotManager file persistence, updates, CI mode, and inline snapshots") {
        it("creates, matches, rejects mismatches, updates, and enforces CI mode on .snap files") {
            val testFile = "build/test-tmp/snap-deep/DeepSpec.kt"
            val snapDir = "build/test-tmp/snap-deep/__snapshots__"
            val resolvedPath = PlatformSnapshotStorage.resolveSnapshotPath(testFile, snapDir)
            PlatformSnapshotStorage.delete(resolvedPath)

            try {
                val writerMgr = SnapshotManager(updateSnapshots = false, snapshotDir = snapDir, colors = false)
                writerMgr.addSerializer(object : SnapshotSerializer {
                    override fun test(value: Any?): Boolean = value is String && value.startsWith("TAG:")
                    override fun print(value: Any?, serialize: (Any?, Int) -> String, indent: Int): String =
                        "<${(value as String).removePrefix("TAG:")}>"
                })
                expect(writerMgr.getSerializers()).toHaveLength(1)

                val trickyPayload = "backtick ` dollar \${x} slash \\"
                writerMgr.matchSnapshot(testFile, "suite > test", 1, trickyPayload, hint = "my hint")
                expect(writerMgr.addedCount).toBe(1)
                expect(PlatformSnapshotStorage.exists(resolvedPath)).toBe(true)

                val readerMgr = SnapshotManager(updateSnapshots = false, snapshotDir = snapDir, colors = false)
                readerMgr.matchSnapshot(testFile, "suite > test", 1, trickyPayload, hint = "my hint")
                expect(readerMgr.matchedCount).toBe(1)

                expect {
                    readerMgr.matchSnapshot(testFile, "suite > test", 1, "changed-value", hint = "my hint")
                }.toThrow(AssertionFailureError::class)
                expect(readerMgr.failedCount).toBe(1)

                val updateMgr = SnapshotManager(updateSnapshots = true, snapshotDir = snapDir, colors = false)
                updateMgr.matchSnapshot(testFile, "suite > test", 1, "updated-value", hint = "my hint")
                expect(updateMgr.updatedCount).toBe(1)

                val ciMgr = SnapshotManager(updateSnapshots = false, snapshotDir = snapDir, colors = false, ciNoNewSnapshots = true)
                expect {
                    ciMgr.matchSnapshot(testFile, "suite > brand new", 1, "new")
                }.toThrow(AssertionFailureError::class)
                expect(ciMgr.failedCount).toBe(1)

                expect {
                    ciMgr.matchSnapshot(testFile, "suite > test", 1, "x", isNot = true)
                }.toThrow(AssertionFailureError::class)
                expect {
                    ciMgr.matchInlineSnapshot("x", null, isNot = false)
                }.toThrow(AssertionFailureError::class)
                expect {
                    ciMgr.matchInlineSnapshot("x", "\"y\"", isNot = false)
                }.toThrow(AssertionFailureError::class)
                expect {
                    ciMgr.matchInlineSnapshot("x", "\"x\"", isNot = true)
                }.toThrow(AssertionFailureError::class)

                updateMgr.matchInlineSnapshot("x", null)
                expect(updateMgr.addedCount).toBe(1)

                expect { expect { 1 }.toThrowErrorMatchingSnapshot() }.toThrow(AssertionFailureError::class)
                expect { expect { 1 }.toThrowErrorMatchingInlineSnapshot("\"x\"") }.toThrow(AssertionFailureError::class)
            } finally {
                PlatformSnapshotStorage.delete(resolvedPath)
            }
        }
    }

    describe("MockFunction0/1/2/N, SpyHandle, FakeTimersController, and ModuleMockRegistry full coverage") {
        afterEach {
            jest.useRealTimers()
        }

        it("covers all methods on MockFunction0, MockFunction1, MockFunction2, MockFunctionN, and SpyHandle") {
            val ctrl = JestController()

            // MockFunction0 without defaultImpl and with all fluent methods
            val m0Null = ctrl.fn<Any?>()
            expect(m0Null()).toBeNull()
            val fn0Ref = m0Null.asFunction()
            m0Null.mockReturnValue("rv").mockName("m0")
            expect(fn0Ref()).toBe("rv")
            expect(m0Null.getMockName()).toBe("m0")
            m0Null.mockReturnValueOnce("rvOnce")
            expect(m0Null()).toBe("rvOnce")
            m0Null.mockImplementation { "impl0" }
            expect(m0Null()).toBe("impl0")
            expect(m0Null.mock.instances).toHaveLength(4)
            expect(m0Null.mock.contexts).toHaveLength(4)
            expect(m0Null.mock.invocationCallOrder).toHaveLength(4)
            m0Null.mockClear()
            m0Null.mockReset()
            m0Null.mockRestore()

            val m0Async = ctrl.fn<KNodePromise<Any?>>()
            m0Async.mockResolvedValue("res0")
            expect(m0Async()).resolves.toBe("res0")
            m0Async.mockResolvedValueOnce("res0Once")
            expect(m0Async()).resolves.toBe("res0Once")
            m0Async.mockRejectedValueOnce(IllegalStateException("rej0Once"))
            expect(m0Async()).rejects.toThrow("rej0Once")
            m0Async.mockRejectedValue(IllegalStateException("rej0"))
            expect(m0Async()).rejects.toThrow("rej0")

            // MockFunction1 all methods
            val m1 = ctrl.fn1<String, Any?> { "def:$it" }.mockName("m1")
            expect(m1.getMockName()).toBe("m1")
            val fn1Ref = m1.asFunction()
            expect(fn1Ref("a")).toBe("def:a")
            m1.mockReturnValue("rv1")
            expect(m1("b")).toBe("rv1")
            m1.mockReturnValueOnce("rv1Once")
            expect(m1("c")).toBe("rv1Once")
            m1.mockResolvedValue("res1")
            expect(m1("d")).resolves.toBe("res1")
            m1.mockRejectedValue(IllegalStateException("rej1"))
            expect(m1("e")).rejects.toThrow("rej1")
            m1.mockClear().mockReset().mockRestore()
            expect(m1("f")).toBe("def:f")

            // MockFunction2 all methods (with and without defaultImpl)
            val m2Null = ctrl.fn2<Int, Int, Any?>()
            expect(m2Null(1, 2)).toBeNull()
            val m2 = ctrl.fn2<Int, Int, Any?> { a, b -> a + b }.mockName("m2")
            expect(m2.getMockName()).toBe("m2")
            val fn2Ref = m2.asFunction()
            expect(fn2Ref(2, 3)).toBe(5)
            m2.mockReturnValue(99)
            expect(m2(1, 1)).toBe(99)
            m2.mockImplementation { x, y -> x * y }
            expect(m2(3, 4)).toBe(12)
            m2.mockImplementationOnce { x, y -> x - y }
            expect(m2(9, 2)).toBe(7)
            m2.mockResolvedValue("res2")
            expect(m2(0, 0)).resolves.toBe("res2")
            m2.mockResolvedValueOnce("res2Once")
            expect(m2(0, 0)).resolves.toBe("res2Once")
            m2.mockRejectedValueOnce(IllegalStateException("rej2Once"))
            expect(m2(0, 0)).rejects.toThrow("rej2Once")
            m2.mockRejectedValue(IllegalStateException("rej2"))
            expect(m2(0, 0)).rejects.toThrow("rej2")
            m2.mockClear().mockReset().mockRestore()
            expect(m2(4, 5)).toBe(9)

            // MockFunctionN all methods (with and without defaultImpl)
            val mNNull = ctrl.fnN<Any?>()
            expect(mNNull(1)).toBeNull()
            val mN = ctrl.fnN<Any?> { args -> args.size }.mockName("mN")
            expect(mN.getMockName()).toBe("mN")
            mN.mockReturnValue("rvN")
            expect(mN(1, 2)).toBe("rvN")
            mN.mockImplementation { args -> args.joinToString(",") }
            expect(mN("x", "y")).toBe("x,y")
            mN.mockImplementationOnce { args -> "once:${args.size}" }
            expect(mN(1, 2, 3)).toBe("once:3")
            mN.mockResolvedValue("resN")
            expect(mN()).resolves.toBe("resN")
            mN.mockResolvedValueOnce("resNOnce")
            expect(mN()).resolves.toBe("resNOnce")
            mN.mockRejectedValueOnce(IllegalStateException("rejNOnce"))
            expect(mN()).rejects.toThrow("rejNOnce")
            mN.mockRejectedValue(IllegalStateException("rejN"))
            expect(mN()).rejects.toThrow("rejN")
            mN.mockClear().mockReset().mockRestore()
            expect(mN("a", "b")).toBe(2)

            // SpyHandle all methods + idempotent mockRestore
            val spyTarget = mutableMapOf<String, Any?>()
            val spy = ctrl.spyOn(spyTarget, "op").mockName("spyOp")
            expect(spy.getMockName()).toBe("spyOp")
            expect(spy.isRestored).toBe(false)
            spy.mockReturnValueOnce("sOnce")
            expect(spy("a")).toBe("sOnce")
            spy.mockImplementationOnce { args -> "sImplOnce:${args.size}" }
            expect(spy("a", "b")).toBe("sImplOnce:2")
            spy.mockResolvedValueOnce("sResOnce")
            expect(spy()).resolves.toBe("sResOnce")
            spy.mockResolvedValue("sRes")
            expect(spy()).resolves.toBe("sRes")
            spy.mockRejectedValueOnce(IllegalStateException("sRejOnce"))
            expect(spy()).rejects.toThrow("sRejOnce")
            spy.mockRejectedValue(IllegalStateException("sRej"))
            expect(spy()).rejects.toThrow("sRej")
            spy.mockClear().mockReset()
            spy.mockRestore()
            spy.mockRestore()
            expect(spy.isRestored).toBe(true)
        }

        it("covers FakeTimersController disabled queries, default args, raw loop timers, and interval cutoffs") {
            val ft = FakeTimersController()
            expect(ft.now()).toBeGreaterThan(0L)
            expect(ft.performanceNow()).toBeGreaterThanOrEqual(0.0)
            expect(ft.hrtimeNanos()).toBeGreaterThanOrEqual(0L)
            ft.useRealTimers()
            ft.clearAllTimers()
            expect(ft.getTimerCount()).toBe(0)

            ft.useFakeTimers(nowMs = 1_000L)
            ft.useFakeTimers(nowMs = 2_000L)
            expect(ft.getTimerCount()).toBe(0)

            // Raw loop timer detected by getTimerCount() when activeTracked == 0
            var rawFired = false
            ft.eventLoop!!.setTimeout(25) { rawFired = true }
            expect(ft.getTimerCount()).toBe(1)
            ft.advanceTimersToNextTimer()
            expect(rawFired).toBe(true)

            // Default delay setTimeout + clearAllTimers with active timer & immediate
            var ran = false
            ft.setTimeout { ran = true }
            ft.setImmediate { ran = true }
            expect(ft.getTimerCount()).toBe(2)
            ft.clearAllTimers()
            ft.advanceTimersToNextTimer()
            expect(ran).toBe(false)

            // Default step=1 on advanceTimersToNextTimerAsync when empty, plus interval cancelling self
            ft.advanceTimersToNextTimerAsync()
            var ticks = 0
            lateinit var intervalHandle: com.nexustools.knode.loop.KNodeTimerHandle
            intervalHandle = ft.setInterval(10) {
                ticks++
                if (ticks >= 2) {
                    ft.clearInterval(intervalHandle)
                }
            }
            ft.runOnlyPendingTimers()
            expect(ticks).toBe(1)
            ft.runOnlyPendingTimersAsync()
            expect(ticks).toBe(2)

            // runAllTimersAsync maxTicks guard
            ft.setInterval(5) {}
            var maxTicksHit = false
            try {
                ft.runAllTimersAsync(maxTicks = 2)
            } catch (e: IllegalStateException) {
                maxTicksHit = e.message?.contains("Aborting runAllTimersAsync") == true
            }
            expect(maxTicksHit).toBe(true)
            ft.useRealTimers()
        }

        it("covers ModuleMockRegistry KNodeModuleId integration, unmock, requireActual, and resetModules") {
            val preRegistered = KNodeModuleRegistry.registeredModules().toSet()
            val prevUrl = KNodeModuleRegistry.getOrNull(KNodeModuleId.URL)
            val originalUrlMod = object : KNodeBuiltinModule {
                override val moduleId: KNodeModuleId = KNodeModuleId.URL
            }
            val mockedUrlMod = object : KNodeBuiltinModule {
                override val moduleId: KNodeModuleId = KNodeModuleId.URL
            }
            try {
                KNodeModuleRegistry.registerInstance(KNodeModuleId.URL, originalUrlMod)
                val reg = ModuleMockRegistry()
                reg.mock("node:url") { mockedUrlMod }
                expect(reg.requireMock("node:url")).toBe(mockedUrlMod)
                expect(reg.requireActual("node:url")).toBe(originalUrlMod)
                expect(KNodeModuleRegistry.getOrNull(KNodeModuleId.URL)).toBe(mockedUrlMod)

                reg.unmock("node:url")
                expect(KNodeModuleRegistry.getOrNull(KNodeModuleId.URL)).toBe(originalUrlMod)

                // Mock with non-KNodeBuiltinModule + resetModules restore
                reg.mock("node:url") { mapOf("nonBuiltin" to true) }
                reg.mock("unknown:no-factory")
                expect(reg.requireMock("unknown:no-factory")).toBeNull()
                reg.resetModules()
                expect(KNodeModuleRegistry.getOrNull(KNodeModuleId.URL)).toBe(originalUrlMod)
                expect(reg.requireActual("node:url")).toBe(originalUrlMod)
            } finally {
                if (prevUrl != null) {
                    KNodeModuleRegistry.registerInstance(KNodeModuleId.URL, prevUrl)
                } else if (preRegistered.isEmpty()) {
                    KNodeModuleRegistry.clear()
                }
            }
        }

        it("covers JestController spyOn map variants, timer delegates, setTimeout, and retryTimes") {
            val ctrl = JestController()
            val m0 = ctrl.fn<String> { "m0" }
            val m1 = ctrl.fn1<Int, String> { "m1:$it" }
            val m2 = ctrl.fn2<Int, Int, Int> { a, b -> a + b }
            val mN = ctrl.fnN<Int> { args -> args.size }
            val f0: () -> String = { "f0" }
            val f2: (Int, Int) -> Int = { a, b -> a * b }
            val f3: (Int, Int, Int) -> Int = { a, b, c -> a + b + c }
            val f4: (Int, Int, Int, Int) -> Int = { a, b, c, d -> a + b + c + d }

            val bag = linkedMapOf<String, Any?>(
                "m0" to m0,
                "m1" to m1,
                "m2" to m2,
                "mN" to mN,
                "f0" to f0,
                "f2" to f2,
                "f3" to f3,
                "f4" to f4,
                "raw" to "literal"
            )
            expect(ctrl.spyOn(bag, "m0").invoke()).toBe("m0")
            expect(ctrl.spyOn(bag, "m1").invoke(7)).toBe("m1:7")
            expect(ctrl.spyOn(bag, "m2").invoke(3, 4)).toBe(7)
            expect(ctrl.spyOn(bag, "mN").invoke("a", "b", "c")).toBe(3)
            expect(ctrl.spyOn(bag, "f0").invoke(1, 2)).toBe("f0")
            expect(ctrl.spyOn(bag, "f2").invoke(3, 5)).toBe(15)
            expect(ctrl.spyOn(bag, "f3").invoke(1, 2, 3)).toBe(6)
            expect(ctrl.spyOn(bag, "f4").invoke(1, 2, 3, 4, 5)).toBe(10)
            expect(ctrl.spyOn(bag, "raw").invoke()).toBe("literal")

            // Direct timer delegation on JestController
            expect(ctrl.getRealSystemTime()).toBeGreaterThan(0L)
            ctrl.useFakeTimers(nowMs = 1_000L)
            try {
                expect(ctrl.now()).toBe(1_000L)
                ctrl.setSystemTime(2_000L)
                expect(ctrl.now()).toBe(2_000L)
                var count = 0
                ctrl.fakeTimers.setTimeout(10L) { count++ }
                expect(ctrl.getTimerCount()).toBe(1)
                ctrl.advanceTimersByTime(10L)
                expect(count).toBe(1)
                ctrl.fakeTimers.setTimeout(15L) { count++ }
                ctrl.advanceTimersByTimeAsync(15L)
                expect(count).toBe(2)
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.runAllTimers()
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.runAllTimersAsync()
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.runOnlyPendingTimers()
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.runOnlyPendingTimersAsync()
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.advanceTimersToNextTimer()
                ctrl.fakeTimers.setTimeout(5L) { count++ }
                ctrl.advanceTimersToNextTimerAsync()
                expect(count).toBe(8)
                ctrl.fakeTimers.setTimeout(50L) { count++ }
                ctrl.clearAllTimers()
                expect(ctrl.getTimerCount()).toBe(0)
            } finally {
                ctrl.useRealTimers()
            }

            // setTimeout / retryTimes validation & scoped vs unscoped behavior
            expect { ctrl.setTimeout(0L) }.toThrow(IllegalArgumentException::class)
            expect { ctrl.retryTimes(-1) }.toThrow(IllegalArgumentException::class)
            ctrl.setTimeout(2_500L)
            ctrl.retryTimes(3, logErrorsBeforeRetry = true)
            expect(ctrl.configuredTimeoutMs).toBe(2_500L)
            expect(ctrl.configuredRetryCount).toBe(3)
            expect(ctrl.logErrorsBeforeRetry).toBe(true)

            val scopedSuite = com.nexustools.knode.jest.dsl.jestSuite("ctrl-scoped") {
                ctrl.setTimeout(1_200L)
                ctrl.retryTimes(2)
                it("passes") { expect("ok").toBe("ok") }
            }
            com.nexustools.knode.jest.dsl.JestSuiteRegistry.remove(scopedSuite)
            expect(scopedSuite.defaultTimeoutMs).toBe(1_200L)
            expect(scopedSuite.retryTimes).toBe(2)

            ctrl.mock("plain:m1").doMock("plain:m2")
            expect(ctrl.modules.isMocked("plain:m1")).toBe(true)
            expect(ctrl.modules.isMocked("plain:m2")).toBe(true)
        }
    }
}
