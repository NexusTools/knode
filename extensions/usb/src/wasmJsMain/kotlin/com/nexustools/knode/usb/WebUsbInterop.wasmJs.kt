@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.usb

@JsFun("() => typeof navigator !== 'undefined' && navigator !== null && typeof navigator.usb !== 'undefined' && navigator.usb !== null")
private external fun wasmUsbIsSupported(): Boolean

@JsFun("""() => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    if (!g) return;
    g.__knodeUsbState = g.__knodeUsbState || { map: {}, refs: [], seq: 1, hooked: false };
    const st = g.__knodeUsbState;
    const reg = (d) => {
        for (let i = 0; i < st.refs.length; i++) {
            if (st.refs[i].d === d) return st.refs[i].id;
        }
        const id = 'webusb:' + (d.vendorId || 0) + ':' + (d.productId || 0) + ':' + (d.serialNumber || st.seq++);
        st.map[id] = d;
        st.refs.push({ d, id });
        return id;
    };
    const enc = (id, d) => [
        id,
        d.vendorId || 0,
        d.productId || 0,
        d.deviceClass || 0,
        d.deviceSubclass || 0,
        d.deviceProtocol || 0,
        d.manufacturerName || '',
        d.productName || '',
        d.serialNumber || '',
        d.opened ? '1' : '0'
    ].join('\u001F');
    st.reg = reg;
    st.enc = enc;
    if (!st.hooked && typeof navigator !== 'undefined' && navigator && navigator.usb && typeof navigator.usb.addEventListener === 'function') {
        st.hooked = true;
        navigator.usb.addEventListener('connect', (ev) => {
            if (!ev || !ev.device) return;
            const id = reg(ev.device);
            if (st.onConnect) st.onConnect(enc(id, ev.device));
        });
        navigator.usb.addEventListener('disconnect', (ev) => {
            if (!ev || !ev.device) return;
            const id = reg(ev.device);
            if (st.onDisconnect) st.onDisconnect(enc(id, ev.device));
        });
    }
}""")
private external fun wasmUsbEnsureInit()

@JsFun("""(onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.usb) { onResult(''); return; }
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    if (!st) { onResult(''); return; }
    navigator.usb.getDevices().then(
        (devs) => {
            const out = [];
            for (let i = 0; i < devs.length; i++) {
                const id = st.reg(devs[i]);
                out.push(st.enc(id, devs[i]));
            }
            onResult(out.join('\u001E'));
        },
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'getDevices failed'))
    );
}""")
private external fun wasmUsbGetDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(filtersJson, onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.usb) {
        onError('NotSupportedError', 'WebUSB is unavailable.'); return;
    }
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    if (!st) {
        onError('InvalidStateError', 'USB state is not initialized.'); return;
    }
    navigator.usb.requestDevice({ filters: JSON.parse(filtersJson) }).then(
        (d) => {
            const id = st.reg(d);
            onResult(st.enc(id, d));
        },
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'requestDevice failed'))
    );
}""")
private external fun wasmUsbRequestDevice(filtersJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.open().then(
        () => onResult(st.enc(deviceId, d)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'open failed'))
    );
}""")
private external fun wasmUsbOpen(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onResult(); return; }
    d.close().then(
        () => onResult(),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'close failed'))
    );
}""")
private external fun wasmUsbClose(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, cfgVal, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.selectConfiguration(cfgVal).then(
        () => onResult(st.enc(deviceId, d)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'selectConfiguration failed'))
    );
}""")
private external fun wasmUsbSelectConfig(deviceId: String, cfgVal: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, ifaceNum, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.claimInterface(ifaceNum).then(
        () => onResult(st.enc(deviceId, d)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'claimInterface failed'))
    );
}""")
private external fun wasmUsbClaimInterface(deviceId: String, ifaceNum: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, ifaceNum, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.releaseInterface(ifaceNum).then(
        () => onResult(st.enc(deviceId, d)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'releaseInterface failed'))
    );
}""")
private external fun wasmUsbReleaseInterface(deviceId: String, ifaceNum: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, ifaceNum, altSet, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.selectAlternateInterface(ifaceNum, altSet).then(
        () => onResult(st.enc(deviceId, d)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'selectAlternateInterface failed'))
    );
}""")
private external fun wasmUsbSelectAlt(deviceId: String, ifaceNum: Int, altSet: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, requestType, recipient, request, value, index, length, onResult, onError) => {
    const dvToHex = (dv) => {
        if (!dv || !dv.buffer) return '';
        const u8 = new Uint8Array(dv.buffer, dv.byteOffset || 0, dv.byteLength || 0);
        let s = '';
        for (let i = 0; i < u8.length; i++) s += u8[i].toString(16).padStart(2, '0');
        return s;
    };
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.controlTransferIn({ requestType, recipient, request, value, index }, length).then(
        (res) => onResult(String((res && res.status) || 'ok'), dvToHex(res ? res.data : null)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'controlTransferIn failed'))
    );
}""")
private external fun wasmUsbControlTransferIn(
    deviceId: String, requestType: String, recipient: String, request: Int, value: Int, index: Int, length: Int,
    onResult: (String, String) -> Unit, onError: (String, String) -> Unit
)

@JsFun("""(deviceId, requestType, recipient, request, value, index, hexData, onResult, onError) => {
    const hexToU8 = (h) => {
        const len = Math.floor(h.length / 2);
        const u8 = new Uint8Array(len);
        for (let i = 0; i < len; i++) u8[i] = parseInt(h.substr(i * 2, 2), 16) || 0;
        return u8;
    };
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    const setup = { requestType, recipient, request, value, index };
    const p = hexData ? d.controlTransferOut(setup, hexToU8(hexData)) : d.controlTransferOut(setup);
    p.then(
        (res) => onResult(String((res && res.status) || 'ok'), (res && typeof res.bytesWritten === 'number') ? res.bytesWritten : 0),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'controlTransferOut failed'))
    );
}""")
private external fun wasmUsbControlTransferOut(
    deviceId: String, requestType: String, recipient: String, request: Int, value: Int, index: Int, hexData: String,
    onResult: (String, Int) -> Unit, onError: (String, String) -> Unit
)

@JsFun("""(deviceId, ep, length, onResult, onError) => {
    const dvToHex = (dv) => {
        if (!dv || !dv.buffer) return '';
        const u8 = new Uint8Array(dv.buffer, dv.byteOffset || 0, dv.byteLength || 0);
        let s = '';
        for (let i = 0; i < u8.length; i++) s += u8[i].toString(16).padStart(2, '0');
        return s;
    };
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.transferIn(ep, length).then(
        (res) => onResult(String((res && res.status) || 'ok'), dvToHex(res ? res.data : null)),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'transferIn failed'))
    );
}""")
private external fun wasmUsbTransferIn(deviceId: String, ep: Int, length: Int, onResult: (String, String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, ep, hexData, onResult, onError) => {
    const hexToU8 = (h) => {
        const len = Math.floor(h.length / 2);
        const u8 = new Uint8Array(len);
        for (let i = 0; i < len; i++) u8[i] = parseInt(h.substr(i * 2, 2), 16) || 0;
        return u8;
    };
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.transferOut(ep, hexToU8(hexData)).then(
        (res) => onResult(String((res && res.status) || 'ok'), (res && typeof res.bytesWritten === 'number') ? res.bytesWritten : 0),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'transferOut failed'))
    );
}""")
private external fun wasmUsbTransferOut(deviceId: String, ep: Int, hexData: String, onResult: (String, Int) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, direction, ep, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.clearHalt(direction, ep).then(
        () => onResult(),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'clearHalt failed'))
    );
}""")
private external fun wasmUsbClearHalt(deviceId: String, direction: String, ep: Int, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, onResult, onError) => {
    const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null));
    const st = g && g.__knodeUsbState;
    const d = st && st.map[deviceId];
    if (!d) { onError('NotFoundError', 'USB device not found'); return; }
    d.reset().then(
        () => onResult(),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'reset failed'))
    );
}""")
private external fun wasmUsbReset(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("(cb) => { const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null)); if (g && g.__knodeUsbState) g.__knodeUsbState.onConnect = cb; }")
private external fun wasmUsbSetOnConnect(cb: (String) -> Unit)

@JsFun("() => { const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null)); if (g && g.__knodeUsbState) g.__knodeUsbState.onConnect = null; }")
private external fun wasmUsbClearOnConnect()

@JsFun("(cb) => { const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null)); if (g && g.__knodeUsbState) g.__knodeUsbState.onDisconnect = cb; }")
private external fun wasmUsbSetOnDisconnect(cb: (String) -> Unit)

@JsFun("() => { const g = typeof globalThis !== 'undefined' ? globalThis : (typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null)); if (g && g.__knodeUsbState) g.__knodeUsbState.onDisconnect = null; }")
private external fun wasmUsbClearOnDisconnect()

internal actual object WebUsbInterop {
    actual fun isSupported(): Boolean = wasmUsbIsSupported()

    actual fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        wasmUsbEnsureInit()
        wasmUsbGetDevices(onResult, onError)
    }

    actual fun requestDevice(filtersJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        wasmUsbEnsureInit()
        wasmUsbRequestDevice(filtersJson, onResult, onError)
    }

    actual fun open(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbOpen(deviceId, onResult, onError)

    actual fun close(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmUsbClose(deviceId, onResult, onError)

    actual fun selectConfiguration(deviceId: String, configurationValue: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbSelectConfig(deviceId, configurationValue, onResult, onError)

    actual fun claimInterface(deviceId: String, interfaceNumber: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbClaimInterface(deviceId, interfaceNumber, onResult, onError)

    actual fun releaseInterface(deviceId: String, interfaceNumber: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbReleaseInterface(deviceId, interfaceNumber, onResult, onError)

    actual fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbSelectAlt(deviceId, interfaceNumber, alternateSetting, onResult, onError)

    actual fun controlTransferIn(deviceId: String, requestType: String, recipient: String, request: Int, value: Int, index: Int, length: Int, onResult: (status: String, hexData: String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbControlTransferIn(deviceId, requestType, recipient, request, value, index, length, onResult, onError)

    actual fun controlTransferOut(deviceId: String, requestType: String, recipient: String, request: Int, value: Int, index: Int, hexData: String, onResult: (status: String, bytesWritten: Int) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbControlTransferOut(deviceId, requestType, recipient, request, value, index, hexData, onResult, onError)

    actual fun transferIn(deviceId: String, endpointNumber: Int, length: Int, onResult: (status: String, hexData: String) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbTransferIn(deviceId, endpointNumber, length, onResult, onError)

    actual fun transferOut(deviceId: String, endpointNumber: Int, hexData: String, onResult: (status: String, bytesWritten: Int) -> Unit, onError: (String, String) -> Unit) =
        wasmUsbTransferOut(deviceId, endpointNumber, hexData, onResult, onError)

    actual fun clearHalt(deviceId: String, direction: String, endpointNumber: Int, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmUsbClearHalt(deviceId, direction, endpointNumber, onResult, onError)

    actual fun reset(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmUsbReset(deviceId, onResult, onError)

    actual fun setConnectionListeners(onConnect: ((String) -> Unit)?, onDisconnect: ((String) -> Unit)?) {
        wasmUsbEnsureInit()
        if (onConnect != null) wasmUsbSetOnConnect(onConnect) else wasmUsbClearOnConnect()
        if (onDisconnect != null) wasmUsbSetOnDisconnect(onDisconnect) else wasmUsbClearOnDisconnect()
    }
}
