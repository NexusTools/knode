package com.nexustools.knode.aitooling.providers

private fun resolveGlobalProviderRegistryMap(): dynamic = js(
    """
    (function() {
        var sym = Symbol.for("nexustools.aitooling.providerRegistry");
        var root = typeof globalThis !== "undefined" ? globalThis : (typeof self !== "undefined" ? self : window);
        var map = root[sym];
        if (!(map instanceof Map)) {
            map = new Map();
            root[sym] = map;
        }
        return map;
    })()
    """
)

internal actual object AiProviderRegistryStore {
    init {
        resolveGlobalProviderRegistryMap()
    }

    actual fun ensureInitialized() {
        resolveGlobalProviderRegistryMap()
    }

    actual fun put(adapter: CustomAiServiceAdapter) {
        resolveGlobalProviderRegistryMap().set(adapter.providerId, adapter)
    }

    actual fun remove(providerId: String): Boolean =
        resolveGlobalProviderRegistryMap().delete(providerId) as Boolean

    actual fun get(providerId: String): CustomAiServiceAdapter? {
        val value = resolveGlobalProviderRegistryMap().get(providerId)
        return if (value == null || jsTypeOf(value) == "undefined") {
            null
        } else {
            value.unsafeCast<CustomAiServiceAdapter>()
        }
    }

    actual fun all(): List<CustomAiServiceAdapter> {
        val result = ArrayList<CustomAiServiceAdapter>()
        resolveGlobalProviderRegistryMap().forEach({ value: dynamic ->
            result.add(value.unsafeCast<CustomAiServiceAdapter>())
        })
        return result
    }

    actual fun clear() {
        resolveGlobalProviderRegistryMap().clear()
    }
}
