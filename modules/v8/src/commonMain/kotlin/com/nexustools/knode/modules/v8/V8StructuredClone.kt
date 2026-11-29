package com.nexustools.knode.modules.v8

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException

/**
 * V8-format binary Structured Clone encoder and decoder supporting primitives, buffers,
 * typed arrays, collections, pairs/triples, regexes, exceptions, and cyclic object graphs.
 */
object V8StructuredClone {
    private const val HEADER_TAG: Byte = 0xFF.toByte()
    private const val FORMAT_VERSION: Byte = 15

    private const val TAG_NULL: Byte = 0x00
    private const val TAG_UNIT: Byte = 0x01
    private const val TAG_FALSE: Byte = 0x02
    private const val TAG_TRUE: Byte = 0x03
    private const val TAG_BYTE: Byte = 0x04
    private const val TAG_SHORT: Byte = 0x05
    private const val TAG_INT: Byte = 0x06
    private const val TAG_LONG: Byte = 0x07
    private const val TAG_FLOAT: Byte = 0x08
    private const val TAG_DOUBLE: Byte = 0x09
    private const val TAG_CHAR: Byte = 0x0A
    private const val TAG_STRING: Byte = 0x0B
    private const val TAG_BUFFER: Byte = 0x0C
    private const val TAG_BYTE_ARRAY: Byte = 0x0D
    private const val TAG_INT_ARRAY: Byte = 0x0E
    private const val TAG_LONG_ARRAY: Byte = 0x0F
    private const val TAG_DOUBLE_ARRAY: Byte = 0x10
    private const val TAG_LIST: Byte = 0x11
    private const val TAG_SET: Byte = 0x12
    private const val TAG_MAP: Byte = 0x13
    private const val TAG_PAIR: Byte = 0x14
    private const val TAG_TRIPLE: Byte = 0x15
    private const val TAG_REGEX: Byte = 0x16
    private const val TAG_EXCEPTION: Byte = 0x17
    private const val TAG_OBJECT_REF: Byte = 0x18

    fun serialize(value: Any?): KNodeBuffer {
        val out = ByteWriter()
        out.writeByte(HEADER_TAG)
        out.writeByte(FORMAT_VERSION)
        val seen = mutableListOf<Pair<Any, Int>>()
        writeValue(value, out, seen)
        return KNodeBuffer.from(out.toByteArray())
    }

    fun deserialize(buffer: KNodeBuffer): Any? {
        val reader = ByteReader(buffer)
        if (reader.remaining() < 2) {
            throw KNodeException(
                message = "Unable to deserialize cloned data: truncated header",
                code = "ERR_V8_DESERIALIZATION_FAILED"
            )
        }
        val tag = reader.readByte()
        val version = reader.readByte()
        if (tag != HEADER_TAG || version != FORMAT_VERSION) {
            throw KNodeException(
                message = "Unable to deserialize cloned data: invalid header tag or version",
                code = "ERR_V8_DESERIALIZATION_FAILED"
            )
        }
        val objects = mutableListOf<Any>()
        return readValue(reader, objects)
    }

    private fun writeValue(
        value: Any?,
        out: ByteWriter,
        seen: MutableList<Pair<Any, Int>>
    ) {
        when (value) {
            null -> out.writeByte(TAG_NULL)
            is Unit -> out.writeByte(TAG_UNIT)
            is Boolean -> out.writeByte(if (value) TAG_TRUE else TAG_FALSE)
            is Long -> {
                out.writeByte(TAG_LONG)
                out.writeInt64(value)
            }
            is Double -> {
                out.writeByte(TAG_DOUBLE)
                out.writeInt64(value.toRawBits())
            }
            is Float -> {
                out.writeByte(TAG_FLOAT)
                out.writeInt32(value.toRawBits())
            }
            is Int -> {
                out.writeByte(TAG_INT)
                out.writeVarUint(zigZagEncode(value.toLong()))
            }
            is Short -> {
                out.writeByte(TAG_SHORT)
                out.writeInt16(value.toInt())
            }
            is Byte -> {
                out.writeByte(TAG_BYTE)
                out.writeByte(value)
            }
            is Char -> {
                out.writeByte(TAG_CHAR)
                out.writeInt16(value.code)
            }
            is String -> {
                out.writeByte(TAG_STRING)
                val bytes = value.encodeToByteArray()
                out.writeVarUint(bytes.size.toLong())
                out.writeBytes(bytes)
            }
            is KNodeBuffer -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_BUFFER)
                out.writeVarUint(value.length.toLong())
                out.writeBytes(value.toByteArray())
            }
            is ByteArray -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_BYTE_ARRAY)
                out.writeVarUint(value.size.toLong())
                out.writeBytes(value)
            }
            is IntArray -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_INT_ARRAY)
                out.writeVarUint(value.size.toLong())
                for (item in value) out.writeInt32(item)
            }
            is LongArray -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_LONG_ARRAY)
                out.writeVarUint(value.size.toLong())
                for (item in value) out.writeInt64(item)
            }
            is DoubleArray -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_DOUBLE_ARRAY)
                out.writeVarUint(value.size.toLong())
                for (item in value) out.writeInt64(item.toRawBits())
            }
            is List<*> -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_LIST)
                out.writeVarUint(value.size.toLong())
                for (item in value) writeValue(item, out, seen)
            }
            is Set<*> -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_SET)
                out.writeVarUint(value.size.toLong())
                for (item in value) writeValue(item, out, seen)
            }
            is Map<*, *> -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_MAP)
                out.writeVarUint(value.size.toLong())
                for ((k, v) in value) {
                    writeValue(k, out, seen)
                    writeValue(v, out, seen)
                }
            }
            is Pair<*, *> -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_PAIR)
                writeValue(value.first, out, seen)
                writeValue(value.second, out, seen)
            }
            is Triple<*, *, *> -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_TRIPLE)
                writeValue(value.first, out, seen)
                writeValue(value.second, out, seen)
                writeValue(value.third, out, seen)
            }
            is Regex -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_REGEX)
                val pBytes = value.pattern.encodeToByteArray()
                out.writeVarUint(pBytes.size.toLong())
                out.writeBytes(pBytes)
                var flagsMask = 0
                if (RegexOption.IGNORE_CASE in value.options) flagsMask = flagsMask or 1
                if (RegexOption.MULTILINE in value.options) flagsMask = flagsMask or 2
                out.writeByte(flagsMask.toByte())
            }
            is Throwable -> {
                if (tryWriteObjectRef(value, out, seen)) return
                out.writeByte(TAG_EXCEPTION)
                val msgBytes = (value.message ?: "").encodeToByteArray()
                out.writeVarUint(msgBytes.size.toLong())
                out.writeBytes(msgBytes)
                val codeStr = (value as? KNodeException)?.code.orEmpty()
                val codeBytes = codeStr.encodeToByteArray()
                out.writeVarUint(codeBytes.size.toLong())
                out.writeBytes(codeBytes)
            }
            else -> {
                throw KNodeException(
                    message = "${value::class.simpleName ?: "Value"} could not be cloned.",
                    code = "ERR_DATA_CLONE"
                )
            }
        }
    }

    private fun tryWriteObjectRef(
        obj: Any,
        out: ByteWriter,
        seen: MutableList<Pair<Any, Int>>
    ): Boolean {
        for ((existing, id) in seen) {
            if (existing === obj) {
                out.writeByte(TAG_OBJECT_REF)
                out.writeVarUint(id.toLong())
                return true
            }
        }
        seen.add(obj to seen.size)
        return false
    }

    private fun readValue(reader: ByteReader, objects: MutableList<Any>): Any? {
        val tag = reader.readByte()
        return when (tag) {
            TAG_NULL -> null
            TAG_UNIT -> Unit
            TAG_FALSE -> false
            TAG_TRUE -> true
            TAG_BYTE -> reader.readByte()
            TAG_SHORT -> reader.readInt16().toShort()
            TAG_INT -> zigZagDecode(reader.readVarUint()).toInt()
            TAG_LONG -> reader.readInt64()
            TAG_FLOAT -> Float.fromBits(reader.readInt32())
            TAG_DOUBLE -> Double.fromBits(reader.readInt64())
            TAG_CHAR -> (reader.readInt16() and 0xFFFF).toChar()
            TAG_STRING -> {
                val len = reader.readLength()
                reader.readBytes(len).decodeToString()
            }
            TAG_BUFFER -> {
                val len = reader.readLength()
                val buf = KNodeBuffer.from(reader.readBytes(len))
                objects.add(buf)
                buf
            }
            TAG_BYTE_ARRAY -> {
                val len = reader.readLength()
                val arr = reader.readBytes(len)
                objects.add(arr)
                arr
            }
            TAG_INT_ARRAY -> {
                val len = reader.readLength()
                val arr = IntArray(len) { reader.readInt32() }
                objects.add(arr)
                arr
            }
            TAG_LONG_ARRAY -> {
                val len = reader.readLength()
                val arr = LongArray(len) { reader.readInt64() }
                objects.add(arr)
                arr
            }
            TAG_DOUBLE_ARRAY -> {
                val len = reader.readLength()
                val arr = DoubleArray(len) { Double.fromBits(reader.readInt64()) }
                objects.add(arr)
                arr
            }
            TAG_LIST -> {
                val len = reader.readLength()
                val list = ArrayList<Any?>(len)
                objects.add(list)
                for (i in 0 until len) {
                    list.add(readValue(reader, objects))
                }
                list
            }
            TAG_SET -> {
                val len = reader.readLength()
                val set = LinkedHashSet<Any?>()
                objects.add(set)
                for (i in 0 until len) {
                    set.add(readValue(reader, objects))
                }
                set
            }
            TAG_MAP -> {
                val len = reader.readLength()
                val map = LinkedHashMap<Any?, Any?>()
                objects.add(map)
                for (i in 0 until len) {
                    val k = readValue(reader, objects)
                    val v = readValue(reader, objects)
                    map[k] = v
                }
                map
            }
            TAG_PAIR -> {
                val slot = objects.size
                objects.add(Unit)
                val first = readValue(reader, objects)
                val second = readValue(reader, objects)
                val pair = first to second
                objects[slot] = pair
                pair
            }
            TAG_TRIPLE -> {
                val slot = objects.size
                objects.add(Unit)
                val first = readValue(reader, objects)
                val second = readValue(reader, objects)
                val third = readValue(reader, objects)
                val triple = Triple(first, second, third)
                objects[slot] = triple
                triple
            }
            TAG_REGEX -> {
                val len = reader.readLength()
                val pattern = reader.readBytes(len).decodeToString()
                val flagsMask = reader.readByte().toInt() and 0xFF
                val opts = mutableSetOf<RegexOption>()
                if ((flagsMask and 1) != 0) opts.add(RegexOption.IGNORE_CASE)
                if ((flagsMask and 2) != 0) opts.add(RegexOption.MULTILINE)
                val regex = Regex(pattern, opts)
                objects.add(regex)
                regex
            }
            TAG_EXCEPTION -> {
                val msgLen = reader.readLength()
                val msg = reader.readBytes(msgLen).decodeToString()
                val codeLen = reader.readLength()
                val code = reader.readBytes(codeLen).decodeToString().ifEmpty { null }
                val ex = KNodeException(message = msg, code = code)
                objects.add(ex)
                ex
            }
            TAG_OBJECT_REF -> {
                val id = reader.readLength()
                if (id !in objects.indices) {
                    throw KNodeException(
                        message = "Invalid object reference ID $id in serialized V8 buffer",
                        code = "ERR_V8_DESERIALIZATION_FAILED"
                    )
                }
                objects[id]
            }
            else -> throw KNodeException(
                message = "Unknown V8 structured clone tag: 0x${(tag.toInt() and 0xFF).toString(16)}",
                code = "ERR_V8_DESERIALIZATION_FAILED"
            )
        }
    }

    private fun zigZagEncode(v: Long): Long = (v shl 1) xor (v shr 63)

    private fun zigZagDecode(v: Long): Long = (v ushr 1) xor -(v and 1L)

    private class ByteWriter {
        private val bytes = ArrayList<Byte>(64)

        fun writeByte(b: Byte) {
            bytes.add(b)
        }

        fun writeBytes(arr: ByteArray) {
            for (b in arr) bytes.add(b)
        }

        fun writeInt16(v: Int) {
            bytes.add((v and 0xFF).toByte())
            bytes.add(((v ushr 8) and 0xFF).toByte())
        }

        fun writeInt32(v: Int) {
            bytes.add((v and 0xFF).toByte())
            bytes.add(((v ushr 8) and 0xFF).toByte())
            bytes.add(((v ushr 16) and 0xFF).toByte())
            bytes.add(((v ushr 24) and 0xFF).toByte())
        }

        fun writeInt64(v: Long) {
            for (shift in 0 until 64 step 8) {
                bytes.add(((v ushr shift) and 0xFFL).toByte())
            }
        }

        fun writeVarUint(value: Long) {
            var v = value
            while ((v and -0x80L) != 0L) {
                bytes.add(((v and 0x7FL) or 0x80L).toByte())
                v = v ushr 7
            }
            bytes.add((v and 0x7FL).toByte())
        }

        fun toByteArray(): ByteArray = bytes.toByteArray()
    }

    private class ByteReader(private val buf: KNodeBuffer) {
        private var pos: Int = 0

        fun remaining(): Int = buf.length - pos

        fun readByte(): Byte {
            if (pos >= buf.length) {
                throw KNodeException("Unexpected end of V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            return buf[pos++]
        }

        fun readBytes(count: Int): ByteArray {
            if (count < 0 || pos + count > buf.length) {
                throw KNodeException("Unexpected end of V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            val arr = ByteArray(count) { i -> buf[pos + i] }
            pos += count
            return arr
        }

        fun readInt16(): Int {
            if (pos + 2 > buf.length) {
                throw KNodeException("Unexpected end of V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            val b0 = buf[pos++].toInt() and 0xFF
            val b1 = buf[pos++].toInt() and 0xFF
            return b0 or (b1 shl 8)
        }

        fun readInt32(): Int {
            if (pos + 4 > buf.length) {
                throw KNodeException("Unexpected end of V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            var res = 0
            for (shift in 0 until 32 step 8) {
                res = res or ((buf[pos++].toInt() and 0xFF) shl shift)
            }
            return res
        }

        fun readInt64(): Long {
            if (pos + 8 > buf.length) {
                throw KNodeException("Unexpected end of V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            var res = 0L
            for (shift in 0 until 64 step 8) {
                res = res or ((buf[pos++].toLong() and 0xFFL) shl shift)
            }
            return res
        }

        fun readVarUint(): Long {
            var res = 0L
            var shift = 0
            while (shift < 64) {
                val b = readByte().toInt() and 0xFF
                res = res or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return res
                shift += 7
            }
            throw KNodeException("Malformed varint in V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
        }

        fun readLength(): Int {
            val raw = readVarUint()
            if (raw < 0L || raw > Int.MAX_VALUE.toLong()) {
                throw KNodeException("Invalid length in V8 serialized buffer", code = "ERR_V8_DESERIALIZATION_FAILED")
            }
            return raw.toInt()
        }
    }
}
