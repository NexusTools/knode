package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.compiler.JsBindingPattern
import com.nexustools.knode.ast.javascript.compiler.JsClassMember
import com.nexustools.knode.ast.javascript.compiler.JsCompilerNode
import com.nexustools.knode.ast.javascript.compiler.JsExpr
import com.nexustools.knode.ast.javascript.compiler.JsObjectProperty
import com.nexustools.knode.ast.javascript.compiler.JsParam
import com.nexustools.knode.ast.javascript.compiler.JsProgram
import com.nexustools.knode.ast.javascript.compiler.JsStmt
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticReference
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Compiler-AST semantic extractor for TypeScript documents using [TypeScriptAstLanguagePlugin.parseCompilerAst].
 */
object TypeScriptSemanticExtractor : AstSemanticExtractor {
    override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot {
        val program = TypeScriptAstLanguagePlugin.parseCompilerAst(doc, options)
        return extractFromProgram(program)
    }

    fun extractFromProgram(program: JsProgram): AstSemanticSnapshot {
        val symbols = mutableListOf<AstSemanticSymbol>()
        val references = mutableListOf<AstSemanticReference>()
        val collector = Collector(symbols, references)
        collector.visitStatements(program.statements, container = null)
        return AstSemanticSnapshot(symbols = symbols, references = references)
    }

    private class Collector(
        private val symbols: MutableList<AstSemanticSymbol>,
        private val references: MutableList<AstSemanticReference>
    ) {
        fun visitStatements(stmts: List<JsStmt>, container: String?) {
            for (stmt in stmts) {
                visitStatement(stmt, container)
            }
        }

        private fun qualify(name: String, container: String?): String =
            if (container.isNullOrEmpty()) name else "$container.$name"

        private fun visitStatement(stmt: JsStmt, container: String?) {
            when (stmt) {
                is JsStmt.ClassDecl -> {
                    val qname = qualify(stmt.name, container)
                    val superTypes = buildList {
                        when (val sup = stmt.superClass) {
                            is JsExpr.Identifier -> add(sup.name)
                            is JsExpr.MemberExpr -> add(flattenMemberName(sup))
                            else -> Unit
                        }
                        addAll(stmt.implementsList)
                    }
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "class",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container,
                            superTypes = superTypes,
                            isAbstract = stmt.isAbstract
                        )
                    )
                    for (member in stmt.members) {
                        visitClassMember(member, qname)
                    }
                }
                is JsStmt.InterfaceDecl -> {
                    val qname = qualify(stmt.name, container)
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "interface",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container,
                            superTypes = stmt.extendsList
                        )
                    )
                }
                is JsStmt.TypeAliasDecl -> {
                    val qname = qualify(stmt.name, container)
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "type_alias",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container,
                            typeText = stmt.typeAnnotation.raw
                        )
                    )
                }
                is JsStmt.EnumDecl -> {
                    val qname = qualify(stmt.name, container)
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "enum",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container
                        )
                    )
                    for (member in stmt.members) {
                        symbols.add(
                            AstSemanticSymbol(
                                name = member.name,
                                qualifiedName = qualify(member.name, qname),
                                kind = "enum_member",
                                range = member.range,
                                selectionRange = member.range,
                                containerQualifiedName = qname
                            )
                        )
                        member.initializer?.let { visitExpr(it, isWrite = false) }
                    }
                }
                is JsStmt.NamespaceDecl -> {
                    val qname = qualify(stmt.name, container)
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "namespace",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container
                        )
                    )
                    stmt.body?.let { visitStatements(it.statements, qname) }
                }
                is JsStmt.FunctionDecl -> {
                    val qname = qualify(stmt.name, container)
                    val paramNames = stmt.params.map { paramName(it.pattern) }
                    val paramTypes = stmt.params.map { it.typeAnnotation?.raw }
                    symbols.add(
                        AstSemanticSymbol(
                            name = stmt.name,
                            qualifiedName = qname,
                            kind = "function",
                            range = stmt.range,
                            selectionRange = stmt.range,
                            containerQualifiedName = container,
                            returnType = stmt.returnType?.raw,
                            parameterNames = paramNames,
                            parameterTypes = paramTypes,
                            isAsync = stmt.isAsync
                        )
                    )
                    visitParams(stmt.params, qname)
                    stmt.body?.let { visitStatements(it.statements, qname) }
                }
                is JsStmt.VariableDecl -> {
                    val isMutable = stmt.declKind == "var" || stmt.declKind == "let"
                    for (decl in stmt.declarations) {
                        val name = paramName(decl.id)
                        if (name.isNotEmpty()) {
                            symbols.add(
                                AstSemanticSymbol(
                                    name = name,
                                    qualifiedName = qualify(name, container),
                                    kind = "variable",
                                    range = decl.range,
                                    selectionRange = decl.id.range,
                                    containerQualifiedName = container,
                                    typeText = decl.typeAnnotation?.raw,
                                    isMutable = isMutable
                                )
                            )
                        }
                        decl.init?.let { visitExpr(it, isWrite = false) }
                    }
                }
                is JsStmt.ExportDecl -> stmt.declaration?.let { visitStatement(it, container) }
                is JsStmt.DeclareStmt -> visitStatement(stmt.declaration, container)
                is JsStmt.BlockStmt -> visitStatements(stmt.statements, container)
                is JsStmt.ExpressionStmt -> visitExpr(stmt.expression, isWrite = false)
                is JsStmt.ReturnStmt -> stmt.argument?.let { visitExpr(it, isWrite = false) }
                is JsStmt.ThrowStmt -> visitExpr(stmt.argument, isWrite = false)
                is JsStmt.IfStmt -> {
                    visitExpr(stmt.test, isWrite = false)
                    visitStatement(stmt.consequent, container)
                    stmt.alternate?.let { visitStatement(it, container) }
                }
                is JsStmt.WhileStmt -> {
                    visitExpr(stmt.test, isWrite = false)
                    visitStatement(stmt.body, container)
                }
                is JsStmt.DoWhileStmt -> {
                    visitStatement(stmt.body, container)
                    visitExpr(stmt.test, isWrite = false)
                }
                is JsStmt.ForStmt -> {
                    when (val init = stmt.init) {
                        is JsStmt -> visitStatement(init, container)
                        is JsExpr -> visitExpr(init, isWrite = false)
                        else -> Unit
                    }
                    stmt.test?.let { visitExpr(it, isWrite = false) }
                    stmt.update?.let { visitExpr(it, isWrite = false) }
                    visitStatement(stmt.body, container)
                }
                is JsStmt.ForInStmt -> {
                    when (val left = stmt.left) {
                        is JsStmt -> visitStatement(left, container)
                        is JsExpr -> visitExpr(left, isWrite = true)
                        else -> Unit
                    }
                    visitExpr(stmt.right, isWrite = false)
                    visitStatement(stmt.body, container)
                }
                is JsStmt.ForOfStmt -> {
                    when (val left = stmt.left) {
                        is JsStmt -> visitStatement(left, container)
                        is JsExpr -> visitExpr(left, isWrite = true)
                        else -> Unit
                    }
                    visitExpr(stmt.right, isWrite = false)
                    visitStatement(stmt.body, container)
                }
                is JsStmt.TryStmt -> {
                    visitStatements(stmt.block.statements, container)
                    stmt.handler?.let { visitStatements(it.body.statements, container) }
                    stmt.finalizer?.let { visitStatements(it.statements, container) }
                }
                is JsStmt.SwitchStmt -> {
                    visitExpr(stmt.discriminant, isWrite = false)
                    for (c in stmt.cases) {
                        c.test?.let { visitExpr(it, isWrite = false) }
                        visitStatements(c.consequent, container)
                    }
                }
                is JsStmt.LabeledStmt -> visitStatement(stmt.body, container)
                is JsStmt.WithStmt -> {
                    visitExpr(stmt.obj, isWrite = false)
                    visitStatement(stmt.body, container)
                }
                is JsStmt.EmptyStmt,
                is JsStmt.BreakStmt,
                is JsStmt.ContinueStmt,
                is JsStmt.DebuggerStmt,
                is JsStmt.ImportDecl -> Unit
            }
        }

        private fun visitClassMember(member: JsClassMember, classQName: String) {
            when (member) {
                is JsClassMember.Method -> {
                    val qname = qualify(member.key, classQName)
                    symbols.add(
                        AstSemanticSymbol(
                            name = member.key,
                            qualifiedName = qname,
                            kind = if (member.methodKind == "constructor") "constructor" else "method",
                            range = member.range,
                            selectionRange = member.range,
                            containerQualifiedName = classQName,
                            returnType = member.returnType?.raw,
                            parameterNames = member.params.map { paramName(it.pattern) },
                            parameterTypes = member.params.map { it.typeAnnotation?.raw },
                            isStatic = member.isStatic,
                            isAbstract = member.isAbstract,
                            isAsync = member.isAsync,
                            visibility = member.accessibility ?: "public"
                        )
                    )
                    visitParams(member.params, qname)
                    member.body?.let { visitStatements(it.statements, qname) }
                }
                is JsClassMember.Field -> {
                    symbols.add(
                        AstSemanticSymbol(
                            name = member.key,
                            qualifiedName = qualify(member.key, classQName),
                            kind = "field",
                            range = member.range,
                            selectionRange = member.range,
                            containerQualifiedName = classQName,
                            typeText = member.typeAnnotation?.raw,
                            isMutable = !member.isReadonly,
                            isStatic = member.isStatic,
                            isAbstract = member.isAbstract,
                            visibility = member.accessibility ?: if (member.isPrivate) "private" else "public"
                        )
                    )
                    member.initializer?.let { visitExpr(it, isWrite = false) }
                }
                is JsClassMember.StaticBlock -> visitStatements(member.body, classQName)
            }
        }

        private fun visitParams(params: List<JsParam>, ownerQName: String) {
            for (param in params) {
                val name = paramName(param.pattern)
                if (name.isNotEmpty()) {
                    symbols.add(
                        AstSemanticSymbol(
                            name = name,
                            qualifiedName = qualify(name, ownerQName),
                            kind = "parameter",
                            range = param.range,
                            selectionRange = param.pattern.range,
                            containerQualifiedName = ownerQName,
                            typeText = param.typeAnnotation?.raw
                        )
                    )
                }
                param.defaultValue?.let { visitExpr(it, isWrite = false) }
            }
        }

        private fun paramName(pattern: JsBindingPattern): String = when (pattern) {
            is JsBindingPattern.Identifier -> pattern.name
            is JsBindingPattern.AssignmentPattern -> paramName(pattern.left)
            is JsBindingPattern.RestElement -> paramName(pattern.argument)
            else -> ""
        }

        private fun visitExpr(expr: JsExpr, isWrite: Boolean) {
            when (expr) {
                is JsExpr.Identifier -> {
                    references.add(
                        AstSemanticReference(
                            name = expr.name,
                            kind = "identifier",
                            range = expr.range,
                            isWrite = isWrite
                        )
                    )
                }
                is JsExpr.MemberExpr -> {
                    val qualifier = flattenQualifier(expr.obj)
                    val propName = when (val p = expr.property) {
                        is JsExpr.Identifier -> p.name
                        is JsExpr.PrivateIdentifier -> p.name
                        else -> null
                    }
                    if (propName != null && !expr.computed) {
                        references.add(
                            AstSemanticReference(
                                name = propName,
                                qualifier = qualifier,
                                kind = "member",
                                range = expr.property.range,
                                isWrite = isWrite
                            )
                        )
                    } else if (expr.computed) {
                        visitExpr(expr.property, isWrite = false)
                    }
                    visitExpr(expr.obj, isWrite = false)
                }
                is JsExpr.CallExpr -> {
                    when (val callee = expr.callee) {
                        is JsExpr.Identifier -> {
                            references.add(
                                AstSemanticReference(
                                    name = callee.name,
                                    kind = "call",
                                    range = callee.range,
                                    argumentCount = expr.arguments.size
                                )
                            )
                        }
                        is JsExpr.MemberExpr -> {
                            val propName = (callee.property as? JsExpr.Identifier)?.name
                            if (propName != null && !callee.computed) {
                                references.add(
                                    AstSemanticReference(
                                        name = propName,
                                        qualifier = flattenQualifier(callee.obj),
                                        kind = "member_call",
                                        range = callee.property.range,
                                        argumentCount = expr.arguments.size
                                    )
                                )
                            }
                            visitExpr(callee.obj, isWrite = false)
                        }
                        else -> visitExpr(callee, isWrite = false)
                    }
                    for (arg in expr.arguments) visitExpr(arg, isWrite = false)
                }
                is JsExpr.NewExpr -> {
                    visitExpr(expr.callee, isWrite = false)
                    for (arg in expr.arguments) visitExpr(arg, isWrite = false)
                }
                is JsExpr.AssignmentExpr -> {
                    visitExpr(expr.left, isWrite = true)
                    visitExpr(expr.right, isWrite = false)
                }
                is JsExpr.BinaryExpr -> {
                    visitExpr(expr.left, isWrite = false)
                    visitExpr(expr.right, isWrite = false)
                }
                is JsExpr.LogicalExpr -> {
                    visitExpr(expr.left, isWrite = false)
                    visitExpr(expr.right, isWrite = false)
                }
                is JsExpr.UnaryExpr -> visitExpr(expr.argument, isWrite = false)
                is JsExpr.UpdateExpr -> visitExpr(expr.argument, isWrite = true)
                is JsExpr.ConditionalExpr -> {
                    visitExpr(expr.test, isWrite = false)
                    visitExpr(expr.consequent, isWrite = false)
                    visitExpr(expr.alternate, isWrite = false)
                }
                is JsExpr.SequenceExpr -> for (e in expr.expressions) visitExpr(e, isWrite = false)
                is JsExpr.ArrayExpr -> for (e in expr.elements) if (e != null) visitExpr(e, isWrite = false)
                is JsExpr.ObjectExpr -> for (p in expr.properties) when (p) {
                    is JsObjectProperty.Property -> visitExpr(p.value, isWrite = false)
                    is JsObjectProperty.Spread -> visitExpr(p.argument, isWrite = false)
                }
                is JsExpr.SpreadExpr -> visitExpr(expr.argument, isWrite = false)
                is JsExpr.AwaitExpr -> visitExpr(expr.argument, isWrite = false)
                is JsExpr.YieldExpr -> expr.argument?.let { visitExpr(it, isWrite = false) }
                is JsExpr.TemplateLiteral -> for (e in expr.expressions) visitExpr(e, isWrite = false)
                is JsExpr.TaggedTemplate -> {
                    visitExpr(expr.tag, isWrite = false)
                    for (e in expr.quasi.expressions) visitExpr(e, isWrite = false)
                }
                is JsExpr.ArrowFunctionExpr -> visitNode(expr.body)
                is JsExpr.FunctionExpr -> visitStatements(expr.body.statements, expr.name)
                is JsExpr.ClassExpr -> for (m in expr.members) visitClassMember(m, expr.name ?: "<class>")
                is JsExpr.AsExpr -> visitExpr(expr.expression, isWrite = isWrite)
                is JsExpr.SatisfiesExpr -> visitExpr(expr.expression, isWrite = isWrite)
                is JsExpr.NonNullExpr -> visitExpr(expr.expression, isWrite = isWrite)
                is JsExpr.TypeAssertionExpr -> visitExpr(expr.expression, isWrite = isWrite)
                else -> Unit
            }
        }

        private fun visitNode(node: JsCompilerNode) {
            when (node) {
                is JsStmt -> visitStatement(node, container = null)
                is JsExpr -> visitExpr(node, isWrite = false)
                else -> Unit
            }
        }

        private fun flattenQualifier(expr: JsExpr): String? = when (expr) {
            is JsExpr.Identifier -> expr.name
            is JsExpr.ThisExpr -> "this"
            is JsExpr.SuperExpr -> "super"
            is JsExpr.MemberExpr -> flattenMemberName(expr)
            else -> null
        }

        private fun flattenMemberName(expr: JsExpr.MemberExpr): String {
            val left = flattenQualifier(expr.obj) ?: ""
            val right = (expr.property as? JsExpr.Identifier)?.name ?: ""
            return if (left.isEmpty()) right else if (right.isEmpty()) left else "$left.$right"
        }
    }
}
