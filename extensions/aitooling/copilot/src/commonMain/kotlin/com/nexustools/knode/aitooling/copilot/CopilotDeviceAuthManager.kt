package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * GitHub OAuth Device Flow client for VS Code GitHub Copilot authentication
 * (`POST /login/device/code` + polled `POST /login/oauth/access_token`), supporting
 * standard `github.com` and GitHub Enterprise Server host overrides.
 */
class CopilotDeviceAuthManager(
    private val clientId: String = DEFAULT_VSCODE_CLIENT_ID,
    private val scope: String = DEFAULT_SCOPE,
    private val defaultEnterpriseHost: String? = null,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch(),
    private val nowMillisProvider: () -> Long = { KNodeModuleAccess.nowMillis() }
) {
    fun resolveGithubHost(enterpriseHost: String? = null): String {
        val raw = (enterpriseHost ?: defaultEnterpriseHost)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return DEFAULT_GITHUB_HOST
        return raw.removePrefix("https://").removePrefix("http://").trimEnd('/')
    }

    suspend fun requestDeviceCode(
        enterpriseHost: String? = null,
        signal: KNodeAbortSignal? = null
    ): CopilotDeviceCodeResponse {
        val host = resolveGithubHost(enterpriseHost)
        val url = "https://$host/login/device/code"
        val body = BinaryObjectCodec.valueToJson(
            BinaryValue.ofObject(
                linkedMapOf(
                    "client_id" to BinaryValue.ofString(clientId),
                    "scope" to BinaryValue.ofString(scope)
                )
            )
        )
        val res = fetchModule.fetch(
            url,
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf(
                    "Accept" to "application/json",
                    "Content-Type" to "application/json"
                ),
                body = KNodeBuffer.from(body),
                signal = signal
            )
        ).await()
        val text = res.text().await()
        if (!res.ok) {
            throw KNodeException(
                "GitHub device code request failed (HTTP ${res.status}): $text",
                code = "ERR_COPILOT_DEVICE_CODE_${res.status}"
            )
        }
        val data = BinaryObjectCodec.jsonToValue(text)
        val deviceCode = data["device_code"]?.asString().orEmpty()
        val userCode = data["user_code"]?.asString().orEmpty()
        val verificationUri = data["verification_uri"]?.asString() ?: "https://$host/login/device"
        if (deviceCode.isBlank() || userCode.isBlank()) {
            throw KNodeException(
                "Invalid GitHub device code response: missing device_code or user_code",
                code = "ERR_COPILOT_DEVICE_RESPONSE"
            )
        }
        return CopilotDeviceCodeResponse(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = verificationUri,
            expiresInSeconds = data["expires_in"]?.asInt() ?: 900,
            intervalSeconds = (data["interval"]?.asInt() ?: 5).coerceAtLeast(1),
            githubHost = host
        )
    }

    suspend fun pollForAccessToken(
        deviceCode: CopilotDeviceCodeResponse,
        enterpriseHost: String? = null,
        signal: KNodeAbortSignal? = null,
        delayFn: suspend (Long) -> Unit = { delay(it) }
    ): CopilotOAuthToken {
        val host = if (enterpriseHost != null) resolveGithubHost(enterpriseHost) else deviceCode.githubHost
        val url = "https://$host/login/oauth/access_token"
        val deadlineMs = nowMillisProvider() + (deviceCode.expiresInSeconds.toLong() * 1000L)
        var intervalSec = deviceCode.intervalSeconds.coerceAtLeast(1)

        while (true) {
            if (signal?.aborted == true) {
                throw CancellationException("Copilot device auth polling cancelled")
            }
            if (nowMillisProvider() >= deadlineMs) {
                throw KNodeException(
                    "GitHub device code expired before user authorization completed",
                    code = "ERR_COPILOT_DEVICE_EXPIRED"
                )
            }

            delayFn(intervalSec.toLong() * 1000L)
            if (signal?.aborted == true) {
                throw CancellationException("Copilot device auth polling cancelled")
            }

            val body = BinaryObjectCodec.valueToJson(
                BinaryValue.ofObject(
                    linkedMapOf(
                        "client_id" to BinaryValue.ofString(clientId),
                        "device_code" to BinaryValue.ofString(deviceCode.deviceCode),
                        "grant_type" to BinaryValue.ofString(DEVICE_GRANT_TYPE)
                    )
                )
            )
            val res = fetchModule.fetch(
                url,
                KNodeFetchRequestInit(
                    method = "POST",
                    headers = mapOf(
                        "Accept" to "application/json",
                        "Content-Type" to "application/json"
                    ),
                    body = KNodeBuffer.from(body),
                    signal = signal
                )
            ).await()
            val text = res.text().await()
            if (!res.ok) {
                throw KNodeException(
                    "GitHub OAuth token poll failed (HTTP ${res.status}): $text",
                    code = "ERR_COPILOT_OAUTH_${res.status}"
                )
            }
            val data = BinaryObjectCodec.jsonToValue(text)
            val accessToken = data["access_token"]?.asString()
            if (!accessToken.isNullOrBlank()) {
                return CopilotOAuthToken(
                    accessToken = accessToken,
                    tokenType = data["token_type"]?.asString() ?: "bearer",
                    scope = data["scope"]?.asString().orEmpty(),
                    githubHost = host
                )
            }

            when (val error = data["error"]?.asString()) {
                "authorization_pending" -> continue
                "slow_down" -> {
                    val serverInterval = data["interval"]?.asInt()
                    intervalSec = if (serverInterval != null && serverInterval > intervalSec) {
                        serverInterval
                    } else {
                        intervalSec + 5
                    }
                    continue
                }
                "expired_token" -> throw KNodeException(
                    "GitHub device code expired",
                    code = "ERR_COPILOT_DEVICE_EXPIRED"
                )
                "access_denied" -> throw KNodeException(
                    "GitHub device authorization denied by user",
                    code = "ERR_COPILOT_ACCESS_DENIED"
                )
                else -> {
                    val desc = data["error_description"]?.asString() ?: error ?: "Unknown OAuth error"
                    throw KNodeException(
                        "GitHub device authorization failed: $desc",
                        code = "ERR_COPILOT_OAUTH_FAILED"
                    )
                }
            }
        }
    }

    companion object {
        const val DEFAULT_VSCODE_CLIENT_ID: String = "Iv1.b507a08c87ecfe98"
        const val DEFAULT_SCOPE: String = "read:user"
        const val DEFAULT_GITHUB_HOST: String = "github.com"
        const val DEVICE_GRANT_TYPE: String = "urn:ietf:params:oauth:grant-type:device_code"
    }
}
