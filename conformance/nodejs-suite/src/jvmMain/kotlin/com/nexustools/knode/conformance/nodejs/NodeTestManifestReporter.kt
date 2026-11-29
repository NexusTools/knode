package com.nexustools.knode.conformance.nodejs

import java.io.File
import java.time.Instant

/**
 * Generates `build/reports/nodejs-conformance/manifest.json`, human-readable summary breakdown,
 * and enforces strict regression ratchets against [NodeConformanceBaseline].
 */
object NodeTestManifestReporter {
    fun buildManifest(
        discovery: NodeTestDiscoveryResult,
        results: List<NodeTestExecutionResult>,
        njsExecutablePath: String,
        executionMode: String,
        baseline: NodeConformanceBaseline = NodeConformanceBaseline()
    ): NodeConformanceManifest {
        val outcomeCounts = linkedMapOf<NodeTestOutcomeKind, Int>()
        for (kind in NodeTestOutcomeKind.entries) {
            outcomeCounts[kind] = 0
        }
        val passingNow = hashSetOf<String>()
        for (res in results) {
            outcomeCounts[res.outcome] = (outcomeCounts[res.outcome] ?: 0) + 1
            if (res.outcome == NodeTestOutcomeKind.PASS) {
                passingNow.add(res.test.id)
            }
        }
        val executedIds = results.map { it.test.id }.toSet()
        val regressions = baseline.passingTestIds
            .filter { it in executedIds && it !in passingNow }
            .sorted()

        return NodeConformanceManifest(
            generatedAtIso = Instant.now().toString(),
            hostEnvironment = discovery.hostEnvironment,
            njsExecutablePath = njsExecutablePath,
            executionMode = executionMode,
            totalDiscoveredScripts = discovery.tests.size,
            cctestFileCount = discovery.cctestFileCount,
            tierCounts = discovery.countsByTier,
            outcomeCounts = outcomeCounts,
            results = results,
            regressions = regressions
        )
    }

    fun writeReports(
        manifest: NodeConformanceManifest,
        reportDir: File
    ): File {
        reportDir.mkdirs()
        val manifestFile = File(reportDir, "manifest.json")
        manifestFile.writeText(renderManifestJson(manifest), Charsets.UTF_8)

        val summaryFile = File(reportDir, "summary.txt")
        summaryFile.writeText(renderSummaryText(manifest), Charsets.UTF_8)
        return manifestFile
    }

    fun loadBaseline(baselineFile: File): NodeConformanceBaseline {
        if (!baselineFile.isFile) return NodeConformanceBaseline()
        val text = baselineFile.readText(Charsets.UTF_8)
        val passingIds = linkedSetOf<String>()
        val idRegex = Regex(""""passingTestIds"\s*:\s*\[(.*?)]""", RegexOption.DOT_MATCHES_ALL)
        val arrayMatch = idRegex.find(text)
        if (arrayMatch != null) {
            val strRegex = Regex(""""([^"]+)"""")
            for (m in strRegex.findAll(arrayMatch.groupValues[1])) {
                passingIds.add(m.groupValues[1])
            }
        }
        val minCountMatch = Regex(""""minTier1PassCount"\s*:\s*(\d+)""").find(text)
        val minCount = minCountMatch?.groupValues?.get(1)?.toIntOrNull() ?: passingIds.size
        return NodeConformanceBaseline(
            passingTestIds = passingIds,
            minTier1PassCount = minCount
        )
    }

    fun checkRegressionRatchet(
        manifest: NodeConformanceManifest,
        baseline: NodeConformanceBaseline
    ) {
        if (manifest.regressions.isNotEmpty()) {
            error(
                "Node.js conformance regression ratchet failed! " +
                    "${manifest.regressions.size} previously passing test(s) regressed: " +
                    manifest.regressions.take(20).joinToString(", ")
            )
        }
        if (manifest.executionMode == "tier1" || manifest.executionMode == "all") {
            val tier1PassCount = manifest.results.count {
                it.test.tier == NodeTestTier.TIER_1_CORE && it.outcome == NodeTestOutcomeKind.PASS
            }
            if (tier1PassCount < baseline.minTier1PassCount) {
                error(
                    "Node.js Tier 1 pass count ($tier1PassCount) fell below baseline minimum (${baseline.minTier1PassCount})"
                )
            }
        }
    }

    fun renderSummaryText(manifest: NodeConformanceManifest): String = buildString {
        appendLine("Node.js Official Conformance Manifest Summary")
        appendLine("===========================================")
        appendLine("Generated At     : ${manifest.generatedAtIso}")
        appendLine("Host Environment : system=${manifest.hostEnvironment.system}, arch=${manifest.hostEnvironment.arch}, mode=${manifest.hostEnvironment.mode}")
        appendLine("NJS Executable   : ${manifest.njsExecutablePath}")
        appendLine("Execution Mode   : ${manifest.executionMode}")
        appendLine("Discovered Total : ${manifest.totalDiscoveredScripts} JS/MJS/CJS scripts (+${manifest.cctestFileCount} cctest C++ files)")
        appendLine()
        appendLine("Tier Counts:")
        for ((tier, count) in manifest.tierCounts) {
            appendLine("  ${tier.name}: $count")
        }
        appendLine()
        appendLine("Outcome Breakdown (${manifest.results.size} recorded):")
        for ((kind, count) in manifest.outcomeCounts) {
            appendLine("  ${kind.name}: $count")
        }
        val byFamily = manifest.results.groupBy { it.test.moduleFamily }.toSortedMap()
        if (byFamily.isNotEmpty()) {
            appendLine()
            appendLine("Module Family Breakdown:")
            for ((family, entries) in byFamily) {
                val p = entries.count { it.outcome == NodeTestOutcomeKind.PASS }
                val f = entries.count { it.outcome == NodeTestOutcomeKind.FAIL || it.outcome == NodeTestOutcomeKind.TIMEOUT }
                val s = entries.count { it.outcome == NodeTestOutcomeKind.UPSTREAM_PLATFORM_SKIP }
                val a = entries.count { it.outcome == NodeTestOutcomeKind.ABI_EXTERNAL }
                val k = entries.count { it.outcome == NodeTestOutcomeKind.EXPECTED_KNOWN_ISSUE }
                appendLine("  $family: total=${entries.size} pass=$p fail=$f skip=$s known_issue=$k abi_external=$a")
            }
        }
    }

    fun renderManifestJson(manifest: NodeConformanceManifest): String = buildString {
        appendLine("{")
        appendLine("  \"generatedAt\": ${jsonString(manifest.generatedAtIso)},")
        appendLine("  \"host\": {")
        appendLine("    \"system\": ${jsonString(manifest.hostEnvironment.system)},")
        appendLine("    \"arch\": ${jsonString(manifest.hostEnvironment.arch)},")
        appendLine("    \"mode\": ${jsonString(manifest.hostEnvironment.mode)},")
        appendLine("    \"type\": ${jsonString(manifest.hostEnvironment.type)}")
        appendLine("  },")
        appendLine("  \"njsExecutable\": ${jsonString(manifest.njsExecutablePath)},")
        appendLine("  \"executionMode\": ${jsonString(manifest.executionMode)},")
        appendLine("  \"totalDiscoveredScripts\": ${manifest.totalDiscoveredScripts},")
        appendLine("  \"cctestFileCount\": ${manifest.cctestFileCount},")
        appendLine("  \"tierCounts\": {")
        val tierEntries = manifest.tierCounts.entries.toList()
        for ((idx, entry) in tierEntries.withIndex()) {
            val comma = if (idx < tierEntries.lastIndex) "," else ""
            appendLine("    ${jsonString(entry.key.name)}: ${entry.value}$comma")
        }
        appendLine("  },")
        appendLine("  \"outcomeCounts\": {")
        val outcomeEntries = manifest.outcomeCounts.entries.toList()
        for ((idx, entry) in outcomeEntries.withIndex()) {
            val comma = if (idx < outcomeEntries.lastIndex) "," else ""
            appendLine("    ${jsonString(entry.key.name)}: ${entry.value}$comma")
        }
        appendLine("  },")
        appendLine("  \"regressions\": [${manifest.regressions.joinToString(", ") { jsonString(it) }}],")
        appendLine("  \"tests\": [")
        for ((idx, res) in manifest.results.withIndex()) {
            val comma = if (idx < manifest.results.lastIndex) "," else ""
            appendLine("    {")
            appendLine("      \"id\": ${jsonString(res.test.id)},")
            appendLine("      \"suite\": ${jsonString(res.test.suite)},")
            appendLine("      \"tier\": ${jsonString(res.test.tier.name)},")
            appendLine("      \"moduleFamily\": ${jsonString(res.test.moduleFamily)},")
            appendLine("      \"relativePath\": ${jsonString(res.test.relativePath)},")
            appendLine("      \"parallel\": ${res.test.parallel},")
            appendLine("      \"slow\": ${res.test.statusClassification.isSlow},")
            appendLine("      \"flags\": [${res.test.flags.joinToString(", ") { jsonString(it) }}],")
            appendLine("      \"outcome\": ${jsonString(res.outcome.name)},")
            appendLine("      \"exitCode\": ${res.exitCode ?: "null"},")
            appendLine("      \"durationMs\": ${res.durationMs},")
            appendLine("      \"skipReason\": ${res.skipReason?.let { jsonString(it) } ?: "null"},")
            appendLine("      \"failureMessage\": ${res.failureMessage?.let { jsonString(it) } ?: "null"}")
            appendLine("    }$comma")
        }
        appendLine("  ]")
        appendLine("}")
    }

    private fun jsonString(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u")
                        append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }
}
