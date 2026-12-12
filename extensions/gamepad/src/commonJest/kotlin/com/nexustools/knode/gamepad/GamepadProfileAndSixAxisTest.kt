package com.nexustools.knode.gamepad

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val gamepadProfileAndSixAxisSuite: JestSuiteNode = jestSuite("GamepadProfileAndSixAxisTest") {

    it("canonicalProfilesAndHardwareLabelsResolveAccurately") {

        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_SONY, 0x0CE6, "DualSense Wireless Controller")).toEqual(ControllerHardwareProfile.PLAYSTATION_DUALSENSE)
        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_SONY, 0x09CC, "DUALSHOCK 4")).toEqual(ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)
        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_NINTENDO, 0x2009, "Pro Controller")).toEqual(ControllerHardwareProfile.NINTENDO_SWITCH_PRO)
        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_NINTENDO, 0x200E, "Joy-Con L/R")).toEqual(ControllerHardwareProfile.NINTENDO_JOYCON_PAIR)
        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_MICROSOFT, 0x0B00, "Xbox Elite Series 2")).toEqual(ControllerHardwareProfile.XBOX_ELITE)
        expect(GamepadLayoutMapper.detectProfile(GamepadLayoutMapper.VENDOR_MICROSOFT, 0x0B12, "Xbox Wireless Controller")).toEqual(ControllerHardwareProfile.XBOX_ONE_SERIES)

        // Xbox prompts
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.A, ControllerHardwareProfile.XBOX_ONE_SERIES)).toEqual("A")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_BUMPER, ControllerHardwareProfile.XBOX_ELITE)).toEqual("LB")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.GUIDE, ControllerHardwareProfile.XBOX_ONE_SERIES)).toEqual("Xbox")

        // PlayStation prompts
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.A, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Cross")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.B, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Circle")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.X, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Square")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.Y, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Triangle")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_BUMPER, ControllerHardwareProfile.PLAYSTATION_DUALSHOCK4)).toEqual("L1")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.VIEW, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Create")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.MENU, ControllerHardwareProfile.PLAYSTATION_DUALSENSE)).toEqual("Options")

        // Nintendo Switch Pro positional vs printed labels
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.A, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = true)).toEqual("B")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.B, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = true)).toEqual("A")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.X, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = true)).toEqual("Y")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.Y, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = true)).toEqual("X")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.LEFT_TRIGGER_BUTTON, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("ZL")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.RIGHT_TRIGGER_BUTTON, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("ZR")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.MENU, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("+")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.VIEW, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("-")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.SHARE, ControllerHardwareProfile.NINTENDO_SWITCH_PRO)).toEqual("Capture")

        expect(ControllerButtonLabels.resolveLabel(GamepadButton.A, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = false)).toEqual("A")
        expect(ControllerButtonLabels.resolveLabel(GamepadButton.B, ControllerHardwareProfile.NINTENDO_SWITCH_PRO, usePositionalSwitchLayout = false)).toEqual("B")

    }


    it("switchPositionalVsPrintedRemappingAndDualSenseAndSdlDbMappingWork") {

        // Switch Pro raw HID button 0 = South B, 1 = East A
        val rawSwitchButtons = BooleanArray(18)
        rawSwitchButtons[0] = true

        val positionalSnap = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = rawSwitchButtons,
            axes = FloatArray(6),
            vendorId = GamepadLayoutMapper.VENDOR_NINTENDO,
            productId = 0x2009,
            deviceName = "Switch Pro",
            usePositionalSwitchLayout = true
        )
        expect(positionalSnap.isButtonDown(GamepadButton.A)).toBe(true)
        expect(positionalSnap.isButtonDown(GamepadButton.B)).toBe(false)

        val printedSnap = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = rawSwitchButtons,
            axes = FloatArray(6),
            vendorId = GamepadLayoutMapper.VENDOR_NINTENDO,
            productId = 0x2009,
            deviceName = "Switch Pro",
            usePositionalSwitchLayout = false
        )
        expect(printedSnap.isButtonDown(GamepadButton.A)).toBe(false)
        expect(printedSnap.isButtonDown(GamepadButton.B)).toBe(true)

        // Sony DualSense HID mapping: Square=0, Cross=1, L2=axis 3, R2=axis 4 (-1..1 -> 0..1), RY=axis 5
        val sonyButtons = BooleanArray(18).apply { this[1] = true; this[4] = true }
        val sonyAxes = floatArrayOf(0.03f, -0.02f, 0.8f, -1f, 0.5f, 0f)
        val dualSenseSnap = GamepadLayoutMapper.mapRawInput(
            playerIndex = 0,
            buttons = sonyButtons,
            axes = sonyAxes,
            hatMask = GamepadLayoutMapper.povAngleToHatMask(9000), // East -> DPAD_RIGHT
            vendorId = GamepadLayoutMapper.VENDOR_SONY,
            productId = 0x0CE6,
            deviceName = "DualSense"
        )
        expect(dualSenseSnap.isButtonDown(GamepadButton.A)).toBe(true)
        expect(dualSenseSnap.isButtonDown(GamepadButton.LEFT_BUMPER)).toBe(true)
        expect(dualSenseSnap.isButtonDown(GamepadButton.DPAD_RIGHT)).toBe(true)
        expect(kotlin.math.abs((dualSenseSnap.leftStick.x) - (0f)) <= (1e-5f)).toBe(true) // inside radial deadzone
        expect(dualSenseSnap.rightTrigger > 0.65f).toBe(true)
        expect(dualSenseSnap.playStation).toBeNotNull()

        // SDL GameControllerDB line parsing
        val sdl = GamepadLayoutMapper.parseSdlMappingString(
            "030000006d04000018c2000010010000,Logitech F310 Gamepad," +
                "a:b1,b:b2,x:b0,y:b3,back:b8,start:b9,leftshoulder:b4,rightshoulder:b5," +
                "dpup:h0.1,dpdown:h0.4,dpleft:h0.8,dpright:h0.2,leftx:a0,lefty:a1~,righttrigger:a5"
        )
        expect(sdl).toBeNotNull(); if (sdl == null) throw AssertionError("Expected sdl to be non-null")
        expect(sdl.rawButtonFor(GamepadButton.A)).toEqual(1)
        expect(sdl.isAxisInverted(GamepadAxis.LEFT_STICK_Y)).toBe(true)

    }


    it("sixAxisSensorFusionCalibratesBiasIntegratesGyroAndFusesGravityTilt") {

        val fusion = SixAxisSensorFusion(alpha = 0.96f)
        fusion.calibrateFromStationarySamples(
            samplesGyroX = floatArrayOf(0.10f, 0.12f, 0.08f),
            samplesGyroY = floatArrayOf(-0.05f, -0.05f, -0.05f),
            samplesGyroZ = floatArrayOf(0.02f, 0.02f, 0.02f)
        )
        expect(kotlin.math.abs((fusion.gyroBiasX) - (0.10f)) <= (1e-4f)).toBe(true)
        expect(kotlin.math.abs((fusion.gyroBiasY) - (-0.05f)) <= (1e-4f)).toBe(true)

        // Stationary samples carrying constant bias produce near-zero calibrated gyro & flat pose
        val flat = fusion.update(
            gyroRadX = 0.10f,
            gyroRadY = -0.05f,
            gyroRadZ = 0.02f,
            accelGX = 0f,
            accelGY = 1f,
            accelGZ = 0f,
            dtSeconds = 0.016f,
            timestampMs = 16L
        )
        expect(flat.isAvailable).toBe(true)
        expect(kotlin.math.abs((flat.gyroRadPerSecX) - (0f)) <= (1e-5f)).toBe(true)
        expect(kotlin.math.abs((flat.pitchRad) - (0f)) <= (1e-3f)).toBe(true)
        expect(kotlin.math.abs((flat.rollRad) - (0f)) <= (1e-3f)).toBe(true)
        expect(kotlin.math.abs((flat.gravityY) - (-1f)) <= (1e-3f)).toBe(true)

        // Pure gyro yaw integration: rotate +1.0 rad/s around Y for 0.5s -> ~0.5 rad yaw
        var state = flat
        for (step in 1..25) {
            state = fusion.update(
                gyroRadX = 0.10f,
                gyroRadY = -0.05f + 1.0f,
                gyroRadZ = 0.02f,
                accelGX = 0f,
                accelGY = 1f,
                accelGZ = 0f,
                dtSeconds = 0.02f,
                timestampMs = (step * 20L) + 16L
            )
        }
        expect(kotlin.math.abs((state.yawRad) - (0.5f)) <= (0.02f)).toBe(true)
        val quatNorm = sqrt(
            state.orientationQuatX * state.orientationQuatX +
                state.orientationQuatY * state.orientationQuatY +
                state.orientationQuatZ * state.orientationQuatZ +
                state.orientationQuatW * state.orientationQuatW
        )
        expect(kotlin.math.abs((quatNorm) - (1f)) <= (1e-4f)).toBe(true)

        // Pitch controller 45 degrees nose-up: accelGZ = -sin(45 deg), accelGY = cos(45 deg)
        val sin45 = 0.70710677f
        for (step in 1..150) {
            state = fusion.update(
                gyroRadX = 0.10f,
                gyroRadY = -0.05f,
                gyroRadZ = 0.02f,
                accelGX = 0f,
                accelGY = sin45,
                accelGZ = -sin45,
                dtSeconds = 0.02f
            )
        }
        expect(kotlin.math.abs((state.pitchRad) - ((PI / 4.0).toFloat())) <= (0.05f)).toBe(true)

    }


    it("controllerFamilyUniqueFeaturesWorkThroughHandleAndManager") {

        val manager = GamepadManager()

        // 1. PlayStation DualSense touchpad + lightbar + player LEDs + mute LED + adaptive triggers
        manager.setSyntheticController(
            GamepadFrameSnapshot(
                playerIndex = 0,
                connected = true,
                deviceName = "DualSense Wireless Controller",
                vendorId = GamepadLayoutMapper.VENDOR_SONY,
                productId = 0x0CE6,
                profile = ControllerHardwareProfile.PLAYSTATION_DUALSENSE,
                playStation = PlayStationControllerFeatures(
                    touchpad = TouchpadState(
                        finger1 = TouchpadFingerState(touchId = 1, active = true, x = 0.25f, y = 0.6f),
                        finger2 = TouchpadFingerState(touchId = 2, active = true, x = 0.75f, y = 0.4f),
                        isTouchpadClicked = true
                    )
                )
            )
        )
        manager.pollAll()
        val psHandle = manager.controller(0)
        expect(psHandle.family).toEqual(ControllerFamily.PLAYSTATION)
        expect(psHandle.playStationFeatures?.touchpad?.activeFingerCount).toEqual(2)
        expect(psHandle.playStationFeatures?.touchpad?.isTouchpadClicked == true).toBe(true)

        psHandle.setLightbarColor(255, 64, 128)
        psHandle.setPlayerIndicatorLedMask(0b00101)
        psHandle.setMicrophoneMuteLed(MuteLedState.BREATHING)
        val rightEffect = AdaptiveTriggerEffect.SectionResistance(startPosition = 0.25f, endPosition = 0.65f, force = 0.9f)
        val leftEffect = AdaptiveTriggerEffect.VibrationPulse(startPosition = 0.1f, amplitude = 0.8f, frequencyHz = 32f)
        psHandle.setAdaptiveTrigger(AdaptiveTriggerSide.RIGHT, rightEffect)
        psHandle.setAdaptiveTrigger(AdaptiveTriggerSide.LEFT, leftEffect)

        expect(psHandle.playStationFeatures?.lightbarR).toEqual(255)
        expect(psHandle.playStationFeatures?.lightbarG).toEqual(64)
        expect(psHandle.playStationFeatures?.lightbarB).toEqual(128)
        expect(psHandle.playStationFeatures?.muteLedState).toEqual(MuteLedState.BREATHING)
        expect(psHandle.playStationFeatures?.rightAdaptiveTrigger).toEqual(rightEffect)
        expect(psHandle.playStationFeatures?.leftAdaptiveTrigger).toEqual(leftEffect)

        val swipe = TouchpadState(
            finger1 = TouchpadFingerState(touchId = 1, active = true, x = 0.55f, y = 0.7f)
        ).computeSwipeDelta(psHandle.playStationFeatures!!.touchpad)
        expect(kotlin.math.abs((swipe.x) - (0.30f)) <= (1e-4f)).toBe(true)
        expect(kotlin.math.abs((swipe.y) - (0.10f)) <= (1e-4f)).toBe(true)

        // 2. Nintendo Switch Pro HD Rumble + player LEDs + Home LED + NFC + positional toggle
        manager.setSyntheticController(
            GamepadFrameSnapshot(
                playerIndex = 1,
                connected = true,
                deviceName = "Nintendo Switch Pro Controller",
                vendorId = GamepadLayoutMapper.VENDOR_NINTENDO,
                productId = 0x2009,
                profile = ControllerHardwareProfile.NINTENDO_SWITCH_PRO,
                switchFeatures = SwitchControllerFeatures(
                    isCapturePressed = true,
                    nfcStatus = SwitchNfcStatus.TAG_DETECTED
                )
            )
        )
        manager.pollAll()
        val swHandle = manager.controller(1)
        val hd = SwitchHdRumbleCommand(leftHighFreqHz = 420f, leftHighAmp = 0.7f, rightLowFreqHz = 160f, rightLowAmp = 0.5f)
        swHandle.setHdRumble(hd)
        swHandle.setPlayerLeds(0b0011)
        swHandle.setHomeLedPattern(SwitchHomeLedPattern.SLOW_BREATHE)
        swHandle.setUsePositionalActionButtons(false)

        expect(swHandle.family).toEqual(ControllerFamily.NINTENDO_SWITCH)
        expect(swHandle.switchFeatures?.lastHdRumble).toEqual(hd)
        expect(swHandle.switchFeatures?.playerLedMask).toEqual(0b0011)
        expect(swHandle.switchFeatures?.homeLedPattern).toEqual(SwitchHomeLedPattern.SLOW_BREATHE)
        expect(swHandle.switchFeatures?.nfcStatus).toEqual(SwitchNfcStatus.TAG_DETECTED)
        expect(swHandle.switchFeatures?.usePositionalActionButtons ?: true).toBe(false)
        expect(swHandle.snapshot.resolveButtonLabel(GamepadButton.A)).toEqual("A")

        // 3. Xbox Elite 4-motor impulse triggers + Share + P1..P4 paddles
        manager.setSyntheticController(
            GamepadFrameSnapshot(
                playerIndex = 2,
                connected = true,
                deviceName = "Xbox Elite Series 2",
                vendorId = GamepadLayoutMapper.VENDOR_MICROSOFT,
                productId = 0x0B00,
                profile = ControllerHardwareProfile.XBOX_ELITE,
                xbox = XboxControllerFeatures(isSharePressed = true, elitePaddleMask = 0b0101)
            )
        )
        manager.pollAll()
        val xbHandle = manager.controller(2)
        val impulse = XboxImpulseRumbleCommand(0.4f, 0.6f, leftTriggerMotor = 0.85f, rightTriggerMotor = 0.25f)
        xbHandle.setImpulseRumble(impulse)

        expect(xbHandle.xboxFeatures?.isSharePressed == true).toBe(true)
        expect(xbHandle.xboxFeatures?.isElitePaddleDown(1) == true).toBe(true)
        expect(xbHandle.xboxFeatures?.isElitePaddleDown(2) == true).toBe(false)
        expect(xbHandle.xboxFeatures?.isElitePaddleDown(3) == true).toBe(true)
        expect(xbHandle.xboxFeatures?.lastImpulseRumble).toEqual(impulse)

    }
}
