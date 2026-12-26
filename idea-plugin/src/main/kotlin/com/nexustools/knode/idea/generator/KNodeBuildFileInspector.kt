package com.nexustools.knode.idea.generator

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeTargetBackend

/**
 * Parses and safely updates `knode { backends { ... } modules { ... } extensions { ... } }`
 * blocks inside existing `build.gradle.kts` files without disturbing custom build logic.
 */
open class KNodeBuildFileInspector(
    protected open val scriptGenerator: KNodeGradleScriptGenerator = KNodeGradleScriptGenerator()
) {
    /**
     * Inspects raw Kotlin Gradle DSL text and returns parsed backends, modules, extensions, and app metadata.
     */
    open fun inspect(buildScriptContent: String): KNodeBuildInspectionResult {
        val hasKNodePlugin = buildScriptContent.contains("com.nexustools.knode") ||
            Regex("""\bknode\s*\{""").containsMatchIn(buildScriptContent)

        val knodeBlock = extractBraceBlock(buildScriptContent, "knode")
        val source = knodeBlock?.content ?: buildScriptContent

        val backendsBlock = extractBraceBlock(source, "backends")
        val backends = linkedSetOf<KNodeTargetBackend>()
        if (backendsBlock != null) {
            for (line in backendsBlock.content.lines()) {
                val trimmed = line.substringBefore("//").trim()
                if (trimmed.isEmpty()) continue
                when {
                    trimmed.startsWith("allServer()") -> backends.addAll(KNodeTargetBackend.serverDefaults())
                    trimmed.startsWith("all()") -> backends.addAll(KNodeTargetBackend.allTargets())
                    trimmed.startsWith("desktop()") -> backends.addAll(listOf(
                        KNodeTargetBackend.WINDOWS, KNodeTargetBackend.MACOS, KNodeTargetBackend.LINUX
                    ))
                    trimmed.startsWith("mobile()") -> backends.addAll(KNodeTargetBackend.mobileDefaults())
                    else -> KNodeTargetBackend.findByDslCall(trimmed)?.let { backends.add(it) }
                }
            }
        }

        val modulesBlock = extractBraceBlock(source, "modules")
        val modules = linkedSetOf<String>()
        var lazyLoadModules = false
        if (modulesBlock != null) {
            for (line in modulesBlock.content.lines()) {
                val trimmed = line.substringBefore("//").trim()
                if (trimmed.isEmpty()) continue
                val lazyMatch = Regex("""^lazyLoadModules\s*=\s*(true|false)""").find(trimmed)
                if (lazyMatch != null) {
                    lazyLoadModules = lazyMatch.groupValues[1] == "true"
                    continue
                }
                val callMatch = Regex("""^([A-Za-z0-9_]+)\(\s*\)$""").find(trimmed)
                if (callMatch != null && callMatch.groupValues[1] != "all") {
                    modules.add(callMatch.groupValues[1])
                } else {
                    val modulesVararg = Regex("""^modules\((.+)\)$""").find(trimmed)
                    if (modulesVararg != null) {
                        Regex(""""([^"]+)"""").findAll(modulesVararg.groupValues[1]).forEach { m ->
                            modules.add(m.groupValues[1])
                        }
                    }
                }
            }
        }

        val extensionsBlock = extractBraceBlock(source, "extensions")
        val extensions = linkedSetOf<KNodeExtensionModule>()
        if (extensionsBlock != null) {
            for (line in extensionsBlock.content.lines()) {
                val trimmed = line.substringBefore("//").trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith("all()")) {
                    extensions.addAll(KNodeExtensionModule.values())
                    continue
                }
                if (trimmed.startsWith("aitoolingAllProviders()")) {
                    extensions.add(KNodeExtensionModule.AITOOLING_COMMON)
                    extensions.add(KNodeExtensionModule.AITOOLING_OPENAI)
                    extensions.add(KNodeExtensionModule.AITOOLING_CLAUDE)
                    extensions.add(KNodeExtensionModule.AITOOLING_GEMINI)
                    extensions.add(KNodeExtensionModule.AITOOLING_GROK)
                    extensions.add(KNodeExtensionModule.AITOOLING_LMSTUDIO)
                    extensions.add(KNodeExtensionModule.AITOOLING_ANTIGRAVITY)
                    extensions.add(KNodeExtensionModule.AITOOLING_COPILOT)
                    continue
                }
                for (ext in KNodeExtensionModule.values()) {
                    if (trimmed.startsWith(ext.gradleDslCall) || trimmed.startsWith("${ext.id}(")) {
                        extensions.add(ext)
                    }
                }
                val mailMatch = Regex("""^mail\((.*)\)$""").find(trimmed)
                if (mailMatch != null) {
                    val args = mailMatch.groupValues[1]
                    if (!args.contains("smtp = false")) extensions.add(KNodeExtensionModule.MAIL_SMTP)
                    if (args.contains("imap = true")) extensions.add(KNodeExtensionModule.MAIL_IMAP)
                    if (args.contains("pop3 = true")) extensions.add(KNodeExtensionModule.MAIL_POP3)
                }
            }
        }

        val appBlock = extractBraceBlock(source, "app")?.content.orEmpty()
        val appId = extractStringProperty(appBlock, "appId")
        val appName = extractStringProperty(appBlock, "appName")
        val appVersion = extractStringProperty(appBlock, "appVersion")
        val baseName = extractStringProperty(appBlock, "baseName")

        return KNodeBuildInspectionResult(
            isKNodeProject = hasKNodePlugin,
            backends = backends,
            extensions = extensions,
            modules = modules,
            lazyLoadModules = lazyLoadModules,
            appId = appId,
            appName = appName,
            appVersion = appVersion,
            baseName = baseName
        )
    }

    /**
     * Updates the `backends`, `modules`, and `extensions` sections inside [buildScriptContent],
     * inserting missing sections inside `knode { ... }` when needed.
     */
    open fun updateConfiguration(
        buildScriptContent: String,
        backends: Set<KNodeTargetBackend>,
        modules: Set<String>,
        extensions: Set<KNodeExtensionModule>,
        lazyLoadModules: Boolean = false
    ): String {
        var updated = buildScriptContent
        val expandedExtensions = KNodeExtensionModule.expandDependencies(extensions)

        updated = replaceOrInsertSubBlock(
            content = updated,
            blockName = "backends",
            replacementBlock = scriptGenerator.renderBackendsBlock(backends, indent = "    ")
        )
        updated = replaceOrInsertSubBlock(
            content = updated,
            blockName = "modules",
            replacementBlock = scriptGenerator.renderModulesBlock(modules, lazyLoadModules, indent = "    ")
        )
        val extBlock = scriptGenerator.renderExtensionsBlock(expandedExtensions, indent = "    ")
        updated = if (extBlock.isNotEmpty()) {
            replaceOrInsertSubBlock(updated, "extensions", extBlock)
        } else {
            removeSubBlock(updated, "extensions")
        }
        return updated
    }

    private fun replaceOrInsertSubBlock(
        content: String,
        blockName: String,
        replacementBlock: String
    ): String {
        val knodeBlock = extractBraceBlock(content, "knode")
        if (knodeBlock == null) {
            return content.trimEnd() + "\n\nknode {\n$replacementBlock\n}\n"
        }
        val existingSub = extractBraceBlock(knodeBlock.content, blockName)
        if (existingSub != null) {
            val absoluteStart = knodeBlock.contentStart + existingSub.fullStart
            val absoluteEnd = knodeBlock.contentStart + existingSub.fullEnd
            val lineStart = findLineStart(content, absoluteStart)
            return content.substring(0, lineStart) + replacementBlock + content.substring(absoluteEnd)
        }
        val insertPos = knodeBlock.closeBraceIndex
        val prefix = content.substring(0, insertPos).trimEnd()
        val suffix = content.substring(insertPos)
        return "$prefix\n\n$replacementBlock\n$suffix"
    }

    private fun removeSubBlock(content: String, blockName: String): String {
        val knodeBlock = extractBraceBlock(content, "knode") ?: return content
        val existingSub = extractBraceBlock(knodeBlock.content, blockName) ?: return content
        val absoluteStart = findLineStart(content, knodeBlock.contentStart + existingSub.fullStart)
        var absoluteEnd = knodeBlock.contentStart + existingSub.fullEnd
        while (absoluteEnd < content.length && (content[absoluteEnd] == '\r' || content[absoluteEnd] == '\n')) {
            absoluteEnd++
        }
        return content.substring(0, absoluteStart) + content.substring(absoluteEnd)
    }

    private fun findLineStart(text: String, index: Int): Int {
        var i = index
        while (i > 0 && text[i - 1] != '\n') {
            i--
        }
        return i
    }

    private fun extractStringProperty(block: String, name: String): String? {
        val match = Regex("""\b$name\s*=\s*"([^"]*)"""").find(block)
        return match?.groupValues?.getOrNull(1)
    }

    private fun extractBraceBlock(text: String, headerName: String): BraceBlockMatch? {
        val pattern = Regex("""(^|\n)\s*$headerName\s*\{""")
        val match = pattern.find(text) ?: return null
        val openBrace = match.range.last
        var depth = 0
        var i = openBrace
        while (i < text.length) {
            val ch = text[i]
            if (ch == '{') {
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0) {
                    val fullStart = if (match.value.startsWith("\n")) match.range.first + 1 else match.range.first
                    return BraceBlockMatch(
                        fullStart = fullStart,
                        contentStart = openBrace + 1,
                        closeBraceIndex = i,
                        fullEnd = i + 1,
                        content = text.substring(openBrace + 1, i)
                    )
                }
            }
            i++
        }
        return null
    }

    private class BraceBlockMatch(
        val fullStart: Int,
        val contentStart: Int,
        val closeBraceIndex: Int,
        val fullEnd: Int,
        val content: String
    )
}
