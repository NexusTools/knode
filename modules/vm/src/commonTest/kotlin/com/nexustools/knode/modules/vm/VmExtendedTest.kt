package com.nexustools.knode.modules.vm

import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeVmScriptOptions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

class VmExtendedTest {
    private class StubFreeEngine : KNodeVmEngine {
        override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)

        override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
            object : KNodeVmScript {
                override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                    evaluate(code, context, options.filename)

                override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                    evaluate(code, null, options.filename)
            }

        override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
            evaluate(code, context, options.filename)

        override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
            evaluate(code, null, options.filename)

        private fun evaluate(code: String, context: KNodeVmContext?, filename: String): Any? {
            if (context != null) {
                val cur = (context.get("count") as? Int) ?: 0
                val next = cur + 1
                context.set("count", next)
                context.set("lastFile", filename)
                return "$code:$next"
            }
            return "this:$filename:$code"
        }
    }

    @AfterTest
    fun tearDown() {
        KNodeVm.clearEngine()
    }

    @Test
    fun contextIsolatesBindingsSupportsSnapshotKeysAndRemove() {
        val backing = mutableMapOf<String, Any?>("a" to 1, "b" to "two")
        val ctx = Context(backing)
        backing["c"] = 3 // mutating original map must not affect isolated Context
        assertNull(ctx.get("c"))
        assertEquals(setOf("a", "b"), ctx.keys())

        ctx.set("d", true)
        assertEquals(true, ctx.get("d"))
        assertEquals("two", ctx.remove("b"))
        assertNull(ctx.get("b"))

        val snap = ctx.snapshot()
        assertEquals(mapOf<String, Any?>("a" to 1, "d" to true), snap)
    }

    @Test
    fun vmOperationsFailFastWithoutEngineAndDelegateWhenRegistered() {
        val standaloneCtx = KNodeVm.createContext(mapOf("count" to 5))
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeVm.runInContext("op", standaloneCtx) }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeVm.runInNewContext("op") }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeVm.runInThisContext("op") }
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeVm.compileScript("op") }

        val engine = StubFreeEngine()
        KNodeVm.registerEngine(engine)
        assertSame(engine, KNodeVm.currentEngine())

        val ctx = KNodeVm.createContext(mapOf("count" to 10))
        assertEquals("inc:11", KNodeVm.runInContext("inc", ctx, KNodeVmScriptOptions(filename = "a.js")))
        assertEquals("a.js", ctx.get("lastFile"))
        assertEquals("this:evalmachine.<anonymous>:expr", KNodeVm.runInThisContext("expr"))
        assertEquals("step:1", KNodeVm.runInNewContext("step"))

        val compiled = KNodeVm.compileScript("comp", KNodeVmScriptOptions(filename = "comp.js"))
        assertEquals("comp:12", compiled.runInContext(ctx))
        assertEquals("this:evalmachine.<anonymous>:comp", compiled.runInThisContext())

        val script = Script("scr", KNodeVmScriptOptions(filename = "scr.js"))
        assertEquals("scr:1", script.runInNewContext())

        KNodeVm.clearEngine()
        assertNull(KNodeVm.currentEngine())
        assertFailsWith<KNodeUnsupportedCapabilityException> { KNodeVm.runInThisContext("after-clear") }
    }

    @Test
    fun defaultArgumentsContextEdgeCasesAndProviderAreCovered() {
        val emptyCtx = Context()
        assertEquals(emptySet(), emptyCtx.keys())
        assertNull(emptyCtx.remove("nonexistent"))

        assertEquals(false, KNodeVm.isContext(null))
        assertEquals(false, KNodeVm.isContext("not-a-context"))

        val defaultStandalone = KNodeVm.createContext()
        assertEquals(emptyMap(), defaultStandalone.snapshot())

        val engine = StubFreeEngine()
        KNodeVm.registerEngine(engine)

        val ctx = KNodeVm.createContext()
        assertEquals("op:1", KNodeVm.runInContext("op", ctx))
        assertEquals("evalmachine.<anonymous>", ctx.get("lastFile"))
        assertEquals("this:evalmachine.<anonymous>:expr", KNodeVm.runInThisContext("expr"))
        assertEquals("new:1", KNodeVm.runInNewContext("new"))

        val defaultCompiled = KNodeVm.compileScript("c")
        assertEquals("c:2", defaultCompiled.runInContext(ctx))
        assertEquals("this:evalmachine.<anonymous>:c", defaultCompiled.runInThisContext())

        val defaultScript = Script("s")
        assertEquals("s", defaultScript.code)
        assertEquals("evalmachine.<anonymous>", defaultScript.options.filename)
        assertEquals("s:1", defaultScript.runInNewContext())
        assertEquals("s:3", defaultScript.runInContext(ctx))
        assertEquals("this:evalmachine.<anonymous>:s", defaultScript.runInThisContext())

        assertEquals(com.nexustools.knode.runtime.KNodeModuleId.VM, KNodeVmModuleProvider.moduleId)
        assertSame(KNodeVm, KNodeVmModuleProvider.create())
    }
}
