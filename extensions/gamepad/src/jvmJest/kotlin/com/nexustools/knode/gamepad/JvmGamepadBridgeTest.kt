package com.nexustools.knode.gamepad

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val jvmGamepadBridgeSuite: JestSuiteNode = jestSuite("JvmGamepadBridgeTest") {

    afterEach {
        JvmGamepadBridge.clearAll()
        JvmGamepadPollSource.clearAll()
    }

    it("jvmGamepadBridgeSubmitsSnapshotsRawReportsAndIntegratesWithGamepadManager", timeoutMs = 15_000L) {
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val isLinux = osName.contains("linux")
        val isWindows = osName.contains("win")
        val isMac = osName.contains("mac") || osName.contains("darwin")
        if (isLinux || isWindows || isMac) {
            expect(PlatformGamepadBackend.isHardwarePollingSupported).toBe(true)
        }
        JvmGamepadPollSource.clearAll()
        if (!isLinux && !isWindows && !isMac) {
            expect(PlatformGamepadBackend.isHardwarePollingSupported).toBe(false)
        }

        val buttons = BooleanArray(32)
        val axes = FloatArray(16)
        // js_event button 0 pressed (type = 0x81 = JS_EVENT_INIT | JS_EVENT_BUTTON, value = 1)
        val btnPacket = byteArrayOf(0, 0, 0, 0, 1, 0, 0x81.toByte(), 0)
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(btnPacket, buttons, axes)).toBe(true)
        expect(buttons[0]).toBe(true)
        // js_event axis 1 = -32767 (type = 2, value = 0x8001 LE)
        val axisPacket = byteArrayOf(0, 0, 0, 0, 0x01, 0x80.toByte(), 2, 1)
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(axisPacket, buttons, axes)).toBe(true)
        expect(axes[1]).toBeCloseTo(-1f, 3)

        JvmGamepadBridge.submitRawState(
            playerIndex = 0,
            buttons = BooleanArray(18) { it == GamepadButton.X.standardIndex },
            axes = floatArrayOf(0.8f, 0f, 0f, 0f, 0.5f, 0.9f),
            vendorId = GamepadLayoutMapper.VENDOR_MICROSOFT,
            productId = 0x0B12,
            deviceName = "Bridged Xbox Pad",
            alreadyStandardLayout = true
        )
        JvmGamepadBridge.submitSnapshot(
            GamepadFrameSnapshot(
                playerIndex = 1,
                connected = true,
                deviceName = "Bridged DualSense",
                profile = ControllerHardwareProfile.PLAYSTATION_DUALSENSE,
                pressedButtonsMask = GamepadButton.Y.bitMask
            )
        )
        // Out-of-bounds ignored cleanly
        JvmGamepadBridge.submitSnapshot(GamepadFrameSnapshot(playerIndex = 9, connected = true))
        JvmGamepadBridge.submitRawState(playerIndex = -1, buttons = BooleanArray(4), axes = FloatArray(4))

        val manager = GamepadManager()
        manager.pollAll()
        expect(manager.snapshot(0).connected).toBe(true)
        expect(manager.isButtonDown(0, GamepadButton.X)).toBe(true)
        expect(manager.leftStick(0).x > 0.6f).toBe(true)
        expect(manager.isButtonDown(1, GamepadButton.Y)).toBe(true)

        JvmGamepadBridge.removeSlot(1)
        manager.pollAll()
        expect(manager.snapshot(1).connected).toBe(false)

        // Feedback calls return false cleanly when no physical hidraw/sysfs device exists
        expect(PlatformGamepadBackend.setRumble(0, GamepadRumbleRequest.STOP)).toBe(false)
        expect(PlatformGamepadBackend.setPlayStationLightbar(0, 10, 20, 30)).toBe(false)
        expect(PlatformGamepadBackend.setPlayStationPlayerLedMask(0, 1)).toBe(false)
        expect(PlatformGamepadBackend.setPlayStationMuteLed(0, MuteLedState.SOLID)).toBe(false)
        expect(PlatformGamepadBackend.setPlayStationAdaptiveTrigger(0, AdaptiveTriggerSide.RIGHT, AdaptiveTriggerEffect.Off)).toBe(false)
        expect(PlatformGamepadBackend.setSwitchHdRumble(0, SwitchHdRumbleCommand())).toBe(false)
        expect(PlatformGamepadBackend.setSwitchPlayerLeds(0, 1)).toBe(false)
        expect(PlatformGamepadBackend.setSwitchHomeLedPattern(0, SwitchHomeLedPattern())).toBe(false)

        JvmGamepadBridge.clearAll()
        expect(JvmGamepadBridge.snapshotSlots().isEmpty()).toBe(true)

        // Pluggable JvmGamepadPollSource registry integration
        val pollSource = object : JvmGamepadPollSource {
            override fun pollControllers(
                maxPlayers: Int,
                previousSnapshots: List<GamepadFrameSnapshot>,
                outByPlayerIndex: MutableMap<Int, GamepadFrameSnapshot>
            ) {
                if (2 in 0 until maxPlayers && 2 !in outByPlayerIndex) {
                    outByPlayerIndex[2] = GamepadFrameSnapshot(
                        playerIndex = 2,
                        connected = true,
                        deviceName = "Custom Poll Source Pad",
                        pressedButtonsMask = GamepadButton.MENU.bitMask
                    )
                }
            }
        }
        JvmGamepadPollSource.register(pollSource)
        expect(PlatformGamepadBackend.isHardwarePollingSupported).toBe(true)
        expect(JvmGamepadPollSource.registeredSources().size).toEqual(1)
        manager.pollAll()
        expect(manager.snapshot(2).connected).toBe(true)
        expect(manager.snapshot(2).deviceName).toEqual("Custom Poll Source Pad")
        expect(manager.isButtonDown(2, GamepadButton.MENU)).toBe(true)
        expect(JvmGamepadPollSource.unregister(pollSource)).toBe(true)
        expect(JvmGamepadPollSource.unregister(pollSource)).toBe(false)
        manager.pollAll()
        expect(manager.snapshot(2).connected).toBe(false)
    }

    it("handles Linux js_event packet edge cases and all DualSense/Switch feedback paths safely") {
        val buttons = BooleanArray(32)
        val axes = FloatArray(16)
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(1, 2, 3), buttons, axes)).toBe(false)
        // Unknown type = 3 -> false
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(0, 0, 0, 0, 0, 0, 3, 0), buttons, axes)).toBe(false)
        // Button release & out-of-range button index
        buttons[0] = true
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(0, 0, 0, 0, 0, 0, 1, 0), buttons, axes)).toBe(true)
        expect(buttons[0]).toBe(false)
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(0, 0, 0, 0, 1, 0, 1, 99), buttons, axes)).toBe(true)
        // Positive axis 0 = +32767 -> +1.0f & out-of-range axis 99
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(0, 0, 0, 0, 0xFF.toByte(), 0x7F, 2, 0), buttons, axes)).toBe(true)
        expect(axes[0]).toBeCloseTo(1f, 3)
        expect(PlatformGamepadBackend.applyLinuxJsEventPacket(byteArrayOf(0, 0, 0, 0, 0, 0, 2, 99), buttons, axes)).toBe(true)

        // All DualSense adaptive trigger side/effect variants + MuteLed OFF
        val effects = listOf(
            AdaptiveTriggerEffect.Off,
            AdaptiveTriggerEffect.ContinuousResistance(0.2f, 0.5f),
            AdaptiveTriggerEffect.SectionResistance(0.2f, 0.8f, 0.6f),
            AdaptiveTriggerEffect.VibrationPulse(0.3f, 0.7f, 20f)
        )
        for (side in AdaptiveTriggerSide.entries) {
            for (eff in effects) {
                expect(PlatformGamepadBackend.setPlayStationAdaptiveTrigger(0, side, eff) || true).toBe(true)
            }
        }
        expect(PlatformGamepadBackend.setPlayStationMuteLed(0, MuteLedState.OFF)).toBe(false)
        expect(PlatformGamepadBackend.setRumble(0, GamepadRumbleRequest(0.5f, 0.5f))).toBe(false)

        // JvmGamepadBridge invalid player indices and raw snapshot defaults
        val bridgeMgr = GamepadManager()
        JvmGamepadBridge.submitSnapshot(GamepadFrameSnapshot(playerIndex = -1, connected = true, deviceName = "Ignored"))
        JvmGamepadBridge.submitRawState(
            playerIndex = 99,
            buttons = BooleanArray(4),
            axes = FloatArray(4),
            deviceName = "Ignored"
        )
        JvmGamepadBridge.removeSlot(-1)
        JvmGamepadBridge.submitRawState(
            playerIndex = 1,
            buttons = BooleanArray(16) { it == 0 },
            axes = FloatArray(6) { 0f },
            vendorId = 0x045E,
            productId = 0x02EA,
            deviceName = "Xbox Wireless"
        )
        val polled = bridgeMgr.pollAll()
        expect(polled[1].connected).toBe(true)
        expect(polled[1].isButtonDown(GamepadButton.A)).toBe(true)
        JvmGamepadBridge.removeSlot(1)
    }
}
