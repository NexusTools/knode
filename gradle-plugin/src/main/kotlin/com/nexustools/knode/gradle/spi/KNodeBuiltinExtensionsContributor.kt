package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeExtensionsConfig
import com.nexustools.knode.gradle.KNodeTargetScope

/**
 * Built-in ServiceLoader-registered [KNodeExtensionContributor] supplying built-in module propagation
 * and target bootstrap registration metadata for first-party KNode extension families.
 */
open class KNodeBuiltinExtensionsContributor : KNodeExtensionContributor {
    override val id: String = "knode-builtin-extensions"

    override val triggerModulePaths: Set<String> = setOf(
        KNodeExtensionsConfig.MODULE_IPC,
        KNodeExtensionsConfig.MODULE_BINARY_CODECS,
        KNodeExtensionsConfig.MODULE_HTMLPARSER,
        KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT,
        KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER,
        KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT,
        KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER,
        KNodeExtensionsConfig.MODULE_FTP_CLIENT,
        KNodeExtensionsConfig.MODULE_FTP_SERVER,
        KNodeExtensionsConfig.MODULE_MAIL_SMTP,
        KNodeExtensionsConfig.MODULE_MAIL_IMAP,
        KNodeExtensionsConfig.MODULE_MAIL_POP3,
        KNodeExtensionsConfig.MODULE_MYSQL,
        KNodeExtensionsConfig.MODULE_WEBRTC,
        KNodeExtensionsConfig.MODULE_GAMEPAD,
        KNodeExtensionsConfig.MODULE_NULLLOGGER,
        KNodeExtensionsConfig.MODULE_FETCHCACHE,
        KNodeExtensionsConfig.MODULE_AITOOLING,
        KNodeExtensionsConfig.MODULE_DAEMON,
        KNodeExtensionsConfig.MODULE_LOCATION,
        KNodeExtensionsConfig.MODULE_USB,
        KNodeExtensionsConfig.MODULE_BLUETOOTH,
        KNodeExtensionsConfig.MODULE_WEBAUTHN,
        KNodeExtensionsConfig.MODULE_SCHEMA
    )

    override fun requiredBuiltinModules(context: KNodeExtensionBuildContext): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        val modules = linkedSetOf<String>()
        if (KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT in active ||
            KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER in active
        ) {
            modules.addAll(listOf("net", "tls", "http", "https", "crypto", "zlib", "stream"))
        }
        if (KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT in active ||
            KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER in active
        ) {
            modules.addAll(listOf("http", "https", "url"))
        }
        if (KNodeExtensionsConfig.MODULE_FTP_CLIENT in active ||
            KNodeExtensionsConfig.MODULE_FTP_SERVER in active
        ) {
            modules.addAll(listOf("net", "tls", "fs"))
        }
        if (KNodeExtensionsConfig.MODULE_MAIL_SMTP in active ||
            KNodeExtensionsConfig.MODULE_MAIL_IMAP in active ||
            KNodeExtensionsConfig.MODULE_MAIL_POP3 in active
        ) {
            modules.addAll(listOf("net", "tls", "crypto", "fs"))
        }
        if (KNodeExtensionsConfig.MODULE_MYSQL in active) {
            modules.addAll(listOf("net", "tls", "crypto", "zlib"))
        }
        if (KNodeExtensionsConfig.MODULE_WEBRTC in active) {
            modules.addAll(listOf("dgram", "tls", "crypto"))
        }
        if (KNodeExtensionsConfig.MODULE_NULLLOGGER in active) {
            modules.addAll(listOf("tty", "util"))
        }
        if (KNodeExtensionsConfig.MODULE_FETCHCACHE in active) {
            modules.addAll(listOf("fetch", "fs", "path", "crypto", "url", "stream"))
        }
        if (KNodeExtensionsConfig.MODULE_AITOOLING in active) {
            modules.addAll(listOf("http", "https", "fetch", "url", "fs", "path", "os", "crypto"))
        }
        if (KNodeExtensionsConfig.MODULE_DAEMON in active) {
            modules.addAll(listOf("fs", "path", "os"))
        }
        if (KNodeExtensionsConfig.MODULE_WEBAUTHN in active) {
            modules.add("crypto")
        }
        return modules.toList()
    }

    override fun additionalGradleDependencies(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> {
        val active = context.enabledExtensionModulePaths + context.customExtensionModulePaths
        val extra = linkedSetOf<String>()
        if (KNodeExtensionsConfig.MODULE_SOCKETIO_CLIENT in active) {
            extra.add(KNodeExtensionsConfig.MODULE_WEBSOCKETS_CLIENT)
        }
        if (KNodeExtensionsConfig.MODULE_SOCKETIO_SERVER in active) {
            extra.add(KNodeExtensionsConfig.MODULE_WEBSOCKETS_SERVER)
        }
        if (KNodeExtensionsConfig.MODULE_FETCHCACHE in active) {
            extra.add(KNodeExtensionsConfig.MODULE_NULLLOGGER)
        }
        if (KNodeExtensionsConfig.MODULE_AITOOLING in active) {
            extra.add(KNodeExtensionsConfig.MODULE_NULLLOGGER)
            extra.add(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            extra.add(KNodeExtensionsConfig.MODULE_SCHEMA)
        }
        if (KNodeExtensionsConfig.MODULE_DAEMON in active) {
            extra.add(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            if (scope != KNodeTargetScope.WEB && scope != KNodeTargetScope.WEB_COMMON) {
                extra.add(KNodeExtensionsConfig.MODULE_IPC)
            }
        }
        if (KNodeExtensionsConfig.MODULE_SCHEMA in active) {
            extra.add(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
        }
        return extra.toList()
    }
}
