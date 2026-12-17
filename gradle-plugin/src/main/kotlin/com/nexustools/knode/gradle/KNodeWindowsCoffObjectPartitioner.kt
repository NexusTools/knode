package com.nexustools.knode.gradle

import org.gradle.api.GradleException
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Inspects Windows PE/COFF object files (`.o`/`.obj`) and AR archives (`.a`), partitions large link
 * inputs into balanced buckets, and decomposes monolithic COFF (`-bigobj`) static-platform objects
 * into fine-grained connected-component COFF `.o` members inside a GNU/LLVM `.a` archive.
 */
open class KNodeWindowsCoffObjectPartitioner(
    open val maxSectionsPerBucket: Int = DEFAULT_MAX_SECTIONS_PER_BUCKET,
    open val maxSymbolsPerBucket: Int = DEFAULT_MAX_SYMBOLS_PER_BUCKET,
    open val maxObjectsPerBucket: Int = DEFAULT_MAX_OBJECTS_PER_BUCKET
) {
    init {
        if (maxSectionsPerBucket <= 0) {
            throw IllegalArgumentException("maxSectionsPerBucket must be positive, got $maxSectionsPerBucket")
        }
        if (maxSymbolsPerBucket <= 0) {
            throw IllegalArgumentException("maxSymbolsPerBucket must be positive, got $maxSymbolsPerBucket")
        }
        if (maxObjectsPerBucket <= 0) {
            throw IllegalArgumentException("maxObjectsPerBucket must be positive, got $maxObjectsPerBucket")
        }
    }

    data class WindowsExportedSymbol(
        val name: String,
        val isData: Boolean
    )

    data class WindowsExportShard(
        val shardIndex: Int,
        val objectFiles: List<File>,
        val exportedSymbols: List<WindowsExportedSymbol>
    )

    private class ParsedCoff(
        val actualMachine: Int,
        val numSections: Int,
        val sections: List<CoffSection>,
        val symBySlot: Array<CoffSymbol?>,
        val secDefBySection: Array<CoffSymbol?>,
        val symbolsBySection: Array<MutableList<CoffSymbol>>,
        val feat00Symbol: CoffSymbol?,
        val keepSection: BooleanArray,
        val hasWeakExternals: Boolean
    )

    private class PendingSlicedObject(
        val objIdx: Int,
        val objFile: File,
        val parsed: ParsedCoff,
        val compSections: Map<Int, MutableList<Int>>,
        val compExternals: Map<Int, LinkedHashMap<String, Boolean>>,
        val movableRoots: List<Int>,
        val localShardSections: MutableList<MutableList<Int>>
    )

    private data class CoffReloc(
        val rva: Int,
        val symSlot: Int,
        val type: Int
    )

    private data class CoffSection(
        val index: Int,
        val name: String,
        val sizeOfRawData: Int,
        val rawData: ByteArray,
        val characteristics: Int,
        val relocs: List<CoffReloc>
    )

    private data class CoffSymbol(
        val slot: Int,
        val name: String,
        val value: Int,
        val secNum: Int,
        val type: Int,
        val storageClass: Int,
        val auxCount: Int,
        val checkSum: Int,
        val assocSec: Int,
        val selection: Int
    )

    private data class OutSymbol(
        val nameBytes: ByteArray,
        val value: Int,
        val secNum: Int,
        val type: Int,
        val storageClass: Int,
        val auxCount: Int,
        val auxLength: Int = 0,
        val auxNumRelocs: Int = 0,
        val auxCheckSum: Int = 0,
        val auxNumber: Int = 0,
        val auxSelection: Int = 0
    )

    /**
     * Reads COFF section count and symbol count from the 20-byte `IMAGE_FILE_HEADER` of [bytes].
     */
    open fun inspectCoffHeader(bytes: ByteArray, sourceLabel: String = "<memory>"): Pair<Int, Int> {
        if (bytes.size < COFF_HEADER_SIZE) {
            throw GradleException("COFF object '$sourceLabel' is truncated (${bytes.size} bytes < $COFF_HEADER_SIZE).")
        }
        val buf = ByteBuffer.wrap(bytes, 0, COFF_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val machine = buf.getShort(0).toInt() and 0xFFFF
        val sectionCount = buf.getShort(2).toInt() and 0xFFFF
        if (machine == 0 && sectionCount == 0xFFFF) {
            if (bytes.size < BIGOBJ_HEADER_SIZE) {
                throw GradleException(
                    "COFF BigObj '$sourceLabel' is truncated (${bytes.size} bytes < $BIGOBJ_HEADER_SIZE)."
                )
            }
            val bigBuf = ByteBuffer.wrap(bytes, 0, BIGOBJ_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            val bigMachine = bigBuf.getShort(6).toInt() and 0xFFFF
            if (bigMachine != IMAGE_FILE_MACHINE_AMD64 &&
                bigMachine != IMAGE_FILE_MACHINE_I386 &&
                bigMachine != IMAGE_FILE_MACHINE_ARM64
            ) {
                throw GradleException(
                    "Unsupported or invalid COFF BigObj machine magic 0x${bigMachine.toString(16)} in '$sourceLabel'."
                )
            }
            val bigSectionCount = bigBuf.getInt(44)
            val bigSymbolCount = bigBuf.getInt(52)
            if (bigSectionCount < 0) {
                throw GradleException("Negative COFF BigObj section count ($bigSectionCount) in '$sourceLabel'.")
            }
            if (bigSymbolCount < 0) {
                throw GradleException("Negative COFF BigObj symbol count ($bigSymbolCount) in '$sourceLabel'.")
            }
            return bigSectionCount to bigSymbolCount
        }
        if (machine != IMAGE_FILE_MACHINE_AMD64 &&
            machine != IMAGE_FILE_MACHINE_I386 &&
            machine != IMAGE_FILE_MACHINE_ARM64
        ) {
            throw GradleException(
                "Unsupported or invalid COFF machine magic 0x${machine.toString(16)} in '$sourceLabel'."
            )
        }
        val symbolCount = buf.getInt(12)
        if (symbolCount < 0) {
            throw GradleException("Negative COFF symbol count ($symbolCount) in '$sourceLabel'.")
        }
        return sectionCount to symbolCount
    }

    /**
     * Inspects an object file or archive on disk to estimate `(sections, symbols)` for bucketing.
     */
    open fun inspectInputFile(file: File): Pair<Int, Int> {
        if (!file.isFile) {
            throw GradleException("COFF input file does not exist: ${file.absolutePath}")
        }
        val bytes = file.readBytes()
        if (bytes.size >= AR_MAGIC.size && bytes.copyOfRange(0, AR_MAGIC.size).contentEquals(AR_MAGIC)) {
            var totalSections = 0
            var totalSymbols = 0
            var offset = AR_MAGIC.size
            while (offset + AR_MEMBER_HEADER_SIZE <= bytes.size) {
                if (bytes[offset + 58] != AR_FMAG_0 || bytes[offset + 59] != AR_FMAG_1) {
                    throw GradleException("Corrupt AR archive member header at offset $offset in '${file.absolutePath}'.")
                }
                val memberName = String(bytes, offset, 16, Charsets.US_ASCII).trim()
                val sizeStr = String(bytes, offset + 48, 10, Charsets.US_ASCII).trim()
                val memberSize = sizeStr.toIntOrNull()
                    ?: throw GradleException("Invalid AR member size '$sizeStr' in '${file.absolutePath}'.")
                val payloadStart = offset + AR_MEMBER_HEADER_SIZE
                val payloadEnd = payloadStart + memberSize
                if (payloadEnd > bytes.size) {
                    throw GradleException("Truncated AR member '$memberName' in '${file.absolutePath}'.")
                }
                val isSpecialMember = memberName == "/" || memberName == "//" || memberName.startsWith("/SYM64/")
                if (!isSpecialMember && memberSize >= COFF_HEADER_SIZE) {
                    val memberBytes = bytes.copyOfRange(payloadStart, payloadEnd)
                    if (isKnownCoffMachine(memberBytes)) {
                        val (sec, sym) = inspectCoffHeader(memberBytes, "${file.name}:$memberName")
                        totalSections += sec
                        totalSymbols += sym
                    }
                }
                offset = payloadEnd + (memberSize and 1)
            }
            return totalSections.coerceAtLeast(1) to totalSymbols
        }
        return inspectCoffHeader(bytes, file.absolutePath)
    }

    /**
     * Partitions [inputFiles] into ordered buckets that each remain within section, symbol, and file caps.
     */
    open fun partitionObjectFiles(inputFiles: List<File>): List<List<File>> {
        if (inputFiles.isEmpty()) return emptyList()
        val buckets = mutableListOf<MutableList<File>>()
        var currentBucket = mutableListOf<File>()
        var currentSections = 0
        var currentSymbols = 0

        for (file in inputFiles) {
            val (sections, symbols) = inspectInputFile(file)
            val wouldOverflowSections = currentBucket.isNotEmpty() && currentSections + sections > maxSectionsPerBucket
            val wouldOverflowSymbols = currentBucket.isNotEmpty() && currentSymbols + symbols > maxSymbolsPerBucket
            val wouldOverflowCount = currentBucket.isNotEmpty() && currentBucket.size >= maxObjectsPerBucket

            if (wouldOverflowSections || wouldOverflowSymbols || wouldOverflowCount) {
                buckets.add(currentBucket)
                currentBucket = mutableListOf()
                currentSections = 0
                currentSymbols = 0
            }
            currentBucket.add(file)
            currentSections += sections
            currentSymbols += symbols
        }
        if (currentBucket.isNotEmpty()) {
            buckets.add(currentBucket)
        }
        return buckets
    }

    /**
     * Partitions arbitrary weighted entries by section/symbol cost.
     */
    open fun <T> partitionWeightedItems(
        items: List<T>,
        sectionCost: (T) -> Int,
        symbolCost: (T) -> Int = { 0 }
    ): List<List<T>> {
        if (items.isEmpty()) return emptyList()
        val buckets = mutableListOf<MutableList<T>>()
        var current = mutableListOf<T>()
        var secSum = 0
        var symSum = 0
        for (item in items) {
            val sCost = sectionCost(item).coerceAtLeast(1)
            val yCost = symbolCost(item).coerceAtLeast(0)
            if (current.isNotEmpty() &&
                (secSum + sCost > maxSectionsPerBucket ||
                    symSum + yCost > maxSymbolsPerBucket ||
                    current.size >= maxObjectsPerBucket)
            ) {
                buckets.add(current)
                current = mutableListOf()
                secSum = 0
                symSum = 0
            }
            current.add(item)
            secSum += sCost
            symSum += yCost
        }
        if (current.isNotEmpty()) {
            buckets.add(current)
        }
        return buckets
    }

    /**
     * Partitions each input `.o` file in [objectFiles] into fine-grained COFF archive members written
     * into [targetArchive] and indexed via `llvm-ar s`.
     */
    open fun partitionObjectsIntoArchive(
        objectFiles: List<File>,
        llvmArExecutable: File,
        targetArchive: File
    ) {
        targetArchive.parentFile?.mkdirs()
        if (targetArchive.exists()) {
            targetArchive.delete()
        }

        var memberIndex = 0
        BufferedOutputStream(targetArchive.outputStream(), 1 shl 20).use { out ->
            out.write(AR_MAGIC)
            for (objFile in objectFiles) {
                val members = partitionSingleCoffObject(objFile.readBytes())
                for (memberBytes in members) {
                    val memberName = String.format(Locale.ROOT, "m%08x.o/", memberIndex++)
                    val header = buildString(60) {
                        append(memberName.padEnd(16, ' '))
                        append("0".padEnd(12, ' '))
                        append("0".padEnd(6, ' '))
                        append("0".padEnd(6, ' '))
                        append("100644".padEnd(8, ' '))
                        append(memberBytes.size.toString().padEnd(10, ' '))
                        append("`\n")
                    }
                    val hdrBytes = header.toByteArray(Charsets.US_ASCII)
                    check(hdrBytes.size == AR_MEMBER_HEADER_SIZE) {
                        "Invalid ar member header length: ${hdrBytes.size}"
                    }
                    out.write(hdrBytes)
                    out.write(memberBytes)
                    if ((memberBytes.size and 1) == 1) {
                        out.write('\n'.code)
                    }
                }
            }
        }

        val pb = ProcessBuilder(llvmArExecutable.absolutePath, "s", targetArchive.absolutePath)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val toolOut = proc.inputStream.bufferedReader(Charsets.UTF_8).readText()
        val exit = proc.waitFor()
        if (exit != 0) {
            throw GradleException(
                "llvm-ar s failed with exit code $exit on ${targetArchive.absolutePath}:\n$toolOut"
            )
        }
    }

    /**
     * Strips `-exclude-symbols:...` (and `/exclude-symbols:...`) directives from `.drectve` sections
     * on COFF / BigObj inputs while preserving any other directives (such as `-defaultlib:...`).
     */
    open fun stripExcludeSymbolsDirectives(
        objectFiles: List<File>,
        destDir: File
    ): List<File> {
        if (objectFiles.isEmpty()) return emptyList()
        val result = ArrayList<File>(objectFiles.size)
        for ((idx, srcObj) in objectFiles.withIndex()) {
            if (!srcObj.isFile) {
                result.add(srcObj)
                continue
            }
            val bytes = srcObj.readBytes()
            if (bytes.size < COFF_HEADER_SIZE) {
                result.add(srcObj)
                continue
            }
            val w0 = readU16LE(bytes, 0)
            val w1 = readU16LE(bytes, 2)
            val isBigObj = w0 == 0 && w1 == 0xFFFF
            val numSections: Int
            val sectionTableOffset: Int
            if (isBigObj) {
                if (bytes.size < BIGOBJ_HEADER_SIZE) {
                    result.add(srcObj)
                    continue
                }
                numSections = readU32LE(bytes, 44)
                sectionTableOffset = BIGOBJ_HEADER_SIZE
            } else {
                numSections = w1
                val optHdrSize = readU16LE(bytes, 16)
                sectionTableOffset = COFF_HEADER_SIZE + optHdrSize
            }
            if (numSections <= 0 || sectionTableOffset + numSections * 40 > bytes.size) {
                result.add(srcObj)
                continue
            }
            var modified = false
            for (sIdx in 0 until numSections) {
                val secOff = sectionTableOffset + sIdx * 40
                if (readFixedCString(bytes, secOff, 8) != ".drectve") continue
                val sizeOfRawData = readU32LE(bytes, secOff + 16)
                val ptrRawData = readU32LE(bytes, secOff + 20)
                if (sizeOfRawData <= 0 || ptrRawData <= 0 || ptrRawData + sizeOfRawData > bytes.size) continue
                val rawText = String(bytes, ptrRawData, sizeOfRawData, Charsets.UTF_8)
                if (!rawText.contains("exclude-symbols", ignoreCase = true)) continue
                val neutralized = EXCLUDE_SYMBOLS_DIRECTIVE_REGEX.replace(rawText) { match ->
                    " ".repeat(match.value.toByteArray(Charsets.UTF_8).size)
                }
                val neutralizedBytes = neutralized.toByteArray(Charsets.UTF_8)
                if (neutralizedBytes.size <= sizeOfRawData) {
                    neutralizedBytes.copyInto(bytes, ptrRawData)
                    for (pad in neutralizedBytes.size until sizeOfRawData) {
                        bytes[ptrRawData + pad] = ' '.code.toByte()
                    }
                    modified = true
                }
            }
            if (!modified) {
                result.add(srcObj)
            } else {
                destDir.mkdirs()
                val outObj = File(destDir, "${idx}_${srcObj.name}")
                outObj.writeBytes(bytes)
                result.add(outObj)
            }
        }
        return result
    }

    /**
     * Counts unique non-excluded defined external symbols (`storageClass == 2`, `secNum in 1..numSections`)
     * across [objectFiles].
     */
    open fun countDefinedExternalSymbols(objectFiles: List<File>): Int {
        val unique = HashSet<String>()
        for (obj in objectFiles) {
            if (!obj.isFile) continue
            val parsed = parseCoff(obj.readBytes(), parseRelocsAndData = false) ?: continue
            for (sIdx in 1..parsed.numSections) {
                for (sym in parsed.symbolsBySection[sIdx]) {
                    if (sym.storageClass == IMAGE_SYM_CLASS_EXTERNAL && !isAutoExportExcludedSymbol(sym.name)) {
                        unique.add(sym.name)
                    }
                }
            }
        }
        return unique.size
    }

    /**
     * Extracts unique non-excluded defined external symbols from COFF members inside an AR [archiveFile].
     */
    open fun collectDefinedExternalSymbolsFromArchive(archiveFile: File): List<WindowsExportedSymbol> {
        if (!archiveFile.isFile) return emptyList()
        val bytes = archiveFile.readBytes()
        if (bytes.size < AR_MAGIC.size || !bytes.copyOfRange(0, AR_MAGIC.size).contentEquals(AR_MAGIC)) {
            return emptyList()
        }
        val collected = LinkedHashMap<String, Boolean>()
        var offset = AR_MAGIC.size
        while (offset + AR_MEMBER_HEADER_SIZE <= bytes.size) {
            if (bytes[offset + 58] != AR_FMAG_0 || bytes[offset + 59] != AR_FMAG_1) break
            val memberName = String(bytes, offset, 16, Charsets.US_ASCII).trim()
            val memberSize = String(bytes, offset + 48, 10, Charsets.US_ASCII).trim().toIntOrNull() ?: break
            val payloadStart = offset + AR_MEMBER_HEADER_SIZE
            val payloadEnd = payloadStart + memberSize
            if (payloadEnd > bytes.size) break
            val isSpecial = memberName == "/" || memberName == "//" || memberName.startsWith("/SYM64/")
            if (!isSpecial && memberSize >= COFF_HEADER_SIZE) {
                val memberBytes = bytes.copyOfRange(payloadStart, payloadEnd)
                if (isKnownCoffMachine(memberBytes) || isBigObjHeader(memberBytes)) {
                    val parsed = parseCoff(memberBytes, parseRelocsAndData = false)
                    if (parsed != null) {
                        for (sIdx in 1..parsed.numSections) {
                            val secChars = parsed.sections[sIdx].characteristics
                            for (sym in parsed.symbolsBySection[sIdx]) {
                                if (sym.storageClass == IMAGE_SYM_CLASS_EXTERNAL &&
                                    !isAutoExportExcludedSymbol(sym.name)
                                ) {
                                    val isData = isDataSymbol(sym.type, secChars)
                                    val prev = collected[sym.name]
                                    collected[sym.name] = if (prev == null) isData else (prev && isData)
                                }
                            }
                        }
                    }
                }
            }
            offset = payloadEnd + (memberSize and 1)
        }
        return collected.entries.map { WindowsExportedSymbol(it.key, it.value) }
    }

    /**
     * Extracts `(undefinedExternalSymbols, definedExternalOrWeakSymbols)` from a PE/COFF or BigObj
     * [objectFile] without invoking any external linker.
     */
    open fun collectUndefinedAndDefinedSymbolsFromObject(objectFile: File): Pair<Set<String>, Set<String>> {
        if (!objectFile.isFile) return emptySet<String>() to emptySet()
        val parsed = parseCoff(objectFile.readBytes(), parseRelocsAndData = false)
            ?: return emptySet<String>() to emptySet()
        val undefined = linkedSetOf<String>()
        val defined = linkedSetOf<String>()
        for (sym in parsed.symBySlot) {
            if (sym == null || sym.name.isEmpty()) continue
            when (sym.storageClass) {
                IMAGE_SYM_CLASS_EXTERNAL -> {
                    if (sym.secNum == 0) {
                        undefined.add(sym.name)
                    } else if (sym.secNum > 0 || sym.secNum == -1) {
                        defined.add(sym.name)
                    }
                }
                IMAGE_SYM_CLASS_WEAK_EXTERNAL -> defined.add(sym.name)
            }
        }
        return undefined to defined
    }

    /**
     * Collects all external symbols (defined symbols and `__imp_*` / thunk imports) provided by an
     * AR [archiveFile], using its `"/"` / `"/SYM64/"` linker index when present and falling back to
     * COFF object and short-import header inspection otherwise.
     */
    open fun collectAllDefinedSymbolsFromArchive(archiveFile: File): Set<String> {
        if (!archiveFile.isFile) return emptySet()
        val bytes = archiveFile.readBytes()
        if (bytes.size < AR_MAGIC.size || !bytes.copyOfRange(0, AR_MAGIC.size).contentEquals(AR_MAGIC)) {
            if (isKnownCoffMachine(bytes) || isBigObjHeader(bytes)) {
                return collectUndefinedAndDefinedSymbolsFromObject(archiveFile).second
            }
            return emptySet()
        }

        val collected = linkedSetOf<String>()
        var foundSymbolIndex = false
        var offset = AR_MAGIC.size
        while (offset + AR_MEMBER_HEADER_SIZE <= bytes.size) {
            if (bytes[offset + 58] != AR_FMAG_0 || bytes[offset + 59] != AR_FMAG_1) break
            val memberName = String(bytes, offset, 16, Charsets.US_ASCII).trim()
            val memberSize = String(bytes, offset + 48, 10, Charsets.US_ASCII).trim().toIntOrNull() ?: break
            val payloadStart = offset + AR_MEMBER_HEADER_SIZE
            val payloadEnd = payloadStart + memberSize
            if (payloadEnd > bytes.size) break

            if ((memberName == "/" || memberName == "/SYM64/") && memberSize >= 4) {
                val isSym64 = memberName == "/SYM64/"
                val entrySize = if (isSym64) 8 else 4
                if (memberSize >= entrySize) {
                    val buf = ByteBuffer.wrap(bytes, payloadStart, memberSize).slice().order(ByteOrder.BIG_ENDIAN)
                    val symCountLong = if (isSym64) buf.getLong(0) else (buf.getInt(0).toLong() and 0xFFFF_FFFFL)
                    val symTableBytes = symCountLong * entrySize.toLong()
                    if (symCountLong >= 0L && symTableBytes in 0L..(memberSize - entrySize).toLong()) {
                        val strStart = payloadStart + entrySize + symTableBytes.toInt()
                        var cursor = strStart
                        var parsedCount = 0L
                        while (cursor < payloadEnd && parsedCount < symCountLong) {
                            var end = cursor
                            while (end < payloadEnd && bytes[end] != 0.toByte()) {
                                end++
                            }
                            if (end > cursor) {
                                collected.add(String(bytes, cursor, end - cursor, Charsets.UTF_8))
                            }
                            cursor = end + 1
                            parsedCount++
                        }
                        if (parsedCount > 0L || symCountLong == 0L) {
                            foundSymbolIndex = true
                            break
                        }
                    }
                }
            } else if (memberName != "//" && memberSize >= COFF_HEADER_SIZE) {
                val memberBytes = bytes.copyOfRange(payloadStart, payloadEnd)
                if (isShortImportHeader(memberBytes)) {
                    val symName = readNullTerminatedString(memberBytes, COFF_HEADER_SIZE)
                    if (symName.isNotEmpty()) {
                        collected.add("__imp_$symName")
                        val importFlags = readU16LE(memberBytes, 18)
                        val importType = importFlags and 0x3
                        if (importType == 0) {
                            collected.add(symName)
                        }
                    }
                } else if (isKnownCoffMachine(memberBytes) || isBigObjHeader(memberBytes)) {
                    val parsed = parseCoff(memberBytes, parseRelocsAndData = false)
                    if (parsed != null) {
                        for (sym in parsed.symBySlot) {
                            if (sym == null || sym.name.isEmpty()) continue
                            if (sym.storageClass == IMAGE_SYM_CLASS_WEAK_EXTERNAL ||
                                (sym.storageClass == IMAGE_SYM_CLASS_EXTERNAL && (sym.secNum > 0 || sym.secNum == -1))
                            ) {
                                collected.add(sym.name)
                            }
                        }
                    }
                }
            }
            offset = payloadEnd + (memberSize and 1)
        }
        if (foundSymbolIndex && collected.isNotEmpty()) {
            return collected
        }
        return collected
    }

    private fun isShortImportHeader(bytes: ByteArray): Boolean {
        if (bytes.size <= COFF_HEADER_SIZE) return false
        val sig1 = readU16LE(bytes, 0)
        val sig2 = readU16LE(bytes, 2)
        val version = readU16LE(bytes, 4)
        val machine = readU16LE(bytes, 6)
        return sig1 == 0 &&
            sig2 == 0xFFFF &&
            version == 0 &&
            (machine == IMAGE_FILE_MACHINE_AMD64 ||
                machine == IMAGE_FILE_MACHINE_I386 ||
                machine == IMAGE_FILE_MACHINE_ARM64)
    }

    /**
     * Partitions [objectFiles] into DATA-safe DLL export shards so no shard exceeds [maxExportsPerShard]
     * non-excluded defined external symbols (staying well below the Windows PE 65,535 export limit).
     */
    open fun partitionObjectsIntoExportShards(
        objectFiles: List<File>,
        outputDir: File,
        maxExportsPerShard: Int = DEFAULT_MAX_EXPORTS_PER_WINDOWS_DLL
    ): List<WindowsExportShard> {
        if (maxExportsPerShard <= 0) {
            throw IllegalArgumentException("maxExportsPerShard must be positive, got $maxExportsPerShard")
        }
        if (objectFiles.isEmpty()) return emptyList()
        if (countDefinedExternalSymbols(objectFiles) <= maxExportsPerShard) {
            return listOf(WindowsExportShard(0, objectFiles, emptyList()))
        }

        outputDir.mkdirs()
        val shardFilesList = mutableListOf<MutableList<File>>(mutableListOf())
        val shardExportsList = mutableListOf<LinkedHashMap<String, Boolean>>(linkedMapOf())
        val seenExportNames = HashSet<String>()
        val pendingSliced = mutableListOf<PendingSlicedObject>()

        fun ensureShard(k: Int) {
            while (shardFilesList.size <= k) {
                shardFilesList.add(mutableListOf())
                shardExportsList.add(linkedMapOf())
            }
        }

        // Phase 1: Reserve all intact small objects (and weak-external objects) plus all pinned
        // DATA / _Konan_init_ / initializer-array components from oversized objects before packing
        // any movable pure-code components.
        for ((objIdx, objFile) in objectFiles.withIndex()) {
            val parsed = parseCoff(objFile.readBytes(), parseRelocsAndData = true) ?: continue
            val objExternals = LinkedHashMap<String, Boolean>()
            for (sIdx in 1..parsed.numSections) {
                val secChars = parsed.sections[sIdx].characteristics
                for (sym in parsed.symbolsBySection[sIdx]) {
                    if (sym.storageClass == IMAGE_SYM_CLASS_EXTERNAL && !isAutoExportExcludedSymbol(sym.name)) {
                        val isData = isDataSymbol(sym.type, secChars)
                        val prev = objExternals[sym.name]
                        objExternals[sym.name] = if (prev == null) isData else (prev && isData)
                    }
                }
            }
            val newExportCount = objExternals.keys.count { it !in seenExportNames }
            if (parsed.hasWeakExternals || objExternals.size <= maxExportsPerShard / 2) {
                var targetShard = 0
                if (!parsed.hasWeakExternals &&
                    shardExportsList[0].size + newExportCount > maxExportsPerShard
                ) {
                    targetShard = 1
                    ensureShard(targetShard)
                    while (shardExportsList[targetShard].isNotEmpty() &&
                        shardExportsList[targetShard].size + newExportCount > maxExportsPerShard
                    ) {
                        targetShard++
                        ensureShard(targetShard)
                    }
                }
                shardFilesList[targetShard].add(objFile)
                for ((name, isData) in objExternals) {
                    if (seenExportNames.add(name)) {
                        shardExportsList[targetShard][name] = isData
                    }
                }
                continue
            }

            // Slice oversized .o into DATA-safe connected components.
            val numSections = parsed.numSections
            val parent = IntArray(numSections + 1) { it }
            val rank = IntArray(numSections + 1)

            fun find(x: Int): Int {
                var cur = x
                while (parent[cur] != cur) {
                    parent[cur] = parent[parent[cur]]
                    cur = parent[cur]
                }
                return cur
            }

            fun union(a: Int, b: Int) {
                val ra = find(a)
                val rb = find(b)
                if (ra == rb) return
                if (rank[ra] < rank[rb]) {
                    parent[ra] = rb
                } else if (rank[ra] > rank[rb]) {
                    parent[rb] = ra
                } else {
                    parent[rb] = ra
                    rank[ra]++
                }
            }

            for (sIdx in 1..numSections) {
                if (!parsed.keepSection[sIdx]) continue
                val sec = parsed.sections[sIdx]
                val secDef = parsed.secDefBySection[sIdx]
                if (secDef != null &&
                    secDef.selection == IMAGE_COMDAT_SELECT_ASSOCIATIVE &&
                    secDef.assocSec in 1..numSections &&
                    parsed.keepSection[secDef.assocSec]
                ) {
                    union(sIdx, secDef.assocSec)
                }
                val isUnwind = sec.name.startsWith(".pdata") || sec.name.startsWith(".xdata")
                for (rel in sec.relocs) {
                    val targetSym = parsed.symBySlot.getOrNull(rel.symSlot) ?: continue
                    val targetSec = targetSym.secNum
                    if (targetSec in 1..numSections && parsed.keepSection[targetSec]) {
                        val targetIsCode = (parsed.sections[targetSec].characteristics and IMAGE_SCN_CNT_CODE) != 0
                        if (isUnwind || targetSym.storageClass != IMAGE_SYM_CLASS_EXTERNAL || !targetIsCode) {
                            union(sIdx, targetSec)
                        }
                    }
                }
            }

            val compSections = linkedMapOf<Int, MutableList<Int>>()
            val compExternals = LinkedHashMap<Int, LinkedHashMap<String, Boolean>>()
            val compPinned = HashMap<Int, Boolean>()

            for (sIdx in 1..numSections) {
                if (!parsed.keepSection[sIdx]) continue
                val root = find(sIdx)
                compSections.getOrPut(root) { mutableListOf() }.add(sIdx)
                val sec = parsed.sections[sIdx]
                if (sec.name.startsWith(".CRT") ||
                    sec.name.startsWith(".ctors") ||
                    sec.name.startsWith(".dtors") ||
                    sec.name.startsWith(".init_array") ||
                    sec.name.startsWith(".fini_array")
                ) {
                    compPinned[root] = true
                }
                val extMap = compExternals.getOrPut(root) { linkedMapOf() }
                for (sym in parsed.symbolsBySection[sIdx]) {
                    if (sym.storageClass == IMAGE_SYM_CLASS_EXTERNAL && !isAutoExportExcludedSymbol(sym.name)) {
                        val isData = isDataSymbol(sym.type, sec.characteristics)
                        val prev = extMap[sym.name]
                        extMap[sym.name] = if (prev == null) isData else (prev && isData)
                        if (isData || sym.name.startsWith("_Konan_init_")) {
                            compPinned[root] = true
                        }
                    }
                }
            }

            val localShardSections = mutableListOf<MutableList<Int>>(mutableListOf())
            val movableRoots = mutableListOf<Int>()
            for ((root, secIndices) in compSections) {
                val pinned = compPinned[root] == true
                val extMap = compExternals[root].orEmpty()
                if (!pinned && extMap.isEmpty()) continue
                if (pinned) {
                    localShardSections[0].addAll(secIndices)
                    for ((name, isData) in extMap) {
                        if (seenExportNames.add(name)) {
                            shardExportsList[0][name] = isData
                        }
                    }
                } else {
                    movableRoots.add(root)
                }
            }
            movableRoots.sortBy { compSections.getValue(it).first() }
            pendingSliced.add(
                PendingSlicedObject(
                    objIdx = objIdx,
                    objFile = objFile,
                    parsed = parsed,
                    compSections = compSections,
                    compExternals = compExternals,
                    movableRoots = movableRoots,
                    localShardSections = localShardSections
                )
            )
        }

        if (shardExportsList[0].size > maxExportsPerShard) {
            throw GradleException(
                "Shard 0 pinned exports (${shardExportsList[0].size}) already exceed maxExportsPerShard ($maxExportsPerShard)"
            )
        }

        // Phase 2: Bin-pack all movable pure-code components across shards 0..N and emit one COFF object
        // per (pendingSliced, non-empty shard).
        for (pending in pendingSliced) {
            fun ensureLocalShard(k: Int) {
                ensureShard(k)
                while (pending.localShardSections.size <= k) {
                    pending.localShardSections.add(mutableListOf())
                }
            }

            var currentShard = 0
            for (root in pending.movableRoots) {
                val extMap = pending.compExternals.getValue(root)
                val newNamesCount = extMap.keys.count { it !in seenExportNames }
                if (newNamesCount > maxExportsPerShard) {
                    throw GradleException(
                        "Single connected component requires $newNamesCount exports (> maxExportsPerShard=$maxExportsPerShard)"
                    )
                }
                while (shardExportsList[currentShard].size + newNamesCount > maxExportsPerShard) {
                    currentShard++
                    ensureLocalShard(currentShard)
                }
                ensureLocalShard(currentShard)
                pending.localShardSections[currentShard].addAll(pending.compSections.getValue(root))
                for ((name, isData) in extMap) {
                    if (seenExportNames.add(name)) {
                        shardExportsList[currentShard][name] = isData
                    }
                }
            }

            for (k in pending.localShardSections.indices) {
                val secs = pending.localShardSections[k]
                if (secs.isEmpty()) continue
                secs.sort()
                val shardBytes = emitStandardCoffObject(
                    actualMachine = pending.parsed.actualMachine,
                    componentSections = secs,
                    sections = pending.parsed.sections,
                    symBySlot = pending.parsed.symBySlot,
                    secDefBySection = pending.parsed.secDefBySection,
                    symbolsBySection = pending.parsed.symbolsBySection,
                    feat00Symbol = pending.parsed.feat00Symbol
                )
                ensureShard(k)
                val shardObj = File(outputDir, "shard${k}_${pending.objIdx}_${pending.objFile.name}")
                shardObj.writeBytes(shardBytes)
                shardFilesList[k].add(shardObj)
            }
        }

        val shards = ArrayList<WindowsExportShard>(shardFilesList.size)
        for (k in shardFilesList.indices) {
            if (shardFilesList[k].isEmpty()) continue
            shards.add(
                WindowsExportShard(
                    shardIndex = shards.size,
                    objectFiles = shardFilesList[k].toList(),
                    exportedSymbols = shardExportsList[k].entries.map { WindowsExportedSymbol(it.key, it.value) }
                )
            )
        }
        return shards
    }

    internal fun partitionSingleCoffObject(bytes: ByteArray): List<ByteArray> {
        val parsed = parseCoff(bytes, parseRelocsAndData = true) ?: return emptyList()
        val numSections = parsed.numSections

        val parent = IntArray(numSections + 1) { it }
        val rank = IntArray(numSections + 1)

        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            if (rank[ra] < rank[rb]) {
                parent[ra] = rb
            } else if (rank[ra] > rank[rb]) {
                parent[rb] = ra
            } else {
                parent[rb] = ra
                rank[ra]++
            }
        }

        for (sIdx in 1..numSections) {
            if (!parsed.keepSection[sIdx]) continue
            val sec = parsed.sections[sIdx]
            val secDef = parsed.secDefBySection[sIdx]

            if (secDef != null &&
                secDef.selection == IMAGE_COMDAT_SELECT_ASSOCIATIVE &&
                secDef.assocSec in 1..numSections &&
                parsed.keepSection[secDef.assocSec]
            ) {
                union(sIdx, secDef.assocSec)
            }

            val isUnwind = sec.name.startsWith(".pdata") || sec.name.startsWith(".xdata")
            for (rel in sec.relocs) {
                val targetSym = parsed.symBySlot.getOrNull(rel.symSlot) ?: continue
                val targetSec = targetSym.secNum
                if (targetSec in 1..numSections && parsed.keepSection[targetSec]) {
                    if (isUnwind || targetSym.storageClass != IMAGE_SYM_CLASS_EXTERNAL) {
                        union(sIdx, targetSec)
                    }
                }
            }
        }

        val componentSections = linkedMapOf<Int, MutableList<Int>>()
        val componentHasExternal = HashMap<Int, Boolean>()
        for (sIdx in 1..numSections) {
            if (!parsed.keepSection[sIdx]) continue
            val root = find(sIdx)
            componentSections.getOrPut(root) { mutableListOf() }.add(sIdx)
            if (componentHasExternal[root] != true) {
                if (parsed.symbolsBySection[sIdx].any { it.storageClass == IMAGE_SYM_CLASS_EXTERNAL }) {
                    componentHasExternal[root] = true
                }
            }
        }

        val emittedMembers = ArrayList<ByteArray>(componentSections.size)
        for ((root, secIndices) in componentSections) {
            if (componentHasExternal[root] != true) continue
            emittedMembers.add(
                emitStandardCoffObject(
                    actualMachine = parsed.actualMachine,
                    componentSections = secIndices,
                    sections = parsed.sections,
                    symBySlot = parsed.symBySlot,
                    secDefBySection = parsed.secDefBySection,
                    symbolsBySection = parsed.symbolsBySection,
                    feat00Symbol = parsed.feat00Symbol
                )
            )
        }
        return emittedMembers
    }

    private fun parseCoff(bytes: ByteArray, parseRelocsAndData: Boolean): ParsedCoff? {
        if (bytes.size < COFF_HEADER_SIZE) return null

        val w0 = readU16LE(bytes, 0)
        val w1 = readU16LE(bytes, 2)
        val isBigObj = w0 == 0 && w1 == 0xFFFF

        val actualMachine: Int
        val numSections: Int
        val ptrSymTable: Int
        val numSymbols: Int
        val sectionTableOffset: Int
        val symEntrySize: Int

        if (isBigObj) {
            if (bytes.size < BIGOBJ_HEADER_SIZE) return null
            actualMachine = readU16LE(bytes, 6)
            numSections = readU32LE(bytes, 44)
            ptrSymTable = readU32LE(bytes, 48)
            numSymbols = readU32LE(bytes, 52)
            sectionTableOffset = BIGOBJ_HEADER_SIZE
            symEntrySize = 20
        } else {
            actualMachine = w0
            numSections = w1
            ptrSymTable = readU32LE(bytes, 8)
            numSymbols = readU32LE(bytes, 12)
            val optHdrSize = readU16LE(bytes, 16)
            sectionTableOffset = COFF_HEADER_SIZE + optHdrSize
            symEntrySize = 18
        }

        if (numSections <= 0 || ptrSymTable <= 0 || numSymbols <= 0) {
            return null
        }

        val stringTableOffset = ptrSymTable + numSymbols * symEntrySize
        val sections = ArrayList<CoffSection>(numSections + 1)
        sections.add(CoffSection(0, "", 0, ByteArray(0), 0, emptyList()))

        for (sIdx in 1..numSections) {
            val secOff = sectionTableOffset + (sIdx - 1) * 40
            val secName = if (parseRelocsAndData) decodeSectionName(bytes, secOff, stringTableOffset) else ""
            val sizeOfRawData = readU32LE(bytes, secOff + 16)
            val ptrRawData = readU32LE(bytes, secOff + 20)
            val ptrRelocs = readU32LE(bytes, secOff + 24)
            val numRelocsU16 = readU16LE(bytes, secOff + 32)
            val characteristics = readU32LE(bytes, secOff + 36)

            val isBss = (characteristics and IMAGE_SCN_CNT_UNINITIALIZED_DATA) != 0
            val rawData = if (parseRelocsAndData && !isBss && sizeOfRawData > 0 && ptrRawData > 0 && ptrRawData + sizeOfRawData <= bytes.size) {
                bytes.copyOfRange(ptrRawData, ptrRawData + sizeOfRawData)
            } else {
                ByteArray(0)
            }

            val relocs: List<CoffReloc> = if (parseRelocsAndData && ptrRelocs > 0 && (numRelocsU16 > 0 || (characteristics and IMAGE_SCN_LNK_NRELOC_OVFL) != 0)) {
                val hasOvfl = (characteristics and IMAGE_SCN_LNK_NRELOC_OVFL) != 0 && numRelocsU16 == 0xFFFF
                val totalCount: Int
                val firstRelocOff: Int
                if (hasOvfl) {
                    val ovflTotal = readU32LE(bytes, ptrRelocs)
                    totalCount = (ovflTotal - 1).coerceAtLeast(0)
                    firstRelocOff = ptrRelocs + 10
                } else {
                    totalCount = numRelocsU16
                    firstRelocOff = ptrRelocs
                }
                val list = ArrayList<CoffReloc>(totalCount)
                for (r in 0 until totalCount) {
                    val rOff = firstRelocOff + r * 10
                    if (rOff + 10 > bytes.size) break
                    list.add(
                        CoffReloc(
                            rva = readU32LE(bytes, rOff),
                            symSlot = readU32LE(bytes, rOff + 4),
                            type = readU16LE(bytes, rOff + 8)
                        )
                    )
                }
                list
            } else {
                emptyList()
            }

            sections.add(
                CoffSection(
                    index = sIdx,
                    name = secName,
                    sizeOfRawData = sizeOfRawData,
                    rawData = rawData,
                    characteristics = characteristics,
                    relocs = relocs
                )
            )
        }

        val symBySlot = arrayOfNulls<CoffSymbol>(numSymbols)
        val secDefBySection = arrayOfNulls<CoffSymbol>(numSections + 1)
        val symbolsBySection = Array<MutableList<CoffSymbol>>(numSections + 1) { mutableListOf() }
        var feat00Symbol: CoffSymbol? = null
        var hasWeakExternals = false

        var slot = 0
        while (slot < numSymbols) {
            val off = ptrSymTable + slot * symEntrySize
            if (off + symEntrySize > bytes.size) break

            val nameZero = readU32LE(bytes, off)
            val symName = if (nameZero != 0) {
                readFixedCString(bytes, off, 8)
            } else {
                val strOff = stringTableOffset + readU32LE(bytes, off + 4)
                readNullTerminatedString(bytes, strOff)
            }

            val value = readU32LE(bytes, off + 8)
            val secNum: Int
            val type: Int
            val storageClass: Int
            val auxCount: Int
            if (isBigObj) {
                secNum = readU32LE(bytes, off + 12)
                type = readU16LE(bytes, off + 16)
                storageClass = bytes[off + 18].toInt() and 0xFF
                auxCount = bytes[off + 19].toInt() and 0xFF
            } else {
                secNum = readI16LE(bytes, off + 12)
                type = readU16LE(bytes, off + 14)
                storageClass = bytes[off + 16].toInt() and 0xFF
                auxCount = bytes[off + 17].toInt() and 0xFF
            }

            if (storageClass == IMAGE_SYM_CLASS_WEAK_EXTERNAL) {
                hasWeakExternals = true
            }

            var checkSum = 0
            var assocSec = 0
            var selection = 0
            val isSecDef = parseRelocsAndData &&
                storageClass == IMAGE_SYM_CLASS_STATIC &&
                auxCount >= 1 &&
                secNum in 1..numSections
            if (isSecDef) {
                val auxOff = off + symEntrySize
                if (auxOff + 18 <= bytes.size) {
                    checkSum = readU32LE(bytes, auxOff + 8)
                    selection = bytes[auxOff + 14].toInt() and 0xFF
                    assocSec = if (isBigObj) {
                        readU16LE(bytes, auxOff + 12) or (readU16LE(bytes, auxOff + 16) shl 16)
                    } else {
                        readU16LE(bytes, auxOff + 12)
                    }
                }
            }

            val parsedSym = CoffSymbol(
                slot = slot,
                name = symName,
                value = value,
                secNum = secNum,
                type = type,
                storageClass = storageClass,
                auxCount = auxCount,
                checkSum = checkSum,
                assocSec = assocSec,
                selection = selection
            )
            symBySlot[slot] = parsedSym

            if (storageClass != IMAGE_SYM_CLASS_FILE && secNum != -2) {
                if (secNum == -1 && symName == "@feat.00") {
                    feat00Symbol = parsedSym
                } else if (isSecDef) {
                    if (secDefBySection[secNum] == null) {
                        secDefBySection[secNum] = parsedSym
                    }
                } else if (secNum in 1..numSections) {
                    symbolsBySection[secNum].add(parsedSym)
                }
            }

            slot += 1 + auxCount
        }

        val keepSection = BooleanArray(numSections + 1)
        if (parseRelocsAndData) {
            for (sIdx in 1..numSections) {
                val sec = sections[sIdx]
                val isDebugOrDirective = sec.name == ".drectve" ||
                    sec.name == ".llvm_addrsig" ||
                    sec.name.startsWith(".debug")
                if (isDebugOrDirective) continue

                val isEmptyUnnamed = sec.sizeOfRawData == 0 &&
                    sec.relocs.isEmpty() &&
                    (sec.characteristics and IMAGE_SCN_CNT_UNINITIALIZED_DATA) == 0 &&
                    symbolsBySection[sIdx].isEmpty()
                if (isEmptyUnnamed) continue

                keepSection[sIdx] = true
            }
        }

        return ParsedCoff(
            actualMachine = actualMachine,
            numSections = numSections,
            sections = sections,
            symBySlot = symBySlot,
            secDefBySection = secDefBySection,
            symbolsBySection = symbolsBySection,
            feat00Symbol = feat00Symbol,
            keepSection = keepSection,
            hasWeakExternals = hasWeakExternals
        )
    }

    private fun emitStandardCoffObject(
        actualMachine: Int,
        componentSections: List<Int>,
        sections: List<CoffSection>,
        symBySlot: Array<CoffSymbol?>,
        secDefBySection: Array<CoffSymbol?>,
        symbolsBySection: Array<MutableList<CoffSymbol>>,
        feat00Symbol: CoffSymbol?
    ): ByteArray {
        val emitBigObj = componentSections.size > 0xFFFE
        val headerBaseSize = if (emitBigObj) BIGOBJ_HEADER_SIZE else COFF_HEADER_SIZE
        val symEntrySize = if (emitBigObj) 20 else 18

        val oldToNewSec = HashMap<Int, Int>(componentSections.size * 2)
        componentSections.forEachIndexed { idx, oldSec ->
            oldToNewSec[oldSec] = idx + 1
        }

        val outSymbols = ArrayList<OutSymbol>(componentSections.size * 4)
        val oldSlotToNewSlot = HashMap<Int, Int>(componentSections.size * 4)
        var nextSlot = 0

        if (feat00Symbol != null) {
            val featBytes = feat00Symbol.name.toByteArray(Charsets.UTF_8)
            oldSlotToNewSlot[feat00Symbol.slot] = nextSlot
            outSymbols.add(
                OutSymbol(
                    nameBytes = featBytes,
                    value = feat00Symbol.value,
                    secNum = -1,
                    type = feat00Symbol.type,
                    storageClass = feat00Symbol.storageClass,
                    auxCount = 0
                )
            )
            nextSlot += 1
        }

        for (oldSec in componentSections) {
            val sec = sections[oldSec]
            val newSec = oldToNewSec.getValue(oldSec)
            val origSecDef = secDefBySection[oldSec]
            val assocNewSec = if (origSecDef != null && origSecDef.selection == IMAGE_COMDAT_SELECT_ASSOCIATIVE) {
                oldToNewSec[origSecDef.assocSec] ?: 0
            } else {
                0
            }
            val secNameBytes = sec.name.toByteArray(Charsets.UTF_8)
            if (origSecDef != null) {
                oldSlotToNewSlot[origSecDef.slot] = nextSlot
            }
            outSymbols.add(
                OutSymbol(
                    nameBytes = secNameBytes,
                    value = 0,
                    secNum = newSec,
                    type = 0,
                    storageClass = IMAGE_SYM_CLASS_STATIC,
                    auxCount = 1,
                    auxLength = sec.sizeOfRawData,
                    auxNumRelocs = sec.relocs.size.coerceAtMost(0xFFFF),
                    auxCheckSum = origSecDef?.checkSum ?: 0,
                    auxNumber = assocNewSec,
                    auxSelection = origSecDef?.selection ?: 0
                )
            )
            nextSlot += 2
        }

        for (oldSec in componentSections) {
            val newSec = oldToNewSec.getValue(oldSec)
            for (sym in symbolsBySection[oldSec]) {
                if (oldSlotToNewSlot.containsKey(sym.slot)) continue
                oldSlotToNewSlot[sym.slot] = nextSlot
                outSymbols.add(
                    OutSymbol(
                        nameBytes = sym.name.toByteArray(Charsets.UTF_8),
                        value = sym.value,
                        secNum = newSec,
                        type = sym.type,
                        storageClass = sym.storageClass,
                        auxCount = 0
                    )
                )
                nextSlot += 1
            }
        }

        val undefSlotByName = HashMap<String, Int>()
        val absSlotByKey = HashMap<String, Int>()
        for (oldSec in componentSections) {
            val sec = sections[oldSec]
            for (rel in sec.relocs) {
                if (oldSlotToNewSlot.containsKey(rel.symSlot)) continue
                val origSym = symBySlot.getOrNull(rel.symSlot)
                    ?: error("Relocation references missing symbol slot ${rel.symSlot} in section ${sec.name}")
                if (origSym.secNum == -1) {
                    val absKey = "${origSym.name}|${origSym.value}|${origSym.storageClass}"
                    val mapped = absSlotByKey.getOrPut(absKey) {
                        val allocated = nextSlot
                        outSymbols.add(
                            OutSymbol(
                                nameBytes = origSym.name.toByteArray(Charsets.UTF_8),
                                value = origSym.value,
                                secNum = -1,
                                type = origSym.type,
                                storageClass = origSym.storageClass,
                                auxCount = 0
                            )
                        )
                        nextSlot += 1
                        allocated
                    }
                    oldSlotToNewSlot[rel.symSlot] = mapped
                } else {
                    val mapped = undefSlotByName.getOrPut(origSym.name) {
                        val allocated = nextSlot
                        outSymbols.add(
                            OutSymbol(
                                nameBytes = origSym.name.toByteArray(Charsets.UTF_8),
                                value = 0,
                                secNum = 0,
                                type = origSym.type,
                                storageClass = IMAGE_SYM_CLASS_EXTERNAL,
                                auxCount = 0
                            )
                        )
                        nextSlot += 1
                        allocated
                    }
                    oldSlotToNewSlot[rel.symSlot] = mapped
                }
            }
        }

        val strTable = ByteArrayOutputStream(256)
        strTable.write(0)
        strTable.write(0)
        strTable.write(0)
        strTable.write(0)

        fun internString(strBytes: ByteArray): Int {
            val off = strTable.size()
            strTable.write(strBytes)
            strTable.write(0)
            return off
        }

        val sectionHeaderNames = ArrayList<ByteArray>(componentSections.size)
        for (oldSec in componentSections) {
            val secNameBytes = sections[oldSec].name.toByteArray(Charsets.UTF_8)
            val hdrName = ByteArray(8)
            if (secNameBytes.size <= 8 && (secNameBytes.isEmpty() || secNameBytes[0] != '/'.code.toByte())) {
                secNameBytes.copyInto(hdrName, 0)
            } else {
                val off = internString(secNameBytes)
                val encoded = encodeLongSectionNameOffset(off).toByteArray(Charsets.US_ASCII)
                encoded.copyInto(hdrName, 0)
            }
            sectionHeaderNames.add(hdrName)
        }

        val symbolHeaderNames = ArrayList<ByteArray>(outSymbols.size)
        for (sym in outSymbols) {
            val nameField = ByteArray(8)
            if (sym.nameBytes.size <= 8) {
                sym.nameBytes.copyInto(nameField, 0)
            } else {
                val off = internString(sym.nameBytes)
                writeU32LE(nameField, 4, off)
            }
            symbolHeaderNames.add(nameField)
        }

        val strTableBytes = strTable.toByteArray()
        writeU32LE(strTableBytes, 0, strTableBytes.size)

        val numSec = componentSections.size
        val headerSize = headerBaseSize + numSec * 40
        var cursor = headerSize

        val ptrRawDataOut = IntArray(numSec)
        val ptrRelocsOut = IntArray(numSec)
        val numRelocsU16Out = IntArray(numSec)
        val characteristicsOut = IntArray(numSec)
        val hasOvflOut = BooleanArray(numSec)

        for (i in componentSections.indices) {
            val sec = sections[componentSections[i]]
            val isBss = (sec.characteristics and IMAGE_SCN_CNT_UNINITIALIZED_DATA) != 0
            if (!isBss && sec.sizeOfRawData > 0 && sec.rawData.isNotEmpty()) {
                ptrRawDataOut[i] = cursor
                cursor += sec.rawData.size
            } else {
                ptrRawDataOut[i] = 0
            }

            if (sec.relocs.isNotEmpty()) {
                ptrRelocsOut[i] = cursor
                if (sec.relocs.size >= 0xFFFF) {
                    hasOvflOut[i] = true
                    numRelocsU16Out[i] = 0xFFFF
                    characteristicsOut[i] = sec.characteristics or IMAGE_SCN_LNK_NRELOC_OVFL
                    cursor += (sec.relocs.size + 1) * 10
                } else {
                    hasOvflOut[i] = false
                    numRelocsU16Out[i] = sec.relocs.size
                    characteristicsOut[i] = sec.characteristics and IMAGE_SCN_LNK_NRELOC_OVFL.inv()
                    cursor += sec.relocs.size * 10
                }
            } else {
                ptrRelocsOut[i] = 0
                numRelocsU16Out[i] = 0
                characteristicsOut[i] = sec.characteristics and IMAGE_SCN_LNK_NRELOC_OVFL.inv()
            }
        }

        val symTableStart = cursor
        val symTableSize = nextSlot * symEntrySize
        val totalSize = symTableStart + symTableSize + strTableBytes.size
        val out = ByteArray(totalSize)

        if (emitBigObj) {
            writeU16LE(out, 0, 0)
            writeU16LE(out, 2, 0xFFFF)
            writeU16LE(out, 4, 2)
            writeU16LE(out, 6, actualMachine)
            writeU32LE(out, 8, 0)
            BIGOBJ_CLASS_ID.copyInto(out, 12)
            writeU32LE(out, 44, numSec)
            writeU32LE(out, 48, symTableStart)
            writeU32LE(out, 52, nextSlot)
        } else {
            writeU16LE(out, 0, actualMachine)
            writeU16LE(out, 2, numSec)
            writeU32LE(out, 4, 0)
            writeU32LE(out, 8, symTableStart)
            writeU32LE(out, 12, nextSlot)
            writeU16LE(out, 16, 0)
            writeU16LE(out, 18, 0)
        }

        for (i in componentSections.indices) {
            val sec = sections[componentSections[i]]
            val shOff = headerBaseSize + i * 40
            sectionHeaderNames[i].copyInto(out, shOff)
            writeU32LE(out, shOff + 8, 0)
            writeU32LE(out, shOff + 12, 0)
            writeU32LE(out, shOff + 16, sec.sizeOfRawData)
            writeU32LE(out, shOff + 20, ptrRawDataOut[i])
            writeU32LE(out, shOff + 24, ptrRelocsOut[i])
            writeU32LE(out, shOff + 28, 0)
            writeU16LE(out, shOff + 32, numRelocsU16Out[i])
            writeU16LE(out, shOff + 34, 0)
            writeU32LE(out, shOff + 36, characteristicsOut[i])
        }

        for (i in componentSections.indices) {
            val sec = sections[componentSections[i]]
            if (ptrRawDataOut[i] != 0 && sec.rawData.isNotEmpty()) {
                sec.rawData.copyInto(out, ptrRawDataOut[i])
            }
            if (ptrRelocsOut[i] != 0 && sec.relocs.isNotEmpty()) {
                var relPos = ptrRelocsOut[i]
                if (hasOvflOut[i]) {
                    writeU32LE(out, relPos, sec.relocs.size + 1)
                    writeU32LE(out, relPos + 4, 0)
                    writeU16LE(out, relPos + 8, 0)
                    relPos += 10
                }
                for (rel in sec.relocs) {
                    writeU32LE(out, relPos, rel.rva)
                    writeU32LE(out, relPos + 4, oldSlotToNewSlot.getValue(rel.symSlot))
                    writeU16LE(out, relPos + 8, rel.type)
                    relPos += 10
                }
            }
        }

        var symPos = symTableStart
        for (i in outSymbols.indices) {
            val sym = outSymbols[i]
            symbolHeaderNames[i].copyInto(out, symPos)
            writeU32LE(out, symPos + 8, sym.value)
            if (emitBigObj) {
                writeU32LE(out, symPos + 12, sym.secNum)
                writeU16LE(out, symPos + 16, sym.type)
                out[symPos + 18] = (sym.storageClass and 0xFF).toByte()
                out[symPos + 19] = (sym.auxCount and 0xFF).toByte()
                symPos += 20

                if (sym.auxCount == 1) {
                    writeU32LE(out, symPos, sym.auxLength)
                    writeU16LE(out, symPos + 4, sym.auxNumRelocs)
                    writeU16LE(out, symPos + 6, 0)
                    writeU32LE(out, symPos + 8, sym.auxCheckSum)
                    writeU16LE(out, symPos + 12, sym.auxNumber and 0xFFFF)
                    out[symPos + 14] = (sym.auxSelection and 0xFF).toByte()
                    out[symPos + 15] = 0
                    writeU16LE(out, symPos + 16, (sym.auxNumber ushr 16) and 0xFFFF)
                    writeU16LE(out, symPos + 18, 0)
                    symPos += 20
                }
            } else {
                writeI16LE(out, symPos + 12, sym.secNum)
                writeU16LE(out, symPos + 14, sym.type)
                out[symPos + 16] = (sym.storageClass and 0xFF).toByte()
                out[symPos + 17] = (sym.auxCount and 0xFF).toByte()
                symPos += 18

                if (sym.auxCount == 1) {
                    writeU32LE(out, symPos, sym.auxLength)
                    writeU16LE(out, symPos + 4, sym.auxNumRelocs)
                    writeU16LE(out, symPos + 6, 0)
                    writeU32LE(out, symPos + 8, sym.auxCheckSum)
                    writeU16LE(out, symPos + 12, sym.auxNumber)
                    out[symPos + 14] = (sym.auxSelection and 0xFF).toByte()
                    out[symPos + 15] = 0
                    out[symPos + 16] = 0
                    out[symPos + 17] = 0
                    symPos += 18
                }
            }
        }
        check(symPos == symTableStart + symTableSize) {
            "COFF symbol table write mismatch: $symPos != ${symTableStart + symTableSize}"
        }

        strTableBytes.copyInto(out, symTableStart + symTableSize)
        return out
    }

    private fun encodeLongSectionNameOffset(offset: Int): String {
        if (offset in 0..MAX_DECIMAL_SECTION_STR_OFFSET) {
            return "/$offset"
        }
        check(offset >= 0) {
            "COFF section name string table offset negative: $offset"
        }
        return buildString(8) {
            append("//")
            for (shift in intArrayOf(30, 24, 18, 12, 6, 0)) {
                append(COFF_BASE64_ALPHABET[(offset ushr shift) and 0x3F])
            }
        }
    }

    private fun decodeSectionName(bytes: ByteArray, secOff: Int, stringTableOffset: Int): String {
        val raw = readFixedCString(bytes, secOff, 8)
        if (!raw.startsWith("/")) return raw
        if (raw.startsWith("//") && raw.length == 8) {
            var acc = 0L
            for (idx in 2 until 8) {
                val digit = COFF_BASE64_ALPHABET.indexOf(raw[idx])
                if (digit < 0) return raw
                acc = (acc shl 6) or digit.toLong()
            }
            if (acc < 0L || acc > Int.MAX_VALUE.toLong()) return raw
            return readNullTerminatedString(bytes, stringTableOffset + acc.toInt())
        }
        val decOff = raw.substring(1).trim { it == '\u0000' || it == ' ' }.toIntOrNull() ?: return raw
        return readNullTerminatedString(bytes, stringTableOffset + decOff)
    }

    private fun readU16LE(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    private fun readI16LE(bytes: ByteArray, off: Int): Int {
        val v = readU16LE(bytes, off)
        return if ((v and 0x8000) != 0) v or -0x10000 else v
    }

    private fun readU32LE(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    private fun writeU16LE(bytes: ByteArray, off: Int, v: Int) {
        bytes[off] = (v and 0xFF).toByte()
        bytes[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun writeI16LE(bytes: ByteArray, off: Int, v: Int) = writeU16LE(bytes, off, v)

    private fun writeU32LE(bytes: ByteArray, off: Int, v: Int) {
        bytes[off] = (v and 0xFF).toByte()
        bytes[off + 1] = ((v ushr 8) and 0xFF).toByte()
        bytes[off + 2] = ((v ushr 16) and 0xFF).toByte()
        bytes[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun readFixedCString(bytes: ByteArray, off: Int, maxLen: Int): String {
        var len = 0
        while (len < maxLen && off + len < bytes.size && bytes[off + len] != 0.toByte()) {
            len++
        }
        return String(bytes, off, len, Charsets.UTF_8)
    }

    private fun readNullTerminatedString(bytes: ByteArray, off: Int): String {
        if (off < 0 || off >= bytes.size) return ""
        var end = off
        while (end < bytes.size && bytes[end] != 0.toByte()) {
            end++
        }
        return String(bytes, off, end - off, Charsets.UTF_8)
    }

    private fun isKnownCoffMachine(bytes: ByteArray): Boolean {
        if (bytes.size < COFF_HEADER_SIZE) return false
        val machine = ByteBuffer.wrap(bytes, 0, 2).order(ByteOrder.LITTLE_ENDIAN).getShort(0).toInt() and 0xFFFF
        return machine == IMAGE_FILE_MACHINE_AMD64 ||
            machine == IMAGE_FILE_MACHINE_I386 ||
            machine == IMAGE_FILE_MACHINE_ARM64
    }

    private fun isBigObjHeader(bytes: ByteArray): Boolean {
        if (bytes.size < BIGOBJ_HEADER_SIZE) return false
        val buf = ByteBuffer.wrap(bytes, 0, BIGOBJ_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        val w0 = buf.getShort(0).toInt() and 0xFFFF
        val w1 = buf.getShort(2).toInt() and 0xFFFF
        if (w0 != 0 || w1 != 0xFFFF) return false
        val bigMachine = buf.getShort(6).toInt() and 0xFFFF
        return bigMachine == IMAGE_FILE_MACHINE_AMD64 ||
            bigMachine == IMAGE_FILE_MACHINE_I386 ||
            bigMachine == IMAGE_FILE_MACHINE_ARM64
    }

    companion object {
        const val COFF_HEADER_SIZE = 20
        const val BIGOBJ_HEADER_SIZE = 56
        const val AR_MEMBER_HEADER_SIZE = 60
        const val IMAGE_FILE_MACHINE_I386 = 0x014C
        const val IMAGE_FILE_MACHINE_AMD64 = 0x8664
        const val IMAGE_FILE_MACHINE_ARM64 = 0xAA64
        const val DEFAULT_MAX_SECTIONS_PER_BUCKET = 55_000
        const val DEFAULT_MAX_SYMBOLS_PER_BUCKET = 48_000
        const val DEFAULT_MAX_OBJECTS_PER_BUCKET = 2_000
        const val DEFAULT_MAX_EXPORTS_PER_WINDOWS_DLL = 48_000

        private const val IMAGE_SCN_CNT_CODE = 0x00000020
        private const val IMAGE_SCN_CNT_UNINITIALIZED_DATA = 0x00000080
        private const val IMAGE_SCN_LNK_NRELOC_OVFL = 0x01000000
        private const val IMAGE_SYM_CLASS_EXTERNAL = 2
        private const val IMAGE_SYM_CLASS_STATIC = 3
        private const val IMAGE_SYM_CLASS_FILE = 103
        private const val IMAGE_SYM_CLASS_WEAK_EXTERNAL = 105
        private const val IMAGE_COMDAT_SELECT_ASSOCIATIVE = 5

        fun isAutoExportExcludedSymbol(name: String): Boolean {
            if (name.isBlank()) return true
            return name.startsWith(".refptr.") ||
                name.startsWith("__imp_") ||
                name.startsWith("__real@") ||
                name.startsWith("__xmm@") ||
                name == "@feat.00" ||
                name == "_fltused"
        }

        private fun isDataSymbol(symType: Int, sectionCharacteristics: Int): Boolean =
            (sectionCharacteristics and IMAGE_SCN_CNT_CODE) == 0 && (symType and 0xF0) != 0x20

        fun writeWindowsModuleDefFile(
            libraryName: String,
            exports: List<WindowsExportedSymbol>,
            defFile: File
        ) {
            defFile.parentFile?.mkdirs()
            val text = buildString {
                appendLine("LIBRARY $libraryName")
                appendLine("EXPORTS")
                for (sym in exports.sortedBy { it.name }) {
                    val escaped = sym.name.replace("\"", "\"\"")
                    if (sym.isData) {
                        appendLine("  \"$escaped\" DATA")
                    } else {
                        appendLine("  \"$escaped\"")
                    }
                }
            }
            defFile.writeText(text, Charsets.UTF_8)
        }

        fun parseWindowsModuleDefExports(defFile: File?): List<WindowsExportedSymbol> {
            if (defFile == null || !defFile.isFile) return emptyList()
            val result = mutableListOf<WindowsExportedSymbol>()
            var inExports = false
            for (rawLine in defFile.readLines(Charsets.UTF_8)) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith(";")) continue
                val upper = line.uppercase(Locale.ROOT)
                if (upper == "EXPORTS") {
                    inExports = true
                    continue
                }
                if (!inExports) continue
                if (upper.startsWith("LIBRARY ") || upper.startsWith("NAME ") || upper.startsWith("SECTIONS")) {
                    inExports = false
                    continue
                }
                val isData: Boolean
                val namePart: String
                if (line.startsWith("\"")) {
                    val sb = StringBuilder()
                    var idx = 1
                    while (idx < line.length) {
                        val ch = line[idx]
                        if (ch == '"') {
                            if (idx + 1 < line.length && line[idx + 1] == '"') {
                                sb.append('"')
                                idx += 2
                                continue
                            }
                            idx++
                            break
                        }
                        sb.append(ch)
                        idx++
                    }
                    namePart = sb.toString()
                    val tail = line.substring(idx).trim().uppercase(Locale.ROOT)
                    isData = Regex("(^|\\s)DATA(\\s|$)").containsMatchIn(tail)
                } else {
                    val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
                    namePart = tokens.firstOrNull().orEmpty()
                    isData = tokens.drop(1).any { it.equals("DATA", ignoreCase = true) }
                }
                if (namePart.isNotEmpty() && !isAutoExportExcludedSymbol(namePart)) {
                    result.add(WindowsExportedSymbol(namePart, isData))
                }
            }
            return result
        }

        private val AR_MAGIC = "!<arch>\n".toByteArray(Charsets.US_ASCII)
        private val BIGOBJ_CLASS_ID = byteArrayOf(
            0xC7.toByte(), 0xA1.toByte(), 0xBA.toByte(), 0xD1.toByte(),
            0xEE.toByte(), 0xBA.toByte(), 0xA9.toByte(), 0x4B,
            0xAF.toByte(), 0x20, 0xFA.toByte(), 0xF6.toByte(),
            0x6A, 0xA4.toByte(), 0xDC.toByte(), 0xB8.toByte()
        )
        private const val AR_FMAG_0 = '`'.code.toByte()
        private const val AR_FMAG_1 = '\n'.code.toByte()
        private const val COFF_BASE64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        private const val MAX_DECIMAL_SECTION_STR_OFFSET = 9_999_999
        private val EXCLUDE_SYMBOLS_DIRECTIVE_REGEX = Regex(
            "(?i)[-/]exclude-symbols:(?:\"[^\"]*\"|\\S+)"
        )
    }
}
