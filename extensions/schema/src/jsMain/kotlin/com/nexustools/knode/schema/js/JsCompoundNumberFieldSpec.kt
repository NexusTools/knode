@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.CompoundNumberFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("CompoundNumberFieldSpec")
class JsCompoundNumberFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    unitLabels: Array<String> = arrayOf("value"),
    radices: Array<Double> = emptyArray(),
    radixStep: Double = 10.0,
    tupleMode: Boolean = false,
    defaultValue: dynamic = undefined,
    min: Double? = null,
    max: Double? = null,
    precision: Int? = null,
    slotSteps: Array<Double> = emptyArray(),
    placeholder: String? = null,
    sectionId: String? = null,
    fullWidth: Boolean = false,
    required: Boolean = false,
    validators: Array<JsSchemaValidator> = emptyArray(),
    legacyKeys: Array<String> = emptyArray(),
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null,
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.AUTO,
    colSpan: Int? = null
) : JsSchemaFieldSpec() {
    @JsExport.Ignore
    val raw: CompoundNumberFieldSpec = JsSchemaRawSlots.compoundNumberField.consume() ?: CompoundNumberFieldSpec(
        key = key,
        label = label,
        description = description,
        unitLabels = unitLabels.toList(),
        radices = radices.toList(),
        radixStep = radixStep,
        tupleMode = tupleMode,
        defaultValue = if (jsTypeOf(defaultValue) == "undefined") {
            if (tupleMode) List(unitLabels.size) { 0.0 } else 0.0
        } else {
            jsToKotlinAny(defaultValue)
        },
        min = min,
        max = max,
        precision = precision,
        slotSteps = slotSteps.toList(),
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

    val unitLabels: Array<String> get() = raw.unitLabels.toTypedArray()
    val radices: Array<Double> get() = raw.radices.toTypedArray()
    val radixStep: Double get() = raw.radixStep
    val tupleMode: Boolean get() = raw.tupleMode
    val min: Double? get() = raw.min
    val max: Double? get() = raw.max
    val precision: Int? get() = raw.precision
    val slotSteps: Array<Double> get() = raw.slotSteps.toTypedArray()

    fun effectiveDivisors(): Array<Double> = raw.effectiveDivisors().toTypedArray()

    fun decompose(total: Double): Array<Double> = raw.decompose(total).toTypedArray()

    fun compose(slots: Array<Double>): Double = raw.compose(slots.toList())
}
