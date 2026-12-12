package com.nexustools.knode.gradle

import org.gradle.api.GradleException
import java.io.File
import java.util.Locale
import java.util.PriorityQueue

/**
 * Classifies KNode, Kotlin/Native runtime, platform cache, built-in module, extension, and Jest
 * `.klib` dependencies into shared library groups, orders groups via Kahn's topological sort, and
 * orders klibs topologically within each group for Stage A dynamic/static cache compilation.
 */
open class KNodeNativeSharedLibraryCatalog {
    /**
     * Classifies [manifest] into a [KNodeSharedLibraryGroupPlan], or returns `null` if it should not
     * be packaged as a KNode-managed shared library.
     */
    open fun classifyKlibGroup(
        manifest: KNodeKlibManifestInfo,
        konanTarget: String
    ): KNodeSharedLibraryGroupPlan? {
        if (!isNativeDesktopKonanTarget(konanTarget)) return null

        val unique = manifest.uniqueName.trim()
        val shortName = manifest.libraryShortName.trim()
        val lowerUnique = unique.lowercase(Locale.ROOT)
        val lowerShort = shortName.lowercase(Locale.ROOT)

        if (isKonanRuntimeKlib(lowerUnique, lowerShort)) {
            return KNodeSharedLibraryGroupPlan(
                stem = KLIB_STEM,
                tierOrder = TIER_KLIB,
                isCoreRuntime = true
            )
        }

        if (isCoreRuntimeKlib(lowerUnique, lowerShort)) {
            return KNodeSharedLibraryGroupPlan(
                stem = CORE_STEM,
                tierOrder = TIER_CORE,
                isCoreRuntime = true
            )
        }

        if (isDesktopRuntimeKlib(lowerUnique, lowerShort)) {
            val desktopStem = desktopStemForKonanTarget(konanTarget)
            return KNodeSharedLibraryGroupPlan(
                stem = desktopStem,
                tierOrder = TIER_DESKTOP,
                isCoreRuntime = true
            )
        }

        val moduleDescriptor = findBuiltinModuleDescriptor(lowerUnique, lowerShort)
        if (moduleDescriptor != null) {
            return KNodeSharedLibraryGroupPlan(
                stem = moduleDescriptor.sharedLibStem,
                tierOrder = TIER_MODULES,
                isDynamicModule = true
            )
        }

        val extensionStem = findExtensionSharedLibStem(lowerUnique, lowerShort)
        if (extensionStem != null) {
            return KNodeSharedLibraryGroupPlan(
                stem = extensionStem,
                tierOrder = TIER_EXTENSIONS,
                isExtension = true
            )
        }

        if (isJestKlib(lowerUnique, lowerShort)) {
            return KNodeSharedLibraryGroupPlan(
                stem = JEST_STEM,
                tierOrder = TIER_TESTING,
                isTestingFramework = true
            )
        }

        return null
    }

    /**
     * Returns `@CName` registration symbols that must never be garbage-collected on Windows/Linux/macOS
     * when linking [plan] as an external dynamic shared library.
     */
    open fun forcedExportSymbolsForGroup(plan: KNodeSharedLibraryPlan): List<String> {
        if (!plan.isDynamicModule) return emptyList()
        return KNodeBuiltinModuleDescriptor.values()
            .filter { it.sharedLibStem == plan.stem }
            .map { it.nativeRegisterSymbol }
    }

    /**
     * Groups [manifests] by classified stem (plus transitively referenced platform klibs when
     * [platformKlibsRootDir] is provided), derives dependency edges, and returns plans in
     * Kahn's topological build order.
     */
    open fun planSharedLibraries(
        manifests: List<KNodeKlibManifestInfo>,
        konanTarget: String,
        lazyLoadModules: Boolean = false,
        includedModuleStems: Set<String>? = null,
        platformKlibsRootDir: File? = null
    ): List<KNodeSharedLibraryPlan> {
        val normTarget = toKonanTargetName(konanTarget)
        if (!isNativeDesktopKonanTarget(normTarget)) return emptyList()
        val deduplicated = linkedMapOf<String, KNodeKlibManifestInfo>()
        for (manifest in manifests) {
            val key = manifest.uniqueName.lowercase(Locale.ROOT)
            deduplicated.putIfAbsent(key, manifest)
        }

        val groupMetaByStem = linkedMapOf<String, KNodeSharedLibraryGroupPlan>()
        val manifestsByStem = linkedMapOf<String, MutableList<KNodeKlibManifestInfo>>()
        val stemByUniqueName = linkedMapOf<String, String>()

        for (manifest in deduplicated.values) {
            if (isPlatformKlibUniqueName(manifest.uniqueName)) continue
            val group = classifyKlibGroup(manifest, normTarget) ?: continue
            if (group.isDynamicModule && includedModuleStems != null && group.stem !in includedModuleStems) {
                continue
            }
            groupMetaByStem.putIfAbsent(group.stem, group)
            manifestsByStem.getOrPut(group.stem) { mutableListOf() }.add(manifest)
            stemByUniqueName[manifest.uniqueName.lowercase(Locale.ROOT)] = group.stem
        }

        if (manifestsByStem.isEmpty() && platformKlibsRootDir == null) return emptyList()

        // Discover explicitly passed or konan-hosted platform.* klibs transitively referenced by managed klibs.
        val platformByUnique = linkedMapOf<String, KNodeKlibManifestInfo>()
        for (manifest in deduplicated.values) {
            if (isPlatformKlibUniqueName(manifest.uniqueName)) {
                platformByUnique[manifest.uniqueName.lowercase(Locale.ROOT)] = manifest
            }
        }
        if (platformKlibsRootDir != null && platformKlibsRootDir.isDirectory) {
            val queue = ArrayDeque<String>()
            val visitedPlat = HashSet<String>()
            for (groupList in manifestsByStem.values) {
                for (m in groupList) {
                    for (dep in m.depends) {
                        val lowerDep = dep.lowercase(Locale.ROOT)
                        if (isPlatformKlibUniqueName(dep) && visitedPlat.add(lowerDep)) {
                            queue.addLast(dep)
                        }
                    }
                }
            }
            for (plat in platformByUnique.values) {
                if (visitedPlat.add(plat.uniqueName.lowercase(Locale.ROOT))) {
                    queue.addLast(plat.uniqueName)
                }
            }
            while (queue.isNotEmpty()) {
                val platName = queue.removeFirst()
                val lowerPlat = platName.lowercase(Locale.ROOT)
                val info = platformByUnique[lowerPlat] ?: run {
                    val platDir = File(platformKlibsRootDir, platName)
                    val loaded = KNodeKlibManifestInfo.readOrNull(platDir, normTarget)
                    if (loaded != null) {
                        platformByUnique[lowerPlat] = loaded
                    }
                    loaded
                } ?: continue
                for (dep in info.depends) {
                    val lowerDep = dep.lowercase(Locale.ROOT)
                    if (isPlatformKlibUniqueName(dep) && visitedPlat.add(lowerDep)) {
                        queue.addLast(dep)
                    }
                }
            }
        }

        if (platformByUnique.isNotEmpty()) {
            val klibTargetStem = KLIB_STEM
            if (klibTargetStem !in groupMetaByStem) {
                groupMetaByStem[klibTargetStem] = KNodeSharedLibraryGroupPlan(
                    stem = klibTargetStem,
                    tierOrder = TIER_KLIB,
                    isCoreRuntime = true
                )
            }
            val targetList = manifestsByStem.getOrPut(klibTargetStem) { mutableListOf() }
            val existingUnique = targetList.mapTo(HashSet()) { it.uniqueName.lowercase(Locale.ROOT) }
            for ((lowerPlat, info) in platformByUnique) {
                if (existingUnique.add(lowerPlat)) {
                    targetList.add(info)
                }
                stemByUniqueName[lowerPlat] = klibTargetStem
            }
        }

        if (manifestsByStem.isEmpty()) return emptyList()

        val depsByStem = linkedMapOf<String, LinkedHashSet<String>>()
        val dependentsByStem = linkedMapOf<String, LinkedHashSet<String>>()
        for (stem in manifestsByStem.keys) {
            depsByStem[stem] = linkedSetOf()
            dependentsByStem[stem] = linkedSetOf()
        }

        for ((stem, groupManifests) in manifestsByStem) {
            for (manifest in groupManifests) {
                for (depUnique in manifest.depends) {
                    val targetStem = stemByUniqueName[depUnique.lowercase(Locale.ROOT)] ?: continue
                    if (targetStem != stem) {
                        depsByStem.getValue(stem).add(targetStem)
                        dependentsByStem.getValue(targetStem).add(stem)
                    }
                }
            }

            val meta = groupMetaByStem.getValue(stem)
            if (stem != KLIB_STEM && KLIB_STEM in manifestsByStem) {
                depsByStem.getValue(stem).add(KLIB_STEM)
                dependentsByStem.getValue(KLIB_STEM).add(stem)
            }
            if (stem != KLIB_STEM && stem != CORE_STEM && CORE_STEM in manifestsByStem && !meta.isCoreRuntime) {
                depsByStem.getValue(stem).add(CORE_STEM)
                dependentsByStem.getValue(CORE_STEM).add(stem)
            }
            if (stem != CORE_STEM && meta.tierOrder >= TIER_DESKTOP && !meta.isCoreRuntime) {
                val desktopStem = desktopStemForKonanTarget(normTarget)
                if (desktopStem != stem && desktopStem in manifestsByStem && meta.isDynamicModule) {
                    val referencesDesktop = groupManifests.any { m ->
                        m.depends.any { d -> stemByUniqueName[d.lowercase(Locale.ROOT)] == desktopStem }
                    }
                    if (referencesDesktop) {
                        depsByStem.getValue(stem).add(desktopStem)
                        dependentsByStem.getValue(desktopStem).add(stem)
                    }
                }
            }
        }

        val inDegree = linkedMapOf<String, Int>()
        for (stem in manifestsByStem.keys) {
            inDegree[stem] = depsByStem.getValue(stem).size
        }

        val ready = PriorityQueue<String>(
            compareBy<String> { groupMetaByStem.getValue(it).tierOrder }.thenBy { it }
        )
        for ((stem, deg) in inDegree) {
            if (deg == 0) {
                ready.add(stem)
            }
        }

        val orderedStems = mutableListOf<String>()
        while (ready.isNotEmpty()) {
            val current = ready.poll()
            orderedStems.add(current)
            for (dependent in dependentsByStem.getValue(current)) {
                val nextDeg = inDegree.getValue(dependent) - 1
                inDegree[dependent] = nextDeg
                if (nextDeg == 0) {
                    ready.add(dependent)
                }
            }
        }

        if (orderedStems.size != manifestsByStem.size) {
            val cyclic = manifestsByStem.keys.filter { it !in orderedStems }
            throw GradleException(
                "Circular shared-library dependency detected among KNode klib groups: ${cyclic.joinToString(", ")}"
            )
        }

        return orderedStems.map { stem ->
            val meta = groupMetaByStem.getValue(stem)
            val sortedGroupManifests = sortGroupManifestsTopologically(manifestsByStem.getValue(stem))
            val orderedDeps = depsByStem.getValue(stem)
                .sortedWith(compareBy<String> { groupMetaByStem.getValue(it).tierOrder }.thenBy { it })

            val linkDirectly = !(lazyLoadModules && meta.isDynamicModule)
            KNodeSharedLibraryPlan(
                stem = stem,
                tierOrder = meta.tierOrder,
                sharedLibraryFileName = formatSharedLibraryFileName(stem, normTarget),
                importLibraryFileName = formatImportLibraryFileName(stem, normTarget),
                konanTarget = normTarget,
                klibFiles = sortedGroupManifests.map { it.klibFile },
                uniqueNames = sortedGroupManifests.map { it.uniqueName },
                dependencyStems = orderedDeps,
                isCoreRuntime = meta.isCoreRuntime,
                isDynamicModule = meta.isDynamicModule,
                isExtension = meta.isExtension,
                isTestingFramework = meta.isTestingFramework,
                linkDirectlyIntoConsumer = linkDirectly,
                stageBesideExecutable = true
            )
        }
    }

    private fun sortGroupManifestsTopologically(
        groupManifests: List<KNodeKlibManifestInfo>
    ): List<KNodeKlibManifestInfo> {
        if (groupManifests.size <= 1) return groupManifests
        val byKey = linkedMapOf<String, KNodeKlibManifestInfo>()
        for (m in groupManifests) {
            byKey[m.uniqueName.lowercase(Locale.ROOT)] = m
        }
        val inDegree = linkedMapOf<String, Int>()
        val dependents = linkedMapOf<String, MutableList<String>>()
        for (key in byKey.keys) {
            inDegree[key] = 0
            dependents[key] = mutableListOf()
        }
        for ((key, info) in byKey) {
            val uniqueDeps = LinkedHashSet<String>()
            for (dep in info.depends) {
                val depKey = dep.lowercase(Locale.ROOT)
                if (depKey != key && depKey in byKey && uniqueDeps.add(depKey)) {
                    dependents.getValue(depKey).add(key)
                    inDegree[key] = inDegree.getValue(key) + 1
                }
            }
        }
        val ready = PriorityQueue<String>(
            compareBy<String> { intraGroupRank(byKey.getValue(it).uniqueName) }.thenBy { it }
        )
        for ((key, deg) in inDegree) {
            if (deg == 0) ready.add(key)
        }
        val result = ArrayList<KNodeKlibManifestInfo>(byKey.size)
        while (ready.isNotEmpty()) {
            val current = ready.poll()
            result.add(byKey.getValue(current))
            for (child in dependents.getValue(current)) {
                val updated = inDegree.getValue(child) - 1
                inDegree[child] = updated
                if (updated == 0) ready.add(child)
            }
        }
        if (result.size < byKey.size) {
            val remaining = byKey.keys.filter { k -> result.none { it.uniqueName.lowercase(Locale.ROOT) == k } }
                .sortedBy { intraGroupRank(byKey.getValue(it).uniqueName) }
            for (k in remaining) {
                result.add(byKey.getValue(k))
            }
        }
        return result
    }

    private fun intraGroupRank(uniqueName: String): Int {
        val lower = uniqueName.lowercase(Locale.ROOT)
        return when {
            lower == "stdlib" || lower == "org.jetbrains.kotlin.native.stdlib" -> 0
            isPlatformKlibUniqueName(lower) -> 1
            lower.startsWith("org.jetbrains.kotlinx:atomicfu-cinterop-") -> 2
            lower.startsWith("org.jetbrains.kotlinx:atomicfu") -> 3
            lower.startsWith("org.jetbrains.kotlinx:kotlinx-coroutines") -> 4
            lower == "com.nexustools.knode:common" || lower == "knode:common" -> 5
            lower == "com.nexustools.knode:system" || lower == "knode:system" -> 6
            lower == "com.nexustools.knode:apple" || lower == "knode:apple" -> 7
            else -> 10
        }
    }

    /**
     * Convenience helper constructing synthetic manifests for every core/desktop/module/extension/jest group
     * supported by this catalog (used for planning previews and verification tests).
     */
    open fun buildCanonicalManifestSet(
        konanTarget: String,
        includeDesktop: Boolean = true,
        includeAllModules: Boolean = true,
        includedExtensions: Set<String> = emptySet(),
        includeJest: Boolean = false
    ): List<KNodeKlibManifestInfo> {
        val result = mutableListOf<KNodeKlibManifestInfo>()
        result.add(KNodeKlibManifestInfo(File("stdlib.klib"), "stdlib"))
        result.add(
            KNodeKlibManifestInfo(
                klibFile = File("knode-common.klib"),
                uniqueName = "com.nexustools.knode:common",
                depends = listOf("stdlib")
            )
        )
        result.add(
            KNodeKlibManifestInfo(
                klibFile = File("knode-system.klib"),
                uniqueName = "com.nexustools.knode:system",
                depends = listOf("stdlib", "com.nexustools.knode:common")
            )
        )
        if (isMacOsKonanTarget(konanTarget)) {
            result.add(
                KNodeKlibManifestInfo(
                    klibFile = File("knode-apple.klib"),
                    uniqueName = "com.nexustools.knode:apple",
                    depends = listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode:system")
                )
            )
        }
        if (includeDesktop) {
            result.add(
                KNodeKlibManifestInfo(
                    klibFile = File("knode-desktop.klib"),
                    uniqueName = "com.nexustools.knode:desktop",
                    depends = listOf("stdlib", "com.nexustools.knode:common", "com.nexustools.knode:system")
                )
            )
        }
        if (includeAllModules) {
            for (mod in KNodeBuiltinModuleDescriptor.values()) {
                val depUniqueNames = buildList {
                    add("com.nexustools.knode:common")
                    add("com.nexustools.knode:system")
                    if (includeDesktop) {
                        add("com.nexustools.knode:desktop")
                    }
                    for (depModName in mod.directModuleDependencies) {
                        val depMod = KNodeBuiltinModuleDescriptor.requireByName(depModName)
                        add("com.nexustools.knode.modules:${depMod.mavenArtifactId}")
                    }
                }
                result.add(
                    KNodeKlibManifestInfo(
                        klibFile = File("${mod.sharedLibStem}.klib"),
                        uniqueName = "com.nexustools.knode.modules:${mod.mavenArtifactId}",
                        depends = depUniqueNames
                    )
                )
            }
        }
        for (extPath in includedExtensions) {
            val normalized = KNodeExtensionsConfig.normalizeExtensionPath(extPath)
            val extUnique = extensionPathToUniqueName(normalized) ?: continue
            val extStem = findExtensionSharedLibStem(extUnique.lowercase(Locale.ROOT), "") ?: continue
            result.add(
                KNodeKlibManifestInfo(
                    klibFile = File("$extStem.klib"),
                    uniqueName = extUnique,
                    depends = listOf("com.nexustools.knode:common", "com.nexustools.knode:system")
                )
            )
        }
        if (includeJest) {
            result.add(
                KNodeKlibManifestInfo(
                    klibFile = File("knode-jest-core.klib"),
                    uniqueName = "com.nexustools.knode.jest:core",
                    depends = listOf(
                        "com.nexustools.knode:common",
                        "com.nexustools.knode.modules:fs",
                        "com.nexustools.knode.modules:path",
                        "com.nexustools.knode.modules:timers"
                    )
                )
            )
        }
        return result
    }

    /**
     * Formats the output shared library filename for [stem] on [konanTarget]:
     * - Windows: `<stem>.dll` (strictly WITHOUT `lib` prefix)
     * - Linux: `lib<stem>.so`
     * - macOS / Apple: `lib<stem>.dylib`
     */
    open fun formatSharedLibraryFileName(stem: String, konanTarget: String): String =
        when {
            isWindowsKonanTarget(konanTarget) -> "$stem.dll"
            isMacOsKonanTarget(konanTarget) || isAppleKonanTarget(konanTarget) -> "lib$stem.dylib"
            else -> "lib$stem.so"
        }

    /**
     * Formats the import library filename paired with Windows DLLs (`<stem>.dll.a`), or `null` elsewhere.
     */
    open fun formatImportLibraryFileName(stem: String, konanTarget: String): String? =
        if (isWindowsKonanTarget(konanTarget)) "$stem.dll.a" else null

    protected open fun isKonanRuntimeKlib(lowerUnique: String, lowerShort: String): Boolean =
        lowerUnique == "stdlib" ||
            lowerUnique == "org.jetbrains.kotlin.native.stdlib" ||
            lowerUnique.startsWith("org.jetbrains.kotlin:kotlin-stdlib") ||
            isPlatformKlibUniqueName(lowerUnique) ||
            lowerUnique.startsWith("org.jetbrains.kotlinx:atomicfu") ||
            lowerUnique.startsWith("org.jetbrains.kotlinx:kotlinx-atomicfu") ||
            lowerUnique.startsWith("org.jetbrains.kotlinx:kotlinx-coroutines") ||
            lowerShort == "stdlib" ||
            lowerShort == "atomicfu" ||
            lowerShort == "kotlinx-coroutines-core"

    protected open fun isCoreRuntimeKlib(lowerUnique: String, lowerShort: String): Boolean {
        return lowerUnique == "com.nexustools.knode:common" ||
            lowerUnique == "knode:common" ||
            lowerUnique == "com.nexustools.knode:system" ||
            lowerUnique == "knode:system" ||
            lowerUnique == "com.nexustools.knode:apple" ||
            lowerUnique == "knode:apple" ||
            lowerUnique.startsWith("com.nexustools.knode:common-cinterop-") ||
            lowerUnique.startsWith("com.nexustools.knode:system-cinterop-") ||
            lowerUnique.startsWith("com.nexustools.knode:apple-cinterop-")
    }

    protected open fun isDesktopRuntimeKlib(lowerUnique: String, lowerShort: String): Boolean =
        lowerUnique == "com.nexustools.knode:desktop" ||
            lowerUnique == "knode:desktop" ||
            lowerUnique.startsWith("com.nexustools.knode:desktop-cinterop-") ||
            lowerUnique == "desktop" ||
            lowerUnique == "knode-desktop"

    protected open fun findBuiltinModuleDescriptor(
        lowerUnique: String,
        lowerShort: String
    ): KNodeBuiltinModuleDescriptor? {
        for (descriptor in KNodeBuiltinModuleDescriptor.values()) {
            val mavenUnique = "com.nexustools.knode.modules:${descriptor.mavenArtifactId}"
            val colonUnique = "knode:modules:${descriptor.mavenArtifactId}"
            val flatUnique = "knode-${descriptor.mavenArtifactId}"
            if (lowerUnique == mavenUnique ||
                lowerUnique == colonUnique ||
                lowerUnique == flatUnique ||
                lowerUnique == descriptor.sharedLibStem ||
                lowerShort == descriptor.sharedLibStem ||
                lowerUnique == descriptor.mavenArtifactId
            ) {
                return descriptor
            }
        }
        return null
    }

    protected open fun findExtensionSharedLibStem(lowerUnique: String, lowerShort: String): String? {
        for ((key, stem) in EXTENSION_UNIQUE_TO_STEM) {
            if (lowerUnique == key || lowerUnique.startsWith("$key-cinterop-") || lowerShort == stem) {
                return stem
            }
        }
        if (lowerUnique.startsWith("com.nexustools.knode.extensions.")) {
            val colonParts = lowerUnique.removePrefix("com.nexustools.knode.extensions.")
                .substringBefore("-cinterop-")
                .replace(':', '-')
                .replace('.', '-')
            return "knode-ext-$colonParts"
        }
        if (lowerUnique.startsWith("com.nexustools.knode.extensions:")) {
            val extName = lowerUnique.removePrefix("com.nexustools.knode.extensions:")
                .substringBefore("-cinterop-")
                .replace('.', '-')
            return "knode-ext-$extName"
        }
        return null
    }

    protected open fun isJestKlib(lowerUnique: String, lowerShort: String): Boolean =
        lowerUnique == "com.nexustools.knode.jest:core" ||
            lowerUnique == "com.nexustools.knode.jest:cli" ||
            lowerUnique == "com.nexustools.knode:jest-core" ||
            lowerUnique == "com.nexustools.knode:jest-cli" ||
            lowerUnique == "knode:jest:core" ||
            lowerUnique == "knode:jest:cli" ||
            lowerShort == "knode-jest"

    protected open fun extensionPathToUniqueName(normalizedPath: String): String? =
        EXTENSION_PATH_TO_UNIQUE[normalizedPath]

    companion object {
        const val KLIB_STEM = "klib"
        const val CORE_STEM = "knode"
        const val JEST_STEM = "knode-jest"

        const val TIER_KLIB = 0
        const val TIER_CORE = 10
        const val TIER_DESKTOP = 20
        const val TIER_MODULES = 30
        const val TIER_EXTENSIONS = 40
        const val TIER_TESTING = 50

        private val EXTENSION_PATH_TO_UNIQUE: Map<String, String> = linkedMapOf(
            KNodeExtensionsConfig.MODULE_BINARY_CODECS to "com.nexustools.knode.extensions:binarycodecs",
            KNodeExtensionsConfig.MODULE_IPC to "com.nexustools.knode.extensions:ipc",
            KNodeExtensionsConfig.MODULE_HTMLPARSER to "com.nexustools.knode.extensions:htmlparser",
            KNodeExtensionsConfig.MODULE_WEBSOCKETS_COMMON to "com.nexustools.knode.extensions.websockets:common",
            KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT to "com.nexustools.knode.extensions.websockets:client",
            KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER to "com.nexustools.knode.extensions.websockets:server",
            KNodeExtensionsConfig.MODULE_SOCKETIO_COMMON to "com.nexustools.knode.extensions.socket.io:common",
            KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT to "com.nexustools.knode.extensions.socket.io:client",
            KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER to "com.nexustools.knode.extensions.socket.io:server",
            KNodeExtensionsConfig.MODULE_FTP_COMMON to "com.nexustools.knode.extensions.ftp:common",
            KNodeExtensionsConfig.MODULE_FTP_CLIENT to "com.nexustools.knode.extensions.ftp:client",
            KNodeExtensionsConfig.MODULE_FTP_SERVER to "com.nexustools.knode.extensions.ftp:server",
            KNodeExtensionsConfig.MODULE_MAIL_COMMON to "com.nexustools.knode.extensions.mail:common",
            KNodeExtensionsConfig.MODULE_MAIL_SMTP to "com.nexustools.knode.extensions.mail:smtp",
            KNodeExtensionsConfig.MODULE_MAIL_IMAP to "com.nexustools.knode.extensions.mail:imap",
            KNodeExtensionsConfig.MODULE_MAIL_POP3 to "com.nexustools.knode.extensions.mail:pop3",
            KNodeExtensionsConfig.MODULE_MYSQL to "com.nexustools.knode.extensions:mysql",
            KNodeExtensionsConfig.MODULE_WEBRTC to "com.nexustools.knode.extensions:webrtc",
            KNodeExtensionsConfig.MODULE_GAMEPAD to "com.nexustools.knode.extensions:gamepad",
            KNodeExtensionsConfig.MODULE_NULLLOGGER to "com.nexustools.knode.extensions:nulllogger",
            KNodeExtensionsConfig.MODULE_FETCHCACHE to "com.nexustools.knode.extensions:fetchcache",
            KNodeExtensionsConfig.MODULE_AITOOLING to "com.nexustools.knode.extensions:aitooling",
            KNodeExtensionsConfig.MODULE_DAEMON to "com.nexustools.knode.extensions:daemon",
            KNodeExtensionsConfig.MODULE_LOCATION to "com.nexustools.knode.extensions:location",
            KNodeExtensionsConfig.MODULE_USB to "com.nexustools.knode.extensions:usb",
            KNodeExtensionsConfig.MODULE_BLUETOOTH to "com.nexustools.knode.extensions:bluetooth",
            KNodeExtensionsConfig.MODULE_WEBAUTHN to "com.nexustools.knode.extensions:webauthn",
            KNodeExtensionsConfig.MODULE_SCHEMA to "com.nexustools.knode.extensions:schema"
        )

        private val EXTENSION_UNIQUE_TO_STEM: Map<String, String> = linkedMapOf(
            "com.nexustools.knode.extensions:binarycodecs" to "knode-ext-binarycodecs",
            "com.nexustools.knode.extensions:ipc" to "knode-ext-ipc",
            "com.nexustools.knode.extensions:htmlparser" to "knode-ext-htmlparser",
            "com.nexustools.knode.extensions.websockets:common" to "knode-ext-websockets-common",
            "com.nexustools.knode.extensions.websockets:client" to "knode-ext-websockets-client",
            "com.nexustools.knode.extensions.websockets:server" to "knode-ext-websockets-server",
            "com.nexustools.knode.extensions.socket.io:common" to "knode-ext-socket-io-common",
            "com.nexustools.knode.extensions.socket.io:client" to "knode-ext-socket-io-client",
            "com.nexustools.knode.extensions.socket.io:server" to "knode-ext-socket-io-server",
            "com.nexustools.knode.extensions.ftp:common" to "knode-ext-ftp-common",
            "com.nexustools.knode.extensions.ftp:client" to "knode-ext-ftp-client",
            "com.nexustools.knode.extensions.ftp:server" to "knode-ext-ftp-server",
            "com.nexustools.knode.extensions.mail:common" to "knode-ext-mail-common",
            "com.nexustools.knode.extensions.mail:smtp" to "knode-ext-mail-smtp",
            "com.nexustools.knode.extensions.mail:imap" to "knode-ext-mail-imap",
            "com.nexustools.knode.extensions.mail:pop3" to "knode-ext-mail-pop3",
            "com.nexustools.knode.extensions:mysql" to "knode-ext-mysql",
            "com.nexustools.knode.extensions:webrtc" to "knode-ext-webrtc",
            "com.nexustools.knode.extensions:gamepad" to "knode-ext-gamepad",
            "com.nexustools.knode.extensions:nulllogger" to "knode-ext-nulllogger",
            "com.nexustools.knode.extensions:fetchcache" to "knode-ext-fetchcache",
            "com.nexustools.knode.extensions:aitooling" to "knode-ext-aitooling",
            "com.nexustools.knode.extensions:daemon" to "knode-ext-daemon",
            "com.nexustools.knode.extensions:location" to "knode-ext-location",
            "com.nexustools.knode.extensions:usb" to "knode-ext-usb",
            "com.nexustools.knode.extensions:bluetooth" to "knode-ext-bluetooth",
            "com.nexustools.knode.extensions:webauthn" to "knode-ext-webauthn",
            "com.nexustools.knode.extensions:schema" to "knode-ext-schema"
        )

        fun toKonanTargetName(rawTarget: String): String {
            return when (val trimmed = rawTarget.trim()) {
                "mingwX64" -> "mingw_x64"
                "mingwArm64" -> "mingw_arm64"
                "mingwX86" -> "mingw_x86"
                "linuxX64" -> "linux_x64"
                "linuxArm64" -> "linux_arm64"
                "macosArm64" -> "macos_arm64"
                "macosX64" -> "macos_x64"
                else -> trimmed
            }
        }

        fun isPlatformKlibUniqueName(uniqueName: String): Boolean =
            uniqueName.lowercase(Locale.ROOT).startsWith("org.jetbrains.kotlin.native.platform.")

        fun cacheStem(uniqueName: String): String =
            uniqueName.replace(':', '_')

        fun cacheArtifactFileName(uniqueName: String, konanTarget: String): String {
            val stem = "${cacheStem(uniqueName)}-cache"
            return when {
                isWindowsKonanTarget(konanTarget) -> "$stem.dll"
                isMacOsKonanTarget(konanTarget) || isAppleKonanTarget(konanTarget) -> "lib$stem.dylib"
                else -> "lib$stem.so"
            }
        }

        fun isWindowsKonanTarget(konanTarget: String): Boolean {
            val lower = konanTarget.lowercase(Locale.ROOT)
            return lower.startsWith("mingw") || lower.startsWith("windows")
        }

        fun isMacOsKonanTarget(konanTarget: String): Boolean =
            konanTarget.lowercase(Locale.ROOT).startsWith("macos")

        fun isLinuxKonanTarget(konanTarget: String): Boolean =
            konanTarget.lowercase(Locale.ROOT).startsWith("linux")

        fun isAppleKonanTarget(konanTarget: String): Boolean {
            val lower = konanTarget.lowercase(Locale.ROOT)
            return lower.startsWith("macos") || lower.startsWith("ios") ||
                lower.startsWith("tvos") || lower.startsWith("watchos")
        }

        fun isNativeDesktopKonanTarget(konanTarget: String): Boolean =
            isWindowsKonanTarget(konanTarget) ||
                isMacOsKonanTarget(konanTarget) ||
                isLinuxKonanTarget(konanTarget)

        fun desktopStemForKonanTarget(konanTarget: String): String =
            when {
                isWindowsKonanTarget(konanTarget) -> "knode-windows"
                isMacOsKonanTarget(konanTarget) -> "knode-macos"
                else -> "knode-linux"
            }
    }
}
