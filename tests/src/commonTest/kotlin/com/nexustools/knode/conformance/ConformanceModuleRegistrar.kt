package com.nexustools.knode.conformance

import com.nexustools.knode.modules.assert.KNodeAssertModuleProvider
import com.nexustools.knode.modules.asynchooks.KNodeAsyncHooksModuleProvider
import com.nexustools.knode.modules.childprocess.KNodeChildProcessModuleProvider
import com.nexustools.knode.modules.cluster.KNodeClusterModuleProvider
import com.nexustools.knode.modules.console.KNodeConsoleModuleProvider
import com.nexustools.knode.modules.crypto.KNodeCryptoModuleProvider
import com.nexustools.knode.modules.dgram.KNodeDgramModuleProvider
import com.nexustools.knode.modules.diagnosticschannel.KNodeDiagnosticsChannelModuleProvider
import com.nexustools.knode.modules.dns.KNodeDnsModuleProvider
import com.nexustools.knode.modules.fs.KNodeFsModuleProvider
import com.nexustools.knode.modules.http.KNodeHttpModuleProvider
import com.nexustools.knode.modules.http2.KNodeHttp2ModuleProvider
import com.nexustools.knode.modules.https.KNodeHttpsModuleProvider
import com.nexustools.knode.modules.net.KNodeNetModuleProvider
import com.nexustools.knode.modules.os.KNodeOsModuleProvider
import com.nexustools.knode.modules.path.KNodePathModuleProvider
import com.nexustools.knode.modules.perfhooks.KNodePerfHooksModuleProvider
import com.nexustools.knode.modules.punycode.KNodePunycodeModuleProvider
import com.nexustools.knode.modules.querystring.KNodeQuerystringModuleProvider
import com.nexustools.knode.modules.readline.KNodeReadlineModuleProvider
import com.nexustools.knode.modules.stream.KNodeStreamModuleProvider
import com.nexustools.knode.modules.stringdecoder.KNodeStringDecoderModuleProvider
import com.nexustools.knode.modules.timers.KNodeTimersModuleProvider
import com.nexustools.knode.modules.tls.KNodeTlsModuleProvider
import com.nexustools.knode.modules.url.KNodeUrlModuleProvider
import com.nexustools.knode.modules.util.KNodeUtilModuleProvider
import com.nexustools.knode.modules.zlib.KNodeZlibModuleProvider
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Registers all built-in `knode` module providers into [KNodeModuleRegistry] for Layer B conformance specs.
 */
internal object ConformanceModuleRegistrar {
    fun registerAllBuiltinProviders() {
        KNodeModuleRegistry.registerProvider(KNodeAssertModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeAsyncHooksModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeChildProcessModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeCryptoModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeDgramModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeDiagnosticsChannelModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeDnsModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeFsModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeHttpsModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeNetModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeOsModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodePathModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodePerfHooksModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodePunycodeModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeQuerystringModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeReadlineModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeStreamModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeStringDecoderModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeTimersModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeTlsModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeUrlModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeUtilModuleProvider)
        KNodeModuleRegistry.registerProvider(KNodeZlibModuleProvider)
    }
}
