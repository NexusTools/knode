package com.nexustools.knode.gamepad

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pluggable JVM controller polling source (for example LWJGL3 GLFW or JInput integrations)
 * queried by [PlatformGamepadBackend.pollControllers].
 */
interface JvmGamepadPollSource {
    /**
     * Polls connected controller slots up to `maxPlayers - 1` and populates [outByPlayerIndex]
     * keyed by player index (`0 until maxPlayers`).
     */
    fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>,
        outByPlayerIndex: MutableMap<Int, GamepadFrameSnapshot>
    )

    companion object {
        private val registered = CopyOnWriteArrayList<JvmGamepadPollSource>()

        fun register(source: JvmGamepadPollSource) {
            if (source !in registered) {
                registered.add(source)
            }
        }

        fun unregister(source: JvmGamepadPollSource): Boolean =
            registered.remove(source)

        fun registeredSources(): List<JvmGamepadPollSource> =
            registered.toList()

        fun clearAll() {
            registered.clear()
        }
    }
}
