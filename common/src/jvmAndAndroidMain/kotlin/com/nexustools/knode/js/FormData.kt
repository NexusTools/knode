package com.nexustools.knode.js

actual class FormData actual constructor() {
    private val state = SystemFormDataState()

    actual fun append(name: String, value: String) =
        state.append(name, FormDataEntry.TextValue(value))

    actual fun append(name: String, value: Blob, filename: String?) =
        state.append(name, FormDataEntry.FileValue(value, filename ?: "blob"))

    actual fun set(name: String, value: String) =
        state.set(name, FormDataEntry.TextValue(value))

    actual fun set(name: String, value: Blob, filename: String?) =
        state.set(name, FormDataEntry.FileValue(value, filename ?: "blob"))

    actual fun delete(name: String) = state.delete(name)
    actual fun get(name: String): FormDataEntry? = state.get(name)
    actual fun getAll(name: String): List<FormDataEntry> = state.getAll(name)
    actual fun has(name: String): Boolean = state.has(name)
    actual fun entries(): List<Pair<String, FormDataEntry>> = state.entries()
    actual fun keys(): List<String> = state.keys()
    actual fun values(): List<FormDataEntry> = state.values()
}
