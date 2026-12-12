package com.nexustools.knode.webauthn.web

internal expect object WebWebAuthnInterop {
    fun isSupported(): Boolean

    fun isUserVerifyingPlatformAuthenticatorAvailable(onResult: (Boolean) -> Unit)

    fun isConditionalMediationAvailable(onResult: (Boolean) -> Unit)

    fun create(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )

    fun get(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    )
}
