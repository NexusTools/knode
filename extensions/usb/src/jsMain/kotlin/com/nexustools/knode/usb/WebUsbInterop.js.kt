package com.nexustools.knode.usb

internal actual object WebUsbInterop {
    private val devicesById = mutableMapOf<String, dynamic>()
    private val idByDeviceRef = mutableListOf<Pair<dynamic, String>>()
    private var nextIdSeq = 1
    private var connectListener: ((String) -> Unit)? = null
    private var disconnectListener: ((String) -> Unit)? = null
    private var globalEventsInstalled = false

    actual fun isSupported(): Boolean =
        js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.usb !== 'undefined' && navigator.usb !== null") as Boolean

    actual fun getDevices(onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        if (!isSupported()) {
            onResult("")
            return
        }
        ensureGlobalListeners()
        val usb: dynamic = js("navigator.usb")
        usb.getDevices().then(
            { list: dynamic ->
                val len = (list?.length as? Number)?.toInt() ?: 0
                val parts = ArrayList<String>(len)
                for (i in 0 until len) {
                    val d: dynamic = list[i] ?: continue
                    val id = registerDevice(d)
                    parts.add(encodeDevice(id, d))
                }
                onResult(parts.joinToString("\u001E"))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun requestDevice(filtersJson: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        if (!isSupported()) {
            onError(UsbException.NOT_SUPPORTED_ERROR, "WebUSB is unavailable.")
            return
        }
        ensureGlobalListeners()
        val filters: dynamic = js("JSON.parse(filtersJson)")
        val opts: dynamic = js("({ filters: filters })")
        val usb: dynamic = js("navigator.usb")
        usb.requestDevice(opts).then(
            { d: dynamic ->
                val id = registerDevice(d)
                onResult(encodeDevice(id, d))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun open(deviceId: String, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.open().then(
            { _: dynamic -> onResult(encodeDevice(deviceId, d)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun close(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onResult()
        d.close().then(
            { _: dynamic -> onResult(); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun selectConfiguration(deviceId: String, configurationValue: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.selectConfiguration(configurationValue).then(
            { _: dynamic -> onResult(encodeDevice(deviceId, d)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun claimInterface(deviceId: String, interfaceNumber: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.claimInterface(interfaceNumber).then(
            { _: dynamic -> onResult(encodeDevice(deviceId, d)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun releaseInterface(deviceId: String, interfaceNumber: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.releaseInterface(interfaceNumber).then(
            { _: dynamic -> onResult(encodeDevice(deviceId, d)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun selectAlternateInterface(deviceId: String, interfaceNumber: Int, alternateSetting: Int, onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.selectAlternateInterface(interfaceNumber, alternateSetting).then(
            { _: dynamic -> onResult(encodeDevice(deviceId, d)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun controlTransferIn(
        deviceId: String,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        length: Int,
        onResult: (status: String, hexData: String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        val setup: dynamic = js("({ requestType: requestType, recipient: recipient, request: request, value: value, index: index })")
        d.controlTransferIn(setup, length).then(
            { res: dynamic -> onResult((res?.status as? String) ?: "ok", dataViewToHex(res?.data)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun controlTransferOut(
        deviceId: String,
        requestType: String,
        recipient: String,
        request: Int,
        value: Int,
        index: Int,
        hexData: String,
        onResult: (status: String, bytesWritten: Int) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        val setup: dynamic = js("({ requestType: requestType, recipient: recipient, request: request, value: value, index: index })")
        val p: dynamic = if (hexData.isEmpty()) d.controlTransferOut(setup) else d.controlTransferOut(setup, hexToUint8Array(hexData))
        p.then(
            { res: dynamic ->
                onResult((res?.status as? String) ?: "ok", (res?.bytesWritten as? Number)?.toInt() ?: 0)
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun transferIn(
        deviceId: String,
        endpointNumber: Int,
        length: Int,
        onResult: (status: String, hexData: String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.transferIn(endpointNumber, length).then(
            { res: dynamic -> onResult((res?.status as? String) ?: "ok", dataViewToHex(res?.data)); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun transferOut(
        deviceId: String,
        endpointNumber: Int,
        hexData: String,
        onResult: (status: String, bytesWritten: Int) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.transferOut(endpointNumber, hexToUint8Array(hexData)).then(
            { res: dynamic ->
                onResult((res?.status as? String) ?: "ok", (res?.bytesWritten as? Number)?.toInt() ?: 0)
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun clearHalt(deviceId: String, direction: String, endpointNumber: Int, onResult: () -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.clearHalt(direction, endpointNumber).then(
            { _: dynamic -> onResult(); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun reset(deviceId: String, onResult: () -> Unit, onError: (String, String) -> Unit) {
        val d = devicesById[deviceId] ?: return onError(UsbException.NOT_FOUND_ERROR, "USB device '$deviceId' not found.")
        d.reset().then(
            { _: dynamic -> onResult(); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun setConnectionListeners(onConnect: ((String) -> Unit)?, onDisconnect: ((String) -> Unit)?) {
        connectListener = onConnect
        disconnectListener = onDisconnect
        if (isSupported()) ensureGlobalListeners()
    }

    private fun ensureGlobalListeners() {
        if (globalEventsInstalled) return
        globalEventsInstalled = true
        val usb: dynamic = js("navigator.usb")
        if (jsTypeOf(usb.addEventListener) == "function") {
            usb.addEventListener("connect", { ev: dynamic ->
                val d = ev?.device ?: return@addEventListener null
                val id = registerDevice(d)
                connectListener?.invoke(encodeDevice(id, d))
                null
            })
            usb.addEventListener("disconnect", { ev: dynamic ->
                val d = ev?.device ?: return@addEventListener null
                val id = registerDevice(d)
                disconnectListener?.invoke(encodeDevice(id, d))
                null
            })
        }
    }

    private fun registerDevice(d: dynamic): String {
        for ((ref, existingId) in idByDeviceRef) {
            if (ref === d) return existingId
        }
        val vid = (d?.vendorId as? Number)?.toInt() ?: 0
        val pid = (d?.productId as? Number)?.toInt() ?: 0
        val serial = (d?.serialNumber as? String) ?: ""
        val id = "webusb:$vid:$pid:${serial.ifEmpty { (nextIdSeq++).toString() }}"
        devicesById[id] = d
        idByDeviceRef.add(d to id)
        return id
    }

    private fun encodeDevice(id: String, d: dynamic): String {
        val vid = (d?.vendorId as? Number)?.toInt() ?: 0
        val pid = (d?.productId as? Number)?.toInt() ?: 0
        val cls = (d?.deviceClass as? Number)?.toInt() ?: 0
        val sub = (d?.deviceSubclass as? Number)?.toInt() ?: 0
        val proto = (d?.deviceProtocol as? Number)?.toInt() ?: 0
        val mfg = (d?.manufacturerName as? String) ?: ""
        val prod = (d?.productName as? String) ?: ""
        val ser = (d?.serialNumber as? String) ?: ""
        val opened = if (d?.opened == true) "1" else "0"
        return "$id\u001F$vid\u001F$pid\u001F$cls\u001F$sub\u001F$proto\u001F$mfg\u001F$prod\u001F$ser\u001F$opened"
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

    private fun errName(err: dynamic): String = (err?.name as? String) ?: UsbException.NETWORK_ERROR
    private fun errMsg(err: dynamic): String = (err?.message as? String) ?: (err?.toString() ?: "USB error")
}
