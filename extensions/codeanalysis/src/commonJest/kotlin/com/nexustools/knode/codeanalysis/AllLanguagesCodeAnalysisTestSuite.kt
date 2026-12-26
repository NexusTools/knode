package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val allLanguagesCodeAnalysisSuite: JestSuiteNode = jestSuite("All24LanguagesCodeAnalysis") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    describe("CodeAnalysisService end-to-end verification across all 24 AST languages") {
        val samples: List<Triple<String, String, String>> = listOf(
            Triple(
                AstLanguageId.KOTLIN,
                "src/app.kt",
                """
                    /** Greets a user. */
                    fun greetUser(name: String): String {
                        val prefix = "Hi "
                        return prefix
                    }
                    fun main() {
                        greetUser("Ada")
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.JAVA,
                "src/App.java",
                """
                    public class App {
                        public int computeSum(int a, int b) {
                            return a;
                        }
                        public void run() {
                            computeSum(1, 2);
                        }
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.JAVASCRIPT,
                "src/app.js",
                """
                    function formatLabel(title) {
                        const prefix = "Label: ";
                        return prefix;
                    }
                    formatLabel("Home");
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.TYPESCRIPT,
                "src/app.ts",
                """
                    export function buildGreeting(name: string): string {
                        const msg: string = name;
                        return msg;
                    }
                    buildGreeting("KNode");
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.PHP,
                "src/app.php",
                """
                    <?php
                    function formatTitle(string ${'$'}title): string {
                        return ${'$'}title;
                    }
                    formatTitle("Dashboard");
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.SWIFT,
                "src/App.swift",
                """
                    func computeTotal(count: Int) -> Int {
                        return count
                    }
                    let result = computeTotal(count: 3)
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.PYTHON,
                "src/app.py",
                """
                    def double_value(value: int) -> int:
                        return value

                    output = double_value(5)
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.C,
                "src/app.c",
                """
                    int add_numbers(int a, int b) {
                        return a;
                    }
                    int main(void) {
                        return add_numbers(1, 2);
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.CPP,
                "src/app.cpp",
                """
                    int squareValue(int x) {
                        return x;
                    }
                    int runDemo() {
                        return squareValue(4);
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.OBJC,
                "src/App.m",
                """
                    @interface Greeter : NSObject
                    - (void)sayHello;
                    @end
                    @implementation Greeter
                    - (void)sayHello {
                    }
                    @end
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.CSHARP,
                "src/App.cs",
                """
                    public class Calculator {
                        public int Add(int x, int y) {
                            return x;
                        }
                        public int Run() {
                            return Add(3, 4);
                        }
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.RUST,
                "src/lib.rs",
                """
                    pub fn helper_fn(x: i32) -> i32 {
                        x
                    }
                    pub fn run_all() -> i32 {
                        helper_fn(10)
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.GO,
                "src/main.go",
                """
                    package main
                    func computeMetric(valNum int) int {
                        return valNum
                    }
                    func main() {
                        computeMetric(7)
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.DART,
                "src/main.dart",
                """
                    int tripleValue(int n) {
                        return n;
                    }
                    void main() {
                        tripleValue(3);
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.RUBY,
                "src/app.rb",
                """
                    def greet_person(name)
                        puts name
                    end
                    greet_person("Ruby")
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.SQL,
                "db/schema.sql",
                """
                    CREATE TABLE accounts (
                        id INT PRIMARY KEY,
                        email TEXT NOT NULL
                    );
                    SELECT email FROM accounts;
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.HTML,
                "web/index.html",
                """
                    <html>
                    <body>
                        <div id="appRoot">Hello</div>
                    </body>
                    </html>
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.CSS,
                "styles/theme.css",
                """
                    :root {
                        --accent-color: #3366ff;
                    }
                    .button {
                        color: var(--accent-color);
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.JSON,
                "config/app.json",
                """
                    {
                        "service": {
                            "port": 8080
                        }
                    }
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.YAML,
                "config/app.yaml",
                """
                    defaults: &base_cfg
                      timeout: 30
                    production:
                      <<: *base_cfg
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.TOML,
                "config/app.toml",
                """
                    [server]
                    port = 9090
                    [database]
                    host = "localhost"
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.MARKDOWN,
                "docs/README.md",
                """
                    # Overview
                    Jump to [Overview](#overview).
                    ## Architecture
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.SHELL,
                "scripts/build.sh",
                """
                    BUILD_TAG=v1
                    run_build() {
                        echo ${'$'}BUILD_TAG
                    }
                    run_build
                """.trimIndent()
            ),
            Triple(
                AstLanguageId.GLSL,
                "shaders/basic.glsl",
                """
                    #version 450
                    struct Light {
                        vec3 pos;
                    };
                    uniform Light uLight;
                    vec3 computeLight(Light l) {
                        return l.pos;
                    }
                    void main() {
                        computeLight(uLight);
                    }
                """.trimIndent()
            )
        )

        val targetsByLang = mapOf(
            AstLanguageId.KOTLIN to ("greetUser" to true),
            AstLanguageId.JAVA to ("computeSum" to true),
            AstLanguageId.JAVASCRIPT to ("formatLabel" to true),
            AstLanguageId.TYPESCRIPT to ("buildGreeting" to true),
            AstLanguageId.PHP to ("formatTitle" to true),
            AstLanguageId.SWIFT to ("computeTotal" to true),
            AstLanguageId.PYTHON to ("double_value" to true),
            AstLanguageId.C to ("add_numbers" to true),
            AstLanguageId.CPP to ("squareValue" to true),
            AstLanguageId.OBJC to ("sayHello" to false),
            AstLanguageId.CSHARP to ("Add" to true),
            AstLanguageId.RUST to ("helper_fn" to true),
            AstLanguageId.GO to ("computeMetric" to true),
            AstLanguageId.DART to ("tripleValue" to true),
            AstLanguageId.RUBY to ("greet_person" to true),
            AstLanguageId.SQL to ("accounts" to true),
            AstLanguageId.HTML to ("appRoot" to false),
            AstLanguageId.CSS to ("--accent-color" to true),
            AstLanguageId.JSON to ("port" to false),
            AstLanguageId.YAML to ("base_cfg" to true),
            AstLanguageId.TOML to ("server" to false),
            AstLanguageId.MARKDOWN to ("#overview" to false),
            AstLanguageId.SHELL to ("run_build" to true),
            AstLanguageId.GLSL to ("computeLight" to true)
        )

        it("registers all 24 AST plugins and verifies symbols, definitionAt, referencesAt, hoverAt, and completionsAt for each") {
            expect(AstLanguageRegistry.allPlugins().size).toBe(24)
            expect(samples.size).toBe(24)

            for ((langId, uri, code) in samples) {
                val service = CodeAnalysisService()
                val doc = service.openDocument(uri, code, langId)
                expect(doc.languageId).toBe(langId)

                val docSymbols = service.documentSymbols(uri)
                expect(docSymbols.size).toBeGreaterThan(0)

                val (targetToken, hasSecondOccurrence) = targetsByLang.getValue(langId)
                val firstIdx = code.indexOf(targetToken)
                expect(firstIdx).toBeGreaterThanOrEqual(0)

                val probeOffset = if (hasSecondOccurrence) {
                    val secondIdx = code.lastIndexOf(targetToken)
                    expect(secondIdx).toBeGreaterThan(firstIdx)
                    secondIdx + 1
                } else {
                    firstIdx + 1
                }

                val defs = service.definitionAt(uri, probeOffset)
                expect(defs.size).toBeGreaterThan(0)
                expect(defs.first().uri).toBe(uri)

                val refs = service.referencesAt(uri, probeOffset, includeDeclaration = true)
                expect(refs.size).toBeGreaterThan(0)
                if (hasSecondOccurrence) {
                    expect(refs.size).toBeGreaterThanOrEqual(2)
                }

                val hover = service.hoverAt(uri, probeOffset)
                expect(hover).toBeNotNull()
                expect(hover!!.contents.length).toBeGreaterThan(0)

                val completions = service.completionsAt(uri, code.length)
                expect(completions.size).toBeGreaterThan(0)
            }
        }
    }
}
