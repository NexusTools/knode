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
        expect(PlatformGamepadBackend.isHardwarePollingSupported).toBe(true)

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
        expect(JvmGamepadPollSource.registeredSources().size).toEqual(1)
        manager.pollAll()
        expect(manager.snapshot(2).connected).toBe(true)
        expect(manager.snapshot(2).deviceName).toEqual("Custom Poll Source Pad")
        expect(manager.isButtonDown(2, GamepadButton.MENU)).toBe(true)
        expect(JvmGamepadPollSource.unregister(pollSource)).toBe(true)
        manager.pollAll()
        expect(manager.snapshot(2).connected).toBe(false)
    }
}
