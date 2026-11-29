package com.nexustools.knode.gradle

/**
 * Compile-time catalog metadata for each of the 35 dynamic/linkable built-in KNode modules.
 */
enum class KNodeBuiltinModuleDescriptor(
    val moduleIdName: String,
    val canonicalName: String,
    val specifier: String,
    val gradleProjectPath: String,
    val mavenArtifactId: String,
    val sharedLibStem: String,
    val nativeRegisterSymbol: String,
    val providerFqn: String,
    val directModuleDependencies: List<String> = emptyList()
) {
    FS(
        moduleIdName = "FS",
        canonicalName = "fs",
        specifier = "node:fs",
        gradleProjectPath = ":modules:fs",
        mavenArtifactId = "fs",
        sharedLibStem = "knode-mod-fs",
        nativeRegisterSymbol = "knode_mod_fs_register",
        providerFqn = "com.nexustools.knode.modules.fs.KNodeFsModuleProvider",
        directModuleDependencies = listOf("stream", "os", "path")
    ),
    PATH(
        moduleIdName = "PATH",
        canonicalName = "path",
        specifier = "node:path",
        gradleProjectPath = ":modules:path",
        mavenArtifactId = "path",
        sharedLibStem = "knode-mod-path",
        nativeRegisterSymbol = "knode_mod_path_register",
        providerFqn = "com.nexustools.knode.modules.path.KNodePathModuleProvider"
    ),
    OS(
        moduleIdName = "OS",
        canonicalName = "os",
        specifier = "node:os",
        gradleProjectPath = ":modules:os",
        mavenArtifactId = "os",
        sharedLibStem = "knode-mod-os",
        nativeRegisterSymbol = "knode_mod_os_register",
        providerFqn = "com.nexustools.knode.modules.os.KNodeOsModuleProvider"
    ),
    STREAM(
        moduleIdName = "STREAM",
        canonicalName = "stream",
        specifier = "node:stream",
        gradleProjectPath = ":modules:stream",
        mavenArtifactId = "stream",
        sharedLibStem = "knode-mod-stream",
        nativeRegisterSymbol = "knode_mod_stream_register",
        providerFqn = "com.nexustools.knode.modules.stream.KNodeStreamModuleProvider"
    ),
    NET(
        moduleIdName = "NET",
        canonicalName = "net",
        specifier = "node:net",
        gradleProjectPath = ":modules:net",
        mavenArtifactId = "net",
        sharedLibStem = "knode-mod-net",
        nativeRegisterSymbol = "knode_mod_net_register",
        providerFqn = "com.nexustools.knode.modules.net.KNodeNetModuleProvider",
        directModuleDependencies = listOf("stream", "dns")
    ),
    TLS(
        moduleIdName = "TLS",
        canonicalName = "tls",
        specifier = "node:tls",
        gradleProjectPath = ":modules:tls",
        mavenArtifactId = "tls",
        sharedLibStem = "knode-mod-tls",
        nativeRegisterSymbol = "knode_mod_tls_register",
        providerFqn = "com.nexustools.knode.modules.tls.KNodeTlsModuleProvider",
        directModuleDependencies = listOf("stream", "net", "crypto", "dns")
    ),
    DGRAM(
        moduleIdName = "DGRAM",
        canonicalName = "dgram",
        specifier = "node:dgram",
        gradleProjectPath = ":modules:dgram",
        mavenArtifactId = "dgram",
        sharedLibStem = "knode-mod-dgram",
        nativeRegisterSymbol = "knode_mod_dgram_register",
        providerFqn = "com.nexustools.knode.modules.dgram.KNodeDgramModuleProvider"
    ),
    DNS(
        moduleIdName = "DNS",
        canonicalName = "dns",
        specifier = "node:dns",
        gradleProjectPath = ":modules:dns",
        mavenArtifactId = "dns",
        sharedLibStem = "knode-mod-dns",
        nativeRegisterSymbol = "knode_mod_dns_register",
        providerFqn = "com.nexustools.knode.modules.dns.KNodeDnsModuleProvider"
    ),
    HTTP(
        moduleIdName = "HTTP",
        canonicalName = "http",
        specifier = "node:http",
        gradleProjectPath = ":modules:http",
        mavenArtifactId = "http",
        sharedLibStem = "knode-mod-http",
        nativeRegisterSymbol = "knode_mod_http_register",
        providerFqn = "com.nexustools.knode.modules.http.KNodeHttpModuleProvider",
        directModuleDependencies = listOf("stream", "net", "dns")
    ),
    HTTPS(
        moduleIdName = "HTTPS",
        canonicalName = "https",
        specifier = "node:https",
        gradleProjectPath = ":modules:https",
        mavenArtifactId = "https",
        sharedLibStem = "knode-mod-https",
        nativeRegisterSymbol = "knode_mod_https_register",
        providerFqn = "com.nexustools.knode.modules.https.KNodeHttpsModuleProvider",
        directModuleDependencies = listOf("http", "tls", "net", "stream", "dns", "crypto")
    ),
    HTTP2(
        moduleIdName = "HTTP2",
        canonicalName = "http2",
        specifier = "node:http2",
        gradleProjectPath = ":modules:http2",
        mavenArtifactId = "http2",
        sharedLibStem = "knode-mod-http2",
        nativeRegisterSymbol = "knode_mod_http2_register",
        providerFqn = "com.nexustools.knode.modules.http2.KNodeHttp2ModuleProvider",
        directModuleDependencies = listOf("stream", "net", "tls", "dns")
    ),
    CRYPTO(
        moduleIdName = "CRYPTO",
        canonicalName = "crypto",
        specifier = "node:crypto",
        gradleProjectPath = ":modules:crypto",
        mavenArtifactId = "crypto",
        sharedLibStem = "knode-mod-crypto",
        nativeRegisterSymbol = "knode_mod_crypto_register",
        providerFqn = "com.nexustools.knode.modules.crypto.KNodeCryptoModuleProvider"
    ),
    ZLIB(
        moduleIdName = "ZLIB",
        canonicalName = "zlib",
        specifier = "node:zlib",
        gradleProjectPath = ":modules:zlib",
        mavenArtifactId = "zlib",
        sharedLibStem = "knode-mod-zlib",
        nativeRegisterSymbol = "knode_mod_zlib_register",
        providerFqn = "com.nexustools.knode.modules.zlib.KNodeZlibModuleProvider"
    ),
    URL(
        moduleIdName = "URL",
        canonicalName = "url",
        specifier = "node:url",
        gradleProjectPath = ":modules:url",
        mavenArtifactId = "url",
        sharedLibStem = "knode-mod-url",
        nativeRegisterSymbol = "knode_mod_url_register",
        providerFqn = "com.nexustools.knode.modules.url.KNodeUrlModuleProvider",
        directModuleDependencies = listOf("punycode")
    ),
    QUERYSTRING(
        moduleIdName = "QUERYSTRING",
        canonicalName = "querystring",
        specifier = "node:querystring",
        gradleProjectPath = ":modules:querystring",
        mavenArtifactId = "querystring",
        sharedLibStem = "knode-mod-querystring",
        nativeRegisterSymbol = "knode_mod_querystring_register",
        providerFqn = "com.nexustools.knode.modules.querystring.KNodeQuerystringModuleProvider"
    ),
    PUNYCODE(
        moduleIdName = "PUNYCODE",
        canonicalName = "punycode",
        specifier = "node:punycode",
        gradleProjectPath = ":modules:punycode",
        mavenArtifactId = "punycode",
        sharedLibStem = "knode-mod-punycode",
        nativeRegisterSymbol = "knode_mod_punycode_register",
        providerFqn = "com.nexustools.knode.modules.punycode.KNodePunycodeModuleProvider"
    ),
    UTIL(
        moduleIdName = "UTIL",
        canonicalName = "util",
        specifier = "node:util",
        gradleProjectPath = ":modules:util",
        mavenArtifactId = "util",
        sharedLibStem = "knode-mod-util",
        nativeRegisterSymbol = "knode_mod_util_register",
        providerFqn = "com.nexustools.knode.modules.util.KNodeUtilModuleProvider"
    ),
    STRING_DECODER(
        moduleIdName = "STRING_DECODER",
        canonicalName = "string_decoder",
        specifier = "node:string_decoder",
        gradleProjectPath = ":modules:string-decoder",
        mavenArtifactId = "string-decoder",
        sharedLibStem = "knode-mod-string-decoder",
        nativeRegisterSymbol = "knode_mod_string_decoder_register",
        providerFqn = "com.nexustools.knode.modules.stringdecoder.KNodeStringDecoderModuleProvider"
    ),
    ASSERT(
        moduleIdName = "ASSERT",
        canonicalName = "assert",
        specifier = "node:assert",
        gradleProjectPath = ":modules:assert",
        mavenArtifactId = "assert",
        sharedLibStem = "knode-mod-assert",
        nativeRegisterSymbol = "knode_mod_assert_register",
        providerFqn = "com.nexustools.knode.modules.assert.KNodeAssertModuleProvider",
        directModuleDependencies = listOf("util")
    ),
    TIMERS(
        moduleIdName = "TIMERS",
        canonicalName = "timers",
        specifier = "node:timers",
        gradleProjectPath = ":modules:timers",
        mavenArtifactId = "timers",
        sharedLibStem = "knode-mod-timers",
        nativeRegisterSymbol = "knode_mod_timers_register",
        providerFqn = "com.nexustools.knode.modules.timers.KNodeTimersModuleProvider"
    ),
    CONSOLE(
        moduleIdName = "CONSOLE",
        canonicalName = "console",
        specifier = "node:console",
        gradleProjectPath = ":modules:console",
        mavenArtifactId = "console",
        sharedLibStem = "knode-mod-console",
        nativeRegisterSymbol = "knode_mod_console_register",
        providerFqn = "com.nexustools.knode.modules.console.KNodeConsoleModuleProvider",
        directModuleDependencies = listOf("util")
    ),
    TTY(
        moduleIdName = "TTY",
        canonicalName = "tty",
        specifier = "node:tty",
        gradleProjectPath = ":modules:tty",
        mavenArtifactId = "tty",
        sharedLibStem = "knode-mod-tty",
        nativeRegisterSymbol = "knode_mod_tty_register",
        providerFqn = "com.nexustools.knode.modules.tty.KNodeTtyModuleProvider",
        directModuleDependencies = listOf("stream")
    ),
    CHILD_PROCESS(
        moduleIdName = "CHILD_PROCESS",
        canonicalName = "child_process",
        specifier = "node:child_process",
        gradleProjectPath = ":modules:child-process",
        mavenArtifactId = "child-process",
        sharedLibStem = "knode-mod-child-process",
        nativeRegisterSymbol = "knode_mod_child_process_register",
        providerFqn = "com.nexustools.knode.modules.childprocess.KNodeChildProcessModuleProvider",
        directModuleDependencies = listOf("stream")
    ),
    WORKER_THREADS(
        moduleIdName = "WORKER_THREADS",
        canonicalName = "worker_threads",
        specifier = "node:worker_threads",
        gradleProjectPath = ":modules:worker-threads",
        mavenArtifactId = "worker-threads",
        sharedLibStem = "knode-mod-worker-threads",
        nativeRegisterSymbol = "knode_mod_worker_threads_register",
        providerFqn = "com.nexustools.knode.modules.workerthreads.KNodeWorkerThreadsModuleProvider",
        directModuleDependencies = listOf("stream")
    ),
    CLUSTER(
        moduleIdName = "CLUSTER",
        canonicalName = "cluster",
        specifier = "node:cluster",
        gradleProjectPath = ":modules:cluster",
        mavenArtifactId = "cluster",
        sharedLibStem = "knode-mod-cluster",
        nativeRegisterSymbol = "knode_mod_cluster_register",
        providerFqn = "com.nexustools.knode.modules.cluster.KNodeClusterModuleProvider",
        directModuleDependencies = listOf("child_process", "os")
    ),
    READLINE(
        moduleIdName = "READLINE",
        canonicalName = "readline",
        specifier = "node:readline",
        gradleProjectPath = ":modules:readline",
        mavenArtifactId = "readline",
        sharedLibStem = "knode-mod-readline",
        nativeRegisterSymbol = "knode_mod_readline_register",
        providerFqn = "com.nexustools.knode.modules.readline.KNodeReadlineModuleProvider"
    ),
    PERF_HOOKS(
        moduleIdName = "PERF_HOOKS",
        canonicalName = "perf_hooks",
        specifier = "node:perf_hooks",
        gradleProjectPath = ":modules:perf-hooks",
        mavenArtifactId = "perf-hooks",
        sharedLibStem = "knode-mod-perf-hooks",
        nativeRegisterSymbol = "knode_mod_perf_hooks_register",
        providerFqn = "com.nexustools.knode.modules.perfhooks.KNodePerfHooksModuleProvider"
    ),
    ASYNC_HOOKS(
        moduleIdName = "ASYNC_HOOKS",
        canonicalName = "async_hooks",
        specifier = "node:async_hooks",
        gradleProjectPath = ":modules:async-hooks",
        mavenArtifactId = "async-hooks",
        sharedLibStem = "knode-mod-async-hooks",
        nativeRegisterSymbol = "knode_mod_async_hooks_register",
        providerFqn = "com.nexustools.knode.modules.asynchooks.KNodeAsyncHooksModuleProvider"
    ),
    DIAGNOSTICS_CHANNEL(
        moduleIdName = "DIAGNOSTICS_CHANNEL",
        canonicalName = "diagnostics_channel",
        specifier = "node:diagnostics_channel",
        gradleProjectPath = ":modules:diagnostics-channel",
        mavenArtifactId = "diagnostics-channel",
        sharedLibStem = "knode-mod-diagnostics-channel",
        nativeRegisterSymbol = "knode_mod_diagnostics_channel_register",
        providerFqn = "com.nexustools.knode.modules.diagnosticschannel.KNodeDiagnosticsChannelModuleProvider"
    ),
    VM(
        moduleIdName = "VM",
        canonicalName = "vm",
        specifier = "node:vm",
        gradleProjectPath = ":modules:vm",
        mavenArtifactId = "vm",
        sharedLibStem = "knode-mod-vm",
        nativeRegisterSymbol = "knode_mod_vm_register",
        providerFqn = "com.nexustools.knode.modules.vm.KNodeVmModuleProvider"
    ),
    V8(
        moduleIdName = "V8",
        canonicalName = "v8",
        specifier = "node:v8",
        gradleProjectPath = ":modules:v8",
        mavenArtifactId = "v8",
        sharedLibStem = "knode-mod-v8",
        nativeRegisterSymbol = "knode_mod_v8_register",
        providerFqn = "com.nexustools.knode.modules.v8.KNodeV8ModuleProvider"
    ),
    INSPECTOR(
        moduleIdName = "INSPECTOR",
        canonicalName = "inspector",
        specifier = "node:inspector",
        gradleProjectPath = ":modules:inspector",
        mavenArtifactId = "inspector",
        sharedLibStem = "knode-mod-inspector",
        nativeRegisterSymbol = "knode_mod_inspector_register",
        providerFqn = "com.nexustools.knode.modules.inspector.KNodeInspectorModuleProvider"
    ),
    MODULE(
        moduleIdName = "MODULE",
        canonicalName = "module",
        specifier = "node:module",
        gradleProjectPath = ":modules:module",
        mavenArtifactId = "module",
        sharedLibStem = "knode-mod-module",
        nativeRegisterSymbol = "knode_mod_module_register",
        providerFqn = "com.nexustools.knode.modules.module.KNodeModuleModuleProvider"
    ),
    FETCH(
        moduleIdName = "FETCH",
        canonicalName = "fetch",
        specifier = "node:fetch",
        gradleProjectPath = ":modules:fetch",
        mavenArtifactId = "fetch",
        sharedLibStem = "knode-mod-fetch",
        nativeRegisterSymbol = "knode_mod_fetch_register",
        providerFqn = "com.nexustools.knode.modules.fetch.KNodeFetchModuleProvider",
        directModuleDependencies = listOf("http", "https", "zlib", "stream", "crypto")
    ),
    WEBSTREAMS(
        moduleIdName = "WEBSTREAMS",
        canonicalName = "webstreams",
        specifier = "node:stream/web",
        gradleProjectPath = ":modules:webstreams",
        mavenArtifactId = "webstreams",
        sharedLibStem = "knode-mod-webstreams",
        nativeRegisterSymbol = "knode_mod_webstreams_register",
        providerFqn = "com.nexustools.knode.modules.webstreams.KNodeWebstreamsModuleProvider"
    );

    companion object {
        /**
         * Canonicalizes a Node module name, specifier, camelCase property, or Gradle artifact name.
         */
        fun findByNameOrNull(rawName: String): KNodeBuiltinModuleDescriptor? {
            val cleaned = rawName.trim().removePrefix("node:")
            val snake = when (cleaned) {
                "stream/web" -> "webstreams"
                "stringDecoder" -> "string_decoder"
                "childProcess" -> "child_process"
                "workerThreads" -> "worker_threads"
                "perfHooks" -> "perf_hooks"
                "asyncHooks" -> "async_hooks"
                "diagnosticsChannel" -> "diagnostics_channel"
                else -> cleaned.replace('-', '_').lowercase()
            }
            for (entry in values()) {
                if (entry.canonicalName == snake ||
                    entry.mavenArtifactId.equals(cleaned, ignoreCase = true) ||
                    entry.sharedLibStem.equals(cleaned, ignoreCase = true) ||
                    entry.specifier.equals(rawName.trim(), ignoreCase = true)
                ) {
                    return entry
                }
            }
            return null
        }

        /**
         * Finds a [KNodeBuiltinModuleDescriptor] by name or fails fast with [IllegalArgumentException].
         */
        fun requireByName(rawName: String): KNodeBuiltinModuleDescriptor =
            findByNameOrNull(rawName)
                ?: throw IllegalArgumentException("Unknown KNode built-in module: '$rawName'")
    }
}
