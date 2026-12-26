package com.nexustools.knode.serial

internal actual object WebSerialInterop {
    private val portsById = mutableMapOf<String, dynamic>()
    private var nextId: Int = 0

    actual fun isSupported(): Boolean =
        js("typeof navigator !== 'undefined' && navigator !== null && typeof navigator.serial !== 'undefined' && navigator.serial !== null") as Boolean

    actual fun listPorts(onResult: (String) -> Unit, onError: (String, String) -> Unit) {
        if (!isSupported()) {
            onError(SerialException.NOT_SUPPORTED_ERROR, "Web Serial is unavailable.")
            return
        }
        val serial: dynamic = js("navigator.serial")
        serial.getPorts().then(
            { list: dynamic ->
                val len = (list?.length as? Number)?.toInt() ?: 0
                val parts = ArrayList<String>(len)
                for (i in 0 until len) {
                    val p: dynamic = list[i] ?: continue
                    val id = ensurePortId(p)
                    val info = if (jsTypeOf(p.getInfo) == "function") p.getInfo() else null
                    val vid = (info?.usbVendorId as? Number)?.toInt()?.toString().orEmpty()
                    val pid = (info?.usbProductId as? Number)?.toInt()?.toString().orEmpty()
                    parts.add("$id\u001F$vid\u001F$pid")
                }
                onResult(parts.joinToString("\u001E"))
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun openPort(
        portId: String,
        baudRate: Int,
        dataBits: Int,
        parity: String,
        stopBits: Int,
        onResult: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        if (!isSupported()) {
            onError(SerialException.NOT_SUPPORTED_ERROR, "Web Serial is unavailable.")
            return
        }
        val serial: dynamic = js("navigator.serial")
        val existing = portsById[portId]
        val opts: dynamic = js("({})")
        opts.baudRate = baudRate
        opts.dataBits = dataBits
        opts.parity = parity
        opts.stopBits = stopBits

        if (existing != null) {
            existing.open(opts).then(
                { _: dynamic -> onResult(portId); null },
                { err: dynamic -> onError(errName(err), errMsg(err)); null }
            )
            return
        }

        if (portId == "request") {
            serial.requestPort().then(
                { p: dynamic ->
                    val id = ensurePortId(p)
                    p.open(opts).then(
                        { _: dynamic -> onResult(id); null },
                        { err: dynamic -> onError(errName(err), errMsg(err)); null }
                    )
                    null
                },
                { err: dynamic -> onError(errName(err), errMsg(err)); null }
            )
            return
        }

        serial.getPorts().then(
            { list: dynamic ->
                val len = (list?.length as? Number)?.toInt() ?: 0
                var found: dynamic = null
                var foundId = ""
                for (i in 0 until len) {
                    val p: dynamic = list[i] ?: continue
                    val id = ensurePortId(p)
                    if (id == portId) {
                        found = p
                        foundId = id
                        break
                    }
                }
                if (found == null) {
                    onError(SerialException.NOT_FOUND_ERROR, "Web Serial port '$portId' not found.")
                } else {
                    found.open(opts).then(
                        { _: dynamic -> onResult(foundId); null },
                        { err: dynamic -> onError(errName(err), errMsg(err)); null }
                    )
                }
                null
            },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun readPort(
        portId: String,
        maxBytes: Int,
        onResultHex: (String) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val p = portsById[portId]
        if (p == null || p.readable == null) {
            onError(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is not readable.")
            return
        }
        val reader = p.readable.getReader()
        reader.read().then(
            { res: dynamic ->
                reader.releaseLock()
                if (res?.done == true || res?.value == null) {
                    onResultHex("")
                } else {
                    val u8 = res.value
                    val len = minOf((u8.length as? Number)?.toInt() ?: 0, maxBytes)
                    val hex = "0123456789abcdef"
                    val sb = StringBuilder(len * 2)
                    for (i in 0 until len) {
                        val b = (u8[i] as? Number)?.toInt() ?: 0
                        sb.append(hex[(b ushr 4) and 0xF])
                        sb.append(hex[b and 0xF])
                    }
                    onResultHex(sb.toString())
                }
                null
            },
            { err: dynamic ->
                reader.releaseLock()
                onError(errName(err), errMsg(err))
                null
            }
        )
    }

    actual fun writePort(
        portId: String,
        hexBytes: String,
        onResultCount: (Int) -> Unit,
        onError: (String, String) -> Unit
    ) {
        val p = portsById[portId]
        if (p == null || p.writable == null) {
            onError(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is not writable.")
            return
        }
        val len = hexBytes.length / 2
        val u8 = js("new Uint8Array(len)")
        for (i in 0 until len) {
            val hi = hexBytes[i * 2].digitToIntOrNull(16) ?: 0
            val lo = hexBytes[i * 2 + 1].digitToIntOrNull(16) ?: 0
            u8[i] = (hi shl 4) or lo
        }
        val writer = p.writable.getWriter()
        writer.write(u8).then(
            { _: dynamic ->
                writer.releaseLock()
                onResultCount(len)
                null
            },
            { err: dynamic ->
                writer.releaseLock()
                onError(errName(err), errMsg(err))
                null
            }
        )
    }

    actual fun setSignals(
        portId: String,
        dtr: Boolean?,
        rts: Boolean?,
        onResult: () -> Unit,
        onError: (String, String) -> Unit
    ) {
        val p = portsById[portId]
        if (p == null || jsTypeOf(p.setSignals) != "function") {
            onError(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is not open.")
            return
        }
        val sig: dynamic = js("({})")
        if (dtr != null) sig.dataTerminalReady = dtr
        if (rts != null) sig.requestToSend = rts
        p.setSignals(sig).then(
            { _: dynamic -> onResult(); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    actual fun closePort(portId: String, onResult: () -> Unit, onError: (String, String) -> Unit) {
        val p = portsById[portId]
        if (p == null) {
            onResult()
            return
        }
        p.close().then(
            { _: dynamic -> onResult(); null },
            { err: dynamic -> onError(errName(err), errMsg(err)); null }
        )
    }

    private fun ensurePortId(p: dynamic): String {
        for ((k, v) in portsById) {
            if (v === p) return k
        }
        val id = "webserial-${nextId++}"
        portsById[id] = p
        return id
    }

    private fun errName(err: dynamic): String = (err?.name as? String) ?: SerialException.NETWORK_ERROR
    private fun errMsg(err: dynamic): String = (err?.message as? String) ?: (err?.toString() ?: "Web Serial error")
}
