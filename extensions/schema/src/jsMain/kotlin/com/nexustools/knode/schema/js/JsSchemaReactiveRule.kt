@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaAsyncResult
import com.nexustools.knode.schema.SchemaEvalContext
import com.nexustools.knode.schema.SchemaReactiveRule

@JsExport
@JsName("SchemaReactiveRule")
class JsSchemaReactiveRule(
    targetPath: String,
    targetConstraint: JsSchemaConstraintTarget = JsSchemaConstraintTarget.CUSTOM,
    sourcePaths: Array<String> = emptyArray(),
    syncEvaluator: ((JsSchemaEvalContext) -> dynamic)? = null,
    asyncEvaluator: ((JsSchemaEvalContext) -> JsSchemaAsyncResult)? = null,
    customKey: String? = null
) {
    @JsExport.Ignore
    val raw: SchemaReactiveRule = JsSchemaRawSlots.reactiveRule.consume() ?: SchemaReactiveRule(
        targetPath = targetPath,
        targetConstraint = coerceConstraintTarget(targetConstraint),
        sourcePaths = sourcePaths.toList(),
        syncEvaluator = syncEvaluator?.let { fn ->
            val wrapped: (SchemaEvalContext) -> Any? = { ctx ->
                jsToKotlinAny(fn(wrapEvalContext(ctx)))
            }
            wrapped
        },
        asyncEvaluator = asyncEvaluator?.let { fn ->
            val wrapped: (SchemaEvalContext) -> SchemaAsyncResult<Any?> = { ctx ->
                coerceAsyncResult(fn(wrapEvalContext(ctx)))
            }
            wrapped
        },
        customKey = customKey
    )

    val targetPath: String get() = raw.targetPath
    val targetConstraint: JsSchemaConstraintTarget get() = JsSchemaConstraintTarget.fromCommon(raw.targetConstraint)
    val sourcePaths: Array<String> get() = raw.sourcePaths.toTypedArray()
    val customKey: String? get() = raw.customKey
    val hasSyncEvaluator: Boolean get() = raw.syncEvaluator != null
    val hasAsyncEvaluator: Boolean get() = raw.asyncEvaluator != null

    fun evaluateSync(context: JsSchemaEvalContext): dynamic {
        val evaluator = raw.syncEvaluator ?: return null
        return kotlinToJs(evaluator(coerceEvalContext(context)))
    }

    fun evaluateAsync(context: JsSchemaEvalContext): JsSchemaAsyncResult? {
        val evaluator = raw.asyncEvaluator ?: return null
        return JsSchemaAsyncResult(evaluator(coerceEvalContext(context)))
    }
}
