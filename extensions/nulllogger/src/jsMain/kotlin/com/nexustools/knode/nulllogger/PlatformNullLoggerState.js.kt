package com.nexustools.knode.nulllogger

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.runtime.KNodeProcess

/**
 * JS global state store anchored on `globalThis[Symbol.for("nexustools.nulllogger.state")]`
 * so independent bundles and consumer ESM code share active backend, min level, tag mode,
 * registered backends, relays, and re-entrancy guards without sharing a runtime package.
 */
internal actual object PlatformNullLoggerState {
    private val STATE_SYMBOL: dynamic = js("Symbol.for('nexustools.nulllogger.state')")
    private val LOCAL_BUNDLE_TOKEN: dynamic = js("({})")

    private val localBuiltins = linkedMapOf<String, () -> NullLoggerBackend>()
    private var localBuiltinsRegistered: Boolean = false

    private class CrossBundleNullLoggerBackend(val entry: dynamic) : NullLoggerBackend {
        override val id: String
            get() = entry.id as String

        override val supportsColors: Boolean
            get() = entry.supportsColors == true

        override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
            val scopesArr = scopes.map { toCrossBundleValue(it) }.toTypedArray()
            val msgsArr = messages.map { toCrossBundleValue(it) }.toTypedArray()
            entry.jsLog(level.value, scopesArr, msgsArr)
        }
    }

    private class CrossBundleNullLoggerRelay(private val entry: dynamic) : NullLoggerRelay {
        override val minLevel: LoggerLevel?
            get() = (entry.minLevelValue as? Number)?.toInt()?.let { LoggerLevel.fromValue(it) }

        override fun onLog(entryData: NullLoggerEntry) {
            val jsEntry: dynamic = js("({})")
            jsEntry.sequence = entryData.sequence.toDouble()
            jsEntry.timestampMs = entryData.timestampMs.toDouble()
            jsEntry.levelValue = entryData.level.value
            jsEntry.scopes = entryData.scopes.toTypedArray()
            jsEntry.rawScopes = entryData.rawScopes.toTypedArray()
            jsEntry.message = entryData.message
            jsEntry.renderedLine = entryData.renderedLine
            entry.jsOnLog(jsEntry)
        }
    }

    internal fun stateStore(): dynamic {
        val g: dynamic = js("globalThis")
        var s = g[STATE_SYMBOL]
        if (s == null || s === undefined) {
            s = js("({})")
            g[STATE_SYMBOL] = s
        }
        if (s.relays == null || s.relays === undefined) {
            s.relays = js("([])")
        }
        if (s.registeredBackends == null || s.registeredBackends === undefined) {
            s.registeredBackends = js("({})")
        }
        if (s.explicitlyAssignedBackend == null || s.explicitlyAssignedBackend === undefined) {
            s.explicitlyAssignedBackend = false
        }
        if (s.inRelayDispatch == null || s.inRelayDispatch === undefined) {
            s.inRelayDispatch = false
        }
        return s
    }

    actual fun getEnv(name: String): String? {
        val fromKNode = KNodeProcess.env[name]
        if (fromKNode != null) return fromKNode
        if (KNodeProcess.platform != "unknown") return null
        val hasEnv = js(
            "typeof globalThis.process !== 'undefined' && globalThis.process !== null && globalThis.process.env != null"
        ) as Boolean
        if (!hasEnv) return null
        val raw: dynamic = js("globalThis.process.env")[name]
        return if (raw != null && raw !== undefined) raw.toString() else null
    }

    actual fun getConfiguredMinLevel(): LoggerLevel? {
        val raw = stateStore().configuredMinLevel
        if (raw == null || raw === undefined) return null
        val value = (raw as? Number)?.toInt() ?: return null
        return LoggerLevel.fromValue(value)
    }

    actual fun setConfiguredMinLevel(level: LoggerLevel?) {
        val s = stateStore()
        s.configuredMinLevel = level?.value
        if (s.explicitlyAssignedBackend != true) {
            val activeEntry = s.activeBackendEntry
            if (activeEntry != null && activeEntry !== undefined) {
                val activeId = activeEntry.id as? String
                if (activeId == SilentLoggerBackend.ID && level != LoggerLevel.SILENT) {
                    s.activeBackendEntry = null
                } else if (activeId != SilentLoggerBackend.ID && level == LoggerLevel.SILENT) {
                    s.activeBackendEntry = null
                }
            }
        }
    }

    actual fun getConfiguredImpl(): String? {
        val raw = stateStore().configuredImpl
        return if (raw == null || raw === undefined) null else raw as String
    }

    actual fun getConfiguredNoColor(): Boolean? {
        val raw = stateStore().configuredNoColor
        return if (raw == null || raw === undefined) null else raw as Boolean
    }

    actual fun getConfiguredTagMode(): NullLoggerFormat.TagMode? {
        val raw = stateStore().configuredTagMode
        if (raw == null || raw === undefined) return null
        return NullLoggerFormat.TagMode.entries.firstOrNull { it.name == raw.toString() }
    }

    actual fun configure(
        minLevel: LoggerLevel?,
        impl: String?,
        noColor: Boolean?,
        tagMode: NullLoggerFormat.TagMode?
    ) {
        val s = stateStore()
        if (minLevel != null) s.configuredMinLevel = minLevel.value
        if (impl != null) s.configuredImpl = impl
        if (noColor != null) s.configuredNoColor = noColor
        if (tagMode != null) s.configuredTagMode = tagMode.name
        s.activeBackendEntry = null
        s.explicitlyAssignedBackend = false
    }

    actual fun reset() {
        val s = stateStore()
        s.configuredMinLevel = null
        s.configuredImpl = null
        s.configuredNoColor = null
        s.configuredTagMode = null
        s.activeBackendEntry = null
        s.explicitlyAssignedBackend = false
        s.relays.length = 0
        s.exitHandlerEntry = null
    }

    actual fun getOrInitActiveBackend(resolver: () -> NullLoggerBackend): NullLoggerBackend {
        val s = stateStore()
        val existing = s.activeBackendEntry
        if (existing != null && existing !== undefined) {
            return fromBackendEntry(existing)
        }
        val resolved = resolver()
        val after = s.activeBackendEntry
        if (after != null && after !== undefined) {
            return fromBackendEntry(after)
        }
        s.activeBackendEntry = if (resolved is CrossBundleNullLoggerBackend) resolved.entry else toBackendEntry(resolved)
        s.explicitlyAssignedBackend = false
        return resolved
    }

    actual fun setActiveBackend(backend: NullLoggerBackend) {
        val s = stateStore()
        s.activeBackendEntry = if (backend is CrossBundleNullLoggerBackend) backend.entry else toBackendEntry(backend)
        s.explicitlyAssignedBackend = true
    }

    actual fun getExitHandler(): (Int) -> Nothing {
        val entry = stateStore().exitHandlerEntry
        if (entry == null || entry === undefined) {
            return { code -> defaultExit(code) }
        }
        if (entry.bundleToken === LOCAL_BUNDLE_TOKEN) {
            return entry.raw.unsafeCast<(Int) -> Nothing>()
        }
        return { code ->
            entry.jsFn(code)
            throw KNodeException("Process exited with code $code", code = "ERR_PROCESS_EXITED")
        }
    }

    actual fun setExitHandler(handler: (Int) -> Nothing) {
        val entry: dynamic = js("({})")
        entry.bundleToken = LOCAL_BUNDLE_TOKEN
        entry.raw = handler
        entry.jsFn = { code: Int -> handler(code) }
        stateStore().exitHandlerEntry = entry
    }

    actual fun addRelay(relay: NullLoggerRelay) {
        val relays: dynamic = stateStore().relays
        val len = (relays.length as Number).toInt()
        for (i in 0 until len) {
            if (relays[i].raw === relay) return
        }
        val item: dynamic = js("({})")
        item.bundleToken = LOCAL_BUNDLE_TOKEN
        item.raw = relay
        item.minLevelValue = relay.minLevel?.value
        item.jsOnLog = { jsEntry: dynamic ->
            val lvl = LoggerLevel.fromValue((jsEntry.levelValue as Number).toInt()) ?: LoggerLevel.INFORMATION
            val scopesArr = (jsEntry.scopes as? Array<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            val rawScopesArr = (jsEntry.rawScopes as? Array<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            relay.onLog(
                NullLoggerEntry(
                    sequence = (jsEntry.sequence as Number).toLong(),
                    timestampMs = (jsEntry.timestampMs as Number).toLong(),
                    level = lvl,
                    scopes = scopesArr,
                    rawScopes = rawScopesArr,
                    message = jsEntry.message as String,
                    renderedLine = jsEntry.renderedLine as String
                )
            )
        }
        relays.push(item)
    }

    actual fun removeRelay(relay: NullLoggerRelay) {
        val relays: dynamic = stateStore().relays
        var i = 0
        while (i < (relays.length as Number).toInt()) {
            if (relays[i].raw === relay) {
                relays.splice(i, 1)
            } else {
                i++
            }
        }
    }

    actual fun clearRelays() {
        stateStore().relays.length = 0
    }

    actual fun snapshotRelays(): List<NullLoggerRelay> {
        val relays: dynamic = stateStore().relays
        val len = (relays.length as Number).toInt()
        if (len == 0) return emptyList()
        val out = ArrayList<NullLoggerRelay>(len)
        for (i in 0 until len) {
            val item = relays[i]
            if (item.bundleToken === LOCAL_BUNDLE_TOKEN) {
                out.add(item.raw.unsafeCast<NullLoggerRelay>())
            } else {
                out.add(CrossBundleNullLoggerRelay(item))
            }
        }
        return out
    }

    actual fun registerBackend(
        id: String,
        factory: () -> NullLoggerBackend,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ) {
        ensureLocalBuiltins(builtinsRegistrar)
        val reg: dynamic = stateStore().registeredBackends
        val entry: dynamic = js("({})")
        entry.bundleToken = LOCAL_BUNDLE_TOKEN
        entry.rawFactory = factory
        entry.jsFactory = {
            val backend = factory()
            if (backend is CrossBundleNullLoggerBackend) backend.entry else toBackendEntry(backend)
        }
        reg[id] = entry
    }

    actual fun registeredBackendIds(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): Set<String> {
        ensureLocalBuiltins(builtinsRegistrar)
        val keys: dynamic = js("Object.keys")(stateStore().registeredBackends)
        val len = (keys.length as Number).toInt()
        val out = LinkedHashSet<String>(localBuiltins.size + len)
        out.addAll(localBuiltins.keys)
        for (i in 0 until len) {
            out.add(keys[i] as String)
        }
        return out
    }

    actual fun findBackendFactory(
        id: String,
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ): (() -> NullLoggerBackend)? {
        ensureLocalBuiltins(builtinsRegistrar)
        val reg: dynamic = stateStore().registeredBackends
        val hasCustom = js("Object.prototype.hasOwnProperty.call")(reg, id) as Boolean
        if (hasCustom) {
            val entry = reg[id]
            return {
                if (entry.bundleToken === LOCAL_BUNDLE_TOKEN) {
                    entry.rawFactory.unsafeCast<() -> NullLoggerBackend>().invoke()
                } else {
                    CrossBundleNullLoggerBackend(entry.jsFactory())
                }
            }
        }
        return localBuiltins[id]
    }

    actual fun resetBackendRegistry() {
        localBuiltins.clear()
        localBuiltinsRegistered = false
        stateStore().registeredBackends = js("({})")
    }

    private fun ensureLocalBuiltins(
        builtinsRegistrar: (MutableMap<String, () -> NullLoggerBackend>) -> Unit
    ) {
        if (localBuiltinsRegistered) return
        localBuiltinsRegistered = true
        builtinsRegistrar(localBuiltins)
    }

    private fun defaultExit(code: Int): Nothing {
        if (KNodeProcess.platform != "unknown") {
            KNodeProcess.exit(code)
        }
        val hasExit = js(
            "typeof globalThis.process !== 'undefined' && globalThis.process !== null && typeof globalThis.process.exit === 'function'"
        ) as Boolean
        if (hasExit) {
            js("globalThis.process.exit")(code)
            throw KNodeException("Process exited with code $code", code = "ERR_PROCESS_EXITED")
        }
        KNodeProcess.exit(code)
    }

    private fun toBackendEntry(backend: NullLoggerBackend): dynamic {
        val e: dynamic = js("({})")
        e.bundleToken = LOCAL_BUNDLE_TOKEN
        e.raw = backend
        e.id = backend.id
        e.supportsColors = backend.supportsColors
        e.jsLog = { levelVal: Int, scopesJs: Array<Any>, msgsJs: Array<Any?> ->
            val lvl = LoggerLevel.fromValue(levelVal) ?: LoggerLevel.INFORMATION
            val scopes = scopesJs.map { fromCrossBundleValue(it)!! }
            val msgs = msgsJs.map { fromCrossBundleValue(it) }
            backend.log(lvl, scopes, msgs)
        }
        return e
    }

    private fun fromBackendEntry(entry: dynamic): NullLoggerBackend {
        if (entry.bundleToken === LOCAL_BUNDLE_TOKEN) {
            return entry.raw.unsafeCast<NullLoggerBackend>()
        }
        return CrossBundleNullLoggerBackend(entry)
    }

    private fun toCrossBundleValue(value: Any?): Any? {
        if (value is ColoredText) {
            val obj: dynamic = js("({})")
            obj.__knodeColoredText = true
            obj.text = value.text
            obj.color = value.color
            return obj
        }
        return value
    }

    private fun fromCrossBundleValue(raw: Any?): Any? {
        val d: dynamic = raw
        if (d != null && d !== undefined && d.__knodeColoredText === true) {
            val text = d.text as String
            val c = d.color
            return if (c is Number) ColoredText(text, c.toInt()) else ColoredText(text, c.toString())
        }
        return raw
    }
}
