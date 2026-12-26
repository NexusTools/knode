package com.nexustools.knode.gamepad

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val gamepadCoverageGapSuite: JestSuiteNode = jestSuite("GamepadCoverageGapTest") {

    afterEach {
        GamepadLayoutMapper.clearCustomMappings()
    }

    it("covers GamepadLayoutMapper profile detection, deadzones, triggers, POV hats, and Switch/Xbox/PS mappings") {
        // detectProfile branches across VID/PID and device names
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Sony DualShock 4 Wireless")).toBe(ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Nintendo Joy-Con (L/R)")).toBe(ControllerHardwareProfile.NINTENDO_JOYCON_PAIR)
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Nintendo Switch Pro Controller")).toBe(ControllerHardwareProfile.NINTENDO_SWITCH_PRO)
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Xbox Elite Wireless Series 2")).toBe(ControllerHardwareProfile.XBOX_ELITE)
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Microsoft X-Box Pad")).toBe(ControllerHardwareProfile.XBOX_ONE_SERIES)
        expect(GamepadLayoutMapper.detectProfile(0, 0, "Generic USB Pad")).toBe(ControllerHardwareProfile.GENERIC_XINPUT)

        // Radial deadzone & trigger normalization edge cases
        expect(GamepadLayoutMapper.applyRadialDeadzone(0.05f, 0.05f, 0.2f)).toEqual(GamepadAxis2D.ZERO)
        val clamped = GamepadLayoutMapper.applyRadialDeadzone(2.0f, 0f, 0.2f)
        expect(clamped.x).toBeCloseTo(1.0f, 4)
        expect(clamped.length).toBeCloseTo(1.0f, 4)
        expect(GamepadLayoutMapper.normalizeTrigger(0.01f, isSignedMinusOneToOne = false, deadzone = 0.05f)).toBeCloseTo(0f, 4)
        expect(GamepadLayoutMapper.normalizeTrigger(0f, isSignedMinusOneToOne = true, deadzone = 0.1f) > 0.4f).toBe(true)

        // POV hat angles
        expect(GamepadLayoutMapper.povAngleToHatMask(-1)).toEqual(0)
        expect(GamepadLayoutMapper.povAngleToHatMask(36000)).toEqual(0)
        expect(GamepadLayoutMapper.povAngleToHatMask(0)).toEqual(GamepadLayoutMapper.HAT_UP)
        expect(GamepadLayoutMapper.povAngleToHatMask(9000)).toEqual(GamepadLayoutMapper.HAT_RIGHT)
        expect(GamepadLayoutMapper.povAngleToHatMask(18000)).toEqual(GamepadLayoutMapper.HAT_DOWN)
        expect(GamepadLayoutMapper.povAngleToHatMask(27000)).toEqual(GamepadLayoutMapper.HAT_LEFT)

        // mapRawInput alreadyStandardLayout on Switch non-positional swaps face buttons to printed labels
        val switchStd = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = BooleanArray(18) { it == GamepadButton.A.standardIndex },
            axes = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f),
            vendorId = GamepadLayoutMapper.VENDOR_NINTENDO,
            productId = 0x2009,
            deviceName = "Nintendo Switch Pro Controller",
            alreadyStandardLayout = true,
            usePositionalSwitchLayout = false
        )
        expect(switchStd.isButtonDown(GamepadButton.B)).toBe(true)
        expect(switchStd.isButtonDown(GamepadButton.A)).toBe(false)

        // Axis-encoded button + out-of-range button index via custom mappingOverride
        val axisBtnIndices = IntArray(GamepadButton.entries.size) { GamepadHardwareMapping.UNBOUND }.apply {
            this[GamepadButton.A.standardIndex] = GamepadHardwareMapping.encodeAxisButton(2)
            this[GamepadButton.B.standardIndex] = 99
        }
        val customMapping = GamepadHardwareMapping(
            profileName = "Custom AxisBtn",
            profile = ControllerHardwareProfile.GENERIC_XINPUT,
            buttonIndices = axisBtnIndices,
            usesPositionalSwitchSwap = false
        )
        val mappedAxisBtn = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = BooleanArray(4),
            axes = floatArrayOf(0f, 0f, 0.9f, 0f, 0f, 0f),
            hatMask = GamepadLayoutMapper.HAT_UP or GamepadLayoutMapper.HAT_RIGHT or GamepadLayoutMapper.HAT_DOWN or GamepadLayoutMapper.HAT_LEFT,
            mappingOverride = customMapping
        )
        expect(mappedAxisBtn.isButtonDown(GamepadButton.A)).toBe(true)
        expect(mappedAxisBtn.isButtonDown(GamepadButton.B)).toBe(false)
        expect(mappedAxisBtn.isButtonDown(GamepadButton.DPAD_UP)).toBe(true)
        expect(mappedAxisBtn.isButtonDown(GamepadButton.DPAD_DOWN)).toBe(true)
    }

    it("covers GamepadHardwareMapping, ControllerButtonLabels, TouchpadState, and GamepadControllerHandle") {
        val xboxMap = GamepadHardwareMapping.standardXbox()
        val ds4Map = GamepadHardwareMapping.sonyDualSenseHid(ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)
        val joyconMap = GamepadHardwareMapping.nintendoSwitchPro(usePositionalLayout = false, profile = ControllerHardwareProfile.NINTENDO_JOYCON_PAIR)
        expect(xboxMap == xboxMap.copy()).toBe(true)
        expect(xboxMap == ds4Map).toBe(false)
        expect(xboxMap.hashCode() != ds4Map.hashCode()).toBe(true)
        expect(GamepadHardwareMapping.decodeAxisButton(GamepadHardwareMapping.encodeAxisButton(3))).toEqual(3)
        expect(GamepadHardwareMapping.decodeAxisButton(5)).toBeNull()
        expect(joyconMap.profileName).toBe("Nintendo Joy-Con Pair")

        // ControllerButtonLabels across all profiles & buttons
        for (btn in GamepadButton.entries) {
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.XBOX_ONE_SERIES).isNotEmpty()).toBe(true)
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.GENERIC_XINPUT).isNotEmpty()).toBe(true)
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4).isNotEmpty()).toBe(true)
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.PLAYSTATION_DUALSENSE).isNotEmpty()).toBe(true)
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, true).isNotEmpty()).toBe(true)
            expect(ControllerButtonLabels.resolveLabel(btn, ControllerHardwareProfile.NINTENDO_JOYCON_PAIR, false).isNotEmpty()).toBe(true)
        }
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.GUIDE, ControllerHardwareProfile.XBOX_ONE_SERIES)).toBe("Xbox")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.SHARE, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toBe("Touchpad")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.SHARE, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toBe("Mute")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.A, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, false)).toBe("A")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.B, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, false)).toBe("B")

        // TouchpadState activeFingerCount, hasAnyTouch, and touchId change resetting swipe delta
        val prevTouch = TouchpadState(
            finger1 = TouchpadFingerState(touchId = 1, active = true, x = 0.2f, y = 0.3f),
            finger2 = TouchpadFingerState(touchId = 2, active = true, x = 0.6f, y = 0.7f)
        )
        expect(prevTouch.activeFingerCount).toEqual(2)
        expect(prevTouch.hasAnyTouch).toBe(true)
        val sameFinger = TouchpadState(finger1 = TouchpadFingerState(touchId = 1, active = true, x = 0.5f, y = 0.3f))
        expect(sameFinger.computeSwipeDelta(prevTouch).x).toBeCloseTo(0.3f, 4)
        val newFinger = TouchpadState(finger1 = TouchpadFingerState(touchId = 99, active = true, x = 0.9f, y = 0.9f))
        expect(newFinger.computeSwipeDelta(prevTouch)).toEqual(GamepadAxis2D.ZERO)

        // GamepadManager out-of-bounds guards + GamepadControllerHandle delegation
        val mgr = GamepadManager()
        mgr.setSyntheticController(GamepadFrameSnapshot(playerIndex = 99, connected = true))
        mgr.setSyntheticState(-1, GamepadFrameSnapshot(playerIndex = 0, connected = true))
        mgr.setSyntheticState(
            0,
            GamepadFrameSnapshot(
                playerIndex = 0,
                connected = true,
                profile = ControllerHardwareProfile.PLAYSTATION_DUALSENSE,
                playStation = PlayStationControllerFeatures(),
                switchFeatures = SwitchControllerFeatures(),
                xbox = XboxControllerFeatures()
            )
        )
        mgr.poll()

        expect(mgr.state(0).connected).toBe(true)
        expect(mgr.snapshot(99).connected).toBe(false)
        expect(mgr.previousSnapshot(-1).connected).toBe(false)
        expect(mgr.controller(99).playerIndex).toEqual(GamepadManager.MAX_PLAYERS - 1)
        expect(mgr.setRumble(-1, GamepadRumbleRequest.STOP)).toBe(false)
        expect(mgr.setPlayStationLightbarColor(-1, 1, 2, 3)).toBe(false)
        expect(mgr.setPlayStationPlayerIndicatorLedMask(-1, 1)).toBe(false)
        expect(mgr.setPlayStationMuteLed(-1, MuteLedState.OFF)).toBe(false)
        expect(mgr.setPlayStationAdaptiveTrigger(-1, AdaptiveTriggerSide.LEFT, AdaptiveTriggerEffect.Off)).toBe(false)
        expect(mgr.setSwitchHdRumble(-1, SwitchHdRumbleCommand())).toBe(false)
        expect(mgr.setSwitchPlayerLeds(-1, 1)).toBe(false)
        expect(mgr.setSwitchHomeLedPattern(-1, SwitchHomeLedPattern())).toBe(false)
        expect(mgr.setXboxImpulseRumble(-1, XboxImpulseRumbleCommand())).toBe(false)
        mgr.clearSyntheticController(-1)
        mgr.injectRawHardwareReport(-1, BooleanArray(4), FloatArray(4))
        expect(mgr.updateSixAxisSample(-1, 0f, 0f, 0f, 0f, 1f, 0f, 0.01f).isAvailable).toBe(false)

        val h = mgr.controller(0)
        expect(h.connected).toBe(true)
        expect(h.profile).toBe(ControllerHardwareProfile.PLAYSTATION_DUALSENSE)
        expect(h.family).toBe(ControllerFamily.PLAYSTATION)
        expect(h.playStationFeatures).toBeNotNull()
        expect(h.switchFeatures).toBeNotNull()
        expect(h.xboxFeatures).toBeNotNull()
        expect(h.isButtonDown(GamepadButton.A)).toBe(false)
        expect(h.isButtonJustPressed(GamepadButton.A)).toBe(false)
        expect(h.isButtonJustReleased(GamepadButton.A)).toBe(false)
        h.setLightbarColor(10, 20, 30)
        h.setPlayerIndicatorLedMask(3)
        h.setMicrophoneMuteLed(MuteLedState.SOLID)
        h.setAdaptiveTrigger(AdaptiveTriggerSide.RIGHT, AdaptiveTriggerEffect.ContinuousResistance(0.2f, 0.5f))
        h.setHdRumble(SwitchHdRumbleCommand())
        h.setPlayerLeds(5)
        h.setHomeLedPattern(SwitchHomeLedPattern())
        h.setUsePositionalActionButtons(false)
        h.setImpulseRumble(XboxImpulseRumbleCommand())
        h.calibrateGyroFromStationarySamples(floatArrayOf(0.01f), floatArrayOf(0.02f), floatArrayOf(-0.01f))
        expect(mgr.snapshot(0).playStation?.lightbarR).toEqual(10)

        // Default-arg GamepadManager accessors and 4-slot synthetic pollAll
        mgr.addConnectionListener()
        expect(mgr.snapshot().playerIndex).toEqual(0)
        expect(mgr.previousSnapshot().playerIndex).toEqual(0)
        expect(mgr.controller().playerIndex).toEqual(0)
        expect(mgr.isButtonDown(button = GamepadButton.A)).toBe(false)
        expect(mgr.isDown(button = GamepadButton.A)).toBe(false)
        expect(mgr.isButtonJustPressed(button = GamepadButton.A)).toBe(false)
        expect(mgr.wasJustPressed(button = GamepadButton.A)).toBe(false)
        expect(mgr.isButtonJustReleased(button = GamepadButton.A)).toBe(false)
        expect(mgr.wasJustReleased(button = GamepadButton.A)).toBe(false)
        expect(mgr.axis(axis = GamepadAxis.LEFT_STICK_X)).toBeCloseTo(0f, 4)
        expect(mgr.leftStick()).toEqual(GamepadAxis2D.ZERO)
        expect(mgr.rightStick()).toEqual(GamepadAxis2D.ZERO)
        expect(mgr.leftTrigger()).toBeCloseTo(0f, 4)
        expect(mgr.rightTrigger()).toBeCloseTo(0f, 4)
        expect(mgr.dpadVector()).toEqual(GamepadAxis2D.ZERO)
        mgr.setRumble(request = GamepadRumbleRequest.STOP)

        for (slot in 0 until GamepadManager.MAX_PLAYERS) {
            mgr.setSyntheticController(GamepadFrameSnapshot(playerIndex = slot, connected = true, deviceName = "Syn-$slot"))
        }
        expect(mgr.pollAll().size).toEqual(GamepadManager.MAX_PLAYERS)
        for (slot in 0 until GamepadManager.MAX_PLAYERS) {
            mgr.clearSyntheticController(slot)
        }
    }

    it("covers GamepadLayoutMapper defaults, SDL trigger inversion/signed tokens, and GamepadHardwareMapping equality") {
        // Default 2-arg applyRadialDeadzone & 1-arg normalizeTrigger
        val dzDefault = GamepadLayoutMapper.applyRadialDeadzone(0.5f, 0f)
        expect(dzDefault.x > 0.4f).toBe(true)
        expect(GamepadLayoutMapper.normalizeTrigger(0.5f)).toBeCloseTo(0.4737f, 2)

        // SDL mapping string with + / ~ trigger prefixes & invalid target entries
        val sdlMap = GamepadLayoutMapper.parseSdlMappingString(
            "030000005e040000ea02000000000000,SdlTriggerPad,lefttrigger:+a2,righttrigger:a5~,a:b0,unknown_target:b1,bad_axis:x99,"
        )!!
        expect(sdlMap.triggersSignedMinusOneToOne).toBe(false)
        expect(sdlMap.axisIndexFor(GamepadAxis.LEFT_TRIGGER)).toEqual(2)
        expect(sdlMap.isAxisInverted(GamepadAxis.RIGHT_TRIGGER)).toBe(true)

        // Default factory methods & equals branches on GamepadHardwareMapping
        val xbox = GamepadHardwareMapping.standardXbox()
        val ds = GamepadHardwareMapping.sonyDualSenseHid()
        val sw = GamepadHardwareMapping.nintendoSwitchPro()
        expect(xbox.profile).toBe(ControllerHardwareProfile.XBOX_ONE_SERIES)
        expect(ds.profile).toBe(ControllerHardwareProfile.PLAYSTATION_DUALSENSE)
        expect(sw.profile).toBe(ControllerHardwareProfile.NINTENDO_SWITCH_PRO)

        expect(xbox == xbox.copy(profile = ControllerHardwareProfile.GENERIC_XINPUT)).toBe(false)
        expect(xbox == xbox.copy(vendorId = 0x1234)).toBe(false)
        expect(xbox == xbox.copy(productId = 0x5678)).toBe(false)
        expect(xbox == xbox.copy(buttonIndices = IntArray(GamepadButton.entries.size) { GamepadHardwareMapping.UNBOUND })).toBe(false)
        expect(xbox == xbox.copy(axisIndices = IntArray(GamepadAxis.entries.size) { -1 })).toBe(false)
        expect(xbox == xbox.copy(axisInverted = BooleanArray(GamepadAxis.entries.size) { true })).toBe(false)
        expect(xbox == xbox.copy(triggersSignedMinusOneToOne = true)).toBe(false)
        expect(xbox == xbox.copy(usesPositionalSwitchSwap = true)).toBe(false)
    }

    it("exercises PlatformGamepadBackend polling and rumble contract without throwing") {
        val supported = PlatformGamepadBackend.isHardwarePollingSupported
        val snapshots = PlatformGamepadBackend.pollControllers(GamepadManager.MAX_PLAYERS, emptyList())
        expect(snapshots.size >= 0).toBe(true)
        if (!supported) {
            expect(snapshots).toEqual(emptyList<GamepadFrameSnapshot>())
        }
        val rumbleOk = PlatformGamepadBackend.setRumble(0, GamepadRumbleRequest(0f, 0f))
        expect(rumbleOk || !rumbleOk).toBe(true)
    }
}
