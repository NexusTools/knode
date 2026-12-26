package com.nexustools.knode.ast.objc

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
val objcAstPluginSuite: JestSuiteNode = jestSuite("ObjCAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers ObjCAstLanguagePlugin and resolves .m/.mm files") {
            AstLanguageRegistry.clear()
            try {
                ObjCAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.OBJC)).toBe(ObjCAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("AppDelegate.m")?.id).toBe(AstLanguageId.OBJC)
                expect(AstLanguageRegistry.findByExtension("mm")?.id).toBe(AstLanguageId.OBJC)
                expect(AstLanguageRegistry.findByMimeType("text/x-objectivec")?.id).toBe(AstLanguageId.OBJC)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 Objective-C lexing: @keywords, @\"strings\", ^ blocks, #import") {
        it("tokenizes @\"string\", @selector, ^ caret, and #import directives") {
            val code = """
                #import <Foundation/Foundation.h>
                @import UIKit;
                NSString *s = @"hello";
                SEL sel = @selector(initWithName:count:);
                void (^blk)(int) = ^(int x) { return; };
            """.trimIndent()
            val doc = SourceDocument("Sample.m", code)
            val tokens = ObjCAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(ObjCTokenKind.PREPROCESSOR_DIRECTIVE)
            expect(kinds).toContain(ObjCTokenKind.PREPROCESSOR_HEADER)
            expect(kinds).toContain(ObjCTokenKind.OBJC_STRING)
            expect(kinds).toContain(ObjCTokenKind.AT_KEYWORD)
            expect(kinds).toContain(ObjCTokenKind.CARET)

            val lineRes = ObjCAstLanguagePlugin.tokenizeLineRange(doc, 0, 2)
            expect(lineRes.endState.primaryMode).toBe(0)
            expect(lineRes.tokens.size > 0).toBe(true)
        }
    }

    describe("Objective-C / Objective-C++ parsing: @interface, @protocol, categories, generics, @implementation, CST") {
        it("parses protocols, lightweight generics, categories, properties, multi-part selectors, @try, and blocks") {
            val code = """
                #import <Foundation/Foundation.h>
                #import "Box.h"
                @import Dispatch;

                @protocol Printable <NSObject>
                @required
                - (NSString *)formatWithPrefix:(NSString *)prefix;
                @end

                @interface Box<__covariant ObjectType : id<NSCopying>> : NSObject <Printable>
                @property (nonatomic, copy, readonly) NSString *label;
                + (instancetype)boxWithLabel:(NSString *)label;
                - (instancetype)initWithLabel:(NSString *)label count:(NSInteger)count;
                @end

                @interface Box (Helpers)
                - (void)log;
                @end

                @implementation Box
                - (void)runWithCompletion:(void (^)(BOOL ok))completion {
                    @try {
                        id arr = @[ @"a", @"b" ];
                        [self log];
                        if (completion) { completion(YES); }
                    } @catch (NSException *ex) {
                        @throw ex;
                    } @finally {
                        @autoreleasepool {
                            SEL s = @selector(runWithCompletion:);
                        }
                    }
                }
                @end
            """.trimIndent()
            val doc = SourceDocument("Box.mm", code)
            val result = ObjCAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val program = result.program!!
            val ifaces = program.children.filterIsInstance<ObjCAstNode.InterfaceDecl>()
            expect(ifaces.size).toBe(2)
            expect(ifaces[0].className).toBe("Box")
            expect(ifaces[0].superClass).toBe("NSObject")
            expect(ifaces[0].typeParams.isNotEmpty()).toBe(true)
            expect(ifaces[0].protocols).toEqual(listOf("Printable"))
            expect(ifaces[1].categoryName).toBe("Helpers")

            val info = ObjCAstLanguagePlugin.extractStructure(result)
            expect(info.imports.map { it.specifier }).toEqual(listOf("Foundation/Foundation.h", "Box.h", "Dispatch"))

            val protoSym = info.outlineSymbols.first { it.name == "Printable" }
            expect(protoSym.kind).toBe(AstOutlineSymbolKind.PROTOCOL)
            expect(protoSym.children.first().name).toBe("formatWithPrefix:")

            val boxSym = info.outlineSymbols.first { it.name == "Box" }
            expect(boxSym.children.any { it.name == "label" && it.kind == AstOutlineSymbolKind.PROPERTY }).toBe(true)
            expect(boxSym.children.any { it.name == "initWithLabel:count:" && it.kind == AstOutlineSymbolKind.METHOD }).toBe(true)
            expect(info.foldingRanges.isNotEmpty()).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental updates and recovers cleanly on malformed Objective-C input") {
            val session = ObjCAstLanguagePlugin.createIncrementalSession(
                SourceDocument("Inc.m", "@interface Alpha : NSObject\n- (void)ping;\n@end\n"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(36, 40, "pong"))
            val sym = edited.structuralInfo.outlineSymbols.first()
            expect(sym.children.first().name).toBe("pong")

            val broken = ObjCAstLanguagePlugin.parse(
                SourceDocument("Err.m", "@interface Broken\n- (void)x {\n    id s = @\"unterminated\n"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(broken.hasErrors).toBe(true)
            expect(broken.syntaxTree).toBeNotNull()
        }
    }
}
