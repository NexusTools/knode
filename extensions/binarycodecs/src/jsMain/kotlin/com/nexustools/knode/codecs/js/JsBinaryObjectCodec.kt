@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryCodecRegistryStore
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinarySerializableObject
import com.nexustools.knode.codecs.BinaryValue
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("BinaryObjectCodec")
class JsBinaryObjectCodec private constructor() {
    companion object {
        @JsStatic
        fun registerTypeAdapter(typeKey: dynamic, adapter: JsBinaryTypeAdapter) {
            if (typeKey == null || typeKey === undefined) {
                throw IllegalArgumentException("typeKey must not be null or undefined")
            }
            if (!JsBinaryCodecsBridge.jsHasFunction(adapter, "toValue") ||
                !JsBinaryCodecsBridge.jsHasFunction(adapter, "fromValue")
            ) {
                throw IllegalArgumentException("adapter must implement toValue(value) and fromValue(value)")
            }
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.typeAdapters.set(typeKey, adapter)
        }

        @JsStatic
        fun unregisterTypeAdapter(typeKey: dynamic) {
            if (typeKey == null || typeKey === undefined) return
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.typeAdapters.delete(typeKey)
        }

        @JsStatic
        fun registerObjectFactory(typeKey: dynamic, factory: (dynamic) -> dynamic) {
            if (typeKey == null || typeKey === undefined) {
                throw IllegalArgumentException("typeKey must not be null or undefined")
            }
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.objectFactories.set(typeKey, factory)
        }

        @JsStatic
        fun clearRegistrations() {
            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            reg.typeAdapters.clear()
            reg.objectFactories.clear()
        }

        @JsStatic
        fun toValue(value: dynamic): JsBinaryValue {
            if (value == null || value === undefined) return JsBinaryValue.Null
            if (value is JsBinaryValue) return value as JsBinaryValue
            if (value is BinaryValue) return JsBinaryValue(value as BinaryValue)

            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            val ctor: dynamic = value.constructor
            if (ctor != null && ctor !== undefined) {
                val adapter = reg.typeAdapters.get(ctor)
                if (adapter != null && adapter !== undefined) {
                    val adapted: dynamic = adapter.toValue(value)
                    return if (adapted is JsBinaryValue) {
                        adapted as JsBinaryValue
                    } else {
                        JsBinaryValue(JsBinaryValueCodec.toBinaryValue(adapted))
                    }
                }
            }

            JsBinaryCodecRegistry.encode(value)?.let { return it }

            val jsType = JsBinaryCodecsBridge.jsTypeOf(value)
            if (jsType != "object") {
                return JsBinaryValue(JsBinaryValueCodec.toBinaryValue(value))
            }

            if (value is Long ||
                value is ULong ||
                value is UInt ||
                value is UShort ||
                value is UByte ||
                value is Char ||
                value is Enum<*> ||
                JsBinaryCodecsBridge.jsIsDate(value) ||
                JsBinaryCodecsBridge.jsIsUint8Array(value) ||
                JsBinaryCodecsBridge.jsIsArrayBuffer(value) ||
                JsBinaryCodecsBridge.jsIsArrayBufferView(value) ||
                JsBinaryCodecsBridge.jsIsJsMap(value) ||
                JsBinaryCodecsBridge.jsIsJsSet(value) ||
                value is ByteArray ||
                value is Map<*, *> ||
                value is Iterable<*> ||
                value is Array<*>
            ) {
                return JsBinaryValue(JsBinaryValueCodec.toBinaryValue(value))
            }

            if (JsBinaryCodecsBridge.jsIsArray(value)) {
                val len = value.length as Int
                val list = ArrayList<BinaryValue>(len)
                for (i in 0 until len) {
                    list.add(toValue(value[i]).raw)
                }
                return JsBinaryValue(BinaryValue.ofArray(list))
            }

            if (value is BinarySerializableObject) {
                val serializable = value as BinarySerializableObject
                val fields = LinkedHashMap<String, BinaryValue>()
                for ((k, v) in serializable.toBinaryMap()) {
                    fields[k] = toValue(v).raw
                }
                return JsBinaryValue(BinaryValue.ofObject(fields))
            }

            if (value is JsBinarySerializableObject || JsBinaryCodecsBridge.jsHasFunction(value, "toBinaryMap")) {
                val rawMap = if (value is JsBinarySerializableObject) {
                    (value as JsBinarySerializableObject).toBinaryMap()
                } else {
                    value.toBinaryMap()
                }
                val bv = toValue(rawMap).raw
                return if (bv.isMap || bv.isObject) {
                    JsBinaryValue(BinaryValue.ofObject(bv.mapEntries))
                } else {
                    JsBinaryValue(bv)
                }
            }

            val keys = JsBinaryCodecsBridge.jsObjectKeys(value)
            val fields = LinkedHashMap<String, BinaryValue>(keys.size)
            for (k in keys) {
                fields[k] = toValue(value[k]).raw
            }
            return JsBinaryValue(BinaryValue.ofObject(fields))
        }

        @JsStatic
        fun fromValue(
            value: JsBinaryValue?,
            typeKey: dynamic = undefined,
            defaultValue: dynamic = null
        ): dynamic {
            if (value == null || value.isNull) return defaultValue

            if (typeKey == null || typeKey === undefined) {
                return JsBinaryValueCodec.fromBinaryValue(value.raw)
            }

            val reg = BinaryCodecRegistryStore.ensureGlobalRegistry()
            val adapter = reg.typeAdapters.get(typeKey)
            if (adapter != null && adapter !== undefined) {
                return adapter.unsafeCast<JsBinaryTypeAdapter>().fromValue(value)
            }

            if (value.isObject || value.isMap) {
                val factory = reg.objectFactories.get(typeKey)
                if (factory != null && factory !== undefined) {
                    return factory(value.toMap())
                }
            }

            val registryDecoded: dynamic = JsBinaryCodecRegistry.decode(typeKey, value)
            if (registryDecoded != null && registryDecoded !== undefined) {
                return registryDecoded
            }

            if (js("typeKey === String") as Boolean) {
                return value.asString(defaultValue as? String)
            }
            if (js("typeKey === Number") as Boolean) {
                val fallback = if (defaultValue is Number) defaultValue.toDouble() else 0.0
                return value.asDouble(fallback)
            }
            if (js("typeKey === Boolean") as Boolean) {
                val fallback = if (defaultValue is Boolean) defaultValue else false
                return value.asBoolean(fallback)
            }
            if (js("typeKey === Date") as Boolean) {
                return value.asDateOrNull() ?: defaultValue
            }
            if (js("typeKey === Uint8Array") as Boolean) {
                return when {
                    value.isBytes -> value.bytesOrNull() ?: defaultValue
                    value.isArray -> value.asBytes()
                    else -> defaultValue
                }
            }
            if (js("typeKey === Array") as Boolean) {
                return if (value.isArray) JsBinaryValueCodec.fromBinaryValue(value.raw) else defaultValue
            }
            if (js("typeKey === Map") as Boolean) {
                if (!(value.isMap || value.isObject)) return defaultValue
                val m: dynamic = js("new Map()")
                for ((k, v) in value.raw.mapEntries) {
                    m.set(k, JsBinaryValueCodec.fromBinaryValue(v))
                }
                return m
            }
            if (js("typeKey === Set") as Boolean) {
                if (!value.isArray) return defaultValue
                val s: dynamic = js("new Set()")
                for (elem in value.raw.arrayElements) {
                    s.add(JsBinaryValueCodec.fromBinaryValue(elem))
                }
                return s
            }

            if ((value.isObject || value.isMap) &&
                defaultValue != null &&
                defaultValue !== undefined &&
                JsBinaryCodecsBridge.jsHasFunction(defaultValue, "fromBinaryFields")
            ) {
                val constructed = defaultValue.fromBinaryFields(value.toMap())
                if (constructed != null && constructed !== undefined) {
                    return constructed
                }
            }

            return if (defaultValue != null && defaultValue !== undefined) {
                defaultValue
            } else {
                JsBinaryValueCodec.fromBinaryValue(value.raw)
            }
        }

        @JsStatic
        fun valueToJson(value: JsBinaryValue): String =
            BinaryObjectCodec.valueToJson(value.raw)

        @JsStatic
        fun encodeToJson(value: dynamic): String =
            BinaryObjectCodec.valueToJson(toValue(value).raw)

        @JsStatic
        fun jsonToValue(json: String): JsBinaryValue =
            JsBinaryValue(BinaryObjectCodec.jsonToValue(json))

        @JsStatic
        fun decodeFromJson(
            json: String,
            typeKey: dynamic = undefined,
            defaultValue: dynamic = null
        ): dynamic {
            val parsed = try {
                jsonToValue(json)
            } catch (_: IllegalArgumentException) {
                return defaultValue
            }
            return fromValue(parsed, typeKey, defaultValue)
        }
    }
}
