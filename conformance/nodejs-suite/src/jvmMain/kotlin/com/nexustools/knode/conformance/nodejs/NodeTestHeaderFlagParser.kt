package com.nexustools.knode.conformance.nodejs

import java.io.File

/**
 * Extracts `// Flags: ...` directives from the first 2,048 bytes of an upstream Node.js test
 * script and normalizes underscores to hyphens (`--use_strict` -> `--use-strict`).
 */
object NodeTestHeaderFlagParser {
    private const val HEADER_READ_BYTES: Int = 2048
    private val FLAGS_PATTERN = Regex("""//\s+Flags:(.*)""")

    fun parseFlags(testFile: File): List<String> {
        if (!testFile.isFile) return emptyList()
        val header = testFile.inputStream().use { input ->
            val buf = ByteArray(HEADER_READ_BYTES)
            var total = 0
            while (total < buf.size) {
                val read = input.read(buf, total, buf.size - total)
                if (read <= 0) break
                total += read
            }
            String(buf, 0, total, Charsets.UTF_8)
        }
        return parseFlagsFromSource(header)
    }

    fun parseFlagsFromSource(headerSource: String): List<String> {
        val normalized = headerSource.replace("\r\n", "\n").replace('\r', '\n')
        val match = FLAGS_PATTERN.find(normalized) ?: return emptyList()
        val raw = match.groupValues[1].trim()
        if (raw.isEmpty()) return emptyList()
        return raw.split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }
            .map { token ->
                val eqIdx = token.indexOf('=')
                if (eqIdx > 0) {
                    val key = token.substring(0, eqIdx).replace('_', '-')
                    val value = token.substring(eqIdx + 1)
                    "$key=$value"
                } else {
                    token.replace('_', '-')
                }
            }
    }
}
