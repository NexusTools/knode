package com.nexustools.knode.ftp.client

import com.nexustools.knode.api.KNodeNetModule
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.api.KNodeTlsModule
import com.nexustools.knode.ftp.common.FtpAddressCodec
import com.nexustools.knode.ftp.common.FtpCommand
import com.nexustools.knode.ftp.common.FtpDataChannelMode
import com.nexustools.knode.ftp.common.FtpException
import com.nexustools.knode.ftp.common.FtpProtectionLevel
import com.nexustools.knode.ftp.common.FtpReply
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Manages FTP data-channel negotiation (`EPSV`, `PASV`, `EPRT`, `PORT`) and optional
 * `PROT P` TLS data socket establishment over `knode` `net` and `tls`.
 */
class FtpDataChannelClient(
    private val options: FtpClientOptions,
    private val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) {
    class PreparedDataChannel internal constructor(
        val awaitSocket: () -> KNodePromise<KNodeDuplex>,
        val cancel: () -> Unit
    )

    private fun netModule(): KNodeNetModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.NET) as? KNodeNetModule) ?: KNodeNet

    private fun tlsModule(): KNodeTlsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.TLS) as? KNodeTlsModule) ?: KNodeTls

    fun openPassive(
        controlHost: String,
        localControlHost: String,
        protectionLevel: FtpProtectionLevel,
        sendCommand: (String, String?) -> KNodePromise<FtpReply>
    ): KNodePromise<PreparedDataChannel> {
        val preferEpsv = options.dataChannelMode == FtpDataChannelMode.EXTENDED_PASSIVE ||
            ':' in controlHost
        val firstVerb = if (preferEpsv) FtpCommand.EPSV else FtpCommand.PASV
        return sendCommand(firstVerb, null).thenCompose { reply ->
            if (!reply.isPositive && preferEpsv) {
                sendCommand(FtpCommand.PASV, null)
            } else {
                KNodePromise.resolve(reply, eventLoop)
            }
        }.then { reply ->
            if (!reply.isPositive) {
                throw FtpException(
                    message = "Passive mode negotiation failed: ${reply.code} ${reply.message}",
                    replyCode = reply.code,
                    reply = reply,
                    command = firstVerb
                )
            }
            val endpoint = if (reply.code == 229) {
                val port = FtpAddressCodec.decodeEpsv(reply.message)
                FtpAddressCodec.Endpoint(controlHost, port, if (':' in controlHost) 2 else 1)
            } else {
                val parsed = FtpAddressCodec.decodePasv(reply.message)
                val resolvedHost = if (
                    options.strictPassiveHost &&
                    (parsed.host == "0.0.0.0" || parsed.host != controlHost)
                ) {
                    controlHost
                } else {
                    parsed.host
                }
                FtpAddressCodec.Endpoint(resolvedHost, parsed.port, 1)
            }

            // Start outbound connect immediately in case server expects connection before/with transfer command
            val socketPromise = connectDataSocket(endpoint.host, endpoint.port, protectionLevel)
            PreparedDataChannel(
                awaitSocket = { socketPromise },
                cancel = {
                    socketPromise.then { sock -> sock.dispose() }.catchError { Unit }
                }
            )
        }
    }

    fun openActive(
        localHost: String,
        protectionLevel: FtpProtectionLevel,
        sendCommand: (String, String?) -> KNodePromise<FtpReply>
    ): KNodePromise<PreparedDataChannel> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        val server: KNodeNetServer = if (protectionLevel == FtpProtectionLevel.PRIVATE) {
            tlsModule().createServer(
                KNodeTlsOptions(
                    key = options.tlsOptions.key,
                    cert = options.tlsOptions.cert,
                    ca = options.tlsOptions.ca,
                    rejectUnauthorized = options.tlsOptions.rejectUnauthorized
                )
            )
        } else {
            netModule().createServer()
        }

        val acceptedPromiseResolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        var accepted = false
        val connDisp = server.onConnection { incoming ->
            if (!accepted) {
                accepted = true
                server.close()
                acceptedPromiseResolvers.resolve(incoming)
            } else {
                incoming.dispose()
            }
        }
        var errDisp: KNodeDisposable? = null
        errDisp = server.onError { err ->
            if (!accepted) {
                connDisp.dispose()
                errDisp?.dispose()
                server.close()
                acceptedPromiseResolvers.reject(err)
            }
        }

        val listenResolvers = KNodePromise.withResolvers<Int>(eventLoop)
        server.onListening {
            val port = server.address()?.port ?: 0
            if (port <= 0) {
                server.close()
                listenResolvers.reject(FtpException("Failed to bind ephemeral active FTP port"))
            } else {
                listenResolvers.resolve(port)
            }
        }
        server.listen(KNodeNetListenOptions(port = 0, host = localHost))

        return listenResolvers.promise.thenCompose { port ->
            val useEprt = options.dataChannelMode == FtpDataChannelMode.EXTENDED_ACTIVE || ':' in localHost
            val verb = if (useEprt) FtpCommand.EPRT else FtpCommand.PORT
            val arg = if (useEprt) {
                FtpAddressCodec.encodeEprt(localHost, port)
            } else {
                FtpAddressCodec.encodePort(localHost, port)
            }
            sendCommand(verb, arg).then { reply ->
                if (!reply.isPositive) {
                    connDisp.dispose()
                    errDisp?.dispose()
                    server.close()
                    throw FtpException(
                        message = "Active mode command $verb failed: ${reply.code} ${reply.message}",
                        replyCode = reply.code,
                        reply = reply,
                        command = verb
                    )
                }
                PreparedDataChannel(
                    awaitSocket = { acceptedPromiseResolvers.promise },
                    cancel = {
                        connDisp.dispose()
                        errDisp?.dispose()
                        server.close()
                        if (!accepted) {
                            acceptedPromiseResolvers.reject(FtpException("Active data channel cancelled"))
                        }
                    }
                )
            }
        }.catchCompose { err ->
            connDisp.dispose()
            errDisp?.dispose()
            server.close()
            KNodePromise.reject(err, eventLoop)
        }
    }

    fun prepareDataChannel(
        controlHost: String,
        localControlHost: String,
        protectionLevel: FtpProtectionLevel,
        sendCommand: (String, String?) -> KNodePromise<FtpReply>
    ): KNodePromise<PreparedDataChannel> = when (options.dataChannelMode) {
        FtpDataChannelMode.PASSIVE,
        FtpDataChannelMode.EXTENDED_PASSIVE ->
            openPassive(controlHost, localControlHost, protectionLevel, sendCommand)
        FtpDataChannelMode.ACTIVE,
        FtpDataChannelMode.EXTENDED_ACTIVE ->
            openActive(localControlHost, protectionLevel, sendCommand)
    }

    private fun connectDataSocket(
        host: String,
        port: Int,
        protectionLevel: FtpProtectionLevel
    ): KNodePromise<KNodeDuplex> {
        val resolvers = KNodePromise.withResolvers<KNodeDuplex>(eventLoop)
        var settled = false
        if (protectionLevel == FtpProtectionLevel.PRIVATE) {
            val tlsSock = tlsModule().connect(
                options.tlsOptions.copy(
                    port = port,
                    host = host,
                    servername = options.tlsOptions.servername ?: options.host,
                    timeoutMs = options.connectTimeoutMs
                )
            )
            var secDisp: KNodeDisposable? = null
            var errDisp: KNodeDisposable? = null
            secDisp = tlsSock.onSecureConnect {
                if (!settled) {
                    settled = true
                    secDisp?.dispose()
                    errDisp?.dispose()
                    resolvers.resolve(tlsSock)
                }
            }
            errDisp = tlsSock.onError { err ->
                if (!settled) {
                    settled = true
                    secDisp?.dispose()
                    errDisp?.dispose()
                    tlsSock.destroy()
                    resolvers.reject(err)
                }
            }
        } else {
            val netSock: KNodeNetSocket = netModule().connect(
                KNodeNetConnectOptions(
                    port = port,
                    host = host,
                    timeoutMs = options.connectTimeoutMs,
                    noDelay = true
                )
            )
            var connDisp: KNodeDisposable? = null
            var errDisp: KNodeDisposable? = null
            connDisp = netSock.onConnect {
                if (!settled) {
                    settled = true
                    connDisp?.dispose()
                    errDisp?.dispose()
                    resolvers.resolve(netSock)
                }
            }
            errDisp = netSock.onError { err ->
                if (!settled) {
                    settled = true
                    connDisp?.dispose()
                    errDisp?.dispose()
                    netSock.destroy()
                    resolvers.reject(err)
                }
            }
        }
        return resolvers.promise
    }
}
