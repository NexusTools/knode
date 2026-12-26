package com.nexustools.knode.ast.toml

import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val tomlAstPluginSuite: JestSuiteNode = jestSuite("TomlAstLanguagePlugin") {
    describe("Registry and Layer 0 TOML lexing") {
        it("registers and resolves .toml and lock/Pipfile filenames") {
            AstLanguageRegistry.clear()
            try {
                TomlAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.TOML)?.displayName).toBe("TOML")
                expect(AstLanguageRegistry.findByExtension("toml")?.id).toBe(AstLanguageId.TOML)
                expect(AstLanguageRegistry.findByPath("/proj/Cargo.toml")?.id).toBe(AstLanguageId.TOML)
                expect(AstLanguageRegistry.findByPath("/proj/Pipfile")?.id).toBe(AstLanguageId.TOML)
                expect(AstLanguageRegistry.findByMimeType("application/toml")?.id).toBe(AstLanguageId.TOML)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tracks multiline strings across tokenizeLineRange") {
            val text = "bio = \"\"\"\nline 1\nline 2\n\"\"\"\nok = true"
            val doc = SourceDocument("cfg.toml", text)
            val l0 = TomlAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(1)
            val l1 = TomlAstLanguagePlugin.tokenizeLineRange(doc, 1, 2, l0.endState)
            expect(l1.endState.primaryMode).toBe(1)
            val l3 = TomlAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l1.endState)
            expect(l3.endState.primaryMode).toBe(0)
        }
    }

    describe("TOML tables, dotted keys, inline tables, strings, numbers, and datetimes") {
        it("parses tables, array-of-tables, dotted keys, numbers, datetimes, and extracts structure") {
            val toml = """
                # Root entry
                title = "TOML Example"
                site.url = 'https://example.org'

                [owner]
                name = "Tom"
                dob = 1979-05-27T07:32:00-08:00
                local_dt = 1979-05-27 07:32:00
                local_date = 1979-05-27
                local_time = 07:32:00.500

                [database]
                ports = [8000, 8001, 8002]
                hex = 0xdead_beef
                oct = 0o755
                bin = 0b1101_0110
                ratio = 3.14e+2
                limit = inf
                point = { x = 1, y = { z = 2 } }
                multi = ""${'"'}
                hello \
                   world""${'"'}
                raw = '''
                no \escapes here'''

                [[products]]
                name = "Hammer"
                sku = 738594937

                [[products]]
                name = "Nail"
            """.trimIndent()

            val doc = SourceDocument("pyproject.toml", toml)
            val result = TomlAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST, collectComments = true)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val tables = result.program!!.children.filterIsInstance<TomlAstNode.TableNode>()
            expect(tables).toHaveLength(4)
            expect(tables[0].path).toEqual(listOf("owner"))
            expect(tables[0].isArrayTable).toBe(false)
            expect(tables[2].path).toEqual(listOf("products"))
            expect(tables[2].isArrayTable).toBe(true)

            val ownerDob = tables[0].entries[1].value as TomlAstNode.DateTimeNode
            expect(ownerDob.kindTag).toBe(TomlAstNode.DateTimeKind.OFFSET_DATETIME)
            val ownerLocalDt = tables[0].entries[2].value as TomlAstNode.DateTimeNode
            expect(ownerLocalDt.kindTag).toBe(TomlAstNode.DateTimeKind.LOCAL_DATETIME)
            val ownerDate = tables[0].entries[3].value as TomlAstNode.DateTimeNode
            expect(ownerDate.kindTag).toBe(TomlAstNode.DateTimeKind.LOCAL_DATE)
            val ownerTime = tables[0].entries[4].value as TomlAstNode.DateTimeNode
            expect(ownerTime.kindTag).toBe(TomlAstNode.DateTimeKind.LOCAL_TIME)

            val dbEntries = tables[1].entries
            val hexVal = dbEntries.first { it.keyPath == listOf("hex") }.value as TomlAstNode.NumberNode
            expect(hexVal.radix).toBe(16)
            val octVal = dbEntries.first { it.keyPath == listOf("oct") }.value as TomlAstNode.NumberNode
            expect(octVal.radix).toBe(8)
            val binVal = dbEntries.first { it.keyPath == listOf("bin") }.value as TomlAstNode.NumberNode
            expect(binVal.radix).toBe(2)
            val multiVal = dbEntries.first { it.keyPath == listOf("multi") }.value as TomlAstNode.StringNode
            expect(multiVal.value).toBe("hello world")

            val structure = TomlAstLanguagePlugin.extractStructure(result)
            val sections = structure.outlineSymbols.filter { it.kind == AstOutlineSymbolKind.SECTION }
            expect(sections).toHaveLength(4)
            expect(sections[2].detail).toBe("[[products]]")
            expect(structure.bracketPairs.size >= 7).toBe(true)
            expect(structure.foldingRanges.size >= 4).toBe(true)
        }
    }

    describe("Error recovery and incremental edits") {
        it("recovers from missing '=', unclosed headers/arrays, and unterminated strings") {
            val broken = """
                [broken
                missing_eq 123
                arr = [1, 2
                s = "unterminated
                [ok]
                valid = true
            """.trimIndent()
            val result = TomlAstLanguagePlugin.parse(SourceDocument("bad.toml", broken))
            expect(result.hasErrors).toBe(true)
            expect(result.diagnostics.any { it.code == "TOML_UNCLOSED_TABLE_HEADER" }).toBe(true)
            expect(result.diagnostics.any { it.code == "TOML_EXPECTED_EQUALS" }).toBe(true)
            expect(result.diagnostics.any { it.code == "TOML_UNCLOSED_ARRAY" }).toBe(true)
            expect(result.diagnostics.any { it.code == "TOML_UNTERMINATED_STRING" }).toBe(true)

            val okTable = result.program!!.children.filterIsInstance<TomlAstNode.TableNode>()
                .firstOrNull { it.path == listOf("ok") }
            expect(okTable).toBeNotNull()
        }

        it("re-parses incrementally with exact TextRange shifts") {
            val initial = "[pkg]\nname = \"knode\"\nversion = \"1.0.0\""
            val session = TomlAstLanguagePlugin.createIncrementalSession(
                SourceDocument("Cargo.toml", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val off = initial.indexOf("knode")
            val updated = session.applyEdit(AstIncrementalEdit(off, off + 5, "knode-ast"))
            val fresh = TomlAstLanguagePlugin.parse(
                SourceDocument("Cargo.toml", "[pkg]\nname = \"knode-ast\"\nversion = \"1.0.0\""),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            val uVer = updated.structuralInfo.outlineSymbols[0].children[1]
            val fVer = fresh.structuralInfo.outlineSymbols[0].children[1]
            expect(uVer.range.packed).toBe(fVer.range.packed)
            expect(uVer.selectionRange).toEqual(fVer.selectionRange)
        }
    }
}
