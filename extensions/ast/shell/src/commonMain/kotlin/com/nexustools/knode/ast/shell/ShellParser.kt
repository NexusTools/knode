package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

internal class ShellParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val dialect: ShellDialect,
    private val options: AstParseOptions
) {
    private val tokenCount: Int = tokens.size
    private val rawKinds: IntArray = tokens.rawKinds()
    private val rawFlags: IntArray = tokens.rawFlags()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val bracketPairs = ArrayList<AstBracketPair>((tokenCount ushr 4).coerceAtLeast(8))
    private val foldingRanges = ArrayList<AstFoldingRange>((tokenCount ushr 5).coerceAtLeast(8))
    private val imports = ArrayList<AstImportRef>()
    private val exports = ArrayList<AstExportRef>()
    private val comments = ArrayList<ShellAstNode.CommentNode>()
    private val cst: SyntaxTreeBuilder? =
        if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder((tokenCount * 2).coerceAtLeast(32)) else null

    private var pos: Int = 0
    private var abortParsing: Boolean = false

    fun parse(): AstParseResult {
        cst?.startNode(CST_PROGRAM, 0)
        val statements = parseStatementList(stopKeywords = emptySet())

        val allNodes = ArrayList<ShellAstNode>(statements.size + comments.size)
        allNodes.addAll(statements)
        if (options.collectComments && comments.isNotEmpty()) {
            allNodes.addAll(comments)
        }

        cst?.finishNode(doc.length)
        val tree = cst?.build()
        val program = AstProgram(doc, ShellAstLanguagePlugin.id, allNodes)
        val structural = buildStructuralInfo(statements)
        return AstParseResult(
            languageId = ShellAstLanguagePlugin.id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = diagnostics,
            structuralInfo = structural
        )
    }

    private fun parseStatementList(
        stopKeywords: Set<String>,
        stopTokenKind: Int = -1
    ): List<ShellAstNode> {
        val list = ArrayList<ShellAstNode>()
        while (pos < tokens.size && !abortParsing) {
            skipSeparatorsAndComments(stopTokenKind)
            if (pos >= tokens.size || abortParsing) break
            val k = currentKind()
            if (stopTokenKind >= 0 && k == stopTokenKind) break
            if (k == ShellTokenKind.CONTROL_KEYWORD || k == ShellTokenKind.KEYWORD) {
                val kw = sliceLower(pos)
                if (kw in stopKeywords) break
            }
            if (k == ShellTokenKind.RBRACE || k == ShellTokenKind.RPAREN ||
                k == ShellTokenKind.DOUBLE_RBRACKET || k == ShellTokenKind.RBRACKET
            ) {
                if (stopTokenKind == -1 && stopKeywords.isEmpty()) {
                    val r = tokens.rangeAt(pos)
                    emitError(r, "SHELL_UNMATCHED_CLOSER", "Unexpected '${tokens.sliceAt(pos, doc)}'")
                    cst?.addLeaf(k, r.start, r.end)
                    pos++
                    continue
                }
                break
            }

            val stmt = parsePipelineOrStatement()
            if (stmt != null) {
                list.add(stmt)
            }
        }
        return list
    }

    private fun parsePipelineOrStatement(): ShellAstNode? {
        val first = parseSingleStatement() ?: return null
        val nodes = ArrayList<ShellAstNode>(1)
        val ops = ArrayList<String>(0)
        nodes.add(first)

        while (pos < tokens.size && !abortParsing) {
            skipCommentsOnly()
            val k = currentKind()
            if (k == ShellTokenKind.PIPE || k == ShellTokenKind.AND_IF || k == ShellTokenKind.OR_IF) {
                val r = tokens.rangeAt(pos)
                val op = tokens.sliceAt(pos, doc)
                ops.add(op)
                cst?.addLeaf(k, r.start, r.end)
                pos++
                skipNewlinesAndComments()
                val next = parseSingleStatement()
                if (next != null) {
                    nodes.add(next)
                } else {
                    emitError(r, "SHELL_EXPECTED_COMMAND", "Expected command after '$op'")
                }
            } else {
                break
            }
        }

        if (ops.isEmpty()) return first
        return ShellAstNode.PipelineNode(
            commands = nodes,
            operators = ops,
            range = TextRange.of(nodes.first().range.start, nodes.last().range.end)
        )
    }

    private fun parseSingleStatement(): ShellAstNode? {
        skipCommentsOnly()
        if (pos >= tokens.size) return null
        val k = currentKind()

        // Heredoc body attachment
        if (k == ShellTokenKind.HEREDOC_BODY || k == ShellTokenKind.HEREDOC_END) {
            return parseHeredocBodyOnly()
        }

        // Function with `function` / `filter` keyword
        if (k == ShellTokenKind.KEYWORD) {
            val kw = sliceLower(pos)
            if (kw == "function" || (dialect.isPowerShell && kw == "filter")) {
                return parseKeywordFunction()
            }
        }

        // Control flow blocks
        if (k == ShellTokenKind.CONTROL_KEYWORD) {
            val kw = sliceLower(pos)
            when (kw) {
                "if" -> return if (dialect.isPowerShell) parsePsIf() else parsePosixIf()
                "case" -> return parsePosixCase()
                "for", "while", "until", "select" -> {
                    return if (dialect.isPowerShell) parsePsBraceControl(kw) else parsePosixLoop(kw)
                }
                "foreach", "switch", "try" -> if (dialect.isPowerShell) return parsePsBraceControl(kw)
            }
        }

        // POSIX function definition: `name() { ... }`
        if (isPosixFunctionStart()) {
            return parsePosixShorthandFunction()
        }

        // Subshell `(...)` or Brace group `{ ... }`
        if (k == ShellTokenKind.LPAREN) {
            return parseSubshell(isCommandSubstitution = false)
        }
        if (k == ShellTokenKind.LBRACE) {
            return parseBraceGroup()
        }
        if (k == ShellTokenKind.CMD_SUBST_START) {
            return parseSubshell(isCommandSubstitution = true)
        }

        // Standalone variable assignment (`FOO=bar` or PowerShell `$foo = bar`)
        if (k == ShellTokenKind.ASSIGNMENT_WORD) {
            return parsePosixAssignment(isExport = false, isReadonly = false)
        }
        if (dialect.isPowerShell && k == ShellTokenKind.VARIABLE &&
            pos + 1 < tokens.size && tokens.kindAt(pos + 1) == ShellTokenKind.WORD &&
            tokens.sliceAt(pos + 1, doc) == "="
        ) {
            return parsePowerShellAssignment()
        }

        return parseSimpleCommand()
    }

    private fun parseKeywordFunction(): ShellAstNode.FunctionNode {
        val kwRange = tokens.rangeAt(pos)
        cst?.startNode(CST_FUNCTION, kwRange.start)
        cst?.addLeaf(ShellTokenKind.KEYWORD, kwRange.start, kwRange.end)
        pos++
        skipCommentsOnly()

        var name = "<anonymous>"
        var nameRange = kwRange
        if (pos < tokens.size && (currentKind() == ShellTokenKind.WORD || currentKind() == ShellTokenKind.KEYWORD)) {
            nameRange = tokens.rangeAt(pos)
            name = intern(tokens.sliceAt(pos, doc))
            cst?.addLeaf(currentKind(), nameRange.start, nameRange.end)
            pos++
        } else {
            emitError(kwRange, "SHELL_EXPECTED_FN_NAME", "Expected function name after 'function'")
        }

        val params = ArrayList<String>()
        if (pos < tokens.size && currentKind() == ShellTokenKind.LPAREN) {
            val lp = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.LPAREN, lp.start, lp.end)
            pos++
            var rp: TextRange? = null
            while (pos < tokens.size && currentKind() != ShellTokenKind.RPAREN &&
                currentKind() != ShellTokenKind.LBRACE && currentKind() != ShellTokenKind.NEWLINE
            ) {
                val pr = tokens.rangeAt(pos)
                val pk = currentKind()
                if (pk == ShellTokenKind.VARIABLE || pk == ShellTokenKind.WORD) {
                    val paramText = tokens.sliceAt(pos, doc).trim().trimEnd(',')
                    if (paramText.isNotEmpty()) {
                        params.add(paramText)
                    }
                }
                cst?.addLeaf(pk, pr.start, pr.end)
                pos++
            }
            if (pos < tokens.size && currentKind() == ShellTokenKind.RPAREN) {
                rp = tokens.rangeAt(pos)
                cst?.addLeaf(ShellTokenKind.RPAREN, rp.start, rp.end)
                pos++
                bracketPairs.add(AstBracketPair(lp, rp, '(', ')'))
            }
        }

        skipNewlinesAndComments()
        val body = if (pos < tokens.size && currentKind() == ShellTokenKind.LBRACE) {
            val bg = parseBraceGroup()
            bg.body
        } else {
            emptyList()
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else nameRange.end
        val fullRange = TextRange.of(kwRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.FUNCTION, "function $name() {...}")
        return ShellAstNode.FunctionNode(name, nameRange, params, body, fullRange)
    }

    private fun parsePosixShorthandFunction(): ShellAstNode.FunctionNode {
        val nameRange = tokens.rangeAt(pos)
        val name = intern(tokens.sliceAt(pos, doc))
        cst?.startNode(CST_FUNCTION, nameRange.start)
        cst?.addLeaf(ShellTokenKind.WORD, nameRange.start, nameRange.end)
        pos++

        val lp = tokens.rangeAt(pos)
        cst?.addLeaf(ShellTokenKind.LPAREN, lp.start, lp.end)
        pos++
        val rp = tokens.rangeAt(pos)
        cst?.addLeaf(ShellTokenKind.RPAREN, rp.start, rp.end)
        pos++
        bracketPairs.add(AstBracketPair(lp, rp, '(', ')'))

        skipNewlinesAndComments()
        val body = if (pos < tokens.size && currentKind() == ShellTokenKind.LBRACE) {
            parseBraceGroup().body
        } else {
            val stmt = parseSingleStatement()
            if (stmt != null) listOf(stmt) else emptyList()
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else rp.end
        val fullRange = TextRange.of(nameRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.FUNCTION, "$name() {...}")
        return ShellAstNode.FunctionNode(name, nameRange, emptyList(), body, fullRange)
    }

    private fun parseBraceGroup(): ShellAstNode.SubshellNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_BLOCK, openRange.start)
        cst?.addLeaf(ShellTokenKind.LBRACE, openRange.start, openRange.end)
        pos++

        val body = parseStatementList(stopKeywords = emptySet(), stopTokenKind = ShellTokenKind.RBRACE)
        var closeRange: TextRange? = null
        if (pos < tokens.size && currentKind() == ShellTokenKind.RBRACE) {
            closeRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.RBRACE, closeRange.start, closeRange.end)
            pos++
            bracketPairs.add(AstBracketPair(openRange, closeRange, '{', '}'))
        } else {
            emitError(openRange, "SHELL_UNCLOSED_BRACE", "Unclosed '{' compound group")
        }
        val endOff = closeRange?.end ?: if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "{ ... }")
        return ShellAstNode.SubshellNode(isCommandSubstitution = false, body = body, range = fullRange)
    }

    private fun parseSubshell(isCommandSubstitution: Boolean): ShellAstNode.SubshellNode {
        val openRange = tokens.rangeAt(pos)
        val openKind = currentKind()
        cst?.startNode(CST_SUBSHELL, openRange.start)
        cst?.addLeaf(openKind, openRange.start, openRange.end)
        pos++

        val body = parseStatementList(stopKeywords = emptySet(), stopTokenKind = ShellTokenKind.RPAREN)
        var closeRange: TextRange? = null
        if (pos < tokens.size && currentKind() == ShellTokenKind.RPAREN) {
            closeRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.RPAREN, closeRange.start, closeRange.end)
            pos++
            val openParenRange = if (isCommandSubstitution) {
                TextRange.of(openRange.start + 1, openRange.end)
            } else {
                openRange
            }
            bracketPairs.add(AstBracketPair(openParenRange, closeRange, '(', ')'))
        } else {
            emitError(
                openRange,
                if (isCommandSubstitution) "SHELL_UNCLOSED_CMD_SUBST" else "SHELL_UNCLOSED_SUBSHELL",
                "Unclosed '(' in subshell"
            )
        }
        val endOff = closeRange?.end ?: if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "( ... )")
        return ShellAstNode.SubshellNode(isCommandSubstitution, body, fullRange)
    }

    private fun parsePosixIf(): ShellAstNode.ControlFlowNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_CONTROL, openRange.start)
        cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, openRange.start, openRange.end)
        pos++

        val body = ArrayList<ShellAstNode>()
        body.addAll(parseStatementList(stopKeywords = setOf("then", "elif", "else", "fi")))
        while (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD) {
            val kw = sliceLower(pos)
            if (kw == "then" || kw == "elif" || kw == "else") {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, r.start, r.end)
                pos++
                body.addAll(parseStatementList(stopKeywords = setOf("then", "elif", "else", "fi")))
            } else {
                break
            }
        }
        var endOff = if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        if (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "fi") {
            val fiRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, fiRange.start, fiRange.end)
            endOff = fiRange.end
            pos++
        } else {
            emitError(openRange, "SHELL_UNCLOSED_IF", "Expected 'fi' to close 'if' statement")
        }
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "if ... fi")
        return ShellAstNode.ControlFlowNode("if", body, fullRange)
    }

    private fun parsePosixCase(): ShellAstNode.ControlFlowNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_CONTROL, openRange.start)
        cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, openRange.start, openRange.end)
        pos++

        // Consume case subject expression up to 'in'
        while (pos < tokens.size && !abortParsing) {
            skipCommentsOnly()
            val k = currentKind()
            if (k == ShellTokenKind.KEYWORD && sliceLower(pos) == "in") {
                val inRange = tokens.rangeAt(pos)
                cst?.addLeaf(k, inRange.start, inRange.end)
                pos++
                break
            }
            if (k == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "esac") {
                break
            }
            val r = tokens.rangeAt(pos)
            cst?.addLeaf(k, r.start, r.end)
            pos++
        }

        val body = ArrayList<ShellAstNode>()
        while (pos < tokens.size && !abortParsing) {
            skipSeparatorsAndComments()
            if (pos >= tokens.size) break
            val k = currentKind()
            if (k == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "esac") {
                break
            }
            if (k == ShellTokenKind.RBRACE || k == ShellTokenKind.RPAREN) {
                break
            }
            // Optional leading '(' on case pattern
            var openParenRange: TextRange? = null
            if (k == ShellTokenKind.LPAREN) {
                openParenRange = tokens.rangeAt(pos)
                cst?.addLeaf(ShellTokenKind.LPAREN, openParenRange.start, openParenRange.end)
                pos++
            }
            // Consume pattern tokens up to ')'
            while (pos < tokens.size && !abortParsing) {
                val pk = currentKind()
                if (pk == ShellTokenKind.RPAREN) {
                    val rp = tokens.rangeAt(pos)
                    cst?.addLeaf(ShellTokenKind.RPAREN, rp.start, rp.end)
                    if (openParenRange != null) {
                        bracketPairs.add(AstBracketPair(openParenRange, rp, '(', ')'))
                    }
                    pos++
                    break
                }
                if (pk == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "esac") {
                    break
                }
                val pr = tokens.rangeAt(pos)
                cst?.addLeaf(pk, pr.start, pr.end)
                pos++
            }
            // Parse arm body up to ';;' / ';&' / ';;&' or 'esac'
            body.addAll(parseStatementList(stopKeywords = setOf("esac"), stopTokenKind = ShellTokenKind.DOUBLE_SEMI))
            if (pos < tokens.size && currentKind() == ShellTokenKind.DOUBLE_SEMI) {
                val ds = tokens.rangeAt(pos)
                cst?.addLeaf(ShellTokenKind.DOUBLE_SEMI, ds.start, ds.end)
                pos++
            }
        }

        var endOff = if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        if (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "esac") {
            val esacRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, esacRange.start, esacRange.end)
            endOff = esacRange.end
            pos++
        } else {
            emitError(openRange, "SHELL_UNCLOSED_CASE", "Expected 'esac' to close 'case' statement")
        }
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "case ... esac")
        return ShellAstNode.ControlFlowNode("case", body, fullRange)
    }

    private fun parsePosixLoop(kw: String): ShellAstNode.ControlFlowNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_CONTROL, openRange.start)
        cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, openRange.start, openRange.end)
        pos++

        val body = ArrayList<ShellAstNode>()
        body.addAll(parseStatementList(stopKeywords = setOf("do", "done")))
        if (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "do") {
            val doRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, doRange.start, doRange.end)
            pos++
            body.addAll(parseStatementList(stopKeywords = setOf("done")))
        }
        var endOff = if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        if (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD && sliceLower(pos) == "done") {
            val doneRange = tokens.rangeAt(pos)
            cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, doneRange.start, doneRange.end)
            endOff = doneRange.end
            pos++
        } else {
            emitError(openRange, "SHELL_UNCLOSED_LOOP", "Expected 'done' to close '$kw' loop")
        }
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "$kw ... done")
        return ShellAstNode.ControlFlowNode(kw, body, fullRange)
    }

    private fun parsePsIf(): ShellAstNode.ControlFlowNode = parsePsBraceControl("if")

    private fun parsePsBraceControl(kw: String): ShellAstNode.ControlFlowNode {
        val openRange = tokens.rangeAt(pos)
        cst?.startNode(CST_CONTROL, openRange.start)
        cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, openRange.start, openRange.end)
        pos++

        val body = ArrayList<ShellAstNode>()
        while (pos < tokens.size && !abortParsing) {
            skipCommentsOnly()
            val k = currentKind()
            if (k == ShellTokenKind.LPAREN) {
                body.add(parseSubshell(isCommandSubstitution = false))
            } else if (k == ShellTokenKind.LBRACE) {
                body.addAll(parseBraceGroup().body)
                skipNewlinesAndComments()
                val nextKw = if (pos < tokens.size && currentKind() == ShellTokenKind.CONTROL_KEYWORD) sliceLower(pos) else ""
                if (nextKw == "elseif" || nextKw == "else" || nextKw == "catch" || nextKw == "finally") {
                    val kr = tokens.rangeAt(pos)
                    cst?.addLeaf(ShellTokenKind.CONTROL_KEYWORD, kr.start, kr.end)
                    pos++
                    continue
                }
                break
            } else if (k == ShellTokenKind.NEWLINE || k == ShellTokenKind.SEMI) {
                break
            } else {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            }
        }
        val endOff = if (pos > 0) tokens.endAt(pos - 1) else openRange.end
        val fullRange = TextRange.of(openRange.start, endOff)
        cst?.finishNode(endOff)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "$kw {...}")
        return ShellAstNode.ControlFlowNode(kw, body, fullRange)
    }

    private fun parsePosixAssignment(isExport: Boolean, isReadonly: Boolean): ShellAstNode.AssignmentNode {
        val assignRange = tokens.rangeAt(pos)
        val rawAssign = tokens.sliceAt(pos, doc)
        val name = tokens.decodedTextAt(pos) ?: rawAssign.removeSuffix("=")
        val nameRange = TextRange.of(assignRange.start, assignRange.end - 1)
        cst?.startNode(CST_ASSIGNMENT, assignRange.start)
        cst?.addLeaf(ShellTokenKind.ASSIGNMENT_WORD, assignRange.start, assignRange.end)
        pos++

        val valStart = if (pos < tokens.size) tokens.startAt(pos) else assignRange.end
        var valEnd = assignRange.end
        while (pos < tokens.size && !isCommandTerminator(currentKind())) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            checkUnterminatedFlag(pos, r)
            if (k == ShellTokenKind.LPAREN) {
                val arr = parseSubshell(isCommandSubstitution = false)
                valEnd = arr.range.end
                break
            }
            if (k == ShellTokenKind.CMD_SUBST_START) {
                val sub = parseSubshell(isCommandSubstitution = true)
                valEnd = sub.range.end
                continue
            }
            cst?.addLeaf(k, r.start, r.end)
            valEnd = r.end
            pos++
        }
        val valRaw = if (valEnd > valStart) doc.text.substring(valStart, valEnd) else ""
        val fullRange = TextRange.of(assignRange.start, valEnd)
        cst?.finishNode(valEnd)
        if (isExport) {
            exports.add(AstExportRef(name, nameRange))
        }
        return ShellAstNode.AssignmentNode(name, nameRange, valRaw, isExport, isReadonly, fullRange)
    }

    private fun parsePowerShellAssignment(): ShellAstNode.AssignmentNode {
        val varRange = tokens.rangeAt(pos)
        val varName = tokens.sliceAt(pos, doc)
        cst?.startNode(CST_ASSIGNMENT, varRange.start)
        cst?.addLeaf(ShellTokenKind.VARIABLE, varRange.start, varRange.end)
        pos++
        val eqRange = tokens.rangeAt(pos)
        cst?.addLeaf(ShellTokenKind.WORD, eqRange.start, eqRange.end)
        pos++

        val valStart = if (pos < tokens.size) tokens.startAt(pos) else eqRange.end
        var valEnd = eqRange.end
        while (pos < tokens.size && !isCommandTerminator(currentKind())) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            checkUnterminatedFlag(pos, r)
            cst?.addLeaf(k, r.start, r.end)
            valEnd = r.end
            pos++
        }
        val valRaw = if (valEnd > valStart) doc.text.substring(valStart, valEnd) else ""
        val fullRange = TextRange.of(varRange.start, valEnd)
        cst?.finishNode(valEnd)
        return ShellAstNode.AssignmentNode(varName, varRange, valRaw, isExport = false, isReadonly = false, range = fullRange)
    }

    private fun parseSimpleCommand(): ShellAstNode? {
        val startIdx = pos
        val startOffset = tokens.startAt(startIdx)
        val cmdName = tokens.sliceAt(startIdx, doc)
        val cmdLower = if (dialect.isPowerShell) cmdName.lowercase() else cmdName

        if ((cmdLower == "export" || cmdLower == "readonly" || cmdLower == "local" || cmdLower == "declare") &&
            pos + 1 < tokens.size && tokens.kindAt(pos + 1) == ShellTokenKind.ASSIGNMENT_WORD
        ) {
            cst?.addLeaf(currentKind(), tokens.startAt(pos), tokens.endAt(pos))
            pos++
            return parsePosixAssignment(isExport = cmdLower == "export", isReadonly = cmdLower == "readonly")
        }

        cst?.startNode(CST_COMMAND, startOffset)
        val cmdKind = currentKind()
        val cmdRange = tokens.rangeAt(pos)
        checkUnterminatedFlag(pos, cmdRange)
        cst?.addLeaf(cmdKind, cmdRange.start, cmdRange.end)
        pos++

        val expectedCloseBracket = when (cmdKind) {
            ShellTokenKind.LBRACKET -> ShellTokenKind.RBRACKET
            ShellTokenKind.DOUBLE_LBRACKET -> ShellTokenKind.DOUBLE_RBRACKET
            else -> -1
        }
        var closedTestBracket = expectedCloseBracket < 0

        val args = ArrayList<String>()
        val argRanges = ArrayList<TextRange>()
        val redirections = ArrayList<ShellAstNode.RedirectionNode>()
        val vars = ArrayList<ShellAstNode.VariableNode>()
        var endOffset = cmdRange.end

        while (pos < tokens.size && !abortParsing) {
            val k = currentKind()
            if (expectedCloseBracket >= 0 && k == expectedCloseBracket) {
                val cr = tokens.rangeAt(pos)
                cst?.addLeaf(k, cr.start, cr.end)
                bracketPairs.add(AstBracketPair(cmdRange, cr, '[', ']'))
                endOffset = cr.end
                pos++
                closedTestBracket = true
                break
            }
            if (expectedCloseBracket >= 0) {
                if (k == ShellTokenKind.NEWLINE || k == ShellTokenKind.SEMI) {
                    break
                }
            } else if (isCommandTerminator(k) || k == ShellTokenKind.RBRACE || k == ShellTokenKind.RPAREN ||
                k == ShellTokenKind.DOUBLE_RBRACKET || k == ShellTokenKind.RBRACKET
            ) {
                break
            }
            val r = tokens.rangeAt(pos)
            checkUnterminatedFlag(pos, r)

            when (k) {
                ShellTokenKind.REDIRECT -> {
                    val op = tokens.sliceAt(pos, doc)
                    cst?.addLeaf(k, r.start, r.end)
                    pos++
                    var target = ""
                    var redirEnd = r.end
                    if (pos < tokens.size && !isCommandTerminator(currentKind()) && currentKind() != ShellTokenKind.REDIRECT) {
                        val tr = tokens.rangeAt(pos)
                        target = tokens.sliceAt(pos, doc)
                        cst?.addLeaf(currentKind(), tr.start, tr.end)
                        redirEnd = tr.end
                        pos++
                    }
                    redirections.add(ShellAstNode.RedirectionNode(op, target, TextRange.of(r.start, redirEnd)))
                    endOffset = redirEnd
                }
                ShellTokenKind.HEREDOC_OP -> {
                    val rawOp = tokens.sliceAt(pos, doc)
                    val delim = rawOp.removePrefix("<<").removePrefix("-").trim().trim('\'', '"')
                    val flags = rawFlags[pos]
                    cst?.addLeaf(k, r.start, r.end)
                    redirections.add(ShellAstNode.RedirectionNode("<<", delim, r))
                    endOffset = r.end
                    pos++
                    if (flags != -1 && delim.isEmpty()) {
                        emitError(r, "SHELL_EMPTY_HEREDOC", "Expected heredoc delimiter after '<<'")
                    }
                }
                ShellTokenKind.VARIABLE, ShellTokenKind.PARAM_EXPANSION -> {
                    val raw = tokens.sliceAt(pos, doc)
                    val isBraced = k == ShellTokenKind.PARAM_EXPANSION
                    val varNode = ShellAstNode.VariableNode(raw, isBraced, null, r)
                    vars.add(varNode)
                    args.add(raw)
                    argRanges.add(r)
                    cst?.addLeaf(k, r.start, r.end)
                    endOffset = r.end
                    pos++
                }
                ShellTokenKind.CMD_SUBST_START -> {
                    val sub = parseSubshell(isCommandSubstitution = true)
                    args.add(doc.slice(sub.range))
                    argRanges.add(sub.range)
                    endOffset = sub.range.end
                }
                ShellTokenKind.LBRACKET, ShellTokenKind.DOUBLE_LBRACKET -> {
                    val isDouble = k == ShellTokenKind.DOUBLE_LBRACKET
                    val closeKind = if (isDouble) ShellTokenKind.DOUBLE_RBRACKET else ShellTokenKind.RBRACKET
                    cst?.addLeaf(k, r.start, r.end)
                    pos++
                    while (pos < tokens.size && currentKind() != closeKind && currentKind() != ShellTokenKind.NEWLINE) {
                        val ir = tokens.rangeAt(pos)
                        cst?.addLeaf(currentKind(), ir.start, ir.end)
                        endOffset = ir.end
                        pos++
                    }
                    if (pos < tokens.size && currentKind() == closeKind) {
                        val cr = tokens.rangeAt(pos)
                        cst?.addLeaf(closeKind, cr.start, cr.end)
                        bracketPairs.add(AstBracketPair(r, cr, '[', ']'))
                        endOffset = cr.end
                        pos++
                    }
                }
                else -> {
                    args.add(tokens.sliceAt(pos, doc))
                    argRanges.add(r)
                    cst?.addLeaf(k, r.start, r.end)
                    endOffset = r.end
                    pos++
                }
            }
        }

        if (!closedTestBracket) {
            emitError(cmdRange, "SHELL_UNCLOSED_BRACKET", "Unclosed '[' test expression")
        }

        if ((cmdLower == "source" || cmdLower == "." || (dialect.isPowerShell && cmdLower == "import-module")) &&
            args.isNotEmpty()
        ) {
            imports.add(AstImportRef(args[0].trim('"', '\''), argRanges[0]))
        } else if (cmdLower == "export" || (dialect.isPowerShell && cmdLower == "export-modulemember")) {
            for (idx in args.indices) {
                val cleanName = args[idx].substringBefore('=').trim('"', '\'')
                if (cleanName.isNotEmpty() && !cleanName.startsWith("-")) {
                    exports.add(AstExportRef(cleanName, argRanges[idx]))
                }
            }
        }

        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        return ShellAstNode.CommandNode(cmdName, args, redirections, vars, fullRange)
    }

    private fun parseHeredocBodyOnly(): ShellAstNode.HeredocNode {
        val startOffset = tokens.startAt(pos)
        cst?.startNode(CST_HEREDOC, startOffset)
        val bodyStart = startOffset
        var bodyEnd = startOffset
        val sb = StringBuilder()
        var endOffset = startOffset
        var closed = false

        while (pos < tokens.size) {
            val k = currentKind()
            val r = tokens.rangeAt(pos)
            if (k == ShellTokenKind.HEREDOC_BODY) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(tokens.sliceAt(pos, doc))
                bodyEnd = r.end
                endOffset = r.end
                cst?.addLeaf(k, r.start, r.end)
                pos++
                if (pos < tokens.size && currentKind() == ShellTokenKind.NEWLINE) {
                    val nr = tokens.rangeAt(pos)
                    cst?.addLeaf(ShellTokenKind.NEWLINE, nr.start, nr.end)
                    pos++
                }
            } else if (k == ShellTokenKind.HEREDOC_END) {
                endOffset = r.end
                cst?.addLeaf(k, r.start, r.end)
                pos++
                closed = true
                break
            } else {
                break
            }
        }

        if (!closed) {
            emitError(TextRange.of(startOffset, endOffset), "SHELL_UNTERMINATED_HEREDOC", "Unterminated heredoc body")
        }
        val fullRange = TextRange.of(startOffset, endOffset)
        cst?.finishNode(endOffset)
        addFoldingIfMultiline(fullRange, AstFoldingKind.BLOCK, "<<EOF")
        return ShellAstNode.HeredocNode(
            delimiter = "",
            quoted = false,
            stripTabs = false,
            content = sb.toString(),
            bodyRange = TextRange.of(bodyStart, bodyEnd),
            range = fullRange
        )
    }

    private fun checkUnterminatedFlag(idx: Int, r: TextRange) {
        if ((tokens.flagsAt(idx) and ShellTokenKind.FLAG_UNTERMINATED) != 0) {
            val k = tokens.kindAt(idx)
            val code = when (k) {
                ShellTokenKind.COMMENT -> "SHELL_UNTERMINATED_COMMENT"
                ShellTokenKind.PARAM_EXPANSION -> "SHELL_UNTERMINATED_EXPANSION"
                else -> "SHELL_UNTERMINATED_STRING"
            }
            emitError(r, code, "Unterminated shell construct")
        }
    }

    private fun isPosixFunctionStart(): Boolean {
        if (dialect.isPowerShell) return false
        if (pos + 2 >= tokens.size) return false
        return (tokens.kindAt(pos) == ShellTokenKind.WORD || tokens.kindAt(pos) == ShellTokenKind.KEYWORD) &&
            tokens.kindAt(pos + 1) == ShellTokenKind.LPAREN &&
            tokens.kindAt(pos + 2) == ShellTokenKind.RPAREN
    }

    private fun isCommandTerminator(kind: Int): Boolean =
        kind == ShellTokenKind.NEWLINE ||
            kind == ShellTokenKind.SEMI ||
            kind == ShellTokenKind.DOUBLE_SEMI ||
            kind == ShellTokenKind.AMP ||
            kind == ShellTokenKind.PIPE ||
            kind == ShellTokenKind.AND_IF ||
            kind == ShellTokenKind.OR_IF

    private fun skipCommentsOnly() {
        while (pos < tokens.size && currentKind() == ShellTokenKind.COMMENT) {
            val r = tokens.rangeAt(pos)
            checkUnterminatedFlag(pos, r)
            val isBlock = (tokens.flagsAt(pos) and ShellTokenKind.FLAG_BLOCK_COMMENT) != 0
            if (isBlock) addFoldingIfMultiline(r, AstFoldingKind.COMMENT, "<# ... #>")
            comments.add(ShellAstNode.CommentNode(tokens.sliceAt(pos, doc), isBlock, r))
            cst?.addLeaf(ShellTokenKind.COMMENT, r.start, r.end)
            pos++
        }
    }

    private fun skipNewlinesAndComments() {
        while (pos < tokens.size) {
            val k = currentKind()
            if (k == ShellTokenKind.NEWLINE) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else if (k == ShellTokenKind.COMMENT) {
                skipCommentsOnly()
            } else {
                break
            }
        }
    }

    private fun skipSeparatorsAndComments(stopTokenKind: Int = -1) {
        while (pos < tokens.size) {
            val k = currentKind()
            if (stopTokenKind >= 0 && k == stopTokenKind) break
            if (k == ShellTokenKind.NEWLINE || k == ShellTokenKind.SEMI ||
                k == ShellTokenKind.DOUBLE_SEMI || k == ShellTokenKind.AMP
            ) {
                val r = tokens.rangeAt(pos)
                cst?.addLeaf(k, r.start, r.end)
                pos++
            } else if (k == ShellTokenKind.COMMENT) {
                skipCommentsOnly()
            } else {
                break
            }
        }
    }

    private fun sliceLower(idx: Int): String =
        tokens.sliceAt(idx, doc).lowercase()

    private fun intern(s: String): String =
        options.symbolInterner?.intern(s) ?: s

    private fun currentKind(): Int =
        if (pos < tokenCount) rawKinds[pos] else ShellTokenKind.EOF

    private fun emitError(range: TextRange, code: String, message: String) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message))
        }
        if (!options.errorRecovery) {
            abortParsing = true
        }
    }

    private fun addFoldingIfMultiline(range: TextRange, kind: AstFoldingKind, placeholder: String) {
        val startLine = doc.positionAt(range.start).line
        val endLine = doc.positionAt(range.end).line
        if (endLine > startLine) {
            foldingRanges.add(AstFoldingRange(range, startLine, endLine, kind, placeholder))
        }
    }

    private fun buildStructuralInfo(statements: List<ShellAstNode>): AstStructuralInfo {
        val symbols = ArrayList<AstOutlineSymbol>()
        for (stmt in statements) {
            collectSymbols(stmt, symbols)
        }
        return AstStructuralInfo(
            foldingRanges = foldingRanges,
            bracketPairs = bracketPairs,
            outlineSymbols = symbols,
            imports = imports,
            exports = exports
        )
    }

    private fun collectSymbols(node: ShellAstNode, out: MutableList<AstOutlineSymbol>) {
        when (node) {
            is ShellAstNode.FunctionNode -> {
                val children = ArrayList<AstOutlineSymbol>()
                for (child in node.body) {
                    collectSymbols(child, children)
                }
                val sig = if (node.parameters.isEmpty()) "()" else "(${node.parameters.joinToString(", ")})"
                out.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = sig,
                        kind = AstOutlineSymbolKind.FUNCTION,
                        range = node.range,
                        selectionRange = node.nameRange,
                        children = children
                    )
                )
            }
            is ShellAstNode.AssignmentNode -> {
                out.add(
                    AstOutlineSymbol(
                        name = node.name,
                        detail = if (node.isExport) "export" else if (node.isReadonly) "readonly" else null,
                        kind = if (node.isReadonly) AstOutlineSymbolKind.CONSTANT else AstOutlineSymbolKind.VARIABLE,
                        range = node.range,
                        selectionRange = node.nameRange
                    )
                )
            }
            is ShellAstNode.ControlFlowNode -> {
                for (child in node.body) collectSymbols(child, out)
            }
            is ShellAstNode.SubshellNode -> {
                for (child in node.body) collectSymbols(child, out)
            }
            else -> Unit
        }
    }

    private companion object {
        const val CST_PROGRAM: Int = 100
        const val CST_FUNCTION: Int = 101
        const val CST_BLOCK: Int = 102
        const val CST_SUBSHELL: Int = 103
        const val CST_CONTROL: Int = 104
        const val CST_ASSIGNMENT: Int = 105
        const val CST_COMMAND: Int = 106
        const val CST_HEREDOC: Int = 107
    }
}
