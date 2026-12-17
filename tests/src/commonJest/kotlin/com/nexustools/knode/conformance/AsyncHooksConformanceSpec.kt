package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeAsyncHookCallbacks
import com.nexustools.knode.modules.asynchooks.AsyncLocalStorage
import com.nexustools.knode.modules.asynchooks.AsyncResource
import com.nexustools.knode.modules.asynchooks.KNodeAsyncHooks
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("AsyncHooksConformance")
val asyncHooksConformanceSpec = jestSuite("AsyncHooksConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:async_hooks edge cases mirrored from test-async-*.js") {
        it("propagates AsyncLocalStorage across nested run, exit, enterWith, disable, and loop timers") {
            val als = KNode.asyncHooks.createAsyncLocalStorage<String>()
            expect(als.getStore()).toBeNull()

            var insideRun: String? = null
            var insideExit: String? = "unexpected"
            var insideNested: String? = null
            var afterNested: String? = null

            als.run("outer-req") {
                insideRun = als.getStore()
                als.run("inner-req") {
                    insideNested = als.getStore()
                }
                afterNested = als.getStore()
                als.exit {
                    insideExit = als.getStore()
                }
            }

            expect(insideRun).toBe("outer-req")
            expect(insideNested).toBe("inner-req")
            expect(afterNested).toBe("outer-req")
            expect(insideExit).toBeNull()
            expect(als.getStore()).toBeNull()

            val directAls = AsyncLocalStorage<Int>()
            var timerStore: Int? = null
            ConformanceLoopHelper.runCallbacks { loop, finish ->
                KNodeAsyncHooks.installLoopContextPropagation(loop)
                directAls.run(77) {
                    KNodeAsyncHooks.setTimeout(0L, loop) {
                        timerStore = directAls.getStore()
                        finish(null)
                    }
                }
            }
            expect(timerStore).toBe(77)
            expect(directAls.getStore()).toBeNull()

            directAls.enterWith(99)
            expect(directAls.getStore()).toBe(99)
            directAls.disable()
            expect(directAls.getStore()).toBeNull()
        }

        it("tracks init/before/after/destroy lifecycle via AsyncResource and createHook") {
            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { KNode.asyncHooks.createHook(KNodeAsyncHookCallbacks()) }
                    .toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            if (ConformancePlatformSupport.isNodeJs) {
                val nodeHook = KNode.asyncHooks.createHook(
                    KNodeAsyncHookCallbacks(
                        init = { _, _, _, _ -> },
                        before = { _ -> },
                        after = { _ -> },
                        destroy = { _ -> }
                    )
                ).enable()
                try {
                    expect(KNode.require(KNodeModuleId.ASYNC_HOOKS.specifier)).toBeNotNull()
                } finally {
                    nodeHook.disable()
                    nodeHook.dispose()
                }
                return@it
            }

            val hookEvents = mutableListOf<String>()
            val hook = KNode.asyncHooks.createHook(
                KNodeAsyncHookCallbacks(
                    init = { asyncId, type, triggerAsyncId, _ ->
                        hookEvents.add("init:$asyncId:$type:$triggerAsyncId")
                    },
                    before = { id -> hookEvents.add("before:$id") },
                    after = { id -> hookEvents.add("after:$id") },
                    destroy = { id -> hookEvents.add("destroy:$id") }
                )
            ).enable()

            try {
                val res = AsyncResource("ConformanceWork")
                val id = res.asyncId()
                var execId = -1L
                var triggerId = -1L
                res.runInAsyncScope {
                    execId = KNodeAsyncHooks.executionAsyncId()
                    triggerId = KNodeAsyncHooks.triggerAsyncId()
                }
                res.emitDestroy()

                expect(id).toBeGreaterThan(0)
                expect(execId).toBe(id)
                expect(triggerId).toBeGreaterThanOrEqual(0)
                expect(hookEvents).toContain("before:$id")
                expect(hookEvents).toContain("after:$id")
                expect(hookEvents).toContain("destroy:$id")
            } finally {
                hook.disable()
                hook.dispose()
            }

            expect(KNode.require(KNodeModuleId.ASYNC_HOOKS.specifier)).toBeNotNull()
        }
    }
}
