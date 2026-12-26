@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.PolymorphicRowListFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("PolymorphicRowListFieldSpec")
class JsPolymorphicRowListFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    variants: Array<JsSchemaRowVariantSpec> = emptyArray(),
    defaultValue: Array<Array<String?>> = emptyArray(),
    serializeAsJsonString: Boolean = false,
    includeVariantIdInRow: Boolean = (variants.size > 1),
    allowReordering: Boolean = false,
    allowDeletion: Boolean = true,
    maxRows: Int? = null,
    addButtonText: String = "Add",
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
    val raw: PolymorphicRowListFieldSpec = JsSchemaRawSlots.polymorphicRowListField.consume() ?: PolymorphicRowListFieldSpec(
        key = key,
        label = label,
        description = description,
        variants = variants.map { it.raw },
        defaultValue = defaultValue.map { it.toList() },
        serializeAsJsonString = serializeAsJsonString,
        includeVariantIdInRow = includeVariantIdInRow,
        allowReordering = allowReordering,
        allowDeletion = allowDeletion,
        maxRows = maxRows,
        addButtonText = addButtonText,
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

    val variants: Array<JsSchemaRowVariantSpec>
        get() = raw.variants.map { wrapSchemaRowVariantSpec(it) }.toTypedArray()
    override val defaultValue: Array<Array<String?>>
        get() = raw.defaultValue.map { it.toTypedArray() }.toTypedArray()
    val serializeAsJsonString: Boolean get() = raw.serializeAsJsonString
    val includeVariantIdInRow: Boolean get() = raw.includeVariantIdInRow
    val allowReordering: Boolean get() = raw.allowReordering
    val allowDeletion: Boolean get() = raw.allowDeletion
    val maxRows: Int? get() = raw.maxRows
    val addButtonText: String get() = raw.addButtonText
}
