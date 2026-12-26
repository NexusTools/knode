@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValue
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.SchemaBinaryCodec
import com.nexustools.knode.schema.SchemaDescriptor
import com.nexustools.knode.schema.SchemaJsonCodec

@JsExport
@JsName("SchemaDescriptor")
class JsSchemaDescriptor(
    schema: JsObjectSchema,
    defaultInstance: (() -> dynamic)? = null,
    toValueMap: ((dynamic) -> dynamic)? = null,
    fromValueMap: ((dynamic) -> dynamic)? = null
) {
    @JsExport.Ignore
    val raw: SchemaDescriptor<*> = JsSchemaRawSlots.descriptor.consume() ?: JsBackedSchemaDescriptor(
        schema = coerceObjectSchema(schema),
        defaultInstanceFn = defaultInstance,
        toValueMapFn = toValueMap,
        fromValueMapFn = fromValueMap
    )

    @Suppress("UNCHECKED_CAST")
    private val typedRaw: SchemaDescriptor<Any>
        get() = raw as SchemaDescriptor<Any>

    val schema: JsObjectSchema get() = wrapObjectSchema(raw.schema)

    fun defaultInstance(): dynamic = when (raw) {
        is JsBackedSchemaDescriptor -> kotlinToJs(raw.defaultInstance())
        else -> kotlinMapToJs(typedRaw.toValueMap(typedRaw.defaultInstance()))
    }

    fun toValueMap(instance: dynamic): dynamic {
        if (raw is JsBackedSchemaDescriptor) {
            return kotlinMapToJs(raw.toValueMap(jsToKotlinAny(instance) ?: emptyMap<String, Any?>()))
        }
        val coercedInstance = coerceTypedInstance(instance)
        return kotlinMapToJs(typedRaw.toValueMap(coercedInstance))
    }

    fun fromValueMap(values: dynamic): dynamic {
        val map = jsToKotlinMap(values)
        val instance = typedRaw.fromValueMap(map)
        return if (raw is JsBackedSchemaDescriptor) {
            kotlinToJs(instance)
        } else {
            kotlinMapToJs(typedRaw.toValueMap(instance))
        }
    }

    fun toBinaryValue(instance: dynamic): JsBinaryValue {
        if (raw is JsBackedSchemaDescriptor) {
            return JsBinaryValue(raw.toBinaryValue(jsToKotlinAny(instance) ?: emptyMap<String, Any?>()))
        }
        return JsBinaryValue(typedRaw.toBinaryValue(coerceTypedInstance(instance)))
    }

    fun fromBinaryValue(value: JsBinaryValue): dynamic {
        val instance = typedRaw.fromBinaryValue(value.raw)
        return if (raw is JsBackedSchemaDescriptor) {
            kotlinToJs(instance)
        } else {
            kotlinMapToJs(typedRaw.toValueMap(instance))
        }
    }

    fun toJson(instance: dynamic): String {
        if (raw is JsBackedSchemaDescriptor) {
            return raw.toJson(jsToKotlinAny(instance) ?: emptyMap<String, Any?>())
        }
        return typedRaw.toJson(coerceTypedInstance(instance))
    }

    fun fromJson(json: String): dynamic {
        val instance = typedRaw.fromJson(json)
        return if (raw is JsBackedSchemaDescriptor) {
            kotlinToJs(instance)
        } else {
            kotlinMapToJs(typedRaw.toValueMap(instance))
        }
    }

    private fun coerceTypedInstance(instance: dynamic): Any {
        if (instance != null && jsTypeOf(instance) == "object") {
            val isPlain = js(
                """
                (function(v) {
                    var p = Object.getPrototypeOf(v);
                    return p === Object.prototype || p === null;
                })(instance)
                """
            ) as Boolean
            if (isPlain) {
                return typedRaw.fromValueMap(jsToKotlinMap(instance))
            }
        }
        return (instance as Any?) ?: typedRaw.defaultInstance()
    }

    @JsExport.Ignore
    companion object {
        fun wrap(raw: SchemaDescriptor<*>): JsSchemaDescriptor = wrapSchemaDescriptor(raw)
    }
}

private class JsBackedSchemaDescriptor(
    override val schema: ObjectSchema,
    private val defaultInstanceFn: (() -> dynamic)?,
    private val toValueMapFn: ((dynamic) -> dynamic)?,
    private val fromValueMapFn: ((dynamic) -> dynamic)?
) : SchemaDescriptor<Any> {
    override fun defaultInstance(): Any =
        defaultInstanceFn?.let { jsToKotlinAny(it()) } ?: schema.resolveDefaults()

    override fun toValueMap(instance: Any): Map<String, Any?> {
        if (toValueMapFn != null) {
            return jsToKotlinMap(toValueMapFn.invoke(kotlinToJs(instance)))
        }
        return jsToKotlinMap(instance)
    }

    override fun fromValueMap(values: Map<String, Any?>): Any {
        if (fromValueMapFn != null) {
            return jsToKotlinAny(fromValueMapFn.invoke(kotlinMapToJs(values))) ?: LinkedHashMap(values)
        }
        return LinkedHashMap(values)
    }

    override fun toBinaryValue(instance: Any): BinaryValue =
        SchemaBinaryCodec.toBinaryValue(schema, toValueMap(instance))

    override fun fromBinaryValue(value: BinaryValue): Any =
        fromValueMap(SchemaBinaryCodec.fromBinaryValue(schema, value))

    override fun toJson(instance: Any): String =
        SchemaJsonCodec.encodeValues(schema, toValueMap(instance))

    override fun fromJson(json: String): Any =
        fromValueMap(SchemaJsonCodec.decodeValues(schema, json))
}
