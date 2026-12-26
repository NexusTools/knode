@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.StringFieldSpec

@JsExport
@JsName("StringFieldSpec")
class JsStringFieldSpec(
    key: String,
    label: String = "",
    description: String? = null,
    defaultValue: String = "",
    placeholder: String? = null,
    maxLength: Int? = null,
    multiline: Boolean = false,
    rows: Int = 4,
    secret: Boolean = false,
    suggestions: Array<String> = emptyArray(),
    suggestionsProvider: ((JsSchemaEvalContext) -> Array<String>)? = null,
    fileFilters: Array<JsSchemaFileFilter> = emptyArray(),
    widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.AUTO,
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
    val raw: StringFieldSpec = JsSchemaRawSlots.stringField.consume() ?: StringFieldSpec(
        key = key,
        label = label,
        description = description,
        defaultValue = defaultValue,
        placeholder = placeholder,
        maxLength = maxLength,
        multiline = multiline,
        rows = rows,
        secret = secret,
        suggestions = suggestions.toList(),
        suggestionsProvider = suggestionsProvider?.let { fn ->
            { ctx -> fn(wrapEvalContext(ctx)).toList() }
        },
        fileFilters = fileFilters.map { coerceSchemaFileFilter(it) },
        widgetHint = coerceWidgetHint(widgetHint),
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

    override val defaultValue: String get() = raw.defaultValue
    val maxLength: Int? get() = raw.maxLength
    val multiline: Boolean get() = raw.multiline
    val rows: Int get() = raw.rows
    val secret: Boolean get() = raw.secret
    val suggestions: Array<String> get() = raw.suggestions.toTypedArray()
    val suggestionsProvider: ((JsSchemaEvalContext) -> Array<String>)?
        get() = raw.suggestionsProvider?.let { fn ->
            { jsCtx -> fn(coerceEvalContext(jsCtx)).toTypedArray() }
        }
    val fileFilters: Array<JsSchemaFileFilter>
        get() = raw.fileFilters.map { wrapSchemaFileFilter(it) }.toTypedArray()
}
