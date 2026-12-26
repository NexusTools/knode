@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaAsyncResult
import com.nexustools.knode.schema.SchemaEvalContext
import com.nexustools.knode.schema.SchemaNode
import com.nexustools.knode.schema.dsl.SchemaBuilderNodeScope

@JsExport
@JsName("SchemaBuilderNodeScope")
open class JsSchemaBuilderNodeScope {
    @JsExport.Ignore
    internal open val rawScope: SchemaBuilderNodeScope = SchemaBuilderNodeScope()

    fun booleanField(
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
    ) {
        rawScope.booleanField(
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
    }

    fun intField(
        key: String,
        label: String = "",
        description: String? = null,
        defaultValue: Int = 0,
        min: Int? = null,
        max: Int? = null,
        step: Int = 1,
        unit: String? = null,
        quickChips: Array<Int> = emptyArray(),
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
    ) {
        rawScope.intField(
            key = key,
            label = label,
            description = description,
            defaultValue = defaultValue,
            min = min,
            max = max,
            step = step,
            unit = unit,
            quickChips = quickChips.toList(),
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
    }

    fun longField(
        key: String,
        label: String = "",
        description: String? = null,
        defaultValue: Double = 0.0,
        min: Int? = null,
        max: Int? = null,
        step: Int = 1,
        unit: String? = null,
        quickChips: Array<Int> = emptyArray(),
        widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.NUMBER_FIELD,
        placeholder: String? = null,
        sectionId: String? = null,
        fullWidth: Boolean = false,
        required: Boolean = false,
        validators: Array<JsSchemaValidator> = emptyArray(),
        legacyKeys: Array<String> = emptyArray(),
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null,
        colSpan: Int? = null
    ) {
        rawScope.longField(
            key = key,
            label = label,
            description = description,
            defaultValue = defaultValue.toLong(),
            min = min,
            max = max,
            step = step,
            unit = unit,
            quickChips = quickChips.toList(),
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
    }

    fun doubleField(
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
    ) {
        rawScope.doubleField(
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
    }

    fun floatField(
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
    ) {
        rawScope.floatField(
            key = key,
            label = label,
            description = description,
            defaultValue = defaultValue.toFloat(),
            min = min?.toFloat(),
            max = max?.toFloat(),
            step = step,
            precision = precision,
            unit = unit,
            quickChips = quickChips.map { it.toFloat() },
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
    }

    fun compoundNumberField(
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
    ) {
        rawScope.compoundNumberField(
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
    }

    fun stringField(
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
    ) {
        rawScope.stringField(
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
    }

    fun colorField(
        key: String,
        label: String = "",
        description: String? = null,
        defaultValue: String = "#000000",
        allowAlpha: Boolean = true,
        quickChips: Array<String> = emptyArray(),
        returnExternalColorValue: Boolean = false,
        placeholder: String? = null,
        sectionId: String? = null,
        fullWidth: Boolean = false,
        required: Boolean = false,
        validators: Array<JsSchemaValidator> = emptyArray(),
        legacyKeys: Array<String> = emptyArray(),
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null,
        widgetHint: JsSchemaWidgetHint = JsSchemaWidgetHint.COLOR,
        colSpan: Int? = null
    ) {
        rawScope.colorField(
            key = key,
            label = label,
            description = description,
            defaultValue = defaultValue,
            allowAlpha = allowAlpha,
            quickChips = quickChips.toList(),
            returnExternalColorValue = returnExternalColorValue,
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
    }

    fun selectField(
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
    ) {
        rawScope.selectField(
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
    }

    fun orderedMultiSelectField(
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
    ) {
        rawScope.orderedMultiSelectField(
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
    }

    fun polymorphicRowListField(
        key: String,
        label: String = "",
        description: String? = null,
        variants: Array<JsSchemaRowVariantSpec> = emptyArray(),
        defaultValue: Array<Array<String?>> = emptyArray(),
        serializeAsJsonString: Boolean = false,
        includeVariantIdInRow: Boolean? = null,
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
        colSpan: Int? = null,
        variantsBlock: ((JsSchemaRowVariantsScope) -> Unit)? = null
    ) {
        val blockVariants = if (variantsBlock != null) {
            JsSchemaRowVariantsScope().apply(variantsBlock).buildVariants().map { it.raw }
        } else {
            emptyList()
        }
        rawScope.polymorphicRowListField(
            key = key,
            label = label,
            description = description,
            variants = variants.map { it.raw } + blockVariants,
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
    }

    fun cubicBezierField(
        key: String,
        label: String = "",
        description: String? = null,
        defaultValue: Array<Double> = arrayOf(0.25, 0.1, 0.25, 1.0),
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
    ) {
        rawScope.cubicBezierField(
            key = key,
            label = label,
            description = description,
            defaultValue = defaultValue.map { it.toFloat() },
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
    }

    fun objectListField(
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
        colSpan: Int? = null,
        itemSchemaBlock: ((JsObjectSchemaBuilder) -> Unit)? = null
    ) {
        val resolvedItemSchema = when {
            itemSchema != null -> coerceObjectSchema(itemSchema)
            itemSchemaBlock != null -> JsObjectSchemaBuilder(id = "${key}_item").apply(itemSchemaBlock).build().raw
            else -> error("objectListField '$key' requires either itemSchema or itemSchemaBlock.")
        }
        rawScope.objectListField(
            key = key,
            label = label,
            description = description,
            itemSchema = resolvedItemSchema,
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
    }

    fun customField(
        key: String,
        label: String = "",
        rendererId: String = "",
        description: String? = null,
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
    ) {
        rawScope.customField(
            key = key,
            label = label,
            rendererId = rendererId,
            description = description,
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
    }

    fun group(
        key: String,
        label: String = "",
        description: String? = null,
        bordered: Boolean = true,
        collapsible: Boolean = false,
        defaultExpanded: Boolean = true,
        sectionId: String? = null,
        fullWidth: Boolean = true,
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null,
        block: ((JsSchemaBuilderNodeScope) -> Unit)? = null
    ) {
        rawScope.group(
            key = key,
            label = label,
            description = description,
            bordered = bordered,
            collapsible = collapsible,
            defaultExpanded = defaultExpanded,
            sectionId = sectionId,
            fullWidth = fullWidth,
            visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
            enabledWhen = enabledWhen?.raw
        ) {
            if (block != null) {
                val jsChild = JsSchemaBuilderNodeScope()
                block(jsChild)
                appendNodes(jsChild.rawScope.buildNodes())
            }
        }
    }

    fun asyncGroup(
        key: String,
        label: String = "",
        description: String? = null,
        bordered: Boolean = true,
        collapsible: Boolean = false,
        defaultExpanded: Boolean = true,
        loadingText: String = "Loading...",
        sectionId: String? = null,
        fullWidth: Boolean = true,
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null,
        loader: () -> JsSchemaAsyncResult = { JsSchemaAsyncResult.resolved(emptyArray<JsSchemaNode>()) }
    ) {
        rawScope.asyncGroup(
            key = key,
            label = label,
            description = description,
            bordered = bordered,
            collapsible = collapsible,
            defaultExpanded = defaultExpanded,
            loadingText = loadingText,
            sectionId = sectionId,
            fullWidth = fullWidth,
            visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
            enabledWhen = coerceSchemaConditionOrNull(enabledWhen),
            loader = {
                coerceAsyncResult(loader()).map { resolved -> coerceSchemaNodesFromAny(resolved) }
            }
        )
    }

    fun indexedGroup(
        key: String,
        label: String = "",
        description: String? = null,
        count: Int = 20,
        indexLabelPrefix: String = "Level",
        serializeAsJsonString: Boolean = false,
        bordered: Boolean = true,
        sectionId: String? = null,
        fullWidth: Boolean = true,
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null,
        block: ((JsSchemaBuilderNodeScope) -> Unit)? = null
    ) {
        rawScope.indexedGroup(
            key = key,
            label = label,
            description = description,
            count = count,
            indexLabelPrefix = indexLabelPrefix,
            serializeAsJsonString = serializeAsJsonString,
            bordered = bordered,
            sectionId = sectionId,
            fullWidth = fullWidth,
            visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
            enabledWhen = enabledWhen?.raw
        ) {
            if (block != null) {
                val jsChild = JsSchemaBuilderNodeScope()
                block(jsChild)
                appendNodes(jsChild.rawScope.buildNodes())
            }
        }
    }

    fun separator(
        key: String,
        label: String = "",
        description: String? = null,
        showLine: Boolean = true,
        sectionId: String? = null,
        fullWidth: Boolean = true,
        visibleWhen: JsSchemaCondition? = null,
        enabledWhen: JsSchemaCondition? = null
    ) {
        rawScope.separator(
            key = key,
            label = label,
            description = description,
            showLine = showLine,
            sectionId = sectionId,
            fullWidth = fullWidth,
            visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
            enabledWhen = enabledWhen?.raw
        )
    }

    fun reactiveRule(
        targetPath: String,
        targetConstraint: JsSchemaConstraintTarget,
        sourcePaths: Array<String> = emptyArray(),
        customKey: String? = null,
        syncEvaluator: ((JsSchemaEvalContext) -> dynamic)? = null,
        asyncEvaluator: ((JsSchemaEvalContext) -> JsSchemaAsyncResult)? = null
    ) {
        rawScope.reactiveRule(
            targetPath = targetPath,
            targetConstraint = coerceConstraintTarget(targetConstraint),
            sourcePaths = sourcePaths.toList(),
            customKey = customKey,
            syncEvaluator = syncEvaluator?.let { fn ->
                val wrapped: (SchemaEvalContext) -> Any? = { ctx ->
                    jsToKotlinAny(fn(wrapEvalContext(ctx)))
                }
                wrapped
            },
            asyncEvaluator = asyncEvaluator?.let { fn ->
                val wrapped: (SchemaEvalContext) -> SchemaAsyncResult<Any?> = { ctx ->
                    coerceAsyncResult(fn(wrapEvalContext(ctx)))
                }
                wrapped
            }
        )
    }
}
