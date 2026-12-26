@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.SelectFieldSpec

@JsExport
@JsName("SelectFieldSpec")
class JsSelectFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: String? = null,
    staticOptions: Array<JsSchemaOption> = emptyArray(),
    optionsProvider: ((JsSchemaEvalContext) -> Array<JsSchemaOption>)? = null,
    asyncOptionsLoader: ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)? = null,
    optionTransformer: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)? = null,
    searchable: Boolean = false,
    allowUnlistedSavedValue: Boolean = false,
    prependNullOption: JsSchemaOption? = null,
    queryFilterRefs: dynamic = null,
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
    val raw: SelectFieldSpec = JsSchemaRawSlots.selectField.consume() ?: SelectFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        staticOptions = staticOptions.map { coerceSchemaOption(it) },
        optionsProvider = wrapOptionsProvider(optionsProvider),
        asyncOptionsLoader = wrapAsyncOptionsLoader(asyncOptionsLoader),
        optionTransformer = wrapOptionTransformer(optionTransformer),
        searchable = searchable,
        allowUnlistedSavedValue = allowUnlistedSavedValue,
        prependNullOption = prependNullOption?.let { coerceSchemaOption(it) },
        queryFilterRefs = jsToKotlinFilterMap(queryFilterRefs),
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

    override val defaultValue: String? get() = raw.defaultValue
    val staticOptions: Array<JsSchemaOption> get() = raw.staticOptions.map { wrapSchemaOption(it) }.toTypedArray()
    val optionsProvider: ((JsSchemaEvalContext) -> Array<JsSchemaOption>)?
        get() = unwrapOptionsProvider(raw.optionsProvider)
    val asyncOptionsLoader: ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)?
        get() = unwrapAsyncOptionsLoader(raw.asyncOptionsLoader)
    val optionTransformer: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)?
        get() = unwrapOptionTransformer(raw.optionTransformer)
    val searchable: Boolean get() = raw.searchable
    val allowUnlistedSavedValue: Boolean get() = raw.allowUnlistedSavedValue
    val prependNullOption: JsSchemaOption? get() = raw.prependNullOption?.let { wrapSchemaOption(it) }
    val queryFilterRefs: dynamic get() = filterMapToJs(raw.queryFilterRefs)
}
