@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaValidationResult
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaValidationResult")
class JsSchemaValidationResult(
    isValid: Boolean,
    fieldErrors: dynamic = null,
    globalErrors: Array<String> = emptyArray()
) {
    @JsExport.Ignore
    val raw: SchemaValidationResult = JsSchemaRawSlots.validationResult.consume() ?: SchemaValidationResult(
        isValid = isValid,
        fieldErrors = parseFieldErrors(fieldErrors),
        globalErrors = globalErrors.toList()
    )

    val isValid: Boolean get() = raw.isValid

    val fieldErrors: dynamic
        get() {
            val obj = js("{}")
            for ((k, list) in raw.fieldErrors) {
                obj[k] = list.toTypedArray()
            }
            return obj
        }

    val globalErrors: Array<String> get() = raw.globalErrors.toTypedArray()

    val allErrors: Array<String> get() = raw.allErrors.toTypedArray()

    companion object {
        @JsStatic
        val VALID: JsSchemaValidationResult = wrapSchemaValidationResult(SchemaValidationResult.VALID)
    }
}

private fun parseFieldErrors(fieldErrors: dynamic): Map<String, List<String>> {
    val map = jsToKotlinMap(fieldErrors)
    if (map.isEmpty()) return emptyMap()
    val out = LinkedHashMap<String, List<String>>(map.size)
    for ((k, v) in map) {
        val msgs = when (v) {
            is List<*> -> (v as List<*>).mapNotNull { it?.toString() }
            is Array<*> -> (v as Array<*>).mapNotNull { it?.toString() }
            null -> emptyList()
            else -> listOf(v.toString())
        }
        out[k] = msgs
    }
    return out
}
