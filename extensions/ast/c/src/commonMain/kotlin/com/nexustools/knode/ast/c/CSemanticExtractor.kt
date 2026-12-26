package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.c.compiler.CDecl
import com.nexustools.knode.ast.c.compiler.CExpr
import com.nexustools.knode.ast.c.compiler.CStmt
import com.nexustools.knode.ast.c.compiler.CTypeRef
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticReference
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Compiler-AST semantic extractor for C23 translation units.
 */
object CSemanticExtractor : AstSemanticExtractor {
    override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot {
        val unit = CAstLanguagePlugin.parseCompilerAst(doc, options)
        val symbols = ArrayList<AstSemanticSymbol>()
        val references = ArrayList<AstSemanticReference>()

        for (decl in unit.declarations) {
            extractDecl(decl, symbols, references)
        }
        return AstSemanticSnapshot(symbols, references, unit.diagnostics)
    }

    private fun extractDecl(
        decl: CDecl,
        symbols: MutableList<AstSemanticSymbol>,
        references: MutableList<AstSemanticReference>
    ) {
        when (decl) {
            is CDecl.FunctionDecl -> {
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = decl.name,
                        kind = "function",
                        range = decl.range,
                        selectionRange = decl.selectionRange,
                        returnType = formatType(decl.returnType),
                        parameterNames = decl.params.mapNotNull { it.name },
                        parameterTypes = decl.params.map { formatType(it.type) },
                        isStatic = decl.storageClass == "static"
                    )
                )
                decl.body?.let { extractStmt(it, references) }
            }
            is CDecl.VarDecl -> {
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = decl.name,
                        kind = "variable",
                        range = decl.range,
                        selectionRange = decl.selectionRange,
                        typeText = formatType(decl.type),
                        isMutable = true,
                        isStatic = decl.storageClass == "static"
                    )
                )
                decl.initializer?.let { extractExpr(it, references) }
            }
            is CDecl.StructDecl -> decl.name?.let {
                symbols.add(AstSemanticSymbol(it, it, "struct", decl.range, decl.selectionRange))
            }
            is CDecl.UnionDecl -> decl.name?.let {
                symbols.add(AstSemanticSymbol(it, it, "union", decl.range, decl.selectionRange))
            }
            is CDecl.EnumDecl -> decl.name?.let {
                symbols.add(AstSemanticSymbol(it, it, "enum", decl.range, decl.selectionRange))
            }
            is CDecl.TypedefDecl -> {
                symbols.add(AstSemanticSymbol(decl.name, decl.name, "typedef", decl.range, decl.selectionRange, typeText = formatType(decl.target)))
            }
            is CDecl.StaticAssertDecl -> extractExpr(decl.condition, references)
        }
    }

    private fun extractStmt(stmt: CStmt, references: MutableList<AstSemanticReference>) {
        when (stmt) {
            is CStmt.Compound -> stmt.statements.forEach { extractStmt(it, references) }
            is CStmt.DeclStmt -> if (stmt.decl is CDecl.VarDecl) stmt.decl.initializer?.let { extractExpr(it, references) }
            is CStmt.ExprStmt -> extractExpr(stmt.expr, references)
            is CStmt.If -> {
                extractExpr(stmt.condition, references)
                extractStmt(stmt.thenBranch, references)
                stmt.elseBranch?.let { extractStmt(it, references) }
            }
            is CStmt.While -> {
                extractExpr(stmt.condition, references)
                extractStmt(stmt.body, references)
            }
            is CStmt.DoWhile -> {
                extractStmt(stmt.body, references)
                extractExpr(stmt.condition, references)
            }
            is CStmt.For -> {
                stmt.init?.let { extractStmt(it, references) }
                stmt.condition?.let { extractExpr(it, references) }
                stmt.update?.let { extractExpr(it, references) }
                extractStmt(stmt.body, references)
            }
            is CStmt.Switch -> {
                extractExpr(stmt.condition, references)
                extractStmt(stmt.body, references)
            }
            is CStmt.Case -> {
                stmt.value?.let { extractExpr(it, references) }
                extractStmt(stmt.body, references)
            }
            is CStmt.Return -> stmt.value?.let { extractExpr(it, references) }
            is CStmt.Label -> extractStmt(stmt.statement, references)
            is CStmt.Break, is CStmt.Continue, is CStmt.Goto, is CStmt.Empty -> Unit
        }
    }

    private fun extractExpr(expr: CExpr, references: MutableList<AstSemanticReference>) {
        when (expr) {
            is CExpr.Identifier -> references.add(AstSemanticReference(expr.name, kind = "read", range = expr.range))
            is CExpr.Call -> {
                if (expr.callee is CExpr.Identifier) {
                    references.add(AstSemanticReference(expr.callee.name, kind = "call", range = expr.callee.range, argumentCount = expr.args.size))
                } else {
                    extractExpr(expr.callee, references)
                }
                expr.args.forEach { extractExpr(it, references) }
            }
            is CExpr.Binary -> {
                extractExpr(expr.left, references)
                extractExpr(expr.right, references)
            }
            is CExpr.Assign -> {
                if (expr.target is CExpr.Identifier) {
                    references.add(AstSemanticReference(expr.target.name, kind = "write", range = expr.target.range, isWrite = true))
                } else {
                    extractExpr(expr.target, references)
                }
                extractExpr(expr.value, references)
            }
            is CExpr.Unary -> extractExpr(expr.operand, references)
            is CExpr.Ternary -> {
                extractExpr(expr.condition, references)
                extractExpr(expr.thenExpr, references)
                extractExpr(expr.elseExpr, references)
            }
            is CExpr.Index -> {
                extractExpr(expr.target, references)
                extractExpr(expr.index, references)
            }
            is CExpr.Member -> extractExpr(expr.target, references)
            is CExpr.Cast -> extractExpr(expr.expr, references)
            is CExpr.Sizeof -> expr.expr?.let { extractExpr(it, references) }
            is CExpr.InitList -> expr.elements.forEach { extractExpr(it, references) }
            else -> Unit
        }
    }

    private fun formatType(type: CTypeRef): String = when (type) {
        is CTypeRef.Primitive -> type.name
        is CTypeRef.Pointer -> "${formatType(type.target)}*"
        is CTypeRef.Array -> "${formatType(type.element)}[]"
        is CTypeRef.StructRef -> "struct ${type.name}"
        is CTypeRef.UnionRef -> "union ${type.name}"
        is CTypeRef.EnumRef -> "enum ${type.name}"
        is CTypeRef.TypedefRef -> type.name
        is CTypeRef.FunctionPointer -> "${formatType(type.returnType)}(*)(${type.paramTypes.joinToString(", ") { formatType(it) }})"
        is CTypeRef.Qualified -> "${type.qualifiers.joinToString(" ")} ${formatType(type.base)}"
    }
}
