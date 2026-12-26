package com.nexustools.knode.ast.registry

internal expect object PlatformAstLanguageRegistry {
    fun register(plugin: AstLanguagePlugin)
    fun unregister(id: String)
    fun getById(id: String): AstLanguagePlugin?
    fun findByExtension(extension: String): AstLanguagePlugin?
    fun findByFileName(fileName: String): AstLanguagePlugin?
    fun findByPath(path: String): AstLanguagePlugin?
    fun findByMimeType(mimeType: String): AstLanguagePlugin?
    fun allPlugins(): List<AstLanguagePlugin>
    fun clear()
}
