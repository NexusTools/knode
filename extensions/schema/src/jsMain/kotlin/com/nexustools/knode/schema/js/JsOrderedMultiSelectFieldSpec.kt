@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.OrderedMultiSelectFieldSpec
import com.nexustools.knode.schema.SchemaFieldSpec

@JsExport
@JsName("OrderedMultiSelectFieldSpec")
class JsOrderedMultiSelectFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: Array<String> = emptyArray(),
    staticOptions: Array<JsSchemaOption> = emptyArray(),
    optionsProvider: ((JsSchemaEvalContext) -> Array<JsSchemaOption>)? = null,
    asyncOptionsLoader: ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)? = null,
    optionTransformer: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)? = null,
    searchable: Boolean = false,
    allowDuplicates: Boolean = false,
    allowDeletion: Boolean = true,
    maxItems: Int? = null,
    serializeAsJsonString: Boolean = false,
    queryFilterRefs: dynamic = null,
    itemSeparatorProvider: ((oneBasedIndex: Int) -> String?)? = null,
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
    val raw: OrderedMultiSelectFieldSpec = JsSchemaRawSlots.orderedMultiSelectField.consume() ?: OrderedMultiSelectFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue.toList(),
        staticOptions = staticOptions.map { coerceSchemaOption(it) },
        optionsProvider = wrapOptionsProvider(optionsProvider),
        asyncOptionsLoader = wrapAsyncOptionsLoader(asyncOptionsLoader),
        optionTransformer = wrapOptionTransformer(optionTransformer),
        searchable = searchable,
        allowDuplicates = allowDuplicates,
        allowDeletion = allowDeletion,
        maxItems = maxItems,
        serializeAsJsonString = serializeAsJsonString,
        queryFilterRefs = jsToKotlinFilterMap(queryFilterRefs),
        itemSeparatorProvider = itemSeparatorProvider,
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

    override val defaultValue: Array<String> get() = raw.defaultValue.toTypedArray()
    val staticOptions: Array<JsSchemaOption> get() = raw.staticOptions.map { wrapSchemaOption(it) }.toTypedArray()
    val optionsProvider: ((JsSchemaEvalContext) -> Array<JsSchemaOption>)?
        get() = unwrapOptionsProvider(raw.optionsProvider)
    val asyncOptionsLoader: ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)?
        get() = unwrapAsyncOptionsLoader(raw.asyncOptionsLoader)
    val optionTransformer: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)?
        get() = unwrapOptionTransformer(raw.optionTransformer)
    val searchable: Boolean get() = raw.searchable
    val allowDuplicates: Boolean get() = raw.allowDuplicates
    val allowDeletion: Boolean get() = raw.allowDeletion
    val maxItems: Int? get() = raw.maxItems
    val serializeAsJsonString: Boolean get() = raw.serializeAsJsonString
    val queryFilterRefs: dynamic get() = filterMapToJs(raw.queryFilterRefs)
    val itemSeparatorProvider: ((oneBasedIndex: Int) -> String?)? get() = raw.itemSeparatorProvider
    val addButtonText: String get() = raw.addButtonText
}
