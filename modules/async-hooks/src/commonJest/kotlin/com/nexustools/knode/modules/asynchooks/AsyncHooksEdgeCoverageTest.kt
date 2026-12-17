package com.nexustools.knode.modules.asynchooks

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.runtime.KNodeModuleId
import kotlinx.coroutines.withContext

@JestSuite("AsyncHooksEdgeCoverage")
val asyncHooksEdgeCoverageSuite = jestSuite("AsyncHooksEdgeCoverage") {
    describe("AsyncLocalStorage coroutine propagation, AsyncHook, AsyncResource, and KNodeAsyncHooks") {
        it("covers runSuspending, getStoreSuspending, asContextElement, bind, snapshot, nextTick, and setImmediate") {
            expect(KNodeAsyncHooksModuleProvider.moduleId).toBe(KNodeModuleId.ASYNC_HOOKS)
            expect(KNodeAsyncHooksModuleProvider.create()).toBe(KNodeAsyncHooks)

            val als = AsyncLocalStorage<String>()
            val suspendOut = als.runSuspending("ctx-1") {
                als.getStoreSuspending()
            }
            expect(suspendOut).toBe("ctx-1")
            expect(als.getStoreSuspending()).toBeNull()

            withContext(als.asContextElement("ctx-2")) {
                expect(als.getStoreSuspending()).toBe("ctx-2")
            }

            val bound = als.run("bound-val") {
                als.bind { als.getStore() }
            }
            expect(bound()).toBe("bound-val")
            val snapFn = als.run("snap-val") {
                AsyncLocalStorage.snapshot()
            }
            expect(snapFn().stores[als]).toBe("snap-val")

            val wrapFn = als.run("wrapped") {
                KNodeAsyncHooks.wrapCallback {
                    expect(als.getStore()).toBe("wrapped")
                }
            }
            wrapFn()

            // KNodeAsyncHooks nextTick / setImmediate / executionAsyncResource + AsyncHook disable/dispose
            val loop = KNodeEventLoop()
            val events = mutableListOf<String>()
            val hook = KNodeAsyncHooks.createHook(
                KNodeAsyncHookCallbacks(
                    init = { id, type, _, res ->
                        if (type == "EdgeRes") events.add("init:$id:${res != null}")
                    },
                    destroy = { id -> events.add("destroy:$id") }
                )
            ).enable()
            hook.enable() // idempotent enable

            loop.withCurrent {
                val r = AsyncResource("EdgeRes")
                r.runInAsyncScope {
                    expect(KNodeAsyncHooks.executionAsyncResource()).toBe(r)
                }
                KNodeAsyncHooks.nextTick(loop) {
                    events.add("tick")
                }
                KNodeAsyncHooks.setImmediate(loop) {
                    events.add("imm")
                }
                r.emitDestroy()
            }
            loop.run()
            hook.disable()
            hook.disable()
            hook.dispose()

            expect(events).toContain("tick")
            expect(events).toContain("imm")
            expect(KNodeAsyncHooks.executionAsyncResource()).toBeNull()
        }
    }
}
