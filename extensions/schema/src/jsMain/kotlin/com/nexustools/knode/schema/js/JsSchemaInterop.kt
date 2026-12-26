@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import com.nexustools.knode.schema.BooleanFieldSpec
import com.nexustools.knode.schema.ColorFieldSpec
import com.nexustools.knode.schema.CompoundNumberFieldSpec
import com.nexustools.knode.schema.CubicBezierFieldSpec
import com.nexustools.knode.schema.CustomFieldSpec
import com.nexustools.knode.schema.DoubleFieldSpec
import com.nexustools.knode.schema.IntFieldSpec
import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.OrderedMultiSelectFieldSpec
import com.nexustools.knode.schema.PolymorphicRowListFieldSpec
import com.nexustools.knode.schema.SchemaAsyncGroupSpec
import com.nexustools.knode.schema.SchemaAsyncResult
import com.nexustools.knode.schema.SchemaBinaryCodec
import com.nexustools.knode.schema.SchemaCondition
import com.nexustools.knode.schema.SchemaConstraintTarget
import com.nexustools.knode.schema.SchemaDescriptor
import com.nexustools.knode.schema.SchemaEvalContext
import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.SchemaFileFilter
import com.nexustools.knode.schema.SchemaFilterValue
import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaIndexedGroupSpec
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaNode
import com.nexustools.knode.schema.SchemaOption
import com.nexustools.knode.schema.SchemaPreset
import com.nexustools.knode.schema.SchemaReactiveRule
import com.nexustools.knode.schema.SchemaRowVariantSpec
import com.nexustools.knode.schema.SchemaSectionSpec
import com.nexustools.knode.schema.SchemaSeparatorSpec
import com.nexustools.knode.schema.SchemaValidationResult
import com.nexustools.knode.schema.SchemaValidator
import com.nexustools.knode.schema.SchemaValueCodec
import com.nexustools.knode.schema.SchemaWidgetHint
import com.nexustools.knode.schema.SelectFieldSpec
import com.nexustools.knode.schema.StringFieldSpec
import kotlin.js.Promise

private fun isPlainJsObject(value: dynamic): Boolean = js(
    """
    (function(v) {
        if (!v || typeof v !== "object" || Array.isArray(v)) return false;
        var proto = Object.getPrototypeOf(v);
        return proto === Object.prototype || proto === null;
    })(value)
    """
) as Boolean

private fun isJsArray(value: dynamic): Boolean = js("Array.isArray(value)") as Boolean

private fun jsObjectKeys(obj: dynamic): Array<String> = js("Object.keys(obj)").unsafeCast<Array<String>>()

internal fun jsToKotlinAny(value: dynamic): Any? {
    if (value == null || jsTypeOf(value) == "undefined") return null
    val anyVal: Any? = value
    when (anyVal) {
        is Map<*, *>, is List<*> -> return anyVal
        is JsSchemaNode -> return (anyVal as JsSchemaNode).rawNode
        is JsSchemaOption -> return (anyVal as JsSchemaOption).raw
        is JsObjectSchema -> return (anyVal as JsObjectSchema).raw
        is JsSchemaDescriptor -> return (anyVal as JsSchemaDescriptor).raw
    }
    if (isJsArray(value)) {
        val len = value.length as Int
        var hasWrapper = false
        for (i in 0 until len) {
            val elem: Any? = value[i]
            if (elem is JsSchemaNode || elem is JsSchemaOption || elem is JsObjectSchema || elem is JsSchemaDescriptor) {
                hasWrapper = true
                break
            }
        }
        if (hasWrapper) {
            val out = ArrayList<Any?>(len)
            for (i in 0 until len) {
                out.add(jsToKotlinAny(value[i]))
            }
            return out
        }
    }
    val converter = SchemaValueCodec.externalColorConverter()
    if (converter != null) {
        if (anyVal != null && converter.canConvert(anyVal)) return anyVal
        if (isJsArray(value)) {
            val len = value.length as Int
            val out = ArrayList<Any?>(len)
            for (i in 0 until len) {
                out.add(jsToKotlinAny(value[i]))
            }
            return out
        }
        if (isPlainJsObject(value)) {
            val keys = jsObjectKeys(value)
            val out = LinkedHashMap<String, Any?>(keys.size)
            for (k in keys) {
                out[k] = jsToKotlinAny(value[k])
            }
            return out
        }
    }
    return JsBinaryValueCodec.toBinaryValue(value).toPlainValue()
}

internal fun jsToKotlinMap(values: dynamic): LinkedHashMap<String, Any?> {
    if (values == null || jsTypeOf(values) == "undefined") return linkedMapOf()
    val anyVal: Any? = values
    if (anyVal is Map<*, *>) {
        val mapVal = anyVal as Map<*, *>
        val out = LinkedHashMap<String, Any?>(mapVal.size)
        for ((k, v) in mapVal) {
            if (k != null) out[k.toString()] = v
        }
        return out
    }
    val converted = jsToKotlinAny(values) as? Map<*, *> ?: return linkedMapOf()
    val out = LinkedHashMap<String, Any?>(converted.size)
    for ((k, v) in converted) {
        if (k != null) out[k.toString()] = v
    }
    return out
}

internal fun jsToKotlinStringMap(values: dynamic): Map<String, String>? {
    if (values == null || jsTypeOf(values) == "undefined") return null
    val map = jsToKotlinMap(values)
    val out = LinkedHashMap<String, String>(map.size)
    for ((k, v) in map) {
        if (v != null) out[k] = v.toString()
    }
    return out
}

internal fun jsToKotlinFilterMap(values: dynamic): Map<String, SchemaFilterValue> {
    if (values == null || jsTypeOf(values) == "undefined") return emptyMap()
    val anyVal: Any? = values
    if (anyVal is Map<*, *>) {
        val mapVal = anyVal as Map<*, *>
        val out = LinkedHashMap<String, SchemaFilterValue>(mapVal.size)
        for ((k, v) in mapVal) {
            if (k != null && v is JsSchemaFilterValue) {
                out[k.toString()] = (v as JsSchemaFilterValue).raw
            } else if (k != null && v is SchemaFilterValue) {
                out[k.toString()] = v as SchemaFilterValue
            } else if (k != null && v != null) {
                out[k.toString()] = SchemaFilterValue.Literal(v.toString())
            }
        }
        return out
    }
    if (jsTypeOf(values) != "object") return emptyMap()
    val keys = jsObjectKeys(values)
    val out = LinkedHashMap<String, SchemaFilterValue>(keys.size)
    for (k in keys) {
        val rawVal: Any? = values[k]
        when (rawVal) {
            is JsSchemaFilterValue -> out[k] = (rawVal as JsSchemaFilterValue).raw
            is SchemaFilterValue -> out[k] = rawVal as SchemaFilterValue
            is String -> out[k] = SchemaFilterValue.Literal(rawVal as String)
            null -> Unit
            else -> {
                val dyn = values[k]
                val fieldPath = dyn.fieldPath as? String
                if (fieldPath != null) {
                    val req = (dyn.required as? Boolean) ?: true
                    val fb = dyn.fallbackValue as? String
                    out[k] = SchemaFilterValue.FieldRef(fieldPath, req, fb)
                } else {
                    out[k] = SchemaFilterValue.Literal(rawVal.toString())
                }
            }
        }
    }
    return out
}

internal fun kotlinToJs(value: Any?): dynamic {
    if (value == null) return null
    when (value) {
        is SchemaNode -> return (value as SchemaNode).toJs()
        is SchemaOption -> return wrapSchemaOption(value as SchemaOption)
        is ObjectSchema -> return wrapObjectSchema(value as ObjectSchema)
        is List<*> -> {
            val listVal = value as List<*>
            val hasSchemaElement = listVal.any { it is SchemaNode || it is SchemaOption || it is ObjectSchema }
            if (hasSchemaElement) {
                return listVal.map { kotlinToJs(it) }.toTypedArray()
            }
        }
    }
    val converter = SchemaValueCodec.externalColorConverter()
    if (converter != null) {
        if (converter.canConvert(value)) return value.asDynamic()
        if (value is Map<*, *>) {
            val obj = js("{}")
            for ((k, v) in (value as Map<*, *>)) {
                if (k != null) {
                    obj[k.toString()] = kotlinToJs(v)
                }
            }
            return obj
        }
        if (value is List<*>) {
            return (value as List<*>).map { kotlinToJs(it) }.toTypedArray()
        }
    }
    return JsBinaryValueCodec.fromBinaryValue(BinaryObjectCodec.toValue(value))
}

internal fun kotlinMapToJs(map: Map<*, *>): dynamic {
    val converter = SchemaValueCodec.externalColorConverter()
    if (converter != null) {
        val obj = js("{}")
        for ((k, v) in map) {
            if (k != null) {
                obj[k.toString()] = kotlinToJs(v)
            }
        }
        return obj
    }
    return JsBinaryValueCodec.fromBinaryValue(BinaryObjectCodec.toValue(map))
}

internal class PendingRawSlot<T : Any> {
    private val stack = ArrayList<T>()

    fun consume(): T? =
        if (stack.isEmpty()) null else stack.removeAt(stack.lastIndex)

    inline fun <W> wrap(raw: T, create: () -> W): W {
        stack.add(raw)
        val expectedSizeAfterConsume = stack.size - 1
        return try {
            create()
        } finally {
            while (stack.size > expectedSizeAfterConsume) {
                stack.removeAt(stack.lastIndex)
            }
        }
    }
}

internal object JsSchemaRawSlots {
    val objectSchema = PendingRawSlot<ObjectSchema>()
    val descriptor = PendingRawSlot<SchemaDescriptor<*>>()
    val section = PendingRawSlot<SchemaSectionSpec>()
    val preset = PendingRawSlot<SchemaPreset>()
    val option = PendingRawSlot<SchemaOption>()
    val fileFilter = PendingRawSlot<SchemaFileFilter>()
    val rowVariant = PendingRawSlot<SchemaRowVariantSpec>()
    val evalContext = PendingRawSlot<SchemaEvalContext>()
    val validationResult = PendingRawSlot<SchemaValidationResult>()
    val reactiveRule = PendingRawSlot<SchemaReactiveRule>()
    val group = PendingRawSlot<SchemaGroupSpec>()
    val asyncGroup = PendingRawSlot<SchemaAsyncGroupSpec>()
    val indexedGroup = PendingRawSlot<SchemaIndexedGroupSpec>()
    val separator = PendingRawSlot<SchemaSeparatorSpec>()
    val booleanField = PendingRawSlot<BooleanFieldSpec>()
    val colorField = PendingRawSlot<ColorFieldSpec>()
    val compoundNumberField = PendingRawSlot<CompoundNumberFieldSpec>()
    val cubicBezierField = PendingRawSlot<CubicBezierFieldSpec>()
    val customField = PendingRawSlot<CustomFieldSpec>()
    val doubleField = PendingRawSlot<DoubleFieldSpec>()
    val intField = PendingRawSlot<IntFieldSpec>()
    val objectListField = PendingRawSlot<ObjectListFieldSpec>()
    val orderedMultiSelectField = PendingRawSlot<OrderedMultiSelectFieldSpec>()
    val polymorphicRowListField = PendingRawSlot<PolymorphicRowListFieldSpec>()
    val selectField = PendingRawSlot<SelectFieldSpec>()
    val stringField = PendingRawSlot<StringFieldSpec>()
}

internal fun wrapObjectSchema(raw: ObjectSchema): JsObjectSchema =
    JsSchemaRawSlots.objectSchema.wrap(raw) { JsObjectSchema(id = raw.id) }

internal fun wrapSchemaDescriptor(raw: SchemaDescriptor<*>): JsSchemaDescriptor =
    JsSchemaRawSlots.descriptor.wrap(raw) { JsSchemaDescriptor(schema = wrapObjectSchema(raw.schema)) }

internal fun wrapSchemaSectionSpec(raw: SchemaSectionSpec): JsSchemaSectionSpec =
    JsSchemaRawSlots.section.wrap(raw) { JsSchemaSectionSpec(id = raw.id) }

internal fun wrapSchemaPreset(raw: SchemaPreset): JsSchemaPreset =
    JsSchemaRawSlots.preset.wrap(raw) { JsSchemaPreset(id = raw.id) }

internal fun wrapSchemaOption(raw: SchemaOption): JsSchemaOption =
    JsSchemaRawSlots.option.wrap(raw) { JsSchemaOption(value = raw.value) }

internal fun wrapSchemaFileFilter(raw: SchemaFileFilter): JsSchemaFileFilter =
    JsSchemaRawSlots.fileFilter.wrap(raw) { JsSchemaFileFilter(description = raw.description) }

internal fun wrapSchemaRowVariantSpec(raw: SchemaRowVariantSpec): JsSchemaRowVariantSpec =
    JsSchemaRawSlots.rowVariant.wrap(raw) { JsSchemaRowVariantSpec(id = raw.id) }

internal fun wrapEvalContext(raw: SchemaEvalContext): JsSchemaEvalContext =
    JsSchemaRawSlots.evalContext.wrap(raw) { JsSchemaEvalContext() }

internal fun wrapSchemaValidationResult(raw: SchemaValidationResult): JsSchemaValidationResult =
    JsSchemaRawSlots.validationResult.wrap(raw) { JsSchemaValidationResult(isValid = raw.isValid) }

internal fun wrapSchemaReactiveRule(raw: SchemaReactiveRule): JsSchemaReactiveRule =
    JsSchemaRawSlots.reactiveRule.wrap(raw) {
        JsSchemaReactiveRule(
            targetPath = raw.targetPath,
            targetConstraint = JsSchemaConstraintTarget.fromCommon(raw.targetConstraint)
        )
    }

internal fun wrapSchemaGroupSpec(raw: SchemaGroupSpec): JsSchemaGroupSpec =
    JsSchemaRawSlots.group.wrap(raw) { JsSchemaGroupSpec(key = raw.key) }

internal fun wrapSchemaAsyncGroupSpec(raw: SchemaAsyncGroupSpec): JsSchemaAsyncGroupSpec =
    JsSchemaRawSlots.asyncGroup.wrap(raw) { JsSchemaAsyncGroupSpec(key = raw.key) }

internal fun wrapSchemaIndexedGroupSpec(raw: SchemaIndexedGroupSpec): JsSchemaIndexedGroupSpec =
    JsSchemaRawSlots.indexedGroup.wrap(raw) { JsSchemaIndexedGroupSpec(key = raw.key) }

internal fun wrapSchemaSeparatorSpec(raw: SchemaSeparatorSpec): JsSchemaSeparatorSpec =
    JsSchemaRawSlots.separator.wrap(raw) { JsSchemaSeparatorSpec(key = raw.key) }

internal fun wrapBooleanFieldSpec(raw: BooleanFieldSpec): JsBooleanFieldSpec =
    JsSchemaRawSlots.booleanField.wrap(raw) { JsBooleanFieldSpec(key = raw.key) }

internal fun wrapColorFieldSpec(raw: ColorFieldSpec): JsColorFieldSpec =
    JsSchemaRawSlots.colorField.wrap(raw) { JsColorFieldSpec(key = raw.key) }

internal fun wrapCompoundNumberFieldSpec(raw: CompoundNumberFieldSpec): JsCompoundNumberFieldSpec =
    JsSchemaRawSlots.compoundNumberField.wrap(raw) { JsCompoundNumberFieldSpec(key = raw.key) }

internal fun wrapCubicBezierFieldSpec(raw: CubicBezierFieldSpec): JsCubicBezierFieldSpec =
    JsSchemaRawSlots.cubicBezierField.wrap(raw) { JsCubicBezierFieldSpec(key = raw.key) }

internal fun wrapCustomFieldSpec(raw: CustomFieldSpec): JsCustomFieldSpec =
    JsSchemaRawSlots.customField.wrap(raw) { JsCustomFieldSpec(key = raw.key) }

internal fun wrapDoubleFieldSpec(raw: DoubleFieldSpec): JsDoubleFieldSpec =
    JsSchemaRawSlots.doubleField.wrap(raw) { JsDoubleFieldSpec(key = raw.key) }

internal fun wrapIntFieldSpec(raw: IntFieldSpec): JsIntFieldSpec =
    JsSchemaRawSlots.intField.wrap(raw) { JsIntFieldSpec(key = raw.key) }

internal fun wrapObjectListFieldSpec(raw: ObjectListFieldSpec): JsObjectListFieldSpec =
    JsSchemaRawSlots.objectListField.wrap(raw) { JsObjectListFieldSpec(key = raw.key) }

internal fun wrapOrderedMultiSelectFieldSpec(raw: OrderedMultiSelectFieldSpec): JsOrderedMultiSelectFieldSpec =
    JsSchemaRawSlots.orderedMultiSelectField.wrap(raw) { JsOrderedMultiSelectFieldSpec(key = raw.key) }

internal fun wrapPolymorphicRowListFieldSpec(raw: PolymorphicRowListFieldSpec): JsPolymorphicRowListFieldSpec =
    JsSchemaRawSlots.polymorphicRowListField.wrap(raw) { JsPolymorphicRowListFieldSpec(key = raw.key) }

internal fun wrapSelectFieldSpec(raw: SelectFieldSpec): JsSelectFieldSpec =
    JsSchemaRawSlots.selectField.wrap(raw) { JsSelectFieldSpec(key = raw.key) }

internal fun wrapStringFieldSpec(raw: StringFieldSpec): JsStringFieldSpec =
    JsSchemaRawSlots.stringField.wrap(raw) { JsStringFieldSpec(key = raw.key) }

internal fun SchemaFilterValue.toJs(): JsSchemaFilterValue = JsSchemaFilterValue.wrap(this)

internal fun filterMapToJs(map: Map<String, SchemaFilterValue>): dynamic {
    val obj = js("{}")
    for ((k, v) in map) {
        obj[k] = v.toJs()
    }
    return obj
}

internal fun SchemaCondition.toJs(): JsSchemaCondition = JsSchemaCondition.wrap(this)

internal fun SchemaValidator.toJs(): JsSchemaValidator = JsSchemaValidator.wrap(this)

internal fun SchemaFieldSpec.toJsField(): JsSchemaFieldSpec = when (this) {
    is BooleanFieldSpec -> wrapBooleanFieldSpec(this)
    is ColorFieldSpec -> wrapColorFieldSpec(this)
    is CompoundNumberFieldSpec -> wrapCompoundNumberFieldSpec(this)
    is CubicBezierFieldSpec -> wrapCubicBezierFieldSpec(this)
    is CustomFieldSpec -> wrapCustomFieldSpec(this)
    is DoubleFieldSpec -> wrapDoubleFieldSpec(this)
    is IntFieldSpec -> wrapIntFieldSpec(this)
    is ObjectListFieldSpec -> wrapObjectListFieldSpec(this)
    is OrderedMultiSelectFieldSpec -> wrapOrderedMultiSelectFieldSpec(this)
    is PolymorphicRowListFieldSpec -> wrapPolymorphicRowListFieldSpec(this)
    is SelectFieldSpec -> wrapSelectFieldSpec(this)
    is StringFieldSpec -> wrapStringFieldSpec(this)
}

internal fun SchemaNode.toJs(): JsSchemaNode = when (this) {
    is SchemaFieldSpec -> toJsField()
    is SchemaGroupSpec -> wrapSchemaGroupSpec(this)
    is SchemaAsyncGroupSpec -> wrapSchemaAsyncGroupSpec(this)
    is SchemaIndexedGroupSpec -> wrapSchemaIndexedGroupSpec(this)
    is SchemaSeparatorSpec -> wrapSchemaSeparatorSpec(this)
}

internal fun wrapOptionsProvider(
    fn: ((JsSchemaEvalContext) -> Array<JsSchemaOption>)?
): ((SchemaEvalContext) -> List<SchemaOption>)? =
    fn?.let { provider ->
        { ctx -> provider(wrapEvalContext(ctx)).map { coerceSchemaOption(it) } }
    }

internal fun unwrapOptionsProvider(
    fn: ((SchemaEvalContext) -> List<SchemaOption>)?
): ((JsSchemaEvalContext) -> Array<JsSchemaOption>)? =
    fn?.let { provider ->
        { jsCtx -> provider(coerceEvalContext(jsCtx)).map { wrapSchemaOption(it) }.toTypedArray() }
    }

internal fun wrapAsyncOptionsLoader(
    fn: ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)?
): ((SchemaEvalContext, Map<String, String>?) -> SchemaAsyncResult<List<SchemaOption>>)? =
    fn?.let { loader ->
        { ctx, filters ->
            val jsFilters = filters?.let { kotlinMapToJs(it) }
            coerceAsyncResult(loader(wrapEvalContext(ctx), jsFilters)).map { resolved ->
                coerceOptionListFromAny(resolved)
            }
        }
    }

internal fun unwrapAsyncOptionsLoader(
    fn: ((SchemaEvalContext, Map<String, String>?) -> SchemaAsyncResult<List<SchemaOption>>)?
): ((JsSchemaEvalContext, dynamic) -> JsSchemaAsyncResult)? =
    fn?.let { loader ->
        { jsCtx, jsFilters ->
            val rawRes = loader(coerceEvalContext(jsCtx), jsToKotlinStringMap(jsFilters))
            JsSchemaAsyncResult(rawRes.map { opts -> opts })
        }
    }

internal fun wrapOptionTransformer(
    fn: ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)?
): ((List<SchemaOption>, SchemaEvalContext) -> List<SchemaOption>)? =
    fn?.let { transformer ->
        { opts, ctx ->
            transformer(opts.map { wrapSchemaOption(it) }.toTypedArray(), wrapEvalContext(ctx))
                .map { coerceSchemaOption(it) }
        }
    }

internal fun unwrapOptionTransformer(
    fn: ((List<SchemaOption>, SchemaEvalContext) -> List<SchemaOption>)?
): ((Array<JsSchemaOption>, JsSchemaEvalContext) -> Array<JsSchemaOption>)? =
    fn?.let { transformer ->
        { jsOpts, jsCtx ->
            transformer(jsOpts.map { coerceSchemaOption(it) }, coerceEvalContext(jsCtx))
                .map { wrapSchemaOption(it) }
                .toTypedArray()
        }
    }

private fun coerceOptionListFromAny(value: Any?): List<SchemaOption> = when (value) {
    is List<*> -> (value as List<*>).mapNotNull { item ->
        if (item == null) null else coerceSchemaOption(item)
    }
    is Array<*> -> (value as Array<*>).mapNotNull { item ->
        if (item == null) null else coerceSchemaOption(item)
    }
    else -> emptyList()
}

internal fun coerceSchemaNodesFromAny(value: Any?): List<SchemaNode> = when (value) {
    is List<*> -> (value as List<*>).mapNotNull { item ->
        when (item) {
            is SchemaNode -> item
            is JsSchemaNode -> (item as JsSchemaNode).rawNode
            else -> null
        }
    }
    is Array<*> -> (value as Array<*>).mapNotNull { item ->
        when (item) {
            is SchemaNode -> item
            is JsSchemaNode -> (item as JsSchemaNode).rawNode
            else -> null
        }
    }
    else -> emptyList()
}

private class DuckTypedSchemaDescriptor(
    override val schema: ObjectSchema,
    private val jsDesc: dynamic
) : SchemaDescriptor<Any> {
    override fun defaultInstance(): Any {
        if (jsTypeOf(jsDesc.defaultInstance) == "function") {
            return jsToKotlinAny(jsDesc.defaultInstance()) ?: schema.resolveDefaults()
        }
        return schema.resolveDefaults()
    }

    override fun toValueMap(instance: Any): Map<String, Any?> {
        if (jsTypeOf(jsDesc.toValueMap) == "function") {
            return jsToKotlinMap(jsDesc.toValueMap(kotlinToJs(instance)))
        }
        return jsToKotlinMap(instance)
    }

    override fun fromValueMap(values: Map<String, Any?>): Any {
        if (jsTypeOf(jsDesc.fromValueMap) == "function") {
            return jsToKotlinAny(jsDesc.fromValueMap(kotlinMapToJs(values))) ?: LinkedHashMap(values)
        }
        return LinkedHashMap(values)
    }

    override fun toBinaryValue(instance: Any): BinaryValue {
        if (jsTypeOf(jsDesc.toBinaryValue) == "function") {
            return JsBinaryValueCodec.toBinaryValue(jsDesc.toBinaryValue(kotlinToJs(instance)))
        }
        return SchemaBinaryCodec.toBinaryValue(schema, toValueMap(instance))
    }

    override fun fromBinaryValue(value: BinaryValue): Any {
        if (jsTypeOf(jsDesc.fromBinaryValue) == "function") {
            return jsToKotlinAny(jsDesc.fromBinaryValue(com.nexustools.knode.codecs.js.JsBinaryValue(value)))
                ?: SchemaBinaryCodec.fromBinaryValue(schema, value)
        }
        return fromValueMap(SchemaBinaryCodec.fromBinaryValue(schema, value))
    }

    override fun toJson(instance: Any): String {
        if (jsTypeOf(jsDesc.toJson) == "function") {
            return jsDesc.toJson(kotlinToJs(instance)).toString()
        }
        return SchemaJsonCodec.encodeValues(schema, toValueMap(instance))
    }

    override fun fromJson(json: String): Any {
        if (jsTypeOf(jsDesc.fromJson) == "function") {
            return jsToKotlinAny(jsDesc.fromJson(json)) ?: SchemaJsonCodec.decodeValues(schema, json)
        }
        return fromValueMap(SchemaJsonCodec.decodeValues(schema, json))
    }
}

internal fun coerceAsyncResult(value: dynamic): SchemaAsyncResult<Any?> {
    if (value == null || jsTypeOf(value) == "undefined") {
        return SchemaAsyncResult.resolved(null)
    }
    val anyVal: Any? = value
    if (anyVal is JsSchemaAsyncResult) return (anyVal as JsSchemaAsyncResult).raw
    if (anyVal is SchemaAsyncResult<*>) {
        @Suppress("UNCHECKED_CAST")
        return anyVal as SchemaAsyncResult<Any?>
    }
    if (jsTypeOf(value.then) == "function") {
        return JsSchemaAsyncResult.fromPromise(value.unsafeCast<Promise<dynamic>>()).raw
    }
    return SchemaAsyncResult.resolved(jsToKotlinAny(value))
}

internal fun coerceWidgetHint(value: dynamic): SchemaWidgetHint {
    if (value == null || jsTypeOf(value) == "undefined") return SchemaWidgetHint.AUTO
    val anyVal: Any? = value
    if (anyVal is JsSchemaWidgetHint) return (anyVal as JsSchemaWidgetHint).toCommon()
    if (anyVal is SchemaWidgetHint) return anyVal as SchemaWidgetHint
    val name = if (jsTypeOf(value) == "string") value as String else value.name?.toString()
    return if (name != null) SchemaWidgetHint.valueOf(name) else SchemaWidgetHint.AUTO
}

internal fun coerceConstraintTarget(value: dynamic): SchemaConstraintTarget {
    val anyVal: Any? = value
    if (anyVal is JsSchemaConstraintTarget) return (anyVal as JsSchemaConstraintTarget).toCommon()
    if (anyVal is SchemaConstraintTarget) return anyVal as SchemaConstraintTarget
    val name = if (jsTypeOf(value) == "string") value as String else value?.name?.toString()
    return SchemaConstraintTarget.valueOf(
        name ?: throw IllegalArgumentException("Expected SchemaConstraintTarget, got $value")
    )
}

internal fun coerceSchemaNode(value: dynamic): SchemaNode {
    val anyVal: Any? = value
    if (anyVal is JsSchemaNode) return (anyVal as JsSchemaNode).rawNode
    if (anyVal is SchemaNode) return anyVal as SchemaNode
    throw IllegalArgumentException("Expected SchemaNode instance, got $value")
}

internal fun coerceSchemaFieldSpec(value: dynamic): SchemaFieldSpec {
    val anyVal: Any? = value
    if (anyVal is JsSchemaFieldSpec) return (anyVal as JsSchemaFieldSpec).rawFieldSpec
    if (anyVal is SchemaFieldSpec) return anyVal as SchemaFieldSpec
    throw IllegalArgumentException("Expected SchemaFieldSpec instance, got $value")
}

internal fun coerceSchemaSectionSpec(value: dynamic): SchemaSectionSpec {
    val anyVal: Any? = value
    if (anyVal is JsSchemaSectionSpec) return (anyVal as JsSchemaSectionSpec).raw
    if (anyVal is SchemaSectionSpec) return anyVal as SchemaSectionSpec
    if (value != null && jsTypeOf(value) == "object" && jsTypeOf(value.id) == "string") {
        val id = value.id as String
        return SchemaSectionSpec(
            id = id,
            title = (value.title as? String) ?: id,
            description = value.description as? String,
            icon = value.icon as? String
        )
    }
    throw IllegalArgumentException("Expected SchemaSectionSpec, got $value")
}

internal fun coerceSchemaPreset(value: dynamic): SchemaPreset {
    val anyVal: Any? = value
    if (anyVal is JsSchemaPreset) return (anyVal as JsSchemaPreset).raw
    if (anyVal is SchemaPreset) return anyVal as SchemaPreset
    if (value != null && jsTypeOf(value) == "object" && jsTypeOf(value.id) == "string") {
        val id = value.id as String
        return SchemaPreset(
            id = id,
            label = (value.label as? String) ?: id,
            description = value.description as? String,
            values = jsToKotlinMap(value.values)
        )
    }
    throw IllegalArgumentException("Expected SchemaPreset, got $value")
}

internal fun coerceSchemaOption(value: dynamic): SchemaOption {
    val anyVal: Any? = value
    if (anyVal is JsSchemaOption) return (anyVal as JsSchemaOption).raw
    if (anyVal is SchemaOption) return anyVal as SchemaOption
    if (anyVal is String) return SchemaOption(value = anyVal as String)
    if (value != null && jsTypeOf(value) == "object" && value.value != null && jsTypeOf(value.value) != "undefined") {
        val optVal = value.value.toString()
        return SchemaOption(
            value = optVal,
            label = value.label?.toString() ?: optVal,
            disabled = (value.disabled as? Boolean) ?: false,
            group = value.group as? String,
            metadata = jsToKotlinMap(value.metadata)
        )
    }
    throw IllegalArgumentException("Expected SchemaOption, got $value")
}

internal fun coerceSchemaFileFilter(value: dynamic): SchemaFileFilter {
    val anyVal: Any? = value
    if (anyVal is JsSchemaFileFilter) return (anyVal as JsSchemaFileFilter).raw
    if (anyVal is SchemaFileFilter) return anyVal as SchemaFileFilter
    if (value != null && jsTypeOf(value) == "object" && jsTypeOf(value.description) == "string") {
        val exts = mutableListOf<String>()
        val rawExts = value.extensions
        if (rawExts != null && jsTypeOf(rawExts) != "undefined") {
            val len = (rawExts.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) {
                val item = rawExts[i]
                if (item != null && jsTypeOf(item) != "undefined") exts.add(item.toString())
            }
        }
        return SchemaFileFilter(description = value.description as String, extensions = exts)
    }
    throw IllegalArgumentException("Expected SchemaFileFilter, got $value")
}

internal fun coerceSchemaValidator(value: dynamic): SchemaValidator {
    val anyVal: Any? = value
    if (anyVal is JsSchemaValidator) return (anyVal as JsSchemaValidator).raw
    if (anyVal is SchemaValidator) return anyVal as SchemaValidator
    if (value != null && jsTypeOf(value.validate) == "function") {
        return SchemaValidator.Custom { rawVal, context, fieldLabel ->
            val result = value.validate(kotlinToJs(rawVal), wrapEvalContext(context), fieldLabel)
            if (result == null || jsTypeOf(result) == "undefined") null else result.toString()
        }
    }
    throw IllegalArgumentException("Expected SchemaValidator, got $value")
}

internal fun coerceSchemaCondition(value: dynamic): SchemaCondition {
    val anyVal: Any? = value
    if (anyVal is JsSchemaCondition) return (anyVal as JsSchemaCondition).raw
    if (anyVal is SchemaCondition) return anyVal as SchemaCondition
    if (value != null && jsTypeOf(value.evaluate) == "function") {
        return SchemaCondition.And(
            evaluator = { context ->
                val res = value.evaluate(wrapEvalContext(context))
                js("Boolean(res)") as Boolean
            },
            pathsProvider = {
                if (jsTypeOf(value.referencedPaths) != "function") {
                    emptySet()
                } else {
                    val paths = value.referencedPaths()
                    if (paths == null || jsTypeOf(paths) == "undefined") {
                        emptySet()
                    } else {
                        val len = (paths.length as? Number)?.toInt() ?: 0
                        val out = LinkedHashSet<String>(len)
                        for (i in 0 until len) {
                            val item = paths[i]
                            if (item != null && jsTypeOf(item) != "undefined") {
                                out.add(item.toString())
                            }
                        }
                        out
                    }
                }
            }
        )
    }
    throw IllegalArgumentException("Expected SchemaCondition, got $value")
}

internal fun coerceSchemaConditionOrNull(value: dynamic): SchemaCondition? {
    if (value == null || jsTypeOf(value) == "undefined") return null
    return coerceSchemaCondition(value)
}

internal fun coerceSchemaReactiveRule(value: dynamic): SchemaReactiveRule {
    val anyVal: Any? = value
    if (anyVal is JsSchemaReactiveRule) return (anyVal as JsSchemaReactiveRule).raw
    if (anyVal is SchemaReactiveRule) return anyVal as SchemaReactiveRule
    if (value != null && jsTypeOf(value) == "object" && jsTypeOf(value.targetPath) == "string") {
        val sources = mutableListOf<String>()
        val rawSources = value.sourcePaths
        if (rawSources != null && jsTypeOf(rawSources) != "undefined") {
            val len = (rawSources.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) {
                val item = rawSources[i]
                if (item != null && jsTypeOf(item) != "undefined") sources.add(item.toString())
            }
        }
        val syncFn = if (jsTypeOf(value.syncEvaluator) == "function") {
            val fn = value.syncEvaluator
            val wrapped: (SchemaEvalContext) -> Any? = { ctx -> jsToKotlinAny(fn(wrapEvalContext(ctx))) }
            wrapped
        } else {
            null
        }
        val asyncFn = if (jsTypeOf(value.asyncEvaluator) == "function") {
            val fn = value.asyncEvaluator
            val wrapped: (SchemaEvalContext) -> SchemaAsyncResult<Any?> = { ctx ->
                coerceAsyncResult(fn(wrapEvalContext(ctx)))
            }
            wrapped
        } else {
            null
        }
        return SchemaReactiveRule(
            targetPath = value.targetPath as String,
            targetConstraint = coerceConstraintTarget(value.targetConstraint),
            sourcePaths = sources,
            syncEvaluator = syncFn,
            asyncEvaluator = asyncFn,
            customKey = value.customKey as? String
        )
    }
    throw IllegalArgumentException("Expected SchemaReactiveRule, got $value")
}

internal fun coerceEvalContext(value: dynamic): SchemaEvalContext {
    val anyVal: Any? = value
    if (anyVal is JsSchemaEvalContext) return (anyVal as JsSchemaEvalContext).raw
    if (anyVal is SchemaEvalContext) return anyVal as SchemaEvalContext
    if (value != null && jsTypeOf(value) == "object") {
        val parentVal = value.parent
        val parentCtx = if (parentVal != null && jsTypeOf(parentVal) != "undefined") {
            coerceEvalContext(parentVal)
        } else {
            null
        }
        return SchemaEvalContext(
            values = jsToKotlinMap(value.values),
            parent = parentCtx,
            index = (value.index as? Number)?.toInt(),
            stringValues = jsToKotlinStringMap(value.stringValues)
        )
    }
    throw IllegalArgumentException("Expected SchemaEvalContext, got $value")
}

internal fun coerceEvalContextOrNull(value: dynamic): SchemaEvalContext? {
    if (value == null || jsTypeOf(value) == "undefined") return null
    return coerceEvalContext(value)
}

internal fun coerceObjectSchema(value: dynamic): ObjectSchema {
    val anyVal: Any? = value
    if (anyVal is JsObjectSchema) return (anyVal as JsObjectSchema).raw
    if (anyVal is ObjectSchema) return anyVal as ObjectSchema
    if (value != null && jsTypeOf(value) == "object" && jsTypeOf(value.id) == "string") {
        val nodes = mutableListOf<SchemaNode>()
        val rawNodes = value.nodes
        if (rawNodes != null && jsTypeOf(rawNodes) != "undefined") {
            val len = (rawNodes.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) nodes.add(coerceSchemaNode(rawNodes[i]))
        }
        val sections = mutableListOf<SchemaSectionSpec>()
        val rawSections = value.sections
        if (rawSections != null && jsTypeOf(rawSections) != "undefined") {
            val len = (rawSections.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) sections.add(coerceSchemaSectionSpec(rawSections[i]))
        }
        val presets = mutableListOf<SchemaPreset>()
        val rawPresets = value.presets
        if (rawPresets != null && jsTypeOf(rawPresets) != "undefined") {
            val len = (rawPresets.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) presets.add(coerceSchemaPreset(rawPresets[i]))
        }
        val rules = mutableListOf<SchemaReactiveRule>()
        val rawRules = value.reactiveRules
        if (rawRules != null && jsTypeOf(rawRules) != "undefined") {
            val len = (rawRules.length as? Number)?.toInt() ?: 0
            for (i in 0 until len) rules.add(coerceSchemaReactiveRule(rawRules[i]))
        }
        return ObjectSchema(
            id = value.id as String,
            title = (value.title as? String) ?: "",
            description = value.description as? String,
            nodes = nodes,
            sections = sections,
            presets = presets,
            reactiveRules = rules,
            version = (value.version as? Number)?.toInt() ?: 1
        )
    }
    throw IllegalArgumentException("Expected ObjectSchema, got $value")
}

internal fun coerceSchemaDescriptor(value: dynamic): SchemaDescriptor<*> {
    val anyVal: Any? = value
    if (anyVal is JsSchemaDescriptor) return (anyVal as JsSchemaDescriptor).raw
    if (anyVal is SchemaDescriptor<*>) return anyVal as SchemaDescriptor<*>
    if (value != null && jsTypeOf(value) == "object" && value.schema != null && jsTypeOf(value.schema) != "undefined") {
        return DuckTypedSchemaDescriptor(coerceObjectSchema(value.schema), value)
    }
    throw IllegalArgumentException("Expected SchemaDescriptor, got $value")
}
