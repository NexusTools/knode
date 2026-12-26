package com.nexustools.knode.codeanalysis

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Multi-root code analysis workspace managing disk-backed documents, unsaved overlays,
 * gitignore path filtering, language detection, and SHA-256 content hashing.
 */
class AnalysisWorkspace(
    initialRoots: List<String> = emptyList(),
    initialFilter: GitignoreFilter = GitignoreFilter(),
    private val fs: KNodeFsModule = KNodeFs,
    private val path: KNodePathModule = KNodePath,
    private val crypto: KNodeCryptoModule = KNodeCrypto
) {
    private val logger = NullLogger("codeanalysis", "workspace")
    private val lock = KNodePlatformLock()
    private val workspaceRoots = LinkedHashSet<String>()
    private val diskDocuments = LinkedHashMap<String, WorkspaceDocument>()
    private val virtualSdks = LinkedHashMap<String, LinkedHashSet<String>>()
    private val virtualSdkDocuments = LinkedHashMap<String, WorkspaceDocument>()
    val overlays: UnsavedOverlayStore = UnsavedOverlayStore()
    var filter: GitignoreFilter = initialFilter
        private set

    init {
        for (root in initialRoots) {
            val norm = normalizeUri(root)
            if (norm.isNotEmpty()) {
                workspaceRoots.add(norm)
            }
        }
    }

    fun roots(): List<String> = lock.withLock { workspaceRoots.toList() }

    fun addRoot(rootUri: String): String {
        val norm = normalizeUri(rootUri)
        if (norm.isEmpty()) {
            throw CodeAnalysisException("Workspace root URI must not be blank", code = "CA_INVALID_ROOT")
        }
        lock.withLock {
            workspaceRoots.add(norm)
        }
        logger.debug("Added workspace root:", norm)
        return norm
    }

    fun removeRoot(rootUri: String): Boolean {
        val norm = normalizeUri(rootUri)
        return lock.withLock {
            workspaceRoots.remove(norm)
        }
    }

    fun updateFilter(newFilter: GitignoreFilter) {
        lock.withLock {
            filter = newFilter
        }
    }

    fun sha256Hex(text: String): String =
        crypto.createHash("sha256").update(text, KNodeBufferEncoding.UTF8).digest(KNodeBufferEncoding.HEX)

    fun normalizeUri(rawUri: String): String {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("sdk:///")) {
            val rest = trimmed.removePrefix("sdk:///").replace('\\', '/')
            val normalized = path.posix.normalize(rest).trimStart('/')
            return if (normalized.endsWith('/')) {
                "sdk:///${normalized.trimEnd('/')}"
            } else {
                "sdk:///$normalized"
            }
        }
        val withoutScheme = if (trimmed.startsWith("file:///")) {
            val stripped = trimmed.removePrefix("file:///")
            if (stripped.length >= 2 && stripped[1] == ':') stripped else "/$stripped"
        } else if (trimmed.startsWith("file://")) {
            trimmed.removePrefix("file://")
        } else {
            trimmed
        }
        val forward = withoutScheme.replace('\\', '/')
        val normalized = path.posix.normalize(forward)
        return if (normalized.length > 1 && normalized.endsWith('/')) {
            normalized.trimEnd('/')
        } else {
            normalized
        }
    }

    fun isVirtualSdkUri(uri: String): Boolean =
        normalizeUri(uri).startsWith("sdk:///")

    fun mountVirtualSdk(sdkId: String, files: Map<String, String>): VirtualSdkMount {
        val cleanId = sdkId.trim().trim('/')
        if (cleanId.isEmpty()) {
            throw CodeAnalysisException("Virtual SDK id must not be blank", code = "CA_INVALID_SDK_ID")
        }
        val uris = LinkedHashSet<String>()
        lock.withLock {
            val previous = virtualSdks.remove(cleanId)
            if (previous != null) {
                for (oldUri in previous) {
                    virtualSdkDocuments.remove(oldUri)
                }
            }
            for ((relPath, text) in files) {
                val cleanRel = relPath.replace('\\', '/').trimStart('/')
                if (cleanRel.isEmpty()) continue
                val uri = normalizeUri("sdk:///$cleanId/$cleanRel")
                val hash = sha256Hex(text)
                val lang = resolveLanguageId(uri, null)
                virtualSdkDocuments[uri] = WorkspaceDocument(
                    uri = uri,
                    languageId = lang,
                    text = text,
                    version = 1,
                    contentHash = hash,
                    isOverlay = false
                )
                uris.add(uri)
            }
            virtualSdks[cleanId] = uris
        }
        logger.debug("Mounted virtual SDK:", cleanId, "files=", uris.size)
        return VirtualSdkMount(sdkId = cleanId, fileUris = uris.toSet())
    }

    fun unmountVirtualSdk(sdkId: String): Boolean {
        val cleanId = sdkId.trim().trim('/')
        return lock.withLock {
            val removed = virtualSdks.remove(cleanId) ?: return@withLock false
            for (uri in removed) {
                virtualSdkDocuments.remove(uri)
            }
            true
        }
    }

    fun listVirtualSdks(): List<VirtualSdkMount> = lock.withLock {
        virtualSdks.entries.map { (id, uris) ->
            VirtualSdkMount(sdkId = id, fileUris = uris.toSet())
        }
    }

    fun openDocument(uri: String, text: String, languageId: String? = null): WorkspaceDocument {
        val norm = normalizeUri(uri)
        if (norm.isEmpty()) {
            throw CodeAnalysisException("Document URI must not be blank", code = "CA_INVALID_URI")
        }
        if (norm.startsWith("sdk:///")) {
            throw CodeAnalysisException("Virtual SDK document is read-only: $norm", code = "CA_READ_ONLY_SDK")
        }
        val hash = sha256Hex(text)
        val resolvedLang = resolveLanguageId(norm, languageId)
        val entry = overlays.put(norm, text, hash, resolvedLang, isDirty = true)
        return WorkspaceDocument(
            uri = norm,
            languageId = resolvedLang,
            text = entry.text,
            version = entry.version,
            contentHash = entry.contentHash,
            isOverlay = true
        )
    }

    fun updateDocument(uri: String, text: String, languageId: String? = null): WorkspaceDocument =
        openDocument(uri, text, languageId)

    fun closeDocument(uri: String): WorkspaceDocument? {
        val norm = normalizeUri(uri)
        overlays.remove(norm)
        return lock.withLock { diskDocuments[norm] }
    }

    fun removeDocument(uri: String) {
        val norm = normalizeUri(uri)
        overlays.remove(norm)
        lock.withLock {
            diskDocuments.remove(norm)
        }
    }

    fun renameDocument(oldUri: String, newUri: String) {
        val oldNorm = normalizeUri(oldUri)
        val newNorm = normalizeUri(newUri)
        if (oldNorm.isEmpty() || newNorm.isEmpty()) {
            throw CodeAnalysisException("Source and target URIs must not be blank", code = "CA_INVALID_URI")
        }
        val current = snapshot(oldNorm)
            ?: throw CodeAnalysisException("Document not found for rename: $oldNorm", code = "CA_DOCUMENT_NOT_FOUND")
        val lang = resolveLanguageId(newNorm, null)
        if (current.isOverlay) {
            overlays.remove(oldNorm)
            overlays.put(newNorm, current.text, current.contentHash, lang, isDirty = true)
        }
        lock.withLock {
            val disk = diskDocuments.remove(oldNorm)
            if (disk != null) {
                diskDocuments[newNorm] = disk.copy(uri = newNorm, languageId = lang)
            }
        }
    }

    fun snapshot(uri: String): WorkspaceDocument? {
        val norm = normalizeUri(uri)
        val overlay = overlays.get(norm)
        if (overlay != null) {
            val lang = overlay.languageId ?: resolveLanguageId(norm, null)
            return WorkspaceDocument(
                uri = norm,
                languageId = lang,
                text = overlay.text,
                version = overlay.version,
                contentHash = overlay.contentHash,
                isOverlay = true
            )
        }
        return lock.withLock { diskDocuments[norm] ?: virtualSdkDocuments[norm] }
    }

    fun allSnapshots(): List<WorkspaceDocument> {
        val byUri = LinkedHashMap<String, WorkspaceDocument>()
        lock.withLock {
            byUri.putAll(virtualSdkDocuments)
            byUri.putAll(diskDocuments)
        }
        for (entry in overlays.allEntries()) {
            val lang = entry.languageId ?: resolveLanguageId(entry.uri, null)
            byUri[entry.uri] = WorkspaceDocument(
                uri = entry.uri,
                languageId = lang,
                text = entry.text,
                version = entry.version,
                contentHash = entry.contentHash,
                isOverlay = true
            )
        }
        return byUri.values.toList()
    }

    fun allUris(): Set<String> {
        val result = LinkedHashSet<String>()
        lock.withLock {
            result.addAll(virtualSdkDocuments.keys)
            result.addAll(diskDocuments.keys)
        }
        result.addAll(overlays.uris())
        return result
    }

    fun isIgnoredPath(uri: String): Boolean {
        val norm = normalizeUri(uri)
        val rel = relativePathFromRoots(norm)
        return filter.isIgnored(rel, isDirectory = false)
    }

    suspend fun loadDocumentFromDisk(uri: String, languageId: String? = null): WorkspaceDocument {
        val norm = normalizeUri(uri)
        val text = fs.readTextFile(norm, KNodeBufferEncoding.UTF8).await()
        val hash = sha256Hex(text)
        val resolvedLang = resolveLanguageId(norm, languageId)
        val doc = lock.withLock {
            val prev = diskDocuments[norm]
            val version = if (prev != null && prev.contentHash == hash) prev.version else (prev?.version ?: 0) + 1
            val created = WorkspaceDocument(
                uri = norm,
                languageId = resolvedLang,
                text = text,
                version = version,
                contentHash = hash,
                isOverlay = false
            )
            diskDocuments[norm] = created
            created
        }
        return snapshot(norm) ?: doc
    }

    suspend fun saveDocumentToDisk(uri: String, text: String? = null): WorkspaceDocument {
        val norm = normalizeUri(uri)
        val content = text ?: snapshot(norm)?.text
            ?: throw CodeAnalysisException("No content available to save for '$norm'", code = "CA_DOCUMENT_NOT_FOUND")
        val parentDir = path.posix.dirname(norm)
        if (parentDir.isNotEmpty() && parentDir != "." && parentDir != "/") {
            fs.mkdir(parentDir, KNodeFsMkdirOptions(recursive = true)).await()
        }
        fs.writeTextFile(norm, content, KNodeBufferEncoding.UTF8).await()
        val hash = sha256Hex(content)
        val resolvedLang = resolveLanguageId(norm, null)
        val diskDoc = lock.withLock {
            val prev = diskDocuments[norm]
            val nextVer = (prev?.version ?: 0) + 1
            val doc = WorkspaceDocument(
                uri = norm,
                languageId = resolvedLang,
                text = content,
                version = nextVer,
                contentHash = hash,
                isOverlay = false
            )
            diskDocuments[norm] = doc
            doc
        }
        overlays.remove(norm)
        return diskDoc
    }

    suspend fun deleteFileOnDisk(uri: String) {
        val norm = normalizeUri(uri)
        fs.unlink(norm).await()
        removeDocument(norm)
    }

    suspend fun renameFileOnDisk(oldUri: String, newUri: String) {
        val oldNorm = normalizeUri(oldUri)
        val newNorm = normalizeUri(newUri)
        val parentDir = path.posix.dirname(newNorm)
        if (parentDir.isNotEmpty() && parentDir != "." && parentDir != "/") {
            fs.mkdir(parentDir, KNodeFsMkdirOptions(recursive = true)).await()
        }
        fs.rename(oldNorm, newNorm).await()
        renameDocument(oldNorm, newNorm)
    }

    suspend fun scanDiskRoots(): List<WorkspaceDocument> {
        val currentRoots = roots()
        val loaded = ArrayList<WorkspaceDocument>()
        for (root in currentRoots) {
            scanDirectoryRecursive(root, root, loaded)
        }
        return loaded
    }

    private suspend fun scanDirectoryRecursive(
        root: String,
        dir: String,
        out: MutableList<WorkspaceDocument>
    ) {
        val gitignorePath = path.posix.join(dir, ".gitignore")
        val localFilter = if (fs.existsSync(gitignorePath)) {
            val rawIgnore = fs.readTextFile(gitignorePath, KNodeBufferEncoding.UTF8).await()
            filter.withAdditionalPatterns(rawIgnore.lines())
        } else {
            filter
        }

        val entries = fs.readdirWithFileTypes(dir).await()
        for (entry in entries) {
            val fullPath = normalizeUri(path.posix.join(dir, entry.name))
            val rel = relativeTo(root, fullPath)
            if (localFilter.isIgnored(rel, isDirectory = entry.isDirectory)) {
                continue
            }
            if (entry.isDirectory) {
                scanDirectoryRecursive(root, fullPath, out)
            } else if (entry.isFile && isAnalyzableFile(fullPath)) {
                out.add(loadDocumentFromDisk(fullPath))
            }
        }
    }

    fun resolveLanguageId(uri: String, explicit: String?): String {
        if (!explicit.isNullOrBlank()) {
            return explicit.trim().lowercase()
        }
        val plugin = AstLanguageRegistry.findByPath(uri)
        if (plugin != null) {
            return plugin.id
        }
        val ext = uri.substringAfterLast('/', uri).substringAfterLast('.', "").lowercase()
        return when (ext) {
            "kt", "kts" -> "kotlin"
            "java" -> "java"
            "js", "mjs", "cjs", "jsx" -> "javascript"
            "ts", "tsx", "mts", "cts" -> "typescript"
            "php", "phtml" -> "php"
            "swift" -> "swift"
            "py", "pyi" -> "python"
            "c", "h" -> "c"
            "cpp", "cc", "cxx", "hpp", "hxx", "hh" -> "cpp"
            "m", "mm" -> "objc"
            "cs", "csx" -> "csharp"
            "rs" -> "rust"
            "go" -> "go"
            "dart" -> "dart"
            "rb", "rake", "gemspec" -> "ruby"
            "sql" -> "sql"
            "html", "htm", "xml", "svg", "xhtml" -> "html"
            "css", "scss", "sass", "less" -> "css"
            "json", "jsonc", "json5" -> "json"
            "yaml", "yml" -> "yaml"
            "toml" -> "toml"
            "md", "markdown", "mdx" -> "markdown"
            "sh", "bash", "zsh", "ps1" -> "shell"
            "glsl", "vert", "frag", "comp", "geom", "tesc", "tese", "wgsl" -> "glsl"
            else -> "plaintext"
        }
    }

    fun resolveImportUri(fromUri: String, specifier: String, languageId: String): String? {
        val normFrom = normalizeUri(fromUri)
        val cleanSpec = specifier.trim().trim('"', '\'', '<', '>')
        if (cleanSpec.isEmpty()) return null

        val knownUris = allUris()
        val fromDir = path.posix.dirname(normFrom)

        // 1. Relative file paths (./foo, ../bar, CSS/HTML/MD/C/C++/TS/JS/PHP/Shell)
        if (cleanSpec.startsWith("./") || cleanSpec.startsWith("../") || cleanSpec.startsWith("/")) {
            val base = if (cleanSpec.startsWith("/")) {
                cleanSpec
            } else {
                normalizeUri(path.posix.join(fromDir, cleanSpec))
            }
            if (base in knownUris) return base
            val candidateExts = candidateExtensionsFor(languageId)
            for (ext in candidateExts) {
                val withExt = "$base.$ext"
                if (withExt in knownUris) return withExt
            }
            for (ext in candidateExts) {
                val indexFile = normalizeUri("$base/index.$ext")
                if (indexFile in knownUris) return indexFile
            }
            val pyInit = normalizeUri("$base/__init__.py")
            if (pyInit in knownUris) return pyInit
        }

        // 2. Sibling file without leading ./ (e.g., C #include "header.h", HTML/MD/CSS local path)
        if (cleanSpec.contains('/') || cleanSpec.contains('.')) {
            val directSibling = normalizeUri(path.posix.join(fromDir, cleanSpec))
            if (directSibling in knownUris) return directSibling
            for (root in roots()) {
                val fromRoot = normalizeUri(path.posix.join(root, cleanSpec))
                if (fromRoot in knownUris) return fromRoot
            }
        }

        // 3. Dotted / namespaced specifiers (Python pkg.mod, Rust crate::mod, PHP App\Models\User, Kotlin/Java)
        val slashSpec = cleanSpec
            .removePrefix("crate::")
            .removePrefix("self::")
            .removePrefix("super::")
            .replace("::", "/")
            .replace('\\', '/')
            .replace('.', '/')
        val lastSeg = slashSpec.substringAfterLast('/')
        val modSlashSpec = if (slashSpec.contains('/')) slashSpec.substringBeforeLast('/') else null
        val candidateExts = candidateExtensionsFor(languageId)
        for (uri in knownUris) {
            if (uri == normFrom) continue
            for (ext in candidateExts) {
                if (uri.endsWith("/$slashSpec.$ext") || uri == "$slashSpec.$ext" ||
                    uri.endsWith("/$slashSpec/index.$ext") || uri.endsWith("/$slashSpec/__init__.py")
                ) {
                    return uri
                }
            }
        }
        if (modSlashSpec != null && modSlashSpec.isNotEmpty()) {
            for (uri in knownUris) {
                if (uri == normFrom) continue
                for (ext in candidateExts) {
                    if (uri.endsWith("/$modSlashSpec.$ext") || uri == "$modSlashSpec.$ext" ||
                        uri.endsWith("/$modSlashSpec/index.$ext") || uri.endsWith("/$modSlashSpec/__init__.py")
                    ) {
                        return uri
                    }
                }
            }
        }
        // Fallback: match filename stem for same-language relative imports like `include "math_utils.h"`
        for (uri in knownUris) {
            if (uri == normFrom) continue
            val fileName = uri.substringAfterLast('/')
            val stem = fileName.substringBeforeLast('.')
            if (fileName == cleanSpec || stem == lastSeg) {
                val lang = resolveLanguageId(uri, null)
                if (lang == languageId || (languageId in setOf("c", "cpp", "objc") && lang in setOf("c", "cpp", "objc")) ||
                    (languageId in setOf("typescript", "javascript") && lang in setOf("typescript", "javascript"))
                ) {
                    return uri
                }
            }
        }
        return null
    }

    private fun isAnalyzableFile(uri: String): Boolean {
        val plugin = AstLanguageRegistry.findByPath(uri)
        if (plugin != null) return true
        val fileName = uri.substringAfterLast('/')
        return fileName in ProjectModelDetector.MANIFEST_FILENAMES ||
            fileName.endsWith(".csproj") ||
            fileName.endsWith(".sln") ||
            resolveLanguageId(uri, null) != "plaintext"
    }

    private fun relativePathFromRoots(normUri: String): String {
        for (root in roots()) {
            if (normUri.startsWith("$root/")) {
                return normUri.removePrefix("$root/")
            }
        }
        return normUri
    }

    private fun relativeTo(root: String, full: String): String =
        if (full.startsWith("$root/")) full.removePrefix("$root/") else full

    private fun candidateExtensionsFor(languageId: String): List<String> = when (languageId) {
        "typescript" -> listOf("ts", "tsx", "mts", "cts", "d.ts", "js", "jsx")
        "javascript" -> listOf("js", "jsx", "mjs", "cjs", "ts", "tsx")
        "kotlin" -> listOf("kt", "kts")
        "java" -> listOf("java")
        "php" -> listOf("php", "phtml")
        "python" -> listOf("py", "pyi")
        "c" -> listOf("h", "c")
        "cpp" -> listOf("hpp", "hxx", "hh", "h", "cpp", "cc", "cxx", "c")
        "objc" -> listOf("h", "m", "mm")
        "rust" -> listOf("rs")
        "go" -> listOf("go")
        "dart" -> listOf("dart")
        "ruby" -> listOf("rb")
        "swift" -> listOf("swift")
        "csharp" -> listOf("cs")
        "css" -> listOf("css", "scss", "sass", "less")
        "html" -> listOf("html", "htm", "svg", "xml")
        "markdown" -> listOf("md", "markdown")
        "glsl" -> listOf("glsl", "vert", "frag", "wgsl")
        "shell" -> listOf("sh", "bash", "zsh")
        else -> emptyList()
    }
}
