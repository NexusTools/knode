package com.nexustools.knode.gamepad

import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JVM macOS (`jvmMain`) [JvmGamepadPollSource] binding Apple `GameController.framework`
 * (`GCController`, `GCExtendedGamepad`) via Objective-C runtime FFM (`libobjc.A.dylib`).
 */
internal class JvmMacosGcControllerPollSource : JvmGamepadPollSource {
    private class Bridge(
        val nullSeg: Any,
        val arenaOfConfinedMethod: Method,
        val arenaAllocateUtf8Method: Method,
        val arenaCloseMethod: Method,
        val segAddressMethod: Method,
        val segReinterpretMethod: Method,
        val segGetByteMethod: Method,
        val javaByteLayout: Any,
        val objcGetClassFn: MethodHandle,
        val selRegisterNameFn: MethodHandle,
        val msgSendPtr0Fn: MethodHandle,
        val msgSendPtr1LongFn: MethodHandle,
        val msgSendLong0Fn: MethodHandle,
        val msgSendBool0Fn: MethodHandle,
        val msgSendFloat0Fn: MethodHandle,
        val poolPushFn: MethodHandle?,
        val poolPopFn: MethodHandle?,
        val clsGcController: Any,
        val selControllers: Any,
        val selCount: Any,
        val selObjectAtIndex: Any,
        val selExtendedGamepad: Any,
        val selVendorName: Any,
        val selProductCategory: Any,
        val selUtf8String: Any,
        val selPlayerIndex: Any,
        val selButtonA: Any,
        val selButtonB: Any,
        val selButtonX: Any,
        val selButtonY: Any,
        val selLeftShoulder: Any,
        val selRightShoulder: Any,
        val selLeftTrigger: Any,
        val selRightTrigger: Any,
        val selLeftThumbstick: Any,
        val selRightThumbstick: Any,
        val selLeftThumbstickButton: Any,
        val selRightThumbstickButton: Any,
        val selDpad: Any,
        val selButtonMenu: Any,
        val selButtonOptions: Any,
        val selButtonHome: Any,
        val selUp: Any,
        val selDown: Any,
        val selLeft: Any,
        val selRight: Any,
        val selXAxis: Any,
        val selYAxis: Any,
        val selIsPressed: Any,
        val selValue: Any
    )

    private val isMacOs: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().let { "mac" in it || "darwin" in it }

    private val bridge: Bridge? by lazy {
        if (isMacOs) initBridgeOrNull() else null
    }

    val isAvailable: Boolean
        get() = bridge != null

    override fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>,
        outByPlayerIndex: MutableMap<Int, GamepadFrameSnapshot>
    ) {
        val b = bridge ?: return
        val pool = b.poolPushFn?.invokeWithArguments()
        try {
            val arrayObj = b.msgSendPtr0Fn.invokeWithArguments(b.clsGcController, b.selControllers)
            if (isNil(b, arrayObj)) return
            val count = (b.msgSendLong0Fn.invokeWithArguments(arrayObj, b.selCount) as Long).toInt()
            if (count <= 0) return

            for (i in 0 until count) {
                val ctrl = b.msgSendPtr1LongFn.invokeWithArguments(arrayObj, b.selObjectAtIndex, i.toLong())
                if (isNil(b, ctrl)) continue
                val assignedSlot = resolveSlot(b, ctrl, maxPlayers, outByPlayerIndex) ?: continue
                val ext = b.msgSendPtr0Fn.invokeWithArguments(ctrl, b.selExtendedGamepad)
                if (isNil(b, ext)) continue

                val vendorName = readNsString(b, b.msgSendPtr0Fn.invokeWithArguments(ctrl, b.selVendorName))
                val productCat = readNsString(b, b.msgSendPtr0Fn.invokeWithArguments(ctrl, b.selProductCategory))
                val name = vendorName?.takeIf { it.isNotBlank() }
                    ?: productCat?.takeIf { it.isNotBlank() }
                    ?: "macOS GCController #${assignedSlot + 1}"

                val (vid, pid) = inferVendorProduct(name)
                val buttons = BooleanArray(GamepadButton.STANDARD_BUTTON_COUNT)
                buttons[GamepadButton.A.standardIndex] = readPressed(b, ext, b.selButtonA)
                buttons[GamepadButton.B.standardIndex] = readPressed(b, ext, b.selButtonB)
                buttons[GamepadButton.X.standardIndex] = readPressed(b, ext, b.selButtonX)
                buttons[GamepadButton.Y.standardIndex] = readPressed(b, ext, b.selButtonY)
                buttons[GamepadButton.LEFT_BUMPER.standardIndex] = readPressed(b, ext, b.selLeftShoulder)
                buttons[GamepadButton.RIGHT_BUMPER.standardIndex] = readPressed(b, ext, b.selRightShoulder)

                val ltBtn = b.msgSendPtr0Fn.invokeWithArguments(ext, b.selLeftTrigger)
                val rtBtn = b.msgSendPtr0Fn.invokeWithArguments(ext, b.selRightTrigger)
                buttons[GamepadButton.LEFT_TRIGGER_BUTTON.standardIndex] = !isNil(b, ltBtn) && readBool(b, ltBtn, b.selIsPressed)
                buttons[GamepadButton.RIGHT_TRIGGER_BUTTON.standardIndex] = !isNil(b, rtBtn) && readBool(b, rtBtn, b.selIsPressed)

                buttons[GamepadButton.VIEW.standardIndex] = readPressed(b, ext, b.selButtonOptions)
                buttons[GamepadButton.MENU.standardIndex] = readPressed(b, ext, b.selButtonMenu)
                buttons[GamepadButton.GUIDE.standardIndex] = readPressed(b, ext, b.selButtonHome)
                buttons[GamepadButton.LEFT_STICK.standardIndex] = readPressed(b, ext, b.selLeftThumbstickButton)
                buttons[GamepadButton.RIGHT_STICK.standardIndex] = readPressed(b, ext, b.selRightThumbstickButton)

                val dpad = b.msgSendPtr0Fn.invokeWithArguments(ext, b.selDpad)
                if (!isNil(b, dpad)) {
                    buttons[GamepadButton.DPAD_UP.standardIndex] = readPressed(b, dpad, b.selUp)
                    buttons[GamepadButton.DPAD_DOWN.standardIndex] = readPressed(b, dpad, b.selDown)
                    buttons[GamepadButton.DPAD_LEFT.standardIndex] = readPressed(b, dpad, b.selLeft)
                    buttons[GamepadButton.DPAD_RIGHT.standardIndex] = readPressed(b, dpad, b.selRight)
                }

                val lStick = b.msgSendPtr0Fn.invokeWithArguments(ext, b.selLeftThumbstick)
                val rStick = b.msgSendPtr0Fn.invokeWithArguments(ext, b.selRightThumbstick)
                val lx = readAxisValue(b, lStick, b.selXAxis)
                val ly = readAxisValue(b, lStick, b.selYAxis)
                val rx = readAxisValue(b, rStick, b.selXAxis)
                val ry = readAxisValue(b, rStick, b.selYAxis)
                val lt = if (!isNil(b, ltBtn)) readFloat(b, ltBtn, b.selValue) else 0f
                val rt = if (!isNil(b, rtBtn)) readFloat(b, rtBtn, b.selValue) else 0f

                outByPlayerIndex[assignedSlot] = GamepadLayoutMapper.mapRawInput(
                    playerIndex = assignedSlot,
                    buttons = buttons,
                    axes = floatArrayOf(lx, ly, rx, ry, lt, rt),
                    vendorId = vid,
                    productId = pid,
                    deviceName = name,
                    deviceId = "jvm-gccontroller-$assignedSlot",
                    alreadyStandardLayout = true
                )
            }
        } finally {
            if (pool != null) {
                b.poolPopFn?.invokeWithArguments(pool)
            }
        }
    }

    private fun resolveSlot(
        b: Bridge,
        ctrl: Any,
        maxPlayers: Int,
        outByPlayerIndex: Map<Int, GamepadFrameSnapshot>
    ): Int? {
        val rawIdx = (b.msgSendLong0Fn.invokeWithArguments(ctrl, b.selPlayerIndex) as Long).toInt()
        if (rawIdx in 0 until maxPlayers && rawIdx !in outByPlayerIndex) {
            return rawIdx
        }
        return (0 until maxPlayers).firstOrNull { it !in outByPlayerIndex }
    }

    private fun isNil(b: Bridge, seg: Any?): Boolean {
        if (seg == null || seg === b.nullSeg) return true
        return (b.segAddressMethod.invoke(seg) as Long) == 0L
    }

    private fun readBool(b: Bridge, obj: Any, sel: Any): Boolean =
        (b.msgSendBool0Fn.invokeWithArguments(obj, sel) as Byte) != 0.toByte()

    private fun readFloat(b: Bridge, obj: Any, sel: Any): Float =
        b.msgSendFloat0Fn.invokeWithArguments(obj, sel) as Float

    private fun readPressed(b: Bridge, container: Any, btnSel: Any): Boolean {
        val btn = b.msgSendPtr0Fn.invokeWithArguments(container, btnSel)
        if (isNil(b, btn)) return false
        return readBool(b, btn, b.selIsPressed)
    }

    private fun readAxisValue(b: Bridge, stick: Any, axisSel: Any): Float {
        if (isNil(b, stick)) return 0f
        val axis = b.msgSendPtr0Fn.invokeWithArguments(stick, axisSel)
        if (isNil(b, axis)) return 0f
        return readFloat(b, axis, b.selValue)
    }

    private fun readNsString(b: Bridge, nsStr: Any?): String? {
        if (isNil(b, nsStr)) return null
        val utf8Ptr = b.msgSendPtr0Fn.invokeWithArguments(nsStr!!, b.selUtf8String)
        if (isNil(b, utf8Ptr)) return null
        val bounded = b.segReinterpretMethod.invoke(utf8Ptr, 512L)
        val bytes = ArrayList<Byte>()
        for (i in 0L until 511L) {
            val ch = b.segGetByteMethod.invoke(bounded, b.javaByteLayout, i) as Byte
            if (ch == 0.toByte()) break
            bytes.add(ch)
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun inferVendorProduct(name: String): Pair<Int, Int> {
        val lower = name.lowercase()
        return when {
            "dualsense" in lower -> GamepadLayoutMapper.VENDOR_SONY to 0x0CE6
            "dualshock" in lower -> GamepadLayoutMapper.VENDOR_SONY to 0x09CC
            "playstation" in lower || "sony" in lower -> GamepadLayoutMapper.VENDOR_SONY to 0x0CE6
            "xbox" in lower || "microsoft" in lower -> GamepadLayoutMapper.VENDOR_MICROSOFT to 0x0B13
            "switch" in lower || "nintendo" in lower || "joy-con" in lower -> GamepadLayoutMapper.VENDOR_NINTENDO to 0x2009
            else -> 0 to 0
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
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val arenaOfAutoMethod = arenaClass.getMethod("ofAuto")
            val globalArena = arenaOfAutoMethod.invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val objcLookup = libraryLookupMethod.invoke(null, "/usr/lib/libobjc.A.dylib", globalArena)
            // Ensure GameController and Foundation frameworks are loaded into the process.
            libraryLookupMethod.invoke(null, "/System/Library/Frameworks/Foundation.framework/Foundation", globalArena)
            libraryLookupMethod.invoke(null, "/System/Library/Frameworks/GameController.framework/GameController", globalArena)

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaFloat = valueLayoutClass.getField("JAVA_FLOAT").get(null)
            val javaLong = valueLayoutClass.getField("JAVA_LONG").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val fdOfVoidMethod = fdClass.getMethod("ofVoid", layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)

            fun downcall(name: String, ret: Any?, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(objcLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val symbol = opt.get()
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) {
                    ReflectArray.set(argArray, i, args[i])
                }
                val descriptor = if (ret == null) {
                    fdOfVoidMethod.invoke(null, argArray)
                } else {
                    fdOfMethod.invoke(null, ret, argArray)
                }
                return downcallMethod.invoke(nativeLinker, symbol, descriptor, noOptions) as MethodHandle
            }

            val objcGetClassFn = downcall("objc_getClass", addressLayout, addressLayout) ?: return null
            val selRegisterNameFn = downcall("sel_registerName", addressLayout, addressLayout) ?: return null
            val msgSendPtr0Fn = downcall("objc_msgSend", addressLayout, addressLayout, addressLayout) ?: return null
            val msgSendPtr1LongFn = downcall("objc_msgSend", addressLayout, addressLayout, addressLayout, javaLong) ?: return null
            val msgSendLong0Fn = downcall("objc_msgSend", javaLong, addressLayout, addressLayout) ?: return null
            val msgSendBool0Fn = downcall("objc_msgSend", javaByte, addressLayout, addressLayout) ?: return null
            val msgSendFloat0Fn = downcall("objc_msgSend", javaFloat, addressLayout, addressLayout) ?: return null
            val poolPushFn = downcall("objc_autoreleasePoolPush", addressLayout)
            val poolPopFn = downcall("objc_autoreleasePoolPop", null, addressLayout)

            val arenaOfConfinedMethod = arenaClass.getMethod("ofConfined")
            val arenaAllocateUtf8Method = arenaClass.getMethod("allocateFrom", String::class.java)
            val arenaCloseMethod = arenaClass.getMethod("close")
            val nullSeg = segClass.getField("NULL").get(null)
            val segAddressMethod = segClass.getMethod("address")

            val arena = arenaOfConfinedMethod.invoke(null)
            val clsGcController: Any
            val sels = HashMap<String, Any>()
            try {
                val clsNameSeg = arenaAllocateUtf8Method.invoke(arena, "GCController")
                clsGcController = objcGetClassFn.invokeWithArguments(clsNameSeg)
                if ((segAddressMethod.invoke(clsGcController) as Long) == 0L) {
                    return null
                }
                val selNames = listOf(
                    "controllers", "count", "objectAtIndex:", "extendedGamepad",
                    "vendorName", "productCategory", "UTF8String", "playerIndex",
                    "buttonA", "buttonB", "buttonX", "buttonY",
                    "leftShoulder", "rightShoulder", "leftTrigger", "rightTrigger",
                    "leftThumbstick", "rightThumbstick", "leftThumbstickButton", "rightThumbstickButton",
                    "dpad", "buttonMenu", "buttonOptions", "buttonHome",
                    "up", "down", "left", "right", "xAxis", "yAxis", "isPressed", "value"
                )
                for (name in selNames) {
                    val seg = arenaAllocateUtf8Method.invoke(arena, name)
                    sels[name] = selRegisterNameFn.invokeWithArguments(seg)
                }
            } finally {
                arenaCloseMethod.invoke(arena)
            }

            Bridge(
                nullSeg = nullSeg,
                arenaOfConfinedMethod = arenaOfConfinedMethod,
                arenaAllocateUtf8Method = arenaAllocateUtf8Method,
                arenaCloseMethod = arenaCloseMethod,
                segAddressMethod = segAddressMethod,
                segReinterpretMethod = segClass.getMethod("reinterpret", Long::class.javaPrimitiveType),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                javaByteLayout = javaByte,
                objcGetClassFn = objcGetClassFn,
                selRegisterNameFn = selRegisterNameFn,
                msgSendPtr0Fn = msgSendPtr0Fn,
                msgSendPtr1LongFn = msgSendPtr1LongFn,
                msgSendLong0Fn = msgSendLong0Fn,
                msgSendBool0Fn = msgSendBool0Fn,
                msgSendFloat0Fn = msgSendFloat0Fn,
                poolPushFn = poolPushFn,
                poolPopFn = poolPopFn,
                clsGcController = clsGcController,
                selControllers = sels["controllers"]!!,
                selCount = sels["count"]!!,
                selObjectAtIndex = sels["objectAtIndex:"]!!,
                selExtendedGamepad = sels["extendedGamepad"]!!,
                selVendorName = sels["vendorName"]!!,
                selProductCategory = sels["productCategory"]!!,
                selUtf8String = sels["UTF8String"]!!,
                selPlayerIndex = sels["playerIndex"]!!,
                selButtonA = sels["buttonA"]!!,
                selButtonB = sels["buttonB"]!!,
                selButtonX = sels["buttonX"]!!,
                selButtonY = sels["buttonY"]!!,
                selLeftShoulder = sels["leftShoulder"]!!,
                selRightShoulder = sels["rightShoulder"]!!,
                selLeftTrigger = sels["leftTrigger"]!!,
                selRightTrigger = sels["rightTrigger"]!!,
                selLeftThumbstick = sels["leftThumbstick"]!!,
                selRightThumbstick = sels["rightThumbstick"]!!,
                selLeftThumbstickButton = sels["leftThumbstickButton"]!!,
                selRightThumbstickButton = sels["rightThumbstickButton"]!!,
                selDpad = sels["dpad"]!!,
                selButtonMenu = sels["buttonMenu"]!!,
                selButtonOptions = sels["buttonOptions"]!!,
                selButtonHome = sels["buttonHome"]!!,
                selUp = sels["up"]!!,
                selDown = sels["down"]!!,
                selLeft = sels["left"]!!,
                selRight = sels["right"]!!,
                selXAxis = sels["xAxis"]!!,
                selYAxis = sels["yAxis"]!!,
                selIsPressed = sels["isPressed"]!!,
                selValue = sels["value"]!!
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
}
