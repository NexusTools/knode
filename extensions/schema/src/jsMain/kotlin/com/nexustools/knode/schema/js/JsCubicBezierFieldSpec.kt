@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.CubicBezierFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("CubicBezierFieldSpec")
class JsCubicBezierFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: Array<Double> = arrayOf(0.25, 0.1, 0.25, 1.0),
    placeholder: String? = null,
    sectionId: String? = null,
    fullWidth: Boolean = true,
    required: Boolean = false,
    validators: Array<JsSchemaValidator> = emptyArray(),
    legacyKeys: Array<String> = emptyArray(),
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null,
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.AUTO,
    colSpan: Int? = null
) : JsSchemaFieldSpec() {
    @JsExport.Ignore
    val raw: CubicBezierFieldSpec = JsSchemaRawSlots.cubicBezierField.consume() ?: CubicBezierFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue.map { it.toFloat() },
        placeholder = placeholder,
        sectionId = sectionId,
        fullWidth = fullWidth,
        required = required,
        validators = validators.map { coerceSchemaValidator(it) },
        legacyKeys = legacyKeys.toList(),
        visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
        enabledWhen = coerceSchemaConditionOrNull(enabledWhen),
        widgetHint = coerceWidgetHint(widgetHint),
        colSpan = colSpan
    )

    @JsExport.Ignore
    override val rawFieldSpec: SchemaFieldSpec get() = raw

    override val defaultValue: Array<Double>
        get() = raw.defaultValue.map { it.toDouble() }.toTypedArray()
}
