@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaValidator
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaValidator")
abstract class JsSchemaValidator @JsExport.Ignore internal constructor() {
    @JsExport.Ignore
    abstract val raw: SchemaValidator

    fun validate(value: dynamic, context: JsSchemaEvalContext, fieldLabel: String): String? =
        raw.validate(jsToKotlinAny(value), coerceEvalContext(context), fieldLabel)

    @JsExport.Ignore
    private class Impl(
        @JsExport.Ignore
        override val raw: SchemaValidator
    ) : JsSchemaValidator()

    companion object {
        @JsExport.Ignore
        internal fun wrap(raw: SchemaValidator): JsSchemaValidator = Impl(raw)

        @JsStatic
        fun required(message: String? = null): JsSchemaValidator =
            Impl(SchemaValidator.Required(message))

        @JsStatic
        fun numericRange(
            min: Double? = null,
            max: Double? = null,
            message: String? = null
        ): JsSchemaValidator = Impl(SchemaValidator.NumericRange(min = min, max = max, message = message))

        @JsStatic
        fun maxLength(maxLength: Int, message: String? = null): JsSchemaValidator =
            Impl(SchemaValidator.MaxLength(maxLength = maxLength, message = message))

        @JsStatic
        fun minLength(minLength: Int, message: String? = null): JsSchemaValidator =
            Impl(SchemaValidator.MinLength(minLength = minLength, message = message))

        @JsStatic
        fun regexMatch(pattern: String, message: String? = null): JsSchemaValidator =
            Impl(SchemaValidator.RegexMatch(pattern = pattern, message = message))

        @JsStatic
        fun custom(
            message: String = "Invalid value",
            predicate: (dynamic, JsSchemaEvalContext) -> Boolean
        ): JsSchemaValidator = Impl(
            SchemaValidator.Custom(message = message) { value, ctx ->
                predicate(kotlinToJs(value), wrapEvalContext(ctx))
            }
        )
    }
}
