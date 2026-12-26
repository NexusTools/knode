package com.nexustools.knode.ast

import com.nexustools.knode.ast.lex.KeywordDfa
import com.nexustools.knode.ast.lex.KeywordDfaBuilder
import com.nexustools.knode.ast.lex.LexCharClassTable
import com.nexustools.knode.ast.lex.LexRouteTableBuilder
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val lexTablesSuite: JestSuiteNode = jestSuite("LexTables") {
    describe("LexRouteTable and LexRouteTableBuilder") {
        it("routes Latin-1 and non-Latin-1 inputs per context") {
            val table = LexRouteTableBuilder(2)
                .context(0) {
                    route('a'..'z', 1)
                    route(" \t", 2)
                    route('/', 3)
                    default(4)
                    nonLatin1(5)
                }
                .context(1) {
                    route('/', 6)
                    default(4)
                    nonLatin1(5)
                }
                .build()

            expect(table.contextCount).toBe(2)
            expect(table.routeOf(0, 'k')).toBe(1)
            expect(table.routeOf(0, ' ')).toBe(2)
            expect(table.routeOf(0, '/')).toBe(3)
            expect(table.routeOf(0, '+')).toBe(4)
            expect(table.routeOf(0, 'α')).toBe(5)
            expect(table.routeOf(1, '/')).toBe(6)
            expect(table.routeOf(1, 'k')).toBe(4)
            expect(table.routeOf(1, '日')).toBe(5)
        }

        it("rejects missing contexts, missing defaults, duplicate contexts, and out-of-range routes") {
            expect {
                LexRouteTableBuilder(2)
                    .context(0) { default(0) }
                    .build()
            }.toThrow(AstException::class)

            expect {
                LexRouteTableBuilder(1)
                    .context(0) { route('a', 1) }
                    .build()
            }.toThrow(AstException::class)

            expect {
                LexRouteTableBuilder(1)
                    .context(0) { default(128) }
                    .build()
            }.toThrow(AstException::class)

            expect {
                LexRouteTableBuilder(1)
                    .context(0) { default(0) }
                    .context(0) { default(1) }
                    .build()
            }.toThrow(AstException::class)
        }
    }

    describe("LexCharClassTable") {
        it("checks bitmasks and scans Latin-1 runs stopping before non-Latin-1") {
            val tbl = LexCharClassTable.Builder()
                .add(1, 'a'..'z')
                .add(1, "_")
                .add(2, '0'..'9')
                .add(4, 'a'..'f')
                .build()

            expect(tbl.has('a'.code, 1)).toBe(true)
            expect(tbl.has('a'.code, 4)).toBe(true)
            expect(tbl.has('z'.code, 4)).toBe(false)
            expect(tbl.has('9'.code, 2)).toBe(true)
            expect(tbl.has('α'.code, 1)).toBe(false)

            val src = "abc_123αdef"
            val endIdent = tbl.scanWhile(src, 0, src.length, 1 or 2)
            expect(endIdent).toBe(7)
            expect(src.substring(0, endIdent)).toBe("abc_123")
        }
    }

    describe("KeywordDfa and KeywordDfaBuilder") {
        it("matches exact keywords, rejects prefixes and superstrings, and supports case-insensitivity") {
            val dfa = KeywordDfaBuilder()
                .add("if", 10)
                .add("in", 11)
                .add("instanceof", 12)
                .build()

            fun walk(word: String, defaultKind: Int = 1): Int {
                var st = KeywordDfa.START
                for (i in 0 until word.length) {
                    st = dfa.step(st, word[i].code)
                }
                return dfa.acceptOr(st, defaultKind)
            }

            expect(walk("if")).toBe(10)
            expect(walk("in")).toBe(11)
            expect(walk("instanceof")).toBe(12)
            expect(walk("i")).toBe(1)
            expect(walk("inst")).toBe(1)
            expect(walk("info")).toBe(1)
            expect(walk("IF")).toBe(1)
            expect(walk("αβ")).toBe(1)

            val ciDfa = KeywordDfaBuilder(caseInsensitive = true)
                .add("function", 20)
                .add("require_once", 21)
                .build()

            fun walkCi(word: String): Int {
                var st = KeywordDfa.START
                for (i in 0 until word.length) {
                    st = ciDfa.step(st, word[i].code)
                }
                return ciDfa.acceptOr(st, 1)
            }

            expect(walkCi("FUNCTION")).toBe(20)
            expect(walkCi("Function")).toBe(20)
            expect(walkCi("Require_Once")).toBe(21)
            expect(walkCi("functions")).toBe(1)
        }

        it("rejects duplicate keywords respecting caseInsensitive") {
            expect {
                KeywordDfaBuilder(caseInsensitive = false)
                    .add("type", 1)
                    .add("type", 2)
            }.toThrow(AstException::class)

            expect {
                KeywordDfaBuilder(caseInsensitive = true)
                    .add("Echo", 1)
                    .add("ECHO", 2)
            }.toThrow(AstException::class)
        }
    }

    describe("TokenBuffer raw array wrapping") {
        it("wraps raw arrays zero-copy and remains safely extensible") {
            val kinds = IntArray(4)
            val starts = IntArray(4)
            val ends = IntArray(4)
            val flags = IntArray(4)
            kinds[0] = 7
            starts[0] = 0
            ends[0] = 3
            flags[0] = 1
            val buf = TokenBuffer.wrapRawArrays(kinds, starts, ends, flags, 1)
            expect(buf.size).toBe(1)
            expect(buf.rawKinds() === kinds).toBe(true)
            expect(buf.kindAt(0)).toBe(7)
            buf.append(8, 4, 6, 2)
            expect(buf.size).toBe(2)
            expect(buf.kindAt(1)).toBe(8)
        }
    }
}
