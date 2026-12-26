package com.nexustools.knode.js

actual class JSON private actual constructor() {
    actual companion object {
        actual fun parse(text: Any?, reviver: ((key: String, value: Any?) -> Any?)?): Any? =
            DefaultSystemJsRuntime.jsonParse(text, reviver)

        actual fun stringify(value: Any?, replacer: Any?, space: Any?): String? =
            DefaultSystemJsRuntime.jsonStringify(value, replacer, space)
    }
}
