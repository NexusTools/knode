package com.nexustools.knode.modules.vm

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeVmContext
import com.nexustools.knode.api.KNodeVmScript
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeVmScriptOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeVmTest {
    private class TestVmEngine : KNodeVmEngine {
        override fun createContext(sandbox: Map<String, Any?>): KNodeVmContext = Context(sandbox)

        override fun compileScript(code: String, options: KNodeVmScriptOptions): KNodeVmScript =
            object : KNodeVmScript {
                private val compileFilename = options.filename
                override fun runInContext(context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
                    evaluate(code, context, compileFilename)

                override fun runInThisContext(options: KNodeVmScriptOptions): Any? =
                    evaluate(code, null, compileFilename)
            }

        override fun runInContext(code: String, context: KNodeVmContext, options: KNodeVmScriptOptions): Any? =
            evaluate(code, context, options.filename)

        override fun runInThisContext(code: String, options: KNodeVmScriptOptions): Any? =
            evaluate(code, null, options.filename)

        private fun evaluate(code: String, context: KNodeVmContext?, filename: String): Any? {
            if (code == "x + 1" && context != null) {
                val next = ((context.get("x") as? Int) ?: 0) + 1
                context.set("result", next)
                return next
            }
            return "$filename:$code"
        }
    }

    @AfterTest
    fun tearDown() {
        KNodeVm.clearEngine()
        KNodeModuleRegistry.clear()
    }

    @Test
    fun missingEngineFailsFastAndRegisteredEngineExecutesScripts() {
        val ctx = KNodeVm.createContext(mapOf("x" to 10))
        assertTrue(KNodeVm.isContext(ctx))
        assertFalse(KNodeVm.isContext(mapOf("x" to 10)))

        assertFailsWith<KNodeUnsupportedCapabilityException> {
            KNodeVm.runInThisContext("1 + 1")
        }
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            Script("x + 1")
        }

        KNodeVm.registerEngine(TestVmEngine())
        val script = Script("x + 1", KNodeVmScriptOptions(filename = "calc.js"))
        assertEquals(11, script.runInContext(ctx))
        assertEquals(11, ctx.get("result"))
        assertEquals(42, script.runInNewContext(mapOf("x" to 41)))
        assertEquals("calc.js:x + 1", script.runInThisContext())
        assertEquals(6, KNodeVm.runInNewContext("x + 1", mapOf("x" to 5)))

        KNodeModuleRegistry.registerProvider(KNodeVmModuleProvider)
        assertSame(KNodeVm, KNode.vm)
        assertSame(KNodeVm, KNode.require(KNodeModuleId.VM.specifier))
    }
}
