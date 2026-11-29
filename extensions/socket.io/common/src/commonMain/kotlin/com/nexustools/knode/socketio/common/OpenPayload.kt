package com.nexustools.knode.socketio.common

/**
 * Engine.IO v4 `OPEN` packet JSON handshake payload (`0{"sid":...}`).
 */
data class OpenPayload(
    val sid: String,
    val upgrades: List<String> = emptyList(),
    val pingInterval: Long = 25_000L,
    val pingTimeout: Long = 20_000L,
    val maxPayload: Long = 100_000L
) {
    fun toJson(): String =
        SioJson.stringifyObject(
            linkedMapOf(
                "sid" to sid,
                "upgrades" to upgrades,
                "pingInterval" to pingInterval,
                "pingTimeout" to pingTimeout,
                "maxPayload" to maxPayload
            )
        )

    companion object {
        fun fromJson(json: String): OpenPayload {
            val map = SioJson.parseObject(json)
            val sid = map["sid"] as? String
                ?: throw SioException("Engine.IO OPEN payload missing 'sid'", code = "ERR_EIO_INVALID_OPEN")
            val rawUpgrades = map["upgrades"] as? List<*> ?: emptyList<Any?>()
            val upgrades = rawUpgrades.mapNotNull { it as? String }
            val pingInterval = (map["pingInterval"] as? Number)?.toLong() ?: 25_000L
            val pingTimeout = (map["pingTimeout"] as? Number)?.toLong() ?: 20_000L
            val maxPayload = (map["maxPayload"] as? Number)?.toLong() ?: 100_000L
            return OpenPayload(
                sid = sid,
                upgrades = upgrades,
                pingInterval = pingInterval,
                pingTimeout = pingTimeout,
                maxPayload = maxPayload
            )
        }
    }
}
