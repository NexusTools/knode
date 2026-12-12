package com.nexustools.knode.jest.gradle

import java.io.File
import java.net.URI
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
        sourceRootDir: File? = null
    ) {
        outputDir.mkdirs()
        val jsonFiles = rawDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()

        // filePath -> (1-based line -> max hit count)
        val lineHitsByFile = linkedMapOf<String, MutableMap<Int, Long>>()

        for (jsonFile in jsonFiles) {
            val parsed = runCatching { JsonParser(jsonFile.readText(Charsets.UTF_8)).parse() }.getOrNull()
            val rootObj = parsed as? Map<*, *> ?: continue
            val resultList = rootObj["result"] as? List<*> ?: continue

            for (entryAny in resultList) {
                val entry = entryAny as? Map<*, *> ?: continue
                val url = entry["url"] as? String ?: continue
                if (!isInspectableScriptUrl(url)) continue

                val jsFile = resolveScriptFile(url, sourceRootDir) ?: continue
                val jsText = runCatching { jsFile.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                if (jsText.isEmpty()) continue

                val functions = entry["functions"] as? List<*> ?: continue
                val ranges = collectRanges(functions)
                if (ranges.isEmpty()) continue

                val lineStarts = computeLineStarts(jsText)
                val jsLineCounts = computeJsLineCounts(jsText, lineStarts, ranges)
                if (jsLineCounts.isEmpty()) continue

                val sourceMap = loadSourceMap(jsFile, jsText)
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

    private fun resolveScriptFile(url: String, sourceRootDir: File?): File? {
        if (url.startsWith("file://", ignoreCase = true)) {
            val fromUri = runCatching { File(URI(url)) }.getOrNull()
            if (fromUri != null && fromUri.isFile) return fromUri
        }
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            val uriPath = runCatching { URI(url).path }.getOrNull()?.trimStart('/') ?: return null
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

    private fun loadSourceMap(jsFile: File, jsText: String): ParsedSourceMap? {
        val tail = if (jsText.length > 2048) jsText.substring(jsText.length - 2048) else jsText
        val match = SOURCE_MAP_URL_REGEX.findAll(tail).lastOrNull()
        val ref = match?.groupValues?.get(1)?.trim()

        val mapJsonText = when {
            ref != null && ref.startsWith("data:", ignoreCase = true) -> {
                val base64Marker = ";base64,"
                val idx = ref.indexOf(base64Marker, ignoreCase = true)
                if (idx >= 0) {
                    val encoded = ref.substring(idx + base64Marker.length)
                    runCatching {
                        String(Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                    }.getOrNull()
                } else {
                    null
                }
            }
            ref != null -> {
                val candidate = File(jsFile.parentFile, ref)
                if (candidate.isFile) runCatching { candidate.readText(Charsets.UTF_8) }.getOrNull() else null
            }
            else -> {
                val fallback = File(jsFile.parentFile, "${jsFile.name}.map")
                if (fallback.isFile) runCatching { fallback.readText(Charsets.UTF_8) }.getOrNull() else null
            }
        } ?: return null

        val root = runCatching { JsonParser(mapJsonText).parse() as? Map<*, *> }.getOrNull() ?: return null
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
                runCatching { File(URI(combined)) }.getOrNull()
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

    /**
     * Minimal zero-dependency recursive-descent JSON parser for V8 coverage and SourceMap JSON payloads.
     */
    private class JsonParser(private val text: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWhitespace()
            val v = parseValue()
            skipWhitespace()
            return v
        }

        private fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (text[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't', 'f' -> parseBoolean()
                'n' -> parseNull()
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${text[pos]}' at position $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, Any?>()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return map
            }
            while (pos < text.length) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                if (pos >= text.length || text[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' at $pos")
                }
                pos++
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                } else if (pos < text.length && text[pos] == '}') {
                    pos++
                    return map
                } else {
                    throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return list
            }
            while (pos < text.length) {
                list.add(parseValue())
                skipWhitespace()
                if (pos < text.length && text[pos] == ',') {
                    pos++
                } else if (pos < text.length && text[pos] == ']') {
                    pos++
                    return list
                } else {
                    throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        private fun parseString(): String {
            if (pos >= text.length || text[pos] != '"') {
                throw IllegalArgumentException("Expected '\"' at $pos")
            }
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val c = text[pos++]
                when (c) {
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
                                if (pos + 4 > text.length) throw IllegalArgumentException("Invalid \\u escape")
                                val hex = text.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun parseBoolean(): Boolean {
            return if (text.startsWith("true", pos)) {
                pos += 4
                true
            } else if (text.startsWith("false", pos)) {
                pos += 5
                false
            } else {
                throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        private fun parseNull(): Any? {
            if (text.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null at $pos")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (text[pos] == '-') pos++
            while (pos < text.length && text[pos].isDigit()) pos++
            var isFloat = false
            if (pos < text.length && text[pos] == '.') {
                isFloat = true
                pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                while (pos < text.length && text[pos].isDigit()) pos++
            }
            val raw = text.substring(start, pos)
            return if (isFloat) raw.toDouble() else raw.toLong()
        }

        private fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) {
                pos++
            }
        }
    }

    private val SOURCE_MAP_URL_REGEX = Regex("""//[#@]\s*sourceMappingURL\s*=\s*(\S+)""")
}
