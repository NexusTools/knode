package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException

/**
 * RFC 7541 HPACK static/dynamic header compression encoder and decoder with full Appendix B Huffman coding.
 */
class KNodeHttp2HpackCodec(
    initialMaxTableSize: Int = 4096
) {
    private var maxAllowedTableSize: Int = initialMaxTableSize.coerceAtLeast(0)
    private var currentMaxTableSize: Int = maxAllowedTableSize
    private var currentTableBytes: Int = 0
    private var pendingTableSizeUpdate: Int? = null
    private val dynamicTable = ArrayDeque<KNodeHttp2Header>()

    fun maxTableSize(): Int = currentMaxTableSize

    fun currentTableByteSize(): Int = currentTableBytes

    fun dynamicTableCount(): Int = dynamicTable.size

    fun updateAllowedTableSize(newMaxSize: Int) {
        val clean = newMaxSize.coerceAtLeast(0)
        maxAllowedTableSize = clean
        if (clean < currentMaxTableSize) {
            setMaxTableSize(clean)
            pendingTableSizeUpdate = clean
        } else if (clean != currentMaxTableSize) {
            setMaxTableSize(clean)
            pendingTableSizeUpdate = clean
        }
    }

    private fun setMaxTableSize(size: Int) {
        currentMaxTableSize = size.coerceAtLeast(0)
        evictToFit(0)
    }

    fun encode(headers: List<KNodeHttp2Header>, useHuffman: Boolean = true): ByteArray {
        val out = ByteSink(maxOf(64, headers.size * 24))
        val sizeUpdate = pendingTableSizeUpdate
        if (sizeUpdate != null) {
            encodeInt(out, 0x20, 5, sizeUpdate)
            pendingTableSizeUpdate = null
        }

        for (header in headers) {
            val lowerName = header.name.lowercase()
            if (header.sensitive) {
                val nameIdx = findNameIndex(lowerName)
                if (nameIdx > 0) {
                    encodeInt(out, 0x10, 4, nameIdx)
                } else {
                    out.writeByte(0x10)
                    encodeString(out, lowerName, useHuffman)
                }
                encodeString(out, header.value, useHuffman)
                continue
            }

            val exactIdx = findExactIndex(lowerName, header.value)
            if (exactIdx > 0) {
                encodeInt(out, 0x80, 7, exactIdx)
                continue
            }

            val nameIdx = findNameIndex(lowerName)
            if (nameIdx > 0) {
                encodeInt(out, 0x40, 6, nameIdx)
            } else {
                out.writeByte(0x40)
                encodeString(out, lowerName, useHuffman)
            }
            encodeString(out, header.value, useHuffman)
            insertDynamic(KNodeHttp2Header(lowerName, header.value))
        }
        return out.toByteArray()
    }

    fun decode(block: ByteArray, offset: Int = 0, length: Int = block.size - offset): List<KNodeHttp2Header> {
        if (offset < 0 || length < 0 || offset + length > block.size) {
            throw KNodeException(
                "Invalid HPACK decode range offset=$offset length=$length size=${block.size}",
                code = "ERR_HTTP2_COMPRESSION"
            )
        }
        val headers = ArrayList<KNodeHttp2Header>()
        val end = offset + length
        var pos = offset
        var allowSizeUpdate = true

        while (pos < end) {
            val b = block[pos].toInt() and 0xFF
            when {
                (b and 0x80) != 0 -> {
                    allowSizeUpdate = false
                    val res = decodeInt(block, pos, end, 7)
                    pos = res.nextOffset
                    if (res.value <= 0) {
                        throw hpackError("HPACK indexed header index 0 is illegal")
                    }
                    headers.add(lookupIndex(res.value))
                }
                (b and 0xC0) == 0x40 -> {
                    allowSizeUpdate = false
                    val nameIdxRes = decodeInt(block, pos, end, 6)
                    pos = nameIdxRes.nextOffset
                    val name = if (nameIdxRes.value == 0) {
                        val s = decodeString(block, pos, end)
                        pos = s.nextOffset
                        s.value
                    } else {
                        lookupIndex(nameIdxRes.value).name
                    }
                    val valRes = decodeString(block, pos, end)
                    pos = valRes.nextOffset
                    val header = KNodeHttp2Header(name, valRes.value)
                    headers.add(header)
                    insertDynamic(header)
                }
                (b and 0xE0) == 0x20 -> {
                    if (!allowSizeUpdate) {
                        throw hpackError("HPACK dynamic table size update must precede header representations")
                    }
                    val sizeRes = decodeInt(block, pos, end, 5)
                    pos = sizeRes.nextOffset
                    if (sizeRes.value > maxAllowedTableSize) {
                        throw hpackError("HPACK dynamic table size update ${sizeRes.value} exceeds SETTINGS limit $maxAllowedTableSize")
                    }
                    setMaxTableSize(sizeRes.value)
                }
                (b and 0xF0) == 0x10 -> {
                    allowSizeUpdate = false
                    val nameIdxRes = decodeInt(block, pos, end, 4)
                    pos = nameIdxRes.nextOffset
                    val name = if (nameIdxRes.value == 0) {
                        val s = decodeString(block, pos, end)
                        pos = s.nextOffset
                        s.value
                    } else {
                        lookupIndex(nameIdxRes.value).name
                    }
                    val valRes = decodeString(block, pos, end)
                    pos = valRes.nextOffset
                    headers.add(KNodeHttp2Header(name, valRes.value, sensitive = true))
                }
                else -> {
                    allowSizeUpdate = false
                    val nameIdxRes = decodeInt(block, pos, end, 4)
                    pos = nameIdxRes.nextOffset
                    val name = if (nameIdxRes.value == 0) {
                        val s = decodeString(block, pos, end)
                        pos = s.nextOffset
                        s.value
                    } else {
                        lookupIndex(nameIdxRes.value).name
                    }
                    val valRes = decodeString(block, pos, end)
                    pos = valRes.nextOffset
                    headers.add(KNodeHttp2Header(name, valRes.value))
                }
            }
        }
        return headers
    }

    private fun lookupIndex(index: Int): KNodeHttp2Header {
        if (index in 1..STATIC_TABLE.size) {
            return STATIC_TABLE[index - 1]
        }
        val dynIndex = index - STATIC_TABLE.size - 1
        if (dynIndex in 0 until dynamicTable.size) {
            return dynamicTable[dynIndex]
        }
        throw hpackError("HPACK index out of bounds: $index (dynamicSize=${dynamicTable.size})")
    }

    private fun findExactIndex(name: String, value: String): Int {
        for (i in STATIC_TABLE.indices) {
            val entry = STATIC_TABLE[i]
            if (entry.name == name && entry.value == value) {
                return i + 1
            }
        }
        for (i in dynamicTable.indices) {
            val entry = dynamicTable[i]
            if (entry.name == name && entry.value == value) {
                return STATIC_TABLE.size + 1 + i
            }
        }
        return 0
    }

    private fun findNameIndex(name: String): Int {
        for (i in STATIC_TABLE.indices) {
            if (STATIC_TABLE[i].name == name) {
                return i + 1
            }
        }
        for (i in dynamicTable.indices) {
            if (dynamicTable[i].name == name) {
                return STATIC_TABLE.size + 1 + i
            }
        }
        return 0
    }

    private fun insertDynamic(header: KNodeHttp2Header) {
        val entryBytes = entrySize(header)
        if (entryBytes > currentMaxTableSize) {
            dynamicTable.clear()
            currentTableBytes = 0
            return
        }
        evictToFit(entryBytes)
        dynamicTable.addFirst(header)
        currentTableBytes += entryBytes
    }

    private fun evictToFit(incomingBytes: Int) {
        while (currentTableBytes + incomingBytes > currentMaxTableSize && dynamicTable.isNotEmpty()) {
            val removed = dynamicTable.removeLast()
            currentTableBytes -= entrySize(removed)
        }
    }

    private fun entrySize(header: KNodeHttp2Header): Int =
        header.name.encodeToByteArray().size + header.value.encodeToByteArray().size + 32

    private fun encodeInt(out: ByteSink, prefixMask: Int, prefixBits: Int, value: Int) {
        val maxPrefix = (1 shl prefixBits) - 1
        if (value < maxPrefix) {
            out.writeByte(prefixMask or value)
            return
        }
        out.writeByte(prefixMask or maxPrefix)
        var rem = value - maxPrefix
        while (rem >= 128) {
            out.writeByte((rem and 0x7F) or 0x80)
            rem = rem ushr 7
        }
        out.writeByte(rem)
    }

    private fun decodeInt(data: ByteArray, offset: Int, end: Int, prefixBits: Int): DecodedInt {
        if (offset >= end) throw hpackError("Truncated HPACK integer")
        val maxPrefix = (1 shl prefixBits) - 1
        var value = data[offset].toInt() and maxPrefix
        var pos = offset + 1
        if (value < maxPrefix) {
            return DecodedInt(value, pos)
        }
        var shift = 0
        while (true) {
            if (pos >= end) throw hpackError("Truncated multi-byte HPACK integer")
            val b = data[pos++].toInt() and 0xFF
            val add = (b and 0x7F)
            if (shift > 28) throw hpackError("HPACK integer overflow")
            val next = value.toLong() + (add.toLong() shl shift)
            if (next > Int.MAX_VALUE) throw hpackError("HPACK integer exceeds Int.MAX_VALUE")
            value = next.toInt()
            if ((b and 0x80) == 0) {
                return DecodedInt(value, pos)
            }
            shift += 7
        }
    }

    private fun encodeString(out: ByteSink, text: String, useHuffman: Boolean) {
        val rawBytes = text.encodeToByteArray()
        if (useHuffman) {
            val huffBytes = encodeHuffman(rawBytes)
            if (huffBytes.size < rawBytes.size) {
                encodeInt(out, 0x80, 7, huffBytes.size)
                out.writeBytes(huffBytes)
                return
            }
        }
        encodeInt(out, 0x00, 7, rawBytes.size)
        out.writeBytes(rawBytes)
    }

    private fun decodeString(data: ByteArray, offset: Int, end: Int): DecodedString {
        if (offset >= end) throw hpackError("Truncated HPACK string header")
        val huffman = (data[offset].toInt() and 0x80) != 0
        val lenRes = decodeInt(data, offset, end, 7)
        val len = lenRes.value
        val start = lenRes.nextOffset
        if (start + len > end) {
            throw hpackError("Truncated HPACK string payload: expected $len bytes, available ${end - start}")
        }
        val text = if (huffman) {
            decodeHuffman(data, start, start + len).decodeToString()
        } else {
            data.decodeToString(startIndex = start, endIndex = start + len)
        }
        return DecodedString(text, start + len)
    }

    private class DecodedInt(val value: Int, val nextOffset: Int)
    private class DecodedString(val value: String, val nextOffset: Int)

    private class ByteSink(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity)
        private var len = 0

        fun writeByte(b: Int) {
            if (len >= buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
            buf[len++] = b.toByte()
        }

        fun writeBytes(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            if (len + bytes.size > buf.size) {
                var next = maxOf(buf.size, 64)
                while (next < len + bytes.size) next *= 2
                buf = buf.copyOf(next)
            }
            bytes.copyInto(buf, destinationOffset = len)
            len += bytes.size
        }

        fun toByteArray(): ByteArray = buf.copyOf(len)
    }

    companion object {
        private val STATIC_TABLE: List<KNodeHttp2Header> = listOf(
            KNodeHttp2Header(":authority", ""),
            KNodeHttp2Header(":method", "GET"),
            KNodeHttp2Header(":method", "POST"),
            KNodeHttp2Header(":path", "/"),
            KNodeHttp2Header(":path", "/index.html"),
            KNodeHttp2Header(":scheme", "http"),
            KNodeHttp2Header(":scheme", "https"),
            KNodeHttp2Header(":status", "200"),
            KNodeHttp2Header(":status", "204"),
            KNodeHttp2Header(":status", "206"),
            KNodeHttp2Header(":status", "304"),
            KNodeHttp2Header(":status", "400"),
            KNodeHttp2Header(":status", "404"),
            KNodeHttp2Header(":status", "500"),
            KNodeHttp2Header("accept-charset", ""),
            KNodeHttp2Header("accept-encoding", "gzip, deflate"),
            KNodeHttp2Header("accept-language", ""),
            KNodeHttp2Header("accept-ranges", ""),
            KNodeHttp2Header("accept", ""),
            KNodeHttp2Header("access-control-allow-origin", ""),
            KNodeHttp2Header("age", ""),
            KNodeHttp2Header("allow", ""),
            KNodeHttp2Header("authorization", ""),
            KNodeHttp2Header("cache-control", ""),
            KNodeHttp2Header("content-disposition", ""),
            KNodeHttp2Header("content-encoding", ""),
            KNodeHttp2Header("content-language", ""),
            KNodeHttp2Header("content-length", ""),
            KNodeHttp2Header("content-location", ""),
            KNodeHttp2Header("content-range", ""),
            KNodeHttp2Header("content-type", ""),
            KNodeHttp2Header("cookie", ""),
            KNodeHttp2Header("date", ""),
            KNodeHttp2Header("etag", ""),
            KNodeHttp2Header("expect", ""),
            KNodeHttp2Header("expires", ""),
            KNodeHttp2Header("from", ""),
            KNodeHttp2Header("host", ""),
            KNodeHttp2Header("if-match", ""),
            KNodeHttp2Header("if-modified-since", ""),
            KNodeHttp2Header("if-none-match", ""),
            KNodeHttp2Header("if-range", ""),
            KNodeHttp2Header("if-unmodified-since", ""),
            KNodeHttp2Header("last-modified", ""),
            KNodeHttp2Header("link", ""),
            KNodeHttp2Header("location", ""),
            KNodeHttp2Header("max-forwards", ""),
            KNodeHttp2Header("proxy-authenticate", ""),
            KNodeHttp2Header("proxy-authorization", ""),
            KNodeHttp2Header("range", ""),
            KNodeHttp2Header("referer", ""),
            KNodeHttp2Header("refresh", ""),
            KNodeHttp2Header("retry-after", ""),
            KNodeHttp2Header("server", ""),
            KNodeHttp2Header("set-cookie", ""),
            KNodeHttp2Header("strict-transport-security", ""),
            KNodeHttp2Header("transfer-encoding", ""),
            KNodeHttp2Header("user-agent", ""),
            KNodeHttp2Header("vary", ""),
            KNodeHttp2Header("via", ""),
            KNodeHttp2Header("www-authenticate", "")
        )

        private val HUFFMAN_LENGTHS = intArrayOf(
            13, 23, 28, 28, 28, 28, 28, 28, 28, 24, 30, 28, 28, 30, 28, 28,
            28, 28, 28, 28, 28, 28, 30, 28, 28, 28, 28, 28, 28, 28, 28, 28,
            6, 10, 10, 12, 13, 6, 8, 11, 10, 10, 8, 11, 8, 6, 6, 6,
            5, 5, 5, 6, 6, 6, 6, 6, 6, 6, 7, 8, 15, 6, 12, 10,
            13, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7,
            7, 7, 7, 7, 7, 7, 7, 7, 8, 7, 8, 13, 19, 13, 14, 6,
            15, 5, 6, 5, 6, 5, 6, 6, 6, 5, 7, 7, 6, 6, 6, 5,
            6, 7, 6, 5, 5, 6, 7, 7, 7, 7, 7, 15, 11, 14, 13, 28,
            20, 22, 20, 20, 22, 22, 22, 23, 22, 23, 23, 23, 23, 23, 24, 23,
            24, 24, 22, 23, 24, 23, 23, 23, 23, 21, 22, 23, 22, 23, 23, 24,
            22, 21, 20, 22, 22, 23, 23, 21, 23, 22, 22, 24, 21, 22, 23, 23,
            21, 21, 22, 21, 23, 22, 23, 23, 20, 22, 22, 22, 23, 22, 22, 23,
            26, 26, 20, 19, 22, 23, 22, 25, 26, 26, 26, 27, 27, 26, 24, 25,
            19, 21, 26, 27, 27, 26, 27, 24, 21, 21, 26, 26, 28, 27, 27, 27,
            20, 24, 20, 21, 22, 21, 21, 23, 22, 22, 25, 25, 24, 24, 26, 23,
            26, 27, 26, 26, 27, 27, 27, 27, 27, 28, 27, 27, 27, 27, 27, 26,
            30
        )

        private val HUFFMAN_CODES: IntArray = buildHuffmanCodes()
        private val HUFFMAN_ROOT: HuffmanNode = buildHuffmanTrie()

        private class HuffmanNode {
            var left: HuffmanNode? = null
            var right: HuffmanNode? = null
            var symbol: Int = -1
        }

        private fun buildHuffmanCodes(): IntArray {
            val order = (0..256).sortedWith(compareBy<Int> { HUFFMAN_LENGTHS[it] }.thenBy { it })
            val codes = IntArray(257)
            var code = 0
            var prevLen = 0
            for (sym in order) {
                val len = HUFFMAN_LENGTHS[sym]
                code = code shl (len - prevLen)
                codes[sym] = code
                code++
                prevLen = len
            }
            return codes
        }

        private fun buildHuffmanTrie(): HuffmanNode {
            val root = HuffmanNode()
            for (sym in 0..256) {
                val len = HUFFMAN_LENGTHS[sym]
                val code = HUFFMAN_CODES[sym]
                var node = root
                for (bitIdx in (len - 1) downTo 0) {
                    val bit = (code ushr bitIdx) and 1
                    node = if (bit == 0) {
                        node.left ?: HuffmanNode().also { node.left = it }
                    } else {
                        node.right ?: HuffmanNode().also { node.right = it }
                    }
                }
                node.symbol = sym
            }
            return root
        }

        fun encodeHuffman(raw: ByteArray): ByteArray {
            if (raw.isEmpty()) return ByteArray(0)
            val sink = ByteSink(raw.size)
            var current = 0L
            var bits = 0
            for (b in raw) {
                val sym = b.toInt() and 0xFF
                val code = HUFFMAN_CODES[sym].toLong() and 0xFFFF_FFFFL
                val len = HUFFMAN_LENGTHS[sym]
                current = (current shl len) or code
                bits += len
                while (bits >= 8) {
                    bits -= 8
                    sink.writeByte(((current ushr bits) and 0xFFL).toInt())
                }
            }
            if (bits > 0) {
                val padBits = 8 - bits
                val finalByte = ((current shl padBits) or ((1L shl padBits) - 1L)) and 0xFFL
                sink.writeByte(finalByte.toInt())
            }
            return sink.toByteArray()
        }

        fun decodeHuffman(data: ByteArray, startOffset: Int, endOffset: Int): ByteArray {
            val out = ByteSink((endOffset - startOffset) * 2)
            var node = HUFFMAN_ROOT
            var currentDepth = 0
            var allOnes = true

            for (i in startOffset until endOffset) {
                val byteVal = data[i].toInt() and 0xFF
                for (bitPos in 7 downTo 0) {
                    val bit = (byteVal ushr bitPos) and 1
                    if (bit == 0) allOnes = false
                    currentDepth++
                    val next = (if (bit == 0) node.left else node.right)
                        ?: throw hpackError("Invalid HPACK Huffman sequence")
                    node = next
                    if (node.symbol >= 0) {
                        if (node.symbol == 256) {
                            throw hpackError("Illegal EOS symbol in HPACK Huffman string")
                        }
                        out.writeByte(node.symbol)
                        node = HUFFMAN_ROOT
                        currentDepth = 0
                        allOnes = true
                    }
                }
            }

            if (currentDepth > 0) {
                if (currentDepth > 7 || !allOnes) {
                    throw hpackError("Invalid HPACK Huffman padding (bits=$currentDepth, allOnes=$allOnes)")
                }
            }
            return out.toByteArray()
        }

        private fun hpackError(message: String): KNodeException =
            KNodeException(message, code = "ERR_HTTP2_COMPRESSION")
    }
}
