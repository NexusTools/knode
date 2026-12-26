@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.BooleanFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("BooleanFieldSpec")
class JsBooleanFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: Boolean = false,
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.SWITCH,
    falseLabel: String = "No",
    trueLabel: String = "Yes",
    wireZeroOneStrings: Boolean = (widgetHint == JsSchemaWidgetHint.SELECT_ZERO_ONE),
    placeholder: String? = null,
    sectionId: String? = null,
    fullWidth: Boolean = false,
    required: Boolean = false,
    validators: Array<JsSchemaValidator> = emptyArray(),
    legacyKeys: Array<String> = emptyArray(),
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null,
    colSpan: Int? = null
) : JsSchemaFieldSpec() {
    @JsExport.Ignore
    val raw: BooleanFieldSpec = JsSchemaRawSlots.booleanField.consume() ?: BooleanFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        widgetHint = coerceWidgetHint(widgetHint),
        falseLabel = falseLabel,
        trueLabel = trueLabel,
        wireZeroOneStrings = wireZeroOneStrings,
        placeholder = placeholder,
        sectionId = sectionId,
        fullWidth = fullWidth,
        required = required,
        validators = validators.map { coerceSchemaValidator(it) },
        legacyKeys = legacyKeys.toList(),
        visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
        enabledWhen = coerceSchemaConditionOrNull(enabledWhen),
        colSpan = colSpan
    )

    @JsExport.Ignore
    override val rawFieldSpec: SchemaFieldSpec get() = raw

    override val defaultValue: Boolean get() = raw.defaultValue
    val falseLabel: String get() = raw.falseLabel
    val trueLabel: String get() = raw.trueLabel
    val wireZeroOneStrings: Boolean get() = raw.wireZeroOneStrings
}
