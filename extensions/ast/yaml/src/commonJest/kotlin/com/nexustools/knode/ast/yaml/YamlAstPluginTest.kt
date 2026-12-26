package com.nexustools.knode.ast.yaml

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
val yamlAstPluginSuite: JestSuiteNode = jestSuite("YamlAstLanguagePlugin") {
    describe("Registry and Layer 0 YAML lexing") {
        it("registers and resolves yaml and yml files") {
            AstLanguageRegistry.clear()
            try {
                YamlAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.YAML)?.displayName).toBe("YAML")
                expect(AstLanguageRegistry.findByExtension("yaml")?.id).toBe(AstLanguageId.YAML)
                expect(AstLanguageRegistry.findByExtension("yml")?.id).toBe(AstLanguageId.YAML)
                expect(AstLanguageRegistry.findByPath("/etc/app/.yamllint")?.id).toBe(AstLanguageId.YAML)
                expect(AstLanguageRegistry.findByMimeType("application/yaml")?.id).toBe(AstLanguageId.YAML)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tokenizes block scalars across line ranges with AstLineLexState") {
            val text = "script: |-\n  echo hello\n  echo world\nnext: true"
            val doc = SourceDocument("pipeline.yaml", text)
            val l0 = YamlAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.tokens.kindAt(2)).toBe(YamlTokenKind.BLOCK_SCALAR_HEADER)
            val l1 = YamlAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.tokens.kindAt(0)).toBe(YamlTokenKind.BLOCK_SCALAR_TEXT)
            expect(l1.endState.primaryMode).toBe(1)
            val l3 = YamlAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l1.endState)
            expect(l3.endState.primaryMode).toBe(0)
            expect(l3.tokens.kindAt(0)).toBe(YamlTokenKind.SCALAR)
            expect(l3.tokens.kindAt(2)).toBe(YamlTokenKind.BOOLEAN)
        }
    }

    describe("YAML 1.2 mappings, sequences, anchors, merges, tags, and multi-doc") {
        it("parses mappings, sequences, anchors, aliases, merge keys, tags, and block scalars") {
            val yaml = """
                # Config header
                defaults: &base
                  retries: !!int 3
                  timeout: 30
                service:
                  <<: *base
                  name: !!str "api-gateway"
                  tags: [edge, prod]
                  metadata: { region: us-east, active: true }
                  routes:
                    - path: /v1
                      methods:
                        - GET
                        - POST
                  notes: >-
                    Line one
                    Line two
                  raw: |+
                    keep trailing
            """.trimIndent()

            val doc = SourceDocument("config.yaml", yaml)
            val result = YamlAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST, collectComments = true)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val children = result.program!!.children
            expect(children.any { it is YamlAstNode.CommentNode }).toBe(true)
            val docNode = children[0] as YamlAstNode.DocumentNode
            val rootMap = docNode.root as YamlAstNode.MappingNode
            expect(rootMap.entries).toHaveLength(2)

            val defaultsEntry = rootMap.entries[0]
            expect(defaultsEntry.key).toBe("defaults")
            expect(defaultsEntry.anchor).toBe("base")

            val serviceMap = rootMap.entries[1].value as YamlAstNode.MappingNode
            val mergeEntry = serviceMap.entries[0]
            expect(mergeEntry.isMerge).toBe(true)
            expect((mergeEntry.value as YamlAstNode.AliasNode).name).toBe("base")

            val notesEntry = serviceMap.entries.first { it.key == "notes" }
            val notesScalar = notesEntry.value as YamlAstNode.BlockScalarNode
            expect(notesScalar.isFolded).toBe(true)
            expect(notesScalar.chomp).toBe(YamlAstNode.Chomping.STRIP)

            val rawEntry = serviceMap.entries.first { it.key == "raw" }
            val rawScalar = rawEntry.value as YamlAstNode.BlockScalarNode
            expect(rawScalar.isFolded).toBe(false)
            expect(rawScalar.chomp).toBe(YamlAstNode.Chomping.KEEP)

            val structure = YamlAstLanguagePlugin.extractStructure(result)
            expect(structure.outlineSymbols).toHaveLength(2)
            expect(structure.outlineSymbols[0].kind).toBe(AstOutlineSymbolKind.NAMESPACE)
            expect(structure.outlineSymbols[1].children.any { it.detail == "service.routes" }).toBe(true)
            expect(structure.bracketPairs).toHaveLength(2)
            expect(structure.foldingRanges.size >= 4).toBe(true)
        }

        it("parses multi-document YAML streams with --- and ... markers") {
            val stream = """
                %YAML 1.2
                ---
                kind: ConfigMap
                metadata:
                  name: app-cfg
                ...
                ---
                kind: Service
                port: 8080
                ...
            """.trimIndent()
            val result = YamlAstLanguagePlugin.parse(SourceDocument("k8s.yml", stream))
            expect(result.hasErrors).toBe(false)
            val docs = result.program!!.children.filterIsInstance<YamlAstNode.DocumentNode>()
            expect(docs).toHaveLength(2)
            expect(docs[0].explicitStart).toBe(true)
            expect(docs[0].explicitEnd).toBe(true)
            expect(docs[1].explicitStart).toBe(true)
            expect(docs[1].explicitEnd).toBe(true)

            val outline = result.structuralInfo.outlineSymbols
            expect(outline).toHaveLength(2)
            expect(outline[0].kind).toBe(AstOutlineSymbolKind.SECTION)
            expect(outline[0].children[0].name).toBe("kind")
            expect(outline[1].children[1].name).toBe("port")
        }
    }

    describe("Error recovery and incremental session") {
        it("reports tab indentation, unclosed flow collections, and unterminated quotes") {
            val broken = "bad:\n\tkey: value\nflow: { a: 1\nquote: \"open"
            val result = YamlAstLanguagePlugin.parse(SourceDocument("broken.yaml", broken))
            expect(result.hasErrors).toBe(true)
            expect(result.diagnostics.any { it.code == "YAML_TAB_INDENT" }).toBe(true)
            expect(result.diagnostics.any { it.code == "YAML_UNCLOSED_FLOW_MAP" }).toBe(true)
            expect(result.diagnostics.any { it.code == "YAML_UNTERMINATED_STRING" }).toBe(true)
        }

        it("updates YAML AST and TextRanges across incremental edits") {
            val initial = "app:\n  port: 80\n  host: localhost"
            val session = YamlAstLanguagePlugin.createIncrementalSession(
                SourceDocument("app.yml", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val portOff = initial.indexOf("80")
            val updated = session.applyEdit(AstIncrementalEdit(portOff, portOff + 2, "8080"))
            val expected = YamlAstLanguagePlugin.parse(
                SourceDocument("app.yml", "app:\n  port: 8080\n  host: localhost"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            val uHost = updated.structuralInfo.outlineSymbols[0].children[1]
            val eHost = expected.structuralInfo.outlineSymbols[0].children[1]
            expect(uHost.range.packed).toBe(eHost.range.packed)
            expect(uHost.selectionRange).toEqual(eHost.selectionRange)
        }
    }
}
