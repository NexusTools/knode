@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class,
    KNodeInternalNativeSpi::class
)

package com.nexustools.knode.modules.tls

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFArrayCreate
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFArrayRef
import platform.CoreFoundation.CFArrayRefVar
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFErrorCopyDescription
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringGetCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFNumberSInt32Type
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeArrayCallBacks
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Network.nw_connection_cancel
import platform.Network.nw_connection_copy_current_path
import platform.Network.nw_connection_copy_endpoint
import platform.Network.nw_connection_copy_protocol_metadata
import platform.Network.nw_connection_create
import platform.Network.nw_connection_restart
import platform.Network.nw_connection_set_path_changed_handler
import platform.Network.nw_connection_set_queue
import platform.Network.nw_connection_set_state_changed_handler
import platform.Network.nw_connection_start
import platform.Network.nw_connection_state_cancelled
import platform.Network.nw_connection_state_failed
import platform.Network.nw_connection_state_ready
import platform.Network.nw_connection_state_waiting
import platform.Network.nw_endpoint_copy_address_string
import platform.Network.nw_endpoint_create_address
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_endpoint_get_address
import platform.Network.nw_endpoint_get_port
import platform.Network.nw_endpoint_get_type
import platform.Network.nw_endpoint_type_address
import platform.Network.nw_error_domain_dns
import platform.Network.nw_error_domain_posix
import platform.Network.nw_error_domain_t
import platform.Network.nw_error_domain_tls
import platform.Network.nw_error_get_error_code
import platform.Network.nw_error_get_error_domain
import platform.Network.nw_ip_options_set_version
import platform.Network.nw_ip_version_4
import platform.Network.nw_ip_version_6
import platform.Network.nw_listener_cancel
import platform.Network.nw_listener_create
import platform.Network.nw_listener_get_port
import platform.Network.nw_listener_set_new_connection_handler
import platform.Network.nw_listener_set_queue
import platform.Network.nw_listener_set_state_changed_handler
import platform.Network.nw_listener_start
import platform.Network.nw_listener_state_cancelled
import platform.Network.nw_listener_state_failed
import platform.Network.nw_listener_state_ready
import platform.Network.nw_listener_state_waiting
import platform.Network.nw_parameters_copy_default_protocol_stack
import platform.Network.nw_parameters_create_secure_tcp
import platform.Network.nw_parameters_set_local_endpoint
import platform.Network.nw_parameters_set_reuse_local_address
import platform.Network.nw_path_copy_effective_local_endpoint
import platform.Network.nw_path_copy_effective_remote_endpoint
import platform.Network.nw_path_get_status
import platform.Network.nw_path_status_satisfiable
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_status_t
import platform.Network.nw_protocol_copy_tls_definition
import platform.Network.nw_protocol_stack_copy_internet_protocol
import platform.Network.nw_tcp_options_set_connection_timeout
import platform.Network.nw_tcp_options_set_no_delay
import platform.Network.nw_tls_copy_sec_protocol_metadata
import platform.Network.nw_tls_copy_sec_protocol_options
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateCreateWithData
import platform.Security.SecCertificateRef
import platform.Security.SecIdentityCreate
import platform.Security.SecKeyCreateWithData
import platform.Security.SecPKCS12Import
import platform.Security.SecPolicyCreateBasicX509
import platform.Security.SecTrustCopyCertificateChain
import platform.Security.SecTrustCreateWithCertificates
import platform.Security.SecTrustEvaluateAsyncWithError
import platform.Security.SecTrustEvaluateWithError
import platform.Security.SecTrustRef
import platform.Security.SecTrustRefVar
import platform.Security.SecTrustSetAnchorCertificates
import platform.Security.SecTrustSetAnchorCertificatesOnly
import platform.Security.errSSLClosedGraceful
import platform.Security.errSSLClosedNoNotify
import platform.Security.errSecSuccess
import platform.Security.kSecAttrKeyClass
import platform.Security.kSecAttrKeyClassPrivate
import platform.Security.kSecAttrKeySizeInBits
import platform.Security.kSecAttrKeyType
import platform.Security.kSecAttrKeyTypeECSECPrimeRandom
import platform.Security.kSecAttrKeyTypeRSA
import platform.Security.kSecImportExportPassphrase
import platform.Security.kSecImportItemIdentity
import platform.Security.sec_certificate_copy_ref
import platform.Security.sec_identity_create
import platform.Security.sec_identity_create_with_certificates
import platform.Security.sec_protocol_metadata_access_peer_certificate_chain
import platform.Security.sec_protocol_metadata_get_negotiated_protocol
import platform.Security.sec_protocol_metadata_get_negotiated_tls_ciphersuite
import platform.Security.sec_protocol_metadata_get_negotiated_tls_protocol_version
import platform.Security.sec_protocol_options_add_tls_application_protocol
import platform.Security.sec_protocol_options_set_local_identity
import platform.Security.sec_protocol_options_set_max_tls_protocol_version
import platform.Security.sec_protocol_options_set_min_tls_protocol_version
import platform.Security.sec_protocol_options_set_peer_authentication_required
import platform.Security.sec_protocol_options_set_tls_server_name
import platform.Security.sec_protocol_options_set_verify_block
import platform.Security.sec_trust_copy_ref
import platform.Security.tls_ciphersuite_AES_128_GCM_SHA256
import platform.Security.tls_ciphersuite_AES_256_GCM_SHA384
import platform.Security.tls_ciphersuite_CHACHA20_POLY1305_SHA256
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_CBC_SHA
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_CBC_SHA
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_CBC_SHA384
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384
import platform.Security.tls_ciphersuite_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_128_CBC_SHA
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_128_CBC_SHA256
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_128_GCM_SHA256
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_256_CBC_SHA
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_256_CBC_SHA384
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_AES_256_GCM_SHA384
import platform.Security.tls_ciphersuite_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256
import platform.Security.tls_ciphersuite_RSA_WITH_AES_128_CBC_SHA
import platform.Security.tls_ciphersuite_RSA_WITH_AES_128_CBC_SHA256
import platform.Security.tls_ciphersuite_RSA_WITH_AES_128_GCM_SHA256
import platform.Security.tls_ciphersuite_RSA_WITH_AES_256_CBC_SHA
import platform.Security.tls_ciphersuite_RSA_WITH_AES_256_CBC_SHA256
import platform.Security.tls_ciphersuite_RSA_WITH_AES_256_GCM_SHA384
import platform.Security.tls_protocol_version_TLSv10
import platform.Security.tls_protocol_version_TLSv11
import platform.Security.tls_protocol_version_TLSv12
import platform.Security.tls_protocol_version_TLSv13
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSObject
import platform.darwin.dispatch_after
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.AI_PASSIVE
import platform.posix.ECONNREFUSED
import platform.posix.ECONNRESET
import platform.posix.ECANCELED
import platform.posix.ENOTCONN
import platform.posix.IPPROTO_TCP
import platform.posix.SOCK_STREAM
import platform.posix.addrinfo
import platform.posix.free
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6
import platform.posix.sockaddr_storage
import platform.posix.strerror
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

internal enum class WaitingStateAction {
    CONTINUE_WAITING,
    RESTART_ONCE,
    FAIL_FAST
}

internal fun shouldFailFastOnWaitingState(
    verifyRejected: Boolean,
    errorDomain: nw_error_domain_t?,
    errorCode: Int,
    pathStatus: nw_path_status_t?
): Boolean {
    if (verifyRejected) return true
    if (errorDomain == null) return false
    if (errorDomain == nw_error_domain_tls) return true
    return errorDomain == nw_error_domain_posix &&
        errorCode == ECONNREFUSED &&
        pathStatus == nw_path_status_satisfied
}

internal fun classifyWaitingStateAction(
    verifyRejected: Boolean,
    errorDomain: nw_error_domain_t?,
    errorCode: Int,
    pathStatus: nw_path_status_t?,
    restartAttempts: Int
): WaitingStateAction {
    if (shouldFailFastOnWaitingState(verifyRejected, errorDomain, errorCode, pathStatus)) {
        return WaitingStateAction.FAIL_FAST
    }
    if (errorDomain == null) return WaitingStateAction.CONTINUE_WAITING
    val recoverableOnSatisfiedPath = pathStatus == nw_path_status_satisfied &&
        (errorDomain == nw_error_domain_posix || errorDomain == nw_error_domain_dns)
    if (recoverableOnSatisfiedPath) {
        return if (restartAttempts == 0) WaitingStateAction.RESTART_ONCE else WaitingStateAction.FAIL_FAST
    }
    return WaitingStateAction.CONTINUE_WAITING
}

internal fun isGracefulEofReadError(domain: nw_error_domain_t?, code: Int): Boolean {
    return domain == nw_error_domain_tls &&
        (code == errSSLClosedGraceful || code == errSSLClosedNoNotify)
}

internal fun nwErrorDomainFromInt(domain: Int): nw_error_domain_t? = when (domain) {
    nw_error_domain_posix.toInt() -> nw_error_domain_posix
    nw_error_domain_dns.toInt() -> nw_error_domain_dns
    nw_error_domain_tls.toInt() -> nw_error_domain_tls
    else -> null
}

internal enum class AppleNwReceiveAction {
    DATA_CONTINUE,
    DATA_AND_EOF,
    DATA_AND_ERROR,
    CONTINUE,
    EOF,
    ERROR
}

internal fun classifyAppleNwReceive(res: AppleNwReceiveResult): AppleNwReceiveAction {
    if (res.bytesRead > 0) {
        val domain = if (res.hasError) nwErrorDomainFromInt(res.errorDomain) else null
        return when {
            res.hasError && !isGracefulEofReadError(domain, res.errorCode) -> AppleNwReceiveAction.DATA_AND_ERROR
            res.isFinal || (res.hasError && isGracefulEofReadError(domain, res.errorCode)) -> AppleNwReceiveAction.DATA_AND_EOF
            else -> AppleNwReceiveAction.DATA_CONTINUE
        }
    }
    if (res.hasError) {
        val domain = nwErrorDomainFromInt(res.errorDomain)
        return if (isGracefulEofReadError(domain, res.errorCode)) {
            AppleNwReceiveAction.EOF
        } else {
            AppleNwReceiveAction.ERROR
        }
    }
    return if (res.isFinal) AppleNwReceiveAction.EOF else AppleNwReceiveAction.CONTINUE
}

internal actual object PlatformTls {
    actual fun connectTls(
        options: KNodeTlsConnectOptions,
        onCancelHook: ((() -> Unit) -> Unit)?
    ): TlsTransportConnection {
        val clientIdentity = if (options.cert != null && options.key != null) {
            buildSecIdentity(options.cert!!, options.key!!)
        } else {
            null
        }
        val queue = dispatch_queue_create("com.nexustools.knode.tls.client", null)
        val requiresCustomVerify = options.ca.isNotEmpty() || !options.rejectUnauthorized
        val verifyQueue = if (requiresCustomVerify) {
            dispatch_queue_create("com.nexustools.knode.tls.verify", null) ?: queue
        } else {
            null
        }
        val effectiveTimeoutMs = if (options.timeoutMs > 0L) options.timeoutMs else DEFAULT_CONNECT_TIMEOUT_MS
        val clampedTimeoutMs = effectiveTimeoutMs.coerceAtMost(Long.MAX_VALUE / 1_000_000L)
        val stateLock = KNodePlatformLock()
        var peerAuthorized = true
        var authErr: String? = null
        var peerCertDer: ByteArray? = null
        var verifyRejected = false

        val params = nw_parameters_create_secure_tcp(
            { tlsOpts ->
                val secOpts = nw_tls_copy_sec_protocol_options(tlsOpts)
                if (secOpts != null) {
                    val sni = options.servername ?: options.host
                    if (sni.isNotEmpty()) {
                        sec_protocol_options_set_tls_server_name(secOpts, sni)
                    }
                    mapTlsVersion(options.minVersion)?.let {
                        sec_protocol_options_set_min_tls_protocol_version(secOpts, it)
                    }
                    mapTlsVersion(options.maxVersion)?.let {
                        sec_protocol_options_set_max_tls_protocol_version(secOpts, it)
                    }
                    for (proto in options.alpnProtocols) {
                        sec_protocol_options_add_tls_application_protocol(secOpts, proto)
                    }
                    if (clientIdentity != null) {
                        sec_protocol_options_set_local_identity(secOpts, clientIdentity)
                    }
                    if (requiresCustomVerify) {
                        sec_protocol_options_set_verify_block(
                            secOpts,
                            { _, trustObj, complete ->
                                evaluateServerTrustAsync(
                                    trustObj = trustObj,
                                    customCa = options.ca,
                                    verifyQueue = verifyQueue
                                ) { trustRes ->
                                    stateLock.withLock {
                                        peerAuthorized = trustRes.authorized
                                        authErr = trustRes.error
                                        if (trustRes.leafDer != null) {
                                            peerCertDer = trustRes.leafDer
                                        }
                                        verifyRejected = options.rejectUnauthorized && !trustRes.authorized
                                    }
                                    complete?.invoke(if (options.rejectUnauthorized) trustRes.authorized else true)
                                }
                            },
                            verifyQueue
                        )
                    }
                }
            },
            { tcpOpts ->
                if (tcpOpts != null) {
                    nw_tcp_options_set_no_delay(tcpOpts, true)
                    val secs = ((effectiveTimeoutMs + 999L) / 1000L).coerceAtLeast(1L).toUInt()
                    nw_tcp_options_set_connection_timeout(tcpOpts, secs)
                }
            }
        ) ?: throw KNodeException("nw_parameters_create_secure_tcp failed", code = "ERR_TLS_CTX")

        val endpoint = nw_endpoint_create_host(options.host, options.port.toString())
            ?: throw KNodeException("nw_endpoint_create_host failed for ${options.host}:${options.port}", code = "ERR_TLS_CTX")
        val nwConn = nw_connection_create(endpoint, params)
            ?: throw KNodeException("nw_connection_create failed for ${options.host}:${options.port}", code = "ERR_TLS_CTX")
        nw_connection_set_queue(nwConn, queue)

        val readySem = dispatch_semaphore_create(0)
            ?: throw KNodeException("dispatch_semaphore_create failed", code = "ERR_TLS_CTX")
        var handshakeSettled = false
        var readyConnection: AppleTlsConnection? = null
        var connectFailure: Throwable? = null
        var waitingRestartAttempts = 0
        var isWaitingState = false
        var restartScheduled = false
        var lastWaitingErrorDesc: String? = null
        val cancelRequested = AtomicBoolean(false)

        fun scheduleBackedOffRestart() {
            val delayNs = stateLock.withLock {
                if (handshakeSettled || cancelRequested.load() || restartScheduled || waitingRestartAttempts >= 3) {
                    null
                } else {
                    val attempt = waitingRestartAttempts
                    waitingRestartAttempts++
                    restartScheduled = true
                    50_000_000L shl attempt
                }
            } ?: return
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, delayNs), queue) {
                val shouldRestart = stateLock.withLock {
                    restartScheduled = false
                    !handshakeSettled && !cancelRequested.load()
                }
                if (shouldRestart) {
                    nw_connection_restart(nwConn)
                }
            }
        }

        nw_connection_set_path_changed_handler(nwConn) { path ->
            val st = nw_path_get_status(path)
            val usable = (st == nw_path_status_satisfied || st == nw_path_status_satisfiable)
            val shouldTrigger = stateLock.withLock {
                usable && isWaitingState && !handshakeSettled && !cancelRequested.load()
            }
            if (shouldTrigger) {
                scheduleBackedOffRestart()
            }
        }

        nw_connection_set_state_changed_handler(nwConn) { state, error ->
            when (state) {
                nw_connection_state_ready -> {
                    nw_connection_set_path_changed_handler(nwConn, null)
                    val shouldBuild = stateLock.withLock {
                        isWaitingState = false
                        !handshakeSettled
                    }
                    if (shouldBuild) {
                        val existingLeaf = stateLock.withLock { peerCertDer }
                        val snapshot = snapshotConnectionMetadata(nwConn, existingLeaf)
                        val built = stateLock.withLock {
                            if (handshakeSettled) {
                                null
                            } else {
                                handshakeSettled = true
                                val leaf = peerCertDer ?: snapshot.peerCertDer
                                AppleTlsConnection(
                                    nwConn = nwConn,
                                    localAddr = snapshot.localAddr,
                                    remoteAddr = snapshot.remoteAddr,
                                    negotiatedAlpn = snapshot.alpnProtocol,
                                    negotiatedProtocol = snapshot.protocol,
                                    negotiatedCipher = snapshot.cipherName,
                                    peerCertDer = leaf,
                                    authorized = peerAuthorized,
                                    authorizationError = authErr
                                ).also { readyConnection = it }
                            }
                        }
                        if (built != null) {
                            dispatch_semaphore_signal(readySem)
                        }
                    }
                }

                nw_connection_state_waiting -> {
                    val domain = error?.let { nw_error_get_error_domain(it) }
                    val code = if (error != null) nw_error_get_error_code(error) else 0
                    val pathStatus = if (error != null) {
                        nw_connection_copy_current_path(nwConn)?.let { nw_path_get_status(it) }
                    } else {
                        null
                    }
                    val (rejectedNow, attemptsNow) = stateLock.withLock {
                        isWaitingState = true
                        if (error != null) {
                            lastWaitingErrorDesc = "domain=$domain, code=$code, path=$pathStatus"
                        }
                        verifyRejected to waitingRestartAttempts
                    }
                    when (classifyWaitingStateAction(rejectedNow, domain, code, pathStatus, attemptsNow)) {
                        WaitingStateAction.FAIL_FAST -> {
                            val shouldFailNow = stateLock.withLock {
                                if (handshakeSettled) false else {
                                    handshakeSettled = true
                                    connectFailure = buildConnectFailure(error, verifyRejected, authErr)
                                    true
                                }
                            }
                            if (shouldFailNow) {
                                nw_connection_cancel(nwConn)
                                dispatch_semaphore_signal(readySem)
                            }
                        }

                        WaitingStateAction.RESTART_ONCE -> {
                            scheduleBackedOffRestart()
                        }

                        WaitingStateAction.CONTINUE_WAITING -> Unit
                    }
                }

                nw_connection_state_failed -> {
                    nw_connection_set_path_changed_handler(nwConn, null)
                    val (settledNow, conn) = stateLock.withLock {
                        isWaitingState = false
                        if (handshakeSettled) {
                            false to readyConnection
                        } else {
                            handshakeSettled = true
                            connectFailure = buildConnectFailure(error, verifyRejected, authErr)
                            true to null
                        }
                    }
                    if (settledNow) {
                        nw_connection_cancel(nwConn)
                        dispatch_semaphore_signal(readySem)
                    } else {
                        conn?.onTransportFailed(error)
                    }
                }

                nw_connection_state_cancelled -> {
                    nw_connection_set_path_changed_handler(nwConn, null)
                    val (settledNow, conn) = stateLock.withLock {
                        isWaitingState = false
                        if (handshakeSettled) {
                            false to readyConnection
                        } else {
                            handshakeSettled = true
                            if (connectFailure == null) {
                                connectFailure = KNodeException("TLS connection cancelled", code = "ERR_TLS_HANDSHAKE")
                            }
                            true to null
                        }
                    }
                    nw_connection_set_state_changed_handler(nwConn, null)
                    if (settledNow) {
                        dispatch_semaphore_signal(readySem)
                    } else {
                        conn?.onTransportCancelled()
                    }
                }
            }
        }

        onCancelHook?.invoke {
            if (cancelRequested.compareAndSet(expectedValue = false, newValue = true)) {
                val settledNow = stateLock.withLock {
                    if (handshakeSettled) {
                        false
                    } else {
                        handshakeSettled = true
                        if (connectFailure == null) {
                            connectFailure = KNodeException("TLS connection cancelled", code = "ERR_TLS_HANDSHAKE")
                        }
                        true
                    }
                }
                if (settledNow) {
                    nw_connection_cancel(nwConn)
                    dispatch_semaphore_signal(readySem)
                }
            }
        }

        if (!cancelRequested.load()) {
            nw_connection_start(nwConn)
        }
        val waitDeadline = dispatch_time(DISPATCH_TIME_NOW, clampedTimeoutMs * 1_000_000L)
        val waitRc = dispatch_semaphore_wait(readySem, waitDeadline)
        if (waitRc != 0L) {
            val timedOut = stateLock.withLock {
                if (handshakeSettled) false else {
                    handshakeSettled = true
                    val waitingSuffix = lastWaitingErrorDesc?.let { " (last waiting: $it)" }.orEmpty()
                    connectFailure = KNodeSystemException(
                        code = "ETIMEDOUT",
                        errno = -60,
                        syscall = "connect",
                        message = "ETIMEDOUT: TLS connection to ${options.host}:${options.port} timed out after ${effectiveTimeoutMs}ms, connect$waitingSuffix"
                    )
                    true
                }
            }
            if (timedOut) {
                nw_connection_cancel(nwConn)
            }
        }

        val (conn, failure) = stateLock.withLock { readyConnection to connectFailure }
        if (conn != null) return conn
        throw failure ?: KNodeException("TLS connection failed", code = "ERR_TLS_HANDSHAKE")
    }

    actual fun listenTls(
        tlsOptions: KNodeTlsOptions,
        host: String,
        port: Int,
        backlog: Int,
        exclusive: Boolean,
        ipv6Only: Boolean
    ): TlsTransportListener {
        val serverIdentity = buildServerIdentity(tlsOptions)
        val listenerQueue = dispatch_queue_create("com.nexustools.knode.tls.listener", null)
        val clientCA = tlsOptions.ca
        val params = nw_parameters_create_secure_tcp(
            { tlsOpts ->
                val secOpts = nw_tls_copy_sec_protocol_options(tlsOpts)
                if (secOpts != null) {
                    sec_protocol_options_set_local_identity(secOpts, serverIdentity)
                    mapTlsVersion(tlsOptions.minVersion)?.let {
                        sec_protocol_options_set_min_tls_protocol_version(secOpts, it)
                    }
                    mapTlsVersion(tlsOptions.maxVersion)?.let {
                        sec_protocol_options_set_max_tls_protocol_version(secOpts, it)
                    }
                    for (proto in tlsOptions.alpnProtocols) {
                        sec_protocol_options_add_tls_application_protocol(secOpts, proto)
                    }
                    if (tlsOptions.requestCert) {
                        sec_protocol_options_set_peer_authentication_required(secOpts, tlsOptions.rejectUnauthorized)
                        sec_protocol_options_set_verify_block(
                            secOpts,
                            { _, trustObj, complete ->
                                val res = evaluateServerTrust(trustObj, clientCA)
                                complete?.invoke(if (tlsOptions.rejectUnauthorized) res.authorized else true)
                            },
                            listenerQueue
                        )
                    }
                }
            },
            { tcpOpts ->
                if (tcpOpts != null) {
                    nw_tcp_options_set_no_delay(tcpOpts, true)
                }
            }
        )

        if (!exclusive) {
            nw_parameters_set_reuse_local_address(params, true)
        }
        val resolvedAddr = resolveBindEndpoint(host, port)
        val stack = nw_parameters_copy_default_protocol_stack(params)
        val ipOpts = nw_protocol_stack_copy_internet_protocol(stack)
        if (ipOpts != null) {
            if (resolvedAddr.family == AF_INET6 && ipv6Only) {
                nw_ip_options_set_version(ipOpts, nw_ip_version_6)
            } else if (resolvedAddr.family == AF_INET) {
                nw_ip_options_set_version(ipOpts, nw_ip_version_4)
            }
        }
        nw_parameters_set_local_endpoint(params, resolvedAddr.endpoint)

        val listener = nw_listener_create(params)
            ?: throw KNodeException("nw_listener_create failed for $host:$port", code = "ERR_TLS_LISTEN")
        nw_listener_set_queue(listener, listenerQueue)

        val stateLock = KNodePlatformLock()
        val readySem = dispatch_semaphore_create(0)
            ?: throw KNodeException("dispatch_semaphore_create failed", code = "ERR_TLS_LISTEN")
        var listenerSettled = false
        var listenFailure: Throwable? = null
        var boundPort = port

        val acceptLock = KNodePlatformLock()
        val acceptQueue = ArrayDeque<AcceptEvent>()
        val acceptSem = dispatch_semaphore_create(0)
            ?: throw KNodeException("dispatch_semaphore_create failed", code = "ERR_TLS_LISTEN")
        var listenerClosed = false
        val pendingHandshakes = mutableSetOf<NSObject>()

        nw_listener_set_state_changed_handler(listener) { state, error ->
            when (state) {
                nw_listener_state_ready -> {
                    val settledNow = stateLock.withLock {
                        if (listenerSettled) false else {
                            listenerSettled = true
                            val actualPort = nw_listener_get_port(listener).toInt()
                            if (actualPort > 0) boundPort = actualPort
                            true
                        }
                    }
                    if (settledNow) {
                        dispatch_semaphore_signal(readySem)
                    }
                }

                nw_listener_state_waiting -> {
                    if (error != null) {
                        val ex = nwErrorToException(error, "bind", isHandshake = false)
                        val settledNow = stateLock.withLock {
                            if (listenerSettled) false else {
                                listenerSettled = true
                                listenFailure = ex
                                true
                            }
                        }
                        if (settledNow) {
                            nw_listener_cancel(listener)
                            dispatch_semaphore_signal(readySem)
                        }
                    }
                }

                nw_listener_state_failed -> {
                    val ex = if (error != null) {
                        nwErrorToException(error, "listen", isHandshake = false)
                    } else {
                        KNodeException("TLS listener failed", code = "ERR_TLS_LISTEN")
                    }
                    val settledNow = stateLock.withLock {
                        if (listenerSettled) false else {
                            listenerSettled = true
                            listenFailure = ex
                            true
                        }
                    }
                    if (settledNow) {
                        nw_listener_cancel(listener)
                        dispatch_semaphore_signal(readySem)
                    } else {
                        acceptLock.withLock {
                            if (!listenerClosed) {
                                acceptQueue.addLast(AcceptEvent.ListenerError(ex))
                                dispatch_semaphore_signal(acceptSem)
                            }
                        }
                    }
                }

                nw_listener_state_cancelled -> {
                    val settledNow = stateLock.withLock {
                        if (listenerSettled) false else {
                            listenerSettled = true
                            if (listenFailure == null) {
                                listenFailure = KNodeException("TLS listener cancelled", code = "ERR_TLS_LISTEN")
                            }
                            true
                        }
                    }
                    if (settledNow) {
                        dispatch_semaphore_signal(readySem)
                    }
                    acceptLock.withLock {
                        listenerClosed = true
                        dispatch_semaphore_signal(acceptSem)
                    }
                }
            }
        }

        nw_listener_set_new_connection_handler(listener) { incomingConn ->
            if (incomingConn == null) return@nw_listener_set_new_connection_handler
            val isClosed = acceptLock.withLock {
                if (listenerClosed) true else {
                    pendingHandshakes.add(incomingConn)
                    false
                }
            }
            if (isClosed) {
                nw_connection_cancel(incomingConn)
                return@nw_listener_set_new_connection_handler
            }

            val connQueue = dispatch_queue_create("com.nexustools.knode.tls.server-conn", null)
            nw_connection_set_queue(incomingConn, connQueue)

            val connLock = KNodePlatformLock()
            var connSettled = false
            var acceptedConn: AppleTlsConnection? = null

            nw_connection_set_state_changed_handler(incomingConn) { cState, cErr ->
                when (cState) {
                    nw_connection_state_ready -> {
                        val shouldBuild = connLock.withLock { !connSettled }
                        if (shouldBuild) {
                            val snapshot = snapshotConnectionMetadata(incomingConn, null)
                            val (peerAuthorized, peerAuthError) = evaluateAcceptedPeerTrust(
                                incomingConn = incomingConn,
                                tlsOptions = tlsOptions,
                                peerCertDer = snapshot.peerCertDer
                            )
                            val tlsConn = connLock.withLock {
                                if (connSettled) {
                                    null
                                } else {
                                    connSettled = true
                                    AppleTlsConnection(
                                        nwConn = incomingConn,
                                        localAddr = snapshot.localAddr,
                                        remoteAddr = snapshot.remoteAddr,
                                        negotiatedAlpn = snapshot.alpnProtocol,
                                        negotiatedProtocol = snapshot.protocol,
                                        negotiatedCipher = snapshot.cipherName,
                                        peerCertDer = snapshot.peerCertDer,
                                        authorized = peerAuthorized,
                                        authorizationError = peerAuthError
                                    ).also { acceptedConn = it }
                                }
                            }
                            if (tlsConn != null) {
                                acceptLock.withLock {
                                    pendingHandshakes.remove(incomingConn)
                                    if (!listenerClosed) {
                                        acceptQueue.addLast(AcceptEvent.Connected(tlsConn))
                                        dispatch_semaphore_signal(acceptSem)
                                    } else {
                                        tlsConn.close()
                                    }
                                }
                            }
                        }
                    }

                    nw_connection_state_failed -> {
                        val (settledNow, conn) = connLock.withLock {
                            if (connSettled) {
                                false to acceptedConn
                            } else {
                                connSettled = true
                                true to null
                            }
                        }
                        if (settledNow) {
                            nw_connection_cancel(incomingConn)
                            val cause = if (cErr != null) {
                                nwErrorToException(cErr, "handshake", isHandshake = true)
                            } else {
                                KNodeException("Network TLS server handshake failed", code = "ERR_TLS_HANDSHAKE")
                            }
                            acceptLock.withLock {
                                pendingHandshakes.remove(incomingConn)
                                if (!listenerClosed) {
                                    acceptQueue.addLast(AcceptEvent.ClientError(TlsClientHandshakeException(cause)))
                                    dispatch_semaphore_signal(acceptSem)
                                }
                            }
                        } else {
                            conn?.onTransportFailed(cErr)
                        }
                    }

                    nw_connection_state_cancelled -> {
                        val (settledNow, conn) = connLock.withLock {
                            if (connSettled) {
                                false to acceptedConn
                            } else {
                                connSettled = true
                                true to null
                            }
                        }
                        nw_connection_set_state_changed_handler(incomingConn, null)
                        if (settledNow) {
                            val wasClosing = acceptLock.withLock {
                                pendingHandshakes.remove(incomingConn)
                                listenerClosed
                            }
                            if (!wasClosing) {
                                acceptLock.withLock {
                                    if (!listenerClosed) {
                                        acceptQueue.addLast(
                                            AcceptEvent.ClientError(
                                                TlsClientHandshakeException(
                                                    KNodeException("TLS client connection aborted during handshake", code = "ERR_TLS_HANDSHAKE")
                                                )
                                            )
                                        )
                                        dispatch_semaphore_signal(acceptSem)
                                    }
                                }
                            }
                        } else {
                            conn?.onTransportCancelled()
                        }
                    }
                }
            }
            nw_connection_start(incomingConn)
        }

        nw_listener_start(listener)
        dispatch_semaphore_wait(readySem, DISPATCH_TIME_FOREVER)

        stateLock.withLock { listenFailure }?.let { err ->
            nw_listener_cancel(listener)
            throw err
        }

        val boundFamily = if (resolvedAddr.family == AF_INET6) "IPv6" else "IPv4"
        val boundHost = resolvedAddr.host
        val boundAddr = KNodeSocketAddress(boundHost, boundFamily, boundPort)
        return AppleTlsListener(
            listener = listener,
            boundAddress = boundAddr,
            acceptLock = acceptLock,
            acceptQueue = acceptQueue,
            acceptSem = acceptSem,
            pendingHandshakes = pendingHandshakes,
            isClosedRef = { acceptLock.withLock { listenerClosed } },
            markClosed = {
                val toCancel = acceptLock.withLock {
                    if (listenerClosed) emptyList() else {
                        listenerClosed = true
                        val copy = pendingHandshakes.toList()
                        pendingHandshakes.clear()
                        copy
                    }
                }
                for (c in toCancel) {
                    nw_connection_cancel(c)
                }
                dispatch_semaphore_signal(acceptSem)
            }
        )
    }

    actual fun getCiphers(): List<String> {
        val createCtx = fnSslCreateContext ?: return emptyList()
        val getNum = fnSslGetNumberSupportedCiphers ?: return emptyList()
        val getSuites = fnSslGetSupportedCiphers ?: return emptyList()
        val sslCtx = createCtx(kCFAllocatorDefault, 1, 0) ?: return emptyList()
        try {
            return memScoped {
                val countVar = alloc<ULongVar>()
                if (getNum(sslCtx, countVar.ptr) != 0) return@memScoped emptyList()
                val count = countVar.value.toInt().coerceIn(0, 4096)
                if (count == 0) return@memScoped emptyList()
                val suites = allocArray<UShortVar>(count)
                if (getSuites(sslCtx, suites, countVar.ptr) != 0) return@memScoped emptyList()
                val filled = countVar.value.toInt().coerceIn(0, count)
                val out = LinkedHashSet<String>()
                for (i in 0 until filled) {
                    out.add(mapCiphersuiteName(suites[i]))
                }
                out.toList()
            }
        } finally {
            CFRelease(sslCtx)
        }
    }

    private sealed class AcceptEvent {
        class Connected(val conn: TlsTransportConnection) : AcceptEvent()
        class ClientError(val err: TlsClientHandshakeException) : AcceptEvent()
        class ListenerError(val err: Throwable) : AcceptEvent()
    }

    private class AppleTlsListener(
        private val listener: NSObject,
        override val boundAddress: KNodeSocketAddress,
        private val acceptLock: KNodePlatformLock,
        private val acceptQueue: ArrayDeque<AcceptEvent>,
        private val acceptSem: NSObject,
        private val pendingHandshakes: MutableSet<NSObject>,
        private val isClosedRef: () -> Boolean,
        private val markClosed: () -> Unit
    ) : TlsTransportListener {
        override fun acceptNext(): TlsTransportConnection? {
            while (true) {
                val event = acceptLock.withLock {
                    if (acceptQueue.isNotEmpty()) {
                        acceptQueue.removeFirst()
                    } else {
                        null
                    }
                }
                if (event != null) {
                    return when (event) {
                        is AcceptEvent.Connected -> event.conn
                        is AcceptEvent.ClientError -> throw event.err
                        is AcceptEvent.ListenerError -> throw event.err
                    }
                }
                if (isClosedRef()) return null
                dispatch_semaphore_wait(acceptSem, DISPATCH_TIME_FOREVER)
            }
        }

        override fun close() {
            val alreadyClosed = isClosedRef()
            markClosed()
            if (!alreadyClosed) {
                nw_listener_cancel(listener)
            }
        }
    }

    private class AppleTlsConnection(
        private val nwConn: NSObject,
        private val localAddr: KNodeSocketAddress?,
        private val remoteAddr: KNodeSocketAddress?,
        private val negotiatedAlpn: String?,
        private val negotiatedProtocol: String?,
        private val negotiatedCipher: String?,
        private val peerCertDer: ByteArray?,
        override val authorized: Boolean,
        override val authorizationError: String?
    ) : TlsTransportConnection {
        private val stateLock = KNodePlatformLock()
        private var closed = false
        private var eofReached = false
        private var writeShutdownSent = false
        private var terminalError: Throwable? = null

        fun onTransportFailed(error: NSObject?) {
            stateLock.withLock {
                if (!closed && terminalError == null && error != null) {
                    terminalError = nwErrorToException(error, "read", isHandshake = false)
                }
            }
        }

        fun onTransportCancelled() {
            stateLock.withLock {
                eofReached = true
            }
        }

        override val localAddress: String?
            get() = stateLock.withLock { if (closed) null else localAddr?.address }

        override val localPort: Int?
            get() = stateLock.withLock { if (closed) null else localAddr?.port }

        override val remoteAddress: String?
            get() = stateLock.withLock { if (closed) null else remoteAddr?.address }

        override val remotePort: Int?
            get() = stateLock.withLock { if (closed) null else remoteAddr?.port }

        override val remoteFamily: String?
            get() = stateLock.withLock { if (closed) null else remoteAddr?.family }

        override val alpnProtocol: String?
            get() = stateLock.withLock { if (closed) null else negotiatedAlpn }

        override val protocol: String?
            get() = stateLock.withLock { if (closed) null else negotiatedProtocol }

        override val cipherName: String?
            get() = stateLock.withLock { if (closed) null else negotiatedCipher }

        override fun getPeerCertificate(detailed: Boolean): KNodeTlsPeerCertificate? {
            val der = peerCertDer ?: return null
            return PemCertParser.decodePeerCertificateDer(der, detailed)
        }

        override fun readChunk(maxBytes: Int): ByteArray? {
            if (maxBytes <= 0) return ByteArray(0)
            while (true) {
                val (isClosed, pendingTerminalErr, isEof) = stateLock.withLock {
                    Triple(closed, terminalError, eofReached)
                }
                if (isClosed) return null
                if (pendingTerminalErr != null) {
                    stateLock.withLock {
                        terminalError = null
                        eofReached = true
                    }
                    throw pendingTerminalErr
                }
                if (isEof) return null

                val readBuf = ByteArray(maxBytes)
                // Use Objective-C cinterop bridge so Network.framework's __NSGlobalBlock__ message
                // contexts (e.g. NW_CONNECTION_DEFAULT_MESSAGE_CONTEXT) never cross into Kotlin/Native.
                val res = appleNwConnectionReceiveSync(nwConn, readBuf, maxBytes)
                val action = classifyAppleNwReceive(res)
                val domain = if (res.hasError) nwErrorDomainFromInt(res.errorDomain) else null

                if (res.bytesRead > 0) {
                    val bytes = if (res.bytesRead == readBuf.size) readBuf else readBuf.copyOf(res.bytesRead)
                    when (action) {
                        AppleNwReceiveAction.DATA_AND_ERROR -> {
                            stateLock.withLock {
                                if (!closed && terminalError == null) {
                                    terminalError = nwErrorDomainCodeToException(
                                        domain = domain,
                                        code = res.errorCode,
                                        syscall = "read",
                                        isHandshake = false,
                                        defaultCode = "ERR_TLS_READ",
                                        rawDomain = res.errorDomain
                                    )
                                }
                            }
                        }
                        AppleNwReceiveAction.DATA_AND_EOF -> {
                            stateLock.withLock { eofReached = true }
                        }
                        AppleNwReceiveAction.DATA_CONTINUE,
                        AppleNwReceiveAction.CONTINUE,
                        AppleNwReceiveAction.EOF,
                        AppleNwReceiveAction.ERROR -> Unit
                    }
                    return bytes
                }

                if (stateLock.withLock { closed }) return null

                when (action) {
                    AppleNwReceiveAction.ERROR -> {
                        stateLock.withLock { eofReached = true }
                        throw nwErrorDomainCodeToException(
                            domain = domain,
                            code = res.errorCode,
                            syscall = "read",
                            isHandshake = false,
                            defaultCode = "ERR_TLS_READ",
                            rawDomain = res.errorDomain
                        )
                    }
                    AppleNwReceiveAction.EOF,
                    AppleNwReceiveAction.CONTINUE -> {
                        val postWaitTerminal = stateLock.withLock {
                            val t = terminalError
                            if (t != null) {
                                terminalError = null
                                eofReached = true
                            }
                            t
                        }
                        if (postWaitTerminal != null) {
                            throw postWaitTerminal
                        }
                        if (action == AppleNwReceiveAction.EOF) {
                            stateLock.withLock { eofReached = true }
                            return null
                        }
                    }
                    AppleNwReceiveAction.DATA_CONTINUE,
                    AppleNwReceiveAction.DATA_AND_EOF,
                    AppleNwReceiveAction.DATA_AND_ERROR -> Unit
                }
            }
        }

        override fun writeBytes(data: ByteArray) {
            if (data.isEmpty()) return
            val cantWrite = stateLock.withLock { closed || writeShutdownSent }
            if (cantWrite) {
                throw KNodeException("TLS connection is closed for writing", code = "ERR_TLS_WRITE")
            }
            val res = appleNwConnectionSendSync(nwConn, data)
            if (res.hasError) {
                val domain = nwErrorDomainFromInt(res.errorDomain)
                throw nwErrorDomainCodeToException(
                    domain = domain,
                    code = res.errorCode,
                    syscall = "write",
                    isHandshake = false,
                    defaultCode = "ERR_TLS_WRITE",
                    rawDomain = res.errorDomain
                )
            }
        }

        override fun shutdownWrite(): Boolean {
            val shouldSendFinal = stateLock.withLock {
                if (closed || writeShutdownSent) {
                    false
                } else {
                    writeShutdownSent = true
                    true
                }
            }
            if (shouldSendFinal) {
                appleNwConnectionSendFinal(nwConn)
            }
            // Apple Network.framework nw_protocol_tls ignores final context completion for
            // write-only TLS half-close (close_notify is only emitted on nw_connection_cancel).
            // Return false (matching SecureTransport and JSSE SSLSocket) so TLSSocket keeps
            // incoming reads open when allowHalfOpen=true and invokes destroy() -> close()
            // when allowHalfOpen=false or once EOF is reached.
            return false
        }

        override fun close() {
            val didClose = stateLock.withLock {
                if (closed) {
                    false
                } else {
                    closed = true
                    eofReached = true
                    true
                }
            }
            if (didClose) {
                nw_connection_cancel(nwConn)
            }
        }

        override fun setNoDelay(noDelay: Boolean) {
            // TCP_NODELAY is configured on nw_tcp_options_t before nw_connection_start.
        }

        override fun setKeepAlive(enable: Boolean, initialDelayMs: Long) {
            // SO_KEEPALIVE is configured on nw_tcp_options_t before nw_connection_start.
        }
    }

    private data class TrustResult(val authorized: Boolean, val error: String?, val leafDer: ByteArray?)
    private data class ResolvedBindEndpoint(val endpoint: NSObject, val host: String, val family: Int)
    private data class ConnectionMetadataSnapshot(
        val localAddr: KNodeSocketAddress?,
        val remoteAddr: KNodeSocketAddress?,
        val alpnProtocol: String?,
        val protocol: String?,
        val cipherName: String?,
        val peerCertDer: ByteArray?
    )
    private data class SecKeyInput(val raw: ByteArray, val keyType: CFStringRef?, val bitCount: Int)
    private data class Asn1Node(val tag: Int, val contentStart: Int, val contentEnd: Int, val nextOffset: Int)

    private const val DEFAULT_CONNECT_TIMEOUT_MS = 20_000L

        private val securityFramework: COpaquePointer? by lazy {
            AppleDynamicLibraryLoader.openLibraryOrNull("/System/Library/Frameworks/Security.framework/Security")
        }

        private val fnSslCreateContext: CPointer<
            CFunction<(COpaquePointer?, Int, Int) -> COpaquePointer?>
        >? by lazy {
            securityFramework?.let { AppleDynamicLibraryLoader.findSymbol(it, "SSLCreateContext")?.reinterpret() }
        }

        private val fnSslGetNumberSupportedCiphers: CPointer<
            CFunction<(COpaquePointer, CPointer<ULongVar>) -> Int>
        >? by lazy {
            securityFramework?.let { AppleDynamicLibraryLoader.findSymbol(it, "SSLGetNumberSupportedCiphers")?.reinterpret() }
        }

        private val fnSslGetSupportedCiphers: CPointer<
            CFunction<(COpaquePointer, CPointer<UShortVar>, CPointer<ULongVar>) -> Int>
        >? by lazy {
            securityFramework?.let { AppleDynamicLibraryLoader.findSymbol(it, "SSLGetSupportedCiphers")?.reinterpret() }
        }

        private fun mapTlsVersion(version: String?): UShort? = when (version) {
            "TLSv1", "TLSv1.0" -> tls_protocol_version_TLSv10
            "TLSv1.1" -> tls_protocol_version_TLSv11
            "TLSv1.2" -> tls_protocol_version_TLSv12
            "TLSv1.3" -> tls_protocol_version_TLSv13
            else -> null
        }

        private fun mapNegotiatedProtocol(version: UShort): String = when (version) {
            tls_protocol_version_TLSv13 -> "TLSv1.3"
            tls_protocol_version_TLSv12 -> "TLSv1.2"
            tls_protocol_version_TLSv11 -> "TLSv1.1"
            tls_protocol_version_TLSv10 -> "TLSv1"
            else -> "TLSv1.2"
        }

        private fun mapCiphersuiteName(suite: UShort): String = when (suite) {
            tls_ciphersuite_AES_256_GCM_SHA384 -> "TLS_AES_256_GCM_SHA384"
            tls_ciphersuite_AES_128_GCM_SHA256 -> "TLS_AES_128_GCM_SHA256"
            tls_ciphersuite_CHACHA20_POLY1305_SHA256 -> "TLS_CHACHA20_POLY1305_SHA256"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_256_GCM_SHA384 -> "ECDHE-RSA-AES256-GCM-SHA384"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_128_GCM_SHA256 -> "ECDHE-RSA-AES128-GCM-SHA256"
            tls_ciphersuite_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256 -> "ECDHE-RSA-CHACHA20-POLY1305"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_256_CBC_SHA384 -> "ECDHE-RSA-AES256-SHA384"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_128_CBC_SHA256 -> "ECDHE-RSA-AES128-SHA256"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_256_CBC_SHA -> "ECDHE-RSA-AES256-SHA"
            tls_ciphersuite_ECDHE_RSA_WITH_AES_128_CBC_SHA -> "ECDHE-RSA-AES128-SHA"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384 -> "ECDHE-ECDSA-AES256-GCM-SHA384"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256 -> "ECDHE-ECDSA-AES128-GCM-SHA256"
            tls_ciphersuite_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256 -> "ECDHE-ECDSA-CHACHA20-POLY1305"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_CBC_SHA384 -> "ECDHE-ECDSA-AES256-SHA384"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_CBC_SHA256 -> "ECDHE-ECDSA-AES128-SHA256"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_256_CBC_SHA -> "ECDHE-ECDSA-AES256-SHA"
            tls_ciphersuite_ECDHE_ECDSA_WITH_AES_128_CBC_SHA -> "ECDHE-ECDSA-AES128-SHA"
            tls_ciphersuite_RSA_WITH_AES_256_GCM_SHA384 -> "AES256-GCM-SHA384"
            tls_ciphersuite_RSA_WITH_AES_128_GCM_SHA256 -> "AES128-GCM-SHA256"
            tls_ciphersuite_RSA_WITH_AES_256_CBC_SHA256 -> "AES256-SHA256"
            tls_ciphersuite_RSA_WITH_AES_128_CBC_SHA256 -> "AES128-SHA256"
            tls_ciphersuite_RSA_WITH_AES_256_CBC_SHA -> "AES256-SHA"
            tls_ciphersuite_RSA_WITH_AES_128_CBC_SHA -> "AES128-SHA"
            else -> "CIPHER_0x${suite.toInt().toString(16).uppercase()}"
        }

        private fun snapshotConnectionMetadata(
            nwConn: NSObject,
            existingLeafDer: ByteArray?
        ): ConnectionMetadataSnapshot {
            val path = nw_connection_copy_current_path(nwConn)
            val localEp = path?.let { nw_path_copy_effective_local_endpoint(it) }
            val remoteEp = path?.let { nw_path_copy_effective_remote_endpoint(it) }
                ?: nw_connection_copy_endpoint(nwConn)
            val localAddr = localEp?.let { endpointToSocketAddress(it) }
            val remoteAddr = remoteEp?.let { endpointToSocketAddress(it) }

            val tlsProtoMeta = nw_connection_copy_protocol_metadata(nwConn, nw_protocol_copy_tls_definition())
            val secMeta = tlsProtoMeta?.let { nw_tls_copy_sec_protocol_metadata(it) }
            val alpn = secMeta?.let { sec_protocol_metadata_get_negotiated_protocol(it)?.toKString() }
                ?.takeIf { it.isNotEmpty() }
            val proto = secMeta?.let { mapNegotiatedProtocol(sec_protocol_metadata_get_negotiated_tls_protocol_version(it)) }
            val cipher = secMeta?.let { mapCiphersuiteName(sec_protocol_metadata_get_negotiated_tls_ciphersuite(it)) }

            var leafDer = existingLeafDer
            if (leafDer == null && secMeta != null) {
                sec_protocol_metadata_access_peer_certificate_chain(secMeta) { secCert ->
                    if (leafDer == null && secCert != null) {
                        val certRef = sec_certificate_copy_ref(secCert)
                        if (certRef != null) {
                            try {
                                leafDer = copyCertDer(certRef)
                            } finally {
                                CFRelease(certRef)
                            }
                        }
                    }
                }
            }

            return ConnectionMetadataSnapshot(
                localAddr = localAddr,
                remoteAddr = remoteAddr,
                alpnProtocol = alpn,
                protocol = proto,
                cipherName = cipher,
                peerCertDer = leafDer
            )
        }

        private fun endpointToSocketAddress(ep: NSObject): KNodeSocketAddress? {
            if (nw_endpoint_get_type(ep) != nw_endpoint_type_address) return null
            val addrStrPtr = nw_endpoint_copy_address_string(ep)
            val host = if (addrStrPtr != null) {
                try {
                    addrStrPtr.toKString()
                } finally {
                    free(addrStrPtr)
                }
            } else {
                return null
            }
            val port = nw_endpoint_get_port(ep).toInt()
            val sa = nw_endpoint_get_address(ep)
            val fam = if (sa != null && sa.pointed.sa_family.toInt() == AF_INET6) "IPv6" else "IPv4"
            return KNodeSocketAddress(host, fam, port)
        }

        private fun resolveBindEndpoint(host: String, port: Int): ResolvedBindEndpoint = memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_family = if (':' in host) AF_INET6 else AF_INET
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = IPPROTO_TCP
            hints.ai_flags = AI_PASSIVE
            val resVar = alloc<CPointerVar<addrinfo>>()
            val rc = getaddrinfo(host, port.toString(), hints.ptr, resVar.ptr)
            if (rc != 0) throw KNodeException("getaddrinfo failed: $rc", code = "ENOTFOUND")
            val head = resVar.value ?: throw KNodeException("Unable to bind $host:$port", code = "EAI_NONAME")
            try {
                val info = head.pointed
                val sa = info.ai_addr ?: throw KNodeException("Unable to bind $host:$port", code = "EAI_NONAME")
                val ep = nw_endpoint_create_address(sa)
                    ?: throw KNodeException("nw_endpoint_create_address failed", code = "ERR_TLS_LISTEN")
                val fam = info.ai_family
                val resolvedHost = if (host.isEmpty()) {
                    if (fam == AF_INET6) "::" else "0.0.0.0"
                } else {
                    val addrStrPtr = nw_endpoint_copy_address_string(ep)
                    if (addrStrPtr != null) {
                        try {
                            addrStrPtr.toKString()
                        } finally {
                            free(addrStrPtr)
                        }
                    } else {
                        host
                    }
                }
                ResolvedBindEndpoint(ep, resolvedHost, fam)
            } finally {
                freeaddrinfo(head)
            }
        }

        private fun prepareTrustWithCustomCa(
            trust: SecTrustRef,
            customCa: List<KNodeBuffer>
        ): ByteArray? = memScoped {
            val leafDer = extractLeafDerFromTrust(trust)
            if (customCa.isNotEmpty()) {
                val certRefs = ArrayList<SecCertificateRef>()
                for (buf in customCa) {
                    for (der in PemCertParser.extractPemBlocks(buf.toByteArray(), "CERTIFICATE")) {
                        val cfData = der.usePinned { dPin ->
                            CFDataCreate(kCFAllocatorDefault, dPin.addressOf(0).reinterpret(), der.size.convert())
                        } ?: continue
                        val certRef = SecCertificateCreateWithData(kCFAllocatorDefault, cfData)
                        CFRelease(cfData)
                        if (certRef != null) certRefs.add(certRef)
                    }
                }
                if (certRefs.isNotEmpty()) {
                    try {
                        val arrPtr = allocArray<COpaquePointerVar>(certRefs.size)
                        for (i in certRefs.indices) arrPtr[i] = certRefs[i]
                        val cfArr = CFArrayCreate(
                            kCFAllocatorDefault,
                            arrPtr.reinterpret(),
                            certRefs.size.convert(),
                            kCFTypeArrayCallBacks.ptr
                        )
                        if (cfArr != null) {
                            SecTrustSetAnchorCertificates(trust, cfArr)
                            SecTrustSetAnchorCertificatesOnly(trust, true)
                            CFRelease(cfArr)
                        }
                    } finally {
                        for (c in certRefs) CFRelease(c)
                    }
                }
            }
            leafDer
        }

        private fun evaluateServerTrustAsync(
            trustObj: NSObject?,
            customCa: List<KNodeBuffer>,
            verifyQueue: NSObject?,
            onResult: (TrustResult) -> Unit
        ) {
            val trust: SecTrustRef = trustObj?.let { sec_trust_copy_ref(it) }
                ?: run {
                    onResult(TrustResult(false, "UNABLE_TO_VERIFY_LEAF_SIGNATURE", null))
                    return
                }
            var asyncDispatched = false
            try {
                val leafDer = prepareTrustWithCustomCa(trust, customCa)
                val status = SecTrustEvaluateAsyncWithError(trust, verifyQueue) { _, ok, cfErr ->
                    try {
                        val errMsg = if (ok) {
                            null
                        } else {
                            cfErr?.let { cfErrorMessage(it) }?.takeIf { it.isNotBlank() }
                                ?: "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                        }
                        onResult(TrustResult(ok, errMsg, leafDer))
                    } finally {
                        CFRelease(trust)
                    }
                }
                if (status == errSecSuccess) {
                    asyncDispatched = true
                } else {
                    onResult(TrustResult(false, "SecTrustEvaluateAsyncWithError failed (OSStatus=$status)", leafDer))
                }
            } finally {
                if (!asyncDispatched) {
                    CFRelease(trust)
                }
            }
        }

        private fun evaluateAcceptedPeerTrust(
            incomingConn: NSObject,
            tlsOptions: KNodeTlsOptions,
            peerCertDer: ByteArray?
        ): Pair<Boolean, String?> {
            if (!tlsOptions.requestCert) return false to null
            if (peerCertDer == null) return false to "NO_PEER_CERT"
            val tlsProtoMeta = nw_connection_copy_protocol_metadata(incomingConn, nw_protocol_copy_tls_definition())
            val secMeta = tlsProtoMeta?.let { nw_tls_copy_sec_protocol_metadata(it) }
                ?: return false to "NO_PEER_CERT"
            val certRefs = ArrayList<SecCertificateRef>()
            sec_protocol_metadata_access_peer_certificate_chain(secMeta) { secCert ->
                if (secCert != null) {
                    sec_certificate_copy_ref(secCert)?.let { certRefs.add(it) }
                }
            }
            if (certRefs.isEmpty()) return false to "NO_PEER_CERT"
            return try {
                memScoped {
                    val arrPtr = allocArray<COpaquePointerVar>(certRefs.size)
                    for (i in certRefs.indices) arrPtr[i] = certRefs[i]
                    val certArray = CFArrayCreate(
                        kCFAllocatorDefault,
                        arrPtr.reinterpret(),
                        certRefs.size.convert(),
                        kCFTypeArrayCallBacks.ptr
                    ) ?: return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                    try {
                        val policy = SecPolicyCreateBasicX509()
                            ?: return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                        try {
                            val trustVar = alloc<SecTrustRefVar>()
                            val status = SecTrustCreateWithCertificates(certArray, policy, trustVar.ptr)
                            val trust = trustVar.value
                            if (status != errSecSuccess || trust == null) {
                                return false to "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
                            }
                            try {
                                val res = evaluateSecTrustRef(trust, tlsOptions.ca)
                                res.authorized to res.error
                            } finally {
                                CFRelease(trust)
                            }
                        } finally {
                            CFRelease(policy)
                        }
                    } finally {
                        CFRelease(certArray)
                    }
                }
            } finally {
                for (certRef in certRefs) CFRelease(certRef)
            }
        }

        private fun evaluateSecTrustRef(
            trust: SecTrustRef,
            customCa: List<KNodeBuffer>
        ): TrustResult = memScoped {
            val leafDer = prepareTrustWithCustomCa(trust, customCa)
            val errVar = alloc<CFErrorRefVar>()
            val ok = SecTrustEvaluateWithError(trust, errVar.ptr)
            val errMsg = errVar.value?.let { cfErr ->
                try {
                    cfErrorMessage(cfErr)
                } finally {
                    CFRelease(cfErr)
                }
            }
            if (ok) {
                TrustResult(true, null, leafDer)
            } else {
                TrustResult(false, errMsg?.takeIf { it.isNotBlank() } ?: "UNABLE_TO_VERIFY_LEAF_SIGNATURE", leafDer)
            }
        }

        private fun evaluateServerTrust(
            trustObj: NSObject?,
            customCa: List<KNodeBuffer>
        ): TrustResult {
            val trust: SecTrustRef = trustObj?.let { sec_trust_copy_ref(it) }
                ?: return TrustResult(false, "UNABLE_TO_VERIFY_LEAF_SIGNATURE", null)
            return try {
                evaluateSecTrustRef(trust, customCa)
            } finally {
                CFRelease(trust)
            }
        }

        private fun extractLeafDerFromTrust(trust: SecTrustRef): ByteArray? {
            val chain = SecTrustCopyCertificateChain(trust) ?: return null
            try {
                if (CFArrayGetCount(chain) <= 0L) return null
                val certRef: SecCertificateRef = CFArrayGetValueAtIndex(chain, 0)?.reinterpret() ?: return null
                return copyCertDer(certRef)
            } finally {
                CFRelease(chain)
            }
        }

        private fun copyCertDer(certRef: SecCertificateRef): ByteArray? {
            val data = SecCertificateCopyData(certRef) ?: return null
            try {
                val len = CFDataGetLength(data).toInt()
                val ptr = CFDataGetBytePtr(data) ?: return null
                return ByteArray(len) { ptr[it].toByte() }
            } finally {
                CFRelease(data)
            }
        }

        private fun buildServerIdentity(options: KNodeTlsOptions): NSObject {
            if (options.pfx != null) {
                return buildSecIdentityFromPfx(options.pfx!!, options.passphrase ?: "")
            }
            val certBuf = options.cert
                ?: throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            val keyBuf = options.key
                ?: throw KNodeException("tls.createServer requires a private key", code = "ERR_TLS_KEY_MISSING")
            return buildSecIdentity(certBuf, keyBuf)
        }

        private fun buildSecIdentity(certBuf: KNodeBuffer, keyBuf: KNodeBuffer): NSObject = memScoped {
            val certDers = PemCertParser.extractPemBlocks(certBuf.toByteArray(), "CERTIFICATE")
            if (certDers.isEmpty()) {
                throw KNodeException("tls.createServer requires a certificate", code = "ERR_TLS_CERT_MISSING")
            }
            val (_, keyDer) = PemCertParser.extractPrivateKeyDer(keyBuf.toByteArray())
                ?: throw KNodeException("Invalid private key PEM/DER", code = "ERR_TLS_KEY_INVALID")
            val secKeyInput = extractSecKeyInput(keyDer)
                ?: throw KNodeException("Unsupported or invalid private key DER", code = "ERR_TLS_KEY_INVALID")

            val certRefs = ArrayList<SecCertificateRef>(certDers.size)
            for (der in certDers) {
                val cfData = der.usePinned { dPin ->
                    CFDataCreate(kCFAllocatorDefault, dPin.addressOf(0).reinterpret(), der.size.convert())
                } ?: continue
                val certRef = SecCertificateCreateWithData(kCFAllocatorDefault, cfData)
                CFRelease(cfData)
                if (certRef != null) certRefs.add(certRef)
            }
            if (certRefs.isEmpty()) {
                throw KNodeException("Invalid X.509 certificate PEM/DER", code = "ERR_TLS_CERT")
            }

            var secKeyRef: platform.Security.SecKeyRef? = null
            var secIdentityRef: platform.Security.SecIdentityRef? = null
            try {
                val keyData = secKeyInput.raw.usePinned { kPin ->
                    CFDataCreate(kCFAllocatorDefault, kPin.addressOf(0).reinterpret(), secKeyInput.raw.size.convert())
                } ?: throw KNodeException("CFDataCreate(key) failed", code = "ERR_TLS_KEY_INVALID")

                val bitsVar = alloc<IntVar>()
                bitsVar.value = secKeyInput.bitCount
                val bitsRef: CFNumberRef? = CFNumberCreate(kCFAllocatorDefault, kCFNumberSInt32Type, bitsVar.ptr)

                val kArr = allocArray<COpaquePointerVar>(3)
                val vArr = allocArray<COpaquePointerVar>(3)
                kArr[0] = kSecAttrKeyType?.reinterpret()
                vArr[0] = secKeyInput.keyType?.reinterpret()
                kArr[1] = kSecAttrKeyClass?.reinterpret()
                vArr[1] = kSecAttrKeyClassPrivate?.reinterpret()
                kArr[2] = kSecAttrKeySizeInBits?.reinterpret()
                vArr[2] = bitsRef?.reinterpret()
                val attrs = CFDictionaryCreate(
                    kCFAllocatorDefault,
                    kArr.reinterpret(),
                    vArr.reinterpret(),
                    3L,
                    kCFTypeDictionaryKeyCallBacks.ptr,
                    kCFTypeDictionaryValueCallBacks.ptr
                )
                bitsRef?.let { CFRelease(it) }
                if (attrs == null) {
                    CFRelease(keyData)
                    throw KNodeException("CFDictionaryCreate(keyAttrs) failed", code = "ERR_TLS_KEY_INVALID")
                }

                val errVar = alloc<CFErrorRefVar>()
                secKeyRef = SecKeyCreateWithData(keyData, attrs, errVar.ptr)
                CFRelease(attrs)
                CFRelease(keyData)
                if (secKeyRef == null) {
                    val desc = errVar.value?.let { cfErr ->
                        try {
                            cfErrorMessage(cfErr)
                        } finally {
                            CFRelease(cfErr)
                        }
                    } ?: "unknown error"
                    throw KNodeException("SecKeyCreateWithData failed: $desc", code = "ERR_TLS_KEY_INVALID")
                }
                errVar.value?.let { CFRelease(it) }

                secIdentityRef = SecIdentityCreate(kCFAllocatorDefault, certRefs[0], secKeyRef)
                    ?: throw KNodeException("SecIdentityCreate failed (certificate and private key do not match)", code = "ERR_TLS_CERT")

                val identityObj = if (certRefs.size > 1) {
                    val extraCount = certRefs.size - 1
                    val arrPtr = allocArray<COpaquePointerVar>(extraCount)
                    for (i in 0 until extraCount) arrPtr[i] = certRefs[i + 1]
                    val chainArr = CFArrayCreate(
                        kCFAllocatorDefault,
                        arrPtr.reinterpret(),
                        extraCount.convert(),
                        kCFTypeArrayCallBacks.ptr
                    ) ?: throw KNodeException("CFArrayCreate(chain) failed", code = "ERR_TLS_CERT")
                    try {
                        sec_identity_create_with_certificates(secIdentityRef, chainArr)
                    } finally {
                        CFRelease(chainArr)
                    }
                } else {
                    sec_identity_create(secIdentityRef)
                }
                identityObj ?: throw KNodeException("sec_identity_create failed", code = "ERR_TLS_CERT")
            } finally {
                secIdentityRef?.let { CFRelease(it) }
                secKeyRef?.let { CFRelease(it) }
                for (c in certRefs) CFRelease(c)
            }
        }

        private fun buildSecIdentityFromPfx(pfx: KNodeBuffer, passphrase: String): NSObject = memScoped {
            val p12Bytes = pfx.toByteArray()
            val p12Data = p12Bytes.usePinned { pPin ->
                CFDataCreate(kCFAllocatorDefault, pPin.addressOf(0).reinterpret(), p12Bytes.size.convert())
            } ?: throw KNodeException("CFDataCreate(pfx) failed", code = "ERR_TLS_CERT")
            val passCf = CFStringCreateWithCString(kCFAllocatorDefault, passphrase, kCFStringEncodingUTF8)
                ?: run {
                    CFRelease(p12Data)
                    throw KNodeException("CFStringCreate(passphrase) failed", code = "ERR_TLS_CERT")
                }
            val kArr = allocArray<COpaquePointerVar>(1)
            val vArr = allocArray<COpaquePointerVar>(1)
            kArr[0] = kSecImportExportPassphrase
            vArr[0] = passCf
            val optDict = CFDictionaryCreate(
                kCFAllocatorDefault,
                kArr.reinterpret(),
                vArr.reinterpret(),
                1L,
                kCFTypeDictionaryKeyCallBacks.ptr,
                kCFTypeDictionaryValueCallBacks.ptr
            )
            CFRelease(passCf)
            if (optDict == null) {
                CFRelease(p12Data)
                throw KNodeException("CFDictionaryCreate(pfx) failed", code = "ERR_TLS_CERT")
            }

            val itemsVar = alloc<CFArrayRefVar>()
            val rc = SecPKCS12Import(p12Data, optDict, itemsVar.ptr)
            CFRelease(optDict)
            CFRelease(p12Data)
            if (rc != 0) throw KNodeException("SecPKCS12Import failed (OSStatus=$rc)", code = "ERR_TLS_CERT")
            val items = itemsVar.value ?: throw KNodeException("SecPKCS12Import returned empty items", code = "ERR_TLS_CERT")
            try {
                if (CFArrayGetCount(items) <= 0L) throw KNodeException("No identity in imported PKCS12", code = "ERR_TLS_CERT")
                val dict: CFDictionaryRef = CFArrayGetValueAtIndex(items, 0)?.reinterpret()
                    ?: throw KNodeException("Missing PKCS12 item dictionary", code = "ERR_TLS_CERT")
                val identityRaw = CFDictionaryGetValue(dict, kSecImportItemIdentity)
                    ?: throw KNodeException("Missing kSecImportItemIdentity", code = "ERR_TLS_CERT")
                val secIdRef: platform.Security.SecIdentityRef = identityRaw.reinterpret()
                sec_identity_create(secIdRef)
                    ?: throw KNodeException("sec_identity_create failed", code = "ERR_TLS_CERT")
            } finally {
                CFRelease(items)
            }
        }

        private fun extractSecKeyInput(der: ByteArray): SecKeyInput? {
            val root = readAsn1Tlv(der, 0) ?: return null
            if (root.tag != 0x30) return null
            val children = parseAsn1Children(der, root.contentStart, root.contentEnd)
            if (children.size < 2) return null

            // Check if PKCS#8 PrivateKeyInfo: SEQUENCE { INTEGER(0), SEQUENCE { OID ... }, OCTET STRING ... }
            if (children.size >= 3 && children[0].tag == 0x02 && children[1].tag == 0x30 && children[2].tag == 0x04) {
                val algChildren = parseAsn1Children(der, children[1].contentStart, children[1].contentEnd)
                if (algChildren.isEmpty() || algChildren[0].tag != 0x06) return null
                val oid = der.copyOfRange(algChildren[0].contentStart, algChildren[0].contentEnd)
                val inner = der.copyOfRange(children[2].contentStart, children[2].contentEnd)
                return when {
                    oid.contentEquals(RSA_OID) -> buildRsaKeyInput(inner)
                    oid.contentEquals(EC_OID) -> {
                        val curveOid = algChildren.getOrNull(1)?.takeIf { it.tag == 0x06 }
                            ?.let { der.copyOfRange(it.contentStart, it.contentEnd) }
                        buildEcKeyInput(inner, curveOid)
                    }
                    else -> null
                }
            }

            // Check if SEC1 ECPrivateKey: SEQUENCE { INTEGER(1), OCTET STRING(d), ... }
            if (children[0].tag == 0x02 && children[1].tag == 0x04) {
                val verLen = children[0].contentEnd - children[0].contentStart
                if (verLen == 1 && der[children[0].contentStart].toInt() == 1) {
                    return buildEcKeyInput(der, null)
                }
            }

            // Check if raw PKCS#1 RSAPrivateKey: SEQUENCE { INTEGER(0), INTEGER(n), INTEGER(e), INTEGER(d), ... }
            if (children.size >= 9 && children.take(9).all { it.tag == 0x02 }) {
                return buildRsaKeyInput(der)
            }
            return null
        }

        private fun buildRsaKeyInput(pkcs1Der: ByteArray): SecKeyInput? {
            val root = readAsn1Tlv(pkcs1Der, 0) ?: return null
            if (root.tag != 0x30) return null
            val fields = parseAsn1Children(pkcs1Der, root.contentStart, root.contentEnd)
            if (fields.size < 9 || fields.take(9).any { it.tag != 0x02 }) return null
            val modNode = fields[1]
            var start = modNode.contentStart
            while (start < modNode.contentEnd && pkcs1Der[start].toInt() == 0) start++
            val modBytes = (modNode.contentEnd - start).coerceAtLeast(1)
            return SecKeyInput(pkcs1Der, kSecAttrKeyTypeRSA, modBytes * 8)
        }

        private fun buildEcKeyInput(sec1Der: ByteArray, outerCurveOid: ByteArray?): SecKeyInput? {
            val root = readAsn1Tlv(sec1Der, 0) ?: return null
            if (root.tag != 0x30) return null
            val fields = parseAsn1Children(sec1Der, root.contentStart, root.contentEnd)
            if (fields.size < 2 || fields[0].tag != 0x02 || fields[1].tag != 0x04) return null
            val dBytes = sec1Der.copyOfRange(fields[1].contentStart, fields[1].contentEnd)
            if (dBytes.isEmpty()) return null

            var curveOid = outerCurveOid
            var pubBitString: ByteArray? = null
            for (i in 2 until fields.size) {
                val f = fields[i]
                if (f.tag == 0xA0) {
                    val inner = parseAsn1Children(sec1Der, f.contentStart, f.contentEnd).firstOrNull()
                    if (inner != null && inner.tag == 0x06) {
                        curveOid = sec1Der.copyOfRange(inner.contentStart, inner.contentEnd)
                    }
                } else if (f.tag == 0xA1) {
                    val bs = parseAsn1Children(sec1Der, f.contentStart, f.contentEnd).firstOrNull()
                    if (bs != null && bs.tag == 0x03 && bs.contentEnd - bs.contentStart >= 2) {
                        pubBitString = sec1Der.copyOfRange(bs.contentStart + 1, bs.contentEnd)
                    }
                }
            }
            val pub = pubBitString ?: return null
            if (pub.isEmpty() || pub[0] != 0x04.toByte()) return null
            val (coordSize, bits) = when {
                curveOid != null && curveOid.contentEquals(PRIME256V1_OID) -> 32 to 256
                curveOid != null && curveOid.contentEquals(SECP384R1_OID) -> 48 to 384
                curveOid != null && curveOid.contentEquals(SECP521R1_OID) -> 66 to 521
                else -> {
                    val inferred = ((pub.size - 1) / 2).coerceAtLeast(dBytes.size)
                    when (inferred) {
                        32 -> 32 to 256
                        48 -> 48 to 384
                        66 -> 66 to 521
                        else -> return null
                    }
                }
            }
            if (pub.size != 1 + coordSize * 2) return null
            val paddedD = ByteArray(coordSize)
            val dSrcOff = (dBytes.size - coordSize).coerceAtLeast(0)
            val dCopyLen = dBytes.size - dSrcOff
            dBytes.copyInto(paddedD, coordSize - dCopyLen, dSrcOff, dBytes.size)
            val x963 = ByteArray(1 + coordSize * 3)
            pub.copyInto(x963, 0)
            paddedD.copyInto(x963, 1 + coordSize * 2)
            return SecKeyInput(x963, kSecAttrKeyTypeECSECPrimeRandom, bits)
        }

        private fun readAsn1Tlv(der: ByteArray, offset: Int): Asn1Node? {
            if (offset >= der.size) return null
            val tag = der[offset].toInt() and 0xFF
            if (offset + 1 >= der.size) return null
            val lenByte = der[offset + 1].toInt() and 0xFF
            var pos = offset + 2
            val len = if ((lenByte and 0x80) == 0) {
                lenByte
            } else {
                val numBytes = lenByte and 0x7F
                if (numBytes == 0 || numBytes > 4 || pos + numBytes > der.size) return null
                var acc = 0
                repeat(numBytes) {
                    acc = (acc shl 8) or (der[pos++].toInt() and 0xFF)
                }
                acc
            }
            if (len < 0 || pos + len > der.size) return null
            return Asn1Node(tag, pos, pos + len, pos + len)
        }

        private fun parseAsn1Children(der: ByteArray, start: Int, end: Int): List<Asn1Node> {
            val out = ArrayList<Asn1Node>()
            var pos = start
            while (pos < end) {
                val node = readAsn1Tlv(der, pos) ?: break
                out.add(node)
                if (node.nextOffset <= pos) break
                pos = node.nextOffset
            }
            return out
        }

        private fun cfErrorMessage(cfErr: platform.CoreFoundation.CFErrorRef): String? = memScoped {
            val desc = CFErrorCopyDescription(cfErr) ?: return null
            try {
                val buf = allocArray<ByteVar>(512)
                if (CFStringGetCString(desc, buf, 512L, kCFStringEncodingUTF8)) buf.toKString() else null
            } finally {
                CFRelease(desc)
            }
        }

        private fun buildConnectFailure(
            error: NSObject?,
            verifyRejected: Boolean,
            authErr: String?
        ): Throwable = when {
            verifyRejected -> KNodeException(
                "TLS verification failed: ${authErr ?: "UNABLE_TO_VERIFY_LEAF_SIGNATURE"}",
                code = "DEPTH_ZERO_SELF_SIGNED_CERT"
            )
            error != null -> nwErrorToException(error, "connect", isHandshake = true)
            else -> KNodeException("Network TLS client handshake failed", code = "ERR_TLS_HANDSHAKE")
        }

        private fun nwErrorToException(
            error: NSObject,
            syscall: String,
            isHandshake: Boolean,
            defaultCode: String? = null
        ): Throwable = nwErrorDomainCodeToException(
            domain = nw_error_get_error_domain(error),
            code = nw_error_get_error_code(error),
            syscall = syscall,
            isHandshake = isHandshake,
            defaultCode = defaultCode
        )

        private fun nwErrorDomainCodeToException(
            domain: nw_error_domain_t?,
            code: Int,
            syscall: String,
            isHandshake: Boolean,
            defaultCode: String? = null,
            rawDomain: Int? = null
        ): Throwable {
            return when (domain) {
                nw_error_domain_posix -> posixError(syscall, code)
                nw_error_domain_dns -> KNodeException("DNS resolution failed (DNSServiceError=$code)", code = "ENOTFOUND")
                nw_error_domain_tls -> {
                    val errCode = defaultCode ?: if (isHandshake) "ERR_TLS_HANDSHAKE" else "ERR_TLS_READ"
                    KNodeException("Apple Network TLS error (OSStatus=$code)", code = errCode)
                }
                else -> {
                    val errCode = defaultCode ?: if (isHandshake) "ERR_TLS_HANDSHAKE" else "ERR_TLS_IO"
                    KNodeException("Apple Network error (domain=${domain ?: rawDomain}, code=$code)", code = errCode)
                }
            }
        }

        private fun posixError(syscall: String, err: Int): KNodeSystemException {
            val msg = strerror(err)?.toKString() ?: "POSIX errno $err"
            val code = when (err) {
                2 -> "ENOENT"
                13 -> "EACCES"
                48 -> "EADDRINUSE"
                49 -> "EADDRNOTAVAIL"
                54 -> "ECONNRESET"
                60 -> "ETIMEDOUT"
                61 -> "ECONNREFUSED"
                else -> "POSIX_$err"
            }
            return KNodeSystemException(code, -err, syscall, message = "$code: $msg, $syscall")
        }

        private val RSA_OID = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01)
        private val EC_OID = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01)
        private val PRIME256V1_OID = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07)
        private val SECP384R1_OID = byteArrayOf(0x2B, 0x81.toByte(), 0x04, 0x00, 0x22)
    private val SECP521R1_OID = byteArrayOf(0x2B, 0x81.toByte(), 0x04, 0x00, 0x23)
}
