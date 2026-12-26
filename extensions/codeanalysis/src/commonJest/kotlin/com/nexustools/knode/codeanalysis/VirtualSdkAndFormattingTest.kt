package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val virtualSdkAndFormattingSuite: JestSuiteNode = jestSuite("VirtualSdkAndFormatting") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    it("mounts, lists, and unmounts virtual SDKs with sdk:/// URIs") {
        val workspace = AnalysisWorkspace()
        val mount = workspace.mountVirtualSdk(
            sdkId = "knode-stdlib",
            files = mapOf(
                "com/example/Greeting.kt" to "package com.example\nclass Greeting { fun hello(): String = \"hi\" }\n"
            )
        )
        expect(mount.sdkId).toBe("knode-stdlib")
        expect(mount.fileUris.size).toBe(1)
        val uri = mount.fileUris.first()
        expect(uri).toBe("sdk:///knode-stdlib/com/example/Greeting.kt")
        expect(workspace.isVirtualSdkUri(uri)).toBe(true)
        expect(workspace.isVirtualSdkUri("/workspace/Main.kt")).toBe(false)
        expect(workspace.listVirtualSdks().size).toBe(1)
        expect(workspace.snapshot(uri) != null).toBe(true)

        var threwReadOnly = false
        try {
            workspace.openDocument(uri, "modified")
        } catch (ex: CodeAnalysisException) {
            threwReadOnly = ex.code == "CA_READ_ONLY_SDK"
        }
        expect(threwReadOnly).toBe(true)

        expect(workspace.unmountVirtualSdk("knode-stdlib")).toBe(true)
        expect(workspace.unmountVirtualSdk("knode-stdlib")).toBe(false)
        expect(workspace.listVirtualSdks().size).toBe(0)
        expect(workspace.snapshot(uri) == null).toBe(true)
    }

    it("suppresses lint diagnostics for virtual SDK documents") {
        val service = CodeAnalysisService()
        val mount = service.workspace.mountVirtualSdk(
            sdkId = "broken-sdk",
            files = mapOf("Bad.kt" to "fun broken( { invalid syntax }")
        )
        val sdkUri = mount.fileUris.first()
        service.refreshIndex(force = true)

        expect(service.lintEngine.lintFile(sdkUri).isEmpty()).toBe(true)
        expect(service.workspaceDiagnostics().containsKey(sdkUri)).toBe(false)
    }

    it("formats brace-delimited documents and ranges") {
        val service = CodeAnalysisService()
        val raw = "class Demo {   \nfun greet(): String {\nreturn \"hi\"  \n}\n}"
        service.openDocument("/project/Demo.kt", raw, "kotlin")

        val docEdits = service.formatDocument("/project/Demo.kt", CodeFormatOptions(tabSize = 2, insertSpaces = true))
        expect(docEdits.size).toBe(1)
        val formatted = docEdits.first().newText
        expect(formatted.contains("  fun greet(): String {")).toBe(true)
        expect(formatted.contains("    return \"hi\"")).toBe(true)
        expect(formatted.endsWith("\n")).toBe(true)

        val lineStart = raw.indexOf("return")
        val lineEnd = lineStart + "return \"hi\"  ".length
        val rangeEdits = service.formatRange(
            "/project/Demo.kt",
            TextRange.of(lineStart, lineEnd),
            CodeFormatOptions(tabSize = 2, insertSpaces = true)
        )
        expect(rangeEdits.size).toBe(1)
        expect(rangeEdits.first().newText).toBe("    return \"hi\"")
    }

    it("formats Python documents using tabSize normalization") {
        val formatter = DefaultBlockCodeFormatter()
        val raw = "def greet():   \n    return \"hi\"   "
        val edits = formatter.formatDocument("/project/app.py", raw, CodeFormatOptions(tabSize = 2, insertSpaces = true))
        expect(edits.size).toBe(1)
        expect(edits.first().newText).toBe("def greet():\n    return \"hi\"\n")
    }
}
