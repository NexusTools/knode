package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeExtensionsConfig
import com.nexustools.knode.gradle.KNodeTargetScope

/**
 * Built-in `ServiceLoader`-registered [KNodeExtensionContributor] for `:extensions:ast:*`.
 *
 * Emits static `AstLanguagePlugin.register()` calls into `KNodeGeneratedBootstrap` for every
 * enabled `:extensions:ast:<lang>` language module.
 */
open class KNodeAstExtensionContributor : KNodeExtensionContributor {

    override val id: String = "ast"

    override val triggerModulePaths: Set<String> = buildSet {
        add(KNodeExtensionsConfig.MODULE_AST_COMMON)
        for ((modulePath, _) in LANGUAGE_PLUGIN_REGISTRARS) {
            add(modulePath)
        }
    }

    override fun providerInstallerCalls(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        val calls = mutableListOf<String>()
        for ((modulePath, registrarCall) in LANGUAGE_PLUGIN_REGISTRARS) {
            if (modulePath in active) {
                calls.add(registrarCall)
            }
        }
        return calls
    }

    companion object {
        private val LANGUAGE_PLUGIN_REGISTRARS: List<Pair<String, String>> = listOf(
            KNodeExtensionsConfig.MODULE_AST_KOTLIN to "com.nexustools.knode.ast.kotlin.KotlinAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_JAVA to "com.nexustools.knode.ast.java.JavaAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_JAVASCRIPT to "com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_TYPESCRIPT to "com.nexustools.knode.ast.typescript.TypeScriptAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_PHP to "com.nexustools.knode.ast.php.PhpAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_SWIFT to "com.nexustools.knode.ast.swift.SwiftAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_PYTHON to "com.nexustools.knode.ast.python.PythonAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_C to "com.nexustools.knode.ast.c.CAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_CPP to "com.nexustools.knode.ast.cpp.CppAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_OBJC to "com.nexustools.knode.ast.objc.ObjCAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_CSHARP to "com.nexustools.knode.ast.csharp.CSharpAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_RUST to "com.nexustools.knode.ast.rust.RustAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_GO to "com.nexustools.knode.ast.go.GoAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_DART to "com.nexustools.knode.ast.dart.DartAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_RUBY to "com.nexustools.knode.ast.ruby.RubyAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_SQL to "com.nexustools.knode.ast.sql.SqlAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_HTML to "com.nexustools.knode.ast.html.HtmlAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_CSS to "com.nexustools.knode.ast.css.CssAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_JSON to "com.nexustools.knode.ast.json.JsonAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_YAML to "com.nexustools.knode.ast.yaml.YamlAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_TOML to "com.nexustools.knode.ast.toml.TomlAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_MARKDOWN to "com.nexustools.knode.ast.markdown.MarkdownAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_SHELL to "com.nexustools.knode.ast.shell.ShellAstLanguagePlugin.register()",
            KNodeExtensionsConfig.MODULE_AST_GLSL to "com.nexustools.knode.ast.glsl.GlslAstLanguagePlugin.register()"
        )
    }
}
