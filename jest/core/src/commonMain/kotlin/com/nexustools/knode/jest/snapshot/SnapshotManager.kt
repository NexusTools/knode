package com.nexustools.knode.jest.snapshot

import com.nexustools.knode.jest.expect.AssertionFailureError
import com.nexustools.knode.jest.expect.MatcherDiffFormatter
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Manages Jest v1 `.snap` file persistence, inline snapshots, custom serializers,
 * and snapshot mismatch/update metrics across all KMP targets.
 */
class SnapshotManager(
    val updateSnapshots: Boolean = false,
    val snapshotDir: String? = null,
    val colors: Boolean = true,
    val ciNoNewSnapshots: Boolean = false,
    initialSerializers: List<SnapshotSerializer> = emptyList()
) {
    private val lock = KNodePlatformLock()
    private val serializers = initialSerializers.toMutableList()
    private val loadedFiles = linkedMapOf<String, LinkedHashMap<String, String>>()

    var matchedCount: Int = 0
        private set
    var addedCount: Int = 0
        private set
    var updatedCount: Int = 0
        private set
    var failedCount: Int = 0
        private set

    fun addSerializer(serializer: SnapshotSerializer) {
        lock.withLock {
            serializers.add(serializer)
        }
    }

    fun getSerializers(): List<SnapshotSerializer> = lock.withLock {
        serializers.toList()
    }

    fun matchSnapshot(
        testFilePath: String,
        fullTestName: String,
        snapshotIndex: Int,
        value: Any?,
        hint: String? = null,
        extraSerializers: List<SnapshotSerializer> = emptyList(),
        isNot: Boolean = false
    ) {
        if (isNot) {
            throw AssertionFailureError(
                message = "Snapshot matchers cannot be used with `.not`",
                matcherName = "toMatchSnapshot",
                isNot = true
            )
        }
        val activeSerializers = lock.withLock { serializers + extraSerializers }
        val formatted = PrettyFormat.format(value, activeSerializers)
        val snapPath = PlatformSnapshotStorage.resolveSnapshotPath(testFilePath, snapshotDir)
        val key = buildSnapshotKey(fullTestName, hint, snapshotIndex)

        var failure: AssertionFailureError? = null
        lock.withLock {
            val entries = loadOrCreateFileLocked(snapPath)
            val existing = entries[key]
            if (existing == null) {
                if (ciNoNewSnapshots && !updateSnapshots) {
                    failedCount++
                    failure = AssertionFailureError(
                        message = "New snapshot was not written (updateSnapshots=false in CI mode) for [$key]",
                        matcherName = "toMatchSnapshot",
                        expected = "<new snapshot>",
                        actual = formatted
                    )
                } else {
                    entries[key] = formatted
                    addedCount++
                    writeSnapshotFileLocked(snapPath, entries)
                }
            } else if (normalizeSnapshotContent(existing) == normalizeSnapshotContent(formatted)) {
                matchedCount++
            } else if (updateSnapshots) {
                entries[key] = formatted
                updatedCount++
                writeSnapshotFileLocked(snapPath, entries)
            } else {
                failedCount++
                val diff = MatcherDiffFormatter.formatDiff(existing, formatted, colors)
                failure = AssertionFailureError(
                    message = "Snapshot [$key] does not match stored snapshot.\n\n$diff",
                    matcherName = "toMatchSnapshot",
                    expected = existing,
                    actual = formatted,
                    diff = diff
                )
            }
        }
        val err = failure
        if (err != null) throw err
    }

    fun matchInlineSnapshot(
        value: Any?,
        inlineSnapshot: String?,
        extraSerializers: List<SnapshotSerializer> = emptyList(),
        isNot: Boolean = false
    ) {
        if (isNot) {
            throw AssertionFailureError(
                message = "Inline snapshot matchers cannot be used with `.not`",
                matcherName = "toMatchInlineSnapshot",
                isNot = true
            )
        }
        val activeSerializers = lock.withLock { serializers + extraSerializers }
        val formatted = PrettyFormat.format(value, activeSerializers)
        if (inlineSnapshot == null) {
            if (updateSnapshots) {
                lock.withLock { addedCount++ }
                return
            }
            lock.withLock { failedCount++ }
            throw AssertionFailureError(
                message = "Inline snapshot expected value was not provided.\nReceived:\n$formatted",
                matcherName = "toMatchInlineSnapshot",
                expected = null,
                actual = formatted
            )
        }
        val expectedNorm = normalizeSnapshotContent(inlineSnapshot.trimIndent())
        val actualNorm = normalizeSnapshotContent(formatted)
        if (expectedNorm == actualNorm) {
            lock.withLock { matchedCount++ }
            return
        }
        lock.withLock { failedCount++ }
        val diff = MatcherDiffFormatter.formatDiff(expectedNorm, actualNorm, colors)
        throw AssertionFailureError(
            message = "Inline snapshot does not match received value.\n\n$diff",
            matcherName = "toMatchInlineSnapshot",
            expected = expectedNorm,
            actual = actualNorm,
            diff = diff
        )
    }

    private fun buildSnapshotKey(fullTestName: String, hint: String?, index: Int): String =
        if (hint.isNullOrBlank()) "$fullTestName $index" else "$fullTestName: $hint $index"

    private fun normalizeSnapshotContent(raw: String): String =
        raw.replace("\r\n", "\n").trim('\n')

    private fun loadOrCreateFileLocked(snapPath: String): LinkedHashMap<String, String> {
        val cached = loadedFiles[snapPath]
        if (cached != null) return cached
        val parsed = linkedMapOf<String, String>()
        val raw = PlatformSnapshotStorage.readText(snapPath)
        if (raw != null) {
            parseSnapshotFile(raw, parsed)
        }
        loadedFiles[snapPath] = parsed
        return parsed
    }

    private fun writeSnapshotFileLocked(snapPath: String, entries: LinkedHashMap<String, String>) {
        val content = buildString {
            append("// Jest Snapshot v1, https://goo.gl/fbAQLP\n\n")
            for ((key, value) in entries) {
                val escapedKey = escapeTemplateLiteral(key)
                val escapedValue = escapeTemplateLiteral(normalizeSnapshotContent(value))
                append("exports[`").append(escapedKey).append("`] = `\n")
                append(escapedValue)
                append("\n`;\n\n")
            }
        }
        PlatformSnapshotStorage.writeText(snapPath, content)
    }

    private fun parseSnapshotFile(raw: String, out: MutableMap<String, String>) {
        val text = raw.replace("\r\n", "\n")
        val marker = "exports[`"
        var pos = 0
        while (pos < text.length) {
            val start = text.indexOf(marker, pos)
            if (start < 0) break
            val keyEnd = findUnescapedBacktick(text, start + marker.length)
            if (keyEnd < 0) break
            val key = unescapeTemplateLiteral(text.substring(start + marker.length, keyEnd))
            val assignIdx = text.indexOf("`] = `", keyEnd)
            if (assignIdx < 0) break
            val valueStart = assignIdx + 6
            val valueEnd = findUnescapedBacktick(text, valueStart)
            if (valueEnd < 0) break
            val rawValue = text.substring(valueStart, valueEnd)
            out[key] = normalizeSnapshotContent(unescapeTemplateLiteral(rawValue))
            pos = valueEnd + 1
        }
    }

    private fun findUnescapedBacktick(text: String, fromIndex: Int): Int {
        var i = fromIndex
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\') {
                i += 2
                continue
            }
            if (ch == '`') return i
            i++
        }
        return -1
    }

    private fun escapeTemplateLiteral(text: String): String =
        text.replace("\\", "\\\\")
            .replace("`", "\\`")
            .replace("\${", "\\\${")

    private fun unescapeTemplateLiteral(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\' && i + 1 < text.length) {
                val next = text[i + 1]
                when (next) {
                    '\\' -> {
                        append('\\')
                        i += 2
                        continue
                    }
                    '`' -> {
                        append('`')
                        i += 2
                        continue
                    }
                    '$' -> {
                        append('$')
                        i += 2
                        continue
                    }
                }
            }
            append(ch)
            i++
        }
    }
}
