package com.nexustools.knode.zlib

internal class ZstdParsedDictionary(
    val dictId: UInt,
    val content: ByteArray,
    val hufTable: ZstdHufTable?,
    val ofTable: ZstdFseDTable?,
    val mlTable: ZstdFseDTable?,
    val llTable: ZstdFseDTable?,
    val rep1: Int,
    val rep2: Int,
    val rep3: Int
)

internal object ZstdDictionary {
    private const val DICT_MAGIC: UInt = 0xEC30A437u

    fun parse(raw: ByteArray): ZstdParsedDictionary {
        if (raw.size >= 8 && readU32LE(raw, 0) == DICT_MAGIC) {
            val dictId = readU32LE(raw, 4)
            if (dictId == 0u) {
                throw ZstdError.dictionaryCorrupted("Formatted Zstd dictionary has dictId=0")
            }
            var pos = 8
            val (hufTable, afterHuf) = try {
                ZstdHuffman.readTable(raw, pos, raw.size)
            } catch (err: Throwable) {
                throw ZstdError.dictionaryCorrupted("Corrupt Huffman table in Zstd dictionary: ${err.message}")
            }
            pos = afterHuf

            val (ofTable, _, afterOf) = try {
                ZstdFse.readNCount(raw, pos, raw.size, maxSymbolValue = 31, maxTableLog = 8)
            } catch (err: Throwable) {
                throw ZstdError.dictionaryCorrupted("Corrupt OF FSE table in Zstd dictionary: ${err.message}")
            }
            pos = afterOf

            val (mlTable, _, afterMl) = try {
                ZstdFse.readNCount(raw, pos, raw.size, maxSymbolValue = 52, maxTableLog = 9)
            } catch (err: Throwable) {
                throw ZstdError.dictionaryCorrupted("Corrupt ML FSE table in Zstd dictionary: ${err.message}")
            }
            pos = afterMl

            val (llTable, _, afterLl) = try {
                ZstdFse.readNCount(raw, pos, raw.size, maxSymbolValue = 35, maxTableLog = 9)
            } catch (err: Throwable) {
                throw ZstdError.dictionaryCorrupted("Corrupt LL FSE table in Zstd dictionary: ${err.message}")
            }
            pos = afterLl

            if (pos + 12 > raw.size) {
                throw ZstdError.dictionaryCorrupted("Truncated repeat offsets in Zstd dictionary")
            }
            val rep1 = readU32LE(raw, pos)
            val rep2 = readU32LE(raw, pos + 4)
            val rep3 = readU32LE(raw, pos + 8)
            pos += 12

            val content = raw.copyOfRange(pos, raw.size)
            val contentSize = content.size.toUInt()
            if (rep1 == 0u || rep2 == 0u || rep3 == 0u ||
                rep1 > contentSize || rep2 > contentSize || rep3 > contentSize
            ) {
                throw ZstdError.dictionaryCorrupted("Invalid repeat offsets ($rep1, $rep2, $rep3) for dictionary size $contentSize")
            }

            return ZstdParsedDictionary(
                dictId = dictId,
                content = content,
                hufTable = hufTable,
                ofTable = ofTable,
                mlTable = mlTable,
                llTable = llTable,
                rep1 = rep1.toInt(),
                rep2 = rep2.toInt(),
                rep3 = rep3.toInt()
            )
        }

        return ZstdParsedDictionary(
            dictId = 0u,
            content = raw,
            hufTable = null,
            ofTable = null,
            mlTable = null,
            llTable = null,
            rep1 = 1,
            rep2 = 4,
            rep3 = 8
        )
    }

    private fun readU32LE(data: ByteArray, offset: Int): UInt =
        ((data[offset].toInt() and 0xFF).toUInt()) or
            (((data[offset + 1].toInt() and 0xFF).toUInt()) shl 8) or
            (((data[offset + 2].toInt() and 0xFF).toUInt()) shl 16) or
            (((data[offset + 3].toInt() and 0xFF).toUInt()) shl 24)
}
