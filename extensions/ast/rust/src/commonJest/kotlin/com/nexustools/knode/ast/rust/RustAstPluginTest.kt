package com.nexustools.knode.ast.rust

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
val rustAstPluginSuite: JestSuiteNode = jestSuite("RustAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers RustAstLanguagePlugin and resolves .rs files and MIME types") {
            AstLanguageRegistry.clear()
            try {
                RustAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.RUST)).toBe(RustAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/lib.rs")?.id).toBe(AstLanguageId.RUST)
                expect(AstLanguageRegistry.findByExtension("rs")?.id).toBe(AstLanguageId.RUST)
                expect(AstLanguageRegistry.findByMimeType("text/x-rust")?.id).toBe(AstLanguageId.RUST)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 Rust 2024 lexing: lifetimes vs chars, raw/byte strings, nested block comments") {
        it("disambiguates lifetimes from char literals, handles nested comments and raw/byte/C strings") {
            val code = """
                /* outer /* inner */ still outer */
                fn f<'a, 'static>(c: char) -> &'a str {
                    let ch = 'x';
                    let esc = '\u{1F600}';
                    let raw = r#"hello "world""#;
                    let bytes = br#"abc"#;
                    let cstr = c"null_term";
                    let rng = 1..10;
                    raw
                }
            """.trimIndent()
            val doc = SourceDocument("lex.rs", code)
            val tokens = RustAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(RustTokenKind.COMMENT)
            expect(kinds).toContain(RustTokenKind.LIFETIME)
            expect(kinds).toContain(RustTokenKind.CHAR_LITERAL)
            expect(kinds).toContain(RustTokenKind.RAW_STRING)
            expect(kinds).toContain(RustTokenKind.C_STRING)
            expect(kinds).toContain(RustTokenKind.DOTDOT)

            val lifetimes = (0 until tokens.size)
                .filter { tokens.kindAt(it) == RustTokenKind.LIFETIME }
                .map { tokens.sliceAt(it, doc) }
            expect(lifetimes).toContain("'a")
            expect(lifetimes).toContain("'static")

            val chars = (0 until tokens.size)
                .filter { tokens.kindAt(it) == RustTokenKind.CHAR_LITERAL }
                .map { tokens.sliceAt(it, doc) }
            expect(chars).toEqual(listOf("'x'", "'\\u{1F600}'"))

            // Multi-line nested block comment line state tracking
            val commentDoc = SourceDocument("c.rs", "/* outer\n/* inner */\nend */\nfn ok() {}")
            val l0 = RustAstLanguagePlugin.tokenizeLineRange(commentDoc, 0, 0)
            expect(l0.endState.modeStackHash).toBe(1L)
            val l1 = RustAstLanguagePlugin.tokenizeLineRange(commentDoc, 1, 1, l0.endState)
            expect(l1.endState.modeStackHash).toBe(1L)
            val l2 = RustAstLanguagePlugin.tokenizeLineRange(commentDoc, 2, 2, l1.endState)
            expect(l2.endState.modeStackHash).toBe(0L)
        }
    }

    describe("Rust 2024 parsing: attributes, visibility, mod/use, structs, enums, traits, impls, macros, CST") {
        it("parses full Rust 2024 module with attributes, macros, traits, impls, and extracts structure") {
            val code = """
                #![allow(dead_code)]

                use std::collections::{HashMap, HashSet as Set};
                pub use crate::core::Engine;

                pub mod network;

                #[derive(Debug, Clone)]
                pub(crate) struct Config<'a, T> {
                    pub host: &'a str,
                    port: u16,
                }

                pub enum Event<T> {
                    Ready,
                    Data(T),
                    Error { code: i32 },
                }

                pub trait Handler<T> {
                    fn handle(&self, item: T) -> bool;
                }

                impl<'a, T> Handler<T> for Config<'a, T> {
                    fn handle(&self, item: T) -> bool {
                        println!("handling");
                        true
                    }
                }

                pub const MAX_RETRIES: usize = 3;
                pub type Alias<T> = Event<T>;

                macro_rules! log_info {
                    (${'$'}msg:expr) => { println!("{}", ${'$'}msg); };
                }

                pub async fn start_server<'a>(cfg: &'a Config<'a, i32>) -> i32 {
                    log_info!("started");
                    0
                }
            """.trimIndent()
            val doc = SourceDocument("lib.rs", code)
            val result = RustAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val info = RustAstLanguagePlugin.extractStructure(result)
            expect(info.imports.size).toBe(3)
            expect(info.exports.any { it.name == "Engine" }).toBe(true)
            expect(info.exports.any { it.name == "Config" }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "network" && it.kind == AstOutlineSymbolKind.MODULE }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "Config" && it.kind == AstOutlineSymbolKind.STRUCT }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "Event" && it.kind == AstOutlineSymbolKind.ENUM }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "Handler" && it.kind == AstOutlineSymbolKind.TRAIT }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "log_info" && it.kind == AstOutlineSymbolKind.FUNCTION }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "start_server" && it.kind == AstOutlineSymbolKind.FUNCTION }).toBe(true)
            expect(info.foldingRanges.isNotEmpty()).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental sessions and recovers cleanly on malformed Rust input") {
            val session = RustAstLanguagePlugin.createIncrementalSession(
                SourceDocument("inc.rs", "pub fn alpha() -> i32 { 1 }"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(7, 12, "omega"))
            expect(edited.structuralInfo.outlineSymbols.first().name).toBe("omega")

            val broken = RustAstLanguagePlugin.parse(
                SourceDocument("err.rs", "/* unclosed /* nested\npub fn broken( {\n    let s = r#\"unterminated"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(broken.hasErrors).toBe(true)
            expect(broken.syntaxTree).toBeNotNull()
        }
    }
}
