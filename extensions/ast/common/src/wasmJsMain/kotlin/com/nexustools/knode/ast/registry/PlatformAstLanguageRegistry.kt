package com.nexustools.knode.ast.registry

internal actual object PlatformAstLanguageRegistry {
    private val store = InMemoryAstLanguageRegistryStore()

    actual fun register(plugin: AstLanguagePlugin) {
        store.register(plugin)
    }

    actual fun unregister(id: String) {
        store.unregister(id)
    }

    actual fun getById(id: String): AstLanguagePlugin? = store.getById(id)

    actual fun findByExtension(extension: String): AstLanguagePlugin? = store.findByExtension(extension)

    actual fun findByFileName(fileName: String): AstLanguagePlugin? = store.findByFileName(fileName)

    actual fun findByPath(path: String): AstLanguagePlugin? = store.findByPath(path)

    actual fun findByMimeType(mimeType: String): AstLanguagePlugin? = store.findByMimeType(mimeType)

    actual fun allPlugins(): List<AstLanguagePlugin> = store.allPlugins()

    actual fun clear() {
        store.clear()
    }
}
