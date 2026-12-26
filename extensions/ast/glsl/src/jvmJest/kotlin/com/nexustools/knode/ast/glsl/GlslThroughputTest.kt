package com.nexustools.knode.ast.glsl

import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val glslThroughputSuite: JestSuiteNode = jestSuite("GlslThroughput") {
    it("meets >= 50 MB/s warm JVM tokenize throughput on a 100KB+ realistic GLSL/WGSL corpus") {
        val largeText = buildString(110_000) {
            append("#version 460\nlayout(location = 0) out vec4 fragColor;\n")
            var idx = 0
            while (length < 105_000) {
                append("vec4 shade_").append(idx).append("(vec3 n, vec3 l, float r) {\n")
                append("  float ndotl = max(dot(n, l), 0.0);\n")
                append("  return vec4(vec3(ndotl * r), 1.0);\n")
                append("}\n")
                idx++
            }
            append("void main() { fragColor = shade_0(vec3(0.0, 1.0, 0.0), vec3(0.0, 0.0, 1.0), 0.5); }\n")
        }
        expect(largeText.length).toBeGreaterThan(100_000)

        val doc = SourceDocument("large-jvm.frag", largeText)
        val utf8Bytes = largeText.encodeToByteArray().size
        val batchMb = (10.0 * utf8Bytes.toDouble()) / (1024.0 * 1024.0)

        repeat(100) {
            GlslAstLanguagePlugin.tokenize(doc)
        }
        val tokBatchMbPerSec = DoubleArray(5)
        var tokCount = 0
        for (batch in 0 until 5) {
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                tokCount = GlslAstLanguagePlugin.tokenize(doc).size
            }
            val nanos = mark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
            tokBatchMbPerSec[batch] = batchMb / (nanos.toDouble() / 1_000_000_000.0)
        }

        repeat(20) {
            GlslAstLanguagePlugin.parse(doc)
        }
        val parseMark = TimeSource.Monotonic.markNow()
        val result = GlslAstLanguagePlugin.parse(doc)
        val parseNanos = parseMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)
        val parseMbPerSec = (utf8Bytes.toDouble() / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)

        val sorted = tokBatchMbPerSec.sortedArray()
        val medianTok = sorted[2]
        val tokBatchesFormatted = tokBatchMbPerSec.joinToString(", ") { "${(it * 100.0).toLong() / 100.0}" }
        NullLogger("ast", "glsl", "jvm-bench").info(
            "GLSL JVM 100KB+ throughput:",
            "bytes=", utf8Bytes,
            "tokens=", tokCount,
            "tokBatches=[", tokBatchesFormatted, "]",
            "medianTokMbPerSec=", (medianTok * 100.0).toLong() / 100.0,
            "parseMbPerSec=", (parseMbPerSec * 100.0).toLong() / 100.0
        )

        expect(tokCount).toBeGreaterThan(0)
        expect(result.hasErrors).toBe(false)
        expect(medianTok).toBeGreaterThanOrEqual(50.0)
    }

    it("tokenizes and parses Unicode comments and string directives in GLSL/WGSL accurately") {
        val uniGlsl = """
            #version 460
            // 日本語シェーダーコメント 🚀 αβγ
            #include "共通_header.glsl"
            layout(location = 0) out vec4 outColor;
            void main() {
              /* ブロックコメント 🌍 */
              outColor = vec4(1.0, 0.5, 0.25, 1.0);
            }
        """.trimIndent()
        val doc = SourceDocument("unicode.frag", uniGlsl)
        val tokens = GlslAstLanguagePlugin.tokenize(doc)
        val kinds = tokens.rawKinds()
        val hasLineComment = (0 until tokens.size).any {
            kinds[it] == GlslTokenKind.LINE_COMMENT && tokens.sliceAt(it, doc).contains("🚀")
        }
        val hasBlockComment = (0 until tokens.size).any {
            kinds[it] == GlslTokenKind.BLOCK_COMMENT && tokens.sliceAt(it, doc).contains("🌍")
        }
        expect(hasLineComment).toBe(true)
        expect(hasBlockComment).toBe(true)
        val res = GlslAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
        expect(res.hasErrors).toBe(false)
        expect(res.structuralInfo.imports[0].specifier).toBe("共通_header.glsl")
        expect(res.structuralInfo.exports[0].name).toBe("main")
    }
}
