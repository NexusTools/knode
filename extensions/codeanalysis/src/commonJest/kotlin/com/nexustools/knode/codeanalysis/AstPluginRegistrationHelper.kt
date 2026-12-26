package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.c.CAstLanguagePlugin
import com.nexustools.knode.ast.cpp.CppAstLanguagePlugin
import com.nexustools.knode.ast.csharp.CSharpAstLanguagePlugin
import com.nexustools.knode.ast.css.CssAstLanguagePlugin
import com.nexustools.knode.ast.dart.DartAstLanguagePlugin
import com.nexustools.knode.ast.glsl.GlslAstLanguagePlugin
import com.nexustools.knode.ast.go.GoAstLanguagePlugin
import com.nexustools.knode.ast.html.HtmlAstLanguagePlugin
import com.nexustools.knode.ast.java.JavaAstLanguagePlugin
import com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin
import com.nexustools.knode.ast.json.JsonAstLanguagePlugin
import com.nexustools.knode.ast.kotlin.KotlinAstLanguagePlugin
import com.nexustools.knode.ast.markdown.MarkdownAstLanguagePlugin
import com.nexustools.knode.ast.objc.ObjCAstLanguagePlugin
import com.nexustools.knode.ast.php.PhpAstLanguagePlugin
import com.nexustools.knode.ast.python.PythonAstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.ruby.RubyAstLanguagePlugin
import com.nexustools.knode.ast.rust.RustAstLanguagePlugin
import com.nexustools.knode.ast.shell.ShellAstLanguagePlugin
import com.nexustools.knode.ast.sql.SqlAstLanguagePlugin
import com.nexustools.knode.ast.swift.SwiftAstLanguagePlugin
import com.nexustools.knode.ast.toml.TomlAstLanguagePlugin
import com.nexustools.knode.ast.typescript.TypeScriptAstLanguagePlugin
import com.nexustools.knode.ast.yaml.YamlAstLanguagePlugin

internal object AstPluginRegistrationHelper {
    fun registerAll24() {
        AstLanguageRegistry.clear()
        KotlinAstLanguagePlugin.register()
        JavaAstLanguagePlugin.register()
        JavaScriptAstLanguagePlugin.register()
        TypeScriptAstLanguagePlugin.register()
        PhpAstLanguagePlugin.register()
        SwiftAstLanguagePlugin.register()
        PythonAstLanguagePlugin.register()
        CAstLanguagePlugin.register()
        CppAstLanguagePlugin.register()
        ObjCAstLanguagePlugin.register()
        CSharpAstLanguagePlugin.register()
        RustAstLanguagePlugin.register()
        GoAstLanguagePlugin.register()
        DartAstLanguagePlugin.register()
        RubyAstLanguagePlugin.register()
        SqlAstLanguagePlugin.register()
        HtmlAstLanguagePlugin.register()
        CssAstLanguagePlugin.register()
        JsonAstLanguagePlugin.register()
        YamlAstLanguagePlugin.register()
        TomlAstLanguagePlugin.register()
        MarkdownAstLanguagePlugin.register()
        ShellAstLanguagePlugin.register()
        GlslAstLanguagePlugin.register()
    }
}
