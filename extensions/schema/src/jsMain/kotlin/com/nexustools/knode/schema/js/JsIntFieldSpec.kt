@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.IntFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("IntFieldSpec")
class JsIntFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: Int = 0,
    min: Int? = null,
    max: Int? = null,
    step: Int = 1,
    unit: String? = null,
    quickChips: Array<Int> = emptyArray(),
    isLong: Boolean = false,
    defaultLongValue: Double = defaultValue.toDouble(),
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.AUTO,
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
    val raw: IntFieldSpec = JsSchemaRawSlots.intField.consume() ?: IntFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        min = min,
        max = max,
        step = step,
        unit = unit,
        quickChips = quickChips.toList(),
        isLong = isLong,
        defaultLongValue = defaultLongValue.toLong(),
        widgetHint = coerceWidgetHint(widgetHint),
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

    override val defaultValue: Int get() = raw.defaultValue
    val min: Int? get() = raw.min
    val max: Int? get() = raw.max
    val step: Int get() = raw.step
    val unit: String? get() = raw.unit
    val quickChips: Array<Int> get() = raw.quickChips.toTypedArray()
    val isLong: Boolean get() = raw.isLong
    val defaultLongValue: Double get() = raw.defaultLongValue.toDouble()
}
