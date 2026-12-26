@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.CustomFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("CustomFieldSpec")
class JsCustomFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    rendererId: String = "",
    defaultValue: dynamic = null,
    config: dynamic = null,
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
    val raw: CustomFieldSpec = JsSchemaRawSlots.customField.consume() ?: CustomFieldSpec(
        key = key,
        label = label,
        description = description,
        rendererId = rendererId,
        defaultValue = jsToKotlinAny(defaultValue),
        config = jsToKotlinMap(config),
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

    val rendererId: String get() = raw.rendererId
    val config: dynamic get() = kotlinMapToJs(raw.config)
}
