package com.nexustools.knode.opc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.opc.internal.KNodeModuleAccess

/**
 * PKZIP container encoder and decoder supporting Zstandard (method `93`, default),
 * raw DEFLATE (method `8`), STORE (method `0`), ZIP64 extensions (`0x0001`),
 * UTF-8 filename flags (GPBF bit 11), strict CRC-32 checks, and path-traversal rejection.
 */
object OpcZipCodec {
    private const val SIG_LOCAL_FILE_HEADER: UInt = 0x04034B50u
    private const val SIG_CENTRAL_DIR_HEADER: UInt = 0x02014B50u
    private const val SIG_EOCD: UInt = 0x06054B50u
    private const val SIG_ZIP64_EOCD: UInt = 0x06064B50u
    private const val SIG_ZIP64_LOCATOR: UInt = 0x07064B50u

    private const val ZIP64_EXTRA_ID: Int = 0x0001
    private const val GPBF_ENCRYPTED: Int = 0x0001
    private const val GPBF_STRONG_ENCRYPTED: Int = 0x0040
    private const val GPBF_UTF8: Int = 0x0800

    private const val U16_MAX_SENTINEL: Int = 0xFFFF
    private const val U32_MAX_SENTINEL: Long = 0xFFFF_FFFFL

    private class PreparedEntry(
        val path: String,
        val nameBytes: ByteArray,
        val compressedData: ByteArray,
        val compressionMethod: Int,
        val crc32: UInt,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val dosTime: Int,
        val dosDate: Int,
        var localHeaderOffset: Long = 0L
    )

    private class ParsedCentralDirEntry(
        val path: String,
        val compressionMethod: Int,
        val crc32: UInt,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val dosTime: Int,
        val dosDate: Int,
        val localHeaderOffset: Long
    )

    fun encode(
        archive: OpcZipArchive,
        options: OpcCompressionOptions = OpcCompressionOptions(),
        forceZip64: Boolean = false
    ): ByteArray {
        val prepared = archive.entries.map { entry ->
            val normalizedPath = OpcZipArchive.normalizePath(entry.path)
            val algo = options.resolveAlgorithmForPart(normalizedPath)
            val raw = entry.data
            val compressed = compressSync(raw, algo, options)
            PreparedEntry(
                path = normalizedPath,
                nameBytes = normalizedPath.encodeToByteArray(),
                compressedData = compressed,
                compressionMethod = algo.zipMethod,
                crc32 = OpcCrc32.compute(raw),
                compressedSize = compressed.size.toLong(),
                uncompressedSize = raw.size.toLong(),
                dosTime = entry.dosTime,
                dosDate = entry.dosDate
            )
        }
        return assembleZip(prepared, forceZip64)
    }

    suspend fun encodeAsync(
        archive: OpcZipArchive,
        options: OpcCompressionOptions = OpcCompressionOptions(),
        forceZip64: Boolean = false
    ): ByteArray {
        val prepared = archive.entries.map { entry ->
            val normalizedPath = OpcZipArchive.normalizePath(entry.path)
            val algo = options.resolveAlgorithmForPart(normalizedPath)
            val raw = entry.data
            val compressed = compressAsync(raw, algo, options)
            PreparedEntry(
                path = normalizedPath,
                nameBytes = normalizedPath.encodeToByteArray(),
                compressedData = compressed,
                compressionMethod = algo.zipMethod,
                crc32 = OpcCrc32.compute(raw),
                compressedSize = compressed.size.toLong(),
                uncompressedSize = raw.size.toLong(),
                dosTime = entry.dosTime,
                dosDate = entry.dosDate
            )
        }
        return assembleZip(prepared, forceZip64)
    }

    fun decode(bytes: ByteArray, dictionary: ByteArray? = null): OpcZipArchive {
        val cdEntries = parseCentralDirectory(bytes)
        val archive = OpcZipArchive()
        for (cd in cdEntries) {
            val compressed = readEntryCompressedSlice(bytes, cd)
            val uncompressed = decompressSync(compressed, cd.compressionMethod, cd.path, dictionary)
            verifyExtractedPayload(cd, uncompressed)
            archive.put(
                OpcZipEntry(
                    path = cd.path,
                    data = uncompressed,
                    compressionMethod = cd.compressionMethod,
                    crc32 = cd.crc32,
                    compressedSize = cd.compressedSize,
                    uncompressedSize = cd.uncompressedSize,
                    dosTime = cd.dosTime,
                    dosDate = cd.dosDate
                )
            )
        }
        return archive
    }

    suspend fun decodeAsync(bytes: ByteArray, dictionary: ByteArray? = null): OpcZipArchive {
        val cdEntries = parseCentralDirectory(bytes)
        val archive = OpcZipArchive()
        for (cd in cdEntries) {
            val compressed = readEntryCompressedSlice(bytes, cd)
            val uncompressed = decompressAsync(compressed, cd.compressionMethod, cd.path, dictionary)
            verifyExtractedPayload(cd, uncompressed)
            archive.put(
                OpcZipEntry(
                    path = cd.path,
                    data = uncompressed,
                    compressionMethod = cd.compressionMethod,
                    crc32 = cd.crc32,
                    compressedSize = cd.compressedSize,
                    uncompressedSize = cd.uncompressedSize,
                    dosTime = cd.dosTime,
                    dosDate = cd.dosDate
                )
            )
        }
        return archive
    }

    private fun buildZlibOptions(options: OpcCompressionOptions): KNodeZlibOptions =
        KNodeZlibOptions(
            level = options.level ?: KNodeZlibConstants.Z_DEFAULT_COMPRESSION,
            dictionary = options.dictionary?.let { KNodeBuffer.wrap(it) }
        )

    private fun compressSync(
        raw: ByteArray,
        algo: OpcCompressionAlgorithm,
        options: OpcCompressionOptions
    ): ByteArray = when (algo) {
        OpcCompressionAlgorithm.STORE -> raw
        OpcCompressionAlgorithm.DEFLATE -> KNodeModuleAccess.zlib
            .deflateRawSync(KNodeBuffer.wrap(raw), buildZlibOptions(options))
            .toByteArray()
        OpcCompressionAlgorithm.ZSTD -> KNodeModuleAccess.zlib
            .zstdCompressSync(KNodeBuffer.wrap(raw), buildZlibOptions(options))
            .toByteArray()
    }

    private suspend fun compressAsync(
        raw: ByteArray,
        algo: OpcCompressionAlgorithm,
        options: OpcCompressionOptions
    ): ByteArray = when (algo) {
        OpcCompressionAlgorithm.STORE -> raw
        OpcCompressionAlgorithm.DEFLATE -> KNodeModuleAccess.zlib
            .deflateRaw(KNodeBuffer.wrap(raw), buildZlibOptions(options))
            .await()
            .toByteArray()
        OpcCompressionAlgorithm.ZSTD -> KNodeModuleAccess.zlib
            .zstdCompress(KNodeBuffer.wrap(raw), buildZlibOptions(options))
            .await()
            .toByteArray()
    }

    private fun decompressSync(
        compressed: ByteArray,
        method: Int,
        path: String,
        dictionary: ByteArray?
    ): ByteArray {
        val opts = KNodeZlibOptions(dictionary = dictionary?.let { KNodeBuffer.wrap(it) })
        return when (method) {
            OpcCompressionAlgorithm.STORE.zipMethod -> compressed
            OpcCompressionAlgorithm.DEFLATE.zipMethod -> try {
                KNodeModuleAccess.zlib.inflateRawSync(KNodeBuffer.wrap(compressed), opts).toByteArray()
            } catch (err: KNodeUnsupportedCapabilityException) {
                throw err
            } catch (err: Throwable) {
                throw OpcCorruptArchiveException("Failed to inflate DEFLATE entry '$path': ${err.message}", err)
            }
            OpcCompressionAlgorithm.ZSTD.zipMethod -> try {
                KNodeModuleAccess.zlib.zstdDecompressSync(KNodeBuffer.wrap(compressed), opts).toByteArray()
            } catch (err: KNodeUnsupportedCapabilityException) {
                throw err
            } catch (err: Throwable) {
                throw OpcCorruptArchiveException("Failed to decompress ZSTD entry '$path': ${err.message}", err)
            }
            else -> throw OpcUnsupportedCompressionException(method)
        }
    }

    private suspend fun decompressAsync(
        compressed: ByteArray,
        method: Int,
        path: String,
        dictionary: ByteArray?
    ): ByteArray {
        val opts = KNodeZlibOptions(dictionary = dictionary?.let { KNodeBuffer.wrap(it) })
        return when (method) {
            OpcCompressionAlgorithm.STORE.zipMethod -> compressed
            OpcCompressionAlgorithm.DEFLATE.zipMethod -> try {
                KNodeModuleAccess.zlib.inflateRaw(KNodeBuffer.wrap(compressed), opts).await().toByteArray()
            } catch (err: KNodeUnsupportedCapabilityException) {
                throw err
            } catch (err: Throwable) {
                throw OpcCorruptArchiveException("Failed to inflate DEFLATE entry '$path': ${err.message}", err)
            }
            OpcCompressionAlgorithm.ZSTD.zipMethod -> try {
                KNodeModuleAccess.zlib.zstdDecompress(KNodeBuffer.wrap(compressed), opts).await().toByteArray()
            } catch (err: KNodeUnsupportedCapabilityException) {
                throw err
            } catch (err: Throwable) {
                throw OpcCorruptArchiveException("Failed to decompress ZSTD entry '$path': ${err.message}", err)
            }
            else -> throw OpcUnsupportedCompressionException(method)
        }
    }

    private fun verifyExtractedPayload(cd: ParsedCentralDirEntry, uncompressed: ByteArray) {
        if (uncompressed.size.toLong() != cd.uncompressedSize) {
            throw OpcCorruptArchiveException(
                "Size mismatch for ZIP entry '${cd.path}': expected ${cd.uncompressedSize} bytes, got ${uncompressed.size}"
            )
        }
        val actualCrc = OpcCrc32.compute(uncompressed)
        if (actualCrc != cd.crc32) {
            throw OpcCorruptArchiveException(
                "CRC-32 mismatch for ZIP entry '${cd.path}': expected 0x${cd.crc32.toString(16)}, got 0x${actualCrc.toString(16)}"
            )
        }
    }

    private fun assembleZip(entries: List<PreparedEntry>, forceZip64: Boolean): ByteArray {
        val writer = ByteSink(maxOf(128, entries.sumOf { it.compressedData.size + it.nameBytes.size + 96 } + 128))

        for (entry in entries) {
            entry.localHeaderOffset = writer.size.toLong()
            val needLfhZip64 = forceZip64 ||
                entry.compressedSize >= U32_MAX_SENTINEL ||
                entry.uncompressedSize >= U32_MAX_SENTINEL
            val lfhExtra = if (needLfhZip64) {
                ByteSink(20).apply {
                    writeU16LE(ZIP64_EXTRA_ID)
                    writeU16LE(16)
                    writeU64LE(entry.uncompressedSize)
                    writeU64LE(entry.compressedSize)
                }.toByteArray()
            } else {
                ByteArray(0)
            }

            val versionNeeded = when {
                needLfhZip64 -> 45
                entry.compressionMethod == OpcCompressionAlgorithm.ZSTD.zipMethod -> 63
                entry.compressionMethod == OpcCompressionAlgorithm.DEFLATE.zipMethod -> 20
                else -> 10
            }

            writer.writeU32LE(SIG_LOCAL_FILE_HEADER)
            writer.writeU16LE(versionNeeded)
            writer.writeU16LE(GPBF_UTF8)
            writer.writeU16LE(entry.compressionMethod)
            writer.writeU16LE(entry.dosTime)
            writer.writeU16LE(entry.dosDate)
            writer.writeU32LE(entry.crc32)
            writer.writeU32LE(if (needLfhZip64) U32_MAX_SENTINEL.toUInt() else entry.compressedSize.toUInt())
            writer.writeU32LE(if (needLfhZip64) U32_MAX_SENTINEL.toUInt() else entry.uncompressedSize.toUInt())
            writer.writeU16LE(entry.nameBytes.size)
            writer.writeU16LE(lfhExtra.size)
            writer.writeBytes(entry.nameBytes)
            writer.writeBytes(lfhExtra)
            writer.writeBytes(entry.compressedData)
        }

        val cdOffset = writer.size.toLong()
        for (entry in entries) {
            val needUncomp64 = forceZip64 || entry.uncompressedSize >= U32_MAX_SENTINEL
            val needComp64 = forceZip64 || entry.compressedSize >= U32_MAX_SENTINEL
            val needOffset64 = forceZip64 || entry.localHeaderOffset >= U32_MAX_SENTINEL
            val cdExtraPayloadSize = (if (needUncomp64) 8 else 0) +
                (if (needComp64) 8 else 0) +
                (if (needOffset64) 8 else 0)
            val cdExtra = if (cdExtraPayloadSize > 0) {
                ByteSink(4 + cdExtraPayloadSize).apply {
                    writeU16LE(ZIP64_EXTRA_ID)
                    writeU16LE(cdExtraPayloadSize)
                    if (needUncomp64) writeU64LE(entry.uncompressedSize)
                    if (needComp64) writeU64LE(entry.compressedSize)
                    if (needOffset64) writeU64LE(entry.localHeaderOffset)
                }.toByteArray()
            } else {
                ByteArray(0)
            }

            val versionNeeded = when {
                cdExtraPayloadSize > 0 -> 45
                entry.compressionMethod == OpcCompressionAlgorithm.ZSTD.zipMethod -> 63
                entry.compressionMethod == OpcCompressionAlgorithm.DEFLATE.zipMethod -> 20
                else -> 10
            }
            val versionMadeBy = (3 shl 8) or 63 // UNIX + spec 6.3

            writer.writeU32LE(SIG_CENTRAL_DIR_HEADER)
            writer.writeU16LE(versionMadeBy)
            writer.writeU16LE(versionNeeded)
            writer.writeU16LE(GPBF_UTF8)
            writer.writeU16LE(entry.compressionMethod)
            writer.writeU16LE(entry.dosTime)
            writer.writeU16LE(entry.dosDate)
            writer.writeU32LE(entry.crc32)
            writer.writeU32LE(if (needComp64) U32_MAX_SENTINEL.toUInt() else entry.compressedSize.toUInt())
            writer.writeU32LE(if (needUncomp64) U32_MAX_SENTINEL.toUInt() else entry.uncompressedSize.toUInt())
            writer.writeU16LE(entry.nameBytes.size)
            writer.writeU16LE(cdExtra.size)
            writer.writeU16LE(0) // comment length
            writer.writeU16LE(0) // disk number start
            writer.writeU16LE(0) // internal file attributes
            writer.writeU32LE(0u) // external file attributes
            writer.writeU32LE(if (needOffset64) U32_MAX_SENTINEL.toUInt() else entry.localHeaderOffset.toUInt())
            writer.writeBytes(entry.nameBytes)
            writer.writeBytes(cdExtra)
        }

        val cdSize = writer.size.toLong() - cdOffset
        val entryCount = entries.size.toLong()
        val needZip64Eocd = forceZip64 ||
            entryCount >= U16_MAX_SENTINEL ||
            cdSize >= U32_MAX_SENTINEL ||
            cdOffset >= U32_MAX_SENTINEL

        if (needZip64Eocd) {
            val zip64EocdOffset = writer.size.toLong()
            writer.writeU32LE(SIG_ZIP64_EOCD)
            writer.writeU64LE(44L) // size of remaining ZIP64 EOCD record
            writer.writeU16LE(45) // version made by
            writer.writeU16LE(45) // version needed
            writer.writeU32LE(0u) // disk number
            writer.writeU32LE(0u) // disk where CD starts
            writer.writeU64LE(entryCount)
            writer.writeU64LE(entryCount)
            writer.writeU64LE(cdSize)
            writer.writeU64LE(cdOffset)

            writer.writeU32LE(SIG_ZIP64_LOCATOR)
            writer.writeU32LE(0u) // disk with ZIP64 EOCD
            writer.writeU64LE(zip64EocdOffset)
            writer.writeU32LE(1u) // total disks
        }

        writer.writeU32LE(SIG_EOCD)
        writer.writeU16LE(0) // disk number
        writer.writeU16LE(0) // cd start disk
        val eocdCount16 = if (forceZip64 || entryCount >= U16_MAX_SENTINEL) U16_MAX_SENTINEL else entryCount.toInt()
        val eocdCdSize32 = if (forceZip64 || cdSize >= U32_MAX_SENTINEL) U32_MAX_SENTINEL.toUInt() else cdSize.toUInt()
        val eocdCdOffset32 = if (forceZip64 || cdOffset >= U32_MAX_SENTINEL) U32_MAX_SENTINEL.toUInt() else cdOffset.toUInt()
        writer.writeU16LE(eocdCount16)
        writer.writeU16LE(eocdCount16)
        writer.writeU32LE(eocdCdSize32)
        writer.writeU32LE(eocdCdOffset32)
        writer.writeU16LE(0) // archive comment length

        return writer.toByteArray()
    }

    private fun parseCentralDirectory(bytes: ByteArray): List<ParsedCentralDirEntry> {
        if (bytes.size < 22) {
            throw OpcCorruptArchiveException("Archive too small (${bytes.size} bytes) to be a valid ZIP container")
        }
        val eocdOffset = findEocdOffset(bytes)
        val diskNumber = readU16LE(bytes, eocdOffset + 4)
        val cdStartDisk = readU16LE(bytes, eocdOffset + 6)
        if (diskNumber != 0 || cdStartDisk != 0) {
            throw OpcCorruptArchiveException("Multi-disk ZIP archives are not supported")
        }

        var totalEntries = readU16LE(bytes, eocdOffset + 10).toLong()
        var cdSize = readU32LE(bytes, eocdOffset + 12).toLong()
        var cdOffset = readU32LE(bytes, eocdOffset + 16).toLong()
        var metadataStartOffset = eocdOffset

        val locatorOffset = eocdOffset - 20
        if (locatorOffset >= 0 && readU32LE(bytes, locatorOffset) == SIG_ZIP64_LOCATOR) {
            val z64Disk = readU32LE(bytes, locatorOffset + 4)
            val z64EocdOffsetLong = readU64LE(bytes, locatorOffset + 8)
            val totalDisks = readU32LE(bytes, locatorOffset + 16)
            if (z64Disk != 0u || totalDisks > 1u) {
                throw OpcCorruptArchiveException("Multi-disk ZIP64 archives are not supported")
            }
            if (z64EocdOffsetLong < 0L || z64EocdOffsetLong + 56L > locatorOffset.toLong()) {
                throw OpcCorruptArchiveException("ZIP64 EOCD offset out of bounds: $z64EocdOffsetLong")
            }
            val z64Off = z64EocdOffsetLong.toInt()
            if (readU32LE(bytes, z64Off) != SIG_ZIP64_EOCD) {
                throw OpcCorruptArchiveException("Invalid ZIP64 EOCD signature at offset $z64Off")
            }
            val z64RecordSize = readU64LE(bytes, z64Off + 4)
            if (z64RecordSize < 44L || z64Off.toLong() + 12L + z64RecordSize > locatorOffset.toLong()) {
                throw OpcCorruptArchiveException("Invalid ZIP64 EOCD record size: $z64RecordSize")
            }
            val z64DiskNo = readU32LE(bytes, z64Off + 16)
            val z64CdDisk = readU32LE(bytes, z64Off + 20)
            if (z64DiskNo != 0u || z64CdDisk != 0u) {
                throw OpcCorruptArchiveException("Multi-disk ZIP64 archives are not supported")
            }
            totalEntries = readU64LE(bytes, z64Off + 32)
            cdSize = readU64LE(bytes, z64Off + 40)
            cdOffset = readU64LE(bytes, z64Off + 48)
            metadataStartOffset = minOf(locatorOffset, z64Off)
        }

        if (totalEntries < 0L || totalEntries > Int.MAX_VALUE.toLong()) {
            throw OpcCorruptArchiveException("Invalid ZIP entry count: $totalEntries")
        }
        if (cdOffset < 0L || cdSize < 0L || cdOffset + cdSize > metadataStartOffset.toLong()) {
            throw OpcCorruptArchiveException(
                "Central Directory out of bounds: offset=$cdOffset, size=$cdSize, limit=$metadataStartOffset"
            )
        }

        val cdStart = cdOffset.toInt()
        val cdEnd = (cdOffset + cdSize).toInt()
        var pos = cdStart
        val seenPaths = HashSet<String>(totalEntries.toInt().coerceAtLeast(0))
        val parsed = ArrayList<ParsedCentralDirEntry>(totalEntries.toInt().coerceAtLeast(0))

        for (index in 0 until totalEntries.toInt()) {
            if (pos + 46 > cdEnd) {
                throw OpcCorruptArchiveException("Truncated Central Directory File Header at entry $index")
            }
            if (readU32LE(bytes, pos) != SIG_CENTRAL_DIR_HEADER) {
                throw OpcCorruptArchiveException("Invalid Central Directory header signature at offset $pos")
            }
            val gpbf = readU16LE(bytes, pos + 8)
            if ((gpbf and (GPBF_ENCRYPTED or GPBF_STRONG_ENCRYPTED)) != 0) {
                throw OpcCorruptArchiveException("Encrypted ZIP entries are not supported")
            }
            val method = readU16LE(bytes, pos + 10)
            val dosTime = readU16LE(bytes, pos + 12)
            val dosDate = readU16LE(bytes, pos + 14)
            val crc32 = readU32LE(bytes, pos + 16)
            val comp32 = readU32LE(bytes, pos + 20).toLong()
            val uncomp32 = readU32LE(bytes, pos + 24).toLong()
            val nameLen = readU16LE(bytes, pos + 28)
            val extraLen = readU16LE(bytes, pos + 30)
            val commentLen = readU16LE(bytes, pos + 32)
            val diskStart = readU16LE(bytes, pos + 34)
            if (diskStart != 0) {
                throw OpcCorruptArchiveException("Multi-disk ZIP entries are not supported")
            }
            val localOffset32 = readU32LE(bytes, pos + 42).toLong()

            val variableStart = pos + 46
            val nextHeader = variableStart + nameLen + extraLen + commentLen
            if (nextHeader > cdEnd) {
                throw OpcCorruptArchiveException("Truncated Central Directory variable fields at entry $index")
            }

            val rawName = bytes.decodeToString(startIndex = variableStart, endIndex = variableStart + nameLen)
            val normalizedPath = OpcZipArchive.normalizePath(rawName)
            if (!seenPaths.add(normalizedPath)) {
                throw OpcCorruptArchiveException("Duplicate ZIP entry path: $normalizedPath")
            }

            var compSize = comp32
            var uncompSize = uncomp32
            var localOffset = localOffset32
            if (uncomp32 == U32_MAX_SENTINEL || comp32 == U32_MAX_SENTINEL || localOffset32 == U32_MAX_SENTINEL) {
                val extraStart = variableStart + nameLen
                val extraEnd = extraStart + extraLen
                val z64 = parseZip64ExtraField(
                    bytes = bytes,
                    extraStart = extraStart,
                    extraEnd = extraEnd,
                    needUncomp = uncomp32 == U32_MAX_SENTINEL,
                    needComp = comp32 == U32_MAX_SENTINEL,
                    needOffset = localOffset32 == U32_MAX_SENTINEL
                )
                if (uncomp32 == U32_MAX_SENTINEL) uncompSize = z64.uncompressedSize
                if (comp32 == U32_MAX_SENTINEL) compSize = z64.compressedSize
                if (localOffset32 == U32_MAX_SENTINEL) localOffset = z64.localHeaderOffset
            }

            parsed.add(
                ParsedCentralDirEntry(
                    path = normalizedPath,
                    compressionMethod = method,
                    crc32 = crc32,
                    compressedSize = compSize,
                    uncompressedSize = uncompSize,
                    dosTime = dosTime,
                    dosDate = dosDate,
                    localHeaderOffset = localOffset
                )
            )
            pos = nextHeader
        }

        if (pos != cdEnd) {
            throw OpcCorruptArchiveException("Central Directory length mismatch: ended at $pos, expected $cdEnd")
        }
        return parsed
    }

    private fun readEntryCompressedSlice(bytes: ByteArray, cd: ParsedCentralDirEntry): ByteArray {
        val lfhOffLong = cd.localHeaderOffset
        if (lfhOffLong < 0L || lfhOffLong + 30L > bytes.size.toLong()) {
            throw OpcCorruptArchiveException("Local File Header offset out of bounds for '${cd.path}': $lfhOffLong")
        }
        val lfhOff = lfhOffLong.toInt()
        if (readU32LE(bytes, lfhOff) != SIG_LOCAL_FILE_HEADER) {
            throw OpcCorruptArchiveException("Invalid Local File Header signature for '${cd.path}' at $lfhOff")
        }
        val lfhNameLen = readU16LE(bytes, lfhOff + 26)
        val lfhExtraLen = readU16LE(bytes, lfhOff + 28)
        val dataStartLong = lfhOffLong + 30L + lfhNameLen.toLong() + lfhExtraLen.toLong()
        if (cd.compressedSize < 0L || cd.compressedSize > Int.MAX_VALUE.toLong()) {
            throw OpcCorruptArchiveException("Compressed entry size unsupported for '${cd.path}': ${cd.compressedSize}")
        }
        val dataEndLong = dataStartLong + cd.compressedSize
        if (dataStartLong < 0L || dataEndLong > bytes.size.toLong()) {
            throw OpcCorruptArchiveException(
                "Compressed data out of bounds for '${cd.path}': start=$dataStartLong, size=${cd.compressedSize}"
            )
        }
        return bytes.copyOfRange(dataStartLong.toInt(), dataEndLong.toInt())
    }

    private class Zip64ExtraValues(
        val uncompressedSize: Long,
        val compressedSize: Long,
        val localHeaderOffset: Long
    )

    private fun parseZip64ExtraField(
        bytes: ByteArray,
        extraStart: Int,
        extraEnd: Int,
        needUncomp: Boolean,
        needComp: Boolean,
        needOffset: Boolean
    ): Zip64ExtraValues {
        var pos = extraStart
        while (pos + 4 <= extraEnd) {
            val headerId = readU16LE(bytes, pos)
            val dataSize = readU16LE(bytes, pos + 2)
            val fieldStart = pos + 4
            val fieldEnd = fieldStart + dataSize
            if (fieldEnd > extraEnd) {
                throw OpcCorruptArchiveException("Truncated ZIP extra field at offset $pos")
            }
            if (headerId == ZIP64_EXTRA_ID) {
                var cur = fieldStart
                var uncomp = -1L
                var comp = -1L
                var offset = -1L
                if (needUncomp) {
                    if (cur + 8 > fieldEnd) throw OpcCorruptArchiveException("ZIP64 extra field missing uncompressed size")
                    uncomp = readU64LE(bytes, cur)
                    cur += 8
                }
                if (needComp) {
                    if (cur + 8 > fieldEnd) throw OpcCorruptArchiveException("ZIP64 extra field missing compressed size")
                    comp = readU64LE(bytes, cur)
                    cur += 8
                }
                if (needOffset) {
                    if (cur + 8 > fieldEnd) throw OpcCorruptArchiveException("ZIP64 extra field missing local header offset")
                    offset = readU64LE(bytes, cur)
                    cur += 8
                }
                return Zip64ExtraValues(uncomp, comp, offset)
            }
            pos = fieldEnd
        }
        throw OpcCorruptArchiveException("Missing required ZIP64 Extended Information extra field (0x0001)")
    }

    private fun findEocdOffset(bytes: ByteArray): Int {
        val minOffset = maxOf(0, bytes.size - 22 - 65535)
        for (i in (bytes.size - 22) downTo minOffset) {
            if (readU32LE(bytes, i) == SIG_EOCD) {
                val commentLen = readU16LE(bytes, i + 20)
                if (i + 22 + commentLen == bytes.size) {
                    return i
                }
            }
        }
        throw OpcCorruptArchiveException("End of Central Directory (EOCD) signature not found")
    }

    private fun readU16LE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32LE(bytes: ByteArray, offset: Int): UInt =
        (bytes[offset].toUInt() and 0xFFu) or
            ((bytes[offset + 1].toUInt() and 0xFFu) shl 8) or
            ((bytes[offset + 2].toUInt() and 0xFFu) shl 16) or
            ((bytes[offset + 3].toUInt() and 0xFFu) shl 24)

    private fun readU64LE(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24) or
            ((bytes[offset + 4].toLong() and 0xFFL) shl 32) or
            ((bytes[offset + 5].toLong() and 0xFFL) shl 40) or
            ((bytes[offset + 6].toLong() and 0xFFL) shl 48) or
            ((bytes[offset + 7].toLong() and 0xFFL) shl 56)

    private class ByteSink(initialCapacity: Int) {
        private var buf = ByteArray(maxOf(64, initialCapacity))
        var size: Int = 0
            private set

        private fun ensure(extra: Int) {
            val needed = size + extra
            if (needed <= buf.size) return
            val nextCap = maxOf(buf.size * 2, needed)
            buf = buf.copyOf(nextCap)
        }

        fun writeU16LE(value: Int) {
            ensure(2)
            buf[size++] = (value and 0xFF).toByte()
            buf[size++] = ((value ushr 8) and 0xFF).toByte()
        }

        fun writeU32LE(value: UInt) {
            ensure(4)
            buf[size++] = (value and 0xFFu).toByte()
            buf[size++] = ((value shr 8) and 0xFFu).toByte()
            buf[size++] = ((value shr 16) and 0xFFu).toByte()
            buf[size++] = ((value shr 24) and 0xFFu).toByte()
        }

        fun writeU64LE(value: Long) {
            ensure(8)
            buf[size++] = (value and 0xFFL).toByte()
            buf[size++] = ((value ushr 8) and 0xFFL).toByte()
            buf[size++] = ((value ushr 16) and 0xFFL).toByte()
            buf[size++] = ((value ushr 24) and 0xFFL).toByte()
            buf[size++] = ((value ushr 32) and 0xFFL).toByte()
            buf[size++] = ((value ushr 40) and 0xFFL).toByte()
            buf[size++] = ((value ushr 48) and 0xFFL).toByte()
            buf[size++] = ((value ushr 56) and 0xFFL).toByte()
        }

        fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            ensure(data.size)
            data.copyInto(buf, destinationOffset = size)
            size += data.size
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
