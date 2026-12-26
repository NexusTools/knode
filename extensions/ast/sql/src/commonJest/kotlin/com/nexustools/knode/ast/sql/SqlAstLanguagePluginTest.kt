package com.nexustools.knode.ast.sql

import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val sqlAstSuite: JestSuiteNode = jestSuite("SqlAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers SQL plugin and resolves extensions and dialects") {
            AstLanguageRegistry.clear()
            try {
                SqlAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.SQL)).toBe(SqlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("migrations/001_init.sql")).toBe(SqlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("application/sql")).toBe(SqlAstLanguagePlugin)
                expect(SqlAstLanguagePlugin.dialectIds).toContain("postgresql")
                expect(SqlAstLanguagePlugin.dialectIds).toContain("mysql")
                expect(SqlAstLanguagePlugin.dialectIds).toContain("sqlite")
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Case-insensitive lexing, dollar-quoted strings, and quoted identifiers") {
        it("tokenizes mixed-case keywords, backticks, brackets, double quotes, comments, and dollar strings") {
            val src = """
                -- line comment
                # mysql comment
                /* multi
                   comment */
                select `user_id`, [order_total], "Display Name"
                from tbl
                where payload #>> '{a,b}' = ${'$'}tag${'$'}hello
                world${'$'}tag${'$'};
            """.trimIndent()
            val doc = SourceDocument("dialects.sql", src)
            val tokens = SqlAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(SqlTokenKind.LINE_COMMENT)
            expect(kinds).toContain(SqlTokenKind.BLOCK_COMMENT)
            expect(kinds).toContain(SqlTokenKind.KW_SELECT)
            expect(kinds).toContain(SqlTokenKind.QUOTED_IDENTIFIER)
            expect(kinds).toContain(SqlTokenKind.JSON_PATH)
            expect(kinds).toContain(SqlTokenKind.DOLLAR_STRING)

            val l0 = SqlAstLanguagePlugin.tokenizeLineRange(doc, 6, 6, null)
            expect(l0.endState.primaryMode).toBe(SqlLexer.MODE_DOLLAR_STRING)
            expect(l0.endState.delimiter).toBe("\$tag$")
            val l1 = SqlAstLanguagePlugin.tokenizeLineRange(doc, 7, 7, l0.endState)
            expect(l1.endState.primaryMode).toBe(SqlLexer.MODE_NORMAL)
        }
    }

    describe("DDL, DML, CTEs, window functions, CST, error recovery, and incremental edits") {
        it("parses CREATE TABLE/VIEW/INDEX/TRIGGER/FUNCTION, WITH CTEs, window functions, INSERT/UPDATE/DELETE/MERGE") {
            val src = """
                CREATE EXTENSION IF NOT EXISTS pgcrypto;

                CREATE TABLE IF NOT EXISTS users (
                    id BIGINT PRIMARY KEY,
                    email VARCHAR(255) NOT NULL,
                    dept VARCHAR(64) DEFAULT 'eng'
                );

                CREATE MATERIALIZED VIEW active_users AS
                SELECT id, email FROM users;

                CREATE UNIQUE INDEX idx_users_email ON users (email);

                CREATE OR REPLACE FUNCTION audit_fn() RETURNS TRIGGER LANGUAGE plpgsql AS $$
                BEGIN
                    RETURN NEW;
                END;
                $$;

                CREATE TRIGGER users_audit AFTER INSERT ON users FOR EACH ROW EXECUTE FUNCTION audit_fn();

                WITH RECURSIVE ranked AS (
                    SELECT id, dept, ROW_NUMBER() OVER (PARTITION BY dept ORDER BY id DESC) AS rn
                    FROM users
                )
                SELECT id, rn FROM ranked WHERE rn = 1;

                INSERT INTO users (id, email) VALUES (1, 'a@b.com') ON CONFLICT DO NOTHING RETURNING id;
                UPDATE users SET dept = 'ops' WHERE id = 1;
                DELETE FROM users WHERE id = 99;
                MERGE INTO users u USING staging s ON u.id = s.id WHEN MATCHED THEN UPDATE SET email = s.email;
            """.trimIndent()
            val doc = SourceDocument("schema.sql", src)
            val result = SqlAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val stmts = result.program!!.children
            val table = stmts.filterIsInstance<SqlAstNode.CreateTableStmt>().single()
            expect(table.tableName).toBe("users")
            expect(table.columns).toHaveLength(3)
            expect(table.columns[0].isPrimaryKey).toBe(true)
            expect(table.columns[1].isNotNull).toBe(true)

            val fn = stmts.filterIsInstance<SqlAstNode.CreateFunctionStmt>().single()
            expect(fn.functionName).toBe("audit_fn")
            expect(fn.language).toBe("plpgsql")

            val cteSelect = stmts.filterIsInstance<SqlAstNode.SelectStmt>().single()
            expect(cteSelect.isRecursive).toBe(true)
            expect(cteSelect.ctes.single().name).toBe("ranked")

            val info = result.structuralInfo
            expect(info.imports.single().specifier).toBe("pgcrypto")
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.STRUCT && it.name == "users" }).toBe(true)
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.FUNCTION && it.name == "audit_fn" }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.CLASS }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("recovers from syntax errors and matches full parse on incremental edits") {
            val bad = """
                SELECT FROM WHERE;
                CREATE TABLE recovered (id INT PRIMARY KEY);
            """.trimIndent()
            val badRes = SqlAstLanguagePlugin.parse(SourceDocument("bad.sql", bad))
            expect(badRes.hasErrors).toBe(true)
            expect(badRes.program!!.children.filterIsInstance<SqlAstNode.CreateTableStmt>().single().tableName).toBe("recovered")

            val initial = """
                SELECT id, name
                FROM accounts
                WHERE active = true;
            """.trimIndent()
            val session = SqlAstLanguagePlugin.createIncrementalSession(
                SourceDocument("q.sql", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val idx = initial.indexOf("true")
            val updated = session.applyEdit(AstIncrementalEdit(idx, idx + 4, "false"))
            val full = SqlAstLanguagePlugin.parse(
                SourceDocument("q.sql", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
