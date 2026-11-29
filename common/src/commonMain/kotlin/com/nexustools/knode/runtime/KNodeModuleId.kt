package com.nexustools.knode.runtime

/**
 * Canonical identifiers and loading metadata for all 35 built-in `knode` modules.
 */
enum class KNodeModuleId(
    val moduleName: String,
    val specifier: String,
    val sharedLibStem: String,
    val nativeRegisterSymbol: String,
    val providerClassName: String
) {
    FS(
        moduleName = "fs",
        specifier = "node:fs",
        sharedLibStem = "knode-mod-fs",
        nativeRegisterSymbol = "knode_mod_fs_register",
        providerClassName = "com.nexustools.knode.modules.fs.KNodeFsModuleProvider"
    ),
    PATH(
        moduleName = "path",
        specifier = "node:path",
        sharedLibStem = "knode-mod-path",
        nativeRegisterSymbol = "knode_mod_path_register",
        providerClassName = "com.nexustools.knode.modules.path.KNodePathModuleProvider"
    ),
    OS(
        moduleName = "os",
        specifier = "node:os",
        sharedLibStem = "knode-mod-os",
        nativeRegisterSymbol = "knode_mod_os_register",
        providerClassName = "com.nexustools.knode.modules.os.KNodeOsModuleProvider"
    ),
    STREAM(
        moduleName = "stream",
        specifier = "node:stream",
        sharedLibStem = "knode-mod-stream",
        nativeRegisterSymbol = "knode_mod_stream_register",
        providerClassName = "com.nexustools.knode.modules.stream.KNodeStreamModuleProvider"
    ),
    NET(
        moduleName = "net",
        specifier = "node:net",
        sharedLibStem = "knode-mod-net",
        nativeRegisterSymbol = "knode_mod_net_register",
        providerClassName = "com.nexustools.knode.modules.net.KNodeNetModuleProvider"
    ),
    TLS(
        moduleName = "tls",
        specifier = "node:tls",
        sharedLibStem = "knode-mod-tls",
        nativeRegisterSymbol = "knode_mod_tls_register",
        providerClassName = "com.nexustools.knode.modules.tls.KNodeTlsModuleProvider"
    ),
    DGRAM(
        moduleName = "dgram",
        specifier = "node:dgram",
        sharedLibStem = "knode-mod-dgram",
        nativeRegisterSymbol = "knode_mod_dgram_register",
        providerClassName = "com.nexustools.knode.modules.dgram.KNodeDgramModuleProvider"
    ),
    DNS(
        moduleName = "dns",
        specifier = "node:dns",
        sharedLibStem = "knode-mod-dns",
        nativeRegisterSymbol = "knode_mod_dns_register",
        providerClassName = "com.nexustools.knode.modules.dns.KNodeDnsModuleProvider"
    ),
    HTTP(
        moduleName = "http",
        specifier = "node:http",
        sharedLibStem = "knode-mod-http",
        nativeRegisterSymbol = "knode_mod_http_register",
        providerClassName = "com.nexustools.knode.modules.http.KNodeHttpModuleProvider"
    ),
    HTTPS(
        moduleName = "https",
        specifier = "node:https",
        sharedLibStem = "knode-mod-https",
        nativeRegisterSymbol = "knode_mod_https_register",
        providerClassName = "com.nexustools.knode.modules.https.KNodeHttpsModuleProvider"
    ),
    HTTP2(
        moduleName = "http2",
        specifier = "node:http2",
        sharedLibStem = "knode-mod-http2",
        nativeRegisterSymbol = "knode_mod_http2_register",
        providerClassName = "com.nexustools.knode.modules.http2.KNodeHttp2ModuleProvider"
    ),
    CRYPTO(
        moduleName = "crypto",
        specifier = "node:crypto",
        sharedLibStem = "knode-mod-crypto",
        nativeRegisterSymbol = "knode_mod_crypto_register",
        providerClassName = "com.nexustools.knode.modules.crypto.KNodeCryptoModuleProvider"
    ),
    ZLIB(
        moduleName = "zlib",
        specifier = "node:zlib",
        sharedLibStem = "knode-mod-zlib",
        nativeRegisterSymbol = "knode_mod_zlib_register",
        providerClassName = "com.nexustools.knode.modules.zlib.KNodeZlibModuleProvider"
    ),
    URL(
        moduleName = "url",
        specifier = "node:url",
        sharedLibStem = "knode-mod-url",
        nativeRegisterSymbol = "knode_mod_url_register",
        providerClassName = "com.nexustools.knode.modules.url.KNodeUrlModuleProvider"
    ),
    QUERYSTRING(
        moduleName = "querystring",
        specifier = "node:querystring",
        sharedLibStem = "knode-mod-querystring",
        nativeRegisterSymbol = "knode_mod_querystring_register",
        providerClassName = "com.nexustools.knode.modules.querystring.KNodeQuerystringModuleProvider"
    ),
    PUNYCODE(
        moduleName = "punycode",
        specifier = "node:punycode",
        sharedLibStem = "knode-mod-punycode",
        nativeRegisterSymbol = "knode_mod_punycode_register",
        providerClassName = "com.nexustools.knode.modules.punycode.KNodePunycodeModuleProvider"
    ),
    UTIL(
        moduleName = "util",
        specifier = "node:util",
        sharedLibStem = "knode-mod-util",
        nativeRegisterSymbol = "knode_mod_util_register",
        providerClassName = "com.nexustools.knode.modules.util.KNodeUtilModuleProvider"
    ),
    STRING_DECODER(
        moduleName = "string_decoder",
        specifier = "node:string_decoder",
        sharedLibStem = "knode-mod-string-decoder",
        nativeRegisterSymbol = "knode_mod_string_decoder_register",
        providerClassName = "com.nexustools.knode.modules.stringdecoder.KNodeStringDecoderModuleProvider"
    ),
    ASSERT(
        moduleName = "assert",
        specifier = "node:assert",
        sharedLibStem = "knode-mod-assert",
        nativeRegisterSymbol = "knode_mod_assert_register",
        providerClassName = "com.nexustools.knode.modules.assert.KNodeAssertModuleProvider"
    ),
    TIMERS(
        moduleName = "timers",
        specifier = "node:timers",
        sharedLibStem = "knode-mod-timers",
        nativeRegisterSymbol = "knode_mod_timers_register",
        providerClassName = "com.nexustools.knode.modules.timers.KNodeTimersModuleProvider"
    ),
    CONSOLE(
        moduleName = "console",
        specifier = "node:console",
        sharedLibStem = "knode-mod-console",
        nativeRegisterSymbol = "knode_mod_console_register",
        providerClassName = "com.nexustools.knode.modules.console.KNodeConsoleModuleProvider"
    ),
    TTY(
        moduleName = "tty",
        specifier = "node:tty",
        sharedLibStem = "knode-mod-tty",
        nativeRegisterSymbol = "knode_mod_tty_register",
        providerClassName = "com.nexustools.knode.modules.tty.KNodeTtyModuleProvider"
    ),
    CHILD_PROCESS(
        moduleName = "child_process",
        specifier = "node:child_process",
        sharedLibStem = "knode-mod-child-process",
        nativeRegisterSymbol = "knode_mod_child_process_register",
        providerClassName = "com.nexustools.knode.modules.childprocess.KNodeChildProcessModuleProvider"
    ),
    WORKER_THREADS(
        moduleName = "worker_threads",
        specifier = "node:worker_threads",
        sharedLibStem = "knode-mod-worker-threads",
        nativeRegisterSymbol = "knode_mod_worker_threads_register",
        providerClassName = "com.nexustools.knode.modules.workerthreads.KNodeWorkerThreadsModuleProvider"
    ),
    CLUSTER(
        moduleName = "cluster",
        specifier = "node:cluster",
        sharedLibStem = "knode-mod-cluster",
        nativeRegisterSymbol = "knode_mod_cluster_register",
        providerClassName = "com.nexustools.knode.modules.cluster.KNodeClusterModuleProvider"
    ),
    READLINE(
        moduleName = "readline",
        specifier = "node:readline",
        sharedLibStem = "knode-mod-readline",
        nativeRegisterSymbol = "knode_mod_readline_register",
        providerClassName = "com.nexustools.knode.modules.readline.KNodeReadlineModuleProvider"
    ),
    PERF_HOOKS(
        moduleName = "perf_hooks",
        specifier = "node:perf_hooks",
        sharedLibStem = "knode-mod-perf-hooks",
        nativeRegisterSymbol = "knode_mod_perf_hooks_register",
        providerClassName = "com.nexustools.knode.modules.perfhooks.KNodePerfHooksModuleProvider"
    ),
    ASYNC_HOOKS(
        moduleName = "async_hooks",
        specifier = "node:async_hooks",
        sharedLibStem = "knode-mod-async-hooks",
        nativeRegisterSymbol = "knode_mod_async_hooks_register",
        providerClassName = "com.nexustools.knode.modules.asynchooks.KNodeAsyncHooksModuleProvider"
    ),
    DIAGNOSTICS_CHANNEL(
        moduleName = "diagnostics_channel",
        specifier = "node:diagnostics_channel",
        sharedLibStem = "knode-mod-diagnostics-channel",
        nativeRegisterSymbol = "knode_mod_diagnostics_channel_register",
        providerClassName = "com.nexustools.knode.modules.diagnosticschannel.KNodeDiagnosticsChannelModuleProvider"
    ),
    VM(
        moduleName = "vm",
        specifier = "node:vm",
        sharedLibStem = "knode-mod-vm",
        nativeRegisterSymbol = "knode_mod_vm_register",
        providerClassName = "com.nexustools.knode.modules.vm.KNodeVmModuleProvider"
    ),
    V8(
        moduleName = "v8",
        specifier = "node:v8",
        sharedLibStem = "knode-mod-v8",
        nativeRegisterSymbol = "knode_mod_v8_register",
        providerClassName = "com.nexustools.knode.modules.v8.KNodeV8ModuleProvider"
    ),
    INSPECTOR(
        moduleName = "inspector",
        specifier = "node:inspector",
        sharedLibStem = "knode-mod-inspector",
        nativeRegisterSymbol = "knode_mod_inspector_register",
        providerClassName = "com.nexustools.knode.modules.inspector.KNodeInspectorModuleProvider"
    ),
    MODULE(
        moduleName = "module",
        specifier = "node:module",
        sharedLibStem = "knode-mod-module",
        nativeRegisterSymbol = "knode_mod_module_register",
        providerClassName = "com.nexustools.knode.modules.module.KNodeModuleModuleProvider"
    ),
    FETCH(
        moduleName = "fetch",
        specifier = "node:fetch",
        sharedLibStem = "knode-mod-fetch",
        nativeRegisterSymbol = "knode_mod_fetch_register",
        providerClassName = "com.nexustools.knode.modules.fetch.KNodeFetchModuleProvider"
    ),
    WEBSTREAMS(
        moduleName = "webstreams",
        specifier = "node:stream/web",
        sharedLibStem = "knode-mod-webstreams",
        nativeRegisterSymbol = "knode_mod_webstreams_register",
        providerClassName = "com.nexustools.knode.modules.webstreams.KNodeWebstreamsModuleProvider"
    );

    companion object {
        private val bySpecifier: Map<String, KNodeModuleId> = buildMap {
            for (entry in KNodeModuleId.entries) {
                put(entry.moduleName, entry)
                put(entry.specifier, entry)
                put("node:${entry.moduleName}", entry)
            }
            put("stream/web", WEBSTREAMS)
            put("node:stream/web", WEBSTREAMS)
        }

        fun fromSpecifier(specifier: String): KNodeModuleId? = bySpecifier[specifier.trim()]
    }
}
