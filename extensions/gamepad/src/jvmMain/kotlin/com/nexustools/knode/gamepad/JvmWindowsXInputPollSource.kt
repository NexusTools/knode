package com.nexustools.knode.gamepad

import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JVM Windows (`jvmMain`) [JvmGamepadPollSource] binding `xinput1_4.dll` / `xinput1_3.dll` /
 * `xinput9_1_0.dll` (`XInputGetState` and `XInputSetState`) via JDK 22+ `java.lang.foreign` FFM.
 */
internal class JvmWindowsXInputPollSource : JvmGamepadPollSource {
    private class Bridge(
        val arenaOfConfinedMethod: Method,
        val arenaAllocateBytesMethod: Method,
        val arenaCloseMethod: Method,
        val segGetByteMethod: Method,
        val segGetShortMethod: Method,
        val segSetShortMethod: Method,
        val javaByteLayout: Any,
        val javaShortLayout: Any,
        val xinputGetStateFn: MethodHandle,
        val xinputSetStateFn: MethodHandle?
    )

    private val isWindowsOs: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private val bridge: Bridge? by lazy {
        if (isWindowsOs) initBridgeOrNull() else null
    }

    val isAvailable: Boolean
        get() = bridge != null

    override fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>,
        outByPlayerIndex: MutableMap<Int, GamepadFrameSnapshot>
    ) {
        val b = bridge ?: return
        val arena = b.arenaOfConfinedMethod.invoke(null)
        try {
            val stateBuf = b.arenaAllocateBytesMethod.invoke(arena, b.javaByteLayout, 16L)
            val rawBytes = ByteArray(16)
            for (slot in 0 until minOf(4, maxPlayers)) {
                if (slot in outByPlayerIndex) continue
                val rc = b.xinputGetStateFn.invokeWithArguments(slot, stateBuf) as Int
                if (rc != 0) continue

                for (i in 0 until 16) {
                    rawBytes[i] = b.segGetByteMethod.invoke(stateBuf, b.javaByteLayout, i.toLong()) as Byte
                }
                val prev = previousSnapshots.firstOrNull { it.playerIndex == slot }
                outByPlayerIndex[slot] = decodeXInputStateBytes(slot, rawBytes, prev?.xbox)
            }
        } finally {
            b.arenaCloseMethod.invoke(arena)
        }
    }

    fun setRumble(playerIndex: Int, request: GamepadRumbleRequest): Boolean {
        if (playerIndex !in 0..3) return false
        val b = bridge ?: return false
        val setFn = b.xinputSetStateFn ?: return false
        val clamped = request.clamped()
        val left = (clamped.lowFrequency * 65535f).toInt().coerceIn(0, 65535).toShort()
        val right = (clamped.highFrequency * 65535f).toInt().coerceIn(0, 65535).toShort()

        val arena = b.arenaOfConfinedMethod.invoke(null)
        try {
            val vibBuf = b.arenaAllocateBytesMethod.invoke(arena, b.javaShortLayout, 2L)
            b.segSetShortMethod.invoke(vibBuf, b.javaShortLayout, 0L, left)
            b.segSetShortMethod.invoke(vibBuf, b.javaShortLayout, 2L, right)
            val rc = setFn.invokeWithArguments(playerIndex, vibBuf) as Int
            return rc == 0
        } finally {
            b.arenaCloseMethod.invoke(arena)
        }
    }

    private fun initBridgeOrNull(): Bridge? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val ofShortClass = Class.forName("java.lang.foreign.ValueLayout\$OfShort")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val arenaOfAutoMethod = arenaClass.getMethod("ofAuto")
            val globalArena = arenaOfAutoMethod.invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val xinputLookup = listOf("xinput1_4", "xinput1_3", "xinput9_1_0").firstNotNullOfOrNull { libName ->
                try {
                    libraryLookupMethod.invoke(null, libName, globalArena)
                } catch (_: InvocationTargetException) {
                    null
                }
            } ?: return null

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaShort = valueLayoutClass.getField("JAVA_SHORT").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)

            fun downcallOrNull(name: String, ret: Any, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(xinputLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val symbol = opt.get()
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) {
                    ReflectArray.set(argArray, i, args[i])
                }
                val descriptor = fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, symbol, descriptor, noOptions) as MethodHandle
            }

            val getState = downcallOrNull("XInputGetState", javaInt, javaInt, addressLayout) ?: return null
            val setState = downcallOrNull("XInputSetState", javaInt, javaInt, addressLayout)

            Bridge(
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateBytesMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segGetShortMethod = segClass.getMethod("get", ofShortClass, Long::class.javaPrimitiveType),
                segSetShortMethod = segClass.getMethod("set", ofShortClass, Long::class.javaPrimitiveType, Short::class.javaPrimitiveType),
                javaByteLayout = javaByte,
                javaShortLayout = javaShort,
                xinputGetStateFn = getState,
                xinputSetStateFn = setState
            )
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: NoSuchMethodException) {
            null
        } catch (_: NoSuchFieldException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (e: InvocationTargetException) {
            val cause = e.cause
            if (cause is IllegalCallerException ||
                cause is IllegalArgumentException ||
                cause is SecurityException ||
                cause is UnsupportedOperationException ||
                cause is LinkageError
            ) {
                null
            } else {
                throw e
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }

    internal companion object {
        fun decodeXInputStateBytes(
            slot: Int,
            stateBuf: ByteArray,
            previousXboxFeatures: XboxControllerFeatures? = null
        ): GamepadFrameSnapshot {
            val wButtons = ((stateBuf[5].toInt() and 0xFF) shl 8) or (stateBuf[4].toInt() and 0xFF)
            val lt = (stateBuf[6].toInt() and 0xFF) / 255f
            val rt = (stateBuf[7].toInt() and 0xFF) / 255f
            val lx = readLeShort(stateBuf, 8) / 32767f
            val ly = readLeShort(stateBuf, 10) / 32767f
            val rx = readLeShort(stateBuf, 12) / 32767f
            val ry = readLeShort(stateBuf, 14) / 32767f

            val buttons = BooleanArray(GamepadButton.STANDARD_BUTTON_COUNT)
            buttons[GamepadButton.DPAD_UP.standardIndex] = (wButtons and 0x0001) != 0
            buttons[GamepadButton.DPAD_DOWN.standardIndex] = (wButtons and 0x0002) != 0
            buttons[GamepadButton.DPAD_LEFT.standardIndex] = (wButtons and 0x0004) != 0
            buttons[GamepadButton.DPAD_RIGHT.standardIndex] = (wButtons and 0x0008) != 0
            buttons[GamepadButton.MENU.standardIndex] = (wButtons and 0x0010) != 0
            buttons[GamepadButton.VIEW.standardIndex] = (wButtons and 0x0020) != 0
            buttons[GamepadButton.LEFT_STICK.standardIndex] = (wButtons and 0x0040) != 0
            buttons[GamepadButton.RIGHT_STICK.standardIndex] = (wButtons and 0x0080) != 0
            buttons[GamepadButton.LEFT_BUMPER.standardIndex] = (wButtons and 0x0100) != 0
            buttons[GamepadButton.RIGHT_BUMPER.standardIndex] = (wButtons and 0x0200) != 0
            buttons[GamepadButton.GUIDE.standardIndex] = (wButtons and 0x0400) != 0
            buttons[GamepadButton.A.standardIndex] = (wButtons and 0x1000) != 0
            buttons[GamepadButton.B.standardIndex] = (wButtons and 0x2000) != 0
            buttons[GamepadButton.X.standardIndex] = (wButtons and 0x4000) != 0
            buttons[GamepadButton.Y.standardIndex] = (wButtons and 0x8000) != 0

            return GamepadLayoutMapper.mapRawInput(
                playerIndex = slot,
                buttons = buttons,
                axes = floatArrayOf(lx, ly, rx, ry, lt, rt),
                vendorId = GamepadLayoutMapper.VENDOR_MICROSOFT,
                productId = 0x0B12,
                deviceName = "Xbox XInput Controller #${slot + 1}",
                deviceId = "jvm-xinput-$slot",
                alreadyStandardLayout = true,
                xboxFeatures = previousXboxFeatures
            )
        }

        private fun readLeShort(buf: ByteArray, offset: Int): Int {
            val lo = buf[offset].toInt() and 0xFF
            val hi = buf[offset + 1].toInt()
            return ((hi shl 8) or lo).toShort().toInt()
        }
    }
}
