package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Structured intermediate AST value representing primitives, exact-width integers and floats,
 * timestamps ([BinaryValueKind.DATE]), property list UIDs ([BinaryValueKind.UID]), binary blobs
 * ([BinaryValueKind.BYTES]), arrays, maps, and serialized objects encoded via [BinaryJson] or [BinaryPlist].
 */
class BinaryValue(
    val kind: BinaryValueKind,
    val booleanValue: Boolean? = null,
    val numberValue: Number? = null,
    val unsignedLongValue: ULong? = null,
    val stringValue: String? = null,
    val dateEpochMillis: Long? = null,
    val uidValue: ULong? = null,
    val arrayElements: List<BinaryValue> = emptyList(),
    val mapEntries: Map<String, BinaryValue> = emptyMap(),
    bytes: ByteArray? = null
) {
    private val bytesData: ByteArray? = bytes?.copyOf()

    val isNull: Boolean
        get() = kind == BinaryValueKind.NULL

    val isBoolean: Boolean
        get() = kind == BinaryValueKind.BOOLEAN

    val isNumber: Boolean
        get() = kind.isNumeric

    val isInteger: Boolean
        get() = kind.isInteger

    val isFloatingPoint: Boolean
        get() = kind.isFloatingPoint

    val isString: Boolean
        get() = kind == BinaryValueKind.STRING

    val isBytes: Boolean
        get() = kind == BinaryValueKind.BYTES

    val isDate: Boolean
        get() = kind == BinaryValueKind.DATE

    val isUid: Boolean
        get() = kind == BinaryValueKind.UID

    val isArray: Boolean
        get() = kind == BinaryValueKind.ARRAY

    val isMap: Boolean
        get() = kind == BinaryValueKind.MAP

    val isObject: Boolean
        get() = kind == BinaryValueKind.OBJECT

    fun asBoolean(defaultValue: Boolean = false): Boolean = when {
        kind == BinaryValueKind.BOOLEAN -> booleanValue ?: defaultValue
        kind == BinaryValueKind.UINT64 -> (unsignedLongValue ?: 0UL) != 0UL
        kind.isNumeric -> (numberValue?.toLong() ?: 0L) != 0L
        kind == BinaryValueKind.STRING -> when (stringValue?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> defaultValue
        }
        else -> defaultValue
    }

    fun asByte(defaultValue: Byte = 0): Byte = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toByte() ?: defaultValue
        kind.isNumeric -> numberValue?.toByte() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toByteOrNull() ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1 else 0
        else -> defaultValue
    }

    fun asShort(defaultValue: Short = 0): Short = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toShort() ?: defaultValue
        kind.isNumeric -> numberValue?.toShort() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toShortOrNull() ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1 else 0
        else -> defaultValue
    }

    fun asInt(defaultValue: Int = 0): Int = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toInt() ?: defaultValue
        kind == BinaryValueKind.UID -> uidValue?.toInt() ?: defaultValue
        kind.isNumeric -> numberValue?.toInt() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toIntOrNull()
            ?: stringValue?.trim()?.toDoubleOrNull()?.toInt()
            ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1 else 0
        else -> defaultValue
    }

    fun asLong(defaultValue: Long = 0L): Long = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toLong() ?: defaultValue
        kind == BinaryValueKind.DATE -> dateEpochMillis ?: defaultValue
        kind == BinaryValueKind.UID -> uidValue?.toLong() ?: defaultValue
        kind.isNumeric -> numberValue?.toLong() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toLongOrNull()
            ?: stringValue?.trim()?.toDoubleOrNull()?.toLong()
            ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1L else 0L
        else -> defaultValue
    }

    fun asULong(defaultValue: ULong = 0UL): ULong = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue ?: defaultValue
        kind == BinaryValueKind.UID -> uidValue ?: defaultValue
        kind.isNumeric -> numberValue?.toLong()?.toULong() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toULongOrNull() ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1UL else 0UL
        else -> defaultValue
    }

    fun asFloat(defaultValue: Float = 0f): Float = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toFloat() ?: defaultValue
        kind.isNumeric -> numberValue?.toFloat() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toFloatOrNull() ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1f else 0f
        else -> defaultValue
    }

    fun asDouble(defaultValue: Double = 0.0): Double = when {
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toDouble() ?: defaultValue
        kind == BinaryValueKind.DATE -> dateEpochMillis?.toDouble() ?: defaultValue
        kind.isNumeric -> numberValue?.toDouble() ?: defaultValue
        kind == BinaryValueKind.STRING -> stringValue?.trim()?.toDoubleOrNull() ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> if (booleanValue == true) 1.0 else 0.0
        else -> defaultValue
    }

    fun asString(defaultValue: String? = null): String? = when {
        kind == BinaryValueKind.NULL -> defaultValue
        kind == BinaryValueKind.STRING -> stringValue ?: defaultValue
        kind == BinaryValueKind.BOOLEAN -> booleanValue?.toString() ?: defaultValue
        kind == BinaryValueKind.UINT64 -> unsignedLongValue?.toString() ?: defaultValue
        kind == BinaryValueKind.UID -> uidValue?.toString() ?: defaultValue
        kind == BinaryValueKind.DATE -> dateEpochMillis?.toString() ?: defaultValue
        kind == BinaryValueKind.FLOAT32 || kind == BinaryValueKind.FLOAT64 -> {
            val num = numberValue ?: return defaultValue
            val d = num.toDouble()
            if (d == 0.0 && (1.0 / d) < 0.0) {
                "-0.0"
            } else {
                val raw = num.toString()
                if ('.' !in raw && 'e' !in raw && 'E' !in raw && raw != "NaN" && !raw.endsWith("Infinity")) {
                    "$raw.0"
                } else {
                    raw
                }
            }
        }
        kind.isNumeric -> numberValue?.toString() ?: defaultValue
        else -> defaultValue
    }

    fun asDateEpochMillisOrNull(): Long? = when (kind) {
        BinaryValueKind.DATE -> dateEpochMillis
        BinaryValueKind.INT64 -> numberValue?.toLong()
        else -> null
    }

    fun asUidOrNull(): ULong? = when (kind) {
        BinaryValueKind.UID -> uidValue
        BinaryValueKind.UINT64 -> unsignedLongValue
        else -> null
    }

    fun bytesOrNull(): ByteArray? =
        if (kind == BinaryValueKind.BYTES) bytesData?.copyOf() else null

    fun asBytes(default: ByteArray = ByteArray(0)): ByteArray = when (kind) {
        BinaryValueKind.BYTES -> bytesData?.copyOf() ?: default
        BinaryValueKind.ARRAY -> if (arrayElements.all { it.isNumber }) {
            ByteArray(arrayElements.size) { arrayElements[it].asByte() }
        } else {
            default
        }
        else -> default
    }

    fun toKNodeBuffer(): KNodeBuffer =
        bytesData?.let { KNodeBuffer.from(it) } ?: KNodeBuffer.EMPTY

    operator fun get(key: String): BinaryValue? =
        if (kind == BinaryValueKind.MAP || kind == BinaryValueKind.OBJECT) {
            mapEntries[key]
        } else {
            null
        }

    operator fun get(index: Int): BinaryValue? =
        if (kind == BinaryValueKind.ARRAY && index in arrayElements.indices) {
            arrayElements[index]
        } else {
            null
        }

    /**
     * Converts this [BinaryValue] tree into plain Kotlin values (`null`, primitives, [ULong], [ByteArray],
     * [List], and [LinkedHashMap]).
     */
    fun toPlainValue(): Any? = when (kind) {
        BinaryValueKind.NULL -> null
        BinaryValueKind.BOOLEAN -> booleanValue ?: false
        BinaryValueKind.INT8 -> numberValue?.toByte() ?: 0.toByte()
        BinaryValueKind.INT16 -> numberValue?.toShort() ?: 0.toShort()
        BinaryValueKind.INT32 -> numberValue?.toInt() ?: 0
        BinaryValueKind.INT64 -> numberValue?.toLong() ?: 0L
        BinaryValueKind.UINT64 -> unsignedLongValue ?: 0UL
        BinaryValueKind.FLOAT32 -> numberValue?.toFloat() ?: 0f
        BinaryValueKind.FLOAT64 -> numberValue?.toDouble() ?: 0.0
        BinaryValueKind.STRING -> stringValue ?: ""
        BinaryValueKind.BYTES -> bytesData?.copyOf() ?: ByteArray(0)
        BinaryValueKind.DATE -> dateEpochMillis ?: 0L
        BinaryValueKind.UID -> uidValue ?: 0UL
        BinaryValueKind.ARRAY -> arrayElements.map { it.toPlainValue() }
        BinaryValueKind.MAP, BinaryValueKind.OBJECT -> {
            val map = LinkedHashMap<String, Any?>(mapEntries.size)
            for ((k, v) in mapEntries) {
                map[k] = v.toPlainValue()
            }
            map
        }
    }

    fun toAny(): Any? = toPlainValue()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BinaryValue) return false
        if (kind != other.kind) return false
        return when (kind) {
            BinaryValueKind.NULL -> true
            BinaryValueKind.BOOLEAN -> booleanValue == other.booleanValue
            BinaryValueKind.INT8, BinaryValueKind.INT16, BinaryValueKind.INT32, BinaryValueKind.INT64 ->
                numberValue?.toLong() == other.numberValue?.toLong()
            BinaryValueKind.FLOAT32, BinaryValueKind.FLOAT64 ->
                numberValue?.toDouble() == other.numberValue?.toDouble()
            BinaryValueKind.UINT64 -> unsignedLongValue == other.unsignedLongValue
            BinaryValueKind.STRING -> stringValue == other.stringValue
            BinaryValueKind.DATE -> dateEpochMillis == other.dateEpochMillis
            BinaryValueKind.UID -> uidValue == other.uidValue
            BinaryValueKind.BYTES -> {
                val a = bytesData
                val b = other.bytesData
                when {
                    a == null && b == null -> true
                    a == null || b == null -> false
                    else -> a.contentEquals(b)
                }
            }
            BinaryValueKind.ARRAY -> arrayElements == other.arrayElements
            BinaryValueKind.MAP, BinaryValueKind.OBJECT -> mapEntries == other.mapEntries
        }
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + (booleanValue?.hashCode() ?: 0)
        result = 31 * result + (numberValue?.toDouble()?.hashCode() ?: 0)
        result = 31 * result + (unsignedLongValue?.hashCode() ?: 0)
        result = 31 * result + (stringValue?.hashCode() ?: 0)
        result = 31 * result + (dateEpochMillis?.hashCode() ?: 0)
        result = 31 * result + (uidValue?.hashCode() ?: 0)
        result = 31 * result + (bytesData?.contentHashCode() ?: 0)
        result = 31 * result + arrayElements.hashCode()
        result = 31 * result + mapEntries.hashCode()
        return result
    }

    override fun toString(): String = BinaryObjectCodec.valueToJson(this)

    companion object {
        /**
         * Unix timestamp in milliseconds for Apple CoreData / `NSDate` reference date (`2001-01-01T00:00:00Z`).
         */
        const val APPLE_COREDATA_EPOCH_MILLIS: Long = 978307200_000L

        val Null: BinaryValue = BinaryValue(BinaryValueKind.NULL)

        fun ofBoolean(value: Boolean): BinaryValue =
            BinaryValue(BinaryValueKind.BOOLEAN, booleanValue = value)

        fun ofByte(value: Byte): BinaryValue =
            BinaryValue(BinaryValueKind.INT8, numberValue = value)

        fun ofInt8(value: Byte): BinaryValue = ofByte(value)

        fun ofShort(value: Short): BinaryValue =
            BinaryValue(BinaryValueKind.INT16, numberValue = value)

        fun ofInt16(value: Short): BinaryValue = ofShort(value)

        fun ofInt(value: Int): BinaryValue =
            BinaryValue(BinaryValueKind.INT32, numberValue = value)

        fun ofInt32(value: Int): BinaryValue = ofInt(value)

        fun ofLong(value: Long): BinaryValue =
            BinaryValue(BinaryValueKind.INT64, numberValue = value)

        fun ofInt64(value: Long): BinaryValue = ofLong(value)

        fun ofULong(value: ULong): BinaryValue =
            BinaryValue(BinaryValueKind.UINT64, unsignedLongValue = value)

        fun ofUInt64(value: ULong): BinaryValue = ofULong(value)

        fun ofFloat(value: Float): BinaryValue =
            BinaryValue(BinaryValueKind.FLOAT32, numberValue = value)

        fun ofFloat32(value: Float): BinaryValue = ofFloat(value)

        fun ofDouble(value: Double): BinaryValue =
            BinaryValue(BinaryValueKind.FLOAT64, numberValue = value)

        fun ofFloat64(value: Double): BinaryValue = ofDouble(value)

        fun ofNumber(value: Number): BinaryValue = classifyNumberToBinaryValue(value)

        fun ofString(value: String): BinaryValue =
            BinaryValue(BinaryValueKind.STRING, stringValue = value)

        fun ofBytes(value: ByteArray): BinaryValue =
            BinaryValue(BinaryValueKind.BYTES, bytes = value)

        fun ofBuffer(buffer: KNodeBuffer): BinaryValue =
            BinaryValue(BinaryValueKind.BYTES, bytes = buffer.toByteArray())

        fun ofDate(epochMillis: Long): BinaryValue =
            BinaryValue(BinaryValueKind.DATE, dateEpochMillis = epochMillis)

        fun ofCoreDataSeconds(secondsSince2001: Double): BinaryValue {
            val epochMs = APPLE_COREDATA_EPOCH_MILLIS + (secondsSince2001 * 1000.0).toLong()
            return ofDate(epochMs)
        }

        fun ofUid(uid: ULong): BinaryValue =
            BinaryValue(BinaryValueKind.UID, uidValue = uid)

        fun ofUid(uid: Long): BinaryValue = ofUid(uid.toULong())

        fun ofArray(elements: List<BinaryValue>): BinaryValue =
            BinaryValue(BinaryValueKind.ARRAY, arrayElements = elements.toList())

        fun ofMap(entries: Map<String, BinaryValue>): BinaryValue =
            BinaryValue(BinaryValueKind.MAP, mapEntries = LinkedHashMap(entries))

        fun ofObject(fields: Map<String, BinaryValue>): BinaryValue =
            BinaryValue(BinaryValueKind.OBJECT, mapEntries = LinkedHashMap(fields))

        fun fromAny(value: Any?): BinaryValue = BinaryObjectCodec.toValue(value)
    }
}
