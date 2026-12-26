package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.lex.PrattPrecedence
import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTree
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder

/**
 * Recursive-descent + Pratt parser for ANSI SQL, PostgreSQL, MySQL, and SQLite.
 */
internal class SqlParser(
    private val doc: SourceDocument,
    private val tokens: TokenBuffer,
    private val options: AstParseOptions
) {
    private val text = doc.text
    private val interner = options.symbolInterner ?: SymbolInterner()
    private val diagnostics = ArrayList<AstDiagnostic>()
    private val comments = ArrayList<SqlAstNode.CommentNode>()
    private val cst = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) SyntaxTreeBuilder() else null

    private val tokenKinds = tokens.rawKinds()
    private val tokenStarts = tokens.rawStarts()
    private val tokenEnds = tokens.rawEnds()
    private var tokenIdx: Int = 0
    private val tokenCount: Int = tokens.size
    private var lastNonCommentIdx: Int = -1
    private var haltOnError: Boolean = false
    private var ops: Int = 0

    init {
        skipComments()
    }

    fun parseScript(): ParsedSqlOutput {
        cst?.startNode(SqlSyntaxKind.SCRIPT, 0)
        val children = ArrayList<SqlAstNode>((tokenCount ushr 4).coerceAtLeast(16))

        while (!isEof() && !haltOnError) {
            checkBudget()
            if (peekKind() == SqlTokenKind.SEMI) {
                advanceToken()
                continue
            }
            children.add(parseTopLevelStmt())
            while (peekKind() == SqlTokenKind.SEMI) advanceToken()
        }

        if (options.collectComments && comments.isNotEmpty()) {
            children.addAll(comments)
        }

        val syntaxTree = if (cst != null) {
            cst.finishNode(doc.length)
            cst.build()
        } else {
            null
        }
        val program = AstProgram(doc, SqlAstLanguagePlugin.id, children, TextRange.of(0, doc.length))
        return ParsedSqlOutput(program, syntaxTree, diagnostics)
    }

    private fun parseTopLevelStmt(): SqlAstNode {
        return when (peekKind()) {
            SqlTokenKind.KW_CREATE -> parseCreateStmt()
            SqlTokenKind.KW_ALTER -> parseAlterStmt()
            SqlTokenKind.KW_DROP -> parseDropStmt()
            SqlTokenKind.KW_WITH -> parseWithOrSelectStmt()
            SqlTokenKind.KW_SELECT -> parseSelectStmt(emptyList(), isRecursive = false)
            SqlTokenKind.KW_INSERT -> parseInsertStmt()
            SqlTokenKind.KW_UPDATE -> parseUpdateStmt()
            SqlTokenKind.KW_DELETE -> parseDeleteStmt()
            SqlTokenKind.KW_MERGE -> parseMergeStmt()
            SqlTokenKind.LPAREN -> {
                advanceToken()
                val q = parseWithOrSelectStmt()
                expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
                q
            }
            SqlTokenKind.KW_BEGIN, SqlTokenKind.KW_TRUNCATE, SqlTokenKind.KW_SET -> {
                val start = currentStart()
                val kw = sliceCurrent().uppercase()
                advanceToken()
                consumeUntilSemiOrNextStmt()
                SqlAstNode.GenericSqlStmt(kw, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            else -> {
                val start = currentStart()
                reportError(currentRange(), "SQL_EXPECTED_STATEMENT", "Expected SQL statement", listOf("SELECT", "CREATE", "INSERT", "UPDATE", "DELETE"))
                if (!options.errorRecovery) {
                    haltOnError = true
                    SqlAstNode.ErrorNode("Unexpected SQL token", currentRange())
                } else {
                    consumeUntilSemiOrNextStmt()
                    if (prevEnd() <= start && !isEof()) advanceToken()
                    SqlAstNode.ErrorNode("Recovered SQL syntax error", TextRange.of(start, prevEnd().coerceAtLeast(start)))
                }
            }
        }
    }

    private fun parseCreateStmt(): SqlAstNode {
        val start = currentStart()
        advanceToken() // 'CREATE'
        var orReplace = false
        if (peekKind() == SqlTokenKind.KW_OR && peekKind(1) == SqlTokenKind.KW_REPLACE) {
            orReplace = true
            advanceToken()
            advanceToken()
        }
        var isTemp = false
        if (peekKind() == SqlTokenKind.KW_TEMP || peekKind() == SqlTokenKind.KW_TEMPORARY) {
            isTemp = true
            advanceToken()
        }
        val isUnique = peekKind() == SqlTokenKind.KW_UNIQUE
        if (isUnique) advanceToken()
        val isMaterialized = peekKind() == SqlTokenKind.KW_MATERIALIZED
        if (isMaterialized) advanceToken()

        return when (peekKind()) {
            SqlTokenKind.KW_TABLE -> parseCreateTable(start, isTemp)
            SqlTokenKind.KW_VIEW -> parseCreateView(start, isMaterialized, orReplace)
            SqlTokenKind.KW_INDEX -> parseCreateIndex(start, isUnique)
            SqlTokenKind.KW_TRIGGER -> parseCreateTrigger(start)
            SqlTokenKind.KW_FUNCTION, SqlTokenKind.KW_PROCEDURE -> parseCreateFunction(start, orReplace)
            SqlTokenKind.KW_EXTENSION -> parseCreateExtension(start)
            else -> {
                val kw = sliceCurrent().uppercase()
                consumeUntilSemiOrNextStmt()
                SqlAstNode.GenericSqlStmt("CREATE $kw", TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
        }
    }

    private fun parseCreateTable(start: Int, isTemp: Boolean): SqlAstNode.CreateTableStmt {
        cst?.startNode(SqlSyntaxKind.CREATE_TABLE, start)
        advanceToken() // 'TABLE'
        val ifNotExists = consumeIfNotExists()
        val (name, nameRange) = parseQualifiedName()
        val columns = ArrayList<SqlAstNode.ColumnDef>()
        var constraintCount = 0
        var asSelect: SqlAstNode.SelectStmt? = null

        if (peekKind() == SqlTokenKind.LPAREN) {
            advanceToken()
            while (!isEof() && peekKind() != SqlTokenKind.RPAREN && !haltOnError) {
                checkBudget()
                if (isTableConstraintStart(peekKind())) {
                    constraintCount++
                    skipTableItemToCommaOrParen()
                } else if (isIdentifierToken(peekKind())) {
                    columns.add(parseColumnDef())
                } else {
                    skipTableItemToCommaOrParen()
                }
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
            expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' closing CREATE TABLE columns", ")")
        }
        if (peekKind() == SqlTokenKind.KW_AS) {
            advanceToken()
            val q = parseWithOrSelectStmt()
            if (q is SqlAstNode.SelectStmt) asSelect = q
        } else {
            consumeUntilSemiOrNextStmt()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.CreateTableStmt(name, nameRange, ifNotExists, isTemp, columns, constraintCount, asSelect, TextRange.of(start, end))
    }

    private fun parseColumnDef(): SqlAstNode.ColumnDef {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.COLUMN_DEF, start)
        val (colName, colRange) = parseIdentifierToken()
        val typeStart = currentStart()
        var depth = 0
        var isPk = false
        var isNotNull = false
        var hasDefault = false
        var typeEnd = typeStart

        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (depth == 0 && (k == SqlTokenKind.COMMA || k == SqlTokenKind.RPAREN || k == SqlTokenKind.SEMI)) break
            if (k == SqlTokenKind.LPAREN) depth++
            else if (k == SqlTokenKind.RPAREN) {
                if (depth == 0) break
                depth--
            }
            if (depth == 0) {
                when (k) {
                    SqlTokenKind.KW_PRIMARY -> { isPk = true; break }
                    SqlTokenKind.KW_NOT -> if (peekKind(1) == SqlTokenKind.KW_NULL) { isNotNull = true; break }
                    SqlTokenKind.KW_NULL, SqlTokenKind.KW_DEFAULT, SqlTokenKind.KW_CHECK,
                    SqlTokenKind.KW_REFERENCES, SqlTokenKind.KW_CONSTRAINT, SqlTokenKind.KW_UNIQUE -> break
                }
            }
            typeEnd = currentEnd()
            advanceToken()
        }
        val dataType = if (typeEnd > typeStart) text.substring(typeStart, typeEnd).trim() else ""

        // Consume trailing column constraints
        var cDepth = 0
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (cDepth == 0 && (k == SqlTokenKind.COMMA || k == SqlTokenKind.RPAREN || k == SqlTokenKind.SEMI)) break
            if (k == SqlTokenKind.LPAREN) cDepth++
            else if (k == SqlTokenKind.RPAREN) {
                if (cDepth == 0) break
                cDepth--
            }
            if (k == SqlTokenKind.KW_PRIMARY) isPk = true
            if (k == SqlTokenKind.KW_NOT && peekKind(1) == SqlTokenKind.KW_NULL) isNotNull = true
            if (k == SqlTokenKind.KW_DEFAULT) hasDefault = true
            advanceToken()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.ColumnDef(colName, colRange, dataType, isPk, isNotNull, hasDefault, TextRange.of(start, end))
    }

    private fun parseCreateView(start: Int, isMaterialized: Boolean, orReplace: Boolean): SqlAstNode.CreateViewStmt {
        cst?.startNode(SqlSyntaxKind.CREATE_VIEW, start)
        advanceToken() // 'VIEW'
        consumeIfNotExists()
        val (name, nameRange) = parseQualifiedName()
        if (peekKind() == SqlTokenKind.LPAREN) skipBalancedParens()
        if (peekKind() == SqlTokenKind.KW_AS) advanceToken()
        val query = if (peekKind() == SqlTokenKind.KW_SELECT || peekKind() == SqlTokenKind.KW_WITH) {
            parseWithOrSelectStmt()
        } else {
            consumeUntilSemiOrNextStmt()
            null
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.CreateViewStmt(name, nameRange, isMaterialized, orReplace, query, TextRange.of(start, end))
    }

    private fun parseCreateIndex(start: Int, isUnique: Boolean): SqlAstNode.CreateIndexStmt {
        cst?.startNode(SqlSyntaxKind.CREATE_INDEX, start)
        advanceToken() // 'INDEX'
        consumeIfNotExists()
        val (name, nameRange) = parseQualifiedName()
        var tableName = ""
        val cols = ArrayList<String>()
        if (peekKind() == SqlTokenKind.KW_ON) {
            advanceToken()
            tableName = parseQualifiedName().first
        }
        if (peekKind() == SqlTokenKind.LPAREN) {
            advanceToken()
            while (!isEof() && peekKind() != SqlTokenKind.RPAREN && !haltOnError) {
                val cStart = currentStart()
                var depth = 0
                while (!isEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == SqlTokenKind.COMMA || k == SqlTokenKind.RPAREN)) break
                    if (k == SqlTokenKind.LPAREN) depth++ else if (k == SqlTokenKind.RPAREN) depth--
                    advanceToken()
                }
                val cEnd = prevEnd().coerceAtLeast(cStart)
                if (cEnd > cStart) cols.add(text.substring(cStart, cEnd).trim())
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
            expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' in index columns", ")")
        }
        consumeUntilSemiOrNextStmt()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.CreateIndexStmt(name, nameRange, isUnique, tableName, cols, TextRange.of(start, end))
    }

    private fun parseCreateTrigger(start: Int): SqlAstNode.CreateTriggerStmt {
        cst?.startNode(SqlSyntaxKind.CREATE_TRIGGER, start)
        advanceToken() // 'TRIGGER'
        consumeIfNotExists()
        val (name, nameRange) = parseQualifiedName()
        var timing = "BEFORE"
        if (peekKind() == SqlTokenKind.KW_BEFORE || peekKind() == SqlTokenKind.KW_AFTER) {
            timing = sliceCurrent().uppercase()
            advanceToken()
        } else if (peekKind() == SqlTokenKind.KW_INSTEAD && peekKind(1) == SqlTokenKind.KW_OF) {
            timing = "INSTEAD OF"
            advanceToken(); advanceToken()
        }
        var event = ""
        if (peekKind() == SqlTokenKind.KW_INSERT || peekKind() == SqlTokenKind.KW_UPDATE || peekKind() == SqlTokenKind.KW_DELETE) {
            event = sliceCurrent().uppercase()
            advanceToken()
        }
        var tableName = ""
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && peekKind() != SqlTokenKind.KW_ON && peekKind() != SqlTokenKind.KW_BEGIN) {
            advanceToken()
        }
        if (peekKind() == SqlTokenKind.KW_ON) {
            advanceToken()
            tableName = parseQualifiedName().first
        }
        consumeUntilSemiOrNextStmt()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.CreateTriggerStmt(name, nameRange, timing, event, tableName, TextRange.of(start, end))
    }

    private fun parseCreateFunction(start: Int, orReplace: Boolean): SqlAstNode.CreateFunctionStmt {
        cst?.startNode(SqlSyntaxKind.CREATE_FUNCTION, start)
        advanceToken() // 'FUNCTION' or 'PROCEDURE'
        val (name, nameRange) = parseQualifiedName()
        val params = ArrayList<String>()
        if (peekKind() == SqlTokenKind.LPAREN) {
            advanceToken()
            while (!isEof() && peekKind() != SqlTokenKind.RPAREN && !haltOnError) {
                val pStart = currentStart()
                var depth = 0
                while (!isEof()) {
                    val k = peekKind()
                    if (depth == 0 && (k == SqlTokenKind.COMMA || k == SqlTokenKind.RPAREN)) break
                    if (k == SqlTokenKind.LPAREN) depth++ else if (k == SqlTokenKind.RPAREN) depth--
                    advanceToken()
                }
                val pEnd = prevEnd().coerceAtLeast(pStart)
                if (pEnd > pStart) params.add(text.substring(pStart, pEnd).trim())
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
            expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' in function signature", ")")
        }
        var returnType: String? = null
        var language: String? = null
        var body: String? = null
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && !isTopLevelStmtStart(peekKind())) {
            when (peekKind()) {
                SqlTokenKind.KW_RETURNS -> {
                    advanceToken()
                    val rtStart = currentStart()
                    while (!isEof() && peekKind() != SqlTokenKind.KW_LANGUAGE && peekKind() != SqlTokenKind.KW_AS && peekKind() != SqlTokenKind.SEMI) {
                        advanceToken()
                    }
                    returnType = text.substring(rtStart, prevEnd().coerceAtLeast(rtStart)).trim()
                }
                SqlTokenKind.KW_LANGUAGE -> {
                    advanceToken()
                    if (!isEof()) {
                        language = sliceCurrent()
                        advanceToken()
                    }
                }
                SqlTokenKind.KW_AS -> {
                    advanceToken()
                    if (peekKind() == SqlTokenKind.DOLLAR_STRING || peekKind() == SqlTokenKind.STRING_LITERAL) {
                        body = sliceCurrent()
                        advanceToken()
                    }
                }
                else -> advanceToken()
            }
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.CreateFunctionStmt(name, nameRange, orReplace, params, returnType, language, body, TextRange.of(start, end))
    }

    private fun parseCreateExtension(start: Int): SqlAstNode.CreateExtensionStmt {
        advanceToken() // 'EXTENSION'
        consumeIfNotExists()
        val (name, nameRange) = parseQualifiedName()
        consumeUntilSemiOrNextStmt()
        return SqlAstNode.CreateExtensionStmt(name, nameRange, TextRange.of(start, prevEnd().coerceAtLeast(start)))
    }

    private fun parseAlterStmt(): SqlAstNode.AlterStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.ALTER_STMT, start)
        advanceToken() // 'ALTER'
        val objKind = if (!isEof()) { val s = sliceCurrent().uppercase(); advanceToken(); s } else ""
        val (name, nameRange) = parseQualifiedName()
        consumeUntilSemiOrNextStmt()
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.AlterStmt(objKind, name, nameRange, TextRange.of(start, end))
    }

    private fun parseDropStmt(): SqlAstNode.DropStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.DROP_STMT, start)
        advanceToken() // 'DROP'
        val objKind = if (!isEof()) { val s = sliceCurrent().uppercase(); advanceToken(); s } else ""
        var ifExists = false
        if (peekKind() == SqlTokenKind.KW_IF && peekKind(1) == SqlTokenKind.KW_EXISTS) {
            ifExists = true
            advanceToken(); advanceToken()
        }
        val (name, nameRange) = parseQualifiedName()
        var isCascade = false
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && !isTopLevelStmtStart(peekKind())) {
            if (peekKind() == SqlTokenKind.KW_CASCADE) isCascade = true
            advanceToken()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.DropStmt(objKind, name, nameRange, ifExists, isCascade, TextRange.of(start, end))
    }

    private fun parseWithOrSelectStmt(): SqlAstNode {
        val start = currentStart()
        val ctes = ArrayList<SqlAstNode.CteDef>()
        var isRecursive = false
        if (peekKind() == SqlTokenKind.KW_WITH) {
            cst?.startNode(SqlSyntaxKind.WITH_CLAUSE, start)
            advanceToken() // 'WITH'
            if (peekKind() == SqlTokenKind.KW_RECURSIVE) {
                isRecursive = true
                advanceToken()
            }
            while (!isEof() && !haltOnError) {
                checkBudget()
                val cteStart = currentStart()
                cst?.startNode(SqlSyntaxKind.CTE_DEF, cteStart)
                val (cteName, cteRange) = parseIdentifierToken()
                val cols = ArrayList<String>()
                if (peekKind() == SqlTokenKind.LPAREN) {
                    advanceToken()
                    while (!isEof() && peekKind() != SqlTokenKind.RPAREN) {
                        cols.add(parseIdentifierToken().first)
                        if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
                    }
                    expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
                }
                expectKind(SqlTokenKind.KW_AS, "SQL_EXPECTED_AS", "Expected 'AS' in CTE", "AS")
                expectKind(SqlTokenKind.LPAREN, "SQL_EXPECTED_LPAREN", "Expected '(' for CTE query", "(")
                val cteQuery = parseWithOrSelectStmt()
                expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' closing CTE query", ")")
                val cteEnd = prevEnd().coerceAtLeast(cteStart)
                cst?.finishNode(cteEnd)
                ctes.add(SqlAstNode.CteDef(cteName, cteRange, cols, cteQuery, TextRange.of(cteStart, cteEnd)))
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
            cst?.finishNode(prevEnd().coerceAtLeast(start))
        }

        return when (peekKind()) {
            SqlTokenKind.KW_SELECT -> parseSelectStmt(ctes, isRecursive, startOverride = start)
            SqlTokenKind.KW_INSERT -> parseInsertStmt()
            SqlTokenKind.KW_UPDATE -> parseUpdateStmt()
            SqlTokenKind.KW_DELETE -> parseDeleteStmt()
            SqlTokenKind.KW_MERGE -> parseMergeStmt()
            else -> {
                reportError(currentRange(), "SQL_EXPECTED_QUERY", "Expected SELECT or DML after WITH", listOf("SELECT"))
                SqlAstNode.SelectStmt(ctes, isRecursive, false, emptyList(), emptyList(), 0, null, emptyList(), null, emptyList(), emptyList(), null, null, null, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
        }
    }

    private fun parseSelectStmt(
        ctes: List<SqlAstNode.CteDef>,
        isRecursive: Boolean,
        startOverride: Int = currentStart()
    ): SqlAstNode.SelectStmt {
        cst?.startNode(SqlSyntaxKind.SELECT_STMT, startOverride)
        expectKind(SqlTokenKind.KW_SELECT, "SQL_EXPECTED_SELECT", "Expected SELECT", "SELECT")
        val isDistinct = peekKind() == SqlTokenKind.KW_DISTINCT
        if (isDistinct || peekKind() == SqlTokenKind.KW_ALL) advanceToken()

        val projections = ArrayList<SqlAstNode.ExprNode>()
        while (!isEof() && !isSelectClauseBoundary(peekKind()) && !haltOnError) {
            checkBudget()
            val expr = parseExpr()
            if (peekKind() == SqlTokenKind.KW_AS) {
                advanceToken()
                if (isIdentifierToken(peekKind())) advanceToken()
            } else if (isIdentifierToken(peekKind()) && !isSelectClauseBoundary(peekKind())) {
                advanceToken()
            }
            projections.add(expr)
            if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
        }

        val fromTables = ArrayList<String>()
        var joinCount = 0
        if (peekKind() == SqlTokenKind.KW_FROM) {
            advanceToken()
            while (!isEof() && !isAfterFromBoundary(peekKind()) && !haltOnError) {
                checkBudget()
                if (peekKind() == SqlTokenKind.LPAREN) {
                    skipBalancedParens()
                    fromTables.add("<subquery>")
                } else {
                    fromTables.add(parseQualifiedName().first)
                }
                if (peekKind() == SqlTokenKind.KW_AS) {
                    advanceToken()
                    if (isIdentifierToken(peekKind())) advanceToken()
                } else if (isIdentifierToken(peekKind()) && !isAfterFromBoundary(peekKind()) && !isJoinKeyword(peekKind())) {
                    advanceToken()
                }
                while (isJoinKeyword(peekKind())) {
                    joinCount++
                    consumeJoinKeywords()
                    if (peekKind() == SqlTokenKind.LPAREN) {
                        skipBalancedParens()
                        fromTables.add("<subquery>")
                    } else {
                        fromTables.add(parseQualifiedName().first)
                    }
                    if (peekKind() == SqlTokenKind.KW_AS) {
                        advanceToken()
                        if (isIdentifierToken(peekKind())) advanceToken()
                    } else if (isIdentifierToken(peekKind()) && peekKind() != SqlTokenKind.KW_ON && peekKind() != SqlTokenKind.KW_USING && !isAfterFromBoundary(peekKind()) && !isJoinKeyword(peekKind())) {
                        advanceToken()
                    }
                    if (peekKind() == SqlTokenKind.KW_ON) {
                        advanceToken()
                        parseExpr()
                    } else if (peekKind() == SqlTokenKind.KW_USING) {
                        advanceToken()
                        skipBalancedParens()
                    }
                }
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }

        val whereExpr = if (peekKind() == SqlTokenKind.KW_WHERE) {
            advanceToken()
            parseExpr()
        } else {
            null
        }

        val groupBy = ArrayList<SqlAstNode.ExprNode>()
        if (peekKind() == SqlTokenKind.KW_GROUP) {
            advanceToken()
            expectKind(SqlTokenKind.KW_BY, "SQL_EXPECTED_BY", "Expected BY after GROUP", "BY")
            while (!isEof() && !haltOnError) {
                groupBy.add(parseExpr())
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }

        val havingExpr = if (peekKind() == SqlTokenKind.KW_HAVING) {
            advanceToken()
            parseExpr()
        } else {
            null
        }

        val windows = ArrayList<SqlAstNode.WindowSpec>()
        if (peekKind() == SqlTokenKind.KW_WINDOW) {
            advanceToken()
            while (!isEof() && !haltOnError) {
                val wStart = currentStart()
                val wName = parseIdentifierToken().first
                expectKind(SqlTokenKind.KW_AS, "SQL_EXPECTED_AS", "Expected AS in WINDOW definition", "AS")
                windows.add(parseWindowSpec(wName, wStart))
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }

        val orderBy = ArrayList<SqlAstNode.ExprNode>()
        if (peekKind() == SqlTokenKind.KW_ORDER) {
            advanceToken()
            expectKind(SqlTokenKind.KW_BY, "SQL_EXPECTED_BY", "Expected BY after ORDER", "BY")
            while (!isEof() && !haltOnError) {
                orderBy.add(parseExpr())
                if (peekKind() == SqlTokenKind.KW_ASC || peekKind() == SqlTokenKind.KW_DESC) advanceToken()
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }

        val limitExpr = if (peekKind() == SqlTokenKind.KW_LIMIT) {
            advanceToken()
            parseExpr()
        } else {
            null
        }

        val offsetExpr = if (peekKind() == SqlTokenKind.KW_OFFSET) {
            advanceToken()
            parseExpr()
        } else {
            null
        }

        var setOp: String? = null
        if (peekKind() == SqlTokenKind.KW_UNION || peekKind() == SqlTokenKind.KW_INTERSECT || peekKind() == SqlTokenKind.KW_EXCEPT) {
            setOp = sliceCurrent().uppercase()
            advanceToken()
            if (peekKind() == SqlTokenKind.KW_ALL || peekKind() == SqlTokenKind.KW_DISTINCT) advanceToken()
            parseSelectStmt(emptyList(), isRecursive = false)
        }

        val end = prevEnd().coerceAtLeast(startOverride)
        cst?.finishNode(end)
        return SqlAstNode.SelectStmt(
            ctes, isRecursive, isDistinct, projections, fromTables, joinCount,
            whereExpr, groupBy, havingExpr, windows, orderBy, limitExpr, offsetExpr, setOp, TextRange.of(startOverride, end)
        )
    }

    private fun parseWindowSpec(namedWindow: String? = null, startOverride: Int = currentStart()): SqlAstNode.WindowSpec {
        cst?.startNode(SqlSyntaxKind.WINDOW_CLAUSE, startOverride)
        val partBy = ArrayList<SqlAstNode.ExprNode>()
        val orderBy = ArrayList<SqlAstNode.ExprNode>()
        var frameClause: String? = null

        if (peekKind() != SqlTokenKind.LPAREN && isIdentifierToken(peekKind())) {
            val refName = parseIdentifierToken().first
            val end = prevEnd().coerceAtLeast(startOverride)
            cst?.finishNode(end)
            return SqlAstNode.WindowSpec(refName, partBy, orderBy, null, TextRange.of(startOverride, end))
        }

        expectKind(SqlTokenKind.LPAREN, "SQL_EXPECTED_LPAREN", "Expected '(' in OVER/WINDOW spec", "(")
        if (peekKind() == SqlTokenKind.KW_PARTITION) {
            advanceToken()
            expectKind(SqlTokenKind.KW_BY, "SQL_EXPECTED_BY", "Expected BY after PARTITION", "BY")
            while (!isEof() && !haltOnError) {
                partBy.add(parseExpr())
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }
        if (peekKind() == SqlTokenKind.KW_ORDER) {
            advanceToken()
            expectKind(SqlTokenKind.KW_BY, "SQL_EXPECTED_BY", "Expected BY after ORDER", "BY")
            while (!isEof() && !haltOnError) {
                orderBy.add(parseExpr())
                if (peekKind() == SqlTokenKind.KW_ASC || peekKind() == SqlTokenKind.KW_DESC) advanceToken()
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        }
        if (peekKind() == SqlTokenKind.KW_ROWS || peekKind() == SqlTokenKind.KW_RANGE) {
            val fStart = currentStart()
            while (!isEof() && peekKind() != SqlTokenKind.RPAREN) advanceToken()
            frameClause = text.substring(fStart, prevEnd().coerceAtLeast(fStart)).trim()
        }
        expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' closing window spec", ")")
        val end = prevEnd().coerceAtLeast(startOverride)
        cst?.finishNode(end)
        return SqlAstNode.WindowSpec(namedWindow, partBy, orderBy, frameClause, TextRange.of(startOverride, end))
    }

    private fun parseInsertStmt(): SqlAstNode.InsertStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.INSERT_STMT, start)
        advanceToken() // 'INSERT'
        if (peekKind() == SqlTokenKind.KW_INTO) advanceToken()
        val (tableName, nameRange) = parseQualifiedName()
        val cols = ArrayList<String>()
        if (peekKind() == SqlTokenKind.LPAREN) {
            advanceToken()
            while (!isEof() && peekKind() != SqlTokenKind.RPAREN) {
                cols.add(parseIdentifierToken().first)
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
            expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
        }
        var rowCount = 0
        if (peekKind() == SqlTokenKind.KW_VALUES) {
            advanceToken()
            while (!isEof() && peekKind() == SqlTokenKind.LPAREN) {
                rowCount++
                skipBalancedParens()
                if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
            }
        } else if (peekKind() == SqlTokenKind.KW_SELECT || peekKind() == SqlTokenKind.KW_WITH) {
            parseWithOrSelectStmt()
        }
        var hasConflict = false
        var hasReturning = false
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && !isDdlOrMergeStart(peekKind())) {
            if (peekKind() == SqlTokenKind.KW_CONFLICT) hasConflict = true
            if (peekKind() == SqlTokenKind.KW_RETURNING) hasReturning = true
            advanceToken()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.InsertStmt(tableName, nameRange, cols, rowCount, hasConflict, hasReturning, TextRange.of(start, end))
    }

    private fun parseUpdateStmt(): SqlAstNode.UpdateStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.UPDATE_STMT, start)
        advanceToken() // 'UPDATE'
        val (tableName, nameRange) = parseQualifiedName()
        if (peekKind() == SqlTokenKind.KW_AS) { advanceToken(); if (isIdentifierToken(peekKind())) advanceToken() }
        expectKind(SqlTokenKind.KW_SET, "SQL_EXPECTED_SET", "Expected SET in UPDATE", "SET")
        var assignCount = 0
        while (!isEof() && peekKind() != SqlTokenKind.KW_WHERE && peekKind() != SqlTokenKind.KW_FROM &&
            peekKind() != SqlTokenKind.KW_RETURNING && peekKind() != SqlTokenKind.SEMI
        ) {
            assignCount++
            parseExpr()
            if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
        }
        if (peekKind() == SqlTokenKind.KW_FROM) {
            advanceToken()
            while (!isEof() && peekKind() != SqlTokenKind.KW_WHERE && peekKind() != SqlTokenKind.KW_RETURNING && peekKind() != SqlTokenKind.SEMI) {
                advanceToken()
            }
        }
        val whereExpr = if (peekKind() == SqlTokenKind.KW_WHERE) { advanceToken(); parseExpr() } else null
        var hasReturning = false
        if (peekKind() == SqlTokenKind.KW_RETURNING) {
            hasReturning = true
            consumeUntilSemiOrNextStmt()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.UpdateStmt(tableName, nameRange, assignCount, whereExpr, hasReturning, TextRange.of(start, end))
    }

    private fun parseDeleteStmt(): SqlAstNode.DeleteStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.DELETE_STMT, start)
        advanceToken() // 'DELETE'
        if (peekKind() == SqlTokenKind.KW_FROM) advanceToken()
        val (tableName, nameRange) = parseQualifiedName()
        if (peekKind() == SqlTokenKind.KW_AS) { advanceToken(); if (isIdentifierToken(peekKind())) advanceToken() }
        val whereExpr = if (peekKind() == SqlTokenKind.KW_WHERE) { advanceToken(); parseExpr() } else null
        var hasReturning = false
        if (peekKind() == SqlTokenKind.KW_RETURNING) {
            hasReturning = true
            consumeUntilSemiOrNextStmt()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.DeleteStmt(tableName, nameRange, whereExpr, hasReturning, TextRange.of(start, end))
    }

    private fun parseMergeStmt(): SqlAstNode.MergeStmt {
        val start = currentStart()
        cst?.startNode(SqlSyntaxKind.MERGE_STMT, start)
        advanceToken() // 'MERGE'
        if (peekKind() == SqlTokenKind.KW_INTO) advanceToken()
        val (targetName, nameRange) = parseQualifiedName()
        if (isIdentifierToken(peekKind()) && peekKind() != SqlTokenKind.KW_USING) advanceToken()
        var sourceName = ""
        if (peekKind() == SqlTokenKind.KW_USING) {
            advanceToken()
            sourceName = if (peekKind() == SqlTokenKind.LPAREN) {
                skipBalancedParens(); "<subquery>"
            } else {
                parseQualifiedName().first
            }
        }
        var whenCount = 0
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && !isDdlOrMergeStart(peekKind())) {
            if (peekKind() == SqlTokenKind.KW_WHEN) whenCount++
            advanceToken()
        }
        val end = prevEnd().coerceAtLeast(start)
        cst?.finishNode(end)
        return SqlAstNode.MergeStmt(targetName, nameRange, sourceName, whenCount, TextRange.of(start, end))
    }

    private fun parseExpr(minBp: Int = 0): SqlAstNode.ExprNode {
        var left = parseUnaryOrPrimary()
        while (!isEof() && !haltOnError) {
            val k = peekKind()
            if (k == SqlTokenKind.TYPECAST) {
                advanceToken()
                val t = parseIdentifierToken().first
                if (peekKind() == SqlTokenKind.LPAREN) skipBalancedParens()
                left = SqlAstNode.BinaryExpr("::", left, SqlAstNode.IdentExpr(t, currentRange()), TextRange.of(left.range.start, prevEnd().coerceAtLeast(left.range.end)))
                continue
            }
            if (k == SqlTokenKind.KW_IS) {
                val bp = 25
                if (bp < minBp) break
                advanceToken()
                val not = if (peekKind() == SqlTokenKind.KW_NOT) { advanceToken(); "IS NOT" } else "IS"
                val rhs = parseExpr(bp + 1)
                left = SqlAstNode.BinaryExpr(not, left, rhs, left.range.merge(rhs.range))
                continue
            }
            if (k == SqlTokenKind.KW_IN || k == SqlTokenKind.KW_LIKE || k == SqlTokenKind.KW_ILIKE ||
                (k == SqlTokenKind.KW_NOT && (peekKind(1) == SqlTokenKind.KW_IN || peekKind(1) == SqlTokenKind.KW_LIKE || peekKind(1) == SqlTokenKind.KW_ILIKE || peekKind(1) == SqlTokenKind.KW_BETWEEN))
            ) {
                val bp = 25
                if (bp < minBp) break
                val op = sliceCurrent().uppercase()
                advanceToken()
                if (op == "NOT") advanceToken()
                val rhs = parseExpr(bp + 1)
                left = SqlAstNode.BinaryExpr(op, left, rhs, left.range.merge(rhs.range))
                continue
            }
            if (k == SqlTokenKind.KW_BETWEEN) {
                val bp = 25
                if (bp < minBp) break
                advanceToken()
                val lo = parseExpr(30)
                if (peekKind() == SqlTokenKind.KW_AND) advanceToken()
                val hi = parseExpr(30)
                left = SqlAstNode.BinaryExpr("BETWEEN", left, SqlAstNode.BinaryExpr("AND", lo, hi, lo.range.merge(hi.range)), left.range.merge(hi.range))
                continue
            }
            val prec = infixPrecedence(k)
            if (prec == PrattPrecedence.NONE) break
            val leftBp = PrattPrecedence.left(prec)
            if (leftBp < minBp) break
            val op = sliceCurrent().uppercase()
            advanceToken()
            val right = parseExpr(PrattPrecedence.right(prec))
            left = SqlAstNode.BinaryExpr(op, left, right, left.range.merge(right.range))
        }
        return left
    }

    private fun parseUnaryOrPrimary(): SqlAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            SqlTokenKind.MINUS, SqlTokenKind.PLUS, SqlTokenKind.KW_NOT -> {
                val op = sliceCurrent().uppercase()
                advanceToken()
                val operand = parseUnaryOrPrimary()
                SqlAstNode.UnaryExpr(op, operand, TextRange.of(start, operand.range.end))
            }
            else -> parsePrimary()
        }
    }

    private fun parsePrimary(): SqlAstNode.ExprNode {
        val start = currentStart()
        return when (peekKind()) {
            SqlTokenKind.STAR -> {
                val r = currentRange()
                advanceToken()
                SqlAstNode.IdentExpr("*", r)
            }
            SqlTokenKind.NUMBER_LITERAL, SqlTokenKind.STRING_LITERAL, SqlTokenKind.DOLLAR_STRING,
            SqlTokenKind.PARAMETER, SqlTokenKind.KW_TRUE, SqlTokenKind.KW_FALSE, SqlTokenKind.KW_NULL -> {
                val raw = sliceCurrent()
                val k = peekKind()
                val r = currentRange()
                advanceToken()
                SqlAstNode.LiteralExpr(raw, k, r)
            }
            SqlTokenKind.KW_CAST -> {
                advanceToken()
                expectKind(SqlTokenKind.LPAREN, "SQL_EXPECTED_LPAREN", "Expected '(' in CAST", "(")
                val inner = parseExpr()
                if (peekKind() == SqlTokenKind.KW_AS) {
                    advanceToken()
                    parseIdentifierToken()
                    if (peekKind() == SqlTokenKind.LPAREN) skipBalancedParens()
                }
                expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')' in CAST", ")")
                SqlAstNode.CallExpr("CAST", listOf(inner), null, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            SqlTokenKind.KW_CASE -> {
                advanceToken()
                val subject = if (peekKind() != SqlTokenKind.KW_WHEN) parseExpr() else null
                var whenCount = 0
                while (!isEof() && peekKind() == SqlTokenKind.KW_WHEN) {
                    whenCount++
                    advanceToken()
                    parseExpr()
                    if (peekKind() == SqlTokenKind.KW_THEN) advanceToken()
                    parseExpr()
                }
                if (peekKind() == SqlTokenKind.KW_ELSE) {
                    advanceToken()
                    parseExpr()
                }
                expectKind(SqlTokenKind.KW_END, "SQL_EXPECTED_END", "Expected END closing CASE", "END")
                SqlAstNode.CaseExpr(subject, whenCount, TextRange.of(start, prevEnd().coerceAtLeast(start)))
            }
            SqlTokenKind.LPAREN -> {
                advanceToken()
                if (peekKind() == SqlTokenKind.KW_SELECT || peekKind() == SqlTokenKind.KW_WITH) {
                    parseWithOrSelectStmt()
                    expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
                    SqlAstNode.IdentExpr("<subquery>", TextRange.of(start, prevEnd().coerceAtLeast(start)))
                } else {
                    val expr = parseExpr()
                    while (peekKind() == SqlTokenKind.COMMA) {
                        advanceToken()
                        parseExpr()
                    }
                    expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
                    expr
                }
            }
            else -> {
                if (isIdentifierToken(peekKind())) {
                    val (name, _) = parseQualifiedName()
                    if (peekKind() == SqlTokenKind.LPAREN) {
                        advanceToken()
                        val args = ArrayList<SqlAstNode.ExprNode>()
                        if (peekKind() == SqlTokenKind.KW_DISTINCT) advanceToken()
                        while (!isEof() && peekKind() != SqlTokenKind.RPAREN && !haltOnError) {
                            checkBudget()
                            args.add(parseExpr())
                            if (peekKind() == SqlTokenKind.COMMA) advanceToken() else break
                        }
                        expectKind(SqlTokenKind.RPAREN, "SQL_EXPECTED_RPAREN", "Expected ')'", ")")
                        val over = if (peekKind() == SqlTokenKind.KW_OVER) {
                            advanceToken()
                            parseWindowSpec()
                        } else {
                            null
                        }
                        SqlAstNode.CallExpr(name, args, over, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                    } else {
                        SqlAstNode.IdentExpr(name, TextRange.of(start, prevEnd().coerceAtLeast(start)))
                    }
                } else {
                    val r = currentRange()
                    reportError(r, "SQL_EXPECTED_EXPR", "Expected SQL expression", listOf("expression"))
                    if (options.errorRecovery && !isEof() && peekKind() != SqlTokenKind.SEMI && peekKind() != SqlTokenKind.RPAREN) {
                        advanceToken()
                    }
                    SqlAstNode.LiteralExpr("<error>", SqlTokenKind.INVALID, r)
                }
            }
        }
    }

    private fun infixPrecedence(kind: Int): Int = when (kind) {
        SqlTokenKind.KW_OR -> PrattPrecedence.leftAssoc(10)
        SqlTokenKind.KW_AND -> PrattPrecedence.leftAssoc(15)
        SqlTokenKind.EQ, SqlTokenKind.NEQ, SqlTokenKind.LT, SqlTokenKind.GT,
        SqlTokenKind.LTE, SqlTokenKind.GTE -> PrattPrecedence.leftAssoc(25)
        SqlTokenKind.CONCAT, SqlTokenKind.JSON_ARROW, SqlTokenKind.JSON_TEXT, SqlTokenKind.JSON_PATH -> PrattPrecedence.leftAssoc(35)
        SqlTokenKind.PLUS, SqlTokenKind.MINUS -> PrattPrecedence.leftAssoc(40)
        SqlTokenKind.STAR, SqlTokenKind.SLASH, SqlTokenKind.PERCENT -> PrattPrecedence.leftAssoc(50)
        else -> PrattPrecedence.NONE
    }

    private fun consumeIfNotExists(): Boolean {
        if (peekKind() == SqlTokenKind.KW_IF && peekKind(1) == SqlTokenKind.KW_NOT && peekKind(2) == SqlTokenKind.KW_EXISTS) {
            advanceToken(); advanceToken(); advanceToken()
            return true
        }
        return false
    }

    private fun parseQualifiedName(): Pair<String, TextRange> {
        val start = currentStart()
        val (first, firstRange) = parseIdentifierToken()
        val sb = StringBuilder(first)
        while (peekKind() == SqlTokenKind.DOT) {
            advanceToken()
            sb.append('.')
            if (peekKind() == SqlTokenKind.STAR) {
                sb.append('*')
                advanceToken()
            } else {
                sb.append(parseIdentifierToken().first)
            }
        }
        return sb.toString() to TextRange.of(start, prevEnd().coerceAtLeast(firstRange.end))
    }

    private fun parseIdentifierToken(): Pair<String, TextRange> {
        val k = peekKind()
        if (isIdentifierToken(k)) {
            val raw = sliceCurrent()
            val cleaned = when {
                k == SqlTokenKind.QUOTED_IDENTIFIER && raw.length >= 2 -> raw.substring(1, raw.length - 1)
                else -> internCurrent()
            }
            val r = currentRange()
            advanceToken()
            return cleaned to r
        }
        val r = currentRange()
        reportError(r, "SQL_EXPECTED_IDENT", "Expected identifier", listOf("identifier"))
        return "<missing>" to r
    }

    private fun isIdentifierToken(kind: Int): Boolean =
        kind == SqlTokenKind.IDENTIFIER || kind == SqlTokenKind.QUOTED_IDENTIFIER ||
            (kind in SqlTokenKind.KW_CREATE..SqlTokenKind.KW_NEXT &&
                kind != SqlTokenKind.KW_SELECT && kind != SqlTokenKind.KW_FROM &&
                kind != SqlTokenKind.KW_WHERE && kind != SqlTokenKind.KW_GROUP &&
                kind != SqlTokenKind.KW_HAVING && kind != SqlTokenKind.KW_ORDER &&
                kind != SqlTokenKind.KW_LIMIT && kind != SqlTokenKind.KW_OFFSET &&
                kind != SqlTokenKind.KW_UNION && kind != SqlTokenKind.KW_INTERSECT &&
                kind != SqlTokenKind.KW_EXCEPT && kind != SqlTokenKind.KW_JOIN &&
                kind != SqlTokenKind.KW_INNER && kind != SqlTokenKind.KW_LEFT &&
                kind != SqlTokenKind.KW_RIGHT && kind != SqlTokenKind.KW_FULL &&
                kind != SqlTokenKind.KW_CROSS && kind != SqlTokenKind.KW_ON &&
                kind != SqlTokenKind.KW_AND && kind != SqlTokenKind.KW_OR &&
                kind != SqlTokenKind.KW_AS && kind != SqlTokenKind.KW_WINDOW &&
                kind != SqlTokenKind.KW_INTO && kind != SqlTokenKind.KW_VALUES &&
                kind != SqlTokenKind.KW_SET && kind != SqlTokenKind.KW_WHEN &&
                kind != SqlTokenKind.KW_THEN && kind != SqlTokenKind.KW_ELSE &&
                kind != SqlTokenKind.KW_END && kind != SqlTokenKind.KW_CASE &&
                kind != SqlTokenKind.KW_OVER && kind != SqlTokenKind.KW_RETURNING)

    private fun isTableConstraintStart(kind: Int): Boolean =
        kind == SqlTokenKind.KW_CONSTRAINT || kind == SqlTokenKind.KW_PRIMARY ||
            kind == SqlTokenKind.KW_FOREIGN || kind == SqlTokenKind.KW_UNIQUE ||
            kind == SqlTokenKind.KW_CHECK

    private fun isSelectClauseBoundary(kind: Int): Boolean =
        kind == SqlTokenKind.KW_FROM || kind == SqlTokenKind.KW_WHERE ||
            kind == SqlTokenKind.KW_GROUP || kind == SqlTokenKind.KW_HAVING ||
            kind == SqlTokenKind.KW_WINDOW || kind == SqlTokenKind.KW_ORDER ||
            kind == SqlTokenKind.KW_LIMIT || kind == SqlTokenKind.KW_OFFSET ||
            kind == SqlTokenKind.KW_UNION || kind == SqlTokenKind.KW_INTERSECT ||
            kind == SqlTokenKind.KW_EXCEPT || kind == SqlTokenKind.SEMI ||
            kind == SqlTokenKind.RPAREN

    private fun isAfterFromBoundary(kind: Int): Boolean =
        kind == SqlTokenKind.KW_WHERE || kind == SqlTokenKind.KW_GROUP ||
            kind == SqlTokenKind.KW_HAVING || kind == SqlTokenKind.KW_WINDOW ||
            kind == SqlTokenKind.KW_ORDER || kind == SqlTokenKind.KW_LIMIT ||
            kind == SqlTokenKind.KW_OFFSET || kind == SqlTokenKind.KW_UNION ||
            kind == SqlTokenKind.KW_INTERSECT || kind == SqlTokenKind.KW_EXCEPT ||
            kind == SqlTokenKind.SEMI || kind == SqlTokenKind.RPAREN

    private fun isJoinKeyword(kind: Int): Boolean =
        kind == SqlTokenKind.KW_JOIN || kind == SqlTokenKind.KW_INNER ||
            kind == SqlTokenKind.KW_LEFT || kind == SqlTokenKind.KW_RIGHT ||
            kind == SqlTokenKind.KW_FULL || kind == SqlTokenKind.KW_CROSS ||
            kind == SqlTokenKind.KW_NATURAL

    private fun consumeJoinKeywords() {
        while (isJoinKeyword(peekKind()) || peekKind() == SqlTokenKind.KW_OUTER) {
            val k = peekKind()
            advanceToken()
            if (k == SqlTokenKind.KW_JOIN) break
        }
    }

    private fun isDdlOrMergeStart(kind: Int): Boolean =
        kind == SqlTokenKind.KW_CREATE || kind == SqlTokenKind.KW_ALTER ||
            kind == SqlTokenKind.KW_DROP || kind == SqlTokenKind.KW_MERGE

    private fun isTopLevelStmtStart(kind: Int): Boolean =
        kind == SqlTokenKind.KW_CREATE || kind == SqlTokenKind.KW_ALTER ||
            kind == SqlTokenKind.KW_DROP || kind == SqlTokenKind.KW_SELECT ||
            kind == SqlTokenKind.KW_WITH || kind == SqlTokenKind.KW_INSERT ||
            kind == SqlTokenKind.KW_UPDATE || kind == SqlTokenKind.KW_DELETE ||
            kind == SqlTokenKind.KW_MERGE

    private fun skipTableItemToCommaOrParen() {
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (depth == 0 && (k == SqlTokenKind.COMMA || k == SqlTokenKind.RPAREN || k == SqlTokenKind.SEMI)) break
            if (k == SqlTokenKind.LPAREN) depth++ else if (k == SqlTokenKind.RPAREN) depth--
            advanceToken()
        }
    }

    private fun skipBalancedParens() {
        if (peekKind() != SqlTokenKind.LPAREN) return
        var depth = 0
        while (!isEof()) {
            val k = peekKind()
            if (k == SqlTokenKind.LPAREN) depth++
            else if (k == SqlTokenKind.RPAREN) {
                depth--
                advanceToken()
                if (depth <= 0) break
                continue
            }
            advanceToken()
        }
    }

    private fun consumeUntilSemiOrNextStmt() {
        while (!isEof() && peekKind() != SqlTokenKind.SEMI && !isTopLevelStmtStart(peekKind())) {
            advanceToken()
        }
    }

    private fun expectKind(expected: Int, code: String, message: String, label: String): Boolean {
        if (peekKind() == expected) {
            advanceToken()
            return true
        }
        reportError(currentRange(), code, message, listOf(label))
        if (!options.errorRecovery) haltOnError = true
        return false
    }

    private fun reportError(range: TextRange, code: String, message: String, expected: List<String>) {
        if (diagnostics.size < options.maxDiagnostics) {
            diagnostics.add(AstDiagnostic(range, AstDiagnosticSeverity.ERROR, code, message, expected))
        }
    }

    private fun isEof(): Boolean = tokenIdx >= tokenCount

    private fun peekKind(lookahead: Int = 0): Int {
        var idx = tokenIdx
        var rem = lookahead
        while (idx < tokenCount) {
            val k = tokenKinds[idx]
            if (k != SqlTokenKind.LINE_COMMENT && k != SqlTokenKind.BLOCK_COMMENT) {
                if (rem == 0) return k
                rem--
            }
            idx++
        }
        return SqlTokenKind.EOF
    }

    private fun advanceToken() {
        if (tokenIdx >= tokenCount) return
        val k = tokenKinds[tokenIdx]
        cst?.addLeaf(SqlSyntaxKind.TOKEN, tokenStarts[tokenIdx], tokenEnds[tokenIdx], k)
        lastNonCommentIdx = tokenIdx
        tokenIdx++
        skipComments()
    }

    private fun skipComments() {
        while (tokenIdx < tokenCount) {
            val k = tokenKinds[tokenIdx]
            if (k == SqlTokenKind.LINE_COMMENT || k == SqlTokenKind.BLOCK_COMMENT) {
                val s = tokenStarts[tokenIdx]
                val e = tokenEnds[tokenIdx]
                cst?.addLeaf(SqlSyntaxKind.COMMENT, s, e, k)
                if (options.collectComments) {
                    comments.add(SqlAstNode.CommentNode(text.substring(s, e), TextRange.of(s, e)))
                }
                tokenIdx++
            } else {
                break
            }
        }
    }

    private fun currentStart(): Int = if (tokenIdx < tokenCount) tokenStarts[tokenIdx] else doc.length
    private fun currentEnd(): Int = if (tokenIdx < tokenCount) tokenEnds[tokenIdx] else doc.length
    private fun currentRange(): TextRange = if (tokenIdx < tokenCount) TextRange.of(tokenStarts[tokenIdx], tokenEnds[tokenIdx]) else TextRange.of(doc.length, doc.length)
    private fun prevEnd(): Int = if (lastNonCommentIdx >= 0) tokenEnds[lastNonCommentIdx] else 0
    private fun sliceCurrent(): String = text.substring(tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun internCurrent(): String = interner.intern(text, tokenStarts[tokenIdx], tokenEnds[tokenIdx])
    private fun checkBudget() {
        val check = options.budgetCheck ?: return
        if ((++ops and 0xFF) == 0) check.invoke()
    }
}

internal data class ParsedSqlOutput(
    val program: AstProgram,
    val syntaxTree: SyntaxTree?,
    val diagnostics: List<AstDiagnostic>
)
