package com.nexustools.knode.ast.json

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
val jsonAstPluginSuite: JestSuiteNode = jestSuite("JsonAstLanguagePlugin") {
    describe("Registry and Layer 0 lexing") {
        it("registers and resolves json, jsonc, json5 extensions and dotfiles") {
            AstLanguageRegistry.clear()
            try {
                JsonAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.JSON)?.displayName).toBe("JSON")
                expect(AstLanguageRegistry.findByExtension("json")?.id).toBe(AstLanguageId.JSON)
                expect(AstLanguageRegistry.findByExtension("jsonc")?.id).toBe(AstLanguageId.JSON)
                expect(AstLanguageRegistry.findByExtension("json5")?.id).toBe(AstLanguageId.JSON)
                expect(AstLanguageRegistry.findByPath("/repo/.eslintrc")?.id).toBe(AstLanguageId.JSON)
                expect(AstLanguageRegistry.findByMimeType("application/json5")?.id).toBe(AstLanguageId.JSON)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tokenizes JSON and multiline block comments via TokenBuffer and tokenizeLineRange") {
            val src = "{\n  /* line1\n     line2 */\n  \"ok\": true\n}"
            val doc = SourceDocument("config.jsonc", src)
            val tokens = JsonAstLanguagePlugin.tokenize(doc)
            expect(tokens.size).toBe(6)
            expect(tokens.kindAt(0)).toBe(JsonTokenKind.LBRACE)
            expect(tokens.kindAt(1)).toBe(JsonTokenKind.BLOCK_COMMENT)
            expect(tokens.kindAt(2)).toBe(JsonTokenKind.STRING)
            expect(tokens.kindAt(3)).toBe(JsonTokenKind.COLON)
            expect(tokens.kindAt(4)).toBe(JsonTokenKind.TRUE)
            expect(tokens.kindAt(5)).toBe(JsonTokenKind.RBRACE)

            val line1Res = JsonAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, null)
            expect(line1Res.endState.primaryMode).toBe(1)
            val line2Res = JsonAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, line1Res.endState)
            expect(line2Res.endState.primaryMode).toBe(0)
        }
    }

    describe("JSON, JSONC, and JSON5 dialects and structural extraction") {
        it("parses strict JSON and extracts key-path outline symbols, brackets, and folding") {
            val text = """
                {
                  "server": {
                    "host": "localhost",
                    "port": 8080
                  },
                  "items": [
                    { "id": 1 }
                  ]
                }
            """.trimIndent()
            val doc = SourceDocument("app.json", text)
            val result = JsonAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val structure = JsonAstLanguagePlugin.extractStructure(result)
            expect(structure.outlineSymbols).toHaveLength(2)
            val serverSym = structure.outlineSymbols[0]
            expect(serverSym.name).toBe("server")
            expect(serverSym.detail).toBe("server")
            expect(serverSym.kind).toBe(AstOutlineSymbolKind.NAMESPACE)
            expect(serverSym.children).toHaveLength(2)
            expect(serverSym.children[0].name).toBe("host")
            expect(serverSym.children[0].detail).toBe("server.host")
            expect(serverSym.children[1].name).toBe("port")
            expect(serverSym.children[1].detail).toBe("server.port")

            val itemsSym = structure.outlineSymbols[1]
            expect(itemsSym.children).toHaveLength(1)
            expect(itemsSym.children[0].detail).toBe("items[0]")
            expect(itemsSym.children[0].children[0].detail).toBe("items[0].id")

            expect(structure.bracketPairs.size >= 4).toBe(true)
            expect(structure.foldingRanges.size >= 3).toBe(true)

            val tree = result.syntaxTree!!
            val portOffset = text.indexOf("8080")
            val portNode = tree.nodeAtOffset(portOffset)
            expect(tree.sliceNodeText(portNode, doc)).toBe("8080")
        }

        it("supports JSONC comments while rejecting comments in strict JSON") {
            val text = """
                {
                  // single line comment
                  /* multi
                     line */
                  "enabled": true
                }
            """.trimIndent()
            val jsoncResult = JsonAstLanguagePlugin.parse(
                SourceDocument("settings.jsonc", text),
                AstParseOptions(collectComments = true)
            )
            expect(jsoncResult.hasErrors).toBe(false)
            val children = jsoncResult.program!!.children
            expect(children.any { it is JsonAstNode.CommentNode }).toBe(true)

            val strictResult = JsonAstLanguagePlugin.parse(SourceDocument("settings.json", text))
            expect(strictResult.hasErrors).toBe(true)
            expect(strictResult.diagnostics.any { it.code == "JSON_COMMENT_NOT_ALLOWED" }).toBe(true)
        }

        it("parses JSON5 unquoted keys, single quotes, trailing commas, hex, and Infinity/NaN") {
            val validJson5 = """
                {
                  // JSON5 features
                  unquotedKey: 'single \'quoted\'',
                  realHex: 0xFF,
                  posInf: +Infinity,
                  negInf: -Infinity,
                  notANum: NaN,
                  leadingDot: .5,
                  trailingDot: 5.,
                  list: [1, 2, ],
                }
            """.trimIndent()
            val json5Doc = SourceDocument("config.json5", validJson5)
            val json5Res = JsonAstLanguagePlugin.parse(json5Doc)
            expect(json5Res.hasErrors).toBe(false)

            val rootObj = json5Res.program!!.children[0] as JsonAstNode.ObjectNode
            val keyNames = rootObj.members.map { it.key }
            expect(keyNames).toEqual(
                listOf("unquotedKey", "realHex", "posInf", "negInf", "notANum", "leadingDot", "trailingDot", "list")
            )
            val strMember = rootObj.members[0].value as JsonAstNode.StringNode
            expect(strMember.value).toBe("single 'quoted'")
            expect(strMember.isSingleQuoted).toBe(true)
            val hexMember = rootObj.members[1].value as JsonAstNode.NumberNode
            expect(hexMember.isHex).toBe(true)
            val infMember = rootObj.members[2].value as JsonAstNode.NumberNode
            expect(infMember.isSpecial).toBe(true)

            val strictRes = JsonAstLanguagePlugin.parse(SourceDocument("config.json", validJson5))
            expect(strictRes.hasErrors).toBe(true)
            expect(strictRes.diagnostics.any { it.code == "JSON_UNQUOTED_KEY" }).toBe(true)
            expect(strictRes.diagnostics.any { it.code == "JSON_SINGLE_QUOTED_STRING" }).toBe(true)
            expect(strictRes.diagnostics.any { it.code == "JSON_TRAILING_COMMA" }).toBe(true)
        }
    }

    describe("Error recovery and incremental parsing") {
        it("recovers from missing delimiters, unclosed blocks, and enforces maxDiagnostics") {
            val broken = """
                {
                  "a": 1
                  "b": ,
                  "c": "unterminated
                }
            """.trimIndent()
            val res = JsonAstLanguagePlugin.parse(SourceDocument("broken.json", broken))
            expect(res.hasErrors).toBe(true)
            expect(res.diagnostics.any { it.code == "JSON_MISSING_COMMA" }).toBe(true)
            expect(res.diagnostics.any { it.code == "JSON_UNTERMINATED_STRING" }).toBe(true)

            val capped = JsonAstLanguagePlugin.parse(
                SourceDocument("broken.json", broken),
                AstParseOptions(maxDiagnostics = 1)
            )
            expect(capped.diagnostics).toHaveLength(1)

            val failFast = JsonAstLanguagePlugin.parse(
                SourceDocument("broken.json", broken),
                AstParseOptions(errorRecovery = false)
            )
            expect(failFast.diagnostics).toHaveLength(1)
        }

        it("updates AST, tokens, and TextRanges accurately in incremental session") {
            val initial = "{\n  \"count\": 10,\n  \"name\": \"alpha\"\n}"
            val doc = SourceDocument("state.json", initial)
            val session = JsonAstLanguagePlugin.createIncrementalSession(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val tenOffset = initial.indexOf("10")
            val updated = session.applyEdit(AstIncrementalEdit(tenOffset, tenOffset + 2, "4200"))
            val expectedDoc = SourceDocument("state.json", "{\n  \"count\": 4200,\n  \"name\": \"alpha\"\n}")
            val fresh = JsonAstLanguagePlugin.parse(
                expectedDoc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(updated.hasErrors).toBe(false)
            val updatedTokens = updated.tokens!!
            val freshTokens = fresh.tokens!!
            expect(updatedTokens.size).toBe(freshTokens.size)
            for (i in 0 until freshTokens.size) {
                expect(updatedTokens.kindAt(i)).toBe(freshTokens.kindAt(i))
                expect(updatedTokens.rangeAt(i).packed).toBe(freshTokens.rangeAt(i).packed)
            }
            val updatedOutline = JsonAstLanguagePlugin.extractStructure(updated).outlineSymbols
            val freshOutline = JsonAstLanguagePlugin.extractStructure(fresh).outlineSymbols
            expect(updatedOutline[1].range.packed).toBe(freshOutline[1].range.packed)
            expect(updatedOutline[1].selectionRange).toEqual(freshOutline[1].selectionRange)

            val replaced = session.replaceDocument("{\"z\": null}")
            expect(replaced.structuralInfo.outlineSymbols[0].name).toBe("z")
            expect(replaced.structuralInfo.outlineSymbols[0].selectionRange).toEqual(TextRange.of(1, 4))
        }
    }
}
