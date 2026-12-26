@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaOptionResolver
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaOptionResolver")
class JsSchemaOptionResolver private constructor() {
    companion object {
        @JsStatic
        fun resolveQueryFilters(
            queryFilterRefs: dynamic,
            dynamicOverride: dynamic,
            context: JsSchemaEvalContext
        ): dynamic {
            val resolved = SchemaOptionResolver.resolveQueryFilters(
                queryFilterRefs = jsToKotlinFilterMap(queryFilterRefs),
                dynamicOverride = jsToKotlinStringMap(dynamicOverride),
                context = coerceEvalContext(context)
            ) ?: return null
            return kotlinMapToJs(resolved)
        }

        @JsStatic
        fun transformAndPrepend(
            rawOptions: Array<JsSchemaOption>,
            prependNullOption: JsSchemaOption?,
            transformer: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)?,
            context: JsSchemaEvalContext
        ): Array<JsSchemaOption> = SchemaOptionResolver.transformAndPrepend(
            rawOptions = rawOptions.map { coerceSchemaOption(it) },
            prependNullOption = prependNullOption?.let { coerceSchemaOption(it) },
            transformer = wrapOptionTransformer(transformer),
            context = coerceEvalContext(context)
        ).map { wrapSchemaOption(it) }.toTypedArray()

        @JsStatic
        fun coerceOptionsList(constraintValue: dynamic): Array<JsSchemaOption>? =
            SchemaOptionResolver.coerceOptionsList(jsToKotlinAny(constraintValue))
                ?.map { wrapSchemaOption(it) }
                ?.toTypedArray()

        @JsStatic
        fun coerceFilterMap(constraintValue: dynamic): dynamic =
            SchemaOptionResolver.coerceFilterMap(jsToKotlinAny(constraintValue))
                ?.let { kotlinMapToJs(it) }
    }
}
