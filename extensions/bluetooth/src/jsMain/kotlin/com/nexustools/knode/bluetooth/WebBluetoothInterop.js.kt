package com.nexustools.knode.bluetooth

internal actual object WebBluetoothInterop {
    private val devicesById = mutableMapOf<String, dynamic>()
    private var disconnectionHandler: ((String) -> Unit)? = null

    actual fun isSupported(): Boolean =
        js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.bluetooth !== 'undefined' && navigator.bluetooth !== null") as Boolean

    actual fun getAvailability(onResult: (Boolean) -> Unit, onError: (String, String) -> Unit) {
        if (!isSupported()) {
            onResult(false)
            return
        }
        val bt: dynamic = js("navigator.bluetooth")
        if (jsTypeOf(bt.getAvailability) != "function") {
            onResult(true)
            return
        }
        bt.getAvailability().then(
            { avail: dynamic -> onResult(avail == true); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        if (!isSupported()) {
            onResult("")
            return
        }
        val bt: dynamic = js("navigator.bluetooth")
        if (jsTypeOf(bt.getDevices) != "function") {
            val entries = devicesById.values.map { encodeDevice(it) }
            onResult(entries.joinToString("\u001E"))
            return
        }
        bt.getDevices().then(
            { list: dynamic ->
                val len = (list?.length as? Number)?.toInt() ?: 0
                val parts = ArrayList<String>(len)
                for (i in 0 until len) {
                    val dev: dynamic = list[i] ?: continue
                    registerDevice(dev)
                    parts.add(encodeDevice(dev))
                }
                onResult(parts.joinToString("\u001E"))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun requestDevice(
        optionsJson: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        if (!isSupported()) {
            onError(BluetoothException.NOT_SUPPORTED_ERROR, "Web Bluetooth is unavailable.")
            return
        }
        val opts: dynamic = js("JSON.parse(optionsJson)")
        val bt: dynamic = js("navigator.bluetooth")
        bt.requestDevice(opts).then(
            { dev: dynamic ->
                registerDevice(dev)
                onResult(encodeDevice(dev))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun connect(
        deviceId: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        dev.gatt.connect().then(
            { _: dynamic -> onResult(encodeDevice(dev)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun disconnect(deviceId: String) {
        val dev = devicesById[deviceId] ?: return
        if (dev.gatt != null && jsTypeOf(dev.gatt.disconnect) == "function") {
            dev.gatt.disconnect()
        }
    }

    actual fun getPrimaryServices(
        deviceId: String,
        serviceUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        val promise: dynamic = if (serviceUuid.isEmpty()) {
            dev.gatt.getPrimaryServices()
        } else {
            dev.gatt.getPrimaryServices(serviceUuid)
        }
        promise.then(
            { list: dynamic ->
                val len = (list?.length as? Number)?.toInt() ?: 0
                val out = ArrayList<String>(len)
                for (i in 0 until len) {
                    val s: dynamic = list[i] ?: continue
                    val u = (s.uuid as? String) ?: ""
                    val prim = if (s.isPrimary != false) "1" else "0"
                    out.add("$u\u001F$prim")
                }
                onResult(out.joinToString("\u001E"))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun getCharacteristics(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                val p: dynamic = if (characteristicUuid.isEmpty()) svc.getCharacteristics() else svc.getCharacteristics(characteristicUuid)
                p.then(
                    { list: dynamic ->
                        val len = (list?.length as? Number)?.toInt() ?: 0
                        val out = ArrayList<String>(len)
                        for (i in 0 until len) {
                            val ch: dynamic = list[i] ?: continue
                            val u = (ch.uuid as? String) ?: ""
                            val pr = ch.properties
                            var mask = 0
                            if (pr != null) {
                                if (pr.broadcast == true) mask = mask or 1
                                if (pr.read == true) mask = mask or 2
                                if (pr.writeWithoutResponse == true) mask = mask or 4
                                if (pr.write == true) mask = mask or 8
                                if (pr.notify == true) mask = mask or 16
                                if (pr.indicate == true) mask = mask or 32
                                if (pr.authenticatedSignedWrites == true) mask = mask or 64
                                if (pr.reliableWrite == true) mask = mask or 128
                                if (pr.writableAuxiliaries == true) mask = mask or 256
                            }
                            out.add("$u\u001F$mask")
                        }
                        onResult(out.joinToString("\u001E"))
                        null
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun readCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        ch.readValue().then(
                            { dv: dynamic -> onResult(dataViewToHex(dv)); null },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun writeCharacteristic(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        hexBytes: String,
        withResponse: Boolean,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        val buf = hexToUint8Array(hexBytes)
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        val p: dynamic = if (withResponse && jsTypeOf(ch.writeValueWithResponse) == "function") {
                            ch.writeValueWithResponse(buf)
                        } else if (!withResponse && jsTypeOf(ch.writeValueWithoutResponse) == "function") {
                            ch.writeValueWithoutResponse(buf)
                        } else {
                            ch.writeValue(buf)
                        }
                        p.then(
                            { _: dynamic -> onResult(); null },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun readDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        ch.getDescriptor(descriptorUuid).then(
                            { desc: dynamic ->
                                desc.readValue().then(
                                    { dv: dynamic -> onResult(dataViewToHex(dv)); null },
                                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                                )
                            },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun writeDescriptor(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        descriptorUuid: String,
        hexBytes: String,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        val buf = hexToUint8Array(hexBytes)
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        ch.getDescriptor(descriptorUuid).then(
                            { desc: dynamic ->
                                desc.writeValue(buf).then(
                                    { _: dynamic -> onResult(); null },
                                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                                )
                            },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun startNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onValueChanged: (deviceId: String, serviceUuid: String, charUuid: String, hexBytes: String) -> Unit,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onError(BluetoothException.NOT_FOUND_ERROR, "Bluetooth device '$deviceId' not found.")
            return
        }
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        ch.oncharacteristicvaluechanged = { ev: dynamic ->
                            val target: dynamic = ev?.target ?: ch
                            onValueChanged(deviceId, serviceUuid, characteristicUuid, dataViewToHex(target?.value))
                            null
                        }
                        ch.startNotifications().then(
                            { _: dynamic -> onResult(); null },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun stopNotifications(
        deviceId: String,
        serviceUuid: String,
        characteristicUuid: String,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) {
        val dev = devicesById[deviceId]
        if (dev == null || dev.gatt == null) {
            onResult()
            return
        }
        dev.gatt.getPrimaryService(serviceUuid).then(
            { svc: dynamic ->
                svc.getCharacteristic(characteristicUuid).then(
                    { ch: dynamic ->
                        ch.stopNotifications().then(
                            { _: dynamic -> onResult(); null },
                            { err: dynamic -> onError(errName(err), errMsg(err)); null }
                        )
                    },
                    { err: dynamic -> onError(errName(err), errMsg(err)); null }
                )
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun setDisconnectionListener(onDisconnected: ((String) -> Unit)?) {
        disconnectionHandler = onDisconnected
    }

    private fun registerDevice(dev: dynamic) {
        val id = (dev?.id as? String) ?: return
        if (id !in devicesById) {
            devicesById[id] = dev
            if (jsTypeOf(dev.addEventListener) == "function") {
                dev.addEventListener("gattserverdisconnected", { _: dynamic ->
                    disconnectionHandler?.invoke(id)
                    null
                })
            }
        }
    }

    private fun encodeDevice(dev: dynamic): String {
        val id = (dev?.id as? String) ?: ""
        val name = (dev?.name as? String) ?: ""
        val conn = if (dev?.gatt?.connected == true) "1" else "0"
        return "$id\u001F$name\u001F$conn"
    }

    private fun dataViewToHex(dv: dynamic): String {
        if (dv == null || dv.buffer == null) return ""
        val byteLen = (dv.byteLength as? Number)?.toInt() ?: 0
        val byteOff = (dv.byteOffset as? Number)?.toInt() ?: 0
        val u8 = js("new Uint8Array(dv.buffer, byteOff, byteLen)")
        val sb = StringBuilder(byteLen * 2)
        val hex = "0123456789abcdef"
        for (i in 0 until byteLen) {
            val v = (u8[i] as? Number)?.toInt() ?: 0
            sb.append(hex[(v ushr 4) and 0xF])
            sb.append(hex[v and 0xF])
        }
        return sb.toString()
    }

    private fun hexToUint8Array(hexStr: String): dynamic {
        val len = hexStr.length / 2
        val u8 = js("new Uint8Array(len)")
        for (i in 0 until len) {
            val hi = hexStr[i * 2].digitToIntOrNull(16) ?: 0
            val lo = hexStr[i * 2 + 1].digitToIntOrNull(16) ?: 0
            u8[i] = (hi shl 4) or lo
        }
        return u8
    }

    private fun errName(err: dynamic): String = (err?.name as? String) ?: BluetoothException.NETWORK_ERROR
    private fun errMsg(err: dynamic): String = (err?.message as? String) ?: (err?.toString() ?: "Bluetooth error")
}
