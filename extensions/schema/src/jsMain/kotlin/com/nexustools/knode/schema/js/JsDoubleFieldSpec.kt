@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.DoubleFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("DoubleFieldSpec")
class JsDoubleFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: Double = 0.0,
    min: Double? = null,
    max: Double? = null,
    step: Double = 0.1,
    precision: Int? = null,
    unit: String? = null,
    quickChips: Array<Double> = emptyArray(),
    isFloat: Boolean = false,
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
    val raw: DoubleFieldSpec = JsSchemaRawSlots.doubleField.consume() ?: DoubleFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        min = min,
        max = max,
        step = step,
        precision = precision,
        unit = unit,
        quickChips = quickChips.toList(),
        isFloat = isFloat,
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

    override val defaultValue: Double get() = raw.defaultValue
    val min: Double? get() = raw.min
    val max: Double? get() = raw.max
    val step: Double get() = raw.step
    val precision: Int? get() = raw.precision
    val unit: String? get() = raw.unit
    val quickChips: Array<Double> get() = raw.quickChips.toTypedArray()
    val isFloat: Boolean get() = raw.isFloat

    fun formatNumber(value: Double): String = raw.formatNumber(value)

    fun effectiveUnit(): String? = raw.effectiveUnit()

    companion object {
        @JsStatic
        fun formatDouble(value: Double, precision: Int? = null): String =
            DoubleFieldSpec.formatDouble(value, precision)
    }
}
