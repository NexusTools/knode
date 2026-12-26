package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.cpp.compiler.CppDecl
import com.nexustools.knode.ast.cpp.compiler.CppTypeRef
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Compiler-AST semantic extractor for C++23 translation units.
 */
object CppSemanticExtractor : AstSemanticExtractor {
    override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot {
        val unit = CppAstLanguagePlugin.parseCompilerAst(doc, options)
        val symbols = ArrayList<AstSemanticSymbol>()
        for (decl in unit.declarations) {
            extractDecl(decl, null, symbols)
        }
        return AstSemanticSnapshot(symbols, emptyList(), unit.diagnostics)
    }

    private fun extractDecl(decl: CppDecl, container: String?, symbols: MutableList<AstSemanticSymbol>) {
        when (decl) {
            is CppDecl.NamespaceDecl -> {
                val qname = qualify(container, decl.name)
                if (decl.name != null && qname != null) {
                    symbols.add(AstSemanticSymbol(decl.name, qname, "namespace", decl.range, decl.selectionRange, containerQualifiedName = container))
                }
                decl.declarations.forEach { extractDecl(it, qname ?: container, symbols) }
            }
            is CppDecl.ClassDecl -> {
                val qname = qualify(container, decl.name)
                if (decl.name != null && qname != null) {
                    symbols.add(
                        AstSemanticSymbol(
                            name = decl.name,
                            qualifiedName = qname,
                            kind = if (decl.isStruct) "struct" else "class",
                            range = decl.range,
                            selectionRange = decl.selectionRange,
                            containerQualifiedName = container,
                            superTypes = decl.bases.map { formatType(it.type) }
                        )
                    )
                }
                decl.members.forEach { extractDecl(it, qname ?: container, symbols) }
            }
            is CppDecl.FunctionDecl -> {
                val qname = qualify(container, decl.name) ?: decl.name
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = if (container != null) "method" else "function",
                        range = decl.range,
                        selectionRange = decl.selectionRange,
                        containerQualifiedName = container,
                        returnType = decl.returnType?.let { formatType(it) },
                        parameterNames = decl.params.mapNotNull { it.name },
                        parameterTypes = decl.params.map { formatType(it.type) },
                        isStatic = decl.isStatic,
                        visibility = decl.access
                    )
                )
            }
            is CppDecl.VarDecl -> {
                val qname = qualify(container, decl.name) ?: decl.name
                symbols.add(
                    AstSemanticSymbol(
                        name = decl.name,
                        qualifiedName = qname,
                        kind = if (container != null) "field" else "variable",
                        range = decl.range,
                        selectionRange = decl.selectionRange,
                        containerQualifiedName = container,
                        typeText = formatType(decl.type),
                        isStatic = decl.isStatic,
                        visibility = decl.access
                    )
                )
            }
            is CppDecl.EnumDecl -> decl.name?.let {
                val qname = qualify(container, it) ?: it
                symbols.add(AstSemanticSymbol(it, qname, "enum", decl.range, decl.selectionRange, containerQualifiedName = container))
            }
            is CppDecl.TemplateDecl -> extractDecl(decl.declaration, container, symbols)
            is CppDecl.ExternLinkageDecl -> decl.declarations.forEach { extractDecl(it, container, symbols) }
            is CppDecl.UsingDecl, is CppDecl.StaticAssertDecl -> Unit
        }
    }

    private fun qualify(container: String?, name: String?): String? = when {
        name == null -> null
        container == null -> name
        else -> "$container::$name"
    }

    private fun formatType(type: CppTypeRef): String = when (type) {
        is CppTypeRef.Primitive -> type.name
        is CppTypeRef.Pointer -> "${formatType(type.target)}*"
        is CppTypeRef.LValueRef -> "${formatType(type.target)}&"
        is CppTypeRef.RValueRef -> "${formatType(type.target)}&&"
        is CppTypeRef.Array -> "${formatType(type.element)}[]"
        is CppTypeRef.ScopedName -> (if (type.isGlobal) "::" else "") + type.parts.joinToString("::")
        is CppTypeRef.TemplateInstance -> "${formatType(type.base)}<${type.typeArgs.joinToString(", ") { formatType(it) }}>"
        is CppTypeRef.Auto -> "auto"
        is CppTypeRef.Decltype -> "decltype(...)"
        is CppTypeRef.Qualified -> "${type.qualifiers.joinToString(" ")} ${formatType(type.base)}"
    }
}
