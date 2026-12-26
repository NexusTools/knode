package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.nulllogger.NullLogger

/**
 * Atomically validates and applies [WorkspaceEdit] transactions across workspace overlays
 * (and optionally disk via `knode:modules:fs`), generating an exact inverse `undoEdit`.
 */
class WorkspaceEditApplier(
    private val workspace: AnalysisWorkspace,
    private val index: CodeIndex? = null
) {
    private val logger = NullLogger("codeanalysis", "edit-applier")

    fun applyToOverlays(edit: WorkspaceEdit): ApplyEditResult {
        if (edit.isEmpty) {
            return ApplyEditResult(emptyList(), WorkspaceEdit(description = "Empty undo"))
        }

        val stagedText = validateAndStageTextEdits(edit.textEdits)
        validateFileOperations(edit.fileOperations)

        val undoTextEdits = ArrayList<TextFileEdit>()
        val undoFileOps = ArrayList<FileOperationEdit>()
        val modifiedUris = LinkedHashSet<String>()

        // Apply text edits
        for (staged in stagedText) {
            val updated = workspace.updateDocument(staged.uri, staged.newText)
            modifiedUris.add(staged.uri)
            undoTextEdits.add(
                TextFileEdit(
                    uri = staged.uri,
                    edits = staged.inverseEdits,
                    expectedContentHash = updated.contentHash
                )
            )
        }

        // Apply file operations
        for (op in edit.fileOperations) {
            val normUri = workspace.normalizeUri(op.uri)
            when (op.kind) {
                FileOperationKind.CREATE -> {
                    val content = op.initialContent.orEmpty()
                    workspace.openDocument(normUri, content)
                    modifiedUris.add(normUri)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.DELETE, normUri))
                }
                FileOperationKind.RENAME -> {
                    val newNorm = workspace.normalizeUri(
                        op.newUri ?: throw CodeAnalysisException("RENAME operation requires newUri", code = "CA_INVALID_EDIT")
                    )
                    workspace.renameDocument(normUri, newNorm)
                    modifiedUris.add(normUri)
                    modifiedUris.add(newNorm)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.RENAME, newNorm, newUri = normUri))
                }
                FileOperationKind.DELETE -> {
                    val oldContent = workspace.snapshot(normUri)?.text.orEmpty()
                    workspace.removeDocument(normUri)
                    modifiedUris.add(normUri)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.CREATE, normUri, initialContent = oldContent))
                }
            }
        }

        index?.let { idx ->
            for (uri in modifiedUris) {
                idx.indexDocument(uri)
            }
        }

        logger.debug("Applied WorkspaceEdit to overlays:", modifiedUris.size, "files")
        return ApplyEditResult(
            modifiedUris = modifiedUris.toList(),
            undoEdit = WorkspaceEdit(
                textEdits = undoTextEdits.reversed(),
                fileOperations = undoFileOps.reversed(),
                description = if (edit.description.isNotEmpty()) "Undo: ${edit.description}" else "Undo"
            )
        )
    }

    suspend fun apply(edit: WorkspaceEdit, persistToDisk: Boolean = false): ApplyEditResult {
        if (!persistToDisk) {
            return applyToOverlays(edit)
        }
        if (edit.isEmpty) {
            return ApplyEditResult(emptyList(), WorkspaceEdit(description = "Empty undo"))
        }

        val stagedText = validateAndStageTextEdits(edit.textEdits)
        validateFileOperations(edit.fileOperations)

        val undoTextEdits = ArrayList<TextFileEdit>()
        val undoFileOps = ArrayList<FileOperationEdit>()
        val modifiedUris = LinkedHashSet<String>()

        for (staged in stagedText) {
            val saved = workspace.saveDocumentToDisk(staged.uri, staged.newText)
            modifiedUris.add(staged.uri)
            undoTextEdits.add(
                TextFileEdit(
                    uri = staged.uri,
                    edits = staged.inverseEdits,
                    expectedContentHash = saved.contentHash
                )
            )
        }

        for (op in edit.fileOperations) {
            val normUri = workspace.normalizeUri(op.uri)
            when (op.kind) {
                FileOperationKind.CREATE -> {
                    val content = op.initialContent.orEmpty()
                    workspace.saveDocumentToDisk(normUri, content)
                    modifiedUris.add(normUri)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.DELETE, normUri))
                }
                FileOperationKind.RENAME -> {
                    val newNorm = workspace.normalizeUri(
                        op.newUri ?: throw CodeAnalysisException("RENAME operation requires newUri", code = "CA_INVALID_EDIT")
                    )
                    workspace.renameFileOnDisk(normUri, newNorm)
                    modifiedUris.add(normUri)
                    modifiedUris.add(newNorm)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.RENAME, newNorm, newUri = normUri))
                }
                FileOperationKind.DELETE -> {
                    val oldContent = workspace.snapshot(normUri)?.text.orEmpty()
                    workspace.deleteFileOnDisk(normUri)
                    modifiedUris.add(normUri)
                    undoFileOps.add(FileOperationEdit(FileOperationKind.CREATE, normUri, initialContent = oldContent))
                }
            }
        }

        index?.let { idx ->
            for (uri in modifiedUris) {
                idx.indexDocument(uri)
            }
        }

        return ApplyEditResult(
            modifiedUris = modifiedUris.toList(),
            undoEdit = WorkspaceEdit(
                textEdits = undoTextEdits.reversed(),
                fileOperations = undoFileOps.reversed(),
                description = if (edit.description.isNotEmpty()) "Undo: ${edit.description}" else "Undo"
            )
        )
    }

    private data class StagedTextFile(
        val uri: String,
        val newText: String,
        val inverseEdits: List<TextEdit>
    )

    private fun validateAndStageTextEdits(textEdits: List<TextFileEdit>): List<StagedTextFile> {
        val grouped = LinkedHashMap<String, MutableList<TextFileEdit>>()
        for (fileEdit in textEdits) {
            val norm = workspace.normalizeUri(fileEdit.uri)
            grouped.getOrPut(norm) { ArrayList() }.add(fileEdit)
        }

        val staged = ArrayList<StagedTextFile>(grouped.size)
        for ((uri, fileEdits) in grouped) {
            val doc = workspace.snapshot(uri)
                ?: throw CodeAnalysisException("Target document not found in workspace: $uri", code = "CA_DOCUMENT_NOT_FOUND")
            for (fe in fileEdits) {
                if (fe.expectedContentHash != null && fe.expectedContentHash != doc.contentHash) {
                    throw CodeAnalysisException(
                        "Edit conflict on '$uri': expected hash ${fe.expectedContentHash}, actual ${doc.contentHash}",
                        code = "CA_EDIT_CONFLICT"
                    )
                }
            }
            val combinedEdits = fileEdits.flatMap { it.edits }
            if (combinedEdits.isEmpty()) continue

            val sortedAsc = combinedEdits.sortedWith(compareBy<TextEdit> { it.range.start }.thenBy { it.range.end })
            for (i in sortedAsc.indices) {
                val e = sortedAsc[i]
                if (e.range.start < 0 || e.range.end > doc.text.length || e.range.start > e.range.end) {
                    throw CodeAnalysisException(
                        "TextEdit range ${e.range} out of bounds for '$uri' (length=${doc.text.length})",
                        code = "CA_EDIT_OUT_OF_BOUNDS"
                    )
                }
                if (i > 0) {
                    val prev = sortedAsc[i - 1]
                    if (prev.range.end > e.range.start || (prev.range.isEmpty && e.range.isEmpty && prev.range.start == e.range.start)) {
                        throw CodeAnalysisException(
                            "Overlapping TextEdits on '$uri': ${prev.range} and ${e.range}",
                            code = "CA_OVERLAPPING_EDITS"
                        )
                    }
                }
            }

            // Compute newText and exact inverse edits
            val sb = StringBuilder(doc.text.length)
            val inverse = ArrayList<TextEdit>(sortedAsc.size)
            var oldCursor = 0
            var shift = 0
            for (e in sortedAsc) {
                sb.append(doc.text, oldCursor, e.range.start)
                val newStart = e.range.start + shift
                val newEnd = newStart + e.newText.length
                val replacedSlice = doc.text.substring(e.range.start, e.range.end)
                sb.append(e.newText)
                inverse.add(TextEdit(TextRange.of(newStart, newEnd), replacedSlice))
                shift += e.newText.length - e.range.length
                oldCursor = e.range.end
            }
            sb.append(doc.text, oldCursor, doc.text.length)

            staged.add(StagedTextFile(uri, sb.toString(), inverse))
        }
        return staged
    }

    private fun validateFileOperations(fileOps: List<FileOperationEdit>) {
        for (op in fileOps) {
            val normUri = workspace.normalizeUri(op.uri)
            when (op.kind) {
                FileOperationKind.CREATE -> {
                    if (workspace.snapshot(normUri) != null) {
                        throw CodeAnalysisException("Cannot CREATE existing file: $normUri", code = "CA_FILE_EXISTS")
                    }
                }
                FileOperationKind.RENAME -> {
                    if (workspace.snapshot(normUri) == null) {
                        throw CodeAnalysisException("Cannot RENAME missing file: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
                    }
                    val newNorm = workspace.normalizeUri(
                        op.newUri ?: throw CodeAnalysisException("RENAME operation requires newUri", code = "CA_INVALID_EDIT")
                    )
                    if (newNorm != normUri && workspace.snapshot(newNorm) != null) {
                        throw CodeAnalysisException("Cannot RENAME onto existing file: $newNorm", code = "CA_FILE_EXISTS")
                    }
                }
                FileOperationKind.DELETE -> {
                    if (workspace.snapshot(normUri) == null) {
                        throw CodeAnalysisException("Cannot DELETE missing file: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
                    }
                }
            }
        }
    }
}
