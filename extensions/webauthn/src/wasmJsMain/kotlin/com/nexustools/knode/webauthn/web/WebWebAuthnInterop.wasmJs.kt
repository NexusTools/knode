@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.webauthn.web

@JsFun("() => typeof window !== 'undefined' && typeof window.PublicKeyCredential === 'function' && typeof navigator !== 'undefined' && navigator !== null && typeof navigator.credentials !== 'undefined' && navigator.credentials !== null")
private external fun wasmWebAuthnIsSupported(): Boolean

@JsFun("""(onResult) => {
    if (typeof window === 'undefined' || typeof window.PublicKeyCredential !== 'function' || typeof window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable !== 'function') {
        onResult(false); return;
    }
    window.PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable().then(
        (v) => onResult(Boolean(v)),
        () => onResult(false)
    );
}""")
private external fun wasmWebAuthnUvpaa(onResult: (Boolean) -> Unit)

@JsFun("""(onResult) => {
    if (typeof window === 'undefined' || typeof window.PublicKeyCredential !== 'function' || typeof window.PublicKeyCredential.isConditionalMediationAvailable !== 'function') {
        onResult(false); return;
    }
    window.PublicKeyCredential.isConditionalMediationAvailable().then(
        (v) => onResult(Boolean(v)),
        () => onResult(false)
    );
}""")
private external fun wasmWebAuthnConditional(onResult: (Boolean) -> Unit)

@JsFun("""(reqJson, onOk, onErr) => {
    if (typeof window === 'undefined' || typeof window.PublicKeyCredential !== 'function' || typeof navigator === 'undefined' || !navigator.credentials) {
        onErr('NotSupportedError', 'WebAuthn is unavailable in this browser.'); return;
    }
    const b64uToBuf = (str) => {
        let s = String(str).replace(/-/g, '+').replace(/_/g, '/');
        while (s.length % 4 !== 0) s += '=';
        const bin = atob(s);
        const out = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out.buffer;
    };
    const bufToB64u = (buf) => {
        if (!buf) return '';
        const u8 = buf instanceof ArrayBuffer ? new Uint8Array(buf) : new Uint8Array(buf.buffer || buf);
        let bin = '';
        for (let i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
        return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    };
    try {
        const raw = JSON.parse(reqJson);
        const pk = {
            rp: raw.rp,
            user: { id: b64uToBuf(raw.user.id), name: raw.user.name, displayName: raw.user.displayName },
            challenge: b64uToBuf(raw.challenge),
            pubKeyCredParams: raw.pubKeyCredParams,
            attestation: raw.attestation || 'none'
        };
        if (raw.timeout != null) pk.timeout = raw.timeout;
        if (raw.authenticatorSelection) pk.authenticatorSelection = raw.authenticatorSelection;
        if (raw.excludeCredentials) {
            pk.excludeCredentials = raw.excludeCredentials.map(d => ({ type: d.type, id: b64uToBuf(d.id), transports: d.transports }));
        }
        navigator.credentials.create({ publicKey: pk }).then(
            (cred) => {
                const r = cred.response;
                const transports = (typeof r.getTransports === 'function') ? (r.getTransports() || []).join(',') : '';
                const authData = (typeof r.getAuthenticatorData === 'function') ? bufToB64u(r.getAuthenticatorData()) : '';
                const pubKey = (typeof r.getPublicKey === 'function') ? bufToB64u(r.getPublicKey()) : '';
                const alg = (typeof r.getPublicKeyAlgorithm === 'function') ? String(r.getPublicKeyAlgorithm()) : '';
                onOk([cred.id || '', bufToB64u(cred.rawId), cred.authenticatorAttachment || '', bufToB64u(r.clientDataJSON), bufToB64u(r.attestationObject), transports, authData, pubKey, alg].join('\u001F'));
            },
            (err) => onErr(String((err && err.name) || 'NotAllowedError'), String((err && err.message) || err || 'WebAuthn create failed'))
        );
    } catch (e) {
        onErr(String((e && e.name) || 'TypeError'), String((e && e.message) || e));
    }
}""")
private external fun wasmWebAuthnCreate(reqJson: String, onOk: (String) -> Unit, onErr: (String, String) -> Unit)

@JsFun("""(reqJson, onOk, onErr) => {
    if (typeof window === 'undefined' || typeof window.PublicKeyCredential !== 'function' || typeof navigator === 'undefined' || !navigator.credentials) {
        onErr('NotSupportedError', 'WebAuthn is unavailable in this browser.'); return;
    }
    const b64uToBuf = (str) => {
        let s = String(str).replace(/-/g, '+').replace(/_/g, '/');
        while (s.length % 4 !== 0) s += '=';
        const bin = atob(s);
        const out = new Uint8Array(bin.length);
        for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
        return out.buffer;
    };
    const bufToB64u = (buf) => {
        if (!buf) return '';
        const u8 = buf instanceof ArrayBuffer ? new Uint8Array(buf) : new Uint8Array(buf.buffer || buf);
        let bin = '';
        for (let i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
        return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    };
    try {
        const raw = JSON.parse(reqJson);
        const pk = { challenge: b64uToBuf(raw.challenge) };
        if (raw.timeout != null) pk.timeout = raw.timeout;
        if (raw.rpId != null) pk.rpId = raw.rpId;
        if (raw.userVerification != null) pk.userVerification = raw.userVerification;
        if (raw.allowCredentials) {
            pk.allowCredentials = raw.allowCredentials.map(d => ({ type: d.type, id: b64uToBuf(d.id), transports: d.transports }));
        }
        const opts = { publicKey: pk };
        if (raw.mediation) opts.mediation = raw.mediation;
        navigator.credentials.get(opts).then(
            (cred) => {
                const r = cred.response;
                onOk([cred.id || '', bufToB64u(cred.rawId), cred.authenticatorAttachment || '', bufToB64u(r.clientDataJSON), bufToB64u(r.authenticatorData), bufToB64u(r.signature), r.userHandle ? bufToB64u(r.userHandle) : ''].join('\u001F'));
            },
            (err) => onErr(String((err && err.name) || 'NotAllowedError'), String((err && err.message) || err || 'WebAuthn get failed'))
        );
    } catch (e) {
        onErr(String((e && e.name) || 'TypeError'), String((e && e.message) || e));
    }
}""")
private external fun wasmWebAuthnGet(reqJson: String, onOk: (String) -> Unit, onErr: (String, String) -> Unit)

internal actual object WebWebAuthnInterop {
    actual fun isSupported(): Boolean = wasmWebAuthnIsSupported()

    actual fun isUserVerifyingPlatformAuthenticatorAvailable(onResult: (Boolean) -> Unit) =
        wasmWebAuthnUvpaa(onResult)

    actual fun isConditionalMediationAvailable(onResult: (Boolean) -> Unit) =
        wasmWebAuthnConditional(onResult)

    actual fun create(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) = wasmWebAuthnCreate(requestJson, onResult, onError)

    actual fun get(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) = wasmWebAuthnGet(requestJson, onResult, onError)
}
