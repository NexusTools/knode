package com.nexustools.knode.gamepad

/**
 * Kotlin/JS (`jsMain`) [PlatformGamepadBackend] polling W3C `navigator.getGamepads()`, reading
 * Web `Gamepad.pose` (6-axis orientation/angular velocity/acceleration when exposed by the browser),
 * and triggering `vibrationActuator.playEffect("dual-rumble", ...)` or paired WebHID output reports.
 */
actual object PlatformGamepadBackend {
    actual val isHardwarePollingSupported: Boolean
        get() = js("typeof navigator !== 'undefined' && typeof navigator.getGamepads === 'function'") as Boolean

    private var trackedHidDevices: Array<dynamic> = emptyArray()
    private var hidListenersAttached: Boolean = false

    actual fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>
    ): List<GamepadFrameSnapshot> {
        refreshTrackedHidDevices()
        val hasApi = isHardwarePollingSupported
        if (!hasApi) return emptyList()

        val list: dynamic = js("navigator.getGamepads()")
        if (list == null) return emptyList()
        val len = (list.length as? Number)?.toInt() ?: 0
        val limit = minOf(len, maxPlayers)
        val result = mutableListOf<GamepadFrameSnapshot>()

        for (slot in 0 until limit) {
            val pad: dynamic = list[slot]
            if (pad == null || pad.connected != true) continue

            val idStr = (pad.id as? String) ?: "Web Gamepad #$slot"
            val isStandard = ((pad.mapping as? String).orEmpty()) == "standard"
            val (vid, pid) = GamepadLayoutMapper.parseVendorProductFromDeviceId(idStr)

            val rawButtons: dynamic = pad.buttons
            val btnCount = (rawButtons?.length as? Number)?.toInt() ?: 0
            val buttons = BooleanArray(btnCount) { b -> (rawButtons[b]?.pressed as? Boolean) == true }

            val rawAxes: dynamic = pad.axes
            val axisCount = (rawAxes?.length as? Number)?.toInt() ?: 0
            val axes = FloatArray(maxOf(axisCount, 6))
            for (a in 0 until axisCount) {
                axes[a] = (rawAxes[a] as? Number)?.toFloat() ?: 0f
            }

            val ltVal = if (btnCount > 6) ((rawButtons[6]?.value as? Number)?.toFloat() ?: if (buttons[6]) 1f else 0f) else 0f
            val rtVal = if (btnCount > 7) ((rawButtons[7]?.value as? Number)?.toFloat() ?: if (buttons[7]) 1f else 0f) else 0f
            val normalizedAxes = floatArrayOf(axes[0], axes[1], axes[2], axes[3], ltVal, rtVal)

            val prev = previousSnapshots.firstOrNull { it.playerIndex == slot }
            result.add(
                GamepadLayoutMapper.mapRawInput(
                    playerIndex = slot,
                    buttons = buttons,
                    axes = normalizedAxes,
                    vendorId = vid,
                    productId = pid,
                    deviceName = idStr,
                    deviceId = "web-$slot",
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
        val hasApi = js("typeof navigator !== 'undefined' && typeof navigator.getGamepads === 'function'") as Boolean
        if (!hasApi) return false
        val list: dynamic = js("navigator.getGamepads()")
        val pad: dynamic = if (list != null) list[playerIndex] else null
        val actuator: dynamic = pad?.vibrationActuator
        if (actuator == null || js("typeof actuator.playEffect !== 'function'") != true) {
            return false
        }
        val clamped = request.clamped()
        val params = js("({})")
        params.duration = clamped.durationMs.toDouble()
        params.startDelay = 0
        params.strongMagnitude = clamped.lowFrequency.toDouble()
        params.weakMagnitude = clamped.highFrequency.toDouble()
        val promise: dynamic = actuator.playEffect("dual-rumble", params)
        if (promise != null && js("typeof promise.catch === 'function'") == true) {
            promise.catch { _: dynamic -> }
        }
        return true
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

    private fun refreshTrackedHidDevices() {
        val hasHid = js("!!(typeof navigator !== 'undefined' && navigator.hid && typeof navigator.hid.getDevices === 'function')") as Boolean
        if (!hasHid) {
            trackedHidDevices = emptyArray()
            return
        }
        if (!hidListenersAttached) {
            hidListenersAttached = true
            val hid: dynamic = js("navigator.hid")
            if (js("typeof navigator.hid.addEventListener === 'function'") == true) {
                hid.addEventListener("connect", { ev: dynamic ->
                    val dev: dynamic = ev?.device
                    if (dev != null) {
                        val next = trackedHidDevices.filter { it !== dev }.toTypedArray() + arrayOf(dev)
                        trackedHidDevices = next
                    }
                })
                hid.addEventListener("disconnect", { ev: dynamic ->
                    val dev: dynamic = ev?.device
                    if (dev != null) {
                        trackedHidDevices = trackedHidDevices.filter { it !== dev }.toTypedArray()
                    }
                })
            }
        }
        val promise: dynamic = js("navigator.hid.getDevices()")
        promise.then { devs: Array<dynamic> ->
            trackedHidDevices = devs
        }.catch { _: dynamic ->
            trackedHidDevices = emptyArray()
        }
    }

    private fun sendPairedWebHidReport(vendorId: Int, report: ByteArray): Boolean {
        refreshTrackedHidDevices()
        val device = trackedHidDevices.firstOrNull { d ->
            (d.vendorId as? Number)?.toInt() == vendorId && (d.opened as? Boolean) == true
        } ?: return false
        val reportId = report[0].toInt() and 0xFF
        val payloadLen = report.size - 1
        val createUint8: (Int) -> dynamic = js("(function(n) { return new Uint8Array(n); })")
        val uint8 = createUint8(payloadLen)
        for (i in 0 until payloadLen) {
            uint8[i] = report[i + 1].toInt() and 0xFF
        }
        val sendPromise: dynamic = device.sendReport(reportId, uint8)
        if (sendPromise != null && js("typeof sendPromise.catch === 'function'") == true) {
            sendPromise.catch { _: dynamic -> }
        }
        return true
    }
}
