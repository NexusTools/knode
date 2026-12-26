package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.model.AstException

private fun resolveGlobalAstLanguageRegistryStore(): dynamic = js(
    """
    (function() {
        var sym = Symbol.for("nexustools.ast.languageRegistry");
        var root = typeof globalThis !== "undefined" ? globalThis : (typeof self !== "undefined" ? self : window);
        var store = root[sym];
        if (!store || typeof store !== "object") {
            store = {
                byId: new Map(),
                byExtension: new Map(),
                byFileName: new Map(),
                byFileNameLower: new Map(),
                byMimeType: new Map()
            };
            root[sym] = store;
        } else {
            if (!(store.byId instanceof Map)) store.byId = new Map();
            if (!(store.byExtension instanceof Map)) store.byExtension = new Map();
            if (!(store.byFileName instanceof Map)) store.byFileName = new Map();
            if (!(store.byFileNameLower instanceof Map)) store.byFileNameLower = new Map();
            if (!(store.byMimeType instanceof Map)) store.byMimeType = new Map();
        }
        return store;
    })()
    """
)

internal actual object PlatformAstLanguageRegistry {

    actual fun register(plugin: AstLanguagePlugin) {
        val normId = AstRegistryKeyNormalizer.normalizeId(plugin.id)
        if (normId.isEmpty()) {
            throw AstException("AstLanguagePlugin id must not be blank", code = "AST_INVALID_PLUGIN_ID")
        }
        val store = resolveGlobalAstLanguageRegistryStore()
        store.byId.set(normId, plugin)
        rebuildIndexes(store)
    }

    actual fun unregister(id: String) {
        val normId = AstRegistryKeyNormalizer.normalizeId(id)
        if (normId.isEmpty()) return
        val store = resolveGlobalAstLanguageRegistryStore()
        if (store.byId.delete(normId) as Boolean) {
            rebuildIndexes(store)
        }
    }

    actual fun getById(id: String): AstLanguagePlugin? {
        val normId = AstRegistryKeyNormalizer.normalizeId(id)
        if (normId.isEmpty()) return null
        return unwrapPlugin(resolveGlobalAstLanguageRegistryStore().byId.get(normId))
    }

    actual fun findByExtension(extension: String): AstLanguagePlugin? {
        val normExt = AstRegistryKeyNormalizer.normalizeExtension(extension)
        if (normExt.isEmpty()) return null
        return unwrapPlugin(resolveGlobalAstLanguageRegistryStore().byExtension.get(normExt))
    }

    actual fun findByFileName(fileName: String): AstLanguagePlugin? {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return null
        val store = resolveGlobalAstLanguageRegistryStore()
        return unwrapPlugin(store.byFileName.get(trimmed))
            ?: unwrapPlugin(store.byFileNameLower.get(trimmed.lowercase()))
    }

    actual fun findByPath(path: String): AstLanguagePlugin? {
        val fileName = AstRegistryKeyNormalizer.extractFileName(path)
        if (fileName.isEmpty()) return null
        val store = resolveGlobalAstLanguageRegistryStore()
        return unwrapPlugin(store.byFileName.get(fileName))
            ?: unwrapPlugin(store.byFileNameLower.get(fileName.lowercase()))
            ?: AstRegistryKeyNormalizer.extractExtensionFromFileName(fileName)?.let { ext ->
                unwrapPlugin(store.byExtension.get(ext))
            }
    }

    actual fun findByMimeType(mimeType: String): AstLanguagePlugin? {
        val normMime = AstRegistryKeyNormalizer.normalizeMimeType(mimeType)
        if (normMime.isEmpty()) return null
        return unwrapPlugin(resolveGlobalAstLanguageRegistryStore().byMimeType.get(normMime))
    }

    actual fun allPlugins(): List<AstLanguagePlugin> {
        val result = ArrayList<AstLanguagePlugin>()
        resolveGlobalAstLanguageRegistryStore().byId.forEach({ value: dynamic ->
            result.add(value.unsafeCast<AstLanguagePlugin>())
        })
        return result
    }

    actual fun clear() {
        val store = resolveGlobalAstLanguageRegistryStore()
        store.byId.clear()
        store.byExtension.clear()
        store.byFileName.clear()
        store.byFileNameLower.clear()
        store.byMimeType.clear()
    }

    private fun rebuildIndexes(store: dynamic) {
        store.byExtension.clear()
        store.byFileName.clear()
        store.byFileNameLower.clear()
        store.byMimeType.clear()
        store.byId.forEach({ value: dynamic ->
            val plugin = value.unsafeCast<AstLanguagePlugin>()
            for (ext in plugin.fileExtensions) {
                val norm = AstRegistryKeyNormalizer.normalizeExtension(ext)
                if (norm.isNotEmpty()) {
                    store.byExtension.set(norm, plugin)
                }
            }
            for (name in plugin.fileNames) {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    store.byFileName.set(trimmed, plugin)
                    store.byFileNameLower.set(trimmed.lowercase(), plugin)
                }
            }
            for (mime in plugin.mimeTypes) {
                val norm = AstRegistryKeyNormalizer.normalizeMimeType(mime)
                if (norm.isNotEmpty()) {
                    store.byMimeType.set(norm, plugin)
                }
            }
        })
    }

    private fun unwrapPlugin(value: dynamic): AstLanguagePlugin? =
        if (value == null || jsTypeOf(value) == "undefined") {
            null
        } else {
            value.unsafeCast<AstLanguagePlugin>()
        }
}
