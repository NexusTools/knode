package com.nexustools.knode.jest.gradle

import org.gradle.api.logging.Logger
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.Base64
import java.util.Locale

/**
 * Converts V8/Node/CDP raw JSON coverage files into standard `lcov.info` and `coverage.csv` reports,
 * mapping generated JS offsets back to original Kotlin/JS source lines via SourceMap v3 VLQ mappings
 * when `.map` files are available.
 */
object KJestV8CoverageConverter {
    private data class V8Range(
        val startOffset: Int,
        val endOffset: Int,
        val count: Long
    )

    private data class SourceMapMapping(
        val genLine: Int,
        val genCol: Int,
        val sourceIndex: Int,
        val origLine: Int,
        val origCol: Int
    )

    private data class ParsedSourceMap(
        val sourceRoot: String,
        val sources: List<String>,
        val mappingsByGenLine: Map<Int, List<SourceMapMapping>>
    )

    fun convertV8DirectoryToLcovAndCsv(
        rawDir: File,
        outputDir: File,
        sourceRootDir: File? = null,
        logger: Logger? = null
    ) {
        outputDir.mkdirs()
        val jsonFiles = rawDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()

        // filePath -> (1-based line -> max hit count)
        val lineHitsByFile = linkedMapOf<String, MutableMap<Int, Long>>()

        for (jsonFile in jsonFiles) {
            val parsed = try {
                KJestJsonParser.parse(jsonFile.readText(Charsets.UTF_8))
            } catch (err: IOException) {
                logger?.warn("Failed to read V8 coverage file ${jsonFile.absolutePath}: ${err.message}")
                null
            } catch (err: IllegalArgumentException) {
                logger?.warn("Failed to parse V8 coverage JSON ${jsonFile.absolutePath}: ${err.message}")
                null
            }
            val rootObj = parsed as? Map<*, *> ?: continue
            val resultList = rootObj["result"] as? List<*> ?: continue

            for (entryAny in resultList) {
                val entry = entryAny as? Map<*, *> ?: continue
                val url = entry["url"] as? String ?: continue
                if (!isInspectableScriptUrl(url)) continue

                val jsFile = resolveScriptFile(url, sourceRootDir, logger) ?: continue
                val jsText = try {
                    jsFile.readText(Charsets.UTF_8)
                } catch (err: IOException) {
                    logger?.warn("Failed to read covered script ${jsFile.absolutePath}: ${err.message}")
                    null
                } ?: continue
                if (jsText.isEmpty()) continue

                val functions = entry["functions"] as? List<*> ?: continue
                val ranges = collectRanges(functions)
                if (ranges.isEmpty()) continue

                val lineStarts = computeLineStarts(jsText)
                val jsLineCounts = computeJsLineCounts(jsText, lineStarts, ranges)
                if (jsLineCounts.isEmpty()) continue

                val sourceMap = loadSourceMap(jsFile, jsText, logger)
                if (sourceMap != null && sourceMap.mappingsByGenLine.isNotEmpty() && sourceMap.sources.isNotEmpty()) {
                    var mappedAny = false
                    for ((genLine1, hits) in jsLineCounts) {
                        val genLine0 = genLine1 - 1
                        val segments = sourceMap.mappingsByGenLine[genLine0] ?: continue
                        for (seg in segments) {
                            val rawSrc = sourceMap.sources.getOrNull(seg.sourceIndex) ?: continue
                            val resolvedSrc = resolveOriginalSourcePath(rawSrc, sourceMap.sourceRoot, jsFile, sourceRootDir)
                            val origLine1 = seg.origLine + 1
                            if (origLine1 <= 0) continue
                            val mapForFile = lineHitsByFile.getOrPut(resolvedSrc) { linkedMapOf() }
                            val prev = mapForFile[origLine1]
                            mapForFile[origLine1] = if (prev == null) hits else maxOf(prev, hits)
                            mappedAny = true
                        }
                    }
                    if (mappedAny) continue
                }

                val jsDisplayPath = formatDisplayPath(jsFile, sourceRootDir)
                val mapForFile = lineHitsByFile.getOrPut(jsDisplayPath) { linkedMapOf() }
                for ((line1, hits) in jsLineCounts) {
                    val prev = mapForFile[line1]
                    mapForFile[line1] = if (prev == null) hits else maxOf(prev, hits)
                }
            }
        }

        writeLcovAndCsv(outputDir, lineHitsByFile)
    }

    private fun isInspectableScriptUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (url.startsWith("node:") || url.startsWith("node/") || url.startsWith("chrome-extension:") || url.startsWith("devtools:")) {
            return false
        }
        return true
    }

    private fun resolveScriptFile(url: String, sourceRootDir: File?, logger: Logger? = null): File? {
        if (url.startsWith("file://", ignoreCase = true)) {
            val fromUri = try {
                File(URI(url))
            } catch (err: URISyntaxException) {
                logger?.warn("Malformed file URI in V8 coverage '$url': ${err.message}")
                null
            } catch (err: IllegalArgumentException) {
                logger?.warn("Non-file URI in V8 coverage '$url': ${err.message}")
                null
            }
            if (fromUri != null && fromUri.isFile) return fromUri
        }
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            val uriPath = try {
                URI(url).path?.trimStart('/')
            } catch (err: URISyntaxException) {
                logger?.warn("Malformed HTTP URI in V8 coverage '$url': ${err.message}")
                null
            } ?: return null
            if (uriPath.isNotEmpty() && sourceRootDir != null) {
                val candidate = File(sourceRootDir, uriPath)
                if (candidate.isFile) return candidate
            }
            return null
        }
        val direct = File(url)
        if (direct.isFile) return direct
        if (sourceRootDir != null) {
            val rel = File(sourceRootDir, url.trimStart('/', '\\'))
            if (rel.isFile) return rel
            val byName = File(sourceRootDir, direct.name)
            if (byName.isFile) return byName
        }
        return null
    }

    private fun collectRanges(functions: List<*>): List<V8Range> {
        val out = mutableListOf<V8Range>()
        for (fnAny in functions) {
            val fn = fnAny as? Map<*, *> ?: continue
            val fnRanges = fn["ranges"] as? List<*> ?: continue
            for (rAny in fnRanges) {
                val r = rAny as? Map<*, *> ?: continue
                val start = (r["startOffset"] as? Number)?.toInt() ?: continue
                val end = (r["endOffset"] as? Number)?.toInt() ?: continue
                val count = (r["count"] as? Number)?.toLong() ?: 0L
                if (end > start) {
                    out.add(V8Range(start, end, count))
                }
            }
        }
        // Sort innermost (shortest span) first so lookup finds the most specific range first.
        out.sortWith(compareBy<V8Range> { it.endOffset - it.startOffset }.thenBy { it.startOffset })
        return out
    }

    private fun computeLineStarts(text: String): IntArray {
        val starts = mutableListOf(0)
        for (i in text.indices) {
            if (text[i] == '\n' && i + 1 < text.length) {
                starts.add(i + 1)
            }
        }
        return starts.toIntArray()
    }

    private fun computeJsLineCounts(
        text: String,
        lineStarts: IntArray,
        sortedInnermostFirst: List<V8Range>
    ): Map<Int, Long> {
        val result = linkedMapOf<Int, Long>()
        for (lineIdx in lineStarts.indices) {
            val lineStart = lineStarts[lineIdx]
            val rawEnd = if (lineIdx + 1 < lineStarts.size) lineStarts[lineIdx + 1] - 1 else text.length
            val lineEnd = if (rawEnd > lineStart && text[rawEnd - 1] == '\r') rawEnd - 1 else rawEnd
            if (lineEnd <= lineStart) continue

            var firstNonWs = lineStart
            while (firstNonWs < lineEnd && text[firstNonWs].isWhitespace()) {
                firstNonWs++
            }
            if (firstNonWs >= lineEnd) continue

            // Skip pure sourceMappingURL comment lines
            val trimmedSlice = text.substring(firstNonWs, lineEnd)
            if (trimmedSlice.startsWith("//# sourceMappingURL=") || trimmedSlice.startsWith("//@ sourceMappingURL=")) {
                continue
            }

            var matchedCount: Long? = null
            for (r in sortedInnermostFirst) {
                if (firstNonWs >= r.startOffset && firstNonWs < r.endOffset) {
                    matchedCount = r.count
                    break
                }
            }
            if (matchedCount != null) {
                result[lineIdx + 1] = matchedCount
            }
        }
        return result
    }

    private fun loadSourceMap(jsFile: File, jsText: String, logger: Logger? = null): ParsedSourceMap? {
        val tail = if (jsText.length > 2048) jsText.substring(jsText.length - 2048) else jsText
        val match = SOURCE_MAP_URL_REGEX.findAll(tail).lastOrNull()
        val ref = match?.groupValues?.get(1)?.trim()

        val mapJsonText = when {
            ref != null && ref.startsWith("data:", ignoreCase = true) -> {
                val base64Marker = ";base64,"
                val idx = ref.indexOf(base64Marker, ignoreCase = true)
                if (idx >= 0) {
                    val encoded = ref.substring(idx + base64Marker.length)
                    try {
                        String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                    } catch (err: IllegalArgumentException) {
                        logger?.warn("Invalid base64 inline SourceMap in ${jsFile.absolutePath}: ${err.message}")
                        null
                    }
                } else {
                    null
                }
            }
            ref != null -> {
                val candidate = File(jsFile.parentFile, ref)
                if (candidate.isFile) {
                    try {
                        candidate.readText(Charsets.UTF_8)
                    } catch (err: IOException) {
                        logger?.warn("Failed to read SourceMap ${candidate.absolutePath}: ${err.message}")
                        null
                    }
                } else {
                    null
                }
            }
            else -> {
                val fallback = File(jsFile.parentFile, "${jsFile.name}.map")
                if (fallback.isFile) {
                    try {
                        fallback.readText(Charsets.UTF_8)
                    } catch (err: IOException) {
                        logger?.warn("Failed to read fallback SourceMap ${fallback.absolutePath}: ${err.message}")
                        null
                    }
                } else {
                    null
                }
            }
        } ?: return null

        val root = try {
            KJestJsonParser.parse(mapJsonText) as? Map<*, *>
        } catch (err: IllegalArgumentException) {
            logger?.warn("Invalid SourceMap JSON for ${jsFile.absolutePath}: ${err.message}")
            null
        } ?: return null
        val sourceRoot = (root["sourceRoot"] as? String).orEmpty()
        val sources = (root["sources"] as? List<*>)?.mapNotNull { it as? String }.orEmpty()
        val mappingsStr = root["mappings"] as? String ?: return null
        val decoded = decodeVlqMappings(mappingsStr)
        return ParsedSourceMap(sourceRoot, sources, decoded)
    }

    private fun decodeVlqMappings(mappings: String): Map<Int, List<SourceMapMapping>> {
        val byLine = linkedMapOf<Int, MutableList<SourceMapMapping>>()
        var genLine = 0
        var genCol = 0
        var sourceIndex = 0
        var origLine = 0
        var origCol = 0
        var idx = 0
        val len = mappings.length

        while (idx < len) {
            when (val ch = mappings[idx]) {
                ';' -> {
                    genLine++
                    genCol = 0
                    idx++
                }
                ',' -> {
                    idx++
                }
                else -> {
                    val (dGenCol, next1) = readVlq(mappings, idx)
                    genCol += dGenCol
                    idx = next1
                    if (idx < len && mappings[idx] != ',' && mappings[idx] != ';') {
                        val (dSrc, next2) = readVlq(mappings, idx)
                        val (dOrigLine, next3) = readVlq(mappings, next2)
                        val (dOrigCol, next4) = readVlq(mappings, next3)
                        sourceIndex += dSrc
                        origLine += dOrigLine
                        origCol += dOrigCol
                        idx = next4
                        if (idx < len && mappings[idx] != ',' && mappings[idx] != ';') {
                            val (_, next5) = readVlq(mappings, idx)
                            idx = next5
                        }
                        byLine.getOrPut(genLine) { mutableListOf() }.add(
                            SourceMapMapping(
                                genLine = genLine,
                                genCol = genCol,
                                sourceIndex = sourceIndex,
                                origLine = origLine,
                                origCol = origCol
                            )
                        )
                    }
                    val _unused = ch
                }
            }
        }
        return byLine
    }

    private fun readVlq(input: String, startIndex: Int): Pair<Int, Int> {
        var result = 0
        var shift = 0
        var idx = startIndex
        while (idx < input.length) {
            val digit = base64DecodeChar(input[idx])
            if (digit < 0) break
            idx++
            val continuation = (digit and 32) != 0
            result += (digit and 31) shl shift
            shift += 5
            if (!continuation) break
        }
        val isNegative = (result and 1) == 1
        val value = result shr 1
        return (if (isNegative) -value else value) to idx
    }

    private fun base64DecodeChar(c: Char): Int = when (c) {
        in 'A'..'Z' -> c.code - 'A'.code
        in 'a'..'z' -> c.code - 'a'.code + 26
        in '0'..'9' -> c.code - '0'.code + 52
        '+' -> 62
        '/' -> 63
        else -> -1
    }

    private fun resolveOriginalSourcePath(
        rawSource: String,
        sourceRoot: String,
        jsFile: File,
        sourceRootDir: File?
    ): String {
        val combined = if (sourceRoot.isNotEmpty() && !rawSource.startsWith("file://") && !File(rawSource).isAbsolute) {
            "${sourceRoot.trimEnd('/')}/${rawSource.trimStart('/')}"
        } else {
            rawSource
        }
        val file = when {
            combined.startsWith("file://", ignoreCase = true) ->
                try {
                    File(URI(combined))
                } catch (_: URISyntaxException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            File(combined).isAbsolute -> File(combined)
            else -> File(jsFile.parentFile, combined)
        }?.normalize()
        return if (file != null) {
            formatDisplayPath(file, sourceRootDir)
        } else {
            combined
        }
    }

    private fun formatDisplayPath(file: File, sourceRootDir: File?): String {
        val normFile = file.absoluteFile.normalize()
        if (sourceRootDir != null) {
            val normRoot = sourceRootDir.absoluteFile.normalize()
            val filePath = normFile.toPath()
            val rootPath = normRoot.toPath()
            if (filePath.startsWith(rootPath)) {
                return rootPath.relativize(filePath).toString().replace('\\', '/')
            }
        }
        return normFile.invariantSeparatorsPath
    }

    private fun writeLcovAndCsv(outputDir: File, lineHitsByFile: Map<String, Map<Int, Long>>) {
        val sortedFiles = lineHitsByFile.keys.sorted()
        val lcovBuilder = StringBuilder()
        val csvBuilder = StringBuilder()
        csvBuilder.appendLine("file,lines_total,lines_covered,line_pct")

        for (filePath in sortedFiles) {
            val lineMap = lineHitsByFile[filePath].orEmpty()
            if (lineMap.isEmpty()) continue
            val sortedLines = lineMap.keys.sorted()
            var covered = 0
            lcovBuilder.appendLine("TN:")
            lcovBuilder.appendLine("SF:$filePath")
            for (line in sortedLines) {
                val hits = lineMap[line] ?: 0L
                if (hits > 0L) covered++
                lcovBuilder.appendLine("DA:$line,$hits")
            }
            val total = sortedLines.size
            lcovBuilder.appendLine("LF:$total")
            lcovBuilder.appendLine("LH:$covered")
            lcovBuilder.appendLine("end_of_record")

            val pct = if (total == 0) 0.0 else (covered.toDouble() * 100.0) / total.toDouble()
            val formattedPct = String.format(Locale.US, "%.2f", pct)
            val escapedFile = if (filePath.contains(',') || filePath.contains('"')) {
                "\"${filePath.replace("\"", "\"\"")}\""
            } else {
                filePath
            }
            csvBuilder.appendLine("$escapedFile,$total,$covered,$formattedPct")
        }

        File(outputDir, "lcov.info").writeText(lcovBuilder.toString(), Charsets.UTF_8)
        File(outputDir, "coverage.csv").writeText(csvBuilder.toString(), Charsets.UTF_8)
    }

    private val SOURCE_MAP_URL_REGEX = Regex("""//[#@]\s*sourceMappingURL\s*=\s*(\S+)""")
}
