package com.nexustools.knode.gradle

/**
 * DSL configuration for opting into built-in Node.js modules and controlling eager vs lazy dynamic module loading.
 *
 * Consumer apps leave [lazyLoadModules] at `false` so only opted-in modules are linked and eagerly registered.
 * Host JS/NJS runtimes set [lazyLoadModules] to `true` (typically alongside [all]) so `knode-mod-*` shared
 * libraries are staged beside the binary and dynamically loaded on demand via `require(...)`.
 */
open class KNodeModulesConfig {
    /**
     * When `false` (default for consumer applications), selected `knode-mod-<mod>` libraries are linked directly
     * and eagerly registered at startup in generated bootstrap code while unrequested modules are omitted.
     *
     * When `true` (used by NJS NodeJS mode), only core runtime libraries are linked directly into the binary,
     * `KNodeModuleRegistry.lazyDynamicLoadingEnabled = true` is configured, and dynamic module shared libraries
     * are staged alongside the executable for on-demand loading via `LoadLibraryW` / `dlopen`.
     */
    open var lazyLoadModules: Boolean = false

    /**
     * Automatically includes transitive `:modules:*` dependencies required by selected built-in modules.
     */
    open var includeTransitiveModuleDependencies: Boolean = true

    /**
     * Core `:common` facilities (`Buffer`, `EventEmitter`, `process`) are always part of KNode core,
     * but tracked here for uniform DSL opt-in and reporting.
     */
    open var bufferEnabled: Boolean = false
    open var eventsEnabled: Boolean = false
    open var processEnabled: Boolean = false

    /**
     * WebSocket convenience opt-in forwarding into `:extensions:websockets:client` when wired via [KNodeExtension].
     */
    open var webSocketEnabled: Boolean = false

    private val selectedDescriptors = linkedSetOf<KNodeBuiltinModuleDescriptor>()
    private val forcedByDependencies = linkedMapOf<KNodeBuiltinModuleDescriptor, LinkedHashSet<String>>()

    open fun fs() {
        select(KNodeBuiltinModuleDescriptor.FS)
    }

    open fun path() {
        select(KNodeBuiltinModuleDescriptor.PATH)
    }

    open fun os() {
        select(KNodeBuiltinModuleDescriptor.OS)
    }

    open fun http() {
        select(KNodeBuiltinModuleDescriptor.HTTP)
    }

    open fun https() {
        select(KNodeBuiltinModuleDescriptor.HTTPS)
    }

    open fun http2() {
        select(KNodeBuiltinModuleDescriptor.HTTP2)
    }

    open fun crypto() {
        select(KNodeBuiltinModuleDescriptor.CRYPTO)
    }

    open fun zlib() {
        select(KNodeBuiltinModuleDescriptor.ZLIB)
    }

    open fun net() {
        select(KNodeBuiltinModuleDescriptor.NET)
    }

    open fun tls() {
        select(KNodeBuiltinModuleDescriptor.TLS)
    }

    open fun dgram() {
        select(KNodeBuiltinModuleDescriptor.DGRAM)
    }

    open fun dns() {
        select(KNodeBuiltinModuleDescriptor.DNS)
    }

    open fun stream() {
        select(KNodeBuiltinModuleDescriptor.STREAM)
    }

    open fun buffer() {
        bufferEnabled = true
    }

    open fun events() {
        eventsEnabled = true
    }

    open fun url() {
        select(KNodeBuiltinModuleDescriptor.URL)
    }

    open fun querystring() {
        select(KNodeBuiltinModuleDescriptor.QUERYSTRING)
    }

    open fun punycode() {
        select(KNodeBuiltinModuleDescriptor.PUNYCODE)
    }

    open fun util() {
        select(KNodeBuiltinModuleDescriptor.UTIL)
    }

    open fun stringDecoder() {
        select(KNodeBuiltinModuleDescriptor.STRING_DECODER)
    }

    open fun assert() {
        select(KNodeBuiltinModuleDescriptor.ASSERT)
    }

    open fun timers() {
        select(KNodeBuiltinModuleDescriptor.TIMERS)
    }

    open fun process() {
        processEnabled = true
    }

    open fun console() {
        select(KNodeBuiltinModuleDescriptor.CONSOLE)
    }

    open fun tty() {
        select(KNodeBuiltinModuleDescriptor.TTY)
    }

    open fun childProcess() {
        select(KNodeBuiltinModuleDescriptor.CHILD_PROCESS)
    }

    open fun workerThreads() {
        select(KNodeBuiltinModuleDescriptor.WORKER_THREADS)
    }

    open fun cluster() {
        select(KNodeBuiltinModuleDescriptor.CLUSTER)
    }

    open fun readline() {
        select(KNodeBuiltinModuleDescriptor.READLINE)
    }

    open fun perfHooks() {
        select(KNodeBuiltinModuleDescriptor.PERF_HOOKS)
    }

    open fun asyncHooks() {
        select(KNodeBuiltinModuleDescriptor.ASYNC_HOOKS)
    }

    open fun diagnosticsChannel() {
        select(KNodeBuiltinModuleDescriptor.DIAGNOSTICS_CHANNEL)
    }

    open fun webstreams() {
        select(KNodeBuiltinModuleDescriptor.WEBSTREAMS)
    }

    open fun vm() {
        select(KNodeBuiltinModuleDescriptor.VM)
    }

    open fun v8() {
        select(KNodeBuiltinModuleDescriptor.V8)
    }

    open fun inspector() {
        select(KNodeBuiltinModuleDescriptor.INSPECTOR)
    }

    open fun module() {
        select(KNodeBuiltinModuleDescriptor.MODULE)
    }

    open fun fetch() {
        select(KNodeBuiltinModuleDescriptor.FETCH)
    }

    open fun webSocket() {
        webSocketEnabled = true
    }

    /**
     * Enables one or more built-in modules by name (e.g. `"fs"`, `"node:http"`, `"childProcess"`).
     */
    open fun modules(vararg names: String) {
        for (raw in names) {
            val cleaned = raw.trim().removePrefix("node:")
            when (cleaned.lowercase()) {
                "buffer" -> bufferEnabled = true
                "events" -> eventsEnabled = true
                "process" -> processEnabled = true
                "websocket", "ws" -> webSocketEnabled = true
                else -> select(KNodeBuiltinModuleDescriptor.requireByName(raw))
            }
        }
    }

    /**
     * Enables every built-in Node.js module across all 35 loadable modules plus core/websocket helpers.
     */
    open fun all() {
        bufferEnabled = true
        eventsEnabled = true
        processEnabled = true
        for (descriptor in KNodeBuiltinModuleDescriptor.values()) {
            selectedDescriptors.add(descriptor)
        }
    }

    /**
     * Records that a module is required by another module or extension (propagated into eager builds).
     */
    open fun requireModule(moduleName: String, requiredBy: String) {
        val cleaned = moduleName.trim().removePrefix("node:")
        when (cleaned.lowercase()) {
            "buffer" -> bufferEnabled = true
            "events" -> eventsEnabled = true
            "process" -> processEnabled = true
            "websocket", "ws" -> webSocketEnabled = true
            else -> {
                val descriptor = KNodeBuiltinModuleDescriptor.requireByName(moduleName)
                forcedByDependencies.getOrPut(descriptor) { linkedSetOf() }.add(requiredBy)
            }
        }
    }

    /**
     * Clears any explicitly selected or propagated modules.
     */
    open fun clear() {
        selectedDescriptors.clear()
        forcedByDependencies.clear()
        bufferEnabled = false
        eventsEnabled = false
        processEnabled = false
        webSocketEnabled = false
    }

    /**
     * Returns only directly opted-in built-in module descriptors.
     */
    open fun explicitlySelectedModules(): Set<KNodeBuiltinModuleDescriptor> =
        selectedDescriptors.toSet()

    /**
     * Resolves the effective set of built-in modules (directly opted-in, required by extensions, and
     * optionally expanded across transitive `:modules:*` dependencies in deterministic registration order).
     */
    open fun resolveEffectiveModules(): List<KNodeBuiltinModuleDescriptor> {
        val result = linkedSetOf<KNodeBuiltinModuleDescriptor>()
        val seeds = LinkedHashSet<KNodeBuiltinModuleDescriptor>(selectedDescriptors.size + forcedByDependencies.size)
        seeds.addAll(selectedDescriptors)
        seeds.addAll(forcedByDependencies.keys)

        fun visit(descriptor: KNodeBuiltinModuleDescriptor) {
            if (descriptor in result) return
            if (includeTransitiveModuleDependencies) {
                for (depName in descriptor.directModuleDependencies) {
                    visit(KNodeBuiltinModuleDescriptor.requireByName(depName))
                }
            }
            result.add(descriptor)
        }

        for (seed in seeds) {
            visit(seed)
        }
        return result.toList()
    }

    /**
     * Returns Gradle subproject paths (`:modules:<name>`) that should be linked directly at compile/link time.
     * When [lazyLoadModules] is `true`, built-in modules are not statically linked into consumer binaries; instead
     * they are built/staged as dynamic `knode-mod-<mod>` shared libraries for runtime loading.
     */
    open fun directCompileGradlePaths(): List<String> =
        if (lazyLoadModules) {
            emptyList()
        } else {
            resolveEffectiveModules().map { it.gradleProjectPath }
        }

    /**
     * Returns built-in modules staged as external dynamic shared libraries when [lazyLoadModules] is `true`.
     */
    open fun lazyStagedSharedModules(): List<KNodeBuiltinModuleDescriptor> =
        if (lazyLoadModules) {
            resolveEffectiveModules().ifEmpty { KNodeBuiltinModuleDescriptor.values().toList() }
        } else {
            emptyList()
        }

    private fun select(descriptor: KNodeBuiltinModuleDescriptor) {
        selectedDescriptors.add(descriptor)
    }
}
