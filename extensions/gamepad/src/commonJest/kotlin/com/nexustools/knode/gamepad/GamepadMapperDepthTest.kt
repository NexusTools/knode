package com.nexustools.knode.gamepad

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val gamepadMapperDepthSuite: JestSuiteNode = jestSuite("GamepadMapperDepthTest") {

    afterEach {
        GamepadLayoutMapper.clearCustomMappings()
    }

    it("mapperVendorNamesSdlEdgeTokensRawReportsHardwareMappingAndButtonLabelsWork", timeoutMs = 15_000L) {
        // 8BitDo Xbox vs Switch
        expect(
            GamepadLayoutMapper.resolveMapping(GamepadLayoutMapper.VENDOR_8BITDO, 1, "8BitDo Xbox Mode").profile
        ).toEqual(ControllerHardwareProfile.XBOX_ONE_SERIES)
        expect(
            GamepadLayoutMapper.resolveMapping(GamepadLayoutMapper.VENDOR_8BITDO, 1, "8BitDo Pro 2").profile
        ).toEqual(ControllerHardwareProfile.NINTENDO_SWITCH_PRO)

        // Logitech F710 XInput vs generic Dual Action
        expect(
            GamepadLayoutMapper.resolveMapping(GamepadLayoutMapper.VENDOR_LOGITECH, 2, "Logitech Dual Action").profile
        ).toEqual(ControllerHardwareProfile.GENERIC_XINPUT)
        expect(
            GamepadLayoutMapper.resolveMapping(GamepadLayoutMapper.VENDOR_LOGITECH, 3, "F710 Gamepad").profile
        ).toEqual(ControllerHardwareProfile.XBOX_ONE_SERIES)

        // Unknown VID heuristics across device names
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 1, "Sony DualSense Wireless").profile)
            .toEqual(ControllerHardwareProfile.PLAYSTATION_DUALSENSE)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 2, "PS4 DualShock V2").profile)
            .toEqual(ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 3, "Joy-Con Pair").profile)
            .toEqual(ControllerHardwareProfile.NINTENDO_JOYCON_PAIR)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 4, "Nintendo Switch Pro Controller").profile)
            .toEqual(ControllerHardwareProfile.NINTENDO_SWITCH_PRO)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 5, "Xbox Elite Series 2").profile)
            .toEqual(ControllerHardwareProfile.XBOX_ELITE)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 6, "Microsoft X-Box Pad").profile)
            .toEqual(ControllerHardwareProfile.XBOX_ONE_SERIES)
        expect(GamepadLayoutMapper.resolveMapping(0x1111, 7, "Mystery HID Pad").profile)
            .toEqual(ControllerHardwareProfile.GENERIC_XINPUT)

        // Full SDL mapping tokens including signed/inverted axes, triggers as buttons & axes, sticks, guide, misc1, invalid tokens
        val sdlFull = "03000000112200003344000000000000,Full Token Pad," +
            "a:b0,b:b1,x:b2,y:b3,back:b4,start:b5,guide:b6,misc1:b7," +
            "leftshoulder:b8,rightshoulder:b9,leftstick:b10,rightstick:b11," +
            "dpup:b12,dpdown:b13,dpleft:b14,dpright:b15," +
            "lefttrigger:b16,righttrigger:+a2,leftx:a0,lefty:a1~,rightx:+a3,righty:-a4," +
            "invalidpair,unknown:z9,badbtn:bxyz,badaxis:axyz,badhat:h9.x,platform:Windows"
        val parsed = GamepadLayoutMapper.parseSdlMappingString(sdlFull)
        expect(parsed).toBeNotNull()
        val m = parsed!!
        expect(m.rawButtonFor(GamepadButton.GUIDE)).toEqual(6)
        expect(m.rawButtonFor(GamepadButton.SHARE)).toEqual(7)
        expect(m.rawButtonFor(GamepadButton.LEFT_STICK)).toEqual(10)
        expect(m.rawButtonFor(GamepadButton.RIGHT_STICK)).toEqual(11)
        expect(m.rawButtonFor(GamepadButton.LEFT_TRIGGER_BUTTON)).toEqual(16)
        expect(m.axisIndexFor(GamepadAxis.RIGHT_TRIGGER)).toEqual(2)
        expect(m.axisIndexFor(GamepadAxis.RIGHT_STICK_X)).toEqual(3)
        expect(m.axisIndexFor(GamepadAxis.RIGHT_STICK_Y)).toEqual(4)
        expect(m.isAxisInverted(GamepadAxis.LEFT_STICK_Y)).toBe(true)
        expect(m.equals(m)).toBe(true)
        expect(m.equals("not-a-mapping")).toBe(false)
        expect(m.equals(m.copy(profileName = "Other"))).toBe(false)
        expect(m.hashCode()).toEqual(m.copy().hashCode())

        // Invalid hat/axis tokens + out-of-range decode helpers + factory mappings
        expect(GamepadLayoutMapper.parseSdlMappingString("guid,BadHat,dpup:h0.3,lefttrigger:b-1,rightx:bad")).toBeNotNull()
        expect(GamepadHardwareMapping.decodeHatMask(5000)).toBeNull()
        expect(GamepadHardwareMapping.decodeAxisButton(500)).toBeNull()
        expect(GamepadHardwareMapping.sonyDualSenseHid(ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4).profileName)
            .toEqual("Sony DualShock 4")
        expect(
            GamepadHardwareMapping.nintendoSwitchPro(
                usePositionalLayout = false,
                profile = ControllerHardwareProfile.NINTENDO_JOYCON_PAIR
            ).profile
        ).toEqual(ControllerHardwareProfile.NINTENDO_JOYCON_PAIR)

        // mapRawInput: Switch alreadyStandardLayout positional=false, signed triggers, invertRawY, digital triggers, DS4 touchpad click
        val rawSwitchNonPositional = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = BooleanArray(18) { it == 0 || it == 6 || it == 7 },
            axes = floatArrayOf(0.5f, 0.5f, 0.25f, -0.5f, -1f, 1f),
            vendorId = GamepadLayoutMapper.VENDOR_NINTENDO,
            productId = 0x2009,
            deviceName = "Switch Pro",
            alreadyStandardLayout = true,
            usePositionalSwitchLayout = false
        )
        expect(rawSwitchNonPositional.isButtonDown(GamepadButton.B)).toBe(true)
        expect(rawSwitchNonPositional.isButtonDown(GamepadButton.LEFT_TRIGGER_BUTTON)).toBe(true)
        expect(rawSwitchNonPositional.isButtonDown(GamepadButton.RIGHT_TRIGGER_BUTTON)).toBe(true)
        expect(rawSwitchNonPositional.leftTrigger).toEqual(1f)

        val customSignedMapping = m.copy(
            profile = ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4,
            triggersSignedMinusOneToOne = true
        )
        val rawDs4Mapped = GamepadLayoutMapper.mapRawInput(
            playerIndex = 1,
            buttons = BooleanArray(18) { it == 7 || it == 12 || it == 16 },
            axes = floatArrayOf(0f, 0.5f, 0.5f, 0f, 0f),
            vendorId = GamepadLayoutMapper.VENDOR_SONY,
            productId = 0x09CC,
            deviceName = "DualShock 4",
            invertRawY = true,
            triggersAreSigned = true,
            mappingOverride = customSignedMapping
        )
        expect(rawDs4Mapped.playStation?.touchpad?.isTouchpadClicked).toBe(true)
        expect(rawDs4Mapped.isButtonDown(GamepadButton.DPAD_UP)).toBe(true)
        expect(rawDs4Mapped.isButtonDown(GamepadButton.LEFT_TRIGGER_BUTTON)).toBe(true)
        expect(rawDs4Mapped.isButtonDown(GamepadButton.RIGHT_TRIGGER_BUTTON)).toBe(true)

        // ControllerButtonLabels across all profiles & buttons
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.VIEW, ControllerHardwareProfile.XBOX_ELITE)).toEqual("View")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.GUIDE, ControllerHardwareProfile.XBOX_ELITE)).toEqual("Xbox")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.VIEW, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("Share")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.SHARE, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("Touchpad")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_BUMPER, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("R1")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_TRIGGER_BUTTON, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("L2")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_TRIGGER_BUTTON, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("R2")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_STICK, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("L3")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_STICK, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("R3")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.GUIDE, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("PS")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.SHARE, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Mute")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_BUMPER, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("L")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_BUMPER, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("R")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_STICK, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("LS")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_STICK, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("RS")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.GUIDE, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("Home")

        // Axis2D, TouchpadState, XboxControllerFeatures, Rumble/Switch/Trigger commands
        expect(GamepadAxis2D.ZERO.length).toEqual(0f)
        expect(GamepadAxis2D.ZERO.normalized()).toEqual(GamepadAxis2D.ZERO)
        expect(GamepadAxis2D(3f, 4f).lengthSquared).toBeCloseTo(25f, 4)
        expect(GamepadAxis2D(3f, 4f).length).toBeCloseTo(5f, 4)
        expect(GamepadAxis2D(3f, 4f).normalized().x).toBeCloseTo(0.6f, 4)

        val inactiveTouch = TouchpadState(
            finger1 = TouchpadFingerState(active = false, touchId = 1, x = 0.2f, y = 0.3f)
        )
        expect(inactiveTouch.hasAnyTouch).toBe(false)
        expect(inactiveTouch.computeSwipeDelta(TouchpadState(finger1 = TouchpadFingerState(active = true, touchId = 2))))
            .toEqual(GamepadAxis2D.ZERO)

        val xFeatures = XboxControllerFeatures(isSharePressed = true, elitePaddleMask = 0b0101)
        expect(xFeatures.isElitePaddleDown(0)).toBe(false)
        expect(xFeatures.isElitePaddleDown(1)).toBe(true)
        expect(xFeatures.isElitePaddleDown(5)).toBe(false)

        val swClamped = SwitchHdRumbleCommand(
            leftHighFreqHz = 5f,
            leftHighAmp = 2f,
            rightLowFreqHz = 5000f,
            durationMs = -10
        ).clamped()
        expect(swClamped.leftHighFreqHz).toEqual(40f)
        expect(swClamped.leftHighAmp).toEqual(1f)
        expect(swClamped.rightLowFreqHz).toEqual(1252f)
        expect(swClamped.durationMs).toEqual(0)
        expect(SwitchHdRumbleCommand.STOP.durationMs).toEqual(0)

        val xbReq = XboxImpulseRumbleCommand(2f, -1f, 0.5f, 0.25f, 100).toGamepadRumbleRequest()
        expect(xbReq.lowFrequency).toEqual(1f)
        expect(xbReq.highFrequency).toEqual(0f)
        expect(XboxImpulseRumbleCommand.STOP.durationMs).toEqual(0)

        // Manager feature APIs, stationary gyro calibration, handle methods, frame snapshot helpers
        val mgr = GamepadManager()
        mgr.setSyntheticController(
            GamepadFrameSnapshot(
                playerIndex = 0,
                connected = true,
                pressedButtonsMask = GamepadButton.A.bitMask,
                justReleasedButtonsMask = GamepadButton.B.bitMask,
                leftStick = GamepadAxis2D(0.5f, 0.2f),
                rightStick = GamepadAxis2D(-0.5f, -0.2f),
                leftTrigger = 0.4f,
                rightTrigger = 0.6f,
                profile = ControllerHardwareProfile.PLAYSTATION_DUALSENSE
            )
        )
        mgr.poll()
        mgr.calibrateGyroFromStationarySamples(
            0,
            floatArrayOf(0.1f, 0.1f),
            floatArrayOf(-0.1f, -0.1f),
            floatArrayOf(0.2f, 0.2f)
        )
        mgr.setPlayStationLightbarColor(0, 300, -5, 128)
        mgr.setPlayStationPlayerIndicatorLedMask(0, 0x05)
        mgr.setPlayStationMuteLed(0, MuteLedState.BREATHING)
        mgr.setPlayStationAdaptiveTrigger(
            0,
            AdaptiveTriggerSide.BOTH,
            AdaptiveTriggerEffect.ContinuousResistance(0.2f, 0.8f)
        )
        mgr.setSwitchHdRumble(0, swClamped)
        mgr.setSwitchPlayerLeds(0, 0x03)
        mgr.setSwitchHomeLedPattern(0, SwitchHomeLedPattern.SLOW_BREATHE)
        mgr.setSwitchUsePositionalActionButtons(0, false)
        mgr.setXboxImpulseRumble(0, XboxImpulseRumbleCommand(0.5f, 0.5f, 0.2f, 0.3f, 50))
        val handle = mgr.controller(0)
        expect(handle.connected).toBe(true)
        expect(handle.profile).toEqual(ControllerHardwareProfile.PLAYSTATION_DUALSENSE)
        expect(handle.isButtonDown(GamepadButton.A)).toBe(true)
        expect(handle.isButtonJustPressed(GamepadButton.A)).toBe(true)
        expect(handle.snapshot.dpadVector).toEqual(GamepadAxis2D.ZERO)
        expect(handle.snapshot.axisValue(GamepadAxis.LEFT_STICK_Y)).toBeCloseTo(0.2f, 4)
        expect(handle.snapshot.axisValue(GamepadAxis.RIGHT_STICK_X)).toBeCloseTo(-0.5f, 4)
        expect(handle.snapshot.axisValue(GamepadAxis.LEFT_TRIGGER)).toBeCloseTo(0.4f, 4)
        expect(handle.snapshot.axisValue(GamepadAxis.RIGHT_TRIGGER)).toBeCloseTo(0.6f, 4)
        expect(handle.motion.isAvailable).toBe(false)
        mgr.updateSixAxisSample(-1, 0f, 0f, 0f, 0f, 1f, 0f, 0.01f, 10L)
        mgr.setRumble(0, GamepadRumbleRequest(0.5f, 0.5f, 0f, 0f, 50))
        handle.stopRumble()
    }
}
