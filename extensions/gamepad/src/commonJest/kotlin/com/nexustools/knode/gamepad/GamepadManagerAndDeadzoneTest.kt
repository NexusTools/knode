package com.nexustools.knode.gamepad

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val gamepadManagerAndDeadzoneSuite: JestSuiteNode = jestSuite("GamepadManagerAndDeadzoneTest") {

    afterEach {
        GamepadLayoutMapper.clearCustomMappings()
    }

    it("deadzonesTriggerCurvesPovAnglesSdlRegistryAndDeviceIdParsingWork") {
        // Radial deadzone
        expect(GamepadLayoutMapper.applyRadialDeadzone(0.10f, 0.05f, 0.14f)).toEqual(GamepadAxis2D.ZERO)
        val half = GamepadLayoutMapper.applyRadialDeadzone(0.57f, 0f, 0.14f)
        expect(half.x).toBeCloseTo(0.5f, 3)
        expect(half.y).toBeCloseTo(0f, 4)
        val over = GamepadLayoutMapper.applyRadialDeadzone(2f, 0f, 0.14f)
        expect(over.x).toBeCloseTo(1f, 4)

        // Trigger normalization (unsigned & signed)
        expect(GamepadLayoutMapper.normalizeTrigger(0.03f, isSignedMinusOneToOne = false, deadzone = 0.05f)).toEqual(0f)
        expect(GamepadLayoutMapper.normalizeTrigger(0.525f, isSignedMinusOneToOne = false, deadzone = 0.05f)).toBeCloseTo(0.5f, 3)
        expect(GamepadLayoutMapper.normalizeTrigger(-1f, isSignedMinusOneToOne = true, deadzone = 0.05f)).toEqual(0f)
        expect(GamepadLayoutMapper.normalizeTrigger(1f, isSignedMinusOneToOne = true, deadzone = 0.05f)).toBeCloseTo(1f, 4)

        // POV & hat mask
        expect(GamepadLayoutMapper.povAngleToHatMask(-1)).toEqual(0)
        expect(GamepadLayoutMapper.povAngleToHatMask(36000)).toEqual(0)
        expect(GamepadLayoutMapper.povAngleToHatMask(0)).toEqual(GamepadLayoutMapper.HAT_UP)
        expect(GamepadLayoutMapper.povAngleToHatMask(4500)).toEqual(GamepadLayoutMapper.HAT_UP or GamepadLayoutMapper.HAT_RIGHT)
        expect(GamepadLayoutMapper.povAngleToHatMask(18000)).toEqual(GamepadLayoutMapper.HAT_DOWN)
        expect(GamepadLayoutMapper.povAngleToHatMask(27000)).toEqual(GamepadLayoutMapper.HAT_LEFT)
        expect(GamepadLayoutMapper.hatAxesToMask(-1f, -1f)).toEqual(GamepadLayoutMapper.HAT_LEFT or GamepadLayoutMapper.HAT_UP)
        expect(GamepadLayoutMapper.hatAxesToMask(1f, 1f)).toEqual(GamepadLayoutMapper.HAT_RIGHT or GamepadLayoutMapper.HAT_DOWN)

        // Vendor/Product parsing
        expect(GamepadLayoutMapper.parseVendorProductFromDeviceId("Vendor: 054C Product: 0CE6")).toEqual(0x054C to 0x0CE6)
        expect(GamepadLayoutMapper.parseVendorProductFromDeviceId("045e-0b12-Xbox")).toEqual(0x045E to 0x0B12)
        expect(GamepadLayoutMapper.parseVendorProductFromDeviceId("unknown")).toEqual(0 to 0)

        // SDL registration & resolution
        val sdlLine = "030000004c050000e60c000011010000,Custom DualSense Pad,a:b1,b:b2,leftx:a0,lefty:a1~"
        val registered = GamepadLayoutMapper.registerSdlMapping(sdlLine)
        expect(registered).toBeNotNull()
        val resolved = GamepadLayoutMapper.resolveMapping(0x054C, 0x0CE6, "Custom DualSense Pad")
        expect(resolved.profileName).toEqual("Custom DualSense Pad")
        GamepadLayoutMapper.clearCustomMappings()
        expect(GamepadLayoutMapper.parseSdlMappingString("# comment")).toBeNull()
        expect(GamepadLayoutMapper.parseSdlMappingString("short")).toBeNull()

        // Unsupported/disconnected hardware ops return honest false without throwing
        expect(PlatformGamepadBackend.setPlayStationAdaptiveTrigger(99, AdaptiveTriggerSide.BOTH, AdaptiveTriggerEffect.Off)).toBe(false)
        expect(PlatformGamepadBackend.setPlayStationMuteLed(99, MuteLedState.SOLID)).toBe(false)
    }

    it("buttonTransitionsConnectDisconnectListenersRawReportAndMotionResetWork") {
        val manager = GamepadManager()
        val connectedEvents = mutableListOf<Int>()
        val disconnectedEvents = mutableListOf<Int>()
        var primaryConnect = 0
        var primaryDisconnect = 0

        manager.onConnected = { _, _ -> primaryConnect++ }
        manager.onDisconnected = { _, _ -> primaryDisconnect++ }
        manager.addConnectionListener(
            onConnect = { idx, _ -> connectedEvents.add(idx) },
            onDisconnect = { idx, _ -> disconnectedEvents.add(idx) }
        )

        // Frame 1: connect & press A + DPAD_UP
        manager.setSyntheticState(
            0,
            GamepadFrameSnapshot(
                playerIndex = 0,
                connected = true,
                pressedButtonsMask = GamepadButton.A.bitMask or GamepadButton.DPAD_UP.bitMask,
                leftStick = GamepadAxis2D(0.4f, -0.3f),
                rightStick = GamepadAxis2D(-0.2f, 0.8f),
                leftTrigger = 0.25f,
                rightTrigger = 0.75f
            )
        )
        manager.poll()
        expect(primaryConnect).toEqual(1)
        expect(connectedEvents).toEqual(listOf(0))
        expect(manager.connectedPlayers()).toEqual(listOf(0))
        expect(manager.connectedControllers().size).toEqual(1)
        expect(manager.isButtonDown(0, GamepadButton.A)).toBe(true)
        expect(manager.isButtonJustPressed(0, GamepadButton.A)).toBe(true)
        expect(manager.isButtonJustReleased(0, GamepadButton.A)).toBe(false)
        expect(manager.dpadVector(0)).toEqual(GamepadAxis2D(0f, 1f))
        expect(manager.axis(0, GamepadAxis.LEFT_STICK_X)).toBeCloseTo(0.4f, 4)
        expect(manager.axis(0, GamepadAxis.RIGHT_STICK_Y)).toBeCloseTo(0.8f, 4)
        expect(manager.leftTrigger(0)).toBeCloseTo(0.25f, 4)
        expect(manager.rightTrigger(0)).toBeCloseTo(0.75f, 4)

        // Frame 2: A held, B pressed
        manager.setSyntheticController(
            GamepadFrameSnapshot(
                playerIndex = 0,
                connected = true,
                pressedButtonsMask = GamepadButton.A.bitMask or GamepadButton.B.bitMask
            )
        )
        manager.poll()
        expect(manager.isDown(0, GamepadButton.A)).toBe(true)
        expect(manager.wasJustPressed(0, GamepadButton.A)).toBe(false)
        expect(manager.wasJustPressed(0, GamepadButton.B)).toBe(true)
        expect(manager.wasJustReleased(0, GamepadButton.DPAD_UP)).toBe(true)

        // Frame 3: A released
        manager.setSyntheticController(
            GamepadFrameSnapshot(playerIndex = 0, connected = true, pressedButtonsMask = GamepadButton.B.bitMask)
        )
        manager.poll()
        expect(manager.isButtonDown(0, GamepadButton.A)).toBe(false)
        expect(manager.isButtonJustReleased(0, GamepadButton.A)).toBe(true)
        expect(manager.previousSnapshot(0).isButtonDown(GamepadButton.A)).toBe(true)

        // Handle rumble + motion calibration + untrusted accel (> 1.5g)
        val handle = manager.controller(0)
        handle.calibrateGyroBias(0.1f, 0f, 0f)
        val fused = manager.updateSixAxisSample(0, 0.1f, 0.5f, 0f, 0f, 3f, 0f, 0.02f, 100L)
        expect(fused.isAvailable).toBe(true)
        expect(fused.gyroRadPerSecX).toBeCloseTo(0f, 4)
        handle.resetMotionOrientation()
        handle.setRumble(1.5f, -0.5f, durationMs = 200)
        handle.stopRumble()
        expect(GamepadRumbleRequest(1.5f, -0.5f, 2f, -1f, 99_999).clamped()).toEqual(
            GamepadRumbleRequest(1f, 0f, 1f, 0f, 60_000)
        )

        // Raw report injection on slot 1 + disconnect on slot 0
        manager.injectRawHardwareReport(
            playerIndex = 1,
            buttons = BooleanArray(18) { it == 0 },
            axes = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f),
            vendorId = GamepadLayoutMapper.VENDOR_MICROSOFT,
            productId = 0x0B12,
            deviceName = "Xbox Controller",
            alreadyStandardLayout = true
        )
        manager.clearSyntheticController(0)
        manager.setSyntheticController(GamepadFrameSnapshot.disconnected(0))
        manager.poll()
        expect(primaryDisconnect).toEqual(1)
        expect(disconnectedEvents).toEqual(listOf(0))
        expect(manager.connectedPlayers()).toEqual(listOf(1))

        // Out-of-bounds playerIndex safety
        expect(manager.snapshot(99).connected).toBe(false)
        expect(manager.setRumble(-1, GamepadRumbleRequest.STOP)).toBe(false)
        manager.clearSyntheticControllers()
    }
}
