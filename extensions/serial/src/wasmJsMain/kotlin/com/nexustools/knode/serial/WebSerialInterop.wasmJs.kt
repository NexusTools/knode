@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.serial

@JsFun("() => typeof navigator !== 'undefined' && navigator !== null && typeof navigator.serial !== 'undefined' && navigator.serial !== null")
private external fun wasmSerialIsSupported(): Boolean

@JsFun("""(onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.serial) {
        onError('NotSupportedError', 'Web Serial is unavailable.'); return;
    }
    globalThis.__knodeSerialPorts = globalThis.__knodeSerialPorts || [];
    const getOrAdd = (p) => {
        let idx = globalThis.__knodeSerialPorts.indexOf(p);
        if (idx < 0) { idx = globalThis.__knodeSerialPorts.length; globalThis.__knodeSerialPorts.push(p); }
        return 'webserial-' + idx;
    };
    navigator.serial.getPorts().then(
        (list) => {
            const out = [];
            for (let i = 0; i < list.length; i++) {
                const p = list[i];
                const id = getOrAdd(p);
                const info = (typeof p.getInfo === 'function') ? (p.getInfo() || {}) : {};
                out.push(id + '\u001F' + (info.usbVendorId != null ? String(info.usbVendorId) : '') + '\u001F' + (info.usbProductId != null ? String(info.usbProductId) : ''));
            }
            onResult(out.join('\u001E'));
        },
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'getPorts failed'))
    );
}""")
private external fun wasmSerialListPorts(onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(portId, baudRate, dataBits, parity, stopBits, onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.serial) {
        onError('NotSupportedError', 'Web Serial is unavailable.'); return;
    }
    globalThis.__knodeSerialPorts = globalThis.__knodeSerialPorts || [];
    const findById = (id) => {
        if (!id.startsWith('webserial-')) return null;
        const idx = parseInt(id.substring(10), 10);
        return (idx >= 0 && idx < globalThis.__knodeSerialPorts.length) ? globalThis.__knodeSerialPorts[idx] : null;
    };
    const opts = { baudRate, dataBits, parity, stopBits };
    const p = findById(portId);
    if (p) {
        p.open(opts).then(() => onResult(portId), (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'open failed')));
        return;
    }
    if (portId === 'request') {
        navigator.serial.requestPort().then((np) => {
            let idx = globalThis.__knodeSerialPorts.indexOf(np);
            if (idx < 0) { idx = globalThis.__knodeSerialPorts.length; globalThis.__knodeSerialPorts.push(np); }
            const nid = 'webserial-' + idx;
            np.open(opts).then(() => onResult(nid), (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'open failed')));
        }, (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'requestPort failed')));
        return;
    }
    onError('NotFoundError', 'Web Serial port not found: ' + portId);
}""")
private external fun wasmSerialOpenPort(
    portId: String,
    baudRate: Int,
    dataBits: Int,
    parity: String,
    stopBits: Int,
    onResult: (String) -> Unit,
    onError: (String, String) -> Unit
)

@JsFun("""(portId, maxBytes, onResultHex, onError) => {
    const idx = portId.startsWith('webserial-') ? parseInt(portId.substring(10), 10) : -1;
    const p = (globalThis.__knodeSerialPorts && idx >= 0) ? globalThis.__knodeSerialPorts[idx] : null;
    if (!p || !p.readable) { onError('InvalidStateError', 'Port is not readable.'); return; }
    const reader = p.readable.getReader();
    reader.read().then((res) => {
        reader.releaseLock();
        if (!res || res.done || !res.value) { onResultHex(''); return; }
        const u8 = res.value;
        const n = Math.min(u8.length || 0, maxBytes);
        let hex = '';
        for (let i = 0; i < n; i++) hex += u8[i].toString(16).padStart(2, '0');
        onResultHex(hex);
    }, (e) => {
        reader.releaseLock();
        onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'read failed'));
    });
}""")
private external fun wasmSerialReadPort(portId: String, maxBytes: Int, onResultHex: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(portId, hexBytes, onResultCount, onError) => {
    const idx = portId.startsWith('webserial-') ? parseInt(portId.substring(10), 10) : -1;
    const p = (globalThis.__knodeSerialPorts && idx >= 0) ? globalThis.__knodeSerialPorts[idx] : null;
    if (!p || !p.writable) { onError('InvalidStateError', 'Port is not writable.'); return; }
    const len = Math.floor(hexBytes.length / 2);
    const u8 = new Uint8Array(len);
    for (let i = 0; i < len; i++) u8[i] = parseInt(hexBytes.substr(i * 2, 2), 16) || 0;
    const writer = p.writable.getWriter();
    writer.write(u8).then(() => {
        writer.releaseLock();
        onResultCount(len);
    }, (e) => {
        writer.releaseLock();
        onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'write failed'));
    });
}""")
private external fun wasmSerialWritePort(portId: String, hexBytes: String, onResultCount: (Int) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(portId, hasDtr, dtr, hasRts, rts, onResult, onError) => {
    const idx = portId.startsWith('webserial-') ? parseInt(portId.substring(10), 10) : -1;
    const p = (globalThis.__knodeSerialPorts && idx >= 0) ? globalThis.__knodeSerialPorts[idx] : null;
    if (!p || typeof p.setSignals !== 'function') { onError('InvalidStateError', 'Port is not open.'); return; }
    const sig = {};
    if (hasDtr) sig.dataTerminalReady = dtr;
    if (hasRts) sig.requestToSend = rts;
    p.setSignals(sig).then(() => onResult(), (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'setSignals failed')));
}""")
private external fun wasmSerialSetSignals(
    portId: String,
    hasDtr: Boolean,
    dtr: Boolean,
    hasRts: Boolean,
    rts: Boolean,
    onResult: () -> Unit,
    onError: (String, String) -> Unit
)

@JsFun("""(portId, onResult, onError) => {
    const idx = portId.startsWith('webserial-') ? parseInt(portId.substring(10), 10) : -1;
    const p = (globalThis.__knodeSerialPorts && idx >= 0) ? globalThis.__knodeSerialPorts[idx] : null;
    if (!p) { onResult(); return; }
    p.close().then(() => onResult(), (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'close failed')));
}""")
private external fun wasmSerialClosePort(portId: String, onResult: () -> Unit, onError: (String, String) -> Unit)

internal actual object WebSerialInterop {
    actual fun isSupported(): Boolean = wasmSerialIsSupported()

    actual fun listPorts(onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmSerialListPorts(onResult, onError)

    actual fun openPort(
        portId: String,
        baudRate: Int,
        dataBits: Int,
        parity: String,
        stopBits: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) = wasmSerialOpenPort(portId, baudRate, dataBits, parity, stopBits, onResult, onError)

    actual fun readPort(
        portId: String,
        maxBytes: Int,
        onResultHex: (String) -> Unit,
        onError: (String, String) -> Unit
    ) = wasmSerialReadPort(portId, maxBytes, onResultHex, onError)

    actual fun writePort(
        portId: String,
        hexBytes: String,
        onResultCount: (Int) -> Unit,
        onError: (String, String) -> Unit
    ) = wasmSerialWritePort(portId, hexBytes, onResultCount, onError)

    actual fun setSignals(
        portId: String,
        dtr: Boolean?,
        rts: Boolean?,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) = wasmSerialSetSignals(portId, dtr != null, dtr ?: false, rts != null, rts ?: false, onResult, onError)

    actual fun closePort(portId: String, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmSerialClosePort(portId, onResult, onError)
}
