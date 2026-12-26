package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.model.AstException
import com.nexustools.knode.runtime.KNodePlatformLock

internal class InMemoryAstLanguageRegistryStore {
    private val lock = KNodePlatformLock()
    private val byId = LinkedHashMap<String, AstLanguagePlugin>()
    private val byExtension = HashMap<String, AstLanguagePlugin>()
    private val byFileName = HashMap<String, AstLanguagePlugin>()
    private val byFileNameLower = HashMap<String, AstLanguagePlugin>()
    private val byMimeType = HashMap<String, AstLanguagePlugin>()

    fun register(plugin: AstLanguagePlugin) {
        val normId = AstRegistryKeyNormalizer.normalizeId(plugin.id)
        if (normId.isEmpty()) {
            throw AstException("AstLanguagePlugin id must not be blank", code = "AST_INVALID_PLUGIN_ID")
        }
        lock.withLock {
            byId[normId] = plugin
            rebuildIndexesLocked()
        }
    }

    fun unregister(id: String) {
        val normId = AstRegistryKeyNormalizer.normalizeId(id)
        if (normId.isEmpty()) return
        lock.withLock {
            if (byId.remove(normId) != null) {
                rebuildIndexesLocked()
            }
        }
    }

    fun getById(id: String): AstLanguagePlugin? {
        val normId = AstRegistryKeyNormalizer.normalizeId(id)
        if (normId.isEmpty()) return null
        return lock.withLock { byId[normId] }
    }

    fun findByExtension(extension: String): AstLanguagePlugin? {
        val normExt = AstRegistryKeyNormalizer.normalizeExtension(extension)
        if (normExt.isEmpty()) return null
        return lock.withLock { byExtension[normExt] }
    }

    fun findByFileName(fileName: String): AstLanguagePlugin? {
        val trimmed = fileName.trim()
        if (trimmed.isEmpty()) return null
        return lock.withLock {
            byFileName[trimmed] ?: byFileNameLower[trimmed.lowercase()]
        }
    }

    fun findByPath(path: String): AstLanguagePlugin? {
        val fileName = AstRegistryKeyNormalizer.extractFileName(path)
        if (fileName.isEmpty()) return null
        return lock.withLock {
            byFileName[fileName]
                ?: byFileNameLower[fileName.lowercase()]
                ?: AstRegistryKeyNormalizer.extractExtensionFromFileName(fileName)?.let { byExtension[it] }
        }
    }

    fun findByMimeType(mimeType: String): AstLanguagePlugin? {
        val normMime = AstRegistryKeyNormalizer.normalizeMimeType(mimeType)
        if (normMime.isEmpty()) return null
        return lock.withLock { byMimeType[normMime] }
    }

    fun allPlugins(): List<AstLanguagePlugin> = lock.withLock {
        byId.values.toList()
    }

    fun clear() {
        lock.withLock {
            byId.clear()
            byExtension.clear()
            byFileName.clear()
            byFileNameLower.clear()
            byMimeType.clear()
        }
    }

    private fun rebuildIndexesLocked() {
        byExtension.clear()
        byFileName.clear()
        byFileNameLower.clear()
        byMimeType.clear()
        for (plugin in byId.values) {
            for (ext in plugin.fileExtensions) {
                val norm = AstRegistryKeyNormalizer.normalizeExtension(ext)
                if (norm.isNotEmpty()) {
                    byExtension[norm] = plugin
                }
            }
            for (name in plugin.fileNames) {
                val trimmed = name.trim()
                if (trimmed.isNotEmpty()) {
                    byFileName[trimmed] = plugin
                    byFileNameLower[trimmed.lowercase()] = plugin
                }
            }
            for (mime in plugin.mimeTypes) {
                val norm = AstRegistryKeyNormalizer.normalizeMimeType(mime)
                if (norm.isNotEmpty()) {
                    byMimeType[norm] = plugin
                }
            }
        }
    }
}
