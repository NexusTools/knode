package com.nexustools.knode.codeanalysis

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Tracks pre-edit vs. post-edit diagnostics across edited documents and all transitive
 * reverse-dependent files (`dependentUrisOf`), producing [EditDiagnosticDiff] reports
 * formatted for immediate agentic feedback loops.
 */
@OptIn(ExperimentalAtomicApi::class)
class EditDiagnosticTracker(
    private val workspace: AnalysisWorkspace,
    private val index: CodeIndex,
    private val lintEngine: SemanticLintEngine
) {
    private val lock = KNodePlatformLock()
    private val seq = AtomicLong(0L)

    fun captureSnapshot(uris: Collection<String>? = null): DiagnosticSnapshot {
        val targetUris = uris?.map { workspace.normalizeUri(it) }?.toSet() ?: workspace.allUris()
        val byUri = LinkedHashMap<String, List<LintDiagnostic>>()
        for (uri in targetUris) {
            byUri[uri] = lintEngine.lintFile(uri)
        }
        return DiagnosticSnapshot(sequence = seq.addAndFetch(1L), byUri = byUri)
    }

    fun applyEditsAndDiff(editsByUri: Map<String, String>): EditDiagnosticDiff {
        if (editsByUri.isEmpty()) {
            return EditDiagnosticDiff(
                editedUris = emptySet(),
                affectedUris = emptySet(),
                introduced = emptyList(),
                resolved = emptyList(),
                persisting = emptyList()
            )
        }
        val editedUris = editsByUri.keys.map { workspace.normalizeUri(it) }.toSet()
        // Include transitive dependents both BEFORE edit and AFTER edit
        val preDependents = index.transitiveDependentUrisOf(editedUris)
        val beforeSnapshot = captureSnapshot(preDependents)

        for ((rawUri, newText) in editsByUri) {
            val norm = workspace.normalizeUri(rawUri)
            workspace.updateDocument(norm, newText)
            index.indexDocument(norm)
        }

        val postDependents = index.transitiveDependentUrisOf(editedUris)
        val affectedUris = (preDependents + postDependents).toSet()
        return diffAgainstSnapshot(beforeSnapshot, editedUris, affectedUris)
    }

    fun diffAgainstSnapshot(
        before: DiagnosticSnapshot,
        editedUris: Set<String>,
        affectedUris: Set<String> = index.transitiveDependentUrisOf(editedUris)
    ): EditDiagnosticDiff = lock.withLock {
        val normEdited = editedUris.map { workspace.normalizeUri(it) }.toSet()
        val normAffected = affectedUris.map { workspace.normalizeUri(it) }.toSet() + normEdited

        val introduced = ArrayList<LintDiagnostic>()
        val resolved = ArrayList<LintDiagnostic>()
        val persisting = ArrayList<LintDiagnostic>()

        for (uri in normAffected) {
            val oldList = before.byUri[uri].orEmpty()
            val newList = lintEngine.lintFile(uri)

            val oldKeys = oldList.associateBy { diagIdentityKey(it) }
            val newKeys = newList.associateBy { diagIdentityKey(it) }

            for ((key, diag) in newKeys) {
                if (key in oldKeys) {
                    persisting.add(diag)
                } else {
                    introduced.add(diag)
                }
            }
            for ((key, diag) in oldKeys) {
                if (key !in newKeys) {
                    resolved.add(diag)
                }
            }
        }

        EditDiagnosticDiff(
            editedUris = normEdited,
            affectedUris = normAffected,
            introduced = introduced,
            resolved = resolved,
            persisting = persisting
        )
    }

    private fun diagIdentityKey(diag: LintDiagnostic): String =
        "${diag.uri}|${diag.severity}|${diag.code}|${diag.message}"
}
