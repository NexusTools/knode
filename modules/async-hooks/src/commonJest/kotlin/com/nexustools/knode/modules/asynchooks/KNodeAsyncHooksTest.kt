package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.KNode
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

@JestSuite("KNodeAsyncHooks")
val knodeAsyncHooksSuite = jestSuite("KNodeAsyncHooks") {
    describe("KNodeAsyncHooks") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("asyncLocalStoragePropagatesAcrossSyncLoopWrapBindAndCoroutines") {
            val als = AsyncLocalStorage<String>()
            val loop = KNodeEventLoop()
            KNodeAsyncHooks.installLoopContextPropagation(loop)

            var seenInRun: String? = null
            var seenInExit: String? = "non-null"
            var seenInTimer: String? = null
            var seenInNextTick: String? = null
            var seenInImmediate: String? = null
            var seenInWrapped: String? = null
            var seenInBound: String? = null
            var seenAfterRun: String? = "non-null"
            var wrappedCallback: (() -> Unit)? = null
            var boundAlsFn: (() -> String?)? = null

            als.run("req-42") {
                seenInRun = als.getStore()
                wrappedCallback = KNodeAsyncHooks.wrapCallback {
                    seenInWrapped = als.getStore()
                }
                boundAlsFn = als.bind { als.getStore() }
                val snap = AsyncLocalStorage.snapshot()
                expect(snap().stores[als]).toBe("req-42")

                als.exit {
                    seenInExit = als.getStore()
                }
                KNodeAsyncHooks.nextTick(loop) {
                    seenInNextTick = als.getStore()
                }
                KNodeAsyncHooks.setImmediate(loop) {
                    seenInImmediate = als.getStore()
                }
                KNodeAsyncHooks.setTimeout(0L, loop) {
                    seenInTimer = als.getStore()
                }
            }
            seenAfterRun = als.getStore()
            wrappedCallback?.invoke()
            seenInBound = boundAlsFn?.invoke()
            loop.run()

            expect(seenInRun).toBe("req-42")
            expect(seenInExit).toBeNull()
            expect(seenInTimer).toBe("req-42")
            expect(seenInNextTick).toBe("req-42")
            expect(seenInImmediate).toBe("req-42")
            expect(seenInWrapped).toBe("req-42")
            expect(seenInBound).toBe("req-42")
            expect(seenAfterRun).toBeNull()

            // enterWith & disable
            als.enterWith("entered")
            expect(als.getStore()).toBe("entered")
            als.disable()
            expect(als.getStore()).toBeNull()

            // asContextElement & runSuspending
            var seenInCoroutine: String? = null
            var seenViaElement: String? = null
            val ctxEl = als.asContextElement("el-store")
            val suspendBlock: suspend () -> Unit = {
                als.runSuspending("req-coro") {
                    seenInCoroutine = als.getStoreSuspending()
                }
            }
            suspendBlock.startCoroutine(object : Continuation<Unit> {
                override val context: CoroutineContext = EmptyCoroutineContext
                override fun resumeWith(result: Result<Unit>) {
                    result.getOrThrow()
                }
            })
            val elemBlock: suspend () -> Unit = {
                seenViaElement = als.getStoreSuspending()
            }
            elemBlock.startCoroutine(object : Continuation<Unit> {
                override val context: CoroutineContext = ctxEl
                override fun resumeWith(result: Result<Unit>) {
                    result.getOrThrow()
                }
            })
            expect(seenInCoroutine).toBe("req-coro")
            expect(seenViaElement).toBe("el-store")
            als.disable()
            expect(als.getStore()).toBeNull()
        }

        it("asyncResourceAndHookTrackExecutionTriggerAndPromiseResolve") {
            val events = mutableListOf<String>()
            val hook = KNodeAsyncHooks.createHook(
                KNodeAsyncHookCallbacks(
                    init = { id, type, trigger, _ -> events.add("init:$id:$type:$trigger") },
                    before = { id -> events.add("before:$id") },
                    after = { id -> events.add("after:$id") },
                    destroy = { id -> events.add("destroy:$id") },
                    promiseResolve = { id -> events.add("resolve:$id") }
                )
            )
            expect(hook.isDisposed).toBe(false)
            hook.enable()

            try {
                val resource = AsyncResource("CustomJob")
                val expectedId = resource.asyncId()
                expect(resource.triggerAsyncId()).toBe(1L)
                var insideExecId = -1L
                var insideTriggerId = -1L
                var insideRes: Any? = null
                val bound = resource.bind {
                    insideExecId = KNodeAsyncHooks.executionAsyncId()
                    insideTriggerId = KNodeAsyncHooks.triggerAsyncId()
                    insideRes = KNodeAsyncHooks.executionAsyncResource()
                    42
                }
                expect(bound()).toBe(42)
                KNodeAsyncHooks.notifyPromiseResolve(expectedId)
                // emitDestroy is idempotent
                resource.emitDestroy()
                resource.emitDestroy()

                expect(insideExecId).toBe(expectedId)
                expect(insideTriggerId).toBe(1L)
                expect(insideRes).toBe(resource)
                expect(events).toContain("init:$expectedId:CustomJob:1")
                expect(events).toContain("before:$expectedId")
                expect(events).toContain("after:$expectedId")
                expect(events).toContain("resolve:$expectedId")
                expect(events.count { it == "destroy:$expectedId" }).toBe(1)

                hook.disable()
                val afterDisable = AsyncResource("AfterDisable")
                afterDisable.emitDestroy()
                expect(events.any { it.contains("AfterDisable") }).toBe(false)
            } finally {
                hook.dispose()
                expect(hook.isDisposed).toBe(true)
            }

            KNodeModuleRegistry.registerProvider(KNodeAsyncHooksModuleProvider)
            expect(KNode.asyncHooks).toBe(KNodeAsyncHooks)
            expect(KNode.require(KNodeModuleId.ASYNC_HOOKS.specifier)).toBe(KNodeAsyncHooks)
        }
    }
}
