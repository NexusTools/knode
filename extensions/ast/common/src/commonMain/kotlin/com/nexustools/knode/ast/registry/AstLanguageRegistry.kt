package com.nexustools.knode.ast.registry

import com.nexustools.knode.nulllogger.NullLogger

/**
 * Thread-safe KMP registry mapping language IDs, file extensions, filenames, and MIME types
 * to [AstLanguagePlugin] implementations.
 *
 * On JS targets, backed by `globalThis[Symbol.for("nexustools.ast.languageRegistry")]` so plugins
 * remain shared across independent npm bundles.
 */
object AstLanguageRegistry {
    private val logger = NullLogger("ast", "registry")

    fun register(plugin: AstLanguagePlugin) {
        PlatformAstLanguageRegistry.register(plugin)
        logger.debug("Registered AST language plugin:", plugin.id)
    }

    fun unregister(id: String) {
        PlatformAstLanguageRegistry.unregister(id)
        logger.debug("Unregistered AST language plugin:", id)
    }

    fun getById(id: String): AstLanguagePlugin? =
        PlatformAstLanguageRegistry.getById(id)

    fun findByExtension(extension: String): AstLanguagePlugin? =
        PlatformAstLanguageRegistry.findByExtension(extension)

    fun findByFileName(fileName: String): AstLanguagePlugin? =
        PlatformAstLanguageRegistry.findByFileName(fileName)

    fun findByPath(path: String): AstLanguagePlugin? =
        PlatformAstLanguageRegistry.findByPath(path)

    fun findByMimeType(mimeType: String): AstLanguagePlugin? =
        PlatformAstLanguageRegistry.findByMimeType(mimeType)

    fun allPlugins(): List<AstLanguagePlugin> =
        PlatformAstLanguageRegistry.allPlugins()

    fun clear() {
        PlatformAstLanguageRegistry.clear()
        logger.debug("Cleared AST language registry")
    }
}
