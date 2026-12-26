@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("ObjectListFieldSpec")
class JsObjectListFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    itemSchema: JsObjectSchema? = null,
    defaultValue: Array<dynamic> = emptyArray(),
    addButtonText: String = "Add Item",
    allowReordering: Boolean = true,
    allowDeletion: Boolean = true,
    maxItems: Int? = null,
    serializeAsJsonString: Boolean = false,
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
    val raw: ObjectListFieldSpec = JsSchemaRawSlots.objectListField.consume() ?: ObjectListFieldSpec(
        key = key,
        label = label,
        description = description,
        itemSchema = if (itemSchema != null) coerceObjectSchema(itemSchema) else ObjectSchema(id = "${key}_item"),
        defaultValue = defaultValue.map { jsToKotlinMap(it) },
        addButtonText = addButtonText,
        allowReordering = allowReordering,
        allowDeletion = allowDeletion,
        maxItems = maxItems,
        serializeAsJsonString = serializeAsJsonString,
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

    val itemSchema: JsObjectSchema get() = wrapObjectSchema(raw.itemSchema)
    override val defaultValue: Array<dynamic>
        get() = raw.defaultValue.map { kotlinMapToJs(it) }.toTypedArray()
    val addButtonText: String get() = raw.addButtonText
    val allowReordering: Boolean get() = raw.allowReordering
    val allowDeletion: Boolean get() = raw.allowDeletion
    val maxItems: Int? get() = raw.maxItems
    val serializeAsJsonString: Boolean get() = raw.serializeAsJsonString
}
