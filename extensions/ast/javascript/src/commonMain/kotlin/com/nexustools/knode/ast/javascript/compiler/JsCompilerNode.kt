package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.model.AstNode

/**
 * Base sealed interface for all compiler-grade ES2024+ / TypeScript / JSX AST nodes.
 * Each node carries a packed [com.nexustools.knode.ast.source.TextRange] with zero `Any`-boxed segments.
 */
sealed interface JsCompilerNode : AstNode
