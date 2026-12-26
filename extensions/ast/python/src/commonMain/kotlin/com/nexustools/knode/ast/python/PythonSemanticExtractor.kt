package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.python.compiler.PyExpr
import com.nexustools.knode.ast.python.compiler.PyProgram
import com.nexustools.knode.ast.python.compiler.PyStmt
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticReference
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler-AST semantic extractor for Python 3.13, deriving classes, functions/methods,
 * parameters, type annotations, variables, type aliases, and references from [PyProgram].
 */
object PythonSemanticExtractor : AstSemanticExtractor {
    override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot {
        val program = PythonAstLanguagePlugin.parseCompilerAst(doc, options)
        return extractFromProgram(program, doc.text)
    }

    fun extractFromProgram(program: PyProgram, sourceText: String): AstSemanticSnapshot {
        val symbols = mutableListOf<AstSemanticSymbol>()
        val references = mutableListOf<AstSemanticReference>()
        visitStmts(program.body, null, sourceText, symbols, references)
        return AstSemanticSnapshot(
            symbols = symbols,
            references = references,
            diagnostics = program.diagnostics
        )
    }

    private fun visitStmts(
        stmts: List<PyStmt>,
        containerQName: String?,
        sourceText: String,
        symbols: MutableList<AstSemanticSymbol>,
        references: MutableList<AstSemanticReference>
    ) {
        for (stmt in stmts) {
            visitStmt(stmt, containerQName, sourceText, symbols, references)
        }
    }

    private fun visitStmt(
        stmt: PyStmt,
        containerQName: String?,
        sourceText: String,
        symbols: MutableList<AstSemanticSymbol>,
        references: MutableList<AstSemanticReference>
    ) {
        when (stmt) {
            is PyStmt.ClassDef -> {
                val qname = qualify(containerQName, stmt.name)
                val superTypes = stmt.bases.map { slice(sourceText, it.range) }
                symbols.add(
                    AstSemanticSymbol(
                        name = stmt.name,
                        qualifiedName = qname,
                        kind = "class",
                        range = stmt.range,
                        selectionRange = stmt.nameRange,
                        containerQualifiedName = containerQName,
                        superTypes = superTypes,
                        visibility = visibilityOf(stmt.name)
                    )
                )
                for (base in stmt.bases) {
                    visitExpr(base, sourceText, references, isWrite = false)
                }
                for (dec in stmt.decorators) {
                    visitExpr(dec.expr, sourceText, references, isWrite = false)
                }
                visitStmts(stmt.body, qname, sourceText, symbols, references)
            }
            is PyStmt.FuncDef -> addFunction(
                stmt.name, stmt.nameRange, stmt.params, stmt.body, stmt.decorators,
                stmt.returns, stmt.range, isAsync = false, containerQName, sourceText, symbols, references
            )
            is PyStmt.AsyncFuncDef -> addFunction(
                stmt.name, stmt.nameRange, stmt.params, stmt.body, stmt.decorators,
                stmt.returns, stmt.range, isAsync = true, containerQName, sourceText, symbols, references
            )
            is PyStmt.TypeAlias -> {
                val qname = qualify(containerQName, stmt.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = stmt.name,
                        qualifiedName = qname,
                        kind = "type_alias",
                        range = stmt.range,
                        selectionRange = stmt.nameRange,
                        containerQualifiedName = containerQName,
                        typeText = slice(sourceText, stmt.value.range),
                        visibility = visibilityOf(stmt.name)
                    )
                )
                visitExpr(stmt.value, sourceText, references, isWrite = false)
            }
            is PyStmt.Assign -> {
                for (target in stmt.targets) {
                    if (target is PyExpr.Name) {
                        symbols.add(
                            AstSemanticSymbol(
                                name = target.id,
                                qualifiedName = qualify(containerQName, target.id),
                                kind = if (containerQName == null) "variable" else "field",
                                range = stmt.range,
                                selectionRange = target.range,
                                containerQualifiedName = containerQName,
                                isMutable = true,
                                visibility = visibilityOf(target.id)
                            )
                        )
                    } else {
                        visitExpr(target, sourceText, references, isWrite = true)
                    }
                }
                visitExpr(stmt.value, sourceText, references, isWrite = false)
            }
            is PyStmt.AnnAssign -> {
                val typeText = slice(sourceText, stmt.annotation.range)
                if (stmt.target is PyExpr.Name) {
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.target.id,
                            qualifiedName = qualify(containerQName, stmt.target.id),
                            kind = if (containerQName == null) "variable" else "field",
                            range = stmt.range,
                            selectionRange = stmt.target.range,
                            containerQualifiedName = containerQName,
                            typeText = typeText,
                            isMutable = true,
                            visibility = visibilityOf(stmt.target.id)
                        )
                    )
                } else {
                    visitExpr(stmt.target, sourceText, references, isWrite = true)
                }
                visitExpr(stmt.annotation, sourceText, references, isWrite = false)
                stmt.value?.let { visitExpr(it, sourceText, references, isWrite = false) }
            }
            is PyStmt.AugAssign -> {
                visitExpr(stmt.target, sourceText, references, isWrite = true)
                visitExpr(stmt.value, sourceText, references, isWrite = false)
            }
            is PyStmt.Return -> stmt.value?.let { visitExpr(it, sourceText, references, isWrite = false) }
            is PyStmt.Delete -> stmt.targets.forEach { visitExpr(it, sourceText, references, isWrite = true) }
            is PyStmt.If -> {
                visitExpr(stmt.test, sourceText, references, isWrite = false)
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
                visitStmts(stmt.orElse, containerQName, sourceText, symbols, references)
            }
            is PyStmt.While -> {
                visitExpr(stmt.test, sourceText, references, isWrite = false)
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
                visitStmts(stmt.orElse, containerQName, sourceText, symbols, references)
            }
            is PyStmt.For -> {
                visitExpr(stmt.target, sourceText, references, isWrite = true)
                visitExpr(stmt.iter, sourceText, references, isWrite = false)
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
                visitStmts(stmt.orElse, containerQName, sourceText, symbols, references)
            }
            is PyStmt.AsyncFor -> {
                visitExpr(stmt.target, sourceText, references, isWrite = true)
                visitExpr(stmt.iter, sourceText, references, isWrite = false)
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
                visitStmts(stmt.orElse, containerQName, sourceText, symbols, references)
            }
            is PyStmt.With -> {
                for (item in stmt.items) {
                    visitExpr(item.contextExpr, sourceText, references, isWrite = false)
                    item.optionalVars?.let { visitExpr(it, sourceText, references, isWrite = true) }
                }
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
            }
            is PyStmt.AsyncWith -> {
                for (item in stmt.items) {
                    visitExpr(item.contextExpr, sourceText, references, isWrite = false)
                    item.optionalVars?.let { visitExpr(it, sourceText, references, isWrite = true) }
                }
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
            }
            is PyStmt.Match -> {
                visitExpr(stmt.subject, sourceText, references, isWrite = false)
                for (c in stmt.cases) {
                    c.guard?.let { visitExpr(it, sourceText, references, isWrite = false) }
                    visitStmts(c.body, containerQName, sourceText, symbols, references)
                }
            }
            is PyStmt.Raise -> {
                stmt.exc?.let { visitExpr(it, sourceText, references, isWrite = false) }
                stmt.cause?.let { visitExpr(it, sourceText, references, isWrite = false) }
            }
            is PyStmt.Try -> {
                visitStmts(stmt.body, containerQName, sourceText, symbols, references)
                for (h in stmt.handlers) {
                    h.type?.let { visitExpr(it, sourceText, references, isWrite = false) }
                    visitStmts(h.body, containerQName, sourceText, symbols, references)
                }
                visitStmts(stmt.orElse, containerQName, sourceText, symbols, references)
                visitStmts(stmt.finalBody, containerQName, sourceText, symbols, references)
            }
            is PyStmt.Assert -> {
                visitExpr(stmt.test, sourceText, references, isWrite = false)
                stmt.msg?.let { visitExpr(it, sourceText, references, isWrite = false) }
            }
            is PyStmt.Import -> {
                for (alias in stmt.names) {
                    references.add(AstSemanticReference(alias.name, null, "import", alias.range))
                }
            }
            is PyStmt.ImportFrom -> {
                for (alias in stmt.names) {
                    references.add(AstSemanticReference(alias.name, stmt.module, "import", alias.range))
                }
            }
            is PyStmt.ExprStmt -> visitExpr(stmt.value, sourceText, references, isWrite = false)
            is PyStmt.Global, is PyStmt.Nonlocal, is PyStmt.Pass, is PyStmt.Break, is PyStmt.Continue -> Unit
        }
    }

    private fun addFunction(
        name: String,
        nameRange: TextRange,
        params: List<com.nexustools.knode.ast.python.compiler.PyParam>,
        body: List<PyStmt>,
        decorators: List<com.nexustools.knode.ast.python.compiler.PyDecorator>,
        returns: PyExpr?,
        range: TextRange,
        isAsync: Boolean,
        containerQName: String?,
        sourceText: String,
        symbols: MutableList<AstSemanticSymbol>,
        references: MutableList<AstSemanticReference>
    ) {
        val qname = qualify(containerQName, name)
        val paramNames = params.map { it.name }
        val paramTypes = params.map { p -> p.annotation?.let { slice(sourceText, it.range) } }
        val returnType = returns?.let { slice(sourceText, it.range) }
        val isStatic = decorators.any {
            val d = it.expr
            d is PyExpr.Name && d.id == "staticmethod"
        }
        val kind = if (containerQName != null) "method" else "function"
        symbols.add(
            AstSemanticSymbol(
                name = name,
                qualifiedName = qname,
                kind = kind,
                range = range,
                selectionRange = nameRange,
                containerQualifiedName = containerQName,
                returnType = returnType,
                parameterNames = paramNames,
                parameterTypes = paramTypes,
                isStatic = isStatic,
                isAsync = isAsync,
                visibility = visibilityOf(name)
            )
        )
        for (dec in decorators) {
            visitExpr(dec.expr, sourceText, references, isWrite = false)
        }
        for (p in params) {
            p.annotation?.let { visitExpr(it, sourceText, references, isWrite = false) }
            p.defaultValue?.let { visitExpr(it, sourceText, references, isWrite = false) }
        }
        returns?.let { visitExpr(it, sourceText, references, isWrite = false) }
        visitStmts(body, qname, sourceText, symbols, references)
    }

    private fun visitExpr(
        expr: PyExpr,
        sourceText: String,
        references: MutableList<AstSemanticReference>,
        isWrite: Boolean
    ) {
        when (expr) {
            is PyExpr.Name -> references.add(
                AstSemanticReference(expr.id, null, "name", expr.range, isWrite = isWrite)
            )
            is PyExpr.Attribute -> {
                val qualifier = slice(sourceText, expr.value.range)
                references.add(
                    AstSemanticReference(expr.attr, qualifier, "member", expr.range, isWrite = isWrite)
                )
                visitExpr(expr.value, sourceText, references, isWrite = false)
            }
            is PyExpr.Call -> {
                val argCount = expr.args.size + expr.keywords.size
                when (val f = expr.func) {
                    is PyExpr.Name -> references.add(
                        AstSemanticReference(f.id, null, "call", f.range, argumentCount = argCount)
                    )
                    is PyExpr.Attribute -> {
                        references.add(
                            AstSemanticReference(f.attr, slice(sourceText, f.value.range), "call", f.range, argumentCount = argCount)
                        )
                        visitExpr(f.value, sourceText, references, isWrite = false)
                    }
                    else -> visitExpr(f, sourceText, references, isWrite = false)
                }
                expr.args.forEach { visitExpr(it, sourceText, references, isWrite = false) }
                expr.keywords.forEach { visitExpr(it.value, sourceText, references, isWrite = false) }
            }
            is PyExpr.BoolOp -> expr.values.forEach { visitExpr(it, sourceText, references, isWrite = false) }
            is PyExpr.BinOp -> {
                visitExpr(expr.left, sourceText, references, isWrite = false)
                visitExpr(expr.right, sourceText, references, isWrite = false)
            }
            is PyExpr.UnaryOp -> visitExpr(expr.operand, sourceText, references, isWrite = false)
            is PyExpr.Lambda -> visitExpr(expr.body, sourceText, references, isWrite = false)
            is PyExpr.IfExp -> {
                visitExpr(expr.body, sourceText, references, isWrite = false)
                visitExpr(expr.test, sourceText, references, isWrite = false)
                visitExpr(expr.orElse, sourceText, references, isWrite = false)
            }
            is PyExpr.Dict -> expr.entries.forEach { e ->
                e.key?.let { visitExpr(it, sourceText, references, isWrite = false) }
                visitExpr(e.value, sourceText, references, isWrite = false)
            }
            is PyExpr.Set -> expr.elts.forEach { visitExpr(it, sourceText, references, isWrite = false) }
            is PyExpr.ListComp -> {
                visitExpr(expr.elt, sourceText, references, isWrite = false)
                expr.generators.forEach { g ->
                    visitExpr(g.target, sourceText, references, isWrite = true)
                    visitExpr(g.iter, sourceText, references, isWrite = false)
                    g.ifs.forEach { visitExpr(it, sourceText, references, isWrite = false) }
                }
            }
            is PyExpr.SetComp -> {
                visitExpr(expr.elt, sourceText, references, isWrite = false)
                expr.generators.forEach { g ->
                    visitExpr(g.target, sourceText, references, isWrite = true)
                    visitExpr(g.iter, sourceText, references, isWrite = false)
                    g.ifs.forEach { visitExpr(it, sourceText, references, isWrite = false) }
                }
            }
            is PyExpr.DictComp -> {
                visitExpr(expr.key, sourceText, references, isWrite = false)
                visitExpr(expr.value, sourceText, references, isWrite = false)
                expr.generators.forEach { g ->
                    visitExpr(g.target, sourceText, references, isWrite = true)
                    visitExpr(g.iter, sourceText, references, isWrite = false)
                    g.ifs.forEach { visitExpr(it, sourceText, references, isWrite = false) }
                }
            }
            is PyExpr.GeneratorExp -> {
                visitExpr(expr.elt, sourceText, references, isWrite = false)
                expr.generators.forEach { g ->
                    visitExpr(g.target, sourceText, references, isWrite = true)
                    visitExpr(g.iter, sourceText, references, isWrite = false)
                    g.ifs.forEach { visitExpr(it, sourceText, references, isWrite = false) }
                }
            }
            is PyExpr.Await -> visitExpr(expr.value, sourceText, references, isWrite = false)
            is PyExpr.Yield -> expr.value?.let { visitExpr(it, sourceText, references, isWrite = false) }
            is PyExpr.YieldFrom -> visitExpr(expr.value, sourceText, references, isWrite = false)
            is PyExpr.Compare -> {
                visitExpr(expr.left, sourceText, references, isWrite = false)
                expr.ops.forEach { visitExpr(it.comparator, sourceText, references, isWrite = false) }
            }
            is PyExpr.JoinedStr -> expr.values.forEach { visitExpr(it, sourceText, references, isWrite = false) }
            is PyExpr.FormattedValue -> visitExpr(expr.value, sourceText, references, isWrite = false)
            is PyExpr.Subscript -> {
                visitExpr(expr.value, sourceText, references, isWrite = false)
                visitExpr(expr.slice, sourceText, references, isWrite = false)
            }
            is PyExpr.Slice -> {
                expr.lower?.let { visitExpr(it, sourceText, references, isWrite = false) }
                expr.upper?.let { visitExpr(it, sourceText, references, isWrite = false) }
                expr.step?.let { visitExpr(it, sourceText, references, isWrite = false) }
            }
            is PyExpr.Starred -> visitExpr(expr.value, sourceText, references, isWrite = isWrite)
            is PyExpr.ListExpr -> expr.elts.forEach { visitExpr(it, sourceText, references, isWrite = isWrite) }
            is PyExpr.TupleExpr -> expr.elts.forEach { visitExpr(it, sourceText, references, isWrite = isWrite) }
            is PyExpr.NamedExpr -> {
                visitExpr(expr.target, sourceText, references, isWrite = true)
                visitExpr(expr.value, sourceText, references, isWrite = false)
            }
            is PyExpr.Constant -> Unit
        }
    }

    private fun qualify(container: String?, name: String): String =
        if (container.isNullOrEmpty()) name else "$container.$name"

    private fun visibilityOf(name: String): String = when {
        name.startsWith("__") && !name.endsWith("__") -> "private"
        name.startsWith("_") -> "protected"
        else -> "public"
    }

    private fun slice(text: String, range: TextRange): String {
        val s = range.start.coerceIn(0, text.length)
        val e = range.end.coerceIn(s, text.length)
        return text.substring(s, e)
    }
}
