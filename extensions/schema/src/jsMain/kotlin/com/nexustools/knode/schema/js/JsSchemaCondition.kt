@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaCondition
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaCondition")
abstract class JsSchemaCondition @JsExport.Ignore internal constructor() {
    @JsExport.Ignore
    abstract val raw: SchemaCondition

    fun evaluate(context: JsSchemaEvalContext): Boolean = raw.evaluate(coerceEvalContext(context))

    fun referencedPaths(): Array<String> = raw.referencedPaths().toTypedArray()

    @JsExport.Ignore
    private class Impl(
        @JsExport.Ignore
        override val raw: SchemaCondition
    ) : JsSchemaCondition()

    companion object {
        @JsExport.Ignore
        internal fun wrap(raw: SchemaCondition): JsSchemaCondition = Impl(raw)

        @JsStatic
        @JsName("eq")
        fun eq(fieldPath: String, value: dynamic): JsSchemaCondition =
            Impl(SchemaCondition.Equals(fieldPath = fieldPath, value = jsToKotlinAny(value)))

        @JsStatic
        fun notEquals(fieldPath: String, value: dynamic): JsSchemaCondition =
            Impl(SchemaCondition.NotEquals(fieldPath = fieldPath, value = jsToKotlinAny(value)))

        @JsStatic
        fun inValues(fieldPath: String, values: Array<dynamic>): JsSchemaCondition =
            Impl(SchemaCondition.In(fieldPath = fieldPath, values = values.map { jsToKotlinAny(it) }))

        @JsStatic
        fun isTrue(fieldPath: String): JsSchemaCondition =
            Impl(SchemaCondition.IsTrue(fieldPath))

        @JsStatic
        fun isFalse(fieldPath: String): JsSchemaCondition =
            Impl(SchemaCondition.IsFalse(fieldPath))

        @JsStatic
        fun greaterThan(
            fieldPath: String,
            threshold: Double,
            inclusive: Boolean = false
        ): JsSchemaCondition = Impl(
            SchemaCondition.GreaterThan(fieldPath = fieldPath, threshold = threshold, inclusive = inclusive)
        )

        @JsStatic
        fun lessThan(
            fieldPath: String,
            threshold: Double,
            inclusive: Boolean = false
        ): JsSchemaCondition = Impl(
            SchemaCondition.LessThan(fieldPath = fieldPath, threshold = threshold, inclusive = inclusive)
        )

        @JsStatic
        fun isNotBlank(fieldPath: String): JsSchemaCondition =
            Impl(SchemaCondition.IsNotBlank(fieldPath))

        @JsStatic
        fun and(conditions: Array<JsSchemaCondition>): JsSchemaCondition =
            Impl(SchemaCondition.And(conditions.map { coerceSchemaCondition(it) }))

        @JsStatic
        fun or(conditions: Array<JsSchemaCondition>): JsSchemaCondition =
            Impl(SchemaCondition.Or(conditions.map { coerceSchemaCondition(it) }))

        @JsStatic
        fun not(condition: JsSchemaCondition): JsSchemaCondition =
            Impl(SchemaCondition.Not(coerceSchemaCondition(condition)))

        @JsStatic
        fun isTruthy(value: dynamic): Boolean = SchemaCondition.isTruthy(jsToKotlinAny(value))

        @JsStatic
        fun valuesMatch(actual: dynamic, expected: dynamic): Boolean =
            SchemaCondition.valuesMatch(jsToKotlinAny(actual), jsToKotlinAny(expected))
    }
}
