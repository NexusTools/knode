@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.gamepad

@JsFun("() => (typeof navigator !== 'undefined' && typeof navigator.getGamepads === 'function')")
private external fun wasmIsGamepadPollingSupported(): Boolean

@JsFun("() => (typeof navigator !== 'undefined' && typeof navigator.getGamepads === 'function') ? navigator.getGamepads().length : 0")
private external fun wasmGetGamepadListLength(): Int

@JsFun("(idx) => { const list = navigator.getGamepads(); const p = list && list[idx]; return !!(p && p.connected); }")
private external fun wasmIsGamepadConnected(idx: Int): Boolean

@JsFun("(idx) => { const p = navigator.getGamepads()[idx]; return (p && p.id) ? String(p.id) : ''; }")
private external fun wasmGetGamepadId(idx: Int): String

@JsFun("(idx) => { const p = navigator.getGamepads()[idx]; return (p && p.mapping) ? String(p.mapping) : ''; }")
private external fun wasmGetGamepadMapping(idx: Int): String

@JsFun("(idx) => { const p = navigator.getGamepads()[idx]; return (p && p.buttons) ? p.buttons.length : 0; }")
private external fun wasmGetGamepadButtonCount(idx: Int): Int

@JsFun("(idx, b) => { const p = navigator.getGamepads()[idx]; return !!(p && p.buttons && p.buttons[b] && p.buttons[b].pressed); }")
private external fun wasmGetGamepadButtonPressed(idx: Int, b: Int): Boolean

@JsFun("(idx, b) => { const p = navigator.getGamepads()[idx]; return (p && p.buttons && p.buttons[b] && typeof p.buttons[b].value === 'number') ? p.buttons[b].value : 0.0; }")
private external fun wasmGetGamepadButtonValue(idx: Int, b: Int): Double

@JsFun("(idx) => { const p = navigator.getGamepads()[idx]; return (p && p.axes) ? p.axes.length : 0; }")
private external fun wasmGetGamepadAxisCount(idx: Int): Int

@JsFun("(idx, a) => { const p = navigator.getGamepads()[idx]; return (p && p.axes && typeof p.axes[a] === 'number') ? p.axes[a] : 0.0; }")
private external fun wasmGetGamepadAxisValue(idx: Int, a: Int): Double

@JsFun("(idx, durationMs, strongMag, weakMag) => { " +
    "if (typeof navigator === 'undefined' || typeof navigator.getGamepads !== 'function') return false; " +
    "const p = navigator.getGamepads()[idx]; " +
    "const act = p && p.vibrationActuator; " +
    "if (!act || typeof act.playEffect !== 'function') return false; " +
    "Promise.resolve(act.playEffect('dual-rumble', { startDelay: 0, duration: durationMs, strongMagnitude: strongMag, weakMagnitude: weakMag })).catch(() => {}); " +
    "return true; }")
private external fun wasmPlayGamepadRumble(idx: Int, durationMs: Double, strongMag: Double, weakMag: Double): Boolean

@JsFun("() => { " +
    "if (typeof navigator === 'undefined' || !navigator.hid || typeof navigator.hid.getDevices !== 'function') { " +
    "  globalThis.__knodeWebHidDevices = []; return; " +
    "} " +
    "if (!globalThis.__knodeWebHidListenersAttached) { " +
    "  globalThis.__knodeWebHidListenersAttached = true; " +
    "  if (!Array.isArray(globalThis.__knodeWebHidDevices)) globalThis.__knodeWebHidDevices = []; " +
    "  if (typeof navigator.hid.addEventListener === 'function') { " +
    "    navigator.hid.addEventListener('connect', (ev) => { " +
    "      if (ev && ev.device) { " +
    "        const cur = Array.isArray(globalThis.__knodeWebHidDevices) ? globalThis.__knodeWebHidDevices : []; " +
    "        globalThis.__knodeWebHidDevices = cur.filter(d => d !== ev.device).concat([ev.device]); " +
    "      } " +
    "    }); " +
    "    navigator.hid.addEventListener('disconnect', (ev) => { " +
    "      if (ev && ev.device && Array.isArray(globalThis.__knodeWebHidDevices)) { " +
    "        globalThis.__knodeWebHidDevices = globalThis.__knodeWebHidDevices.filter(d => d !== ev.device); " +
    "      } " +
    "    }); " +
    "  } " +
    "} " +
    "navigator.hid.getDevices().then(devs => { globalThis.__knodeWebHidDevices = Array.isArray(devs) ? devs : []; }).catch(() => { globalThis.__knodeWebHidDevices = []; }); " +
    "}")
private external fun wasmRefreshTrackedWebHidDevices()

@JsFun("(vid) => { " +
    "const devs = globalThis.__knodeWebHidDevices; " +
    "if (!Array.isArray(devs)) return false; " +
    "return devs.some(d => d && d.vendorId === vid && d.opened === true); " +
    "}")
private external fun wasmHasOpenedWebHidDevice(vid: Int): Boolean

@JsFun("() => { globalThis.__knodeWebHidTxBuf = new Uint8Array(64); }")
private external fun wasmResetHidTxBuffer()

@JsFun("(idx, value) => { if (globalThis.__knodeWebHidTxBuf && idx >= 0 && idx < 64) globalThis.__knodeWebHidTxBuf[idx] = value & 0xFF; }")
private external fun wasmSetHidTxByte(idx: Int, value: Int)

@JsFun("(vid, reportId, payloadLength) => { " +
    "const devs = globalThis.__knodeWebHidDevices; " +
    "if (!Array.isArray(devs)) return false; " +
    "const dev = devs.find(d => d && d.vendorId === vid && d.opened === true); " +
    "if (!dev || typeof dev.sendReport !== 'function') return false; " +
    "const view = globalThis.__knodeWebHidTxBuf.slice(0, payloadLength); " +
    "Promise.resolve(dev.sendReport(reportId, view)).catch(() => {}); " +
    "return true; }")
private external fun wasmDispatchTrackedWebHidReport(vid: Int, reportId: Int, payloadLength: Int): Boolean

/**
 * Kotlin/Wasm (`wasmJsMain`) [PlatformGamepadBackend] polling W3C `navigator.getGamepads()`,
 * dispatching `vibrationActuator.playEffect("dual-rumble", ...)`, and forwarding DualSense/Switch Pro
 * WebHID reports via tracked `HIDDevice` handles and `.catch`-guarded promises.
 */
actual object PlatformGamepadBackend {
    actual val isHardwarePollingSupported: Boolean
        get() = wasmIsGamepadPollingSupported()

    actual fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>
    ): List<GamepadFrameSnapshot> {
        wasmRefreshTrackedWebHidDevices()
        val len = wasmGetGamepadListLength()
        if (len <= 0) return emptyList()

        val limit = minOf(len, maxPlayers)
        val result = mutableListOf<GamepadFrameSnapshot>()
        for (slot in 0 until limit) {
            if (!wasmIsGamepadConnected(slot)) continue

            val idStr = wasmGetGamepadId(slot).ifEmpty { "Wasm Web Gamepad #$slot" }
            val isStandard = wasmGetGamepadMapping(slot) == "standard"
            val (vid, pid) = GamepadLayoutMapper.parseVendorProductFromDeviceId(idStr)

            val btnCount = wasmGetGamepadButtonCount(slot)
            val buttons = BooleanArray(btnCount) { b -> wasmGetGamepadButtonPressed(slot, b) }

            val axisCount = wasmGetGamepadAxisCount(slot)
            val rawAxes = FloatArray(axisCount) { a -> wasmGetGamepadAxisValue(slot, a).toFloat() }
            val ltVal = if (btnCount > 6) wasmGetGamepadButtonValue(slot, 6).toFloat() else 0f
            val rtVal = if (btnCount > 7) wasmGetGamepadButtonValue(slot, 7).toFloat() else 0f

            val normalizedAxes = floatArrayOf(
                if (rawAxes.isNotEmpty()) rawAxes[0] else 0f,
                if (rawAxes.size > 1) rawAxes[1] else 0f,
                if (rawAxes.size > 2) rawAxes[2] else 0f,
                if (rawAxes.size > 3) rawAxes[3] else 0f,
                ltVal,
                rtVal
            )
            val prev = previousSnapshots.firstOrNull { it.playerIndex == slot }

            result.add(
                GamepadLayoutMapper.mapRawInput(
                    playerIndex = slot,
                    buttons = buttons,
                    axes = normalizedAxes,
                    vendorId = vid,
                    productId = pid,
                    deviceName = idStr,
                    deviceId = "wasm-$slot",
                    invertRawY = true,
                    alreadyStandardLayout = isStandard,
                    usePositionalSwitchLayout = prev?.switchFeatures?.usePositionalActionButtons ?: true,
                    playStationFeatures = prev?.playStation,
                    switchFeatures = prev?.switchFeatures,
                    xboxFeatures = prev?.xbox
                )
            )
        }
        return result
    }

    actual fun setRumble(playerIndex: Int, request: GamepadRumbleRequest): Boolean {
        val clamped = request.clamped()
        return wasmPlayGamepadRumble(
            idx = playerIndex,
            durationMs = clamped.durationMs.toDouble(),
            strongMag = clamped.lowFrequency.toDouble(),
            weakMag = clamped.highFrequency.toDouble()
        )
    }

    actual fun setPlayStationLightbar(playerIndex: Int, r: Int, g: Int, b: Int): Boolean {
        val packet = ByteArray(48).apply {
            this[0] = 0x02
            this[2] = 0x04
            this[45] = r.coerceIn(0, 255).toByte()
            this[46] = g.coerceIn(0, 255).toByte()
            this[47] = b.coerceIn(0, 255).toByte()
        }
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_SONY, packet)
    }

    actual fun setPlayStationPlayerLedMask(playerIndex: Int, mask: Int): Boolean {
        val packet = ByteArray(48).apply {
            this[0] = 0x02
            this[2] = 0x10
            this[44] = (mask and 0x1F).toByte()
        }
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_SONY, packet)
    }

    actual fun setPlayStationMuteLed(playerIndex: Int, state: MuteLedState): Boolean {
        val packet = ByteArray(48).apply {
            this[0] = 0x02
            this[2] = 0x01
            this[9] = when (state) {
                MuteLedState.OFF -> 0
                MuteLedState.SOLID -> 1
                MuteLedState.BREATHING -> 2
            }.toByte()
        }
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_SONY, packet)
    }

    actual fun setPlayStationAdaptiveTrigger(
        playerIndex: Int,
        side: AdaptiveTriggerSide,
        effect: AdaptiveTriggerEffect
    ): Boolean {
        val packet = ByteArray(48)
        packet[0] = 0x02
        var flags0 = 0
        if (side == AdaptiveTriggerSide.RIGHT || side == AdaptiveTriggerSide.BOTH) {
            flags0 = flags0 or 0x04
            encodeDualSenseTriggerBlock(packet, 11, effect)
        }
        if (side == AdaptiveTriggerSide.LEFT || side == AdaptiveTriggerSide.BOTH) {
            flags0 = flags0 or 0x08
            encodeDualSenseTriggerBlock(packet, 22, effect)
        }
        packet[1] = flags0.toByte()
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_SONY, packet)
    }

    actual fun setSwitchHdRumble(playerIndex: Int, command: SwitchHdRumbleCommand): Boolean {
        val c = command.clamped()
        val packet = ByteArray(49).apply {
            this[0] = 0x10
            encodeSwitchRumbleHalf(this, 2, c.leftHighFreqHz, c.leftHighAmp, c.leftLowFreqHz, c.leftLowAmp)
            encodeSwitchRumbleHalf(this, 6, c.rightHighFreqHz, c.rightHighAmp, c.rightLowFreqHz, c.rightLowAmp)
        }
        if (sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_NINTENDO, packet)) return true
        return setRumble(
            playerIndex,
            GamepadRumbleRequest(
                lowFrequency = maxOf(c.leftLowAmp, c.rightLowAmp),
                highFrequency = maxOf(c.leftHighAmp, c.rightHighAmp),
                durationMs = c.durationMs
            )
        )
    }

    actual fun setSwitchPlayerLeds(playerIndex: Int, mask: Int): Boolean {
        val packet = ByteArray(49).apply {
            this[0] = 0x01
            this[10] = 0x30
            this[11] = (mask and 0x0F).toByte()
        }
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_NINTENDO, packet)
    }

    actual fun setSwitchHomeLedPattern(playerIndex: Int, pattern: SwitchHomeLedPattern): Boolean {
        val p = pattern.clamped()
        val miniDur = ((1f / p.pulseRateHz.coerceAtLeast(0.5f)) * 4f).toInt().coerceIn(0, 15)
        val packet = ByteArray(49).apply {
            this[0] = 0x01
            this[10] = 0x38
            this[11] = ((1 shl 4) or miniDur).toByte()
            this[12] = (((p.baseIntensity * 15f).toInt().coerceIn(0, 15) shl 4) or p.cycleCount).toByte()
            this[13] = (((p.maxIntensity * 15f).toInt().coerceIn(0, 15) shl 4) or 0x04).toByte()
        }
        return sendPairedWebHidReport(GamepadLayoutMapper.VENDOR_NINTENDO, packet)
    }

    private fun encodeDualSenseTriggerBlock(buf: ByteArray, offset: Int, effect: AdaptiveTriggerEffect) {
        when (effect) {
            AdaptiveTriggerEffect.Off -> buf[offset] = 0x05
            is AdaptiveTriggerEffect.ContinuousResistance -> {
                buf[offset] = 0x01
                buf[offset + 1] = (effect.startPosition.coerceIn(0f, 1f) * 255f).toInt().toByte()
                buf[offset + 2] = (effect.force.coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
            is AdaptiveTriggerEffect.SectionResistance -> {
                buf[offset] = 0x02
                buf[offset + 1] = (effect.startPosition.coerceIn(0f, 1f) * 255f).toInt().toByte()
                buf[offset + 2] = (effect.endPosition.coerceIn(0f, 1f) * 255f).toInt().toByte()
                buf[offset + 3] = (effect.force.coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
            is AdaptiveTriggerEffect.VibrationPulse -> {
                buf[offset] = 0x06
                buf[offset + 1] = effect.frequencyHz.toInt().coerceIn(1, 255).toByte()
                buf[offset + 2] = (effect.amplitude.coerceIn(0f, 1f) * 255f).toInt().toByte()
                buf[offset + 3] = (effect.startPosition.coerceIn(0f, 1f) * 255f).toInt().toByte()
            }
        }
    }

    private fun encodeSwitchRumbleHalf(
        buf: ByteArray,
        offset: Int,
        highFreqHz: Float,
        highAmp: Float,
        lowFreqHz: Float,
        lowAmp: Float
    ) {
        buf[offset] = ((highFreqHz.coerceIn(40f, 1252f) - 40f) / 10f).toInt().coerceIn(0, 127).toByte()
        buf[offset + 1] = (highAmp.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100).toByte()
        buf[offset + 2] = ((lowFreqHz.coerceIn(40f, 626f) - 40f) / 5f).toInt().coerceIn(0, 127).toByte()
        buf[offset + 3] = (lowAmp.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100).toByte()
    }

    private fun sendPairedWebHidReport(vendorId: Int, report: ByteArray): Boolean {
        wasmRefreshTrackedWebHidDevices()
        if (!wasmHasOpenedWebHidDevice(vendorId)) return false
        wasmResetHidTxBuffer()
        val payloadLength = report.size - 1
        for (i in 0 until payloadLength) {
            wasmSetHidTxByte(i, report[i + 1].toInt() and 0xFF)
        }
        return wasmDispatchTrackedWebHidReport(vendorId, report[0].toInt() and 0xFF, payloadLength)
    }
}
