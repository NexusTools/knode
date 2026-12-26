package com.nexustools.knode.ast.ruby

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
val rubyAstSuite: JestSuiteNode = jestSuite("RubyAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers Ruby plugin and resolves extensions, Gemfile/Rakefile, and mime types") {
            AstLanguageRegistry.clear()
            try {
                RubyAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.RUBY)).toBe(RubyAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("app/models/user.rb")).toBe(RubyAstLanguagePlugin)
                expect(AstLanguageRegistry.findByFileName("Gemfile")).toBe(RubyAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("text/x-ruby")).toBe(RubyAstLanguagePlugin)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Ruby 3.4 lexing: heredocs, regex vs division, interpolation, percent literals, =begin..=end") {
        it("disambiguates regex vs division and tokenizes symbols, labels, %w[], %i[], and #{expr}") {
            val src = """
                =begin
                Embedded Ruby doc
                =end
                ratio = total / 2
                pattern = /^user_\d+/i
                words = %w[alpha beta gamma]
                syms = %i[read write]
                opts = { mode: :fast, "name" => "#{words.first}" }
            """.trimIndent()
            val doc = SourceDocument("lex.rb", src)
            val tokens = RubyAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(RubyTokenKind.DOC_BLOCK)
            expect(kinds).toContain(RubyTokenKind.SLASH)
            expect(kinds).toContain(RubyTokenKind.REGEX_LITERAL)
            expect(kinds).toContain(RubyTokenKind.PERCENT_LITERAL)
            expect(kinds).toContain(RubyTokenKind.LABEL)
            expect(kinds).toContain(RubyTokenKind.SYMBOL)
            expect(kinds).toContain(RubyTokenKind.INTERP_START)
            expect(kinds).toContain(RubyTokenKind.INTERP_END)
        }

        it("tracks =begin..=end and <<~EOF heredocs across tokenizeLineRange") {
            val src = """
                =begin
                block doc
                =end
                sql = <<~SQL
                  SELECT 1
                SQL
                x = 1
            """.trimIndent()
            val doc = SourceDocument("heredoc.rb", src)

            val l0 = RubyAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(RubyLexer.MODE_DOC_BLOCK)
            val l2 = RubyAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l0.endState)
            expect(l2.endState.primaryMode).toBe(RubyLexer.MODE_NORMAL)

            val l3 = RubyAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l2.endState)
            expect(l3.endState.primaryMode).toBe(RubyLexer.MODE_HEREDOC)
            expect(l3.endState.delimiter).toBe("SQL")

            val l4 = RubyAstLanguagePlugin.tokenizeLineRange(doc, 4, 4, l3.endState)
            expect(l4.tokens.kindAt(0)).toBe(RubyTokenKind.HEREDOC_BODY)
            expect(l4.endState.primaryMode).toBe(RubyLexer.MODE_HEREDOC)

            val l5 = RubyAstLanguagePlugin.tokenizeLineRange(doc, 5, 5, l4.endState)
            expect(l5.tokens.kindAt(0)).toBe(RubyTokenKind.HEREDOC_END)
            expect(l5.endState.primaryMode).toBe(RubyLexer.MODE_NORMAL)
        }
    }

    describe("Ruby 3.4 parsing, CST, structure extraction, error recovery, and incremental edits") {
        it("parses modules, classes, singleton class << self, defs, blocks, requires, and heredocs") {
            val src = """
                require 'json'
                require_relative './helpers'

                module Billing
                  class Invoice < BaseRecord
                    attr_accessor :total, :currency

                    class << self
                      def build(amount:)
                        new(amount)
                      end
                    end

                    def square(x) = x * x

                    def format_items(items)
                      items.each do |item|
                        puts item
                      end
                      query = <<~EOF
                        SELECT * FROM invoices
                      EOF
                      query
                    end
                  end
                end
            """.trimIndent()
            val doc = SourceDocument("billing.rb", src)
            val result = RubyAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val children = result.program!!.children
            val reqs = children.filterIsInstance<RubyAstNode.RequireStmt>()
            expect(reqs).toHaveLength(2)
            expect(reqs[0].specifier).toBe("json")
            expect(reqs[1].isRelative).toBe(true)

            val mod = children.filterIsInstance<RubyAstNode.ModuleDecl>().single()
            expect(mod.name).toBe("Billing")
            val cls = mod.body.filterIsInstance<RubyAstNode.ClassDecl>().single()
            expect(cls.name).toBe("Invoice")
            expect(cls.superclass).toBe("BaseRecord")
            val singleton = cls.body.filterIsInstance<RubyAstNode.ClassDecl>().single { it.isSingleton }
            expect(singleton.body.filterIsInstance<RubyAstNode.DefDecl>().single().name).toBe("build")

            val sq = cls.body.filterIsInstance<RubyAstNode.DefDecl>().first { it.name == "square" }
            expect(sq.isEndless).toBe(true)

            val info = result.structuralInfo
            expect(info.imports).toHaveLength(2)
            expect(info.exports.map { it.name }).toContain("Billing")
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.MODULE && it.name == "Billing" }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.CLASS }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.FUNCTION }).toBe(true)
        }

        it("recovers from errors and supports incremental editing") {
            val bad = """
                class Bad
                  def broken(a,
                  end
                  def ok
                    1
                  end
                end
            """.trimIndent()
            val badRes = RubyAstLanguagePlugin.parse(SourceDocument("bad.rb", bad))
            expect(badRes.hasErrors).toBe(true)

            val initial = """
                class Greeter
                  def hello
                    "hi"
                  end
                end
            """.trimIndent()
            val session = RubyAstLanguagePlugin.createIncrementalSession(
                SourceDocument("greeter.rb", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val idx = initial.indexOf("\"hi\"")
            val updated = session.applyEdit(AstIncrementalEdit(idx, idx + 4, "\"hello world\""))
            val full = RubyAstLanguagePlugin.parse(
                SourceDocument("greeter.rb", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
