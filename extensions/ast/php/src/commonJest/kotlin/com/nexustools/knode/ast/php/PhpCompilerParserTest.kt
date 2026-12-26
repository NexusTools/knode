package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.php.compiler.PhpAssignExpr
import com.nexustools.knode.ast.php.compiler.PhpBinaryExpr
import com.nexustools.knode.ast.php.compiler.PhpBreakStmt
import com.nexustools.knode.ast.php.compiler.PhpClassConstDecl
import com.nexustools.knode.ast.php.compiler.PhpClassDecl
import com.nexustools.knode.ast.php.compiler.PhpContinueStmt
import com.nexustools.knode.ast.php.compiler.PhpDoWhileStmt
import com.nexustools.knode.ast.php.compiler.PhpEchoStmt
import com.nexustools.knode.ast.php.compiler.PhpEnumCaseDecl
import com.nexustools.knode.ast.php.compiler.PhpEnumDecl
import com.nexustools.knode.ast.php.compiler.PhpExprStmt
import com.nexustools.knode.ast.php.compiler.PhpForStmt
import com.nexustools.knode.ast.php.compiler.PhpForeachStmt
import com.nexustools.knode.ast.php.compiler.PhpGlobalStmt
import com.nexustools.knode.ast.php.compiler.PhpGotoStmt
import com.nexustools.knode.ast.php.compiler.PhpHaltCompilerStmt
import com.nexustools.knode.ast.php.compiler.PhpInlineHtmlStmt
import com.nexustools.knode.ast.php.compiler.PhpIntersectionTypeNode
import com.nexustools.knode.ast.php.compiler.PhpLabelStmt
import com.nexustools.knode.ast.php.compiler.PhpMethodDecl
import com.nexustools.knode.ast.php.compiler.PhpNameExpr
import com.nexustools.knode.ast.php.compiler.PhpParseException
import com.nexustools.knode.ast.php.compiler.PhpPipeExpr
import com.nexustools.knode.ast.php.compiler.PhpPropertyDecl
import com.nexustools.knode.ast.php.compiler.PhpStaticVarStmt
import com.nexustools.knode.ast.php.compiler.PhpStringLit
import com.nexustools.knode.ast.php.compiler.PhpSwitchStmt
import com.nexustools.knode.ast.php.compiler.PhpThrowStmt
import com.nexustools.knode.ast.php.compiler.PhpTraitUseMember
import com.nexustools.knode.ast.php.compiler.PhpTryStmt
import com.nexustools.knode.ast.php.compiler.PhpUnionTypeNode
import com.nexustools.knode.ast.php.compiler.PhpUnsetStmt
import com.nexustools.knode.ast.php.compiler.PhpUseStmt
import com.nexustools.knode.ast.php.compiler.PhpWhileStmt
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val phpCompilerParserSuite: JestSuiteNode = jestSuite("PhpCompilerParser") {
    val logger = NullLogger("ast", "php", "test")

    describe("lexer gaps and HTML/tag edge cases") {
        it("lexes compound assignment ops, new keywords, magic constants, and binary strings") {
            val code = """
                <?php
                ${'$'}a %= 2;
                ${'$'}a **= 3;
                ${'$'}a &= 4;
                ${'$'}a |= 5;
                ${'$'}a ^= 6;
                ${'$'}a <<= 1;
                ${'$'}a >>= 1;
                ${'$'}b = b'hi\'';
                ${'$'}c = b"ok\n";
                ${'$'}m = [__FILE__, __DIR__, __LINE__, __FUNCTION__, __CLASS__, __TRAIT__, __METHOD__, __NAMESPACE__, __PROPERTY__];
                declare(strict_types=1);
            """.trimIndent()
            val tokens = PhpAstLanguagePlugin.tokenize(SourceDocument("gaps.php", code))
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(PhpTokenKind.PERCENT_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.STAR_STAR_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.AMP_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.PIPE_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.CARET_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.SHL_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.SHR_ASSIGN)
            expect(kinds).toContain(PhpTokenKind.KW_DECLARE)
            expect(kinds).toContain(PhpTokenKind.MAGIC_FILE)
            expect(kinds).toContain(PhpTokenKind.MAGIC_DIR)
            expect(kinds).toContain(PhpTokenKind.MAGIC_LINE)
            expect(kinds).toContain(PhpTokenKind.MAGIC_FUNCTION)
            expect(kinds).toContain(PhpTokenKind.MAGIC_CLASS)
            expect(kinds).toContain(PhpTokenKind.MAGIC_TRAIT)
            expect(kinds).toContain(PhpTokenKind.MAGIC_METHOD)
            expect(kinds).toContain(PhpTokenKind.MAGIC_NAMESPACE)
            expect(kinds).toContain(PhpTokenKind.MAGIC_PROPERTY)

            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("gaps.php", code))
            val binSingle = (program.statements[7] as PhpExprStmt).expr as PhpAssignExpr
            val strVal = binSingle.value as PhpStringLit
            expect(strVal.isBinary).toBe(true)
            expect(strVal.value).toBe("hi'")
        }

        it("strips single trailing newline after ?> and handles short echo tags and comment termination") {
            val code = "<div><?= \$x // comment ?>\n<p>hi</p>"
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("tpl.php", code))
            expect(program.statements.size).toBe(3)
            expect((program.statements[0] as PhpInlineHtmlStmt).value).toBe("<div>")
            val echoStmt = program.statements[1] as PhpEchoStmt
            expect(echoStmt.isShortTag).toBe(true)
            expect((program.statements[2] as PhpInlineHtmlStmt).value).toBe("<p>hi</p>")
        }

        it("respects shortOpenTag = false") {
            val code = "<? echo 1; ?>"
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("short.php", code), shortOpenTag = false)
            expect(program.statements.size).toBe(1)
            expect(program.statements[0] is PhpInlineHtmlStmt).toBe(true)
        }
    }

    describe("escapes and flexible heredoc/nowdoc") {
        it("decodes double-quoted escapes and strips PHP 7.3+ flexible heredoc/nowdoc indentation") {
            val code = """
                <?php
                ${'$'}s = "line1\n\t\x41\u{0042}";
                ${'$'}h = <<<EOT
                    hello
                    world
                    EOT;
                ${'$'}n = <<<'NOW'
                    raw \n text
                    NOW;
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("strings.php", code))
            val s = ((program.statements[0] as PhpExprStmt).expr as PhpAssignExpr).value as PhpStringLit
            expect(s.value).toBe("line1\n\tAB")
            val h = ((program.statements[1] as PhpExprStmt).expr as PhpAssignExpr).value as PhpStringLit
            expect(h.value).toBe("hello\nworld")
            val n = ((program.statements[2] as PhpExprStmt).expr as PhpAssignExpr).value as PhpStringLit
            expect(n.value).toBe("raw \\n text")
        }

        it("throws PhpParseException on invalid heredoc closing indentation") {
            val code = "<?php\n\$h = <<<EOT\n  bad\n    EOT;\n"
            var threw = false
            try {
                PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("bad_hd.php", code))
            } catch (e: PhpParseException) {
                threw = true
            }
            expect(threw).toBe(true)
        }
    }

    describe("PHP 8.1-8.5 declarations, hooks, pipe, traits, and canonical keys") {
        it("parses attributes, asymmetric visibility, property hooks, multi-item props/consts, DNF types, enums, trait adaptations, and pipe operator") {
            val code = """
                <?php
                use \App\Models\User;
                use const \App\Cfg\MAX_SIZE;
                #[Route('/users')]
                class UserService {
                    use TraitA, TraitB {
                        TraitA::foo insteadof TraitB;
                        TraitB::bar as protected baz;
                    }
                    public const A = 1, B = 2;
                    public int ${'$'}x = 1, ${'$'}y = 2;
                    public private(set) string ${'$'}name {
                        get => ${'$'}this->name;
                        set(string ${'$'}v) { ${'$'}this->name = ${'$'}v; }
                    }
                    public function handle((Foo&Bar)|null ${'$'}item): int {
                        return ${'$'}item |> normalize;
                    }
                }
                enum Status: string {
                    case Active = 'active';
                }
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("modern.php", code))

            val useClass = program.statements[0] as PhpUseStmt
            expect(useClass.canonicalKey).toBe("app\$\$models\$\$user")
            val useConst = program.statements[1] as PhpUseStmt
            expect(useConst.canonicalKey).toBe("app\$\$cfg\$\$MAX_SIZE")

            val cls = program.statements[2] as PhpClassDecl
            expect(cls.attributes.size).toBe(1)
            expect(cls.canonicalKey).toBe("userservice")

            val traitUse = cls.members[0] as PhpTraitUseMember
            expect(traitUse.adaptations.size).toBe(2)
            expect(traitUse.adaptations[0].isInsteadof).toBe(true)
            expect(traitUse.adaptations[1].aliasName).toBe("baz")

            val constDecl = cls.members[1] as PhpClassConstDecl
            expect(constDecl.items.size).toBe(2)

            val multiProp = cls.members[2] as PhpPropertyDecl
            expect(multiProp.items.size).toBe(2)
            expect(multiProp.items[0].name).toBe("x")
            expect(multiProp.items[1].name).toBe("y")

            val hookedProp = cls.members[3] as PhpPropertyDecl
            expect(hookedProp.setVisibility).toBe("private")
            expect(hookedProp.hooks.size).toBe(2)

            val method = cls.members[4] as PhpMethodDecl
            expect(method.params[0].name).toBe("item")
            val unionParam = method.params[0].type as PhpUnionTypeNode
            expect(unionParam.types[0] is PhpIntersectionTypeNode).toBe(true)
            val pipeExpr = ((method.body!!.first() as com.nexustools.knode.ast.php.compiler.PhpReturnStmt).value) as PhpPipeExpr
            expect((pipeExpr.right as PhpNameExpr).canonicalKey).toBe("normalize")

            val enumDecl = program.statements[3] as PhpEnumDecl
            expect(enumDecl.members.first() is PhpEnumCaseDecl).toBe(true)
        }

        it("halts lexing and parsing on __halt_compiler()") {
            val code = "<?php\n\$a = 1;\n__halt_compiler();\nRAW BINARY @@@ !!!"
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("halt.php", code))
            expect(program.statements.size).toBe(2)
            val halt = program.statements[1] as PhpHaltCompilerStmt
            expect(halt.dataOffset > 0).toBe(true)
        }

        it("throws PhpParseException on invalid legacy octal literal 089") {
            val code = "<?php\n\$x = 089;"
            var threw = false
            try {
                PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("octal.php", code))
            } catch (e: PhpParseException) {
                threw = true
            }
            expect(threw).toBe(true)
        }

        it("completes warm compiler parse throughput sanity check") {
            val snippet = "class C { public int \$a = 1; public function f(int \$x): int { return \$x + 1; } }\n"
            val doc = SourceDocument("bench.php", "<?php\n" + snippet.repeat(50))
            // Warmup
            PhpAstLanguagePlugin.parseCompilerAst(doc)
            val mark = TimeSource.Monotonic.markNow()
            repeat(10) {
                val p = PhpAstLanguagePlugin.parseCompilerAst(doc)
                expect(p.statements.size).toBe(50)
            }
            val elapsedMs = mark.elapsedNow().inWholeMilliseconds
            logger.debug("PhpCompilerParser warm 10x50-class parse: ${elapsedMs}ms")
            expect(elapsedMs >= 0L).toBe(true)
        }
    }

    describe("PHP 7.4-8.5 control-flow statements") {
        it("parses while, do-while, for, foreach, switch, try/catch/finally, throw, break, continue, global, static, unset, goto, label") {
            val code = """
                <?php
                while (${'$'}a) { break 1; }
                do { continue; } while (${'$'}b);
                for (${'$'}i = 0; ${'$'}i < 3; ${'$'}i++) { echo ${'$'}i; }
                foreach (${'$'}xs as ${'$'}k => &${'$'}v) { echo ${'$'}v; }
                switch (${'$'}a) { case 1: break; default: break; }
                try { throw ${'$'}e; } catch (RuntimeException|LogicException ${'$'}ex) { echo ${'$'}ex; } finally { echo 1; }
                global ${'$'}g;
                static ${'$'}s = 1;
                unset(${'$'}g, ${'$'}s);
                done:
                goto done;
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("cf.php", code))
            expect(program.statements[0] is PhpWhileStmt).toBe(true)
            expect((program.statements[0] as PhpWhileStmt).body[0] is PhpBreakStmt).toBe(true)
            expect(program.statements[1] is PhpDoWhileStmt).toBe(true)
            expect((program.statements[1] as PhpDoWhileStmt).body[0] is PhpContinueStmt).toBe(true)
            expect(program.statements[2] is PhpForStmt).toBe(true)
            expect(program.statements[3] is PhpForeachStmt).toBe(true)
            expect((program.statements[3] as PhpForeachStmt).byRef).toBe(true)
            expect(program.statements[4] is PhpSwitchStmt).toBe(true)
            expect((program.statements[4] as PhpSwitchStmt).cases.size).toBe(2)
            expect(program.statements[5] is PhpTryStmt).toBe(true)
            expect((program.statements[5] as PhpTryStmt).body[0] is PhpThrowStmt).toBe(true)
            expect((program.statements[5] as PhpTryStmt).catches[0].types.size).toBe(2)
            expect((program.statements[5] as PhpTryStmt).finallyBody != null).toBe(true)
            expect(program.statements[6] is PhpGlobalStmt).toBe(true)
            expect(program.statements[7] is PhpStaticVarStmt).toBe(true)
            expect(program.statements[8] is PhpUnsetStmt).toBe(true)
            expect(program.statements[9] is PhpLabelStmt).toBe(true)
            expect(program.statements[10] is PhpGotoStmt).toBe(true)
        }
    }

    describe("PHP 7.4-8.5 expressions, group use, and anonymous classes") {
        it("parses typed literals, magic constants, casts, silence, clone, print, instanceof, ternary, compound/ref assign") {
            val code = """
                <?php
                ${'$'}n = null;
                ${'$'}t = true;
                ${'$'}f = false;
                ${'$'}i = 42;
                ${'$'}fl = 3.14;
                ${'$'}m = __CLASS__;
                ${'$'}r =& ${'$'}i;
                ${'$'}i += 2;
                ${'$'}c = (int) ${'$'}fl;
                ${'$'}s = @${'$'}a;
                ${'$'}cl = clone ${'$'}obj;
                print ${'$'}i;
                ${'$'}io = ${'$'}obj instanceof Foo;
                ${'$'}ter = ${'$'}t ? 1 : 2;
                ${'$'}elv = ${'$'}n ?: 3;
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("exprs1.php", code))
            expect(((program.statements[0] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpNullLit).toBe(true)
            expect((((program.statements[1] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpBoolLit).value).toBe(true)
            expect((((program.statements[2] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpBoolLit).value).toBe(false)
            expect(((program.statements[3] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpIntLit).toBe(true)
            expect(((program.statements[4] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpFloatLit).toBe(true)
            expect(((program.statements[5] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpMagicConstExpr).toBe(true)
            expect((program.statements[6] as PhpExprStmt).expr is com.nexustools.knode.ast.php.compiler.PhpAssignRefExpr).toBe(true)
            expect((program.statements[7] as PhpExprStmt).expr is com.nexustools.knode.ast.php.compiler.PhpCompoundAssignExpr).toBe(true)
            expect((((program.statements[8] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpCastExpr).castType).toBe("int")
            expect(((program.statements[9] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpSilenceExpr).toBe(true)
            expect(((program.statements[10] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpCloneExpr).toBe(true)
            expect((program.statements[11] as PhpExprStmt).expr is com.nexustools.knode.ast.php.compiler.PhpPrintExpr).toBe(true)
            expect(((program.statements[12] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpInstanceofExpr).toBe(true)
            val ter = ((program.statements[13] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpTernaryExpr
            expect(ter.thenBranch != null).toBe(true)
            val elv = ((program.statements[14] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpTernaryExpr
            expect(elv.thenBranch == null).toBe(true)
        }

        it("parses postfix access, calls, nullsafe, static, closures, arrow fns, match, builtins, yield, throw expr, group use, and anonymous classes") {
            val code = """
                <?php
                use App\Models\{User, Role as R, function helper, const MAX};
                ${'$'}dim = ${'$'}arr[0];
                ${'$'}mc = ${'$'}obj->run(1);
                ${'$'}nmc = ${'$'}obj?->run(1);
                ${'$'}np = ${'$'}obj?->name;
                ${'$'}sc = Foo::make(1);
                ${'$'}sp = Foo::${'$'}count;
                ${'$'}cc = Foo::BAR;
                ${'$'}af = fn(int ${'$'}x): int => ${'$'}x + 1;
                ${'$'}cl = function (${'$'}x) use (&${'$'}y): int { return ${'$'}x; };
                ${'$'}mt = match (${'$'}x) { 1, 2 => 'a', default => 'b' };
                ${'$'}em = empty(${'$'}x);
                ${'$'}is = isset(${'$'}x, ${'$'}y);
                ${'$'}ev = eval(${'$'}code);
                ${'$'}ex = exit(0);
                ${'$'}inc = require_once 'a.php';
                list(${'$'}a, , ${'$'}b) = ${'$'}arr;
                ${'$'}vv = ${'$'}${'$'}name;
                ${'$'}th = ${'$'}x ?? throw ${'$'}e;
                function gen() { yield 1 => 2; yield from ${'$'}other; }
                ${'$'}anon = new class(1) extends Base implements Iface { public int ${'$'}p = 1; };
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("exprs2.php", code))
            val grpUse = program.statements[0] as PhpUseStmt
            expect(grpUse.aliases.size).toBe(4)
            expect(grpUse.aliases[1].alias).toBe("R")
            expect(grpUse.aliases[2].useKind).toBe("function")
            expect(grpUse.aliases[3].useKind).toBe("const")

            expect(((program.statements[1] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpArrayDimFetchExpr).toBe(true)
            expect(((program.statements[2] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpMethodCallExpr).toBe(true)
            expect(((program.statements[3] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpNullsafeMethodCallExpr).toBe(true)
            expect(((program.statements[4] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpNullsafePropertyFetchExpr).toBe(true)
            expect(((program.statements[5] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpStaticCallExpr).toBe(true)
            expect(((program.statements[6] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpStaticPropertyFetchExpr).toBe(true)
            expect(((program.statements[7] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpClassConstFetchExpr).toBe(true)
            expect(((program.statements[8] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpArrowFunctionExpr).toBe(true)
            val cl = ((program.statements[9] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpClosureExpr
            expect(cl.uses.size).toBe(1)
            expect(cl.uses[0].byRef).toBe(true)
            val mt = ((program.statements[10] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpMatchExpr
            expect(mt.arms.size).toBe(2)
            expect(((program.statements[11] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpEmptyExpr).toBe(true)
            expect(((program.statements[12] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpIssetExpr).toBe(true)
            expect(((program.statements[13] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpEvalExpr).toBe(true)
            expect(((program.statements[14] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpExitExpr).toBe(true)
            expect(((program.statements[15] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpIncludeExpr).toBe(true)
            expect(((program.statements[16] as PhpExprStmt).expr as PhpAssignExpr).target is com.nexustools.knode.ast.php.compiler.PhpListExpr).toBe(true)
            expect(((program.statements[17] as PhpExprStmt).expr as PhpAssignExpr).value is com.nexustools.knode.ast.php.compiler.PhpVariableVariableExpr).toBe(true)
            val binThrow = ((program.statements[18] as PhpExprStmt).expr as PhpAssignExpr).value as PhpBinaryExpr
            expect(binThrow.right is com.nexustools.knode.ast.php.compiler.PhpThrowExpr).toBe(true)
            val gen = program.statements[19] as com.nexustools.knode.ast.php.compiler.PhpFunctionDecl
            expect((gen.body[0] as PhpExprStmt).expr is com.nexustools.knode.ast.php.compiler.PhpYieldExpr).toBe(true)
            expect((gen.body[1] as PhpExprStmt).expr is com.nexustools.knode.ast.php.compiler.PhpYieldFromExpr).toBe(true)
            val anonNew = ((program.statements[20] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpNewExpr
            expect(anonNew.anonymousClass != null).toBe(true)
            expect(anonNew.anonymousClass!!.extendsName).toBe("Base")
            expect(anonNew.anonymousClass!!.implementsNames.size).toBe(1)
        }

        it("parses unbraced namespace bodies, first-class callables, attributed static fn/closure, ref array/list, and implicit semicolon before close tag") {
            val code = """
                <?php
                namespace App\First;
                ${'$'}f = foo(...);
                ${'$'}s = #[Attr] static fn(int ${'$'}x) => ${'$'}x;
                ${'$'}c = #[Attr] static function (${'$'}y) { return ${'$'}y; };
                ${'$'}a = [&${'$'}x];
                list(&${'$'}p, &${'$'}q) = ${'$'}a;
                echo ${'$'}p ?>
                <?php
                namespace App\Second;
                return ${'$'}q ?>
            """.trimIndent()
            val program = PhpAstLanguagePlugin.parseCompilerAst(SourceDocument("fixes.php", code))
            expect(program.statements.size).toBe(2)

            val ns1 = program.statements[0] as com.nexustools.knode.ast.php.compiler.PhpNamespaceStmt
            expect(ns1.name).toBe("App\\First")
            expect(ns1.body != null).toBe(true)
            expect(ns1.body!!.size).toBe(6)
            val fCall = ((ns1.body!![0] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpCallExpr
            expect(fCall.arguments.size).toBe(1)
            expect(fCall.arguments[0].isUnpacked).toBe(true)
            expect((ns1.body!![1] as PhpExprStmt).expr is PhpAssignExpr).toBe(true)
            val staticFn = ((ns1.body!![1] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpArrowFunctionExpr
            expect(staticFn.isStatic).toBe(true)
            expect(staticFn.params[0].name).toBe("x")
            val staticCl = ((ns1.body!![2] as PhpExprStmt).expr as PhpAssignExpr).value as com.nexustools.knode.ast.php.compiler.PhpClosureExpr
            expect(staticCl.isStatic).toBe(true)
            expect(staticCl.params[0].name).toBe("y")
            expect(ns1.body!![5] is PhpEchoStmt).toBe(true)

            val ns2 = program.statements[1] as com.nexustools.knode.ast.php.compiler.PhpNamespaceStmt
            expect(ns2.name).toBe("App\\Second")
            expect(ns2.body != null).toBe(true)
            expect(ns2.body!!.size).toBe(1)
            expect(ns2.body!![0] is com.nexustools.knode.ast.php.compiler.PhpReturnStmt).toBe(true)
        }
    }
}
