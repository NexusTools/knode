package com.nexustools.knode.gamepad

import android.view.KeyEvent
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val androidGamepadInputBridgeSuite: JestSuiteNode = jestSuite("AndroidGamepadInputBridgeTest") {

    it("maps Android KeyEvent down/up codes and MotionEvent null handling safely") {
        expect(AndroidGamepadInputBridge.onKeyDown(KeyEvent.KEYCODE_BUTTON_A, null)).toBe(false)
        expect(AndroidGamepadInputBridge.onKeyUp(KeyEvent.KEYCODE_BUTTON_A, null)).toBe(false)
        expect(AndroidGamepadInputBridge.onGenericMotionEvent(null)).toBe(false)

        val mappedCodes = listOf(
            KeyEvent.KEYCODE_BUTTON_A to GamepadButton.A.standardIndex,
            KeyEvent.KEYCODE_BUTTON_B to GamepadButton.B.standardIndex,
            KeyEvent.KEYCODE_BUTTON_X to GamepadButton.X.standardIndex,
            KeyEvent.KEYCODE_BUTTON_Y to GamepadButton.Y.standardIndex,
            KeyEvent.KEYCODE_BUTTON_L1 to GamepadButton.LEFT_BUMPER.standardIndex,
            KeyEvent.KEYCODE_BUTTON_R1 to GamepadButton.RIGHT_BUMPER.standardIndex,
            KeyEvent.KEYCODE_BUTTON_L2 to GamepadButton.LEFT_TRIGGER_BUTTON.standardIndex,
            KeyEvent.KEYCODE_BUTTON_R2 to GamepadButton.RIGHT_TRIGGER_BUTTON.standardIndex,
            KeyEvent.KEYCODE_BUTTON_SELECT to GamepadButton.VIEW.standardIndex,
            KeyEvent.KEYCODE_BUTTON_START to GamepadButton.MENU.standardIndex,
            KeyEvent.KEYCODE_BUTTON_THUMBL to GamepadButton.LEFT_STICK.standardIndex,
            KeyEvent.KEYCODE_BUTTON_THUMBR to GamepadButton.RIGHT_STICK.standardIndex,
            KeyEvent.KEYCODE_DPAD_UP to GamepadButton.DPAD_UP.standardIndex,
            KeyEvent.KEYCODE_DPAD_DOWN to GamepadButton.DPAD_DOWN.standardIndex,
            KeyEvent.KEYCODE_DPAD_LEFT to GamepadButton.DPAD_LEFT.standardIndex,
            KeyEvent.KEYCODE_DPAD_RIGHT to GamepadButton.DPAD_RIGHT.standardIndex,
            KeyEvent.KEYCODE_BUTTON_MODE to GamepadButton.GUIDE.standardIndex,
            KeyEvent.KEYCODE_MEDIA_RECORD to GamepadButton.SHARE.standardIndex,
            KeyEvent.KEYCODE_SYSRQ to GamepadButton.SHARE.standardIndex
        )

        for ((keyCode, standardIdx) in mappedCodes) {
            val downEvent = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
            val upEvent = KeyEvent(KeyEvent.ACTION_UP, keyCode)
            val cap = AndroidGamepadInputBridge.captureForDevice(downEvent.deviceId)
            expect(AndroidGamepadInputBridge.onKeyDown(keyCode, downEvent)).toBe(true)
            expect(cap.buttons[standardIdx]).toBe(true)
            expect(AndroidGamepadInputBridge.onKeyUp(keyCode, upEvent)).toBe(true)
            expect(cap.buttons[standardIdx]).toBe(false)
        }

        val unknownEvent = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_UNKNOWN)
        expect(AndroidGamepadInputBridge.onKeyDown(KeyEvent.KEYCODE_UNKNOWN, unknownEvent)).toBe(false)
        expect(AndroidGamepadInputBridge.onKeyUp(KeyEvent.KEYCODE_UNKNOWN, unknownEvent)).toBe(false)
        expect(PlatformGamepadBackend.pollControllers(4, emptyList())).toEqual(emptyList<GamepadFrameSnapshot>())
    }
}
