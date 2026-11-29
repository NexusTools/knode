package com.nexustools.knode.mysql

/**
 * Represents a single decoded row from either a MySQL Text ResultSet or Binary Prepared ResultSet.
 */
class MysqlRow(
    val columns: List<MysqlColumnDefinition>,
    val values: List<Any?>
) {
    private val nameIndex: Map<String, Int> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = linkedMapOf<String, Int>()
        for (i in columns.indices) {
            val name = columns[i].name
            if (name !in map) map[name] = i
        }
        map
    }

    val size: Int get() = values.size

    operator fun get(index: Int): Any? = values[index]

    operator fun get(column: String): Any? {
        val idx = resolveIndex(column)
        return values[idx]
    }

    fun isNull(index: Int): Boolean = values[index] == null

    fun isNull(column: String): Boolean = this[column] == null

    fun getString(index: Int): String? = when (val v = values[index]) {
        null -> null
        is String -> v
        is ByteArray -> v.decodeToString()
        else -> v.toString()
    }

    fun getString(column: String): String? = getString(resolveIndex(column))

    fun getInt(index: Int): Int? = when (val v = values[index]) {
        null -> null
        is Int -> v
        is Number -> v.toInt()
        is String -> v.toIntOrNull()
        is Boolean -> if (v) 1 else 0
        else -> null
    }

    fun getInt(column: String): Int? = getInt(resolveIndex(column))

    fun getLong(index: Int): Long? = when (val v = values[index]) {
        null -> null
        is Long -> v
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        is Boolean -> if (v) 1L else 0L
        else -> null
    }

    fun getLong(column: String): Long? = getLong(resolveIndex(column))

    fun getFloat(index: Int): Float? = when (val v = values[index]) {
        null -> null
        is Float -> v
        is Number -> v.toFloat()
        is String -> v.toFloatOrNull()
        else -> null
    }

    fun getFloat(column: String): Float? = getFloat(resolveIndex(column))

    fun getDouble(index: Int): Double? = when (val v = values[index]) {
        null -> null
        is Double -> v
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }

    fun getDouble(column: String): Double? = getDouble(resolveIndex(column))

    fun getBoolean(index: Int): Boolean? = when (val v = values[index]) {
        null -> null
        is Boolean -> v
        is Number -> v.toLong() != 0L
        is String -> v != "0" && v.lowercase() != "false"
        is ByteArray -> v.any { it.toInt() != 0 }
        else -> null
    }

    fun getBoolean(column: String): Boolean? = getBoolean(resolveIndex(column))

    fun getBytes(index: Int): ByteArray? = when (val v = values[index]) {
        null -> null
        is ByteArray -> v
        is String -> v.encodeToByteArray()
        else -> v.toString().encodeToByteArray()
    }

    fun getBytes(column: String): ByteArray? = getBytes(resolveIndex(column))

    fun toMap(): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        for (i in columns.indices) {
            out[columns[i].name] = values.getOrNull(i)
        }
        return out
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MysqlRow) return false
        if (columns != other.columns || values.size != other.values.size) return false
        for (i in values.indices) {
            val a = values[i]
            val b = other.values[i]
            if (a is ByteArray && b is ByteArray) {
                if (!a.contentEquals(b)) return false
            } else if (a != b) {
                return false
            }
        }
        return true
    }

    override fun hashCode(): Int {
        var result = columns.hashCode()
        for (v in values) {
            result = 31 * result + if (v is ByteArray) v.contentHashCode() else (v?.hashCode() ?: 0)
        }
        return result
    }

    override fun toString(): String = "MysqlRow(${toMap()})"

    private fun resolveIndex(column: String): Int {
        nameIndex[column]?.let { return it }
        for (i in columns.indices) {
            if (columns[i].name.equals(column, ignoreCase = true)) return i
        }
        throw MysqlException("Unknown column '$column' in MySQL result row")
    }
}
