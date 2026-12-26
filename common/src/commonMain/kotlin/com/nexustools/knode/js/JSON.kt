package com.nexustools.knode.js

/**
 * ECMA-262 `JSON` built-in class exposing `parse` and `stringify`.
 */
expect class JSON private constructor() {
    companion object {
        fun parse(text: Any?, reviver: ((key: String, value: Any?) -> Any?)? = null): Any?

        fun stringify(value: Any?, replacer: Any? = null, space: Any? = null): String?
    }
}
