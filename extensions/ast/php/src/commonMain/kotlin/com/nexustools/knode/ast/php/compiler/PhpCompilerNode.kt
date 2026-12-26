package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.model.AstNode

/**
 * Base contract for all compiler-grade PHP 7.4-8.5 AST nodes.
 * Uses packed [com.nexustools.knode.ast.source.TextRange] offsets; resolve full
 * line/column spans lazily via [PhpProgram.spanOf].
 */
interface PhpCompilerNode : AstNode
