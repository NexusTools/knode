package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.csharp.compiler.CsDecl
import com.nexustools.knode.ast.csharp.compiler.CsExpr
import com.nexustools.knode.ast.csharp.compiler.CsStmt
import com.nexustools.knode.ast.csharp.compiler.CsTypeRef
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticReference
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Compiler-AST-backed semantic extractor for C# 13 documents.
 */
object CSharpSemanticExtractor : AstSemanticExtractor {
    override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot {
        val unit = CSharpAstLanguagePlugin.parseCompilerAst(doc, options)
        val symbols = mutableListOf<AstSemanticSymbol>()
        val refs = mutableListOf<AstSemanticReference>()

        for (decl in unit.members) {
            extractDecl(decl, null, symbols, refs)
        }
        for (stmt in unit.topLevelStatements) {
            extractStmt(stmt, refs)
        }
        return AstSemanticSnapshot(symbols, refs, unit.diagnostics)
    }

    private fun extractDecl(
        decl: CsDecl,
        container: String?,
        symbols: MutableList<AstSemanticSymbol>,
        refs: MutableList<AstSemanticReference>
    ) {
        when (decl) {
            is CsDecl.NamespaceDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "namespace",
                        range = decl.range,
                        selectionRange = decl.range,
                        containerQualifiedName = container
                    )
                )
                for (m in decl.members) extractDecl(m, qname, symbols, refs)
            }
            is CsDecl.TypeDecl -> {
                val qname = qualify(container, decl.name)
                val kind = when (decl.kind) {
                    CsDecl.TypeKind.CLASS -> "class"
                    CsDecl.TypeKind.STRUCT -> "struct"
                    CsDecl.TypeKind.INTERFACE -> "interface"
                    CsDecl.TypeKind.RECORD -> "record"
                    CsDecl.TypeKind.RECORD_STRUCT -> "record struct"
                }
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = kind,
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        superTypes = decl.baseTypes.map { formatType(it) },
                        isStatic = "static" in decl.modifiers,
                        isAbstract = "abstract" in decl.modifiers,
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
                for (bt in decl.baseTypes) extractTypeRefs(bt, refs)
                for (p in decl.primaryConstructorParams) {
                    extractTypeRefs(p.type, refs)
                    p.defaultValue?.let { extractExpr(it, refs) }
                }
                for (m in decl.members) extractDecl(m, qname, symbols, refs)
            }
            is CsDecl.EnumDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "enum",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        typeText = decl.underlyingType?.let { formatType(it) },
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
                for (m in decl.members) {
                    symbols.add(
                        AstSemanticSymbol(
                            name = m.name,
                            qualifiedName = qualify(qname, m.name),
                            kind = "enum_member",
                            range = m.range,
                            selectionRange = m.range,
                            containerQualifiedName = qname
                        )
                    )
                    m.value?.let { extractExpr(it, refs) }
                }
            }
            is CsDecl.DelegateDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "delegate",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        returnType = formatType(decl.returnType),
                        parameterNames = decl.parameters.map { it.name },
                        parameterTypes = decl.parameters.map { formatType(it.type) },
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
            }
            is CsDecl.MethodDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "method",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        returnType = formatType(decl.returnType),
                        parameterNames = decl.parameters.map { it.name },
                        parameterTypes = decl.parameters.map { formatType(it.type) },
                        isStatic = "static" in decl.modifiers,
                        isAbstract = "abstract" in decl.modifiers,
                        isAsync = "async" in decl.modifiers,
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
                extractTypeRefs(decl.returnType, refs)
                decl.parameters.forEach { extractTypeRefs(it.type, refs); it.defaultValue?.let { e -> extractExpr(e, refs) } }
                decl.body?.let { extractStmt(it, refs) }
                decl.expressionBody?.let { extractExpr(it, refs) }
            }
            is CsDecl.ConstructorDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "constructor",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        parameterNames = decl.parameters.map { it.name },
                        parameterTypes = decl.parameters.map { formatType(it.type) },
                        isStatic = "static" in decl.modifiers,
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
                decl.initializerArgs.forEach { extractExpr(it.expression, refs) }
                decl.body?.let { extractStmt(it, refs) }
                decl.expressionBody?.let { extractExpr(it, refs) }
            }
            is CsDecl.PropertyDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "property",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        typeText = formatType(decl.type),
                        isMutable = decl.accessors.any { it.kind == "set" || it.kind == "init" },
                        isStatic = "static" in decl.modifiers,
                        isAbstract = "abstract" in decl.modifiers,
                        visibility = extractVisibility(decl.modifiers),
                        docComment = decl.docComment
                    )
                )
                extractTypeRefs(decl.type, refs)
                decl.accessors.forEach { acc ->
                    acc.body?.let { extractStmt(it, refs) }
                    acc.expressionBody?.let { extractExpr(it, refs) }
                }
                decl.expressionBody?.let { extractExpr(it, refs) }
                decl.initializer?.let { extractExpr(it, refs) }
            }
            is CsDecl.EventDecl -> {
                val qname = qualify(container, decl.name)
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = "event",
                        range = decl.range,
                        selectionRange = decl.nameRange,
                        containerQualifiedName = container,
                        typeText = formatType(decl.type),
                        isStatic = "static" in decl.modifiers,
                        visibility = extractVisibility(decl.modifiers)
                    )
                )
                extractTypeRefs(decl.type, refs)
            }
            is CsDecl.FieldDecl -> {
                extractTypeRefs(decl.type, refs)
                for (d in decl.declarators) {
                    symbols.add(
                        AstSemanticSymbol(
                            name = d.name,
                            qualifiedName = qualify(container, d.name),
                            kind = "field",
                            range = d.range,
                            selectionRange = d.range,
                            containerQualifiedName = container,
                            typeText = formatType(decl.type),
                            isMutable = "readonly" !in decl.modifiers && "const" !in decl.modifiers,
                            isStatic = "static" in decl.modifiers || "const" in decl.modifiers,
                            visibility = extractVisibility(decl.modifiers),
                            docComment = decl.docComment
                        )
                    )
                    d.initializer?.let { extractExpr(it, refs) }
                }
            }
            is CsDecl.IndexerDecl -> {
                extractTypeRefs(decl.type, refs)
                decl.accessors.forEach { acc ->
                    acc.body?.let { extractStmt(it, refs) }
                    acc.expressionBody?.let { extractExpr(it, refs) }
                }
                decl.expressionBody?.let { extractExpr(it, refs) }
            }
            is CsDecl.OperatorDecl -> {
                extractTypeRefs(decl.returnType, refs)
                decl.body?.let { extractStmt(it, refs) }
                decl.expressionBody?.let { extractExpr(it, refs) }
            }
            is CsDecl.UsingDirective, is CsDecl.AttributeSpec, is CsDecl.TypeParamDecl, is CsDecl.Error -> {}
        }
    }

    private fun extractStmt(stmt: CsStmt, refs: MutableList<AstSemanticReference>) {
        when (stmt) {
            is CsStmt.Block -> stmt.statements.forEach { extractStmt(it, refs) }
            is CsStmt.LocalVarDecl -> {
                extractTypeRefs(stmt.type, refs)
                stmt.declarators.forEach { it.initializer?.let { e -> extractExpr(e, refs) } }
            }
            is CsStmt.LocalFunc -> {
                stmt.declaration.body?.let { extractStmt(it, refs) }
                stmt.declaration.expressionBody?.let { extractExpr(it, refs) }
            }
            is CsStmt.ExprStmt -> extractExpr(stmt.expression, refs)
            is CsStmt.If -> {
                extractExpr(stmt.condition, refs)
                extractStmt(stmt.thenBranch, refs)
                stmt.elseBranch?.let { extractStmt(it, refs) }
            }
            is CsStmt.Switch -> {
                extractExpr(stmt.expression, refs)
                stmt.sections.forEach { sec -> sec.statements.forEach { extractStmt(it, refs) } }
            }
            is CsStmt.While -> {
                extractExpr(stmt.condition, refs)
                extractStmt(stmt.body, refs)
            }
            is CsStmt.DoWhile -> {
                extractStmt(stmt.body, refs)
                extractExpr(stmt.condition, refs)
            }
            is CsStmt.For -> {
                stmt.initializer?.let { extractStmt(it, refs) }
                stmt.initializers.forEach { extractExpr(it, refs) }
                stmt.condition?.let { extractExpr(it, refs) }
                stmt.iterators.forEach { extractExpr(it, refs) }
                extractStmt(stmt.body, refs)
            }
            is CsStmt.ForEach -> {
                extractTypeRefs(stmt.elementType, refs)
                extractExpr(stmt.collection, refs)
                extractStmt(stmt.body, refs)
            }
            is CsStmt.UsingStmt -> {
                stmt.resourceDecl?.let { extractStmt(it, refs) }
                stmt.resourceExpr?.let { extractExpr(it, refs) }
                extractStmt(stmt.body, refs)
            }
            is CsStmt.TryCatchFinally -> {
                extractStmt(stmt.tryBlock, refs)
                stmt.catches.forEach { c ->
                    c.exceptionType?.let { extractTypeRefs(it, refs) }
                    c.filter?.let { extractExpr(it, refs) }
                    extractStmt(c.block, refs)
                }
                stmt.finallyBlock?.let { extractStmt(it, refs) }
            }
            is CsStmt.Throw -> stmt.expression?.let { extractExpr(it, refs) }
            is CsStmt.Return -> stmt.expression?.let { extractExpr(it, refs) }
            is CsStmt.YieldReturn -> extractExpr(stmt.expression, refs)
            is CsStmt.Lock -> {
                extractExpr(stmt.target, refs)
                extractStmt(stmt.body, refs)
            }
            is CsStmt.Checked -> extractStmt(stmt.block, refs)
            is CsStmt.Empty, is CsStmt.YieldBreak, is CsStmt.Break, is CsStmt.Continue, is CsStmt.Error -> {}
        }
    }

    private fun extractExpr(expr: CsExpr, refs: MutableList<AstSemanticReference>) {
        when (expr) {
            is CsExpr.Identifier -> refs.add(AstSemanticReference(expr.name, null, "identifier", expr.range))
            is CsExpr.MemberAccess -> {
                extractExpr(expr.receiver, refs)
                refs.add(AstSemanticReference(expr.member, null, "member", expr.range))
                expr.typeArguments.forEach { extractTypeRefs(it, refs) }
            }
            is CsExpr.Invocation -> {
                val calleeName = when (val c = expr.callee) {
                    is CsExpr.Identifier -> c.name
                    is CsExpr.MemberAccess -> c.member
                    else -> null
                }
                if (calleeName != null) {
                    refs.add(AstSemanticReference(calleeName, null, "call", expr.range, expr.arguments.size))
                }
                extractExpr(expr.callee, refs)
                expr.arguments.forEach { extractExpr(it.expression, refs) }
            }
            is CsExpr.ElementAccess -> {
                extractExpr(expr.receiver, refs)
                expr.arguments.forEach { extractExpr(it.expression, refs) }
            }
            is CsExpr.NewObject -> {
                expr.type?.let { extractTypeRefs(it, refs) }
                expr.arguments.forEach { extractExpr(it.expression, refs) }
                expr.initializer.forEach { extractExpr(it, refs) }
            }
            is CsExpr.NewArray -> {
                expr.elementType?.let { extractTypeRefs(it, refs) }
                expr.sizes.forEach { extractExpr(it, refs) }
                expr.initializer.forEach { extractExpr(it, refs) }
            }
            is CsExpr.Binary -> { extractExpr(expr.left, refs); extractExpr(expr.right, refs) }
            is CsExpr.Assign -> { extractExpr(expr.target, refs); extractExpr(expr.value, refs) }
            is CsExpr.Conditional -> {
                extractExpr(expr.condition, refs)
                extractExpr(expr.whenTrue, refs)
                extractExpr(expr.whenFalse, refs)
            }
            is CsExpr.Prefix -> extractExpr(expr.operand, refs)
            is CsExpr.Postfix -> extractExpr(expr.operand, refs)
            is CsExpr.Cast -> { extractTypeRefs(expr.targetType, refs); extractExpr(expr.expression, refs) }
            is CsExpr.TypeCheck -> { extractExpr(expr.expression, refs); extractTypeRefs(expr.targetType, refs) }
            is CsExpr.AwaitExpr -> extractExpr(expr.expression, refs)
            is CsExpr.RefExpr -> extractExpr(expr.expression, refs)
            is CsExpr.ThrowExpr -> extractExpr(expr.expression, refs)
            is CsExpr.IndexFromEnd -> extractExpr(expr.operand, refs)
            is CsExpr.RangeExpr -> { expr.start?.let { extractExpr(it, refs) }; expr.end?.let { extractExpr(it, refs) } }
            is CsExpr.InterpolatedString -> expr.parts.forEach { it.expression?.let { e -> extractExpr(e, refs) } }
            is CsExpr.SwitchExpr -> {
                extractExpr(expr.subject, refs)
                expr.arms.forEach { it.guard?.let { g -> extractExpr(g, refs) }; extractExpr(it.expression, refs) }
            }
            is CsExpr.Lambda -> {
                expr.bodyExpr?.let { extractExpr(it, refs) }
                expr.bodyBlock?.let { extractStmt(it, refs) }
            }
            is CsExpr.WithExpr -> { extractExpr(expr.target, refs); expr.initializers.forEach { extractExpr(it, refs) } }
            is CsExpr.CollectionExpr -> expr.elements.forEach { extractExpr(it, refs) }
            is CsExpr.Spread -> extractExpr(expr.expression, refs)
            is CsExpr.TupleExpr -> expr.elements.forEach { extractExpr(it, refs) }
            is CsExpr.Parenthesized -> extractExpr(expr.expression, refs)
            is CsExpr.TypeOfExpr -> extractTypeRefs(expr.type, refs)
            is CsExpr.SizeOfExpr -> extractTypeRefs(expr.type, refs)
            is CsExpr.DefaultExpr -> expr.type?.let { extractTypeRefs(it, refs) }
            is CsExpr.NameOfExpr -> extractExpr(expr.target, refs)
            is CsExpr.TypeRefExpr -> extractTypeRefs(expr.type, refs)
            is CsExpr.Literal, is CsExpr.ThisExpr, is CsExpr.BaseExpr, is CsExpr.Error -> {}
        }
    }

    private fun extractTypeRefs(type: CsTypeRef, refs: MutableList<AstSemanticReference>) {
        when (type) {
            is CsTypeRef.Named -> refs.add(AstSemanticReference(type.name, null, "type", type.range))
            is CsTypeRef.Generic -> {
                extractTypeRefs(type.target, refs)
                type.typeArguments.forEach { extractTypeRefs(it, refs) }
            }
            is CsTypeRef.Array -> extractTypeRefs(type.elementType, refs)
            is CsTypeRef.Nullable -> extractTypeRefs(type.elementType, refs)
            is CsTypeRef.RefType -> extractTypeRefs(type.elementType, refs)
            is CsTypeRef.Pointer -> extractTypeRefs(type.elementType, refs)
            is CsTypeRef.Tuple -> type.elements.forEach { extractTypeRefs(it.type, refs) }
            is CsTypeRef.FunctionPointer -> {
                type.parameterTypes.forEach { extractTypeRefs(it, refs) }
                extractTypeRefs(type.returnType, refs)
            }
            is CsTypeRef.Predefined, is CsTypeRef.Error -> {}
        }
    }

    private fun formatType(type: CsTypeRef): String = when (type) {
        is CsTypeRef.Predefined -> type.name
        is CsTypeRef.Named -> when {
            type.aliasQualifier != null -> "${type.aliasQualifier}::${type.name}"
            type.qualifier != null -> "${formatType(type.qualifier)}.${type.name}"
            else -> type.name
        }
        is CsTypeRef.Generic -> "${formatType(type.target)}<${type.typeArguments.joinToString(", ") { formatType(it) }}>"
        is CsTypeRef.Array -> "${formatType(type.elementType)}${type.ranks.joinToString("") { r -> "[" + ",".repeat((r - 1).coerceAtLeast(0)) + "]" }}"
        is CsTypeRef.Nullable -> "${formatType(type.elementType)}?"
        is CsTypeRef.RefType -> if (type.isReadOnly) "ref readonly ${formatType(type.elementType)}" else "ref ${formatType(type.elementType)}"
        is CsTypeRef.Pointer -> "${formatType(type.elementType)}*"
        is CsTypeRef.Tuple -> "(${type.elements.joinToString(", ") { if (it.name != null) "${formatType(it.type)} ${it.name}" else formatType(it.type) }})"
        is CsTypeRef.FunctionPointer -> "delegate*<${(type.parameterTypes + type.returnType).joinToString(", ") { formatType(it) }}>"
        is CsTypeRef.Error -> type.text
    }

    private fun qualify(container: String?, name: String): String =
        if (container.isNullOrEmpty()) name else "$container.$name"

    private fun extractVisibility(modifiers: List<String>): String = when {
        "private" in modifiers && "protected" in modifiers -> "private protected"
        "protected" in modifiers && "internal" in modifiers -> "protected internal"
        "private" in modifiers -> "private"
        "protected" in modifiers -> "protected"
        "internal" in modifiers -> "internal"
        "file" in modifiers -> "file"
        else -> "public"
    }
}
