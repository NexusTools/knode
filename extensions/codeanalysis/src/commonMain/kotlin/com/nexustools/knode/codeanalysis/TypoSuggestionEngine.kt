package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Damerau-Levenshtein typo suggestion engine ranking visible symbol candidates within
 * edit distance `<= 2` and synthesizing one-click QuickFix [CodeAction]s.
 */
object TypoSuggestionEngine {

    /**
     * Ranked typo candidate with computed Damerau-Levenshtein [distance].
     */
    data class Suggestion(
        val candidate: String,
        val distance: Int
    )

    fun damerauLevenshtein(a: String, b: String): Int {
        if (a == b) return 0
        val n = a.length
        val m = b.length
        if (n == 0) return m
        if (m == 0) return n

        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) dp[i][0] = i
        for (j in 0..m) dp[0][j] = j

        for (i in 1..n) {
            val ai = a[i - 1]
            for (j in 1..m) {
                val bj = b[j - 1]
                val cost = if (ai == bj) 0 else 1
                var best = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
                if (i > 1 && j > 1 && ai == b[j - 2] && a[i - 2] == bj) {
                    best = minOf(best, dp[i - 2][j - 2] + 1)
                }
                dp[i][j] = best
            }
        }
        return dp[n][m]
    }

    fun suggestCandidates(
        misspelled: String,
        candidates: Collection<String>,
        maxDistance: Int = 2,
        maxResults: Int = 3
    ): List<Suggestion> {
        if (misspelled.isBlank() || candidates.isEmpty()) return emptyList()
        val effectiveMax = if (misspelled.length <= 2) 1 else maxDistance
        val lowerMisspelled = misspelled.lowercase()
        val scored = ArrayList<Suggestion>()
        val seen = HashSet<String>()

        for (cand in candidates) {
            if (cand == misspelled || cand.isBlank() || !seen.add(cand)) continue
            val dExact = damerauLevenshtein(misspelled, cand)
            val dLower = damerauLevenshtein(lowerMisspelled, cand.lowercase())
            val d = minOf(dExact, dLower)
            if (d in 1..effectiveMax) {
                scored.add(Suggestion(cand, d))
            }
        }

        return scored
            .sortedWith(compareBy<Suggestion> { it.distance }.thenBy { it.candidate.length }.thenBy { it.candidate })
            .take(maxResults)
    }

    fun suggestQuickFixes(
        uri: String,
        range: TextRange,
        misspelled: String,
        candidates: Collection<String>,
        diagnosticCode: String,
        maxDistance: Int = 2
    ): List<CodeAction> {
        val suggestions = suggestCandidates(misspelled, candidates, maxDistance = maxDistance)
        return suggestions.mapIndexed { idx, s ->
            CodeAction(
                title = "Replace '$misspelled' with '${s.candidate}'",
                kind = CodeActionKind.QUICKFIX,
                edit = WorkspaceEdit(
                    textEdits = listOf(TextFileEdit(uri, listOf(TextEdit(range, s.candidate)))),
                    description = "Fix typo '$misspelled' -> '${s.candidate}'"
                ),
                isPreferred = idx == 0,
                diagnosticCodes = listOf(diagnosticCode)
            )
        }
    }
}
