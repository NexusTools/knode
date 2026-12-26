package com.nexustools.knode.js

/**
 * WHATWG `FormData` built-in class.
 */
expect class FormData() {
    fun append(name: String, value: String)
    fun append(name: String, value: Blob, filename: String? = null)
    fun set(name: String, value: String)
    fun set(name: String, value: Blob, filename: String? = null)
    fun delete(name: String)
    fun get(name: String): FormDataEntry?
    fun getAll(name: String): List<FormDataEntry>
    fun has(name: String): Boolean
    fun entries(): List<Pair<String, FormDataEntry>>
    fun keys(): List<String>
    fun values(): List<FormDataEntry>
}
