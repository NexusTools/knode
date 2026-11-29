package com.nexustools.knode.modules.module

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Node.js CJS/ESM module resolution engine backed lazily by [KNode.fs] and [KNode.path]
 * interfaces without creating compile-time cycles to `:modules:fs` or `:modules:path`.
 */
class ModuleResolver(
    private val fsProvider: () -> KNodeFsModule = { KNode.fs },
    private val pathProvider: () -> KNodePathModule = { KNode.path }
) {
    private val fs: KNodeFsModule get() = fsProvider()
    private val path: KNodePathModule get() = pathProvider()

    fun findPackageJSON(specifierOrPath: String, base: String? = null): String? {
        val resolvedBase = if (base != null) normalizeFilePath(base) else normalizeFilePath(specifierOrPath)
        var currentDir = if (isExistingFile(resolvedBase)) path.dirname(resolvedBase) else resolvedBase
        if (currentDir.isEmpty()) return null
        currentDir = path.resolve(currentDir)

        while (true) {
            val candidate = path.join(currentDir, "package.json")
            if (isExistingFile(candidate)) {
                return candidate
            }
            val parent = path.dirname(currentDir)
            if (parent == currentDir || parent.isEmpty()) {
                return null
            }
            currentDir = parent
        }
    }

    fun resolve(
        specifier: String,
        parentPath: String,
        isEsm: Boolean = false
    ): String {
        val cleanSpec = specifier.trim()
        val builtin = KNodeModuleId.fromSpecifier(cleanSpec)
        if (builtin != null) {
            return builtin.specifier
        }

        val normalizedParent = normalizeFilePath(parentPath)
        val parentDir = if (isExistingFile(normalizedParent)) {
            path.dirname(normalizedParent)
        } else {
            path.dirname(normalizedParent).ifEmpty { normalizedParent }
        }

        if (cleanSpec.startsWith("file://", ignoreCase = true)) {
            val target = normalizeFilePath(cleanSpec)
            return resolveAsFileOrDirectory(target, isEsm)
                ?: throw moduleNotFound(cleanSpec, normalizedParent)
        }

        if (cleanSpec.startsWith("#")) {
            val pkgJsonPath = findPackageJSON(parentDir)
                ?: throw moduleNotFound(cleanSpec, normalizedParent)
            val pkgRoot = path.dirname(pkgJsonPath)
            val pkgObj = readPackageJson(pkgJsonPath)
            val importsMap = pkgObj["imports"] as? Map<*, *>
                ?: throw moduleNotFound(cleanSpec, normalizedParent)
            val target = resolvePackageExportsOrImports(
                exportsObj = importsMap,
                subpath = cleanSpec,
                conditions = defaultConditions(isEsm)
            ) ?: throw moduleNotFound(cleanSpec, normalizedParent)
            val resolvedTarget = path.resolve(pkgRoot, target)
            return resolveAsFileOrDirectory(resolvedTarget, isEsm)
                ?: throw moduleNotFound(cleanSpec, normalizedParent)
        }

        if (isPathSpecifier(cleanSpec)) {
            val candidate = if (path.isAbsolute(cleanSpec)) {
                path.normalize(cleanSpec)
            } else {
                path.resolve(parentDir, cleanSpec)
            }
            return resolveAsFileOrDirectory(candidate, isEsm)
                ?: throw moduleNotFound(cleanSpec, normalizedParent)
        }

        // Self-reference check
        val (packageName, packageSubpath) = splitPackageSpecifier(cleanSpec)
        val nearestPkgJson = findPackageJSON(parentDir)
        if (nearestPkgJson != null) {
            val pkgObj = readPackageJson(nearestPkgJson)
            if (pkgObj["name"] == packageName) {
                val pkgRoot = path.dirname(nearestPkgJson)
                resolvePackageRoot(pkgRoot, pkgObj, packageSubpath, isEsm)?.let { return it }
            }
        }

        // node_modules walk
        for (nodeModulesDir in collectNodeModulesDirs(parentDir)) {
            val pkgDir = path.join(nodeModulesDir, packageName)
            if (isExistingDirectory(pkgDir)) {
                val pkgJsonPath = path.join(pkgDir, "package.json")
                if (isExistingFile(pkgJsonPath)) {
                    val pkgObj = readPackageJson(pkgJsonPath)
                    resolvePackageRoot(pkgDir, pkgObj, packageSubpath, isEsm)?.let { return it }
                } else {
                    val target = if (packageSubpath == ".") pkgDir else path.join(pkgDir, packageSubpath.removePrefix("./"))
                    resolveAsFileOrDirectory(target, isEsm)?.let { return it }
                }
            } else if (packageSubpath == ".") {
                resolveAsFile(pkgDir, isEsm)?.let { return it }
            }
        }

        throw moduleNotFound(cleanSpec, normalizedParent)
    }

    private fun resolvePackageRoot(
        pkgRoot: String,
        pkgObj: Map<String, Any?>,
        subpath: String,
        isEsm: Boolean
    ): String? {
        val exportsVal = pkgObj["exports"]
        if (exportsVal != null) {
            val targetRel = resolvePackageExportsOrImports(
                exportsObj = exportsVal,
                subpath = subpath,
                conditions = defaultConditions(isEsm)
            ) ?: throw KNodeException(
                message = "Package subpath '$subpath' is not defined by \"exports\" in '${path.join(pkgRoot, "package.json")}'",
                code = "ERR_PACKAGE_PATH_NOT_EXPORTED"
            )
            val resolved = path.resolve(pkgRoot, targetRel)
            return resolveAsFileOrDirectory(resolved, isEsm)
                ?: throw moduleNotFound(targetRel, pkgRoot)
        }

        if (subpath == ".") {
            val mainField = pkgObj["main"] as? String
            if (!mainField.isNullOrBlank()) {
                val candidate = path.resolve(pkgRoot, mainField)
                resolveAsFileOrDirectory(candidate, isEsm)?.let { return it }
            }
            return resolveIndex(pkgRoot, isEsm)
        }

        val subTarget = path.resolve(pkgRoot, subpath.removePrefix("./"))
        return resolveAsFileOrDirectory(subTarget, isEsm)
    }

    private fun resolvePackageExportsOrImports(
        exportsObj: Any?,
        subpath: String,
        conditions: Set<String>
    ): String? {
        if (exportsObj is String) {
            return if (subpath == ".") exportsObj else null
        }
        if (exportsObj is List<*>) {
            for (item in exportsObj) {
                val match = resolvePackageExportsOrImports(item, subpath, conditions)
                if (match != null) return match
            }
            return null
        }
        if (exportsObj !is Map<*, *>) return null

        val keys = exportsObj.keys.mapNotNull { it as? String }
        val isSubpathMap = keys.any { it.startsWith(".") || it.startsWith("#") }

        if (isSubpathMap) {
            if (exportsObj.containsKey(subpath)) {
                return resolveConditionTarget(exportsObj[subpath], conditions, starReplacement = null)
            }
            // Wildcard matching e.g. "./*" -> "./dist/*.js"
            var bestKey: String? = null
            var bestReplacement: String? = null
            for (key in keys) {
                val starIdx = key.indexOf('*')
                if (starIdx >= 0) {
                    val prefix = key.substring(0, starIdx)
                    val suffix = key.substring(starIdx + 1)
                    if (subpath.startsWith(prefix) && subpath.endsWith(suffix) &&
                        subpath.length >= prefix.length + suffix.length
                    ) {
                        if (bestKey == null || key.length > bestKey.length) {
                            bestKey = key
                            bestReplacement = subpath.substring(prefix.length, subpath.length - suffix.length)
                        }
                    }
                }
            }
            if (bestKey != null) {
                return resolveConditionTarget(exportsObj[bestKey], conditions, bestReplacement)
            }
            return null
        }

        if (subpath != ".") return null
        return resolveConditionTarget(exportsObj, conditions, starReplacement = null)
    }

    private fun resolveConditionTarget(
        target: Any?,
        conditions: Set<String>,
        starReplacement: String?
    ): String? {
        return when (target) {
            null -> null
            is String -> if (starReplacement != null) target.replace("*", starReplacement) else target
            is List<*> -> {
                for (item in target) {
                    val res = resolveConditionTarget(item, conditions, starReplacement)
                    if (res != null) return res
                }
                null
            }
            is Map<*, *> -> {
                for ((k, v) in target) {
                    val cond = k as? String ?: continue
                    if (cond in conditions || cond == "default") {
                        val res = resolveConditionTarget(v, conditions, starReplacement)
                        if (res != null) return res
                    }
                }
                null
            }
            else -> null
        }
    }

    private fun resolveAsFileOrDirectory(candidate: String, isEsm: Boolean): String? {
        resolveAsFile(candidate, isEsm)?.let { return it }
        if (isExistingDirectory(candidate)) {
            val pkgJson = path.join(candidate, "package.json")
            if (isExistingFile(pkgJson)) {
                val obj = readPackageJson(pkgJson)
                val mainField = obj["main"] as? String
                if (!mainField.isNullOrBlank()) {
                    val mPath = path.resolve(candidate, mainField)
                    resolveAsFile(mPath, isEsm)?.let { return it }
                    resolveIndex(mPath, isEsm)?.let { return it }
                }
            }
            resolveIndex(candidate, isEsm)?.let { return it }
        }
        return null
    }

    private fun resolveAsFile(candidate: String, isEsm: Boolean): String? {
        if (isExistingFile(candidate)) return candidate
        if (isEsm) return null
        for (ext in CJS_EXTENSIONS) {
            val withExt = "$candidate$ext"
            if (isExistingFile(withExt)) return withExt
        }
        return null
    }

    private fun resolveIndex(dir: String, isEsm: Boolean): String? {
        val exts = if (isEsm) listOf(".mjs", ".js") else CJS_EXTENSIONS
        for (ext in exts) {
            val idx = path.join(dir, "index$ext")
            if (isExistingFile(idx)) return idx
        }
        return null
    }

    private fun collectNodeModulesDirs(startDir: String): List<String> {
        val dirs = mutableListOf<String>()
        var current = path.resolve(startDir)
        while (true) {
            val base = path.basename(current)
            if (base != "node_modules") {
                dirs.add(path.join(current, "node_modules"))
            }
            val parent = path.dirname(current)
            if (parent == current || parent.isEmpty()) break
            current = parent
        }
        return dirs
    }

    private fun splitPackageSpecifier(specifier: String): Pair<String, String> {
        val parts = specifier.split('/')
        val pkgName: String
        val subStartIndex: Int
        if (specifier.startsWith("@") && parts.size >= 2) {
            pkgName = "${parts[0]}/${parts[1]}"
            subStartIndex = 2
        } else {
            pkgName = parts[0]
            subStartIndex = 1
        }
        val subpath = if (subStartIndex >= parts.size) {
            "."
        } else {
            "./" + parts.subList(subStartIndex, parts.size).joinToString("/")
        }
        return pkgName to subpath
    }

    private fun readPackageJson(pkgPath: String): Map<String, Any?> =
        ModuleJsonParser.parseObject(fs.readTextFileSync(pkgPath))

    private fun isExistingFile(filePath: String): Boolean {
        if (!fs.existsSync(filePath)) return false
        return fs.statSync(filePath).isFile
    }

    private fun isExistingDirectory(dirPath: String): Boolean {
        if (!fs.existsSync(dirPath)) return false
        return fs.statSync(dirPath).isDirectory
    }

    private fun isPathSpecifier(spec: String): Boolean =
        spec == "." || spec == ".." || spec.startsWith("./") || spec.startsWith("../") ||
            spec.startsWith(".\\") || spec.startsWith("..\\") || spec.startsWith("/") ||
            path.isAbsolute(spec)

    private fun normalizeFilePath(pathOrUrl: String): String {
        if (!pathOrUrl.startsWith("file://", ignoreCase = true)) {
            return pathOrUrl
        }
        var rest = pathOrUrl.substring(7)
        if (rest.startsWith("localhost/", ignoreCase = true)) {
            rest = rest.substring("localhost".length)
        }
        // Windows file:///C:/foo -> C:/foo
        if (rest.length >= 3 && rest[0] == '/' && rest[1].isLetter() && rest[2] == ':') {
            rest = rest.substring(1)
        }
        return rest
    }

    private fun defaultConditions(isEsm: Boolean): Set<String> =
        if (isEsm) setOf("node", "import", "default") else setOf("node", "require", "default")

    private fun moduleNotFound(specifier: String, parent: String): KNodeException =
        KNodeException(
            message = "Cannot find module '$specifier' imported from '$parent'",
            code = "ERR_MODULE_NOT_FOUND"
        )

    private companion object {
        val CJS_EXTENSIONS = listOf(".js", ".json", ".node", ".cjs", ".mjs")
    }
}
