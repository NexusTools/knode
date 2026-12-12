package com.nexustools.knode.jest

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.mock.FakeTimersController
import com.nexustools.knode.jest.mock.JestController
import com.nexustools.knode.jest.snapshot.PlatformSnapshotStorage
import com.nexustools.knode.jest.snapshot.SnapshotManager
import com.nexustools.knode.jest.snapshot.SnapshotSerializer
import com.nexustools.knode.promise.KNodePromise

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

            val fN = ctrl.fnN<String> { args -> args.joinToString("-") }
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
}
