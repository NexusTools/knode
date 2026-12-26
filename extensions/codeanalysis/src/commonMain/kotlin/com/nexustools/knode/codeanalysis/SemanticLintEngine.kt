package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.internal.LanguageFamily
import com.nexustools.knode.codeanalysis.internal.LanguageSemanticProfile
import com.nexustools.knode.codeanalysis.internal.SourceTextScanner

/**
 * Deep semantic linter detecting syntax errors, undeclared symbols (with typo QuickFixes),
 * unknown receiver members (with typo QuickFixes), type mismatches, mutability violations,
 * call arity/parameter mismatches, unresolved imports, duplicate declarations, and unused
 * imports/locals across all 24 languages.
 */
class SemanticLintEngine(
    private val index: CodeIndex
) {
    fun lintFile(uri: String): List<LintDiagnostic> {
        val normUri = index.workspace.normalizeUri(uri)
        if (index.workspace.isVirtualSdkUri(normUri)) return emptyList()
        val model = index.fileModel(normUri) ?: return emptyList()
        val doc = index.workspace.snapshot(normUri) ?: return emptyList()
        val profile = LanguageSemanticProfile.forLanguage(model.languageId)
        val diagnostics = ArrayList<LintDiagnostic>()

        diagnostics.addAll(model.astDiagnostics)
        diagnostics.addAll(model.localDiagnostics)

        val importedMap = index.resolveVisibleImportedSymbols(model)
        val importedLocalNames = model.imports.mapNotNull { it.effectiveLocalName }.toSet()
        val hasWildcardImport = model.imports.any { it.isWildcard }

        // 1. Unresolved imports
        checkUnresolvedImports(normUri, model, diagnostics)

        // 2. Duplicate declarations in same scope
        checkDuplicateDeclarations(normUri, model, profile, diagnostics)

        // 3. Return type mismatches in functions/methods
        checkReturnTypes(normUri, doc.text, model, profile, diagnostics)

        // 4. References: undeclared symbols, unknown members, mutability, write type mismatch, arity & arg types
        checkReferences(normUri, doc.text, model, profile, importedMap, importedLocalNames, hasWildcardImport, diagnostics)

        // 5. Unused imports & unused locals
        checkUnusedImportsAndLocals(normUri, doc.text, model, importedMap, diagnostics)

        return deduplicateAndSort(diagnostics)
    }

    fun lintWorkspace(): Map<String, List<LintDiagnostic>> {
        val out = LinkedHashMap<String, List<LintDiagnostic>>()
        for (model in index.allFileModels()) {
            if (index.workspace.isVirtualSdkUri(model.uri)) continue
            out[model.uri] = lintFile(model.uri)
        }
        return out
    }

    private fun checkUnresolvedImports(
        uri: String,
        model: FileSemanticModel,
        out: MutableList<LintDiagnostic>
    ) {
        val workspaceUris = index.workspace.allUris()
        for (imp in model.imports) {
            val spec = imp.specifier.trim()
            if (spec.isEmpty()) continue
            val resolvedUri = index.workspace.resolveImportUri(uri, spec, model.languageId)
            if (resolvedUri != null) continue

            val isRelative = spec.startsWith("./") || spec.startsWith("../") || spec.startsWith("/")
            val looksInternalPackage = workspaceUris.any { other ->
                if (other == uri) return@any false
                val otherModel = index.fileModel(other)
                val otherPkg = otherModel?.packageOrNamespace
                !otherPkg.isNullOrBlank() && spec.startsWith(otherPkg.substringBefore('.'))
            }

            if (isRelative || (looksInternalPackage && !imp.isWildcard && !resolvesViaQualifiedSymbol(spec))) {
                val stemCandidates = workspaceUris
                    .filter { it != uri }
                    .map { "./" + it.substringAfterLast('/').substringBeforeLast('.') }
                val fixes = if (isRelative) {
                    TypoSuggestionEngine.suggestQuickFixes(
                        uri = uri,
                        range = imp.range,
                        misspelled = spec,
                        candidates = stemCandidates,
                        diagnosticCode = LintCode.UNRESOLVED_IMPORT
                    )
                } else {
                    emptyList()
                }
                out.add(
                    LintDiagnostic(
                        uri = uri,
                        range = imp.range,
                        severity = LintSeverity.ERROR,
                        code = LintCode.UNRESOLVED_IMPORT,
                        message = "Unresolved import '$spec'",
                        quickFixes = fixes
                    )
                )
            }
        }
    }

    private fun resolvesViaQualifiedSymbol(spec: String): Boolean {
        val dotSpec = spec.replace('\\', '.').replace("::", ".")
        val tail = dotSpec.substringAfterLast('.')
        return index.symbolsByName(tail).any { it.qualifiedName == dotSpec }
    }

    private fun checkDuplicateDeclarations(
        uri: String,
        model: FileSemanticModel,
        profile: LanguageSemanticProfile,
        out: MutableList<LintDiagnostic>
    ) {
        val grouped = model.symbols.groupBy { it.scopeId to it.name }
        for ((_, list) in grouped) {
            if (list.size <= 1) continue
            // Filter out benign parameter/property overlaps or valid overloads
            val nonSynthetic = list.filter { it.kind != SymbolKind.MODULE && it.kind != SymbolKind.PACKAGE && it.kind != SymbolKind.NAMESPACE }
            if (nonSynthetic.size <= 1) continue

            val seen = ArrayList<IndexedSymbol>()
            for (sym in nonSynthetic) {
                val conflict = seen.firstOrNull { prev ->
                    if (sym.isCallable() && prev.isCallable() && profile.supportsOverloads) {
                        prev.parameters.map { profile.canonicalType(it.typeText) } == sym.parameters.map { profile.canonicalType(it.typeText) }
                    } else {
                        true
                    }
                }
                if (conflict != null) {
                    out.add(
                        LintDiagnostic(
                            uri = uri,
                            range = sym.selectionRange,
                            severity = LintSeverity.ERROR,
                            code = LintCode.DUPLICATE_DECLARATION,
                            message = "Duplicate declaration of '${sym.name}'",
                            relatedLocations = listOf(conflict.location())
                        )
                    )
                } else {
                    seen.add(sym)
                }
            }
        }
    }

    private fun checkReturnTypes(
        uri: String,
        text: String,
        model: FileSemanticModel,
        profile: LanguageSemanticProfile,
        out: MutableList<LintDiagnostic>
    ) {
        if (profile.isDynamicTyped) return
        val returnRegex = Regex("""\breturn\s+([^;\n}]+)""")
        for (sym in model.symbols) {
            if (sym.kind != SymbolKind.FUNCTION && sym.kind != SymbolKind.METHOD) continue
            val declaredReturn = sym.returnType ?: continue
            val canonExpected = profile.canonicalType(declaredReturn) ?: continue
            if (canonExpected == "void") continue

            val sliceStart = sym.selectionRange.end.coerceIn(0, text.length)
            val sliceEnd = sym.range.end.coerceIn(sliceStart, text.length)
            val bodySlice = text.substring(sliceStart, sliceEnd)

            // Check explicit `return <expr>` statements in this function's body
            for (m in returnRegex.findAll(bodySlice)) {
                val expr = m.groupValues[1].trim()
                val absStart = sliceStart + m.range.first
                val absEnd = sliceStart + m.range.last + 1
                val scope = model.symbolTable.innermostScopeAt(absStart)
                val scopeId = scope?.id ?: sym.scopeId
                val inferred = SourceTextScanner.inferLiteralOrExprType(
                    expr = expr,
                    scopeId = scopeId,
                    symbolTable = model.symbolTable,
                    allSymbolsByName = model.symbols.groupBy { it.name },
                    profile = profile
                )
                if (inferred != null && !profile.areTypesCompatible(declaredReturn, inferred)) {
                    out.add(
                        LintDiagnostic(
                            uri = uri,
                            range = TextRange.of(absStart, absEnd),
                            severity = LintSeverity.ERROR,
                            code = LintCode.TYPE_MISMATCH,
                            message = "Return type mismatch in '${sym.name}': expected '$declaredReturn', got '$inferred'"
                        )
                    )
                }
            }
        }
    }

    private fun checkReferences(
        uri: String,
        text: String,
        model: FileSemanticModel,
        profile: LanguageSemanticProfile,
        importedMap: Map<String, List<IndexedSymbol>>,
        importedLocalNames: Set<String>,
        hasWildcardImport: Boolean,
        out: MutableList<LintDiagnostic>
    ) {
        val visibleByScopeCache = HashMap<Int, List<String>>()

        for (ref in model.references) {
            // A. Unknown member access on resolved receiver type
            if (ref.kind == ReferenceKind.MEMBER_ACCESS || ref.kind == ReferenceKind.MEMBER_CALL) {
                if (ref.targetSymbolId == null && ref.receiverType != null) {
                    val cleanRecvType = ref.receiverType.substringBefore('<').trimEnd('?', '!')
                    val typeExistsInWorkspace = index.symbolsByName(cleanRecvType).any { it.isTypeDeclaration() }
                    if (typeExistsInWorkspace) {
                        val members = index.membersOfTypeName(cleanRecvType)
                        val memberNames = members.map { it.name }.distinct()
                        val suggestions = TypoSuggestionEngine.suggestCandidates(ref.name, memberNames)
                        val hintSuffix = suggestions.firstOrNull()?.let { " Did you mean '${it.candidate}'?" }.orEmpty()
                        val quickFixes = TypoSuggestionEngine.suggestQuickFixes(
                            uri = uri,
                            range = ref.range,
                            misspelled = ref.name,
                            candidates = memberNames,
                            diagnosticCode = LintCode.UNKNOWN_MEMBER
                        )
                        out.add(
                            LintDiagnostic(
                                uri = uri,
                                range = ref.range,
                                severity = LintSeverity.ERROR,
                                code = LintCode.UNKNOWN_MEMBER,
                                message = "Unresolved member '${ref.name}' on type '$cleanRecvType'.$hintSuffix",
                                quickFixes = quickFixes
                            )
                        )
                        continue
                    }
                }
            }

            // B. Undeclared / unresolved symbol
            if (ref.targetSymbolId == null &&
                ref.kind in setOf(
                    ReferenceKind.READ,
                    ReferenceKind.WRITE,
                    ReferenceKind.CALL,
                    ReferenceKind.INSTANTIATION,
                    ReferenceKind.TYPE_REFERENCE,
                    ReferenceKind.INHERITANCE
                )
            ) {
                val shouldCheck = when (profile.family) {
                    LanguageFamily.CODE_BRACE,
                    LanguageFamily.CODE_INDENT,
                    LanguageFamily.CODE_END,
                    LanguageFamily.GLSL -> true
                    LanguageFamily.CSS -> ref.name.startsWith("--") || ref.name.startsWith("$")
                    else -> false
                }
                if (shouldCheck &&
                    ref.name !in profile.builtins &&
                    ref.name !in profile.keywords &&
                    ref.name !in importedLocalNames &&
                    !hasWildcardImport
                ) {
                    val candidateNames = visibleByScopeCache.getOrPut(ref.scopeId) {
                        buildSet {
                            for (s in model.symbolTable.visibleSymbols(ref.scopeId)) add(s.name)
                            for (s in model.symbols) if (s.containerId == null) add(s.name)
                            addAll(importedMap.keys)
                            for (k in importedLocalNames) add(k)
                            for (s in index.allSymbols()) {
                                if (s.containerId == null && s.languageId == model.languageId) add(s.name)
                            }
                        }.toList()
                    }
                    val suggestions = TypoSuggestionEngine.suggestCandidates(ref.name, candidateNames)
                    val hintSuffix = suggestions.firstOrNull()?.let { " Did you mean '${it.candidate}'?" }.orEmpty()
                    val quickFixes = TypoSuggestionEngine.suggestQuickFixes(
                        uri = uri,
                        range = ref.range,
                        misspelled = ref.name,
                        candidates = candidateNames,
                        diagnosticCode = LintCode.UNDECLARED_SYMBOL
                    )
                    out.add(
                        LintDiagnostic(
                            uri = uri,
                            range = ref.range,
                            severity = LintSeverity.ERROR,
                            code = LintCode.UNDECLARED_SYMBOL,
                            message = "Unresolved symbol '${ref.name}'.$hintSuffix",
                            quickFixes = quickFixes
                        )
                    )
                    continue
                }
            }

            val target = ref.targetSymbolId?.let { index.symbolById(it) } ?: continue

            // C. Mutability violation (reassignment to val/const/readonly/final)
            if (ref.isWrite && !target.isMutable) {
                val quickFixes = buildMutabilityQuickFix(target, text)
                out.add(
                    LintDiagnostic(
                        uri = uri,
                        range = ref.range,
                        severity = LintSeverity.ERROR,
                        code = LintCode.MUTABILITY_VIOLATION,
                        message = "Cannot reassign immutable ${target.kind.name.lowercase()} '${target.name}'",
                        relatedLocations = listOf(target.location()),
                        quickFixes = quickFixes
                    )
                )
            }

            // D. Assignment type mismatch
            if (ref.isWrite && target.typeText != null) {
                val rhsType = ref.argumentTypes.firstOrNull()
                if (rhsType != null && !profile.areTypesCompatible(target.typeText, rhsType)) {
                    out.add(
                        LintDiagnostic(
                            uri = uri,
                            range = ref.range,
                            severity = LintSeverity.ERROR,
                            code = LintCode.TYPE_MISMATCH,
                            message = "Type mismatch: cannot assign '$rhsType' to '${target.name}' of type '${target.typeText}'",
                            relatedLocations = listOf(target.location())
                        )
                    )
                }
            }

            // E. Call argument count (arity) & parameter type mismatches
            if (ref.kind in setOf(ReferenceKind.CALL, ReferenceKind.MEMBER_CALL, ReferenceKind.INSTANTIATION) &&
                ref.argCount != null &&
                (target.isCallable() || ((target.kind == SymbolKind.CLASS || target.kind == SymbolKind.STRUCT) && target.parameters.isNotEmpty()))
            ) {
                val params = target.parameters
                val minArgs = params.count { !it.isOptional && !it.isVariadic }
                val hasVariadic = params.any { it.isVariadic }
                val maxArgs = if (hasVariadic) Int.MAX_VALUE else params.size
                val actualArgs = ref.argCount
                if (actualArgs < minArgs || actualArgs > maxArgs) {
                    val expectedLabel = if (minArgs == maxArgs) "$minArgs" else if (hasVariadic) "$minArgs+" else "$minArgs..$maxArgs"
                    out.add(
                        LintDiagnostic(
                            uri = uri,
                            range = ref.range,
                            severity = LintSeverity.ERROR,
                            code = LintCode.ARITY_MISMATCH,
                            message = "Wrong number of arguments for '${target.name}': expected $expectedLabel, got $actualArgs",
                            relatedLocations = listOf(target.location())
                        )
                    )
                } else if (!profile.isDynamicTyped) {
                    for (idx in 0 until minOf(actualArgs, params.size)) {
                        val param = params[idx]
                        val argType = ref.argumentTypes.getOrNull(idx) ?: continue
                        val paramType = param.typeText ?: continue
                        if (!profile.areTypesCompatible(paramType, argType)) {
                            val argRange = ref.argumentRanges.getOrNull(idx) ?: ref.range
                            out.add(
                                LintDiagnostic(
                                    uri = uri,
                                    range = argRange,
                                    severity = LintSeverity.ERROR,
                                    code = LintCode.PARAMETER_TYPE_MISMATCH,
                                    message = "Argument type mismatch for parameter '${param.name}' of '${target.name}': expected '$paramType', got '$argType'",
                                    relatedLocations = listOf(target.location())
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun checkUnusedImportsAndLocals(
        uri: String,
        text: String,
        model: FileSemanticModel,
        importedMap: Map<String, List<IndexedSymbol>>,
        out: MutableList<LintDiagnostic>
    ) {
        val referencedNames = model.references.map { it.name }.toSet()
        val referencedTargetIds = model.references.mapNotNull { it.targetSymbolId }.toSet()

        // Unused imports
        val _unusedMap = importedMap
        for (imp in model.imports) {
            if (imp.isWildcard) continue
            val local = imp.effectiveLocalName ?: continue
            val usedByName = local in referencedNames
            val usedByTarget = imp.importedName != null && imp.importedName in referencedNames
            if (!usedByName && !usedByTarget) {
                val removeRange = expandToWholeLine(text, imp.range)
                out.add(
                    LintDiagnostic(
                        uri = uri,
                        range = imp.range,
                        severity = LintSeverity.WARNING,
                        code = LintCode.UNUSED_IMPORT,
                        message = "Unused import '$local'",
                        quickFixes = listOf(
                            CodeAction(
                                title = "Remove unused import '$local'",
                                kind = CodeActionKind.QUICKFIX,
                                edit = WorkspaceEdit(
                                    textEdits = listOf(TextFileEdit(uri, listOf(TextEdit(removeRange, "")))),
                                    description = "Remove unused import '$local'"
                                ),
                                isPreferred = true,
                                diagnosticCodes = listOf(LintCode.UNUSED_IMPORT)
                            )
                        )
                    )
                )
            }
        }

        // Unused locals
        for (sym in model.symbols) {
            if (sym.kind != SymbolKind.VARIABLE && sym.kind != SymbolKind.CONSTANT) continue
            if (sym.containerId == null) continue // top-level / module exports may be consumed externally
            if (sym.name.startsWith("_")) continue
            val container = model.symbolTable.symbolById(sym.containerId) ?: continue
            if (!container.isCallable()) continue // class fields/properties may be accessed externally
            if (sym.id !in referencedTargetIds && sym.name !in referencedNames) {
                out.add(
                    LintDiagnostic(
                        uri = uri,
                        range = sym.selectionRange,
                        severity = LintSeverity.HINT,
                        code = LintCode.UNUSED_LOCAL,
                        message = "Unused local variable '${sym.name}'",
                        quickFixes = listOf(
                            CodeAction(
                                title = "Rename '${sym.name}' to '_${sym.name}'",
                                kind = CodeActionKind.QUICKFIX,
                                edit = WorkspaceEdit(
                                    textEdits = listOf(TextFileEdit(uri, listOf(TextEdit(sym.selectionRange, "_${sym.name}")))),
                                    description = "Prefix unused local with '_'"
                                ),
                                isPreferred = false,
                                diagnosticCodes = listOf(LintCode.UNUSED_LOCAL)
                            )
                        )
                    )
                )
            }
        }
    }

    private fun buildMutabilityQuickFix(target: IndexedSymbol, text: String): List<CodeAction> {
        val declStart = target.range.start.coerceIn(0, text.length)
        val selStart = target.selectionRange.start.coerceIn(declStart, text.length)
        val prefix = text.substring(declStart, selStart)
        val replacementKeyword = when {
            prefix.contains("val ") -> "val" to "var"
            prefix.contains("const ") -> "const" to "let"
            prefix.contains("readonly ") -> "readonly" to ""
            else -> return emptyList()
        }
        val kwIdx = prefix.indexOf(replacementKeyword.first)
        if (kwIdx < 0) return emptyList()
        val kwRange = TextRange.of(declStart + kwIdx, declStart + kwIdx + replacementKeyword.first.length)
        return listOf(
            CodeAction(
                title = "Make '${target.name}' mutable ('${replacementKeyword.second.ifEmpty { "mutable" }}')",
                kind = CodeActionKind.QUICKFIX,
                edit = WorkspaceEdit(
                    textEdits = listOf(TextFileEdit(target.uri, listOf(TextEdit(kwRange, replacementKeyword.second)))),
                    description = "Change '${target.name}' mutability"
                ),
                isPreferred = true,
                diagnosticCodes = listOf(LintCode.MUTABILITY_VIOLATION)
            )
        )
    }

    private fun expandToWholeLine(text: String, range: TextRange): TextRange {
        var s = range.start.coerceIn(0, text.length)
        while (s > 0 && text[s - 1] != '\n') s--
        var e = range.end.coerceIn(s, text.length)
        while (e < text.length && text[e] != '\n') e++
        if (e < text.length && text[e] == '\n') e++
        return TextRange.of(s, e)
    }

    private fun deduplicateAndSort(diagnostics: List<LintDiagnostic>): List<LintDiagnostic> {
        val seen = HashSet<String>()
        val result = ArrayList<LintDiagnostic>(diagnostics.size)
        for (d in diagnostics) {
            val key = "${d.uri}|${d.range.packed}|${d.code}|${d.message}"
            if (seen.add(key)) {
                result.add(d)
            }
        }
        return result.sortedWith(compareBy<LintDiagnostic> { it.severity.ordinal }.thenBy { it.range.start })
    }
}
