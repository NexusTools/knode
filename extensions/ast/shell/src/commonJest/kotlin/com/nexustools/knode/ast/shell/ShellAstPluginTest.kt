package com.nexustools.knode.ast.shell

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
val shellAstPluginSuite: JestSuiteNode = jestSuite("ShellAstLanguagePlugin") {
    describe("Registry and Layer 0 Shell lexing") {
        it("registers and resolves sh, bash, zsh, ps1, psm1, and dotfiles") {
            AstLanguageRegistry.clear()
            try {
                ShellAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.SHELL)?.displayName).toBe("Shell")
                expect(AstLanguageRegistry.findByExtension("sh")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByExtension("bash")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByExtension("zsh")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByExtension("ps1")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByExtension("psm1")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByPath("/home/user/.zshrc")?.id).toBe(AstLanguageId.SHELL)
                expect(AstLanguageRegistry.findByMimeType("application/x-powershell")?.id).toBe(AstLanguageId.SHELL)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tracks heredoc state across tokenizeLineRange") {
            val sh = "cat <<'EOF'\nline 1\nEOF\necho done"
            val doc = SourceDocument("heredoc.sh", sh)
            val l0 = ShellAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(ShellLexer.MODE_HEREDOC)
            expect(l0.endState.delimiter).toBe("EOF")
            val l1 = ShellAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.tokens.kindAt(0)).toBe(ShellTokenKind.HEREDOC_BODY)
            val l2 = ShellAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.tokens.kindAt(0)).toBe(ShellTokenKind.HEREDOC_END)
            expect(l2.endState.primaryMode).toBe(ShellLexer.MODE_NORMAL)
        }
    }

    describe("POSIX, Bash, Zsh, and PowerShell parsing") {
        it("parses pipelines, redirections, subshells, heredocs, functions, and control flow") {
            val script = """
                #!/usr/bin/env bash
                source ./env.sh
                export APP_ENV="prod"
                readonly MAX_RETRIES=3

                build_app() {
                  local target=${'$'}{1:-release}
                  echo "Building ${'$'}target" 2>&1 | tee build.log
                  out=$(uname -s)
                  if [ "${'$'}out" = "Linux" ]; then
                    for item in a b; do
                      echo "${'$'}item"
                    done
                  fi
                  case "${'$'}target" in
                    release) echo "rel" ;;
                  esac
                }

                cat <<EOF
                hello heredoc
                EOF
            """.trimIndent()

            val doc = SourceDocument("deploy.bash", script)
            val result = ShellAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST, collectComments = true)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val structure = ShellAstLanguagePlugin.extractStructure(result)
            expect(structure.imports.any { it.specifier == "./env.sh" }).toBe(true)
            expect(structure.exports.any { it.name == "APP_ENV" }).toBe(true)

            val fnSym = structure.outlineSymbols.firstOrNull { it.kind == AstOutlineSymbolKind.FUNCTION }
            expect(fnSym).toBeNotNull()
            expect(fnSym!!.name).toBe("build_app")
            expect(structure.outlineSymbols.any { it.name == "MAX_RETRIES" && it.kind == AstOutlineSymbolKind.CONSTANT }).toBe(true)
            expect(structure.foldingRanges.size >= 4).toBe(true)

            val heredocs = result.program!!.children.filterIsInstance<ShellAstNode.HeredocNode>()
            expect(heredocs).toHaveLength(1)
            expect(heredocs[0].content).toBe("hello heredoc")
        }

        it("parses PowerShell scripts with block comments, env vars, functions, and Import-Module") {
            val ps = """
                <#
                  PowerShell module script
                #>
                Import-Module Az.Accounts
                ${'$'}env:KNODE_MODE = 'fast'

                function Get-BuildInfo(${'$'}Name, ${'$'}Tag) {
                  if (${'$'}Name -eq 'knode') {
                    Write-Output "${'$'}env:KNODE_MODE:${'$'}Name"
                  }
                }

                Export-ModuleMember -Function Get-BuildInfo
            """.trimIndent()

            val doc = SourceDocument("build.psm1", ps)
            val result = ShellAstLanguagePlugin.parse(
                doc,
                AstParseOptions(collectComments = true)
            )
            expect(result.hasErrors).toBe(false)
            val structure = result.structuralInfo
            expect(structure.imports.any { it.specifier == "Az.Accounts" }).toBe(true)
            expect(structure.exports.any { it.name == "Get-BuildInfo" }).toBe(true)
            val fn = structure.outlineSymbols.first { it.kind == AstOutlineSymbolKind.FUNCTION }
            expect(fn.name).toBe("Get-BuildInfo")
            expect(fn.detail).toBe("(\$Name, \$Tag)")
        }
    }

    describe("Error recovery and incremental edits") {
        it("reports unclosed control blocks, unclosed subshells, and unterminated quotes") {
            val broken = """
                if true; then
                  echo "unterminated
                echo $(sub
            """.trimIndent()
            val result = ShellAstLanguagePlugin.parse(SourceDocument("broken.sh", broken))
            expect(result.hasErrors).toBe(true)
            expect(result.diagnostics.any { it.code == "SHELL_UNTERMINATED_STRING" }).toBe(true)
            expect(result.diagnostics.any { it.code == "SHELL_UNCLOSED_IF" }).toBe(true)
        }

        it("updates Shell AST and TextRanges across incremental edits") {
            val initial = "FOO=1\nbar() {\n  echo hi\n}"
            val session = ShellAstLanguagePlugin.createIncrementalSession(
                SourceDocument("run.sh", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val off = initial.indexOf("1")
            val updated = session.applyEdit(AstIncrementalEdit(off, off + 1, "12345"))
            val fresh = ShellAstLanguagePlugin.parse(
                SourceDocument("run.sh", "FOO=12345\nbar() {\n  echo hi\n}"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            val uFn = updated.structuralInfo.outlineSymbols[1]
            val fFn = fresh.structuralInfo.outlineSymbols[1]
            expect(uFn.range.packed).toBe(fFn.range.packed)
            expect(uFn.selectionRange).toEqual(fFn.selectionRange)
        }
    }
}
