package com.nexustools.knode.ast

import com.nexustools.knode.ast.lex.CanonicalKeyInterner
import com.nexustools.knode.ast.lex.CharCursor
import com.nexustools.knode.ast.lex.KeywordMatcher
import com.nexustools.knode.ast.lex.PrattPrecedence
import com.nexustools.knode.ast.lex.SymbolInterner
import com.nexustools.knode.ast.lex.TerminatorMask
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.lex.TokenPullSource
import com.nexustools.knode.ast.lex.TokenRingWindow
import com.nexustools.knode.ast.model.AstBracketPair
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.ast.model.AstExportRef
import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstFoldingRange
import com.nexustools.knode.ast.model.AstImportRef
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.model.AstOutlineSymbol
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstProgram
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.model.AstTokenCategory
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.SourcePosition
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.ast.syntax.SyntaxTree
import com.nexustools.knode.ast.syntax.SyntaxTreeBuilder
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

private data class SampleAstDecl(
    val name: String,
    override val range: TextRange,
    override val kind: String = AstNodeKind.FUNCTION
) : AstNode

private class SampleAstPlugin(
    override val id: String,
    override val displayName: String,
    override val fileExtensions: Set<String>,
    override val fileNames: Set<String> = emptySet(),
    override val mimeTypes: Set<String> = emptySet(),
    override val dialectIds: Set<String> = emptySet()
) : AstLanguagePlugin {
    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer {
        val buf = TokenBuffer()
        if (doc.length > 0) {
            buf.append(1, 0, doc.length, 0)
        }
        return buf
    }

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        val buf = TokenBuffer()
        val lineIdx = startLine.coerceIn(0, doc.lineCount - 1)
        val range = doc.lineRange(lineIdx)
        if (!range.isEmpty) {
            buf.append(1, range.start, range.end, 0)
        }
        val state = AstLineLexState(
            lineIndex = endLine,
            modeStackHash = initialState?.modeStackHash ?: 0L,
            primaryMode = initialState?.primaryMode ?: 0
        )
        return AstLineLexResult(buf, state)
    }

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val tree = if (options.mode == AstParseMode.LOSSLESS_CST_AND_AST) {
            val builder = SyntaxTreeBuilder()
            builder.startNode(1, 0)
            if (doc.length > 0) {
                builder.addLeaf(2, 0, doc.length)
            }
            builder.finishNode(doc.length)
            builder.build()
        } else {
            null
        }
        val node = SampleAstDecl("sample", TextRange.of(0, doc.length))
        val program = AstProgram(doc, id, listOf(node))
        return AstParseResult(
            languageId = id,
            document = doc,
            program = program,
            tokens = tokens,
            syntaxTree = tree,
            diagnostics = emptyList(),
            structuralInfo = AstStructuralInfo()
        )
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = object : AstIncrementalSession {
        override var currentResult: AstParseResult = parse(doc, options)
            private set

        override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
            val updatedText = edit.applyTo(currentResult.document.text)
            currentResult = parse(SourceDocument(currentResult.document.path, updatedText), options)
            return currentResult
        }

        override fun replaceDocument(text: String): AstParseResult {
            currentResult = parse(SourceDocument(currentResult.document.path, text), options)
            return currentResult
        }
    }

    override fun extractStructure(result: AstParseResult): AstStructuralInfo = result.structuralInfo
}

@JestSuite
val astCommonCoreSuite: JestSuiteNode = jestSuite("AstCommonCore") {
    describe("Layer 0 source coordinates, LineIndex, and LineCursor") {
        it("packs TextRange offsets, checks containment, merges, slices, and rejects invalid bounds") {
            val empty = TextRange.EMPTY
            expect(empty.start).toBe(0)
            expect(empty.end).toBe(0)
            expect(empty.length).toBe(0)
            expect(empty.isEmpty).toBe(true)
            expect(0 in empty).toBe(false)

            val r1 = TextRange.of(2, 6)
            val r2 = TextRange.of(10, 15)
            expect(r1.start).toBe(2)
            expect(r1.end).toBe(6)
            expect(r1.length).toBe(4)
            expect(r1.isEmpty).toBe(false)
            expect(2 in r1).toBe(true)
            expect(5 in r1).toBe(true)
            expect(6 in r1).toBe(false)

            val merged = r1.merge(r2)
            expect(merged.start).toBe(2)
            expect(merged.end).toBe(15)
            expect(r1.slice("01abcd6789")).toBe("abcd")

            expect { TextRange.of(-1, 2) }.toThrow(AstException::class)
            expect { TextRange.of(5, 3) }.toThrow(AstException::class)
            expect { r2.slice("short") }.toThrow(AstException::class)
            expect { SourcePosition(0, 1, 0) }.toThrow(AstException::class)
        }

        it("indexes LF, CRLF, CR, empty, and multi-byte UTF-8 lines accurately with LineIndex and LineCursor") {
            val emptyDoc = SourceDocument("empty.txt", "")
            expect(emptyDoc.lineCount).toBe(1)
            expect(emptyDoc.lineText(0)).toBe("")
            expect(emptyDoc.positionAt(0)).toEqual(SourcePosition(1, 1, 0))

            // "αβ\r\n😀x\rline4\n" -> line 0: "αβ" (0..2), line 1: "😀x" (4..7), line 2: "line4" (8..13), line 3: "" (14..14)
            val text = "αβ\r\n😀x\rline4\n"
            val doc = SourceDocument("src/utf8.txt", text)
            expect(doc.lineCount).toBe(4)
            expect(doc.lineText(0)).toBe("αβ")
            expect(doc.lineText(1)).toBe("😀x")
            expect(doc.lineText(2)).toBe("line4")
            expect(doc.lineText(3)).toBe("")

            expect(doc.positionAt(0)).toEqual(SourcePosition(1, 1, 0))
            expect(doc.positionAt(1)).toEqual(SourcePosition(1, 2, 1))
            expect(doc.positionAt(4)).toEqual(SourcePosition(2, 1, 4))
            expect(doc.positionAt(6)).toEqual(SourcePosition(2, 3, 6))
            expect(doc.positionAt(8)).toEqual(SourcePosition(3, 1, 8))
            expect(doc.positionAt(text.length)).toEqual(SourcePosition(4, 1, text.length))

            val span = doc.spanOf(TextRange.of(4, 13))
            expect(span.file).toBe("src/utf8.txt")
            expect(span.startLine).toBe(2)
            expect(span.startColumn).toBe(1)
            expect(span.endLine).toBe(3)
            expect(span.endColumn).toBe(6)

            // Monotonic forward scan, large forward skip (>16 lines), and backward jump fallback
            val manyLines = buildString {
                for (i in 0 until 40) {
                    append("L$i\n")
                }
            }
            val manyDoc = SourceDocument("many.txt", manyLines)
            val cursor = manyDoc.newLineCursor()
            for (offset in 0..manyDoc.length step 3) {
                expect(cursor.positionAt(offset)).toEqual(manyDoc.positionAt(offset))
            }
            // Jump backward then skip forward > 16 lines
            expect(cursor.positionAt(0)).toEqual(SourcePosition(1, 1, 0))
            val farOffset = manyDoc.lineRange(35).start + 1
            expect(cursor.positionAt(farOffset)).toEqual(manyDoc.positionAt(farOffset))
            cursor.reset()
            expect(cursor.positionAt(3)).toEqual(manyDoc.positionAt(3))
            expect { manyDoc.positionAt(-1) }.toThrow(AstException::class)
            expect { manyDoc.lineText(99) }.toThrow(AstException::class)
        }
    }

    describe("Layer 0 CharCursor, KeywordMatcher, TokenBuffer, and TokenRingWindow") {
        it("scans ASCII bitmasks, slices regions, and enforces strided budget checks") {
            var checks = 0
            val longIdent = "a".repeat(600)
            val cursor = CharCursor("  \t0x1F_foo\n$longIdent") { checks++ }

            expect(cursor.scanWhileMask(CharCursor.MASK_WS)).toBe(3)
            expect(cursor.startsWithAt("0x", ignoreCase = true)).toBe(true)
            expect(cursor.regionMatches(cursor.pos, "0X1f", ignoreCase = true)).toBe(true)
            cursor.advance(2)
            expect(cursor.scanWhileMask(CharCursor.MASK_HEX)).toBe(2)
            expect(cursor.slice(5, 7)).toBe("1F")
            expect(cursor.peek()).toBe('_')
            expect(cursor.scanWhileMask(CharCursor.MASK_IDENT_PART)).toBe(4)
            expect(cursor.scanWhileMask(CharCursor.MASK_NEWLINE)).toBe(1)

            expect(CharCursor.matchesMask('7', CharCursor.MASK_OCT)).toBe(true)
            expect(CharCursor.matchesMask('8', CharCursor.MASK_OCT)).toBe(false)
            expect(CharCursor.matchesMask('1', CharCursor.MASK_BIN)).toBe(true)
            expect(CharCursor.matchesMask('2', CharCursor.MASK_BIN)).toBe(false)
            expect(CharCursor.matchesMask('λ', CharCursor.MASK_IDENT_START)).toBe(false)

            while (!cursor.isEof) {
                cursor.advance()
            }
            expect(checks >= 2).toBe(true)
            expect(cursor.peekCode()).toBe(-1)
            expect { cursor.advance(-1) }.toThrow(AstException::class)
        }

        it("matches keywords without allocations and stores SoA tokens in TokenBuffer and TokenRingWindow") {
            val src = "function FunCtion_x"
            expect(KeywordMatcher.equalsRange(src, 0, 8, "function")).toBe(true)
            expect(KeywordMatcher.equalsRange(src, 0, 8, "functio")).toBe(false)
            expect(KeywordMatcher.equalsRange(src, 9, 17, "function")).toBe(false)
            expect(KeywordMatcher.equalsRangeIgnoreAsciiCase(src, 9, 17, "function")).toBe(true)

            val doc = SourceDocument("tok.txt", "alpha beta gamma delta epsilon")
            val buf = TokenBuffer(initialCapacity = 16)
            for (i in 0 until 20) {
                val s = i % 5
                val idx = buf.append(100 + i, s, s + 2, tokenFlags = i * 2)
                if (i % 3 == 0) {
                    buf.putDecodedText(idx, "dec-$i")
                }
            }
            expect(buf.size).toBe(20)
            expect(buf.kindAt(0)).toBe(100)
            expect(buf.flagsAt(4)).toBe(8)
            expect(buf.rangeAt(19)).toEqual(TextRange.of(4, 6))
            expect(buf.sliceAt(0, doc)).toBe("al")
            expect(buf.decodedTextAt(0)).toBe("dec-0")
            expect(buf.decodedTextAt(1)).toBeNull()

            var pullIdx = 0
            val source = TokenPullSource { win ->
                if (pullIdx >= 10) return@TokenPullSource false
                win.pushToken(
                    kind = 200 + pullIdx,
                    start = pullIdx,
                    end = pullIdx + 1,
                    tokenFlags = pullIdx,
                    decodedText = if (pullIdx % 2 == 0) "t$pullIdx" else null
                )
                pullIdx++
                true
            }
            val window = TokenRingWindow(source, capacity = 4, eofKind = -99)
            expect(window.peekKind(0)).toBe(200)
            expect(window.peekKind(3)).toBe(203)
            expect(window.peekRange(2)).toEqual(TextRange.of(2, 3))
            expect(window.peekFlags(3)).toBe(3)
            expect(window.peekDecoded(2)).toBe("t2")
            window.consume()
            window.consume()
            expect(window.peekKind(0)).toBe(202)
            expect(window.peekKind(3)).toBe(205)
            for (i in 0 until 8) {
                window.consume()
            }
            expect(window.peekKind(0)).toBe(-99)
            expect(window.peekRange(0)).toEqual(TextRange.EMPTY)

            pullIdx = 0
            window.reset()
            expect(window.peekKind(0)).toBe(200)

            buf.clear()
            expect(buf.size).toBe(0)
            expect { buf.kindAt(0) }.toThrow(AstException::class)
            expect { TokenRingWindow(source, capacity = 3) }.toThrow(AstException::class)
        }

        it("interns symbols, canonicalizes kphp/PHP8 keys, and manipulates PrattPrecedence and TerminatorMask") {
            val interner = SymbolInterner(initialCapacity = 16)
            val s1 = interner.intern("foo bar", 0, 3)
            val s2 = interner.intern("baz foo", 4, 7)
            expect(s1).toBe("foo")
            expect(s1 === s2).toBe(true)
            for (i in 0 until 120) {
                expect(interner.intern("sym_$i")).toBe("sym_$i")
            }
            expect(interner.size).toBe(121)

            val canon = CanonicalKeyInterner()
            val firstLower = canon.canonicalizeSeparatedLower("App\\Sub\\MyFunc")
            expect(firstLower).toBe("app\$\$sub\$\$myfunc")
            expect(canon.canonicalizeSeparatedLower(firstLower) === firstLower).toBe(true)
            val freshLower = "fresh\$\$sub\$\$fn"
            expect(canon.canonicalizeSeparatedLower(freshLower) === freshLower).toBe(true)
            val firstConst = canon.canonicalizePrefixLowerLeafExact("App\\Sub\\MY_CONST")
            expect(firstConst).toBe("app\$\$sub\$\$MY_CONST")
            expect(canon.canonicalizePrefixLowerLeafExact(firstConst) === firstConst).toBe(true)
            expect(canon.canonicalizePrefixLowerLeafExact("APP\$\$MY_CONST")).toBe("app\$\$MY_CONST")
            val freshConst = "fresh\$\$sub\$\$MY_CONST"
            expect(canon.canonicalizePrefixLowerLeafExact(freshConst) === freshConst).toBe(true)
            expect(canon.canonicalizePrefixLowerLeafExact("LOCAL_CONST")).toBe("LOCAL_CONST")

            val packed = PrattPrecedence.pack(40, 41)
            expect(PrattPrecedence.left(packed)).toBe(40)
            expect(PrattPrecedence.right(packed)).toBe(41)
            expect(PrattPrecedence.left(PrattPrecedence.rightAssoc(30))).toBe(30)
            expect(PrattPrecedence.right(PrattPrecedence.rightAssoc(30))).toBe(30)

            val mask = TerminatorMask.union(TerminatorMask.bit(2), TerminatorMask.of(5, 63))
            expect(TerminatorMask.contains(mask, 2)).toBe(true)
            expect(TerminatorMask.contains(mask, 5)).toBe(true)
            expect(TerminatorMask.contains(mask, 63)).toBe(true)
            expect(TerminatorMask.contains(mask, 3)).toBe(false)
            expect(TerminatorMask.contains(TerminatorMask.without(mask, 5), 5)).toBe(false)
            expect(TerminatorMask.intersects(mask, TerminatorMask.bit(5))).toBe(true)
            expect { TerminatorMask.bit(64) }.toThrow(AstException::class)
        }
    }

    describe("Layer 1 SyntaxTree arena and Layer 2 AstLanguageRegistry") {
        it("builds and queries flat SyntaxTree arenas and structural metadata") {
            val builder = SyntaxTreeBuilder()
            val root = builder.startNode(1, 0)
            val fn = builder.startNode(2, 0)
            val idLeaf = builder.addLeaf(3, 4, 7)
            val body = builder.startNode(4, 8)
            val litLeaf = builder.addLeaf(5, 10, 12)
            builder.finishNode(14)
            builder.finishNode(14)
            builder.finishNode(14)
            val tree = builder.build()

            expect(tree.nodeCount).toBe(5)
            expect(tree.parentAt(root)).toBe(SyntaxTree.NO_NODE)
            expect(tree.parentAt(idLeaf)).toBe(fn)
            expect(tree.childCount(root)).toBe(1)
            expect(tree.childCount(fn)).toBe(2)
            expect(tree.childrenOf(fn).toList()).toEqual(listOf(idLeaf, body))
            expect(tree.nodeAtOffset(5)).toBe(idLeaf)
            expect(tree.nodeAtOffset(11)).toBe(litLeaf)
            expect(tree.nodeAtOffset(9)).toBe(body)
            expect(tree.nodeAtOffset(99)).toBe(SyntaxTree.NO_NODE)
            expect(tree.sliceNodeText(idLeaf, "fun foo() { 42 }")).toBe("foo")

            val unclosed = SyntaxTreeBuilder().apply { startNode(1, 0) }
            expect { unclosed.build() }.toThrow(AstException::class)

            val structural = AstStructuralInfo(
                foldingRanges = listOf(AstFoldingRange(TextRange.of(0, 14), 1, 3, AstFoldingKind.FUNCTION)),
                bracketPairs = listOf(AstBracketPair(TextRange.of(8, 9), TextRange.of(13, 14), '{', '}')),
                outlineSymbols = listOf(
                    AstOutlineSymbol("foo", "() -> Unit", AstOutlineSymbolKind.FUNCTION, TextRange.of(0, 14), TextRange.of(4, 7))
                ),
                imports = listOf(AstImportRef("pkg.mod", TextRange.of(0, 7))),
                exports = listOf(AstExportRef("foo", TextRange.of(0, 7)))
            )
            expect(structural.outlineSymbols).toHaveLength(1)
            expect(AstLanguageId.ALL).toHaveLength(24)
            expect(AstTokenCategory.values().size).toBe(28)

            val diag = AstDiagnostic(TextRange.of(0, 1), AstDiagnosticSeverity.ERROR, "E001", "Syntax error", listOf(";"))
            val res = AstParseResult(
                languageId = AstLanguageId.KOTLIN,
                document = SourceDocument("a.kt", "fun foo() {}"),
                program = AstProgram(SourceDocument("a.kt", "fun foo() {}"), AstLanguageId.KOTLIN, emptyList()),
                tokens = null,
                syntaxTree = tree,
                diagnostics = listOf(diag),
                structuralInfo = structural
            )
            expect(res.hasErrors).toBe(true)
        }

        it("registers, resolves, updates, and unregisters AstLanguagePlugins safely") {
            AstLanguageRegistry.clear()
            try {
                val kt = SampleAstPlugin(
                    id = AstLanguageId.KOTLIN,
                    displayName = "Kotlin",
                    fileExtensions = setOf(".kt", "kts"),
                    fileNames = setOf("settings.gradle.kts"),
                    mimeTypes = setOf("text/x-kotlin"),
                    dialectIds = setOf("jvm", "kmp")
                )
                val shell = SampleAstPlugin(
                    id = AstLanguageId.SHELL,
                    displayName = "Shell",
                    fileExtensions = setOf("sh"),
                    fileNames = setOf(".bashrc"),
                    mimeTypes = setOf("application/x-sh")
                )
                AstLanguageRegistry.register(kt)
                AstLanguageRegistry.register(shell)

                expect(AstLanguageRegistry.getById("KOTLIN")?.displayName).toBe("Kotlin")
                expect(AstLanguageRegistry.findByExtension("kt")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.findByExtension(".kts")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.findByFileName("settings.gradle.kts")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.findByPath("D:\\repo\\src\\Main.kt")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.findByPath("/home/user/.bashrc")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByMimeType("text/x-kotlin; charset=utf-8")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.allPlugins()).toHaveLength(2)

                val session = kt.createIncrementalSession(
                    SourceDocument("Main.kt", "fun a() {}"),
                    AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
                )
                expect(session.currentResult.syntaxTree).toBeNotNull()
                val edited = session.applyEdit(AstIncrementalEdit(4, 5, "alpha"))
                expect(edited.document.text).toBe("fun alpha() {}")

                AstLanguageRegistry.unregister(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.getById(AstLanguageId.SHELL)).toBeNull()
                expect(AstLanguageRegistry.findByPath("/home/user/.bashrc")).toBeNull()

                expect {
                    AstLanguageRegistry.register(SampleAstPlugin("  ", "Blank", emptySet()))
                }.toThrow(AstException::class)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }
}
