package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise
import kotlin.reflect.KClass

/**
 * Cross-platform Apple Binary Property List (`bplist00`) and XML Property List (`<plist version="1.0">`)
 * encoder and decoder supporting standard types (`Null`, `Boolean`, exact-width integers + `0x14` 16-byte UInt64,
 * `Float`/`Double`, `NSData`, ASCII/UTF-16BE strings, `Array`, `Dict`), plus Apple CoreData `Date` (`0x33`)
 * and `CFKeyedArchiver` `UID` (`0x8n`) markers.
 */
object BinaryPlist {

    const val MAGIC_HEADER: String = "bplist00"

    private val HEADER_BYTES: ByteArray = byteArrayOf(
        0x62, 0x70, 0x6C, 0x69, 0x73, 0x74, 0x30, 0x30
    )

    fun isBinaryPlist(bytes: ByteArray): Boolean {
        if (bytes.size < 40) return false
        for (i in 0 until 8) {
            if (bytes[i] != HEADER_BYTES[i]) return false
        }
        return true
    }

    fun isBinaryPlist(buffer: ByteBuffer): Boolean {
        if (buffer.size < 40) return false
        for (i in 0 until 8) {
            if (buffer.readByte(i) != HEADER_BYTES[i]) return false
        }
        return true
    }

    fun isBinaryPlist(buffer: KNodeBuffer): Boolean =
        isBinaryPlist(ByteBuffer.wrap(buffer, ByteOrder.BIG_ENDIAN))

    fun isXmlPlist(text: String): Boolean {
        val trimmed = text.trimStart()
        return trimmed.startsWith("<plist") ||
            (trimmed.startsWith("<?xml") && trimmed.contains("<plist"))
    }

    fun isXmlPlist(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val probeLen = minOf(bytes.size, 512)
        val header = bytes.decodeToString(0, probeLen)
        return isXmlPlist(header)
    }

    fun encodeValue(value: BinaryValue, out: WritableByteBuffer) {
        val objects = ArrayList<PlistNode>()
        flattenValue(value, objects)

        val numObjects = objects.size
        val objectRefSize = when {
            numObjects < 256 -> 1
            numObjects < 65536 -> 2
            else -> 4
        }

        val baseOffset = out.bytesWritten
        out.writeBytes(HEADER_BYTES)

        val offsets = IntArray(numObjects)
        for (i in 0 until numObjects) {
            offsets[i] = (out.bytesWritten - baseOffset).toInt()
            writePlistNode(out, objects[i], objectRefSize)
        }

        val offsetTableStart = (out.bytesWritten - baseOffset).toInt()
        val maxOffset = if (numObjects > 0) offsets.maxOrNull() ?: 0 else 0
        val offsetIntSize = when {
            maxOffset < 256 -> 1
            maxOffset < 65536 -> 2
            else -> 4
        }

        for (offset in offsets) {
            out.writeUnsignedInt(offset, offsetIntSize, ByteOrder.BIG_ENDIAN)
        }

        repeat(6) { out.writeByte(0) }
        out.writeByte(offsetIntSize.toByte())
        out.writeByte(objectRefSize.toByte())
        out.writeLong(numObjects.toLong(), ByteOrder.BIG_ENDIAN)
        out.writeLong(0L, ByteOrder.BIG_ENDIAN)
        out.writeLong(offsetTableStart.toLong(), ByteOrder.BIG_ENDIAN)
    }

    fun encode(value: Any?, out: WritableByteBuffer) {
        encodeValue(BinaryObjectCodec.toValue(value), out)
    }

    fun encodeValue(value: BinaryValue): ByteArray =
        WritableByteBuffer(initialCapacity = 128, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toByteArray()

    fun encodeValueToBuffer(value: BinaryValue): ByteBuffer =
        WritableByteBuffer(initialCapacity = 128, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toByteBuffer()

    fun encodeValueToKNodeBuffer(value: BinaryValue): KNodeBuffer =
        WritableByteBuffer(initialCapacity = 128, byteOrder = ByteOrder.BIG_ENDIAN)
            .also { encodeValue(value, it) }
            .toKNodeBuffer()

    fun encode(value: Any?): ByteArray =
        encodeValue(BinaryObjectCodec.toValue(value))

    fun encodeToBuffer(value: Any?): ByteBuffer =
        encodeValueToBuffer(BinaryObjectCodec.toValue(value))

    fun encodeToKNodeBuffer(value: Any?): KNodeBuffer =
        encodeValueToKNodeBuffer(BinaryObjectCodec.toValue(value))

    fun encodeValuePromise(
        value: BinaryValue,
        writable: KNodeWritable,
        endStream: Boolean = false
    ): KNodePromise<Unit> {
        val buf = encodeValueToKNodeBuffer(value)
        return if (endStream) {
            writable.end(buf)
        } else {
            writable.write(buf)
            writable.flush()
        }
    }

    fun encodePromise(
        value: Any?,
        writable: KNodeWritable,
        endStream: Boolean = false
    ): KNodePromise<Unit> = encodeValuePromise(BinaryObjectCodec.toValue(value), writable, endStream)

    suspend fun encodeValueAsync(
        value: BinaryValue,
        writable: KNodeWritable,
        endStream: Boolean = false
    ) {
        encodeValuePromise(value, writable, endStream).await()
    }

    suspend fun encodeAsync(
        value: Any?,
        writable: KNodeWritable,
        endStream: Boolean = false
    ) {
        encodePromise(value, writable, endStream).await()
    }

    fun <T : Any> encodeDataClass(value: T, targetClass: KClass<T>): ByteArray {
        val bv = BinaryCodecRegistry.encode(value, targetClass)
            ?: BinaryObjectCodec.toValue(value)
        return encodeValue(bv)
    }

    inline fun <reified T : Any> encodeDataClass(value: T): ByteArray =
        encodeDataClass(value, T::class)

    fun <T : Any> decodeDataClass(bytes: ByteArray, targetClass: KClass<T>): T? {
        val bv = decodeValueOrNull(bytes) ?: return null
        if (bv.isNull) return null
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue = null)
    }

    inline fun <reified T : Any> decodeDataClass(bytes: ByteArray): T? =
        decodeDataClass(bytes, T::class)

    fun decodeValueOrNull(bytes: ByteArray): BinaryValue? {
        if (!isBinaryPlist(bytes)) return null
        return decodeValueOrNull(ByteBuffer.wrap(bytes, byteOrder = ByteOrder.BIG_ENDIAN))
    }

    fun decodeValueOrNull(buffer: KNodeBuffer): BinaryValue? {
        if (!isBinaryPlist(buffer)) return null
        return decodeValueOrNull(ByteBuffer.wrap(buffer, ByteOrder.BIG_ENDIAN))
    }

    fun decodeValueOrNull(buffer: ByteBuffer): BinaryValue? {
        if (!isBinaryPlist(buffer)) return null
        return try {
            val trailerPos = buffer.size - 32
            if (trailerPos < 8) return null
            val offsetIntSize = buffer.readUByte(trailerPos + 6).toInt()
            val objectRefSize = buffer.readUByte(trailerPos + 7).toInt()
            val numObjectsLong = buffer.readLong(trailerPos + 8, ByteOrder.BIG_ENDIAN)
            val topObjectIndexLong = buffer.readLong(trailerPos + 16, ByteOrder.BIG_ENDIAN)
            val offsetTableStartLong = buffer.readLong(trailerPos + 24, ByteOrder.BIG_ENDIAN)

            if (offsetIntSize !in setOf(1, 2, 4, 8) || objectRefSize !in setOf(1, 2, 4, 8)) {
                return null
            }
            if (offsetTableStartLong < 8L || offsetTableStartLong >= trailerPos.toLong()) {
                return null
            }
            val maxOffsets = (trailerPos.toLong() - offsetTableStartLong) / offsetIntSize.toLong()
            if (numObjectsLong <= 0L || numObjectsLong > maxOffsets || numObjectsLong > Int.MAX_VALUE.toLong()) {
                return null
            }
            val numObjects = numObjectsLong.toInt()
            val offsetTableStart = offsetTableStartLong.toInt()
            if (topObjectIndexLong !in 0L until numObjectsLong) {
                return null
            }

            val offsets = IntArray(numObjects)
            for (i in 0 until numObjects) {
                val pos = offsetTableStart + i * offsetIntSize
                val objOffset = readUnsignedLong(buffer, pos, offsetIntSize)
                if (objOffset < 8L || objOffset >= offsetTableStartLong) {
                    return null
                }
                offsets[i] = objOffset.toInt()
            }

            decodeObjectAtIndexOrNull(
                buffer = buffer,
                offsets = offsets,
                offsetTableStart = offsetTableStart,
                objectRefSize = objectRefSize,
                index = topObjectIndexLong.toInt(),
                visiting = mutableSetOf()
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeValue(bytes: ByteArray): BinaryValue =
        decodeValueOrNull(bytes) ?: BinaryValue.Null

    fun decodeValue(buffer: ByteBuffer): BinaryValue =
        decodeValueOrNull(buffer) ?: BinaryValue.Null

    fun decodeValue(buffer: KNodeBuffer): BinaryValue =
        decodeValueOrNull(buffer) ?: BinaryValue.Null

    fun decode(bytes: ByteArray): Any? = decodeValue(bytes).toPlainValue()

    fun decode(buffer: ByteBuffer): Any? = decodeValue(buffer).toPlainValue()

    fun decode(buffer: KNodeBuffer): Any? = decodeValue(buffer).toPlainValue()

    fun <T : Any> decodeAs(
        bytes: ByteArray,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val bv = decodeValueOrNull(bytes) ?: return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    fun <T : Any> decodeAs(
        buffer: ByteBuffer,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val bv = decodeValueOrNull(buffer) ?: return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    inline fun <reified T : Any> decodeAs(bytes: ByteArray, defaultValue: T? = null): T? =
        decodeAs(bytes, T::class, defaultValue)

    inline fun <reified T : Any> decodeAs(buffer: ByteBuffer, defaultValue: T? = null): T? =
        decodeAs(buffer, T::class, defaultValue)

    fun decodeValuePromise(readable: KNodeReadable): KNodePromise<BinaryValue> =
        readable.readAll().then { buf -> decodeAuto(buf.toByteArray()) }

    fun decodePromise(readable: KNodeReadable): KNodePromise<Any?> =
        decodeValuePromise(readable).then { it.toPlainValue() }

    suspend fun decodeValue(readable: KNodeReadable): BinaryValue =
        decodeValuePromise(readable).await()

    suspend fun decode(readable: KNodeReadable): Any? =
        decodeValue(readable).toPlainValue()

    suspend fun <T : Any> decodeAs(
        readable: KNodeReadable,
        targetClass: KClass<T>,
        defaultValue: T? = null
    ): T? {
        val buf = readable.readAll().await()
        val bv = decodeAutoOrNull(buf.toByteArray()) ?: return defaultValue
        if (bv.isNull) return defaultValue
        return BinaryObjectCodec.fromValue(bv, targetClass, defaultValue)
    }

    suspend inline fun <reified T : Any> decodeAs(
        readable: KNodeReadable,
        defaultValue: T? = null
    ): T? = decodeAs(readable, T::class, defaultValue)

    /**
     * Automatically detects binary (`bplist00`) or Apple XML (`<plist>`) encoding and decodes.
     */
    fun decodeAutoOrNull(bytes: ByteArray): BinaryValue? = when {
        isBinaryPlist(bytes) -> decodeValueOrNull(bytes)
        isXmlPlist(bytes) -> decodeXmlOrNull(bytes.decodeToString())
        else -> null
    }

    fun decodeAuto(bytes: ByteArray): BinaryValue =
        decodeAutoOrNull(bytes) ?: BinaryValue.Null

    /**
     * Serializes a [BinaryValue] tree to Apple XML Property List (`<plist version="1.0">`) text.
     */
    fun encodeXmlValue(value: BinaryValue, prettyIndent: Int = 0): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n")
        sb.append("<plist version=\"1.0\">\n")
        appendXmlNode(sb, value, depth = 1, indentSize = prettyIndent.coerceAtLeast(0))
        sb.append("</plist>\n")
        return sb.toString()
    }

    fun encodeXml(value: Any?, prettyIndent: Int = 2): String =
        encodeXmlValue(BinaryObjectCodec.toValue(value), prettyIndent)

    fun encodeXmlBytes(value: BinaryValue, prettyIndent: Int = 2): ByteArray =
        encodeXmlValue(value, prettyIndent).encodeToByteArray()

    /**
     * Strictly parses Apple XML Property List (`<plist>`) text into a [BinaryValue] tree.
     */
    fun decodeXmlOrNull(xml: String, convertCfUidDict: Boolean = true): BinaryValue? {
        val parser = XmlPlistParser(xml, convertCfUidDict)
        return try {
            parser.parseRoot()
        } catch (_: Throwable) {
            null
        }
    }

    fun decodeXml(xml: String, convertCfUidDict: Boolean = true): BinaryValue =
        decodeXmlOrNull(xml, convertCfUidDict) ?: BinaryValue.Null

    private sealed class PlistNode {
        data object NullNode : PlistNode()
        data class BoolNode(val value: Boolean) : PlistNode()
        data class IntNode(val value: Long, val byteCount: Int) : PlistNode()
        data class UInt64Node(val value: ULong) : PlistNode()
        data class FloatNode(val value: Float) : PlistNode()
        data class DoubleNode(val value: Double) : PlistNode()
        data class DateNode(val secondsSince2001: Double) : PlistNode()
        data class UidNode(val uid: ULong) : PlistNode()
        data class DataNode(val bytes: ByteArray) : PlistNode() {
            override fun equals(other: Any?): Boolean =
                this === other || (other is DataNode && bytes.contentEquals(other.bytes))
            override fun hashCode(): Int = bytes.contentHashCode()
        }
        data class StringNode(val value: String) : PlistNode()
        data class ArrayNode(val elementRefs: IntArray) : PlistNode()
        data class DictNode(val keyRefs: IntArray, val valueRefs: IntArray) : PlistNode()
    }

    private fun flattenValue(value: BinaryValue, out: MutableList<PlistNode>): Int {
        val myIndex = out.size
        out.add(PlistNode.NullNode)

        val node: PlistNode = when (value.kind) {
            BinaryValueKind.NULL -> PlistNode.NullNode
            BinaryValueKind.BOOLEAN -> PlistNode.BoolNode(value.booleanValue == true)
            BinaryValueKind.INT8 -> PlistNode.IntNode(value.asLong(), 1)
            BinaryValueKind.INT16 -> PlistNode.IntNode(value.asLong(), 2)
            BinaryValueKind.INT32 -> PlistNode.IntNode(value.asLong(), 4)
            BinaryValueKind.INT64 -> PlistNode.IntNode(value.asLong(), 8)
            BinaryValueKind.UINT64 -> {
                val u = value.unsignedLongValue ?: 0UL
                if (u <= Long.MAX_VALUE.toULong()) {
                    PlistNode.IntNode(u.toLong(), 8)
                } else {
                    PlistNode.UInt64Node(u)
                }
            }
            BinaryValueKind.FLOAT32 -> PlistNode.FloatNode(value.asFloat())
            BinaryValueKind.FLOAT64 -> PlistNode.DoubleNode(value.asDouble())
            BinaryValueKind.DATE -> {
                val epochMs = value.dateEpochMillis ?: 0L
                val secs = (epochMs - BinaryValue.APPLE_COREDATA_EPOCH_MILLIS).toDouble() / 1000.0
                PlistNode.DateNode(secs)
            }
            BinaryValueKind.UID -> PlistNode.UidNode(value.uidValue ?: 0UL)
            BinaryValueKind.STRING -> PlistNode.StringNode(value.stringValue ?: "")
            BinaryValueKind.BYTES -> PlistNode.DataNode(value.bytesOrNull() ?: ByteArray(0))
            BinaryValueKind.ARRAY -> {
                val refs = IntArray(value.arrayElements.size)
                for (i in value.arrayElements.indices) {
                    refs[i] = flattenValue(value.arrayElements[i], out)
                }
                PlistNode.ArrayNode(refs)
            }
            BinaryValueKind.MAP, BinaryValueKind.OBJECT -> {
                val size = value.mapEntries.size
                val keyRefs = IntArray(size)
                val valRefs = IntArray(size)
                var idx = 0
                for ((k, v) in value.mapEntries) {
                    val kIdx = out.size
                    out.add(PlistNode.StringNode(k))
                    keyRefs[idx] = kIdx
                    valRefs[idx] = flattenValue(v, out)
                    idx++
                }
                PlistNode.DictNode(keyRefs, valRefs)
            }
        }

        out[myIndex] = node
        return myIndex
    }

    private fun writePlistNode(out: WritableByteBuffer, node: PlistNode, objectRefSize: Int) {
        when (node) {
            is PlistNode.NullNode -> out.writeByte(0x00)
            is PlistNode.BoolNode -> out.writeByte(if (node.value) 0x09 else 0x08)
            is PlistNode.IntNode -> {
                when (node.byteCount) {
                    1 -> {
                        out.writeByte(0x10)
                        out.writeByte(node.value.toByte())
                    }
                    2 -> {
                        out.writeByte(0x11)
                        out.writeShort(node.value.toShort(), ByteOrder.BIG_ENDIAN)
                    }
                    4 -> {
                        out.writeByte(0x12)
                        out.writeInt(node.value.toInt(), ByteOrder.BIG_ENDIAN)
                    }
                    else -> {
                        out.writeByte(0x13)
                        out.writeLong(node.value, ByteOrder.BIG_ENDIAN)
                    }
                }
            }
            is PlistNode.UInt64Node -> {
                out.writeByte(0x14)
                out.writeLong(0L, ByteOrder.BIG_ENDIAN)
                out.writeULong(node.value, ByteOrder.BIG_ENDIAN)
            }
            is PlistNode.FloatNode -> {
                out.writeByte(0x22)
                out.writeFloat(node.value, ByteOrder.BIG_ENDIAN)
            }
            is PlistNode.DoubleNode -> {
                out.writeByte(0x23)
                out.writeDouble(node.value, ByteOrder.BIG_ENDIAN)
            }
            is PlistNode.DateNode -> {
                out.writeByte(0x33)
                out.writeDouble(node.secondsSince2001, ByteOrder.BIG_ENDIAN)
            }
            is PlistNode.UidNode -> {
                val u = node.uid
                val byteCount = when {
                    u <= 0xFFUL -> 1
                    u <= 0xFFFFUL -> 2
                    u <= 0xFFFFFFFFUL -> 4
                    else -> 8
                }
                out.writeByte((0x80 or (byteCount - 1)).toByte())
                for (i in (byteCount - 1) downTo 0) {
                    out.writeByte(((u shr (i * 8)) and 0xFFUL).toByte())
                }
            }
            is PlistNode.DataNode -> {
                writeMarkerAndLength(out, 0x40, node.bytes.size)
                if (node.bytes.isNotEmpty()) {
                    out.writeBytes(node.bytes, 0, node.bytes.size)
                }
            }
            is PlistNode.StringNode -> {
                val s = node.value
                val isAscii = s.all { it.code in 0..0x7F }
                if (isAscii) {
                    writeMarkerAndLength(out, 0x50, s.length)
                    out.writeString(s, "ascii")
                } else {
                    writeMarkerAndLength(out, 0x60, s.length)
                    out.writeString(s, "utf16be")
                }
            }
            is PlistNode.ArrayNode -> {
                writeMarkerAndLength(out, 0xA0, node.elementRefs.size)
                for (ref in node.elementRefs) {
                    out.writeUnsignedInt(ref, objectRefSize, ByteOrder.BIG_ENDIAN)
                }
            }
            is PlistNode.DictNode -> {
                writeMarkerAndLength(out, 0xD0, node.keyRefs.size)
                for (kRef in node.keyRefs) {
                    out.writeUnsignedInt(kRef, objectRefSize, ByteOrder.BIG_ENDIAN)
                }
                for (vRef in node.valueRefs) {
                    out.writeUnsignedInt(vRef, objectRefSize, ByteOrder.BIG_ENDIAN)
                }
            }
        }
    }

    private fun writeMarkerAndLength(out: WritableByteBuffer, highNibble: Int, count: Int) {
        if (count < 15) {
            out.writeByte((highNibble or count).toByte())
        } else {
            out.writeByte((highNibble or 0x0F).toByte())
            when {
                count < 256 -> {
                    out.writeByte(0x10)
                    out.writeByte(count.toByte())
                }
                count < 65536 -> {
                    out.writeByte(0x11)
                    out.writeShort(count.toShort(), ByteOrder.BIG_ENDIAN)
                }
                else -> {
                    out.writeByte(0x12)
                    out.writeInt(count, ByteOrder.BIG_ENDIAN)
                }
            }
        }
    }

    private fun decodeObjectAtIndexOrNull(
        buffer: ByteBuffer,
        offsets: IntArray,
        offsetTableStart: Int,
        objectRefSize: Int,
        index: Int,
        visiting: MutableSet<Int>
    ): BinaryValue? {
        if (index !in offsets.indices) return null
        if (!visiting.add(index)) return null

        try {
            val pos = offsets[index]
            if (pos < 8 || pos >= offsetTableStart) return null

            val marker = buffer.readUByte(pos).toInt()
            val high = marker and 0xF0
            val low = marker and 0x0F

            return when (high) {
                0x00 -> when (marker) {
                    0x00 -> BinaryValue.Null
                    0x08 -> BinaryValue.ofBoolean(false)
                    0x09 -> BinaryValue.ofBoolean(true)
                    else -> null
                }
                0x10 -> {
                    if (low > 4) return null
                    val byteCount = 1 shl low
                    val payloadPos = pos + 1
                    if (payloadPos + byteCount > offsetTableStart) return null
                    when (byteCount) {
                        1 -> BinaryValue.ofInt8(buffer.readByte(payloadPos))
                        2 -> BinaryValue.ofInt16(buffer.readShort(payloadPos, ByteOrder.BIG_ENDIAN))
                        4 -> BinaryValue.ofInt32(buffer.readInt(payloadPos, ByteOrder.BIG_ENDIAN))
                        8 -> BinaryValue.ofInt64(buffer.readLong(payloadPos, ByteOrder.BIG_ENDIAN))
                        16 -> {
                            val hi = buffer.readLong(payloadPos, ByteOrder.BIG_ENDIAN)
                            val lo = buffer.readULong(payloadPos + 8, ByteOrder.BIG_ENDIAN)
                            if (hi == 0L) BinaryValue.ofUInt64(lo) else BinaryValue.ofInt64(lo.toLong())
                        }
                        else -> null
                    }
                }
                0x20 -> {
                    if (low != 2 && low != 3) return null
                    val byteCount = 1 shl low
                    val payloadPos = pos + 1
                    if (payloadPos + byteCount > offsetTableStart) return null
                    when (low) {
                        2 -> BinaryValue.ofFloat32(buffer.readFloat(payloadPos, ByteOrder.BIG_ENDIAN))
                        3 -> BinaryValue.ofFloat64(buffer.readDouble(payloadPos, ByteOrder.BIG_ENDIAN))
                        else -> null
                    }
                }
                0x30 -> {
                    if (low != 3) return null
                    val payloadPos = pos + 1
                    if (payloadPos + 8 > offsetTableStart) return null
                    val secsSince2001 = buffer.readDouble(payloadPos, ByteOrder.BIG_ENDIAN)
                    BinaryValue.ofCoreDataSeconds(secsSince2001)
                }
                0x40 -> {
                    val (count, dataStart) = readLengthAndPayloadOffsetOrNull(buffer, pos, low, offsetTableStart)
                        ?: return null
                    if (count < 0 || dataStart.toLong() + count.toLong() > offsetTableStart.toLong()) return null
                    BinaryValue.ofBytes(buffer.toByteArray(dataStart, dataStart + count))
                }
                0x50 -> {
                    val (count, strStart) = readLengthAndPayloadOffsetOrNull(buffer, pos, low, offsetTableStart)
                        ?: return null
                    if (count < 0 || strStart.toLong() + count.toLong() > offsetTableStart.toLong()) return null
                    BinaryValue.ofString(buffer.toString("ascii", strStart, strStart + count))
                }
                0x60 -> {
                    val (charCount, strStart) = readLengthAndPayloadOffsetOrNull(buffer, pos, low, offsetTableStart)
                        ?: return null
                    if (charCount < 0 || strStart.toLong() + charCount.toLong() * 2L > offsetTableStart.toLong()) {
                        return null
                    }
                    BinaryValue.ofString(buffer.toString("utf16be", strStart, strStart + charCount * 2))
                }
                0x80 -> {
                    val byteCount = low + 1
                    if (byteCount !in 1..8) return null
                    val payloadPos = pos + 1
                    if (payloadPos + byteCount > offsetTableStart) return null
                    var uid = 0UL
                    for (i in 0 until byteCount) {
                        uid = (uid shl 8) or buffer.readUByte(payloadPos + i).toULong()
                    }
                    BinaryValue.ofUid(uid)
                }
                0xA0, 0xC0 -> {
                    val (count, refsStart) = readLengthAndPayloadOffsetOrNull(buffer, pos, low, offsetTableStart)
                        ?: return null
                    if (count < 0 || refsStart.toLong() + count.toLong() * objectRefSize.toLong() > offsetTableStart.toLong()) {
                        return null
                    }
                    val list = ArrayList<BinaryValue>(count)
                    for (i in 0 until count) {
                        val refPos = refsStart + i * objectRefSize
                        val childIdx = readUnsignedLong(buffer, refPos, objectRefSize)
                        if (childIdx !in 0L until offsets.size.toLong()) return null
                        val child = decodeObjectAtIndexOrNull(
                            buffer,
                            offsets,
                            offsetTableStart,
                            objectRefSize,
                            childIdx.toInt(),
                            visiting
                        ) ?: return null
                        list.add(child)
                    }
                    BinaryValue.ofArray(list)
                }
                0xD0 -> {
                    val (count, refsStart) = readLengthAndPayloadOffsetOrNull(buffer, pos, low, offsetTableStart)
                        ?: return null
                    val neededBytes = count.toLong() * 2L * objectRefSize.toLong()
                    if (count < 0 || refsStart.toLong() + neededBytes > offsetTableStart.toLong()) return null
                    val valRefsStart = refsStart + count * objectRefSize
                    val entries = LinkedHashMap<String, BinaryValue>(count)
                    for (i in 0 until count) {
                        val kIdx = readUnsignedLong(buffer, refsStart + i * objectRefSize, objectRefSize)
                        val vIdx = readUnsignedLong(buffer, valRefsStart + i * objectRefSize, objectRefSize)
                        if (kIdx !in 0L until offsets.size.toLong() || vIdx !in 0L until offsets.size.toLong()) {
                            return null
                        }
                        val keyElem = decodeObjectAtIndexOrNull(
                            buffer,
                            offsets,
                            offsetTableStart,
                            objectRefSize,
                            kIdx.toInt(),
                            visiting
                        ) ?: return null
                        if (!keyElem.isString) return null
                        val valElem = decodeObjectAtIndexOrNull(
                            buffer,
                            offsets,
                            offsetTableStart,
                            objectRefSize,
                            vIdx.toInt(),
                            visiting
                        ) ?: return null
                        entries[keyElem.stringValue ?: ""] = valElem
                    }
                    BinaryValue.ofObject(entries)
                }
                else -> null
            }
        } finally {
            visiting.remove(index)
        }
    }

    private fun readUnsignedLong(buffer: ByteBuffer, offset: Int, byteCount: Int): Long =
        when (byteCount) {
            8 -> buffer.readLong(offset, ByteOrder.BIG_ENDIAN)
            4 -> buffer.readUnsignedInt(offset, 4, ByteOrder.BIG_ENDIAN).toLong() and 0xFFFFFFFFL
            else -> buffer.readUnsignedInt(offset, byteCount, ByteOrder.BIG_ENDIAN).toLong()
        }

    private fun readLengthAndPayloadOffsetOrNull(
        buffer: ByteBuffer,
        markerPos: Int,
        lowNibble: Int,
        offsetTableStart: Int
    ): Pair<Int, Int>? {
        if (lowNibble < 0x0F) {
            val payloadPos = markerPos + 1
            if (payloadPos > offsetTableStart) return null
            return lowNibble to payloadPos
        }
        val intMarkerPos = markerPos + 1
        if (intMarkerPos >= offsetTableStart) return null
        val intMarker = buffer.readUByte(intMarkerPos).toInt()
        if ((intMarker and 0xF0) != 0x10) return null
        val intLow = intMarker and 0x0F
        if (intLow > 3) return null
        val byteCount = 1 shl intLow
        val countPos = intMarkerPos + 1
        if (countPos + byteCount > offsetTableStart) return null
        val countLong = readUnsignedLong(buffer, countPos, byteCount)
        if (countLong < 0L || countLong > Int.MAX_VALUE.toLong()) return null
        return countLong.toInt() to (countPos + byteCount)
    }

    private fun appendXmlNode(
        sb: StringBuilder,
        value: BinaryValue,
        depth: Int,
        indentSize: Int
    ) {
        val indent = if (indentSize > 0) " ".repeat(depth * indentSize) else ""
        val nl = if (indentSize > 0) "\n" else ""
        when (value.kind) {
            BinaryValueKind.NULL -> sb.append(indent).append("<string/>").append(nl)
            BinaryValueKind.BOOLEAN ->
                sb.append(indent).append(if (value.booleanValue == true) "<true/>" else "<false/>").append(nl)
            BinaryValueKind.INT8,
            BinaryValueKind.INT16,
            BinaryValueKind.INT32,
            BinaryValueKind.INT64 ->
                sb.append(indent).append("<integer>").append(value.asLong()).append("</integer>").append(nl)
            BinaryValueKind.UINT64 ->
                sb.append(indent).append("<integer>").append(value.unsignedLongValue ?: 0UL).append("</integer>").append(nl)
            BinaryValueKind.FLOAT32,
            BinaryValueKind.FLOAT64 ->
                sb.append(indent).append("<real>").append(value.asDouble()).append("</real>").append(nl)
            BinaryValueKind.DATE -> {
                val iso = formatIso8601Utc(value.dateEpochMillis ?: 0L)
                sb.append(indent).append("<date>").append(iso).append("</date>").append(nl)
            }
            BinaryValueKind.UID -> {
                sb.append(indent).append("<dict>").append(nl)
                val innerIndent = if (indentSize > 0) " ".repeat((depth + 1) * indentSize) else ""
                sb.append(innerIndent).append("<key>CF\$UID</key>").append(nl)
                sb.append(innerIndent).append("<integer>").append(value.uidValue ?: 0UL).append("</integer>").append(nl)
                sb.append(indent).append("</dict>").append(nl)
            }
            BinaryValueKind.STRING -> {
                sb.append(indent).append("<string>")
                appendXmlEscaped(sb, value.stringValue ?: "")
                sb.append("</string>").append(nl)
            }
            BinaryValueKind.BYTES -> {
                val b64 = ByteBuffer.wrap(value.bytesOrNull() ?: ByteArray(0)).toBase64()
                sb.append(indent).append("<data>").append(b64).append("</data>").append(nl)
            }
            BinaryValueKind.ARRAY -> {
                if (value.arrayElements.isEmpty()) {
                    sb.append(indent).append("<array/>").append(nl)
                } else {
                    sb.append(indent).append("<array>").append(nl)
                    for (item in value.arrayElements) {
                        appendXmlNode(sb, item, depth + 1, indentSize)
                    }
                    sb.append(indent).append("</array>").append(nl)
                }
            }
            BinaryValueKind.MAP, BinaryValueKind.OBJECT -> {
                if (value.mapEntries.isEmpty()) {
                    sb.append(indent).append("<dict/>").append(nl)
                } else {
                    sb.append(indent).append("<dict>").append(nl)
                    val innerIndent = if (indentSize > 0) " ".repeat((depth + 1) * indentSize) else ""
                    for ((k, v) in value.mapEntries) {
                        sb.append(innerIndent).append("<key>")
                        appendXmlEscaped(sb, k)
                        sb.append("</key>").append(nl)
                        appendXmlNode(sb, v, depth + 1, indentSize)
                    }
                    sb.append(indent).append("</dict>").append(nl)
                }
            }
        }
    }

    private fun appendXmlEscaped(sb: StringBuilder, text: String) {
        for (ch in text) {
            when (ch) {
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '&' -> sb.append("&amp;")
                '\'' -> sb.append("&apos;")
                '"' -> sb.append("&quot;")
                else -> sb.append(ch)
            }
        }
    }

    private fun unescapeXml(text: String): String {
        if (!text.contains('&')) return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '&') {
                val semi = text.indexOf(';', i + 1)
                if (semi > i) {
                    val entity = text.substring(i + 1, semi)
                    val decoded = when {
                        entity == "lt" -> "<"
                        entity == "gt" -> ">"
                        entity == "amp" -> "&"
                        entity == "apos" -> "'"
                        entity == "quot" -> "\""
                        entity.startsWith("#x") ->
                            entity.substring(2).toIntOrNull(16)?.toChar()?.toString()
                        entity.startsWith("#") ->
                            entity.substring(1).toIntOrNull()?.toChar()?.toString()
                        else -> null
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(text[i])
            i++
        }
        return sb.toString()
    }

    private fun formatIso8601Utc(epochMillis: Long): String {
        val totalSeconds = floorDiv(epochMillis, 1000L)
        val daySeconds = ((epochMillis % 1000L + 1000L) % 1000L).let { _ ->
            var s = totalSeconds % 86400L
            if (s < 0L) s += 86400L
            s.toInt()
        }
        val daysSinceEpoch = floorDiv(totalSeconds, 86400L)
        val (year, month, day) = civilFromDays(daysSinceEpoch)
        val hour = daySeconds / 3600
        val min = (daySeconds % 3600) / 60
        val sec = daySeconds % 60
        return buildString(20) {
            append(year.toString().padStart(4, '0'))
            append('-')
            append(month.toString().padStart(2, '0'))
            append('-')
            append(day.toString().padStart(2, '0'))
            append('T')
            append(hour.toString().padStart(2, '0'))
            append(':')
            append(min.toString().padStart(2, '0'))
            append(':')
            append(sec.toString().padStart(2, '0'))
            append('Z')
        }
    }

    private fun parseIso8601UtcOrNull(raw: String): Long? {
        val s = raw.trim()
        if (s.length < 19) return null
        if (s[4] != '-' || s[7] != '-' || (s[10] != 'T' && s[10] != ' ')) return null
        val year = s.substring(0, 4).toIntOrNull() ?: return null
        val month = s.substring(5, 7).toIntOrNull() ?: return null
        val day = s.substring(8, 10).toIntOrNull() ?: return null
        if (s[13] != ':' || s[16] != ':') return null
        val hour = s.substring(11, 13).toIntOrNull() ?: return null
        val min = s.substring(14, 16).toIntOrNull() ?: return null
        val sec = s.substring(17, 19).toIntOrNull() ?: return null
        var idx = 19
        var millis = 0L
        if (idx < s.length && s[idx] == '.') {
            idx++
            val fracStart = idx
            while (idx < s.length && s[idx] in '0'..'9') idx++
            val frac = s.substring(fracStart, idx).padEnd(3, '0').take(3)
            millis = frac.toLongOrNull() ?: 0L
        }
        val days = daysFromCivil(year, month, day)
        val secs = days * 86400L + hour * 3600L + min * 60L + sec
        return secs * 1000L + millis
    }

    private fun floorDiv(a: Long, b: Long): Long {
        var r = a / b
        if ((a xor b) < 0L && r * b != a) r--
        return r
    }

    private fun civilFromDays(zInput: Long): Triple<Int, Int, Int> {
        val z = zInput + 719468L
        val era = (if (z >= 0L) z else z - 146096L) / 146097L
        val doe = (z - era * 146097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400L
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + (if (mp < 10) 3 else -9)
        val year = (y + if (m <= 2) 1 else 0).toInt()
        return Triple(year, m, d)
    }

    private fun daysFromCivil(yInput: Int, m: Int, d: Int): Long {
        val y = yInput.toLong() - if (m <= 2) 1L else 0L
        val era = (if (y >= 0L) y else y - 399L) / 400L
        val yoe = (y - era * 400L).toInt()
        val doy = (153 * (m + if (m > 2) -3 else 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe.toLong() - 719468L
    }

    private class XmlPlistParser(
        private val xml: String,
        private val convertCfUidDict: Boolean
    ) {
        private var pos = 0

        fun parseRoot(): BinaryValue? {
            skipProlog()
            val rootTag = nextStartTag() ?: return null
            if (rootTag.first != "plist" || rootTag.second) return null
            skipWsAndComments()
            if (peekEndTag("plist")) {
                return BinaryValue.Null
            }
            val value = parseElement() ?: return null
            skipWsAndComments()
            consumeEndTag("plist")
            return value
        }

        private fun parseElement(): BinaryValue? {
            skipWsAndComments()
            val tag = nextStartTag() ?: return null
            val name = tag.first
            val selfClosing = tag.second
            return when (name) {
                "true" -> {
                    if (!selfClosing) { readTextUntilEnd("true") }
                    BinaryValue.ofBoolean(true)
                }
                "false" -> {
                    if (!selfClosing) { readTextUntilEnd("false") }
                    BinaryValue.ofBoolean(false)
                }
                "string" -> {
                    val content = if (selfClosing) "" else readTextUntilEnd("string")
                    BinaryValue.ofString(unescapeXml(content))
                }
                "integer" -> {
                    val text = if (selfClosing) "" else readTextUntilEnd("integer").trim()
                    val asLong = text.toLongOrNull()
                    when {
                        asLong != null && asLong in Int.MIN_VALUE..Int.MAX_VALUE -> BinaryValue.ofInt32(asLong.toInt())
                        asLong != null -> BinaryValue.ofInt64(asLong)
                        else -> BinaryValue.ofUInt64(text.toULong())
                    }
                }
                "real" -> {
                    val text = if (selfClosing) "0.0" else readTextUntilEnd("real").trim()
                    BinaryValue.ofFloat64(text.toDouble())
                }
                "data" -> {
                    val text = if (selfClosing) "" else readTextUntilEnd("data")
                    BinaryValue.ofBytes(ByteBuffer.fromBase64(text).toByteArray())
                }
                "date" -> {
                    val text = if (selfClosing) "" else readTextUntilEnd("date")
                    val ms = parseIso8601UtcOrNull(text) ?: return null
                    BinaryValue.ofDate(ms)
                }
                "array" -> {
                    if (selfClosing) return BinaryValue.ofArray(emptyList())
                    val list = ArrayList<BinaryValue>()
                    while (true) {
                        skipWsAndComments()
                        if (peekEndTag("array")) {
                            consumeEndTag("array")
                            break
                        }
                        list.add(parseElement() ?: return null)
                    }
                    BinaryValue.ofArray(list)
                }
                "dict" -> {
                    if (selfClosing) return BinaryValue.ofObject(emptyMap())
                    val map = LinkedHashMap<String, BinaryValue>()
                    while (true) {
                        skipWsAndComments()
                        if (peekEndTag("dict")) {
                            consumeEndTag("dict")
                            break
                        }
                        val keyTag = nextStartTag() ?: return null
                        if (keyTag.first != "key") return null
                        val keyName = if (keyTag.second) "" else unescapeXml(readTextUntilEnd("key"))
                        val entryVal = parseElement() ?: return null
                        map[keyName] = entryVal
                    }
                    if (convertCfUidDict && map.size == 1 && map.containsKey("CF\$UID")) {
                        val uidEl = map["CF\$UID"]
                        if (uidEl != null && uidEl.isInteger) {
                            return BinaryValue.ofUid(uidEl.asULong())
                        }
                    }
                    BinaryValue.ofObject(map)
                }
                else -> null
            }
        }

        private fun skipProlog() {
            while (pos < xml.length) {
                skipWsAndComments()
                if (xml.startsWith("<?", pos)) {
                    val end = xml.indexOf("?>", pos + 2)
                    if (end < 0) { pos = xml.length; return }
                    pos = end + 2
                } else if (xml.startsWith("<!DOCTYPE", pos, ignoreCase = true)) {
                    val end = xml.indexOf('>', pos + 9)
                    if (end < 0) { pos = xml.length; return }
                    pos = end + 1
                } else {
                    break
                }
            }
        }

        private fun skipWsAndComments() {
            while (pos < xml.length) {
                while (pos < xml.length && xml[pos].isWhitespace()) pos++
                if (xml.startsWith("<!--", pos)) {
                    val end = xml.indexOf("-->", pos + 4)
                    if (end < 0) { pos = xml.length; return }
                    pos = end + 3
                } else {
                    break
                }
            }
        }

        private fun nextStartTag(): Pair<String, Boolean>? {
            skipWsAndComments()
            if (pos >= xml.length || xml[pos] != '<') return null
            if (pos + 1 < xml.length && xml[pos + 1] == '/') return null
            val close = xml.indexOf('>', pos + 1)
            if (close < 0) return null
            var inner = xml.substring(pos + 1, close).trim()
            val selfClosing = inner.endsWith("/")
            if (selfClosing) {
                inner = inner.dropLast(1).trim()
            }
            val spaceIdx = inner.indexOfFirst { it.isWhitespace() }
            val tagName = if (spaceIdx < 0) inner else inner.substring(0, spaceIdx)
            pos = close + 1
            return tagName to selfClosing
        }

        private fun peekEndTag(expectedName: String): Boolean {
            skipWsAndComments()
            return xml.startsWith("</$expectedName", pos)
        }

        private fun consumeEndTag(expectedName: String) {
            skipWsAndComments()
            if (!xml.startsWith("</$expectedName", pos)) {
                throw IllegalArgumentException("Expected </$expectedName> at $pos")
            }
            val close = xml.indexOf('>', pos + 2)
            if (close < 0) throw IllegalArgumentException("Unterminated </$expectedName>")
            pos = close + 1
        }

        private fun readTextUntilEnd(tagName: String): String {
            val endMarker = "</$tagName>"
            val close = xml.indexOf(endMarker, pos)
            if (close < 0) throw IllegalArgumentException("Missing closing tag $endMarker")
            val raw = xml.substring(pos, close)
            pos = close + endMarker.length
            return raw
        }
    }
}
