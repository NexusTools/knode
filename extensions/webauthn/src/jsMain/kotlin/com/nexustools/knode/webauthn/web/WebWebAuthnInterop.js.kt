package com.nexustools.knode.webauthn.web

internal actual object WebWebAuthnInterop {
    actual fun isSupported(): Boolean =
        js("typeof window !== 'undefined' && typeof window.PublicKeyCredential === 'function' && typeof navigator !== 'undefined' && navigator !== null && typeof navigator.credentials !== 'undefined' && navigator.credentials !== null") as Boolean

    actual fun isUserVerifyingPlatformAuthenticatorAvailable(onResult: (Boolean) -> Unit) {
        if (!isSupported()) {
            onResult(false)
            return
        }
        val pkc: dynamic = js("window.PublicKeyCredential")
        if (jsTypeOf(pkc.isUserVerifyingPlatformAuthenticatorAvailable) != "function") {
            onResult(false)
            return
        }
        pkc.isUserVerifyingPlatformAuthenticatorAvailable().then(
            { v: dynamic -> onResult(v == true); null },
            { _: dynamic -> onResult(false); null }
        )
    }

    actual fun isConditionalMediationAvailable(onResult: (Boolean) -> Unit) {
        if (!isSupported()) {
            onResult(false)
            return
        }
        val pkc: dynamic = js("window.PublicKeyCredential")
        if (jsTypeOf(pkc.isConditionalMediationAvailable) != "function") {
            onResult(false)
            return
        }
        pkc.isConditionalMediationAvailable().then(
            { v: dynamic -> onResult(v == true); null },
            { _: dynamic -> onResult(false); null }
        )
    }

    actual fun create(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        if (!isSupported()) {
            onError("NotSupportedError", "WebAuthn is unavailable in this browser.")
            return
        }
        val helper = buildBrowserHelperScript()
        helper.create(
            requestJson,
            { encoded: dynamic -> onResult(encoded as String) },
            { name: dynamic, msg: dynamic -> onError(name as String, msg as String) }
        )
    }

    actual fun get(
        requestJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        if (!isSupported()) {
            onError("NotSupportedError", "WebAuthn is unavailable in this browser.")
            return
        }
        val helper = buildBrowserHelperScript()
        helper.get(
            requestJson,
            { encoded: dynamic -> onResult(encoded as String) },
            { name: dynamic, msg: dynamic -> onError(name as String, msg as String) }
        )
    }

    private fun buildBrowserHelperScript(): dynamic = js(
        """(function() {
            function b64uToBuf(str) {
                var s = String(str).replace(/-/g, '+').replace(/_/g, '/');
                while (s.length % 4 !== 0) s += '=';
                var bin = atob(s);
                var out = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                return out.buffer;
            }
            function bufToB64u(buf) {
                if (!buf) return '';
                var u8 = buf instanceof ArrayBuffer ? new Uint8Array(buf) : new Uint8Array(buf.buffer || buf);
                var bin = '';
                for (var i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
                return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
            }
            return {
                create: function(reqJson, onOk, onErr) {
                    try {
                        var raw = JSON.parse(reqJson);
                        var pk = {
                            rp: raw.rp,
                            user: { id: b64uToBuf(raw.user.id), name: raw.user.name, displayName: raw.user.displayName },
                            challenge: b64uToBuf(raw.challenge),
                            pubKeyCredParams: raw.pubKeyCredParams,
                            attestation: raw.attestation || 'none'
                        };
                        if (raw.timeout != null) pk.timeout = raw.timeout;
                        if (raw.authenticatorSelection) pk.authenticatorSelection = raw.authenticatorSelection;
                        if (raw.excludeCredentials) {
                            pk.excludeCredentials = raw.excludeCredentials.map(function(d) {
                                return { type: d.type, id: b64uToBuf(d.id), transports: d.transports };
                            });
                        }
                        navigator.credentials.create({ publicKey: pk }).then(function(cred) {
                            var r = cred.response;
                            var transports = (typeof r.getTransports === 'function') ? (r.getTransports() || []).join(',') : '';
                            var authData = (typeof r.getAuthenticatorData === 'function') ? bufToB64u(r.getAuthenticatorData()) : '';
                            var pubKey = (typeof r.getPublicKey === 'function') ? bufToB64u(r.getPublicKey()) : '';
                            var alg = (typeof r.getPublicKeyAlgorithm === 'function') ? String(r.getPublicKeyAlgorithm()) : '';
                            var out = [
                                cred.id || '',
                                bufToB64u(cred.rawId),
                                cred.authenticatorAttachment || '',
                                bufToB64u(r.clientDataJSON),
                                bufToB64u(r.attestationObject),
                                transports,
                                authData,
                                pubKey,
                                alg
                            ].join('\u001F');
                            onOk(out);
                        }, function(err) {
                            onErr(String((err && err.name) || 'NotAllowedError'), String((err && err.message) || err || 'WebAuthn create failed'));
                        });
                    } catch (e) {
                        onErr(String((e && e.name) || 'TypeError'), String((e && e.message) || e));
                    }
                },
                get: function(reqJson, onOk, onErr) {
                    try {
                        var raw = JSON.parse(reqJson);
                        var pk = { challenge: b64uToBuf(raw.challenge) };
                        if (raw.timeout != null) pk.timeout = raw.timeout;
                        if (raw.rpId != null) pk.rpId = raw.rpId;
                        if (raw.userVerification != null) pk.userVerification = raw.userVerification;
                        if (raw.allowCredentials) {
                            pk.allowCredentials = raw.allowCredentials.map(function(d) {
                                return { type: d.type, id: b64uToBuf(d.id), transports: d.transports };
                            });
                        }
                        var credOpts = { publicKey: pk };
                        if (raw.mediation) credOpts.mediation = raw.mediation;
                        navigator.credentials.get(credOpts).then(function(cred) {
                            var r = cred.response;
                            var out = [
                                cred.id || '',
                                bufToB64u(cred.rawId),
                                cred.authenticatorAttachment || '',
                                bufToB64u(r.clientDataJSON),
                                bufToB64u(r.authenticatorData),
                                bufToB64u(r.signature),
                                r.userHandle ? bufToB64u(r.userHandle) : ''
                            ].join('\u001F');
                            onOk(out);
                        }, function(err) {
                            onErr(String((err && err.name) || 'NotAllowedError'), String((err && err.message) || err || 'WebAuthn get failed'));
                        });
                    } catch (e) {
                        onErr(String((e && e.name) || 'TypeError'), String((e && e.message) || e));
                    }
                }
            };
        })()"""
    )
}
