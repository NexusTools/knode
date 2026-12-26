package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.internal.LanguageSemanticProfile
import com.nexustools.knode.codeanalysis.internal.SourceTextScanner

/**
 * Universal multi-file refactoring engine supporting cross-file rename, extract variable/constant/function,
 * inline symbol, change signature, move symbol, safe delete, organize imports, member generation,
 * and QuickFix application.
 */
class CodeRefactoringService(
    private val workspace: AnalysisWorkspace,
    private val index: CodeIndex,
    private val lintEngine: SemanticLintEngine
) {
    private val applier = WorkspaceEditApplier(workspace, index)

    fun renameSymbol(uri: String, offset: Int, newName: String): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val target = resolveSymbolAt(normUri, offset)
            ?: throw CodeAnalysisException("No symbol found at $normUri:$offset for rename", code = "CA_SYMBOL_NOT_FOUND")
        val profile = LanguageSemanticProfile.forLanguage(target.languageId)
        validateIdentifierName(newName, profile)

        if (newName == target.name) {
            return WorkspaceEdit(description = "Rename '${target.name}' (no-op)")
        }

        // Check name collision in the declaring scope
        val declaringModel = index.fileModel(target.uri)
        if (declaringModel != null) {
            val siblings = declaringModel.symbolTable.symbolsInScope(target.scopeId)
            val collision = siblings.firstOrNull { it.id != target.id && it.name == newName }
            if (collision != null) {
                throw CodeAnalysisException(
                    "Cannot rename '${target.name}' to '$newName': symbol '$newName' already exists in scope",
                    code = "CA_NAME_COLLISION"
                )
            }
        }

        val editsByUri = LinkedHashMap<String, LinkedHashMap<Long, TextEdit>>()
        fun addEdit(fileUri: String, range: TextRange, replacement: String) {
            if (range.isEmpty) return
            val map = editsByUri.getOrPut(fileUri) { LinkedHashMap() }
            map[range.packed] = TextEdit(range, replacement)
        }

        // 1. Declaration identifier
        addEdit(target.uri, target.selectionRange, newName)

        // 2. All cross-file references
        for (ref in index.referencesTo(target.id)) {
            addEdit(ref.uri, ref.range, newName)
        }

        // 3. Cross-file imports referencing the symbol by name
        addCrossFileImportRenameEdits(target, newName) { fileUri, range, replacement ->
            addEdit(fileUri, range, replacement)
        }

        val textEdits = editsByUri.map { (fileUri, map) ->
            TextFileEdit(
                uri = fileUri,
                edits = map.values.toList(),
                expectedContentHash = workspace.snapshot(fileUri)?.contentHash
            )
        }
        return WorkspaceEdit(textEdits = textEdits, description = "Rename '${target.name}' to '$newName'")
    }

    fun extractVariable(uri: String, range: TextRange, variableName: String): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri)
            ?: throw CodeAnalysisException("Document not found: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
        val profile = LanguageSemanticProfile.forLanguage(doc.languageId)
        validateIdentifierName(variableName, profile)
        validateNonEmptyRange(range, doc.text.length)

        val expr = doc.text.substring(range.start, range.end).trim()
        val lineStart = findLineStart(doc.text, range.start)
        val indent = extractIndent(doc.text, lineStart)
        val declStmt = when (doc.languageId) {
            AstLanguageId.KOTLIN -> "${indent}val $variableName = $expr\n"
            AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT -> "${indent}const $variableName = $expr;\n"
            AstLanguageId.PYTHON -> "${indent}$variableName = $expr\n"
            AstLanguageId.PHP -> {
                val phpVar = if (variableName.startsWith('$')) variableName else "\$$variableName"
                "${indent}$phpVar = $expr;\n"
            }
            AstLanguageId.RUST -> "${indent}let $variableName = $expr;\n"
            AstLanguageId.GO -> "${indent}$variableName := $expr\n"
            AstLanguageId.SWIFT -> "${indent}let $variableName = $expr\n"
            AstLanguageId.JAVA, AstLanguageId.CSHARP, AstLanguageId.DART -> "${indent}var $variableName = $expr;\n"
            AstLanguageId.CPP -> "${indent}auto $variableName = $expr;\n"
            else -> "${indent}val $variableName = $expr\n"
        }
        val refName = if (doc.languageId == AstLanguageId.PHP && !variableName.startsWith('$')) "\$$variableName" else variableName
        return WorkspaceEdit(
            textEdits = listOf(
                TextFileEdit(
                    uri = normUri,
                    edits = listOf(
                        TextEdit(TextRange.of(lineStart, lineStart), declStmt),
                        TextEdit(range, refName)
                    ),
                    expectedContentHash = doc.contentHash
                )
            ),
            description = "Extract variable '$variableName'"
        )
    }

    fun extractConstant(uri: String, range: TextRange, constantName: String): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri)
            ?: throw CodeAnalysisException("Document not found: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
        val profile = LanguageSemanticProfile.forLanguage(doc.languageId)
        validateIdentifierName(constantName, profile)
        validateNonEmptyRange(range, doc.text.length)

        val expr = doc.text.substring(range.start, range.end).trim()
        val model = index.fileModel(normUri)
        val firstDeclStart = model?.symbols
            ?.filter { it.containerId == null && it.kind != SymbolKind.PACKAGE && it.kind != SymbolKind.NAMESPACE }
            ?.minOfOrNull { it.range.start }
            ?: 0

        val constDecl = when (doc.languageId) {
            AstLanguageId.KOTLIN -> "const val $constantName = $expr\n\n"
            AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT -> "const $constantName = $expr;\n\n"
            AstLanguageId.PYTHON -> "$constantName = $expr\n\n"
            AstLanguageId.RUST -> "const $constantName: i64 = $expr;\n\n"
            AstLanguageId.GO -> "const $constantName = $expr\n\n"
            AstLanguageId.SWIFT -> "let $constantName = $expr\n\n"
            AstLanguageId.JAVA -> "public static final var $constantName = $expr;\n\n"
            AstLanguageId.CSHARP -> "const var $constantName = $expr;\n\n"
            AstLanguageId.C, AstLanguageId.CPP -> "static const auto $constantName = $expr;\n\n"
            else -> "const $constantName = $expr\n\n"
        }

        return WorkspaceEdit(
            textEdits = listOf(
                TextFileEdit(
                    uri = normUri,
                    edits = listOf(
                        TextEdit(TextRange.of(firstDeclStart, firstDeclStart), constDecl),
                        TextEdit(range, constantName)
                    ),
                    expectedContentHash = doc.contentHash
                )
            ),
            description = "Extract constant '$constantName'"
        )
    }

    fun extractFunction(uri: String, range: TextRange, functionName: String): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri)
            ?: throw CodeAnalysisException("Document not found: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
        val profile = LanguageSemanticProfile.forLanguage(doc.languageId)
        validateIdentifierName(functionName, profile)
        validateNonEmptyRange(range, doc.text.length)

        val model = index.fileModel(normUri)
            ?: throw CodeAnalysisException("File is not indexed: $normUri", code = "CA_FILE_NOT_INDEXED")

        val selectedCode = doc.text.substring(range.start, range.end).trim()
        val enclosingFn = model.symbols
            .filter { it.isCallable() && it.range.start <= range.start && it.range.end >= range.end }
            .maxByOrNull { it.range.start }

        // Find referenced local variables/parameters declared outside `range`
        val capturedParams = LinkedHashMap<String, String?>()
        for (ref in model.references) {
            if (ref.range.start >= range.start && ref.range.end <= range.end && ref.targetSymbolId != null) {
                val target = index.symbolById(ref.targetSymbolId) ?: continue
                if (target.uri == normUri &&
                    (target.kind == SymbolKind.PARAMETER || target.kind == SymbolKind.VARIABLE) &&
                    target.range.start < range.start
                ) {
                    if (target.name !in capturedParams) {
                        capturedParams[target.name] = target.typeText
                    }
                }
            }
        }

        val isSingleExpr = !selectedCode.contains('\n') && !selectedCode.endsWith(';') && !selectedCode.startsWith("return ")
        val inferredRet = if (isSingleExpr) {
            val scopeId = model.symbolTable.innermostScopeAt(range.start)?.id ?: 0
            SourceTextScanner.inferLiteralOrExprType(selectedCode, scopeId, model.symbolTable, model.symbols.groupBy { it.name }, profile)
        } else {
            null
        }

        val paramDeclList = capturedParams.entries.joinToString(", ") { (pName, pType) ->
            when (doc.languageId) {
                AstLanguageId.KOTLIN, AstLanguageId.TYPESCRIPT, AstLanguageId.PYTHON, AstLanguageId.SWIFT, AstLanguageId.RUST ->
                    if (pType != null) "$pName: $pType" else if (doc.languageId == AstLanguageId.TYPESCRIPT) "$pName: any" else "$pName: Any"
                AstLanguageId.JAVA, AstLanguageId.CSHARP, AstLanguageId.CPP, AstLanguageId.C ->
                    "${pType ?: "auto"} $pName"
                AstLanguageId.GO ->
                    "$pName ${pType ?: "any"}"
                else -> pName
            }
        }

        val callArgs = capturedParams.keys.joinToString(", ")
        val callReplacement = if (doc.languageId in setOf(AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT, AstLanguageId.JAVA, AstLanguageId.C, AstLanguageId.CPP, AstLanguageId.CSHARP, AstLanguageId.PHP, AstLanguageId.RUST, AstLanguageId.DART)) {
            if (!isSingleExpr && doc.text.substring(range.start, range.end).trimEnd().endsWith(";")) "$functionName($callArgs);" else "$functionName($callArgs)"
        } else {
            "$functionName($callArgs)"
        }

        val insertOffset = enclosingFn?.range?.end ?: findLineStart(doc.text, range.start)
        val baseIndent = if (enclosingFn != null) extractIndent(doc.text, findLineStart(doc.text, enclosingFn.range.start)) else ""
        val bodyIndent = "$baseIndent    "
        val bodyLines = selectedCode.lines().joinToString("\n") { "$bodyIndent${it.trim()}" }
        val fnBody = if (isSingleExpr && doc.languageId != AstLanguageId.PYTHON) {
            "${bodyIndent}return $selectedCode${if (doc.languageId in setOf(AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT, AstLanguageId.JAVA, AstLanguageId.PHP, AstLanguageId.CSHARP, AstLanguageId.CPP, AstLanguageId.C)) ";" else ""}"
        } else if (isSingleExpr && doc.languageId == AstLanguageId.PYTHON) {
            "${bodyIndent}return $selectedCode"
        } else {
            bodyLines
        }

        val newFnText = when (doc.languageId) {
            AstLanguageId.KOTLIN -> {
                val ret = if (inferredRet != null) ": $inferredRet" else ""
                "\n\n${baseIndent}fun $functionName($paramDeclList)$ret {\n$fnBody\n${baseIndent}}"
            }
            AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT -> {
                val ret = if (doc.languageId == AstLanguageId.TYPESCRIPT && inferredRet != null) ": $inferredRet" else ""
                "\n\n${baseIndent}function $functionName($paramDeclList)$ret {\n$fnBody\n${baseIndent}}"
            }
            AstLanguageId.PYTHON -> {
                val ret = if (inferredRet != null) " -> $inferredRet" else ""
                "\n\n${baseIndent}def $functionName($paramDeclList)$ret:\n$fnBody\n"
            }
            AstLanguageId.PHP -> {
                val ret = if (inferredRet != null) ": $inferredRet" else ""
                "\n\n${baseIndent}function $functionName($paramDeclList)$ret {\n$fnBody\n${baseIndent}}"
            }
            AstLanguageId.RUST -> {
                val ret = if (inferredRet != null) " -> $inferredRet" else ""
                "\n\n${baseIndent}fn $functionName($paramDeclList)$ret {\n$fnBody\n${baseIndent}}"
            }
            AstLanguageId.GO -> {
                val ret = if (inferredRet != null) " $inferredRet" else ""
                "\n\n${baseIndent}func $functionName($paramDeclList)$ret {\n$fnBody\n${baseIndent}}"
            }
            else -> "\n\n${baseIndent}fun $functionName($paramDeclList) {\n$fnBody\n${baseIndent}}"
        }

        val edits = if (insertOffset > range.end) {
            listOf(
                TextEdit(range, callReplacement),
                TextEdit(TextRange.of(insertOffset, insertOffset), newFnText)
            )
        } else {
            listOf(
                TextEdit(TextRange.of(insertOffset, insertOffset), newFnText.trimStart('\n') + "\n\n"),
                TextEdit(range, callReplacement)
            )
        }

        return WorkspaceEdit(
            textEdits = listOf(TextFileEdit(normUri, edits, doc.contentHash)),
            description = "Extract function '$functionName'"
        )
    }

    fun inlineSymbol(uri: String, offset: Int): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val sym = resolveSymbolAt(normUri, offset)
            ?: throw CodeAnalysisException("No symbol found at $normUri:$offset for inline", code = "CA_SYMBOL_NOT_FOUND")
        val doc = workspace.snapshot(sym.uri)
            ?: throw CodeAnalysisException("Document not found: ${sym.uri}", code = "CA_DOCUMENT_NOT_FOUND")

        if (sym.kind == SymbolKind.VARIABLE || sym.kind == SymbolKind.CONSTANT) {
            val declSlice = doc.text.substring(sym.range.start, sym.range.end)
            val eqIdx = declSlice.indexOf('=')
            if (eqIdx < 0) {
                throw CodeAnalysisException("Cannot inline '${sym.name}': no initializer expression found", code = "CA_CANNOT_INLINE")
            }
            val initExpr = declSlice.substring(eqIdx + 1).trim().trimEnd(';')
            val editsByUri = LinkedHashMap<String, ArrayList<TextEdit>>()
            for (ref in index.referencesTo(sym.id)) {
                if (ref.isWrite) {
                    throw CodeAnalysisException("Cannot inline '${sym.name}': variable is reassigned", code = "CA_CANNOT_INLINE")
                }
                editsByUri.getOrPut(ref.uri) { ArrayList() }.add(TextEdit(ref.range, initExpr))
            }
            val removeRange = expandToWholeLine(doc.text, sym.range)
            editsByUri.getOrPut(sym.uri) { ArrayList() }.add(TextEdit(removeRange, ""))
            return WorkspaceEdit(
                textEdits = editsByUri.map { (u, list) ->
                    TextFileEdit(u, list, workspace.snapshot(u)?.contentHash)
                },
                description = "Inline '${sym.name}'"
            )
        }

        throw CodeAnalysisException("Inlining ${sym.kind} '${sym.name}' is unsupported without single-expression body", code = "CA_CANNOT_INLINE")
    }

    fun changeSignature(request: ChangeSignatureRequest): WorkspaceEdit {
        val normUri = workspace.normalizeUri(request.targetUri)
        val sym = resolveSymbolAt(normUri, request.offset)
            ?: throw CodeAnalysisException("No callable symbol found at $normUri:${request.offset}", code = "CA_SYMBOL_NOT_FOUND")
        if (!sym.isCallable() && sym.kind != SymbolKind.CLASS) {
            throw CodeAnalysisException("Symbol '${sym.name}' is not callable", code = "CA_INVALID_REFACTOR_TARGET")
        }
        val declDoc = workspace.snapshot(sym.uri)
            ?: throw CodeAnalysisException("Document not found: ${sym.uri}", code = "CA_DOCUMENT_NOT_FOUND")

        val editsByUri = LinkedHashMap<String, ArrayList<TextEdit>>()

        // 1. Update declaration signature (name + param list + optional return type)
        val targetName = request.newName ?: sym.name
        if (request.newName != null && request.newName != sym.name) {
            val profile = LanguageSemanticProfile.forLanguage(sym.languageId)
            validateIdentifierName(request.newName, profile)
            editsByUri.getOrPut(sym.uri) { ArrayList() }.add(TextEdit(sym.selectionRange, request.newName))
            addCrossFileImportRenameEdits(sym, request.newName) { fileUri, range, replacement ->
                editsByUri.getOrPut(fileUri) { ArrayList() }.add(TextEdit(range, replacement))
            }
        }

        val openParen = declDoc.text.indexOf('(', sym.selectionRange.end)
        val closeParen = if (openParen >= 0) SourceTextScanner.findMatchingParen(declDoc.text, openParen, sym.range.end) else -1
        if (openParen < 0 || closeParen < 0) {
            throw CodeAnalysisException("Could not locate parameter list for '${sym.name}'", code = "CA_INVALID_REFACTOR_TARGET")
        }

        val newParamListText = request.parameters.joinToString(", ") { p ->
            when (sym.languageId) {
                AstLanguageId.JAVA, AstLanguageId.CSHARP, AstLanguageId.C, AstLanguageId.CPP ->
                    "${p.typeText ?: "Object"} ${p.name}"
                AstLanguageId.GO ->
                    "${p.name} ${p.typeText ?: "any"}"
                else -> buildString {
                    append(p.name)
                    if (!p.typeText.isNullOrBlank()) append(": ").append(p.typeText)
                    if (!p.defaultValue.isNullOrBlank()) append(" = ").append(p.defaultValue)
                }
            }
        }
        editsByUri.getOrPut(sym.uri) { ArrayList() }
            .add(TextEdit(TextRange.of(openParen + 1, closeParen), newParamListText))

        if (request.newReturnType != null && sym.returnType != null) {
            val afterParenEnd = declDoc.text.indexOfAny(charArrayOf('{', '='), closeParen + 1)
                .let { if (it < 0 || it > sym.range.end) sym.range.end else it }
            val retSlice = declDoc.text.substring(closeParen + 1, afterParenEnd)
            val oldRetIdx = retSlice.indexOf(sym.returnType)
            if (oldRetIdx >= 0) {
                val absStart = closeParen + 1 + oldRetIdx
                editsByUri.getOrPut(sym.uri) { ArrayList() }
                    .add(TextEdit(TextRange.of(absStart, absStart + sym.returnType.length), request.newReturnType))
            }
        }

        // 2. Update all cross-file call sites
        for (ref in index.referencesTo(sym.id)) {
            if (ref.kind !in setOf(ReferenceKind.CALL, ReferenceKind.MEMBER_CALL, ReferenceKind.INSTANTIATION)) continue
            val callDoc = workspace.snapshot(ref.uri) ?: continue
            if (targetName != sym.name) {
                editsByUri.getOrPut(ref.uri) { ArrayList() }.add(TextEdit(ref.range, targetName))
            }
            val callOpenParen = callDoc.text.indexOf('(', ref.range.end)
            if (callOpenParen >= 0 && callDoc.text.substring(ref.range.end, callOpenParen).isBlank()) {
                val callCloseParen = SourceTextScanner.findMatchingParen(callDoc.text, callOpenParen)
                if (callCloseParen > callOpenParen) {
                    val existingArgs = SourceTextScanner.splitTopLevelArgs(callDoc.text, callOpenParen + 1, callCloseParen)
                    val newArgs = request.parameters.map { p ->
                        val origIdx = p.originalIndex
                        if (origIdx != null && origIdx in existingArgs.indices) {
                            existingArgs[origIdx].text
                        } else {
                            p.defaultArgumentValue ?: p.defaultValue ?: "null"
                        }
                    }.joinToString(", ")
                    editsByUri.getOrPut(ref.uri) { ArrayList() }
                        .add(TextEdit(TextRange.of(callOpenParen + 1, callCloseParen), newArgs))
                }
            }
        }

        return WorkspaceEdit(
            textEdits = editsByUri.map { (u, list) ->
                TextFileEdit(u, list, workspace.snapshot(u)?.contentHash)
            },
            description = "Change signature of '${sym.name}'"
        )
    }

    fun moveSymbol(sourceUri: String, offset: Int, targetUri: String): WorkspaceEdit {
        val normSrc = workspace.normalizeUri(sourceUri)
        val normTarget = workspace.normalizeUri(targetUri)
        val sym = resolveSymbolAt(normSrc, offset)
            ?: throw CodeAnalysisException("No symbol found at $normSrc:$offset to move", code = "CA_SYMBOL_NOT_FOUND")
        if (sym.containerId != null) {
            throw CodeAnalysisException("Only top-level symbols can be moved between files (found ${sym.qualifiedName})", code = "CA_INVALID_REFACTOR_TARGET")
        }
        val srcDoc = workspace.snapshot(normSrc)
            ?: throw CodeAnalysisException("Source document not found: $normSrc", code = "CA_DOCUMENT_NOT_FOUND")
        val targetDoc = workspace.snapshot(normTarget)

        val declText = srcDoc.text.substring(sym.range.start, sym.range.end)
        val removeRange = expandToWholeLine(srcDoc.text, sym.range)
        val edits = ArrayList<TextFileEdit>()
        val fileOps = ArrayList<FileOperationEdit>()

        // Check if source file still references sym from other symbols -> add import if needed
        val srcStillUsesSym = index.referencesTo(sym.id).any { it.uri == normSrc && (it.range.end <= sym.range.start || it.range.start >= sym.range.end) }

        val targetModel = index.fileModel(normTarget)
        val targetPkg = targetModel?.packageOrNamespace
        val srcModel = index.fileModel(normSrc)

        val srcFileEdits = ArrayList<TextEdit>()
        srcFileEdits.add(TextEdit(removeRange, ""))
        if (srcStillUsesSym && targetPkg != null && targetPkg != srcModel?.packageOrNamespace) {
            val importStmt = formatImportStatement(srcDoc.languageId, "$targetPkg.${sym.name}", normTarget)
            val insertPos = findImportInsertOffset(srcDoc.text)
            srcFileEdits.add(TextEdit(TextRange.of(insertPos, insertPos), importStmt))
        }
        edits.add(TextFileEdit(normSrc, srcFileEdits, srcDoc.contentHash))

        if (targetDoc == null) {
            val header = if (srcModel?.packageOrNamespace != null && srcDoc.languageId in setOf(AstLanguageId.KOTLIN, AstLanguageId.JAVA)) {
                "package ${srcModel.packageOrNamespace}\n\n"
            } else {
                ""
            }
            fileOps.add(FileOperationEdit(FileOperationKind.CREATE, normTarget, initialContent = "$header$declText\n"))
        } else {
            val appendPos = targetDoc.text.length
            val prefix = if (targetDoc.text.endsWith("\n\n") || targetDoc.text.isEmpty()) "" else if (targetDoc.text.endsWith("\n")) "\n" else "\n\n"
            edits.add(
                TextFileEdit(
                    uri = normTarget,
                    edits = listOf(TextEdit(TextRange.of(appendPos, appendPos), "$prefix$declText\n")),
                    expectedContentHash = targetDoc.contentHash
                )
            )
        }

        // Update cross-file imports pointing to sourceUri/oldPackage
        if (targetPkg != null && targetPkg != srcModel?.packageOrNamespace) {
            for (model in index.allFileModels()) {
                if (model.uri == normSrc || model.uri == normTarget) continue
                for (imp in model.imports) {
                    if (imp.importedName == sym.name && workspace.resolveImportUri(model.uri, imp.specifier, model.languageId) == normSrc) {
                        val consumerDoc = workspace.snapshot(model.uri) ?: continue
                        val newImport = formatImportStatement(consumerDoc.languageId, "$targetPkg.${sym.name}", normTarget).trimEnd('\n')
                        edits.add(TextFileEdit(model.uri, listOf(TextEdit(imp.range, newImport)), consumerDoc.contentHash))
                    }
                }
            }
        }

        return WorkspaceEdit(textEdits = edits, fileOperations = fileOps, description = "Move '${sym.name}' to '$normTarget'")
    }

    fun safeDelete(uri: String, offset: Int, force: Boolean = false): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val sym = resolveSymbolAt(normUri, offset)
            ?: throw CodeAnalysisException("No symbol found at $normUri:$offset for safeDelete", code = "CA_SYMBOL_NOT_FOUND")
        val doc = workspace.snapshot(sym.uri)
            ?: throw CodeAnalysisException("Document not found: ${sym.uri}", code = "CA_DOCUMENT_NOT_FOUND")

        val externalUsages = index.referencesTo(sym.id).filter { ref ->
            !(ref.uri == sym.uri && ref.range.start >= sym.range.start && ref.range.end <= sym.range.end)
        }
        if (externalUsages.isNotEmpty() && !force) {
            val sample = externalUsages.take(3).joinToString(", ") { "${it.uri}:${it.range.start}" }
            throw CodeAnalysisException(
                "Cannot safely delete '${sym.name}': ${externalUsages.size} active usage(s) remain (e.g. $sample)",
                code = "CA_SAFE_DELETE_CONFLICT"
            )
        }

        val removeRange = expandToWholeLine(doc.text, sym.range)
        return WorkspaceEdit(
            textEdits = listOf(TextFileEdit(sym.uri, listOf(TextEdit(removeRange, "")), doc.contentHash)),
            description = "Safe delete '${sym.name}'"
        )
    }

    fun organizeImports(uri: String): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri)
            ?: throw CodeAnalysisException("Document not found: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
        val model = index.fileModel(normUri)
            ?: throw CodeAnalysisException("File is not indexed: $normUri", code = "CA_FILE_NOT_INDEXED")
        if (model.imports.isEmpty()) {
            return WorkspaceEdit(description = "Organize imports (none)")
        }

        val referencedNames = model.references.map { it.name }.toSet()
        // Group by line-expanded range of each import statement
        val importLines = LinkedHashMap<String, TextRange>()
        for (imp in model.imports) {
            val isUsed = imp.isWildcard ||
                imp.effectiveLocalName == null ||
                imp.effectiveLocalName in referencedNames ||
                (imp.importedName != null && imp.importedName in referencedNames)
            val lineRange = expandToWholeLine(doc.text, imp.range)
            val lineText = doc.text.substring(lineRange.start, lineRange.end).trim()
            if (isUsed && lineText.isNotEmpty()) {
                importLines[lineText] = lineRange
            }
        }

        val allRanges = model.imports.map { expandToWholeLine(doc.text, it.range) }
        val blockStart = allRanges.minOf { it.start }
        val blockEnd = allRanges.maxOf { it.end }

        val sortedLines = importLines.keys.sortedWith(compareBy<String> { it.contains("./") || it.contains("../") }.thenBy { it })
        val replacement = if (sortedLines.isEmpty()) "" else sortedLines.joinToString("\n") + "\n"

        return WorkspaceEdit(
            textEdits = listOf(
                TextFileEdit(
                    uri = normUri,
                    edits = listOf(TextEdit(TextRange.of(blockStart, blockEnd), replacement)),
                    expectedContentHash = doc.contentHash
                )
            ),
            description = "Organize imports in '$normUri'"
        )
    }

    fun generateMembers(uri: String, offset: Int, kind: MemberGenerationKind): WorkspaceEdit {
        val normUri = workspace.normalizeUri(uri)
        val doc = workspace.snapshot(normUri)
            ?: throw CodeAnalysisException("Document not found: $normUri", code = "CA_DOCUMENT_NOT_FOUND")
        val model = index.fileModel(normUri)
            ?: throw CodeAnalysisException("File is not indexed: $normUri", code = "CA_FILE_NOT_INDEXED")

        val targetClass = model.symbols
            .filter { it.isTypeDeclaration() && offset >= it.range.start && offset <= it.range.end }
            .maxByOrNull { it.range.start }
            ?: resolveSymbolAt(normUri, offset)?.let { sym ->
                if (sym.isTypeDeclaration()) sym else sym.containerId?.let { index.symbolById(it) }
            }
            ?: throw CodeAnalysisException("No class/type found at $normUri:$offset for generateMembers", code = "CA_SYMBOL_NOT_FOUND")

        val closeBrace = doc.text.lastIndexOf('}', targetClass.range.end)
        val insertPos = if (closeBrace in targetClass.range.start..targetClass.range.end) closeBrace else targetClass.range.end
        val members = index.membersOf(targetClass.id)
        val fields = members.filter { it.kind == SymbolKind.FIELD || it.kind == SymbolKind.PROPERTY }

        val generatedCode = when (kind) {
            MemberGenerationKind.GETTER -> fields.joinToString("\n") { f ->
                val cap = f.name.replaceFirstChar { it.uppercaseChar() }
                val ret = f.typeText ?: "Any"
                when (doc.languageId) {
                    AstLanguageId.JAVA -> "    public $ret get$cap() { return this.${f.name}; }"
                    AstLanguageId.TYPESCRIPT -> "    get$cap(): $ret { return this.${f.name}; }"
                    else -> "    fun get$cap(): $ret = ${f.name}"
                }
            }
            MemberGenerationKind.SETTER -> fields.filter { it.isMutable }.joinToString("\n") { f ->
                val cap = f.name.replaceFirstChar { it.uppercaseChar() }
                val t = f.typeText ?: "Any"
                when (doc.languageId) {
                    AstLanguageId.JAVA -> "    public void set$cap($t value) { this.${f.name} = value; }"
                    AstLanguageId.TYPESCRIPT -> "    set$cap(value: $t): void { this.${f.name} = value; }"
                    else -> "    fun set$cap(value: $t) { ${f.name} = value }"
                }
            }
            MemberGenerationKind.CONSTRUCTOR -> {
                val params = fields.joinToString(", ") { f ->
                    when (doc.languageId) {
                        AstLanguageId.JAVA -> "${f.typeText ?: "Object"} ${f.name}"
                        else -> "${f.name}: ${f.typeText ?: "Any"}"
                    }
                }
                val assigns = fields.joinToString("\n") { f ->
                    if (doc.languageId == AstLanguageId.TYPESCRIPT || doc.languageId == AstLanguageId.JAVA) {
                        "        this.${f.name} = ${f.name};"
                    } else {
                        "        this.${f.name} = ${f.name}"
                    }
                }
                when (doc.languageId) {
                    AstLanguageId.JAVA -> "    public ${targetClass.name}($params) {\n$assigns\n    }"
                    AstLanguageId.TYPESCRIPT -> "    constructor($params) {\n$assigns\n    }"
                    else -> "    constructor($params) {\n$assigns\n    }"
                }
            }
            MemberGenerationKind.OVERRIDE_MEMBERS -> {
                val existingNames = members.map { it.name }.toSet()
                val abstractMethods = ArrayList<IndexedSymbol>()
                for (superName in targetClass.superTypes) {
                    val clean = superName.substringBefore('<').trim()
                    val superMembers = index.membersOfTypeName(clean)
                    for (m in superMembers) {
                        if (m.kind == SymbolKind.METHOD && m.name !in existingNames) {
                            abstractMethods.add(m)
                        }
                    }
                }
                abstractMethods.joinToString("\n\n") { m ->
                    val pList = m.parameters.joinToString(", ") { p ->
                        if (doc.languageId == AstLanguageId.JAVA) "${p.typeText ?: "Object"} ${p.name}" else "${p.name}: ${p.typeText ?: "Any"}"
                    }
                    when (doc.languageId) {
                        AstLanguageId.JAVA -> "    @Override\n    public ${m.returnType ?: "void"} ${m.name}($pList) {\n        throw new UnsupportedOperationException(\"Not implemented\");\n    }"
                        AstLanguageId.TYPESCRIPT -> "    override ${m.name}($pList)${m.returnType?.let { ": $it" }.orEmpty()} {\n        throw new Error(\"Not implemented\");\n    }"
                        else -> "    override fun ${m.name}($pList)${m.returnType?.let { ": $it" }.orEmpty()} {\n        throw IllegalStateException(\"Not implemented\")\n    }"
                    }
                }
            }
        }

        if (generatedCode.isBlank()) {
            return WorkspaceEdit(description = "Generate $kind (nothing to generate)")
        }

        val snippet = if (insertPos > 0 && doc.text[insertPos - 1] != '\n') "\n$generatedCode\n" else "$generatedCode\n"
        return WorkspaceEdit(
            textEdits = listOf(TextFileEdit(normUri, listOf(TextEdit(TextRange.of(insertPos, insertPos), snippet)), doc.contentHash)),
            description = "Generate $kind for '${targetClass.name}'"
        )
    }

    fun applyQuickFix(action: CodeAction): ApplyEditResult =
        applier.applyToOverlays(action.edit)

    fun applyEdit(edit: WorkspaceEdit): ApplyEditResult = applier.applyToOverlays(edit)

    suspend fun applyEditAndSave(edit: WorkspaceEdit, persistToDisk: Boolean): ApplyEditResult =
        applier.apply(edit, persistToDisk = persistToDisk)

    private fun addCrossFileImportRenameEdits(
        target: IndexedSymbol,
        newName: String,
        onEdit: (uri: String, range: TextRange, replacement: String) -> Unit
    ) {
        for (model in index.allFileModels()) {
            if (model.uri == target.uri) continue
            for (imp in model.imports) {
                val matchesTarget = imp.importedName == target.name &&
                    (workspace.resolveImportUri(model.uri, imp.specifier, model.languageId) == target.uri ||
                        imp.specifier.replace('\\', '.').replace("::", ".") == target.qualifiedName)
                if (matchesTarget) {
                    val doc = workspace.snapshot(model.uri) ?: continue
                    val slice = doc.text.substring(imp.range.start, imp.range.end)
                    val idx = slice.lastIndexOf(target.name)
                    if (idx >= 0) {
                        val r = TextRange.of(imp.range.start + idx, imp.range.start + idx + target.name.length)
                        onEdit(model.uri, r, newName)
                    }
                }
            }
        }
    }

    private fun resolveSymbolAt(uri: String, offset: Int): IndexedSymbol? {
        val model = index.fileModel(uri) ?: return null
        val decl = model.symbols.firstOrNull { offset >= it.selectionRange.start && offset <= it.selectionRange.end }
        if (decl != null) return decl
        val ref = model.references.firstOrNull { offset >= it.range.start && offset <= it.range.end }
        if (ref?.targetSymbolId != null) {
            return index.symbolById(ref.targetSymbolId)
        }
        return null
    }

    private fun validateIdentifierName(name: String, profile: LanguageSemanticProfile) {
        if (name.isBlank()) {
            throw CodeAnalysisException("Identifier name must not be blank", code = "CA_INVALID_IDENTIFIER")
        }
        val clean = if (profile.languageId == AstLanguageId.PHP) name.removePrefix("$") else name
        if (clean.isEmpty() || !SourceTextScanner.isIdentStart(clean[0]) || clean.any { !SourceTextScanner.isIdentPart(it) }) {
            throw CodeAnalysisException("Invalid identifier name: '$name'", code = "CA_INVALID_IDENTIFIER")
        }
        if (clean in profile.keywords) {
            throw CodeAnalysisException("Cannot use language keyword '$name' as identifier", code = "CA_KEYWORD_IDENTIFIER")
        }
    }

    private fun validateNonEmptyRange(range: TextRange, maxLen: Int) {
        if (range.isEmpty || range.start < 0 || range.end > maxLen) {
            throw CodeAnalysisException("Invalid extraction range $range for length $maxLen", code = "CA_INVALID_RANGE")
        }
    }

    private fun findLineStart(text: String, offset: Int): Int {
        var i = offset.coerceIn(0, text.length)
        while (i > 0 && text[i - 1] != '\n') i--
        return i
    }

    private fun extractIndent(text: String, lineStart: Int): String {
        var i = lineStart
        while (i < text.length && (text[i] == ' ' || text[i] == '\t')) i++
        return text.substring(lineStart, i)
    }

    private fun expandToWholeLine(text: String, range: TextRange): TextRange {
        var s = range.start.coerceIn(0, text.length)
        while (s > 0 && text[s - 1] != '\n') s--
        var e = range.end.coerceIn(s, text.length)
        while (e < text.length && text[e] != '\n') e++
        if (e < text.length && text[e] == '\n') e++
        return TextRange.of(s, e)
    }

    private fun findImportInsertOffset(text: String): Int {
        val pkgMatch = Regex("""^\s*(?:package|namespace)\s+[^\n]+\n+""", RegexOption.MULTILINE).find(text)
        return pkgMatch?.range?.last?.plus(1) ?: 0
    }

    private fun formatImportStatement(languageId: String, fqName: String, targetUri: String): String =
        when (languageId) {
            AstLanguageId.KOTLIN -> "import $fqName\n"
            AstLanguageId.JAVA -> "import $fqName;\n"
            AstLanguageId.TYPESCRIPT, AstLanguageId.JAVASCRIPT -> {
                val rel = "./" + targetUri.substringAfterLast('/').substringBeforeLast('.')
                val symName = fqName.substringAfterLast('.')
                "import { $symName } from \"$rel\";\n"
            }
            AstLanguageId.PYTHON -> {
                val mod = targetUri.substringAfterLast('/').substringBeforeLast('.')
                val symName = fqName.substringAfterLast('.')
                "from $mod import $symName\n"
            }
            else -> "import $fqName\n"
        }
}
