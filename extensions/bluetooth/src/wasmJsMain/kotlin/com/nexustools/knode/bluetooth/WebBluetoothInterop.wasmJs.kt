@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.bluetooth

@JsFun("() => typeof navigator !== 'undefined' && navigator !== null && typeof navigator.bluetooth !== 'undefined' && navigator.bluetooth !== null")
private external fun wasmBtIsSupported(): Boolean

@JsFun("""(onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.bluetooth) { onResult(false); return; }
    if (typeof navigator.bluetooth.getAvailability !== 'function') { onResult(true); return; }
    navigator.bluetooth.getAvailability().then(
        (v) => onResult(Boolean(v)),
        (e) => onError(String((e && e.name) || 'NotSupportedError'), String((e && e.message) || e || 'getAvailability failed'))
    );
}""")
private external fun wasmBtGetAvailability(onResult: (Boolean) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(onResult, onError) => {
    globalThis.__knodeBtDevs = globalThis.__knodeBtDevs || {};
    const encode = (d) => String(d.id || '') + '\u001F' + String(d.name || '') + '\u001F' + (d.gatt && d.gatt.connected ? '1' : '0');
    const reg = (d) => {
        if (!d || !d.id) return;
        if (!globalThis.__knodeBtDevs[d.id]) {
            globalThis.__knodeBtDevs[d.id] = d;
            if (typeof d.addEventListener === 'function') {
                d.addEventListener('gattserverdisconnected', () => {
                    if (globalThis.__knodeBtOnDisconnect) globalThis.__knodeBtOnDisconnect(String(d.id));
                });
            }
        }
    };
    if (typeof navigator === 'undefined' || !navigator || !navigator.bluetooth) { onResult(''); return; }
    if (typeof navigator.bluetooth.getDevices !== 'function') {
        const list = Object.values(globalThis.__knodeBtDevs).map(encode);
        onResult(list.join('\u001E'));
        return;
    }
    navigator.bluetooth.getDevices().then(
        (devs) => {
            const out = [];
            for (let i = 0; i < devs.length; i++) { reg(devs[i]); out.push(encode(devs[i])); }
            onResult(out.join('\u001E'));
        },
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'getDevices failed'))
    );
}""")
private external fun wasmBtGetDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(optionsJson, onResult, onError) => {
    if (typeof navigator === 'undefined' || !navigator || !navigator.bluetooth) {
        onError('NotSupportedError', 'Web Bluetooth is unavailable.'); return;
    }
    globalThis.__knodeBtDevs = globalThis.__knodeBtDevs || {};
    const opts = JSON.parse(optionsJson);
    navigator.bluetooth.requestDevice(opts).then(
        (d) => {
            if (!globalThis.__knodeBtDevs[d.id]) {
                globalThis.__knodeBtDevs[d.id] = d;
                if (typeof d.addEventListener === 'function') {
                    d.addEventListener('gattserverdisconnected', () => {
                        if (globalThis.__knodeBtOnDisconnect) globalThis.__knodeBtOnDisconnect(String(d.id));
                    });
                }
            }
            onResult(String(d.id || '') + '\u001F' + String(d.name || '') + '\u001F' + (d.gatt && d.gatt.connected ? '1' : '0'));
        },
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'requestDevice failed'))
    );
}""")
private external fun wasmBtRequestDevice(optionsJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, onResult, onError) => {
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    d.gatt.connect().then(
        () => onResult(String(d.id || '') + '\u001F' + String(d.name || '') + '\u001F' + (d.gatt && d.gatt.connected ? '1' : '0')),
        (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'connect failed'))
    );
}""")
private external fun wasmBtConnect(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId) => {
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (d && d.gatt && typeof d.gatt.disconnect === 'function') d.gatt.disconnect();
}""")
private external fun wasmBtDisconnect(deviceId: String)

@JsFun("""(deviceId, serviceUuid, onResult, onError) => {
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    const p = serviceUuid ? d.gatt.getPrimaryServices(serviceUuid) : d.gatt.getPrimaryServices();
    p.then(
        (svcs) => {
            const out = [];
            for (let i = 0; i < svcs.length; i++) {
                const s = svcs[i];
                out.push(String(s.uuid || '') + '\u001F' + (s.isPrimary !== false ? '1' : '0'));
            }
            onResult(out.join('\u001E'));
        },
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'getPrimaryServices failed'))
    );
}""")
private external fun wasmBtGetPrimaryServices(deviceId: String, serviceUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, onResult, onError) => {
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => {
            const p = charUuid ? svc.getCharacteristics(charUuid) : svc.getCharacteristics();
            p.then(
                (chars) => {
                    const out = [];
                    for (let i = 0; i < chars.length; i++) {
                        const ch = chars[i];
                        const pr = ch.properties || {};
                        let m = 0;
                        if (pr.broadcast) m |= 1;
                        if (pr.read) m |= 2;
                        if (pr.writeWithoutResponse) m |= 4;
                        if (pr.write) m |= 8;
                        if (pr.notify) m |= 16;
                        if (pr.indicate) m |= 32;
                        if (pr.authenticatedSignedWrites) m |= 64;
                        if (pr.reliableWrite) m |= 128;
                        if (pr.writableAuxiliaries) m |= 256;
                        out.push(String(ch.uuid || '') + '\u001F' + String(m));
                    }
                    onResult(out.join('\u001E'));
                },
                (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'getCharacteristics failed'))
            );
        },
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'getPrimaryService failed'))
    );
}""")
private external fun wasmBtGetCharacteristics(deviceId: String, serviceUuid: String, charUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, onResult, onError) => {
    const dvToHex = (dv) => {
        if (!dv || !dv.buffer) return '';
        const u8 = new Uint8Array(dv.buffer, dv.byteOffset || 0, dv.byteLength || 0);
        let s = '';
        for (let i = 0; i < u8.length; i++) s += u8[i].toString(16).padStart(2, '0');
        return s;
    };
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => ch.readValue().then(
            (dv) => onResult(dvToHex(dv)),
            (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'readValue failed'))
        )),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'readCharacteristic failed'))
    );
}""")
private external fun wasmBtReadCharacteristic(deviceId: String, serviceUuid: String, charUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, hexBytes, withResponse, onResult, onError) => {
    const hexToU8 = (h) => {
        const len = Math.floor(h.length / 2);
        const u8 = new Uint8Array(len);
        for (let i = 0; i < len; i++) u8[i] = parseInt(h.substr(i * 2, 2), 16) || 0;
        return u8;
    };
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    const buf = hexToU8(hexBytes);
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => {
            const p = (withResponse && typeof ch.writeValueWithResponse === 'function')
                ? ch.writeValueWithResponse(buf)
                : (!withResponse && typeof ch.writeValueWithoutResponse === 'function')
                    ? ch.writeValueWithoutResponse(buf)
                    : ch.writeValue(buf);
            p.then(
                () => onResult(),
                (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'writeValue failed'))
            );
        }),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'writeCharacteristic failed'))
    );
}""")
private external fun wasmBtWriteCharacteristic(deviceId: String, serviceUuid: String, charUuid: String, hexBytes: String, withResponse: Boolean, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, descUuid, onResult, onError) => {
    const dvToHex = (dv) => {
        if (!dv || !dv.buffer) return '';
        const u8 = new Uint8Array(dv.buffer, dv.byteOffset || 0, dv.byteLength || 0);
        let s = '';
        for (let i = 0; i < u8.length; i++) s += u8[i].toString(16).padStart(2, '0');
        return s;
    };
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => ch.getDescriptor(descUuid).then((desc) => desc.readValue().then(
            (dv) => onResult(dvToHex(dv)),
            (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'readDescriptor failed'))
        ))),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'readDescriptor failed'))
    );
}""")
private external fun wasmBtReadDescriptor(deviceId: String, serviceUuid: String, charUuid: String, descUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, descUuid, hexBytes, onResult, onError) => {
    const hexToU8 = (h) => {
        const len = Math.floor(h.length / 2);
        const u8 = new Uint8Array(len);
        for (let i = 0; i < len; i++) u8[i] = parseInt(h.substr(i * 2, 2), 16) || 0;
        return u8;
    };
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    const buf = hexToU8(hexBytes);
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => ch.getDescriptor(descUuid).then((desc) => desc.writeValue(buf).then(
            () => onResult(),
            (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'writeDescriptor failed'))
        ))),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'writeDescriptor failed'))
    );
}""")
private external fun wasmBtWriteDescriptor(deviceId: String, serviceUuid: String, charUuid: String, descUuid: String, hexBytes: String, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("""(deviceId, serviceUuid, charUuid, onValueChanged, onResult, onError) => {
    const dvToHex = (dv) => {
        if (!dv || !dv.buffer) return '';
        const u8 = new Uint8Array(dv.buffer, dv.byteOffset || 0, dv.byteLength || 0);
        let s = '';
        for (let i = 0; i < u8.length; i++) s += u8[i].toString(16).padStart(2, '0');
        return s;
    };
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onError('NotFoundError', 'Bluetooth device not found'); return; }
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => {
            ch.oncharacteristicvaluechanged = (ev) => {
                const target = (ev && ev.target) ? ev.target : ch;
                onValueChanged(deviceId, serviceUuid, charUuid, dvToHex(target ? target.value : null));
            };
            ch.startNotifications().then(
                () => onResult(),
                (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'startNotifications failed'))
            );
        }),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'startNotifications failed'))
    );
}""")
private external fun wasmBtStartNotifications(
    deviceId: String,
    serviceUuid: String,
    charUuid: String,
    onValueChanged: (String, String, String, String) -> Unit,
    onResult: () -> Unit,
    onError: (String, String) -> Unit
)

@JsFun("""(deviceId, serviceUuid, charUuid, onResult, onError) => {
    const d = globalThis.__knodeBtDevs && globalThis.__knodeBtDevs[deviceId];
    if (!d || !d.gatt) { onResult(); return; }
    d.gatt.getPrimaryService(serviceUuid).then(
        (svc) => svc.getCharacteristic(charUuid).then((ch) => ch.stopNotifications().then(
            () => onResult(),
            (e) => onError(String((e && e.name) || 'NetworkError'), String((e && e.message) || e || 'stopNotifications failed'))
        )),
        (e) => onError(String((e && e.name) || 'NotFoundError'), String((e && e.message) || e || 'stopNotifications failed'))
    );
}""")
private external fun wasmBtStopNotifications(deviceId: String, serviceUuid: String, charUuid: String, onResult: () -> Unit, onError: (String, String) -> Unit)

@JsFun("(cb) => { globalThis.__knodeBtOnDisconnect = cb; }")
private external fun wasmBtSetDisconnectListener(cb: (String) -> Unit)

@JsFun("() => { globalThis.__knodeBtOnDisconnect = null; }")
private external fun wasmBtClearDisconnectListener()

internal actual object WebBluetoothInterop {
    actual fun isSupported(): Boolean = wasmBtIsSupported()

    actual fun getAvailability(onResult: (Boolean) -> Unit, onError: (String, String) -> Unit) =
        wasmBtGetAvailability(onResult, onError)

    actual fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtGetDevices(onResult, onError)

    actual fun requestDevice(optionsJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtRequestDevice(optionsJson, onResult, onError)

    actual fun connect(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtConnect(deviceId, onResult, onError)

    actual fun disconnect(deviceId: String) = wasmBtDisconnect(deviceId)

    actual fun getPrimaryServices(deviceId: String, serviceUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtGetPrimaryServices(deviceId, serviceUuid, onResult, onError)

    actual fun getCharacteristics(deviceId: String, serviceUuid: String, characteristicUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtGetCharacteristics(deviceId, serviceUuid, characteristicUuid, onResult, onError)

    actual fun readCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtReadCharacteristic(deviceId, serviceUuid, characteristicUuid, onResult, onError)

    actual fun writeCharacteristic(deviceId: String, serviceUuid: String, characteristicUuid: String, hexBytes: String, withResponse: Boolean, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmBtWriteCharacteristic(deviceId, serviceUuid, characteristicUuid, hexBytes, withResponse, onResult, onError)

    actual fun readDescriptor(deviceId: String, serviceUuid: String, characteristicUuid: String, descriptorUuid: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) =
        wasmBtReadDescriptor(deviceId, serviceUuid, characteristicUuid, descriptorUuid, onResult, onError)

    actual fun writeDescriptor(deviceId: String, serviceUuid: String, characteristicUuid: String, descriptorUuid: String, hexBytes: String, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmBtWriteDescriptor(deviceId, serviceUuid, characteristicUuid, descriptorUuid, hexBytes, onResult, onError)

    actual fun startNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String, onValueChanged: (deviceId: String, serviceUuid: String, charUuid: String, hexBytes: String) -> Unit, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmBtStartNotifications(deviceId, serviceUuid, characteristicUuid, onValueChanged, onResult, onError)

    actual fun stopNotifications(deviceId: String, serviceUuid: String, characteristicUuid: String, onResult: () -> Unit, onError: (String, String) -> Unit) =
        wasmBtStopNotifications(deviceId, serviceUuid, characteristicUuid, onResult, onError)

    actual fun setDisconnectionListener(onDisconnected: ((String) -> Unit)?) {
        if (onDisconnected != null) {
            wasmBtSetDisconnectListener(onDisconnected)
        } else {
            wasmBtClearDisconnectListener()
        }
    }
}
