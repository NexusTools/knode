package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.reflect.KClass

/**
 * Multiplatform serializer/deserializer converting between Kotlin objects, [BinaryValue] ASTs,
 * and JSON strings using explicit [BinaryCodecRegistry] codecs, [BinarySerializableObject],
 * custom [BinaryTypeAdapter]s, registered object factories, and platform reflection where supported.
 */
object BinaryObjectCodec {

    private val lock = KNodePlatformLock()
    private val typeAdapters = mutableMapOf<KClass<*>, BinaryTypeAdapter<*>>()
    private val objectFactories = mutableMapOf<KClass<*>, (Map<String, BinaryValue>) -> Any>()

    fun <T : Any> registerTypeAdapter(targetClass: KClass<T>, adapter: BinaryTypeAdapter<T>) {
        lock.withLock {
            typeAdapters[targetClass] = adapter
        }
    }

    inline fun <reified T : Any> registerTypeAdapter(adapter: BinaryTypeAdapter<T>) {
        registerTypeAdapter(T::class, adapter)
    }

    fun <T : Any> unregisterTypeAdapter(targetClass: KClass<T>) {
        lock.withLock {
            typeAdapters.remove(targetClass)
        }
    }

    fun <T : Any> registerObjectFactory(
        targetClass: KClass<T>,
        factory: (Map<String, BinaryValue>) -> T
    ) {
        lock.withLock {
            objectFactories[targetClass] = factory
        }
    }

    inline fun <reified T : Any> registerObjectFactory(
        noinline factory: (Map<String, BinaryValue>) -> T
    ) {
        registerObjectFactory(T::class, factory)
    }

    fun clearRegistrations() {
        lock.withLock {
            typeAdapters.clear()
            objectFactories.clear()
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun toValue(value: Any?): BinaryValue {
        if (value == null) return BinaryValue.Null
        if (value is BinaryValue) return value

        val adapter = lock.withLock { typeAdapters[value::class] as? BinaryTypeAdapter<Any> }
        if (adapter != null) {
            return adapter.toValue(value)
        }

        return when (value) {
            is Boolean -> BinaryValue.ofBoolean(value)
            is Byte -> BinaryValue.ofInt8(value)
            is Short -> BinaryValue.ofInt16(value)
            is Int -> BinaryValue.ofInt32(value)
            is Long -> BinaryValue.ofInt64(value)
            is ULong -> BinaryValue.ofUInt64(value)
            is Float -> BinaryValue.ofFloat32(value)
            is Double -> BinaryValue.ofFloat64(value)
            is Number -> BinaryValue.ofNumber(value)
            is Char -> BinaryValue.ofString(value.toString())
            is CharSequence -> BinaryValue.ofString(value.toString())
            is Enum<*> -> BinaryValue.ofString(value.name)
            is KNodeBuffer -> BinaryValue.ofBuffer(value)
            is BinarySerializableObject -> {
                val fields = LinkedHashMap<String, BinaryValue>()
                for ((k, v) in value.toBinaryMap()) {
                    fields[k] = toValue(v)
                }
                BinaryValue.ofObject(fields)
            }
            is Map<*, *> -> {
                val entries = LinkedHashMap<String, BinaryValue>(value.size)
                for ((k, v) in value) {
                    if (k != null) {
                        entries[k.toString()] = toValue(v)
                    }
                }
                BinaryValue.ofMap(entries)
            }
            is Iterable<*> -> BinaryValue.ofArray(value.map { toValue(it) })
            is Array<*> -> BinaryValue.ofArray(value.map { toValue(it) })
            is ByteArray -> BinaryValue.ofBytes(value)
            is ShortArray -> BinaryValue.ofArray(value.map { BinaryValue.ofInt16(it) })
            is IntArray -> BinaryValue.ofArray(value.map { BinaryValue.ofInt32(it) })
            is LongArray -> BinaryValue.ofArray(value.map { BinaryValue.ofInt64(it) })
            is FloatArray -> BinaryValue.ofArray(value.map { BinaryValue.ofFloat32(it) })
            is DoubleArray -> BinaryValue.ofArray(value.map { BinaryValue.ofFloat64(it) })
            is BooleanArray -> BinaryValue.ofArray(value.map { BinaryValue.ofBoolean(it) })
            is CharArray -> BinaryValue.ofString(value.concatToString())
            else -> {
                BinaryCodecRegistry.encode(value)?.let { return it }
                val extracted = BinaryObjectReflector.extractObjectFields(value)
                if (extracted != null) {
                    val fields = LinkedHashMap<String, BinaryValue>(extracted.size)
                    for ((k, v) in extracted) {
                        fields[k] = toValue(v)
                    }
                    BinaryValue.ofObject(fields)
                } else {
                    BinaryValue.ofString(value.toString())
                }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> fromValue(
        value: BinaryValue?,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        if (value == null || value.isNull) return defaultValue

        if (targetClass == BinaryValue::class) {
            return value as T
        }
        if (targetClass == Any::class) {
            return (value.toPlainValue() ?: defaultValue) as? T
        }

        val adapter = lock.withLock { typeAdapters[targetClass] as? BinaryTypeAdapter<T> }
        if (adapter != null) {
            return try {
                adapter.fromValue(value)
            } catch (_: Throwable) {
                defaultValue
            }
        }

        val factory = lock.withLock {
            objectFactories[targetClass] as? ((Map<String, BinaryValue>) -> T)
        }
        if (factory != null && (value.isObject || value.isMap)) {
            return try {
                factory(value.mapEntries)
            } catch (_: Throwable) {
                defaultValue
            }
        }

        val result: Any? = when (targetClass) {
            String::class, CharSequence::class -> value.asString(defaultValue as? String)
            Boolean::class -> value.asBoolean((defaultValue as? Boolean) ?: false)
            Int::class -> value.asInt((defaultValue as? Int) ?: 0)
            Long::class -> value.asLong((defaultValue as? Long) ?: 0L)
            ULong::class -> value.asULong((defaultValue as? ULong) ?: 0UL)
            Float::class -> value.asFloat((defaultValue as? Float) ?: 0f)
            Double::class -> value.asDouble((defaultValue as? Double) ?: 0.0)
            Byte::class -> value.asByte((defaultValue as? Byte) ?: 0)
            Short::class -> value.asShort((defaultValue as? Short) ?: 0)
            Number::class -> value.numberValue ?: (defaultValue as? Number) ?: 0
            Char::class -> value.asString()?.firstOrNull() ?: (defaultValue as? Char) ?: '\u0000'
            KNodeBuffer::class -> when {
                value.isBytes -> value.toKNodeBuffer()
                value.isArray -> KNodeBuffer.wrap(value.asBytes())
                value.isString -> KNodeBuffer.from(value.stringValue ?: "")
                else -> defaultValue
            }
            List::class, MutableList::class, Collection::class, Iterable::class -> {
                if (value.isArray) {
                    value.arrayElements.map { it.toPlainValue() }.toMutableList()
                } else {
                    defaultValue
                }
            }
            Set::class, MutableSet::class -> {
                if (value.isArray) {
                    val set = LinkedHashSet<Any?>(value.arrayElements.size)
                    for (item in value.arrayElements) {
                        set.add(item.toPlainValue())
                    }
                    set
                } else {
                    defaultValue
                }
            }
            Map::class, MutableMap::class, LinkedHashMap::class -> {
                if (value.isMap || value.isObject) {
                    val map = LinkedHashMap<String, Any?>(value.mapEntries.size)
                    for ((k, v) in value.mapEntries) {
                        map[k] = v.toPlainValue()
                    }
                    map
                } else {
                    defaultValue
                }
            }
            IntArray::class -> if (value.isArray) {
                IntArray(value.arrayElements.size) { value.arrayElements[it].asInt() }
            } else {
                defaultValue
            }
            LongArray::class -> if (value.isArray) {
                LongArray(value.arrayElements.size) { value.arrayElements[it].asLong() }
            } else {
                defaultValue
            }
            FloatArray::class -> if (value.isArray) {
                FloatArray(value.arrayElements.size) { value.arrayElements[it].asFloat() }
            } else {
                defaultValue
            }
            DoubleArray::class -> if (value.isArray) {
                DoubleArray(value.arrayElements.size) { value.arrayElements[it].asDouble() }
            } else {
                defaultValue
            }
            BooleanArray::class -> if (value.isArray) {
                BooleanArray(value.arrayElements.size) { value.arrayElements[it].asBoolean() }
            } else {
                defaultValue
            }
            ByteArray::class -> when {
                value.isBytes -> value.bytesOrNull() ?: defaultValue
                value.isArray -> value.asBytes()
                else -> defaultValue
            }
            ShortArray::class -> if (value.isArray) {
                ShortArray(value.arrayElements.size) { value.arrayElements[it].asShort() }
            } else {
                defaultValue
            }
            CharArray::class -> when {
                value.isString -> (value.stringValue ?: "").toCharArray()
                value.isArray -> CharArray(value.arrayElements.size) {
                    val elem = value.arrayElements[it]
                    elem.asString()?.firstOrNull() ?: elem.asInt().toChar()
                }
                else -> defaultValue
            }
            else -> {
                if (value.isString) {
                    val resolved = BinaryObjectReflector.resolveEnumConstant(
                        targetClass = targetClass,
                        name = value.stringValue ?: "",
                        defaultValue = null
                    )
                    if (resolved != null) return resolved
                }

                if (value.isObject || value.isMap) {
                    val codecDecoded = BinaryCodecRegistry.decode(targetClass, value)
                    if (codecDecoded != null) return codecDecoded
                    if (defaultValue is BinarySerializableObject) {
                        val constructed = defaultValue.fromBinaryFields(value.mapEntries)
                        if (constructed != null && targetClass.isInstance(constructed)) {
                            return constructed as T
                        }
                    }
                    BinaryObjectReflector.instantiateObject(targetClass, value.mapEntries, defaultValue)
                } else {
                    defaultValue
                }
            }
        }

        return result as? T ?: defaultValue
    }

    inline fun <reified T : Any> fromValue(value: BinaryValue?, defaultValue: T? = null): T? =
        fromValue(value, T::class, defaultValue)

    fun valueToJson(value: BinaryValue): String {
        val sb = StringBuilder()
        appendJsonValue(sb, value)
        return sb.toString()
    }

    fun encodeToJson(value: Any?): String = valueToJson(toValue(value))

    fun jsonToValue(json: String): BinaryValue {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return BinaryValue.Null
        return JsonParser(trimmed).parseRoot()
    }

    fun <T : Any> decodeFromJson(
        json: String,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val parsed = try {
            jsonToValue(json)
        } catch (_: Throwable) {
            return defaultValue
        }
        return fromValue(parsed, targetClass, defaultValue)
    }

    inline fun <reified T : Any> decodeFromJson(json: String, defaultValue: T? = null): T? =
        decodeFromJson(json, T::class, defaultValue)

    private fun appendJsonValue(sb: StringBuilder, value: BinaryValue) {
        when (value.kind) {
            BinaryValueKind.NULL -> sb.append("null")
            BinaryValueKind.BOOLEAN -> sb.append(if (value.booleanValue == true) "true" else "false")
            BinaryValueKind.INT8,
            BinaryValueKind.INT16,
            BinaryValueKind.INT32,
            BinaryValueKind.INT64 -> sb.append(value.asLong())
            BinaryValueKind.UINT64 -> sb.append(value.unsignedLongValue ?: 0UL)
            BinaryValueKind.DATE -> sb.append(value.dateEpochMillis ?: 0L)
            BinaryValueKind.UID -> sb.append(value.uidValue ?: 0UL)
            BinaryValueKind.FLOAT32 -> {
                val f = value.asFloat()
                if (f.isFinite()) sb.append(f) else sb.append("null")
            }
            BinaryValueKind.FLOAT64 -> {
                val d = value.asDouble()
                if (d.isFinite()) sb.append(d) else sb.append("null")
            }
            BinaryValueKind.STRING -> appendJsonString(sb, value.stringValue ?: "")
            BinaryValueKind.BYTES -> {
                val bytes = value.bytesOrNull() ?: ByteArray(0)
                sb.append('"')
                sb.append(ByteBuffer.wrap(bytes).toBase64())
                sb.append('"')
            }
            BinaryValueKind.ARRAY -> {
                sb.append('[')
                for (i in value.arrayElements.indices) {
                    if (i > 0) sb.append(',')
                    appendJsonValue(sb, value.arrayElements[i])
                }
                sb.append(']')
            }
            BinaryValueKind.MAP, BinaryValueKind.OBJECT -> {
                sb.append('{')
                var first = true
                for ((k, v) in value.mapEntries) {
                    if (!first) sb.append(',')
                    first = false
                    appendJsonString(sb, k)
                    sb.append(':')
                    appendJsonValue(sb, v)
                }
                sb.append('}')
            }
        }
    }

    private fun appendJsonString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        val hex = ch.code.toString(16).padStart(4, '0')
                        sb.append("\\u").append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class JsonParser(private val text: String) {
        private var pos = 0

        fun parseRoot(): BinaryValue {
            skipWs()
            if (pos >= text.length) return BinaryValue.Null
            return parseValue()
        }

        private fun parseValue(): BinaryValue {
            skipWs()
            if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val c = text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> BinaryValue.ofString(parseString())
                't' -> parseLiteral("true", BinaryValue.ofBoolean(true))
                'f' -> parseLiteral("false", BinaryValue.ofBoolean(false))
                'n' -> parseLiteral("null", BinaryValue.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '$c' at index $pos")
            }
        }

        private fun parseObject(): BinaryValue {
            pos++ // '{'
            skipWs()
            val map = LinkedHashMap<String, BinaryValue>()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return BinaryValue.ofObject(map)
            }
            while (pos < text.length) {
                skipWs()
                if (pos >= text.length || text[pos] != '"') {
                    throw IllegalArgumentException("Expected object key string at index $pos")
                }
                val key = parseString()
                skipWs()
                if (pos >= text.length || text[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after object key at index $pos")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < text.length && text[pos] == '}') {
                    pos++
                    return BinaryValue.ofObject(map)
                }
                throw IllegalArgumentException("Expected ',' or '}' at index $pos")
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        private fun parseArray(): BinaryValue {
            pos++ // '['
            skipWs()
            val list = ArrayList<BinaryValue>()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return BinaryValue.ofArray(list)
            }
            while (pos < text.length) {
                list.add(parseValue())
                skipWs()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < text.length && text[pos] == ']') {
                    pos++
                    return BinaryValue.ofArray(list)
                }
                throw IllegalArgumentException("Expected ',' or ']' at index $pos")
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        private fun parseString(): String {
            pos++ // opening '"'
            val sb = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= text.length) throw IllegalArgumentException("Unterminated escape")
                        when (val esc = text[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) throw IllegalArgumentException("Incomplete unicode escape")
                                val code = text.substring(pos, pos + 4).toInt(16)
                                pos += 4
                                sb.append(code.toChar())
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseLiteral(literal: String, result: BinaryValue): BinaryValue {
            if (!text.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at index $pos")
            }
            pos += literal.length
            return result
        }

        private fun parseNumber(): BinaryValue {
            val start = pos
            if (text[pos] == '-') pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
            var isFloat = false
            if (pos < text.length && text[pos] == '.') {
                isFloat = true
                pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            val token = text.substring(start, pos)
            return if (isFloat) {
                BinaryValue.ofFloat64(token.toDouble())
            } else {
                val asLong = token.toLongOrNull()
                when {
                    asLong != null && asLong in Int.MIN_VALUE..Int.MAX_VALUE -> BinaryValue.ofInt32(asLong.toInt())
                    asLong != null -> BinaryValue.ofInt64(asLong)
                    else -> token.toULongOrNull()?.let { BinaryValue.ofUInt64(it) }
                        ?: BinaryValue.ofFloat64(token.toDouble())
                }
            }
        }

        private fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) {
                pos++
            }
        }
    }
}
