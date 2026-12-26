@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.ColorFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("ColorFieldSpec")
class JsColorFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: String = "#000000",
    allowAlpha: Boolean = true,
    quickChips: Array<String> = emptyArray(),
    returnExternalColorValue: Boolean = false,
    placeholder: String? = null,
    sectionId: String? = null,
    fullWidth: Boolean = false,
    required: Boolean = false,
    validators: Array<JsSchemaValidator> = emptyArray(),
    legacyKeys: Array<String> = emptyArray(),
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null,
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.COLOR,
    colSpan: Int? = null
) : JsSchemaFieldSpec() {
    @JsExport.Ignore
    val raw: ColorFieldSpec = JsSchemaRawSlots.colorField.consume() ?: ColorFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        allowAlpha = allowAlpha,
        quickChips = quickChips.toList(),
        returnExternalColorValue = returnExternalColorValue,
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

    override val defaultValue: String get() = raw.defaultValue
    val allowAlpha: Boolean get() = raw.allowAlpha
    val quickChips: Array<String> get() = raw.quickChips.toTypedArray()
    val returnExternalColorValue: Boolean get() = raw.returnExternalColorValue
}
